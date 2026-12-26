use endmce_core::buffer::TextBuffer;
use endmce_core::document::Document;
use endmce_core::error::CoreError;
use endmce_core::io;
use endmce_core::languages::{self, LexMode};
use endmce_core::search;
use endmce_core::syntax::{
    lex_line, Highlighter, LexState, TokenKind, MAX_HIGHLIGHT_LINES, MAX_HIGHLIGHT_LINE_UTF8_BYTES,
    MAX_HIGHLIGHT_TOKENS, MAX_TOKENS_PER_LINE,
};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};

// ------------------------------------------------------------------ helpers

fn utf16_model_to_string(chars: &[char]) -> String {
    chars.iter().collect()
}

fn tmp_path(name: &str) -> PathBuf {
    static SEQ: AtomicU32 = AtomicU32::new(0);
    let n = SEQ.fetch_add(1, Ordering::SeqCst);
    let dir = std::env::temp_dir().join(format!("endmce_core_tests_{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    dir.join(format!("{}_{}", n, name))
}

fn collect_all_tokens(doc: &mut Document) -> Vec<i32> {
    let lines = doc.line_count() as i32;
    doc.get_tokens_packed(0, lines as usize)
}

/// Decode the packed token format into per-line Vec<(start,len,kind)>.
fn unpack_tokens(packed: &[i32], count: usize) -> Vec<Vec<(i32, i32, i32)>> {
    let mut out = Vec::with_capacity(count);
    let mut i = 0usize;
    for _ in 0..count {
        let n = packed[i] as usize;
        i += 1;
        let mut line = Vec::with_capacity(n);
        for _ in 0..n {
            line.push((packed[i], packed[i + 1], packed[i + 2]));
            i += 3;
        }
        out.push(line);
    }
    assert_eq!(i, packed.len(), "packed token stream must be consumed exactly");
    out
}

fn tokens_of(lang_id: &str, line: &str) -> Vec<(u32, u32, u8)> {
    let idx = languages::find_by_id(lang_id).unwrap();
    let lang = languages::language_at(idx);
    let (toks, _) = lex_line(lang, line, LexState::Normal);
    toks.into_iter().map(|t| (t.start, t.len, t.kind)).collect()
}

fn slice_kind(line: &str, toks: &[(u32, u32, u8)], kind: TokenKind) -> Vec<String> {
    // Convert UTF-16 spans back to string slices (test lines are ASCII/BMP mostly).
    let units: Vec<u16> = line.encode_utf16().collect();
    toks.iter()
        .filter(|t| t.2 == kind.code())
        .map(|t| String::from_utf16(&units[t.0 as usize..(t.0 + t.1) as usize]).unwrap())
        .collect()
}

// ------------------------------------------------------------- text buffer

#[test]
fn buffer_utf16_positions_with_cjk_and_emoji() {
    // "a中😀b": a=1, 中=1, 😀=2, b=1 → 5 UTF-16 units, 4 chars.
    let mut buf = TextBuffer::new("a中😀b\nsecond");
    assert_eq!(buf.len_utf16(), 5 + 1 + 6);
    assert_eq!(buf.len_chars(), 4 + 1 + 6);
    assert_eq!(buf.line_count(), 2);

    let (line, col) = buf.pos_to_line_col(2); // right after 中
    assert_eq!((line, col), (0, 2));
    let (line, col) = buf.pos_to_line_col(4); // after emoji (2 units)
    assert_eq!((line, col), (0, 4));
    assert_eq!(buf.line_col_to_pos(0, 4), 4);
    assert_eq!(buf.line_col_to_pos(1, 3), 6 + 3);

    // Insert at the position right after the emoji.
    let new_pos = buf.insert(4, "X").unwrap();
    assert_eq!(new_pos, 5);
    assert_eq!(buf.line_text(0), "a中😀Xb");

    // Delete the emoji (2 UTF-16 units: it sits at offsets 2..4).
    let removed = buf.remove(2, 4).unwrap();
    assert_eq!(removed, "😀");
    assert_eq!(buf.line_text(0), "a中Xb");
}

#[test]
fn buffer_crlf_and_line_accessors() {
    let buf = TextBuffer::new("line1\r\nline2\r\n\r\nlast");
    assert_eq!(buf.line_count(), 4);
    assert_eq!(buf.line_text(0), "line1");
    assert_eq!(buf.line_text(1), "line2");
    assert_eq!(buf.line_text(2), "");
    assert_eq!(buf.line_text(3), "last");
    assert_eq!(buf.line_content_len(0), 5);
    assert_eq!(buf.line_content_len(2), 0);
    // Positions are clamped, never out of range.
    let (line, col) = buf.pos_to_line_col(9999);
    assert_eq!(line, 3);
    assert_eq!(col, 4);
    assert_eq!(buf.line_col_to_pos(999, 1), buf.line_col_to_pos(3, 1));
    assert_eq!(buf.line_col_to_pos(0, 999), 5);
}

#[test]
fn buffer_rejects_out_of_range() {
    let mut buf = TextBuffer::new("abc");
    assert!(matches!(buf.insert(4, "x"), Err(CoreError::InvalidPosition { .. })));
    assert!(matches!(buf.remove(2, 4), Err(CoreError::InvalidRange { .. })));
    assert!(matches!(buf.remove(3, 2), Err(CoreError::InvalidRange { .. })));
    assert!(matches!(buf.slice(0, 9), Err(CoreError::InvalidRange { .. })));
    // Boundary inserts are fine.
    assert_eq!(buf.insert(3, "d").unwrap(), 4);
    assert_eq!(buf.remove(1, 1).unwrap(), "");
}

// ----------------------------------------------------------- undo / redo

#[test]
fn typing_coalesces_and_undo_restores_state() {
    let mut doc = Document::new_document(String::new(), "t.txt");
    assert!(!doc.is_dirty());
    let mut pos = 0;
    for ch in "let x".chars() {
        pos = doc.insert(pos, &ch.to_string()).unwrap();
    }
    pos = doc.insert(pos, "\n").unwrap();
    for ch in "y".chars() {
        pos = doc.insert(pos, &ch.to_string()).unwrap();
    }
    assert_eq!(doc.text(), "let x\ny");
    assert!(doc.is_dirty());
    assert_eq!(doc.cursor(), 7);

    // Undo the last group ("y"), then the newline, then the first group.
    let p = doc.undo().unwrap();
    assert_eq!(doc.text(), "let x\n");
    assert_eq!(p, 6);
    doc.undo().unwrap();
    assert_eq!(doc.text(), "let x");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "");
    assert_eq!(doc.undo(), None);
    // Back to the saved (initial) state.
    assert!(!doc.is_dirty());
    assert!(!doc.can_undo());
    assert!(doc.can_redo());

    // Redo everything.
    doc.redo().unwrap();
    assert_eq!(doc.text(), "let x");
    doc.redo().unwrap();
    assert_eq!(doc.text(), "let x\n");
    doc.redo().unwrap();
    assert_eq!(doc.text(), "let x\ny");
    assert_eq!(doc.redo(), None);
    assert!(doc.is_dirty());
}

#[test]
fn backspace_coalesces_and_forward_delete_coalesces() {
    let mut doc = Document::new_document("abcdef".into(), "t.txt");
    doc.set_cursor(6);
    // Two backspaces → one undo step.
    doc.delete(5, 6).unwrap();
    doc.delete(4, 5).unwrap();
    assert_eq!(doc.text(), "abcd");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "abcdef");
    assert_eq!(doc.cursor(), 6);
    doc.redo().unwrap();
    assert_eq!(doc.text(), "abcd");

    // Forward deletes coalesce too.
    doc.set_cursor(0);
    doc.delete(0, 1).unwrap();
    doc.delete(0, 1).unwrap();
    assert_eq!(doc.text(), "cd");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "abcd");

    // Newline breaks backward-delete coalescing.
    let mut doc = Document::new_document("a\nb".into(), "t.txt");
    doc.set_cursor(3);
    doc.delete(2, 3).unwrap(); // deletes 'b'
    doc.delete(1, 2).unwrap(); // deletes '\n'
    doc.undo().unwrap();
    assert_eq!(doc.text(), "a\n"); // only the newline came back
    assert_eq!(doc.cursor(), 2);
    doc.undo().unwrap();
    assert_eq!(doc.text(), "a\nb");
    assert_eq!(doc.cursor(), 3);
}

#[test]
fn set_cursor_breaks_coalescing() {
    let mut doc = Document::new_document(String::new(), "t.txt");
    doc.insert(0, "a").unwrap();
    doc.set_cursor(0);
    doc.insert(0, "b").unwrap();
    assert_eq!(doc.text(), "ba");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "a");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "");
}

#[test]
fn undo_never_crosses_saved_state_dirty_flag() {
    let path = tmp_path("dirty_test.txt");
    std::fs::write(&path, "base").unwrap();
    let mut doc = Document::open_file(&path).unwrap();
    assert!(!doc.is_dirty());

    doc.set_cursor(4);
    doc.insert(4, "1").unwrap();
    doc.insert(5, "2").unwrap();
    assert!(doc.is_dirty());
    doc.save().unwrap();
    assert!(!doc.is_dirty());
    assert_eq!(doc.text(), "base12");

    // Typing after save is its own undo group; undo lands exactly on saved state.
    doc.insert(6, "3").unwrap();
    assert!(doc.is_dirty());
    doc.undo().unwrap();
    assert_eq!(doc.text(), "base12");
    assert!(!doc.is_dirty());
    // Undo again goes before the save point.
    doc.undo().unwrap();
    assert_eq!(doc.text(), "base");
    assert!(doc.is_dirty());
    // One redo reaches the saved state (clean); the next one adds "3" again (dirty).
    doc.redo().unwrap();
    assert_eq!(doc.text(), "base12");
    assert!(!doc.is_dirty());
    doc.redo().unwrap();
    assert_eq!(doc.text(), "base123");
    assert!(doc.is_dirty());
    let _ = std::fs::remove_file(&path);
}

#[test]
fn new_edit_clears_redo_branch() {
    let mut doc = Document::new_document(String::new(), "t.txt");
    doc.insert(0, "abc").unwrap();
    doc.undo().unwrap();
    assert!(doc.can_redo());
    doc.insert(0, "x").unwrap();
    assert!(!doc.can_redo());
    assert_eq!(doc.text(), "x");
}

#[test]
fn replace_range_is_single_undo_step() {
    let mut doc = Document::new_document("hello world".into(), "t.txt");
    let pos = doc.replace(6, 11, "endmce").unwrap();
    assert_eq!(doc.text(), "hello endmce");
    assert_eq!(pos, 12);
    assert!(doc.is_dirty());
    doc.undo().unwrap();
    assert_eq!(doc.text(), "hello world");
    assert!(!doc.is_dirty());
    doc.redo().unwrap();
    assert_eq!(doc.text(), "hello endmce");
    assert_eq!(doc.cursor(), 12);

    // Empty replacement behaves like delete (single step); empty range like insert.
    let mut d2 = Document::new_document("abcdef".into(), "t");
    d2.replace(1, 4, "").unwrap();
    assert_eq!(d2.text(), "aef");
    d2.undo().unwrap();
    assert_eq!(d2.text(), "abcdef");
    d2.replace(3, 3, "X").unwrap();
    assert_eq!(d2.text(), "abcXdef");
    assert!(matches!(
        d2.replace(4, 2, "x"),
        Err(CoreError::InvalidRange { .. })
    ));
}

#[test]
fn replace_all_is_single_undo_and_counts() {
    let mut doc = Document::new_document("a b a b a\nA".into(), "t");
    let n = doc.replace_all("a", "xy", true).unwrap();
    assert_eq!(n, 3);
    assert_eq!(doc.text(), "xy b xy b xy\nA");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "a b a b a\nA");
    assert!(!doc.is_dirty());

    let n = doc.replace_all("a", "z", false).unwrap();
    assert_eq!(n, 4);
    assert_eq!(doc.text(), "z b z b z\nz");
    assert_eq!(doc.replace_all("", "x", true).unwrap(), 0);
    assert_eq!(doc.replace_all("zzz", "x", true).unwrap(), 0);

    // Replacing with empty removes matches; still one undo step.
    let n = doc.replace_all("z", "", true).unwrap();
    assert_eq!(n, 4);
    assert_eq!(doc.text(), " b  b \n");
    doc.undo().unwrap();
    assert_eq!(doc.text(), "z b z b z\nz");

    // Highlighter stays consistent after a bulk edit.
    let mut doc2 = Document::new_document("fn a() {}\nfn b() {}\n".into(), "x.rs");
    doc2.replace_all("fn", "pub fn", true).unwrap();
    assert_eq!(doc2.text(), "pub fn a() {}\npub fn b() {}\n");
    let packed = doc2.get_tokens_packed(0, doc2.line_count());
    let lines = unpack_tokens(&packed, doc2.line_count());
    assert!(lines[0].iter().any(|t| t.2 == TokenKind::Keyword.code() as i32));
}

// ------------------------------------------------------------- fuzz/model

struct Lcg(u64);
impl Lcg {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
        self.0 >> 33
    }
    fn below(&mut self, n: usize) -> usize {
        if n == 0 {
            0
        } else {
            (self.next() as usize) % n
        }
    }
}

#[test]
fn model_fuzz_edits_undo_redo() {
    let pieces = [
        "a", "b", "fn", " ", "\n", "中", "测试", "x\ny", "{", "  ", "1", "let", "/*", "*/", "\"", "'",
        "//", "#", "<div>", "😀",
    ];
    // For the model we restrict to BMP characters so UTF-16 index == char index,
    // except emoji which we handle by converting through utf16 units.
    let mut rng = Lcg(0xC0FFEE_1234_5678);
    let mut doc = Document::new_document(String::new(), "fuzz.txt");
    let mut model = String::new();

    let mut undo_snaps: Vec<String> = Vec::new();
    let mut redo_snaps: Vec<String> = Vec::new();

    let utf16_len = |s: &str| s.encode_utf16().count();
    fn pos_to_byte(s: &str, utf16_pos: usize) -> usize {
        let mut acc = 0usize;
        for (bi, ch) in s.char_indices() {
            if acc >= utf16_pos {
                return bi;
            }
            acc += ch.len_utf16();
        }
        s.len()
    }
    let char_slice_insert = |s: &mut String, utf16_pos: usize, piece: &str| {
        let bi = pos_to_byte(s, utf16_pos);
        s.insert_str(bi, piece);
    };
    let char_slice_remove = |s: &mut String, start: usize, end: usize| {
        let b0 = pos_to_byte(s, start);
        let b1 = pos_to_byte(s, end);
        s.replace_range(b0..b1, "");
    };

    for step in 0..600 {
        doc.break_undo_group();
        let op = rng.below(100);
        let len = utf16_len(&model);
        if op < 45 {
            // insert
            let pos = rng.below(len + 1);
            // Snap to a char boundary (may not be one half-way through an emoji).
            let pos = if pos < len && !model.is_char_boundary(pos) { pos - 1 } else { pos };
            // In UTF-8 String, is_char_boundary uses byte index; compute safe position via char scanning instead:
            let pos = {
                let mut acc = 0usize;
                let mut safe = 0usize;
                for ch in model.chars() {
                    if acc + ch.len_utf16() > pos {
                        break;
                    }
                    acc += ch.len_utf16();
                    safe = acc;
                }
                safe
            };
            let piece = pieces[rng.below(pieces.len())];
            undo_snaps.push(model.clone());
            redo_snaps.clear();
            let new_pos = doc.insert(pos, piece).unwrap();
            char_slice_insert(&mut model, pos, piece);
            assert_eq!(new_pos, pos + utf16_len(piece));
            assert_eq!(doc.cursor(), new_pos);
        } else if op < 75 {
            // delete
            if len == 0 {
                continue;
            }
            let mut s = rng.below(len);
            let mut e = (s + 1 + rng.below(6)).min(len);
            // snap both to char boundaries
            let snap = |p: usize| -> usize {
                let mut acc = 0usize;
                for ch in model.chars() {
                    if acc + ch.len_utf16() > p {
                        break;
                    }
                    acc += ch.len_utf16();
                }
                acc
            };
            s = snap(s);
            e = snap(e);
            if s == e {
                continue;
            }
            undo_snaps.push(model.clone());
            redo_snaps.clear();
            doc.delete(s, e).unwrap();
            char_slice_remove(&mut model, s, e);
            assert_eq!(doc.cursor(), s);
        } else if op < 90 {
            // undo
            if let Some(prev) = undo_snaps.pop() {
                redo_snaps.push(model.clone());
                let cur = doc.undo();
                assert!(cur.is_some(), "doc could undo while model stack had a snapshot");
                model = prev;
            } else {
                assert!(doc.undo().is_none(), "doc undid without model snapshot at step {}", step);
            }
        } else {
            // redo
            if let Some(next) = redo_snaps.pop() {
                undo_snaps.push(model.clone());
                let cur = doc.redo();
                assert!(cur.is_some(), "doc could redo while model stack had a snapshot");
                model = next;
            } else {
                assert!(doc.redo().is_none(), "doc redid without model snapshot at step {}", step);
            }
        }
        assert_eq!(doc.text(), model, "mismatch at step {}", step);
        assert_eq!(doc.can_undo(), !undo_snaps.is_empty(), "can_undo mismatch at {}", step);
        assert_eq!(doc.can_redo(), !redo_snaps.is_empty(), "can_redo mismatch at {}", step);
        let cur = doc.cursor();
        assert!(cur <= utf16_len(&model), "cursor out of range at {}", step);
        // Cursor maps to a valid line/column.
        let (l, _c) = doc.pos_to_line_col(cur);
        assert!(l < doc.line_count());
    }

    // Undo everything back to empty.
    doc.break_undo_group();
    while doc.undo().is_some() {}
    assert_eq!(doc.text(), "");
    assert!(!doc.is_dirty());
}

// --------------------------------------------------------------- highlighter

fn assert_tokens_valid(lang: &str, line: &str, toks: &[(u32, u32, u8)]) {
    let units = line.encode_utf16().count() as u32;
    let mut prev_end = 0u32;
    for &(start, len, kind) in toks {
        assert!(len > 0, "{}: zero length token in {:?}", lang, line);
        assert!(
            (1..=13).contains(&kind),
            "{}: invalid kind {} in {:?}",
            lang,
            kind,
            line
        );
        assert!(start >= prev_end, "{}: overlapping/unsorted tokens in {:?}", lang, line);
        assert!(
            start + len <= units,
            "{}: token out of line bounds in {:?} ({} + {} > {})",
            lang,
            line,
            start,
            len,
            units
        );
        prev_end = start + len;
    }
}

#[test]
fn rust_line_tokens_cover_expected_categories() {
    let line = r#"pub fn main() { let s = "hello"; let n = 42; /* c */ }"#;
    let toks = tokens_of("rust", line);
    assert_tokens_valid("rust", line, &toks);
    let kinds: Vec<u8> = toks.iter().map(|t| t.2).collect();
    // Keywords: pub fn let
    let kws = slice_kind(line, &toks, TokenKind::Keyword);
    assert_eq!(kws, vec!["pub", "fn", "let", "let"]);
    assert!(kinds.contains(&TokenKind::String.code()));
    assert_eq!(slice_kind(line, &toks, TokenKind::String), vec!["\"hello\""]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Number), vec!["42"]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Comment), vec!["/* c */"]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Function), vec!["main"]);

    // Rust specifics: attribute, lifetime, macro call, raw comment nesting.
    let line = "#[derive(Debug)] struct S<'a> { x: &'a str }";
    let toks = tokens_of("rust", line);
    assert_tokens_valid("rust", line, &toks);
    assert_eq!(slice_kind(line, &toks, TokenKind::Attribute), vec!["#"]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Type), vec!["Debug", "'a", "'a", "str"]);

    let line = "println!(\"x\"); // done";
    let toks = tokens_of("rust", line);
    assert_tokens_valid("rust", line, &toks);
    assert_eq!(slice_kind(line, &toks, TokenKind::Function), vec!["println"]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Comment), vec!["// done"]);

    // Nested block comment state.
    let idx = languages::find_by_id("rust").unwrap();
    let lang = languages::language_at(idx);
    let (t1, s1) = lex_line(lang, "/* outer /* inner */ still", LexState::Normal);
    assert_eq!(s1, LexState::BlockComment(1));
    assert_eq!(t1.len(), 1);
    assert_eq!(t1[0].kind, TokenKind::Comment.code());
    let (t2, s2) = lex_line(lang, "closed */ let x = 1;", s1);
    assert_eq!(s2, LexState::Normal);
    assert_eq!(slice_kind("closed */ let x = 1;", &t2.iter().map(|t| (t.start, t.len, t.kind)).collect::<Vec<_>>(), TokenKind::Keyword), vec!["let"]);
}

#[test]
fn other_language_lexers() {
    // Python: decorator, triple-quoted string spanning lines, comment.
    let idx = languages::find_by_id("python").unwrap();
    let lang = languages::language_at(idx);
    let (toks, _st) = lex_line(lang, "@app.route(\"/\")", LexState::Normal);
    let t: Vec<_> = toks.iter().map(|t| (t.start, t.len, t.kind)).collect();
    assert_tokens_valid("python", "@app.route(\"/\")", &t);
    assert_eq!(slice_kind("@app.route(\"/\")", &t, TokenKind::Attribute), vec!["@app"]);
    assert_eq!(slice_kind("@app.route(\"/\")", &t, TokenKind::String), vec!["\"/\""]);

    let (toks, st) = lex_line(lang, "s = \"\"\"hello", LexState::Normal);
    assert_eq!(st, LexState::TripleString(b'"'));
    let t: Vec<_> = toks.iter().map(|t| (t.start, t.len, t.kind)).collect();
    assert_eq!(slice_kind("s = \"\"\"hello", &t, TokenKind::String), vec!["\"\"\"hello"]);
    let (toks, st) = lex_line(lang, "world\"\"\" + 1", st);
    assert_eq!(st, LexState::Normal);
    let t: Vec<_> = toks.iter().map(|t| (t.start, t.len, t.kind)).collect();
    assert_eq!(slice_kind("world\"\"\" + 1", &t, TokenKind::String), vec!["world\"\"\""]);
    assert_eq!(slice_kind("world\"\"\" + 1", &t, TokenKind::Number), vec!["1"]);

    // JSON: keys are Property, values are String/Number/Constant.
    let line = "{\"name\": \"endmce\", \"ok\": true, \"n\": 3}";
    let toks = tokens_of("json", line);
    assert_tokens_valid("json", line, &toks);
    let t: Vec<_> = toks.clone();
    assert_eq!(slice_kind(line, &t, TokenKind::Property), vec!["\"name\"", "\"ok\"", "\"n\""]);
    assert_eq!(slice_kind(line, &t, TokenKind::String), vec!["\"endmce\""]);
    assert_eq!(slice_kind(line, &t, TokenKind::Constant), vec!["true"]);
    assert_eq!(slice_kind(line, &t, TokenKind::Number), vec!["3"]);

    // JavaScript template literal spans lines.
    let idx = languages::find_by_id("javascript").unwrap();
    let lang = languages::language_at(idx);
    let (_, st) = lex_line(lang, "const s = `hello", LexState::Normal);
    assert_eq!(st, LexState::BacktickString);
    let (toks, st) = lex_line(lang, "world`; const y = 2;", st);
    assert_eq!(st, LexState::Normal);
    let t: Vec<_> = toks.iter().map(|t| (t.start, t.len, t.kind)).collect();
    assert_eq!(slice_kind("world`; const y = 2;", &t, TokenKind::String), vec!["world`"]);
    assert_eq!(slice_kind("world`; const y = 2;", &t, TokenKind::Keyword), vec!["const"]);

    // HTML: tag, attribute, string, comment.
    let line = "<div class=\"box\" data-id='7'><!-- hi --></div>";
    let toks = tokens_of("html", line);
    assert_tokens_valid("html", line, &toks);
    let t = toks.clone();
    assert_eq!(slice_kind(line, &t, TokenKind::Tag), vec!["div", "div"]);
    assert_eq!(slice_kind(line, &t, TokenKind::Attribute), vec!["class", "data-id"]);
    assert_eq!(slice_kind(line, &t, TokenKind::String), vec!["\"box\"", "'7'"]);
    assert_eq!(slice_kind(line, &t, TokenKind::Comment), vec!["<!-- hi -->"]);

    // Markdown.
    let line = "## Title with `code` and **bold**";
    let toks = tokens_of("markdown", line);
    assert_tokens_valid("markdown", line, &toks);
    assert_eq!(slice_kind(line, &toks, TokenKind::Heading), vec![line]);
    let line = "Use `foo()` and **now** and [link](http://x)";
    let toks = tokens_of("markdown", line);
    assert_tokens_valid("markdown", line, &toks);
    assert_eq!(slice_kind(line, &toks, TokenKind::String), vec!["`foo()`", "(http://x)"]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Keyword), vec!["**now**"]);
    assert_eq!(slice_kind(line, &toks, TokenKind::Function), vec!["[link]"]);
    // Fence state.
    let idx = languages::find_by_id("markdown").unwrap();
    let lang = languages::language_at(idx);
    let (_, st) = lex_line(lang, "```rust", LexState::Normal);
    assert!(matches!(st, LexState::MarkdownFence(b'`', 3)));
    let (toks, st2) = lex_line(lang, "let x = 1;", st);
    assert!(toks.is_empty());
    assert_eq!(st2, st);
    let (_, st3) = lex_line(lang, "```", st2);
    assert_eq!(st3, LexState::Normal);

    // C preprocessor + numbers.
    let line = "#include <stdio.h>\nint main() { int x = 0x1F + 1.5e-3; }";
    let first = line.lines().next().unwrap();
    let toks = tokens_of("c", first);
    assert_tokens_valid("c", first, &toks);
    assert_eq!(slice_kind(first, &toks, TokenKind::Attribute), vec!["#include"]);
    let second = line.lines().nth(1).unwrap();
    let toks = tokens_of("c", second);
    assert_tokens_valid("c", second, &toks);
    assert_eq!(slice_kind(second, &toks, TokenKind::Number), vec!["0x1F", "1.5e-3"]);
    assert_eq!(slice_kind(second, &toks, TokenKind::Type), vec!["int", "int"]);
}

#[test]
fn highlighter_matches_full_relex_after_edits() {
    // A Rust-ish document with multi-line constructs so state carry-over matters.
    let sample = "// header\n/* block\n still comment */\nfn main() {\n    let s = \"a\";\n    let t = \"\"\"\n}\nfn second() { let x = 1; }\n// tail\n";
    for lang_id in ["rust", "kotlin", "python", "javascript", "json", "html", "markdown", "shell", "c"] {
        let mut doc = Document::new_document(sample.to_string(), "sample");
        doc.set_language(lang_id).unwrap();
        // Force initial highlight.
        let _ = collect_all_tokens(&mut doc);

        // Edit around the document and compare incremental tokens with a fresh highlighter.
        let edits: &[(usize, &str)] = &[(5, "X"), (0, "/*"), (30, "\nlet q = 7;"), (12, "\"\"\"")];
        for (pos, text) in edits {
            let line_count = doc.line_count();
            let pos = (*pos).min(doc.len_utf16());
            doc.set_cursor(pos);
            doc.insert(pos, text).unwrap();
            let packed_inc = collect_all_tokens(&mut doc);
            let inc = unpack_tokens(&packed_inc, doc.line_count());

            // Fresh highlighter over the final text.
            let text_all = doc.text();
            let fresh_buf = TextBuffer::new(&text_all);
            let lang_idx = languages::find_by_id(lang_id).unwrap();
            let mut fresh = Highlighter::new(lang_idx);
            fresh.ensure(&fresh_buf, fresh_buf.line_count().saturating_sub(1));
            assert_eq!(inc.len(), fresh_buf.line_count(), "{} line count", lang_id);
            for line in 0..fresh_buf.line_count() {
                let want: Vec<(i32, i32, i32)> = fresh
                    .tokens_for_line(line)
                    .iter()
                    .map(|t| (t.start as i32, t.len as i32, t.kind as i32))
                    .collect();
                assert_eq!(inc[line], want, "{} line {} differs (lines before: {})", lang_id, line, line_count);
                let line_text = fresh_buf.line_text(line);
                let as_u32: Vec<(u32, u32, u8)> = want.iter().map(|t| (t.0 as u32, t.1 as u32, t.2 as u8)).collect();
                assert_tokens_valid(lang_id, &line_text, &as_u32);
            }
            // Also delete the insertion to exercise shrinking edits occasionally.
            if text.len() > 1 {
                let end = pos + text.encode_utf16().count();
                doc.delete(pos, end).unwrap();
                let packed_inc = collect_all_tokens(&mut doc);
                let inc = unpack_tokens(&packed_inc, doc.line_count());
                for line in 0..doc.line_count() {
                    let lt = doc.get_lines_joined(line, 1);
                    let as_u32: Vec<(u32, u32, u8)> = inc[line].iter().map(|t| (t.0 as u32, t.1 as u32, t.2 as u8)).collect();
                    assert_tokens_valid(lang_id, &lt, &as_u32);
                }
            }
        }
    }
}

#[test]
fn all_language_samples_produce_valid_tokens_and_never_panic() {
    let weird_inputs = [
        "",
        "   ",
        "\"\"\"",
        "'''",
        "/*",
        "*/",
        "<!--",
        "-->",
        "`",
        "\\",
        "0x",
        "1e",
        "1e-",
        "..",
        "@",
        "#",
        "#!/bin/sh",
        "'",
        "a'b'c",
        "中文标识符 = 1",
        "😀😀 // comment",
        "/* /* /*",
        "```",
        "~~~",
        "<a b='unterminated",
        "**bold",
        "`code",
        "[link](",
        "r#\"raw\"#",
        "'a 'static",
        "\t\t\t",
    ];
    for idx in 0..languages::languages().len() {
        let lang = languages::language_at(idx);
        for line in weird_inputs {
            let (toks, _state) = lex_line(lang, line, LexState::Normal);
            let t: Vec<(u32, u32, u8)> = toks.iter().map(|t| (t.start, t.len, t.kind)).collect();
            assert_tokens_valid(lang.id, line, &t);
            // Tokens must be consistent with UTF-16 offsets in the original string.
            let units: Vec<u16> = line.encode_utf16().collect();
            for tok in &toks {
                let start = tok.start as usize;
                let end = start + tok.len as usize;
                assert!(String::from_utf16(&units[start..end]).is_ok(), "{}: token splits surrogate in {:?}", lang.id, line);
            }
        }
    }
}

#[test]
fn highlighter_handles_long_document() {
    // 20k lines; mostly to prove the pipeline scales and stays correct at the tail.
    let mut text = String::new();
    for i in 0..20_000 {
        text.push_str(&format!("fn f{}(x: u32) -> u32 {{ /* c */ x + {} }}\n", i, i));
    }
    let mut doc = Document::new_document(text, "long.rs");
    assert_eq!(doc.line_count(), 20_001);
    let packed = doc.get_tokens_packed(0, doc.line_count());
    let total = unpack_tokens(&packed, doc.line_count());
    // Every line before the trailing empty line has tokens; check first/middle/last.
    for line in [0usize, 10_000, 19_999] {
        let toks = &total[line];
        assert!(!toks.is_empty(), "line {} should be highlighted", line);
        assert!(toks.iter().any(|t| t.2 == TokenKind::Function.code() as i32));
        assert!(toks.iter().any(|t| t.2 == TokenKind::Comment.code() as i32));
    }
    assert!(total[20_000].is_empty());
    // Visible-range query only touches the requested lines.
    let tail_line = doc.line_count() - 2;
    let visible = doc.get_tokens_packed(tail_line, 2);
    let v = unpack_tokens(&visible, 2);
    assert_eq!(v[0], total[tail_line]);
    // Out-of-range request returns zero-token placeholders, not a short array.
    let oob = doc.get_tokens_packed(999_999, 3);
    assert_eq!(unpack_tokens(&oob, 3), vec![vec![], vec![], vec![]]);
}

#[test]
fn syntax_state_stays_plausible_after_edit_at_top() {
    // Editing line 0 invalidates everything after it; tokens must equal a rebuild.
    let mut doc = Document::new_document("let a = 1;\nlet b = 2;\nlet c = 3;\n".into(), "a.rs");
    let before = unpack_tokens(&collect_all_tokens(&mut doc), doc.line_count());
    assert_eq!(before[2].len(), 4); // let, =, number, ;

    doc.insert(0, "/* ").unwrap();
    let after = unpack_tokens(&collect_all_tokens(&mut doc), doc.line_count());
    // Now the whole document is inside a block comment.
    for line in 0..3 {
        assert_eq!(after[line].len(), 1, "line {} should be a single comment token", line);
        assert_eq!(after[line][0].2, TokenKind::Comment.code() as i32);
    }
    // Close the comment at the end of line 0: lines 1.. are code again.
    let line0_len = doc.get_lines_joined(0, 1).encode_utf16().count() as usize;
    doc.insert(line0_len, " */").unwrap();
    let after = unpack_tokens(&collect_all_tokens(&mut doc), doc.line_count());
    assert!(after[1].iter().any(|t| t.2 == TokenKind::Keyword.code() as i32));
}

#[test]
fn selected_visible_range_matches_full_highlight() {
    let text = "fn a() {}\n// note\nlet s = \"x\";\n".repeat(50);
    let mut doc = Document::new_document(text, "x.rs");
    let full = unpack_tokens(&collect_all_tokens(&mut doc), doc.line_count());
    let first = 40usize;
    let part = unpack_tokens(&doc.get_tokens_packed(first, 7), 7);
    for k in 0..7 {
        assert_eq!(part[k], full[first + k]);
    }
}

// ------------------------------------------------------------------ search

#[test]
fn search_case_sensitive_and_insensitive() {
    let buf = TextBuffer::new("Hello hello HELLO\nhell no\n");
    let all = search::search_all(&buf, "hello", true, 100);
    assert_eq!(all, vec![search::Match { start: 6, end: 11 }]);
    let all = search::search_all(&buf, "hello", false, 100);
    assert_eq!(
        all,
        vec![
            search::Match { start: 0, end: 5 },
            search::Match { start: 6, end: 11 },
            search::Match { start: 12, end: 17 },
        ]
    );
    let limited = search::search_all(&buf, "hello", false, 2);
    assert_eq!(limited.len(), 2);
    assert!(search::search_all(&buf, "", true, 10).is_empty());
}

#[test]
fn search_unicode_and_line_breaks() {
    let buf = TextBuffer::new("开头\n中文测试，中文。\nend 中文");
    let all = search::search_all(&buf, "中文", true, 100);
    assert_eq!(all.len(), 3);
    for m in &all {
        assert_eq!(buf.slice(m.start, m.end).unwrap(), "中文");
    }
    // Query spanning a newline.
    let m = search::search_all(&buf, "测试，中", true, 10);
    assert_eq!(m.len(), 1);
    assert_eq!(buf.slice(m[0].start, m[0].end).unwrap(), "测试，中");

    let next = search::find_next(&buf, "中文", 0, true, true).unwrap();
    assert_eq!(next.start, 3);
    let next2 = search::find_next(&buf, "中文", next.end, true, true).unwrap();
    assert_eq!(buf.slice(next2.start, next2.end).unwrap(), "中文");
    let back = search::find_next(&buf, "中文", next2.start, true, false).unwrap();
    assert_eq!(back, next);
    assert!(search::find_next(&buf, "不存在", 0, true, true).is_none());
}

#[test]
fn search_crosses_rope_chunks() {
    // Build a document larger than one rope chunk (~1 KiB) with patterns at boundaries.
    let mut text = String::new();
    for i in 0..5000 {
        text.push_str(&format!("line {:05} alpha needle_{} beta\n", i, i));
    }
    let buf = TextBuffer::new(&text);
    assert!(buf.as_rope().len_bytes() > 100_000);
    let all = search::search_all(&buf, "needle_4999", true, 10);
    assert_eq!(all.len(), 1);
    assert_eq!(buf.slice(all[0].start, all[0].end).unwrap(), "needle_4999");
    let all = search::search_all(&buf, "NEEDLE_2500", false, 10);
    assert_eq!(all.len(), 1);
    assert_eq!(buf.slice(all[0].start, all[0].end).unwrap(), "needle_2500");
    // A small query repeated across chunks: every occurrence found, and none duplicated.
    let count = search::search_all(&buf, "alpha", true, 100_000).len();
    assert_eq!(count, 5000);
    // Next / previous around a chunk boundary.
    let start = search::find_next(&buf, "needle_4999", 0, true, true).unwrap();
    let prev = search::find_next(&buf, "needle_4998", start.start, true, false).unwrap();
    assert_eq!(buf.slice(prev.start, prev.end).unwrap(), "needle_4998");
}

#[test]
fn search_emoji_and_surrogates() {
    let buf = TextBuffer::new("a😀b😀c");
    let all = search::search_all(&buf, "😀", true, 10);
    assert_eq!(all.len(), 2);
    assert_eq!(buf.slice(all[0].start, all[0].end).unwrap(), "😀");
    assert_eq!(buf.slice(all[1].start, all[1].end).unwrap(), "😀");
    assert_eq!(all[0].start, 1);
    assert_eq!(all[0].end, 3);
}

// ---------------------------------------------------------------------- IO

#[test]
fn io_roundtrip_utf8_crlf() {
    let path = tmp_path("crlf.txt");
    let src = "fn main() {\r\n    中文\r\n}\r\n";
    std::fs::write(&path, src).unwrap();
    let mut doc = Document::open_file(&path).unwrap();
    assert_eq!(doc.line_count(), 4);
    assert_eq!(doc.eol(), io::Eol::CrLf);
    assert_eq!(doc.encoding_name(), "UTF-8");
    assert_eq!(doc.get_lines_joined(0, 2), "fn main() {\n    中文");
    doc.set_cursor(doc.len_utf16());
    doc.insert(doc.len_utf16(), "// end\r\n").unwrap();
    doc.save().unwrap();
    let raw = std::fs::read_to_string(&path).unwrap();
    assert_eq!(raw, format!("{}// end\r\n", src));
    let _ = std::fs::remove_file(&path);
}

#[test]
fn io_gbk_and_utf16_detection_and_bom_preservation() {
    // GBK/GB18030 (what MT Manager-style tools meet in the wild on Android).
    let (bytes, _, _) = encoding_rs::GB18030.encode("你好，世界\r\n第二行");
    let path = tmp_path("gbk.txt");
    std::fs::write(&path, &bytes).unwrap();
    let loaded = io::load_file(&path).unwrap();
    assert_eq!(loaded.text, "你好，世界\r\n第二行");
    assert_eq!(loaded.encoding.name(), encoding_rs::GB18030.name());
    assert_eq!(loaded.eol, io::Eol::CrLf);
    // Save preserves GB18030.
    let out = io::encode_text(&loaded.text, loaded.encoding, loaded.bom);
    let (decoded, _, _) = encoding_rs::GB18030.decode(&out);
    assert_eq!(decoded, "你好，世界\r\n第二行");
    assert_eq!(out, bytes.as_ref());
    let _ = std::fs::remove_file(&path);

    // UTF-16LE with BOM.
    let mut u16le = vec![0xFF, 0xFE];
    for u in "hi中".encode_utf16() {
        u16le.extend_from_slice(&u.to_le_bytes());
    }
    let path = tmp_path("u16le.txt");
    std::fs::write(&path, &u16le).unwrap();
    let loaded = io::load_file(&path).unwrap();
    assert_eq!(loaded.text, "hi中");
    assert_eq!(loaded.encoding.name(), "UTF-16LE");
    assert!(loaded.bom);
    let saved = io::encode_text(&loaded.text, loaded.encoding, loaded.bom);
    assert_eq!(saved, u16le);
    let _ = std::fs::remove_file(&path);

    // UTF-8 BOM.
    let mut u8bom = vec![0xEF, 0xBB, 0xBF];
    u8bom.extend_from_slice("abc".as_bytes());
    let loaded = io::decode_bytes(&u8bom).unwrap();
    assert_eq!(loaded.text, "abc");
    assert!(loaded.bom);
    assert_eq!(io::encode_text("abc", loaded.encoding, true), u8bom);
}

#[test]
fn io_rejects_binary_and_reports_missing_files() {
    let bad = [0x89u8, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D];
    assert!(matches!(io::decode_bytes(&bad), Err(CoreError::BinaryFile)));
    let path = tmp_path("missing_file_xyz.txt");
    let _ = std::fs::remove_file(&path);
    assert!(matches!(Document::open_file(&path), Err(CoreError::Io(_))));
}

#[test]
fn save_as_updates_path_title_and_language() {
    let src = tmp_path("source.conf");
    let dst = tmp_path("target.rs");
    std::fs::write(&src, "fn main() {}").unwrap();
    let mut doc = Document::open_file(&src).unwrap();
    assert_eq!(doc.language_id(), "plain");
    doc.save_as(&dst).unwrap();
    assert!(doc.title().ends_with("target.rs"));
    assert_eq!(doc.language_id(), "rust");
    assert!(!doc.is_dirty());
    assert!(std::fs::read_to_string(&dst).unwrap().starts_with("fn main()"));
    let _ = std::fs::remove_file(&src);
    let _ = std::fs::remove_file(&dst);
}

#[test]
fn language_detection_by_name_and_shebang() {
    assert_eq!(languages::language_at(languages::detect("main.rs", "")).id, "rust");
    assert_eq!(languages::language_at(languages::detect("Main.KT", "")).id, "kotlin");
    assert_eq!(languages::language_at(languages::detect("index.tsx", "")).id, "typescript");
    assert_eq!(languages::language_at(languages::detect("data.json", "")).id, "json");
    assert_eq!(languages::language_at(languages::detect("run.sh", "")).id, "shell");
    assert_eq!(languages::language_at(languages::detect("Makefile", "")).id, "shell");
    assert_eq!(languages::language_at(languages::detect("README.md", "")).id, "markdown");
    assert_eq!(languages::language_at(languages::detect("logo.svg", "")).id, "xml");
    assert_eq!(
        languages::language_at(languages::detect("tool", "#!/usr/bin/env python3\nprint(1)")).id,
        "python"
    );
    assert_eq!(languages::language_at(languages::detect("tool", "#!/bin/bash\necho hi")).id, "shell");
    assert_eq!(languages::language_at(languages::detect("notes.unknownext", "")).id, "plain");
    assert_eq!(languages::language_at(languages::detect("noext", "")).id, "plain");
    // Default-assembled `.Rw_Shell.mtsx` owns .ini / .txt / .template.
    assert_eq!(languages::language_at(languages::detect("unit.ini", "")).id, "rw_shell");
    assert_eq!(languages::language_at(languages::detect("UNITS.TXT", "")).id, "rw_shell");
    assert_eq!(languages::language_at(languages::detect("unit.template", "")).id, "rw_shell");
    assert_eq!(languages::language_at(languages::detect("script.Rw_Shell", "")).id, "rw_shell");
    // Every language id is unique and resolvable.
    for def in languages::languages() {
        assert!(languages::find_by_id(def.id).is_some(), "id {}", def.id);
        if def.mode != LexMode::Plain {
            assert!(!def.id.is_empty());
        }
    }
}

// ------------------------------------------------- Rusted Warfare Shell syntax

fn rw_lang() -> &'static languages::LanguageDef {
    languages::language_at(languages::find_by_id("rw_shell").unwrap())
}

fn lex_rw(line: &str) -> Vec<(usize, usize, u8)> {
    let (toks, _) = lex_line(rw_lang(), line, LexState::Normal);
    toks.iter()
        .map(|t| (t.start as usize, t.len as usize, t.kind))
        .collect()
}

fn has_token(toks: &[(usize, usize, u8)], start: usize, len: usize, kind: TokenKind) -> bool {
    toks.iter()
        .any(|&(s, l, k)| s == start && l == len && k == kind.code())
}

#[test]
fn rw_shell_matches_default_mtsx_rules() {
    // Comments, colour-literal chips, #! error lines.
    assert!(has_token(&lex_rw("# hello"), 0, 7, TokenKind::Comment));
    assert!(has_token(&lex_rw("name: tank #FFAA00"), 11, 7, TokenKind::ColorLiteral));
    assert!(has_token(&lex_rw("x: #ffffff  "), 3, 7, TokenKind::ColorLiteral));
    assert!(has_token(&lex_rw("j: # ffffff"), 3, 8, TokenKind::Comment));
    assert!(has_token(&lex_rw("#!broken"), 0, 8, TokenKind::Constant));

    // Section headers (wai) greedily cover `[ ... ]` at line start only; trailing text still lexes.
    assert!(has_token(&lex_rw("[core]"), 0, 6, TokenKind::Heading));
    assert!(has_token(&lex_rw("  [turret_NAME]  "), 2, 13, TokenKind::Heading));
    let t = lex_rw("[core] tail # c");
    assert!(has_token(&t, 0, 6, TokenKind::Heading));
    assert!(has_token(&t, 12, 3, TokenKind::Comment));
    assert!(!lex_rw("i: [core] tail").iter().any(|&(_, _, k)| k == TokenKind::Heading.code()));

    // funName at line start / after ; { |, not after ( or before assignment.
    let t = lex_rw("maxRange: 180");
    assert!(has_token(&t, 0, 8, TokenKind::Type));
    assert!(has_token(&t, 10, 3, TokenKind::Number));
    let t = lex_rw("foo; bar | baz");
    assert!(has_token(&t, 0, 3, TokenKind::Type));
    assert!(has_token(&t, 5, 3, TokenKind::Type));
    assert!(has_token(&t, 11, 3, TokenKind::Type));
    assert!(!lex_rw("foo.bar = 1").iter().any(|&(_, _, k)| k == TokenKind::Type.code()));

    // exp: $var / ${} / $() / backtick regions with MT's exact colours per sub-span.
    assert!(has_token(&lex_rw("x: $hp"), 3, 3, TokenKind::Property));
    assert!(has_token(&lex_rw("x: $1"), 3, 2, TokenKind::Property));
    let t = lex_rw("x: ${a + 1}");
    assert!(has_token(&t, 3, 1, TokenKind::Keyword)); // $
    assert!(has_token(&t, 4, 5, TokenKind::Property)); // {a + 
    assert!(has_token(&t, 9, 1, TokenKind::Number)); // 1
    assert!(has_token(&t, 10, 1, TokenKind::Property)); // }
    let t = lex_rw("x: $(add $a 10)");
    assert!(has_token(&t, 3, 1, TokenKind::Keyword)); // $
    assert!(has_token(&t, 4, 4, TokenKind::Type)); // (add
    assert!(has_token(&t, 9, 2, TokenKind::Property)); // $a
    assert!(has_token(&t, 12, 2, TokenKind::Number)); // 10
    assert!(has_token(&t, 14, 1, TokenKind::Type)); // )
    let t = lex_rw("y: `my-func $b`");
    assert!(has_token(&t, 3, 8, TokenKind::Type)); // `my-func
    assert!(has_token(&t, 12, 2, TokenKind::Property)); // $b
    assert!(has_token(&t, 14, 1, TokenKind::Type)); // closing `

    // Strings: escapes + exp inside double quotes, literal contents in single quotes.
    assert!(has_token(&lex_rw("x: \"a \\\" b\" 12"), 3, 8, TokenKind::String));
    assert!(has_token(&lex_rw("x: 'abc'"), 3, 5, TokenKind::String));
    let t = lex_rw("x: 'single $x'");
    assert!(has_token(&t, 3, 11, TokenKind::String));
    assert!(!t.iter().any(|&(_, _, k)| k == TokenKind::Property.code()));
    let t = lex_rw("x: \"a $b ${c} $(d $e)\"");
    assert!(has_token(&t, 3, 3, TokenKind::String)); // "a 
    assert!(has_token(&t, 6, 2, TokenKind::Property)); // $b
    assert!(has_token(&t, 8, 1, TokenKind::String)); // space
    assert!(has_token(&t, 9, 1, TokenKind::Keyword)); // $
    assert!(has_token(&t, 10, 3, TokenKind::Property)); // {c}
    assert!(has_token(&t, 13, 1, TokenKind::String)); // space
    assert!(has_token(&t, 14, 1, TokenKind::Keyword)); // $
    assert!(has_token(&t, 15, 2, TokenKind::Type)); // (d
    assert!(has_token(&t, 18, 2, TokenKind::Property)); // $e
    assert!(has_token(&t, 20, 1, TokenKind::Type)); // )
    assert!(has_token(&t, 21, 1, TokenKind::String)); // closing "

    // Triple-quoted string carries state across lines and still highlights exp inside.
    let (t1, st) = lex_line(rw_lang(), "x: \"\"\"hello $v", LexState::Normal);
    assert!(t1.iter().any(|t| t.kind == TokenKind::String.code()));
    assert!(t1.iter().any(|t| t.kind == TokenKind::Property.code()));
    assert_eq!(st, LexState::TripleString(b'"'));
    let (t2, st) = lex_line(rw_lang(), "world ${a}", st);
    assert!(t2.iter().any(|t| t.kind == TokenKind::String.code()));
    assert!(t2.iter().any(|t| t.kind == TokenKind::Property.code()));
    assert_eq!(st, LexState::TripleString(b'"'));
    let (t3, st) = lex_line(rw_lang(), "end\"\"\" # tail", st);
    assert_eq!(st, LexState::Normal);
    assert!(t3.iter().any(|t| t.kind == TokenKind::String.code()));
    assert!(t3.iter().any(|t| t.kind == TokenKind::Comment.code()));

    // Single-quoted string without a closing quote runs to the end of the document (RwSingleString).
    let (t1, st) = lex_line(rw_lang(), "d: 'unclosed $x", LexState::Normal);
    assert_eq!(st, LexState::RwSingleString);
    assert!(t1.iter().any(|t| t.kind == TokenKind::String.code()));
    assert!(!t1.iter().any(|t| t.kind == TokenKind::Property.code()));
    let (t2, st) = lex_line(rw_lang(), "e: 123 $hp", st);
    assert_eq!(st, LexState::RwSingleString);
    assert!(t2.iter().all(|t| t.kind == TokenKind::String.code()));

    // Keywords, function definitions, calls and paren regions.
    let t = lex_rw("if $x then done");
    assert!(has_token(&t, 0, 2, TokenKind::Keyword));
    assert!(has_token(&t, 3, 2, TokenKind::Property));
    assert!(has_token(&t, 6, 4, TokenKind::Keyword));
    assert!(has_token(&t, 11, 4, TokenKind::Keyword));
    let t = lex_rw("function my-Func(a, b) {");
    assert!(has_token(&t, 0, 8, TokenKind::Keyword));
    assert!(has_token(&t, 9, 7, TokenKind::Function));
    assert!(!t.iter().any(|&(s, _, k)| s > 16 && k == TokenKind::Type.code()));
    // `if (...)` paren region is plain (no number inside); `then` after it is a keyword.
    let t = lex_rw("if (x > 0) then");
    assert!(has_token(&t, 0, 2, TokenKind::Keyword));
    assert!(has_token(&t, 11, 4, TokenKind::Keyword));
    assert!(!t.iter().any(|&(_, _, k)| k == TokenKind::Number.code()));
    // Line-start call: `foo(` is funDefName, arguments continue with top-level rules.
    let t = lex_rw("foo(1, \"s\", $v)");
    assert!(has_token(&t, 0, 3, TokenKind::Function));
    assert!(has_token(&t, 4, 1, TokenKind::Number));
    assert!(has_token(&t, 7, 3, TokenKind::String));
    assert!(has_token(&t, 12, 2, TokenKind::Property));
    // Mid-line call: the shell region consumes `foo(...)` as plain text.
    let t = lex_rw("x_ = foo(1, \"s\", $v)");
    assert!(!t.iter().any(|&(_, _, k)| {
        matches!(k, 4 | 5 | 13) // String / Number / Property
    }));
    // Unmatched `name(` falls through to the red error rule.
    assert!(has_token(&lex_rw("x = bar("), 4, 4, TokenKind::Tag));

    // Line continuation suppresses start-of-line funName on the next line.
    let (_, st) = lex_line(rw_lang(), "foo \\", LexState::Normal);
    assert_eq!(st, LexState::RwContinued);
    let (t, st) = lex_line(rw_lang(), "bar: 1", st);
    assert_eq!(st, LexState::Normal);
    assert!(!t.iter().any(|x| x.kind == TokenKind::Type.code()));
    assert!(t.iter().any(|x| x.start == 5 && x.len == 1 && x.kind == TokenKind::Number.code()));
}

#[test]
fn rw_shell_multiline_select_inside_triple_string_is_not_error() {
    // Real mod code (`.生存竞技5_G1_标准版.rwmod`): `select(...)` arguments split
    // across lines inside a `"""..."""` value must not produce red Tag tokens.
    let (t0, mut st) = lex_line(rw_lang(), "showMessageToPlayer:\"\"\"", LexState::Normal);
    assert_eq!(st, LexState::TripleString(b'"'));
    assert!(t0.iter().any(|t| t.kind == TokenKind::String.code()));
    for line in [
        "正在(%{select(activeWaypointTarget.tags(includes='玩家单位')",
        ",select(activeWaypointTarget.tags(includes='物品单位') and ",
        "distanceBetween(activeWaypointTarget,self)<self.resource.拾取距离",
        ",'获取/拾取'+activeWaypointTarget",
        ",'拾取范围不够'))})\"\"\"",
    ] {
        let (toks, next) = lex_line(rw_lang(), line, st);
        assert!(
            !toks.iter().any(|t| t.kind == TokenKind::Tag.code() || t.kind == TokenKind::Constant.code()),
            "unexpected red error token on triple-string line: {line:?} -> {toks:?}"
        );
        st = next;
    }
    assert_eq!(st, LexState::Normal);

    // Triple-string opening line with an unmatched `name(` continues as string.
    let (t1, st) = lex_line(
        rw_lang(),
        "teleportTo:\"\"\"createMarker(",
        LexState::Normal,
    );
    assert_eq!(st, LexState::TripleString(b'"'));
    assert!(!t1.iter().any(|t| t.kind == TokenKind::Tag.code()));
    let (t2, st) = lex_line(
        rw_lang(),
        "(memory.count%(${w}))*1000+select(game.mapWidth%1000>0,(game.mapWidth%1000)/2,500)",
        st,
    );
    assert!(!t2.iter().any(|t| t.kind == TokenKind::Tag.code()));
    let (t3, st) = lex_line(
        rw_lang(),
        ",int(memory.count/(${w}))*1000+select((game.mapHeight%1000)>0,(game.mapHeight%1000)/2,500))\"\"\"",
        st,
    );
    assert_eq!(st, LexState::Normal);
    assert!(!t3.iter().any(|t| t.kind == TokenKind::Tag.code()));

    // Opening-paren grouping across lines inside triple strings also stays plain.
    let (_, st) = lex_line(rw_lang(), "basePosition:\"\"\"getOffsetRelative", LexState::Normal);
    let (t4, _) = lex_line(rw_lang(), "(height=22+select(self.isInWater,-13,0)", st);
    assert!(!t4.iter().any(|t| t.kind == TokenKind::Tag.code()));

    // `#!` marker lines keep the syntax-definition error/diagnostic style.
    assert!(has_token(&lex_rw("#!获取守护使用条件"), 0, 10, TokenKind::Constant));
}

#[test]
fn rw_shell_incremental_matches_full_after_edits() {
    use endmce_core::document::Document;
    let mut doc = Document::new_document(
        "[core]\nname: tank\nx: $(add ${a} 10)\n\"\"\"multi\nline\"\"\"\nif $x then done\n".to_string(),
        "unit.ini",
    );
    assert_eq!(doc.language_id(), "rw_shell");
    let full = collect_all_tokens(&mut doc);
    doc.insert(21, "y: `foo $b`\n").unwrap();
    // Incremental path (Highlighter cache inside Document) must match a fresh
    // full re-lex of the edited text.
    let inc = collect_all_tokens(&mut doc);
    let mut doc2 = Document::new_document(doc.text(), "unit.ini");
    let fresh = collect_all_tokens(&mut doc2);
    assert_eq!(inc, fresh);
    assert!(!full.is_empty());
}

// ---------------------------------------------------- highlighting hard limits

#[test]
fn highlighting_absolute_limits_are_enforced() {
    // 1) Lines above 64 KiB UTF-8 are never tokenized (plain, O(1) reject).
    let huge_line = "if ".repeat(MAX_HIGHLIGHT_LINE_UTF8_BYTES); // 3 * 64 KiB
    assert!(huge_line.len() > MAX_HIGHLIGHT_LINE_UTF8_BYTES);
    let (toks, st) = lex_line(languages::language_at(languages::find_by_id("rust").unwrap()), &huge_line, LexState::Normal);
    assert!(toks.is_empty());
    assert_eq!(st, LexState::Normal);
    // A line exactly at the limit still tokenizes, but stops at 4096 tokens.
    let edge = "if ".repeat(MAX_HIGHLIGHT_LINE_UTF8_BYTES / 3);
    let (toks, _) = lex_line(languages::language_at(languages::find_by_id("rust").unwrap()), &edge, LexState::Normal);
    assert_eq!(toks.len(), MAX_TOKENS_PER_LINE);

    // 2) Token budget: a document with > MAX_HIGHLIGHT_TOKENS potential tokens
    //    stops filling the cache at the absolute budget.
    let line = "if ".repeat(1000); // 3000 bytes, 1000 keyword tokens
    let lines = (MAX_HIGHLIGHT_TOKENS / 1000) + 50;
    let mut body = String::with_capacity(lines * (line.len() + 1));
    for _ in 0..lines {
        body.push_str(&line);
        body.push('\n');
    }
    let buf = TextBuffer::new(&body);
    let mut hl = Highlighter::new(languages::find_by_id("rust").unwrap());
    hl.ensure(&buf, lines - 1);
    assert!(hl.cached_token_count() <= MAX_HIGHLIGHT_TOKENS);
    assert_eq!(hl.cached_token_count(), MAX_HIGHLIGHT_TOKENS);
    assert!(hl.valid_lines() < lines);

    // 3) Line-count cap: even a file with more than MAX_HIGHLIGHT_LINES lines
    //    only ever caches MAX_HIGHLIGHT_LINES lines.
    let mut many = String::with_capacity((MAX_HIGHLIGHT_LINES + 10) * 2);
    for _ in 0..(MAX_HIGHLIGHT_LINES + 10) {
        many.push_str("x\n");
    }
    let buf = TextBuffer::new(&many);
    let mut hl = Highlighter::new(languages::find_by_id("rw_shell").unwrap());
    hl.ensure(&buf, MAX_HIGHLIGHT_LINES + 9);
    assert_eq!(hl.valid_lines(), MAX_HIGHLIGHT_LINES);
    assert!(hl.cached_token_count() <= MAX_HIGHLIGHT_TOKENS);

    // 4) File-size ceiling: a sparse file above 256 MiB is rejected before read.
    assert_eq!(io::MAX_FILE_BYTES, 256 * 1024 * 1024);
    let big = tmp_path("too_large.bin");
    let f = std::fs::File::create(&big).unwrap();
    f.set_len(io::MAX_FILE_BYTES + 1).unwrap();
    drop(f);
    assert!(matches!(Document::open_file(&big), Err(CoreError::TooLarge { .. })));
    let _ = std::fs::remove_file(&big);
}


#[test]
fn max_line_cells_tracks_longest_line_across_document() {
    let mut doc = Document::new_document(
        "short\n\tindent\n中文宽字符\nabc\n".to_string(),
        "width.ini",
    );
    // tabs=4: line2 = 4 + 6 = 10; line3 = 5 CJK * 2 = 10; line1 = 5.
    assert_eq!(doc.max_line_cells(4), 10);
    // tab width is part of the cache key.
    assert_eq!(doc.max_line_cells(8), 14);
    assert_eq!(doc.max_line_cells(4), 10);
    // Editing a line far beyond the first screen updates the maximum.
    let tail = doc.line_col_to_pos(4, 0);
    doc.insert(tail, "x".repeat(300).as_str()).unwrap();
    assert_eq!(doc.max_line_cells(4), 300);
    // Undo restores the previous maximum (revision-aware cache).
    doc.undo().unwrap();
    assert_eq!(doc.max_line_cells(4), 10);
    // Redo returns to the edited maximum.
    doc.redo().unwrap();
    assert_eq!(doc.max_line_cells(4), 300);
    // Trailing newline creates an empty final line and does not inflate width.
    doc.insert(tail + 300, "\r\n").unwrap();
    assert_eq!(doc.max_line_cells(4), 300);
}
