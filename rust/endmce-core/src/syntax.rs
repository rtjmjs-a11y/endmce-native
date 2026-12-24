use crate::buffer::TextBuffer;
use crate::languages::{language_at, languages, LanguageDef, LexMode};

/// Token categories shared with the Kotlin renderer (numeric codes are part of the ABI).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
#[repr(u8)]
pub enum TokenKind {
    Keyword = 1,
    Type = 2,
    Function = 3,
    String = 4,
    Number = 5,
    Comment = 6,
    Operator = 7,
    Punctuation = 8,
    Constant = 9,
    Attribute = 10,
    Tag = 11,
    Heading = 12,
    Property = 13,
}

impl TokenKind {
    pub fn code(self) -> u8 {
        self as u8
    }
}

/// Hard upper bounds for syntax highlighting (enforced, and covered by tests in
/// `tests/engine_tests.rs` plus the release-mode stress report in README).
///
/// Together these make the highlighter's worst-case cost strictly bounded even
/// for adversarial files:
/// * a line longer than [`MAX_HIGHLIGHT_LINE_UTF8_BYTES`] is not tokenized;
/// * a line produces at most [`MAX_TOKENS_PER_LINE`] tokens;
/// * at most [`MAX_HIGHLIGHT_LINES`] lines and [`MAX_HIGHLIGHT_TOKENS`] tokens are
///   cached per document — lines beyond that are rendered plain.
pub const MAX_HIGHLIGHT_LINE_UTF8_BYTES: usize = 64 * 1024;
pub const MAX_TOKENS_PER_LINE: usize = 4096;
pub const MAX_HIGHLIGHT_LINES: usize = 200_000;
pub const MAX_HIGHLIGHT_TOKENS: usize = 2_000_000;

/// A highlighted span inside one line, in UTF-16 units relative to the line start.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Token {
    pub start: u32,
    pub len: u32,
    pub kind: u8,
}

/// Lexer state carried from the end of one line to the start of the next.
/// Must stay small, `Copy` and comparable: convergence checks rely on equality.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub enum LexState {
    #[default]
    Normal,
    /// Inside a `/* ... */` comment; depth > 1 only for languages with nested comments.
    BlockComment(u16),
    /// Inside a multi-line string delimited by three quote chars (byte value stored).
    TripleString(u8),
    /// Inside a backtick template string (JavaScript / Go).
    BacktickString,
    /// Inside an HTML/XML `<!-- ... -->` comment.
    MarkupComment,
    /// Inside an HTML/XML tag (between `<name` and `>`).
    MarkupTag,
    /// Inside a Markdown fenced code block: (fence char byte, fence length).
    MarkdownFence(u8, u8),
}

struct Ctx<'a> {
    line: &'a str,
    chars: Vec<char>,
    /// Byte offset of each char (plus a sentinel at the end).
    bytes: Vec<u32>,
    /// UTF-16 offset of each char (plus a sentinel at the end).
    utf16: Vec<u32>,
    tokens: Vec<Token>,
}

impl<'a> Ctx<'a> {
    fn new(line: &'a str) -> Self {
        let mut chars = Vec::new();
        let mut bytes = Vec::new();
        let mut utf16 = Vec::new();
        let mut b = 0u32;
        let mut u = 0u32;
        for ch in line.chars() {
            chars.push(ch);
            bytes.push(b);
            utf16.push(u);
            b += ch.len_utf8() as u32;
            u += ch.len_utf16() as u32;
        }
        bytes.push(b);
        utf16.push(u);
        Self {
            line,
            chars,
            bytes,
            utf16,
            tokens: Vec::new(),
        }
    }

    fn len(&self) -> usize {
        self.chars.len()
    }

    fn starts(&self, i: usize, pat: &str) -> bool {
        let mut j = i;
        for pc in pat.chars() {
            if j >= self.chars.len() || self.chars[j] != pc {
                return false;
            }
            j += 1;
        }
        true
    }

    fn starts_chars(&self, i: usize, pat: &[char]) -> bool {
        if i + pat.len() > self.chars.len() {
            return false;
        }
        self.chars[i..i + pat.len()] == *pat
    }

    fn word(&self, a: usize, b: usize) -> &'a str {
        &self.line[self.bytes[a] as usize..self.bytes[b] as usize]
    }

    fn push(&mut self, kind: TokenKind, a: usize, b: usize) {
        if b <= a {
            return;
        }
        let start = self.utf16[a.min(self.chars.len())];
        let end = self.utf16[b.min(self.chars.len())];
        if end <= start {
            return;
        }
        let code = kind.code();
        if let Some(last) = self.tokens.last_mut() {
            if last.kind == code && last.start + last.len == start {
                last.len = end - last.start;
                return;
            }
        }
        // Absolute per-line token cap: pathological input degrades to plain text.
        if self.tokens.len() >= MAX_TOKENS_PER_LINE {
            return;
        }
        self.tokens.push(Token {
            start,
            len: end - start,
            kind: code,
        });
    }
}

fn is_ident_start(c: char) -> bool {
    c.is_alphabetic() || c == '_' || c == '$'
}

fn is_ident_cont(c: char) -> bool {
    c.is_alphanumeric() || c == '_' || c == '$'
}

fn is_operator_char(c: char) -> bool {
    matches!(
        c,
        '+' | '-' | '*' | '/' | '%' | '=' | '<' | '>' | '!' | '&' | '|' | '^' | '~' | '?' | ':'
    )
}

fn is_punct_char(c: char) -> bool {
    matches!(c, '(' | ')' | '[' | ']' | '{' | '}' | ';' | ',' | '.' | '\\')
}

fn is_screaming(word: &str) -> bool {
    if word.len() < 2 {
        return false;
    }
    let mut has_alpha = false;
    for c in word.chars() {
        if c.is_ascii_uppercase() {
            has_alpha = true;
        } else if c.is_ascii_digit() || c == '_' {
            // allowed
        } else {
            return false;
        }
    }
    has_alpha
}

/// Lex one line given the state at its start. Never panics, always terminates,
/// and every emitted token lies inside the line's UTF-16 range.
pub fn lex_line(lang: &LanguageDef, line: &str, start: LexState) -> (Vec<Token>, LexState) {
    if lang.mode == LexMode::Plain {
        return (Vec::new(), LexState::Normal);
    }
    // O(1) hard cap: extremely long lines (minified data, single-line dumps)
    // are rendered plain instead of spending unbounded time/memory tokenizing.
    if line.len() > MAX_HIGHLIGHT_LINE_UTF8_BYTES {
        return (Vec::new(), LexState::Normal);
    }
    match lang.mode {
        LexMode::Plain => (Vec::new(), LexState::Normal),
        LexMode::Code => lex_code(lang, line, start),
        LexMode::Markup => lex_markup(line, start),
        LexMode::Markdown => lex_markdown(line, start),
        LexMode::RwShell => lex_rw_shell(line, start),
    }
}

fn scan_block_comment(
    cx: &Ctx,
    mut j: usize,
    mut depth: u16,
    open: &[char],
    close: &[char],
    nested: bool,
) -> (usize, u16, bool) {
    let n = cx.len();
    while j < n {
        if nested && cx.starts_chars(j, open) {
            depth = depth.saturating_add(1);
            j += open.len();
            continue;
        }
        if cx.starts_chars(j, close) {
            j += close.len();
            depth = depth.saturating_sub(1);
            if depth == 0 {
                return (j, 0, true);
            }
            continue;
        }
        j += 1;
    }
    (n, depth, false)
}

fn scan_until_triple(cx: &Ctx, mut j: usize, q: char) -> (usize, bool) {
    let n = cx.len();
    while j < n {
        if cx.chars[j] == '\\' && j + 1 < n {
            j += 2;
            continue;
        }
        if cx.chars[j] == q
            && j + 2 < n
            && cx.chars[j + 1] == q
            && cx.chars[j + 2] == q
        {
            return (j + 3, true);
        }
        j += 1;
    }
    (n, false)
}

fn scan_until_backtick(cx: &Ctx, mut j: usize) -> (usize, bool) {
    let n = cx.len();
    while j < n {
        if cx.chars[j] == '\\' && j + 1 < n {
            j += 2;
            continue;
        }
        if cx.chars[j] == '`' {
            return (j + 1, true);
        }
        j += 1;
    }
    (n, false)
}

fn lex_code(lang: &LanguageDef, line: &str, start: LexState) -> (Vec<Token>, LexState) {
    let mut cx = Ctx::new(line);
    let n = cx.len();
    let mut i = 0usize;
    let mut st = match start {
        LexState::BlockComment(d) => LexState::BlockComment(d),
        LexState::TripleString(q) => LexState::TripleString(q),
        LexState::BacktickString => LexState::BacktickString,
        _ => LexState::Normal,
    };
    let open_chars: Vec<char> = lang
        .block_comment
        .map(|c| c.0.chars().collect())
        .unwrap_or_default();
    let close_chars: Vec<char> = lang
        .block_comment
        .map(|c| c.1.chars().collect())
        .unwrap_or_default();

    while i < n {
        match st {
            LexState::BlockComment(depth) => {
                if open_chars.is_empty() || close_chars.is_empty() {
                    st = LexState::Normal;
                    continue;
                }
                let (end, new_depth, closed) = scan_block_comment(
                    &cx,
                    i,
                    depth,
                    &open_chars,
                    &close_chars,
                    lang.nested_block_comment,
                );
                cx.push(TokenKind::Comment, i, end);
                i = end;
                st = if closed {
                    LexState::Normal
                } else {
                    LexState::BlockComment(new_depth.max(1))
                };
            }
            LexState::TripleString(q) => {
                let (end, closed) = scan_until_triple(&cx, i, q as char);
                cx.push(TokenKind::String, i, end);
                i = end;
                if closed {
                    st = LexState::Normal;
                }
            }
            LexState::BacktickString => {
                let (end, closed) = scan_until_backtick(&cx, i);
                cx.push(TokenKind::String, i, end);
                i = end;
                if closed {
                    st = LexState::Normal;
                }
            }
            _ => {
                let c = cx.chars[i];
                if c.is_whitespace() {
                    i += 1;
                    continue;
                }

                // Line comments.
                if lang.line_comments.iter().any(|lc| cx.starts(i, lc)) {
                    cx.push(TokenKind::Comment, i, n);
                    i = n;
                    continue;
                }

                // Block comment open: scan inline so the opener itself is not
                // mistaken for a nested opener / closing delimiter.
                if let Some((open, _)) = lang.block_comment {
                    if cx.starts(i, open) {
                        let open_len = open.chars().count();
                        let (end, depth, closed) = scan_block_comment(
                            &cx,
                            i + open_len,
                            1,
                            &open_chars,
                            &close_chars,
                            lang.nested_block_comment,
                        );
                        cx.push(TokenKind::Comment, i, end);
                        i = end;
                        if !closed {
                            st = LexState::BlockComment(depth.max(1));
                        }
                        continue;
                    }
                }

                // Multi-line / special string openers (scan inline, skip the opener).
                if lang.triple_quotes {
                    if cx.starts(i, "\"\"\"") {
                        let (end, closed) = scan_until_triple(&cx, i + 3, '"');
                        cx.push(TokenKind::String, i, end);
                        i = end;
                        if !closed {
                            st = LexState::TripleString(b'"');
                        }
                        continue;
                    }
                    if cx.starts(i, "'''") {
                        let (end, closed) = scan_until_triple(&cx, i + 3, '\'');
                        cx.push(TokenKind::String, i, end);
                        i = end;
                        if !closed {
                            st = LexState::TripleString(b'\'');
                        }
                        continue;
                    }
                }
                if lang.backtick_strings && c == '`' {
                    let (end, closed) = scan_until_backtick(&cx, i + 1);
                    cx.push(TokenKind::String, i, end);
                    i = end;
                    if !closed {
                        st = LexState::BacktickString;
                    }
                    continue;
                }

                // Double-quoted string (single line).
                if c == '"' {
                    let mut j = i + 1;
                    while j < n {
                        let d = cx.chars[j];
                        if d == '\\' {
                            j += 2;
                            continue;
                        }
                        if d == '"' {
                            j += 1;
                            break;
                        }
                        j += 1;
                    }
                    let j = j.min(n);
                    let kind = if lang.json_keys {
                        let next = (j..n).find(|&k| !cx.chars[k].is_whitespace()).map(|k| cx.chars[k]);
                        if next == Some(':') {
                            TokenKind::Property
                        } else {
                            TokenKind::String
                        }
                    } else {
                        TokenKind::String
                    };
                    cx.push(kind, i, j);
                    i = j;
                    continue;
                }

                // Single quote: lifetime / char literal / string.
                if c == '\'' {
                    let mut lifetime = false;
                    if lang.rust_lifetimes {
                        let next = if i + 1 < n { Some(cx.chars[i + 1]) } else { None };
                        match next {
                            Some('\\') => lifetime = false,
                            Some('\'') => lifetime = false,
                            Some(ch) if is_ident_start(ch) => {
                                // 'a' is a char literal, 'a_b or 'a is a lifetime.
                                let is_char_lit = i + 2 < n && cx.chars[i + 2] == '\'';
                                lifetime = !is_char_lit;
                            }
                            _ => lifetime = false,
                        }
                    }
                    if lifetime {
                        let mut j = i + 1;
                        while j < n && is_ident_cont(cx.chars[j]) {
                            j += 1;
                        }
                        cx.push(TokenKind::Type, i, j);
                        i = j;
                        continue;
                    }
                    if lang.single_quote_strings || lang.rust_lifetimes {
                        let mut j = i + 1;
                        while j < n {
                            let d = cx.chars[j];
                            if d == '\\' {
                                j += 2;
                                continue;
                            }
                            if d == '\'' {
                                j += 1;
                                break;
                            }
                            j += 1;
                        }
                        let j = j.min(n);
                        cx.push(TokenKind::String, i, j);
                        i = j;
                        continue;
                    }
                    cx.push(TokenKind::Punctuation, i, i + 1);
                    i += 1;
                    continue;
                }

                // Numbers.
                if c.is_ascii_digit()
                    || (c == '.' && i + 1 < n && cx.chars[i + 1].is_ascii_digit())
                {
                    let mut j = i;
                    if cx.chars[j] == '.' {
                        j += 1;
                    }
                    while j < n {
                        let d = cx.chars[j];
                        if d.is_ascii_alphanumeric() || d == '_' {
                            j += 1;
                            if matches!(d, 'e' | 'E' | 'p' | 'P')
                                && j < n
                                && (cx.chars[j] == '+' || cx.chars[j] == '-')
                            {
                                j += 1;
                            }
                        } else if d == '.' && j + 1 < n && cx.chars[j + 1].is_ascii_digit() {
                            j += 1;
                        } else {
                            break;
                        }
                    }
                    cx.push(TokenKind::Number, i, j);
                    i = j;
                    continue;
                }

                // Identifiers / keywords.
                if is_ident_start(c) {
                    let mut j = i + 1;
                    while j < n && is_ident_cont(cx.chars[j]) {
                        j += 1;
                    }
                    let word = cx.word(i, j);
                    let next_idx = (j..n).find(|&k| !cx.chars[k].is_whitespace());
                    let next_nonspace = next_idx.map(|k| cx.chars[k]);
                    let after_next = next_idx.and_then(|k| (k + 1..n).find(|&m| !cx.chars[m].is_whitespace()));
                    let is_macro_call = lang.macro_bang
                        && next_nonspace == Some('!')
                        && after_next
                            .map(|m| matches!(cx.chars[m], '(' | '[' | '{'))
                            .unwrap_or(false);
                    let prev_nonspace = (0..i)
                        .rev()
                        .find(|&k| !cx.chars[k].is_whitespace())
                        .map(|k| cx.chars[k]);
                    let kind = if lang.keywords.contains(word) {
                        Some(TokenKind::Keyword)
                    } else if lang.constants.contains(word) {
                        Some(TokenKind::Constant)
                    } else if lang.types.contains(word) {
                        Some(TokenKind::Type)
                    } else if next_nonspace == Some('(') || is_macro_call {
                        Some(TokenKind::Function)
                    } else if lang.property_after_dot && prev_nonspace == Some('.') {
                        Some(TokenKind::Property)
                    } else if lang.uppercase_constants && is_screaming(word) {
                        Some(TokenKind::Constant)
                    } else {
                        None
                    };
                    if let Some(k) = kind {
                        cx.push(k, i, j);
                    }
                    i = j;
                    continue;
                }

                // Decorators / annotations: @foo
                if lang.decorators && c == '@' {
                    let mut j = i + 1;
                    while j < n && is_ident_cont(cx.chars[j]) {
                        j += 1;
                    }
                    if j > i + 1 {
                        cx.push(TokenKind::Attribute, i, j);
                        i = j;
                    } else {
                        cx.push(TokenKind::Punctuation, i, i + 1);
                        i += 1;
                    }
                    continue;
                }

                // Rust attributes: #[...] and #![...]
                if lang.hash_attributes && c == '#' {
                    if i + 1 < n && cx.chars[i + 1] == '[' {
                        cx.push(TokenKind::Attribute, i, i + 1);
                        i += 1;
                        continue;
                    }
                    if i + 2 < n && cx.chars[i + 1] == '!' && cx.chars[i + 2] == '[' {
                        cx.push(TokenKind::Attribute, i, i + 2);
                        i += 2;
                        continue;
                    }
                }

                // C/C++ preprocessor directive at line start.
                if lang.c_preprocessor
                    && c == '#'
                    && cx.chars[..i].iter().all(|ch| ch.is_whitespace())
                {
                    let mut j = i + 1;
                    while j < n && (cx.chars[j] == ' ' || cx.chars[j] == '\t') {
                        j += 1;
                    }
                    let name_start = j;
                    while j < n && is_ident_cont(cx.chars[j]) {
                        j += 1;
                    }
                    if j > name_start {
                        cx.push(TokenKind::Attribute, i, j);
                        i = j;
                    } else {
                        cx.push(TokenKind::Attribute, i, i + 1);
                        i += 1;
                    }
                    continue;
                }

                if is_operator_char(c) {
                    cx.push(TokenKind::Operator, i, i + 1);
                    i += 1;
                    continue;
                }
                if is_punct_char(c) {
                    cx.push(TokenKind::Punctuation, i, i + 1);
                    i += 1;
                    continue;
                }
                i += 1;
            }
        }
    }
    (cx.tokens, st)
}

fn lex_markup(line: &str, start: LexState) -> (Vec<Token>, LexState) {
    let mut cx = Ctx::new(line);
    let n = cx.len();
    let mut i = 0usize;
    let mut st = match start {
        LexState::MarkupComment => LexState::MarkupComment,
        LexState::MarkupTag => LexState::MarkupTag,
        _ => LexState::Normal,
    };

    while i < n {
        match st {
            LexState::MarkupComment => {
                let mut j = i;
                let mut closed = false;
                while j < n {
                    if cx.starts(j, "-->") {
                        j += 3;
                        closed = true;
                        break;
                    }
                    j += 1;
                }
                cx.push(TokenKind::Comment, i, j);
                i = j;
                if closed {
                    st = LexState::Normal;
                }
            }
            LexState::MarkupTag => {
                let c = cx.chars[i];
                if c.is_whitespace() {
                    i += 1;
                    continue;
                }
                if c == '>' {
                    cx.push(TokenKind::Punctuation, i, i + 1);
                    i += 1;
                    st = LexState::Normal;
                    continue;
                }
                if c == '/' && i + 1 < n && cx.chars[i + 1] == '>' {
                    cx.push(TokenKind::Punctuation, i, i + 2);
                    i += 2;
                    st = LexState::Normal;
                    continue;
                }
                if c == '=' {
                    cx.push(TokenKind::Operator, i, i + 1);
                    i += 1;
                    continue;
                }
                if c == '"' || c == '\'' {
                    let q = c;
                    let mut j = i + 1;
                    while j < n {
                        if cx.chars[j] == q {
                            j += 1;
                            break;
                        }
                        j += 1;
                    }
                    cx.push(TokenKind::String, i, j);
                    i = j;
                    continue;
                }
                if c.is_alphanumeric() || c == '_' || c == '-' || c == ':' || c == '.' {
                    let mut j = i + 1;
                    while j < n
                        && (cx.chars[j].is_alphanumeric()
                            || cx.chars[j] == '_'
                            || cx.chars[j] == '-'
                            || cx.chars[j] == ':'
                            || cx.chars[j] == '.')
                    {
                        j += 1;
                    }
                    cx.push(TokenKind::Attribute, i, j);
                    i = j;
                    continue;
                }
                cx.push(TokenKind::Punctuation, i, i + 1);
                i += 1;
            }
            _ => {
                let c = cx.chars[i];
                if c == '<' {
                    if cx.starts(i, "<!--") {
                        st = LexState::MarkupComment;
                        continue;
                    }
                    cx.push(TokenKind::Punctuation, i, i + 1);
                    i += 1;
                    let mut doctype = false;
                    if i < n && cx.chars[i] == '/' {
                        cx.push(TokenKind::Punctuation, i, i + 1);
                        i += 1;
                    } else if i < n && (cx.chars[i] == '!' || cx.chars[i] == '?') {
                        cx.push(TokenKind::Punctuation, i, i + 1);
                        i += 1;
                        doctype = true;
                    }
                    let name_start = i;
                    while i < n
                        && (cx.chars[i].is_alphanumeric()
                            || cx.chars[i] == '_'
                            || cx.chars[i] == '-'
                            || cx.chars[i] == ':')
                    {
                        i += 1;
                    }
                    if i > name_start {
                        cx.push(
                            if doctype {
                                TokenKind::Keyword
                            } else {
                                TokenKind::Tag
                            },
                            name_start,
                            i,
                        );
                    }
                    st = LexState::MarkupTag;
                    continue;
                }
                i += 1;
            }
        }
    }
    (cx.tokens, st)
}

fn lex_markdown(line: &str, start: LexState) -> (Vec<Token>, LexState) {
    let mut cx = Ctx::new(line);
    let n = cx.len();

    if let LexState::MarkdownFence(fc, flen) = start {
        let mut k = 0;
        while k < n && (cx.chars[k] == ' ' || cx.chars[k] == '\t') {
            k += 1;
        }
        let mut m = k;
        while m < n && cx.chars[m] == fc as char {
            m += 1;
        }
        let rest_ok = cx.chars[m..].iter().all(|c| c.is_whitespace());
        if m - k >= flen as usize && rest_ok {
            cx.push(TokenKind::Keyword, k, n);
            return (cx.tokens, LexState::Normal);
        }
        return (cx.tokens, start);
    }

    // Leading indentation.
    let mut s = 0;
    while s < n && cx.chars[s] == ' ' {
        s += 1;
    }

    // Heading.
    if s < n && cx.chars[s] == '#' {
        let mut h = s;
        while h < n && cx.chars[h] == '#' {
            h += 1;
        }
        let cnt = h - s;
        if (1..=6).contains(&cnt) && (h >= n || cx.chars[h].is_whitespace()) {
            cx.push(TokenKind::Heading, 0, n);
            return (cx.tokens, LexState::Normal);
        }
    }

    // Fenced code block opener.
    if s + 2 < n && (cx.chars[s] == '`' || cx.chars[s] == '~') {
        let f = cx.chars[s];
        let mut h = s;
        while h < n && cx.chars[h] == f {
            h += 1;
        }
        let cnt = h - s;
        if cnt >= 3 && (f == '~' || !cx.chars[h..].contains(&'`')) {
            cx.push(TokenKind::Keyword, s, n);
            return (
                cx.tokens,
                LexState::MarkdownFence(f as u8, cnt.min(255) as u8),
            );
        }
    }

    // Horizontal rule (line made only of one of -, *, _ plus spaces, count >= 3).
    if s < n && matches!(cx.chars[s], '-' | '*' | '_') {
        let c0 = cx.chars[s];
        let count = cx.chars[s..].iter().filter(|&&c| c == c0).count();
        if count >= 3
            && cx.chars[s..]
                .iter()
                .all(|&c| c == c0 || c == ' ' || c == '\t')
        {
            cx.push(TokenKind::Punctuation, s, n);
            return (cx.tokens, LexState::Normal);
        }
    }

    // Blockquote / list marker prefix.
    let mut i = s;
    if i < n && cx.chars[i] == '>' {
        cx.push(TokenKind::Comment, i, i + 1);
        i += 1;
        if i < n && cx.chars[i] == ' ' {
            i += 1;
        }
    } else if i + 1 < n
        && matches!(cx.chars[i], '-' | '*' | '+')
        && cx.chars[i + 1] == ' '
    {
        cx.push(TokenKind::Operator, i, i + 1);
        i += 2;
    } else if i < n && cx.chars[i].is_ascii_digit() {
        let mut j = i;
        while j < n && cx.chars[j].is_ascii_digit() {
            j += 1;
        }
        if j + 1 < n && (cx.chars[j] == '.' || cx.chars[j] == ')') && cx.chars[j + 1] == ' ' {
            cx.push(TokenKind::Operator, i, j + 1);
            i = j + 2;
        }
    }

    // Inline formatting.
    while i < n {
        let c = cx.chars[i];
        if c == '`' {
            let mut j = i;
            while j < n && cx.chars[j] == '`' {
                j += 1;
            }
            let ticks = j - i;
            let mut k = j;
            let mut found = None;
            while k < n {
                if cx.chars[k] == '`' {
                    let mut m = k;
                    while m < n && cx.chars[m] == '`' {
                        m += 1;
                    }
                    if m - k == ticks {
                        found = Some(m);
                        break;
                    }
                    k = m;
                } else {
                    k += 1;
                }
            }
            if let Some(end) = found {
                cx.push(TokenKind::String, i, end);
                i = end;
            } else {
                i = j;
            }
            continue;
        }
        if (c == '*' || c == '_') && i + 1 < n && cx.chars[i + 1] == c {
            let mut k = i + 2;
            let mut found = None;
            while k + 1 < n {
                if cx.chars[k] == c && cx.chars[k + 1] == c {
                    found = Some(k + 2);
                    break;
                }
                k += 1;
            }
            if let Some(end) = found {
                cx.push(TokenKind::Keyword, i, end);
                i = end;
            } else {
                i += 2;
            }
            continue;
        }
        if c == '*' || c == '_' {
            let mut k = i + 1;
            let mut found = None;
            while k < n {
                if cx.chars[k] == c {
                    found = Some(k + 1);
                    break;
                }
                k += 1;
            }
            if let Some(end) = found {
                cx.push(TokenKind::Type, i, end);
                i = end;
            } else {
                i += 1;
            }
            continue;
        }
        if c == '[' || (c == '!' && i + 1 < n && cx.chars[i + 1] == '[') {
            let bracket = if c == '!' { i + 1 } else { i };
            let rb = (bracket + 1..n).find(|&k| cx.chars[k] == ']');
            if let Some(rb) = rb {
                if rb + 1 < n && cx.chars[rb + 1] == '(' {
                    if let Some(rp) = (rb + 2..n).find(|&k| cx.chars[k] == ')') {
                        cx.push(TokenKind::Function, bracket, rb + 1);
                        cx.push(TokenKind::String, rb + 1, rp + 1);
                        i = rp + 1;
                        continue;
                    }
                }
            }
            i += 1;
            continue;
        }
        i += 1;
    }
    (cx.tokens, LexState::Normal)
}

// ---------------------------------------------------------------------------
// Rusted Warfare Shell — native port of the default-installed `.Rw_Shell.mtsx`
// (name extensions: .ini / .txt / .template)
// ---------------------------------------------------------------------------

fn rw_is_fun_char(c: char) -> bool {
    c.is_alphanumeric() || matches!(c, '_' | '.' | '-' | '/' | '@' | '#')
}

fn rw_is_word_char(c: char) -> bool {
    c.is_alphanumeric() || c == '_'
}

fn rw_is_keyword(w: &str) -> bool {
    matches!(
        w,
        "if" | "then" | "else" | "elif" | "fi" | "for" | "while" | "in" | "do" | "done" | "case"
            | "esac"
    )
}

fn rw_bad_boundary(c: Option<char>) -> bool {
    matches!(c, Some('.' | ',' | '/' | '~' | '@' | '%' | '='))
}

fn rw_quoted_end(cx: &Ctx, mut j: usize, quote: char) -> usize {
    let n = cx.len();
    while j < n {
        let c = cx.chars[j];
        if c == '\\' && j + 1 < n {
            j += 2;
            continue;
        }
        if c == quote {
            return j + 1;
        }
        j += 1;
    }
    n
}

/// `#RRGGBB` / `#AARRGGBB` at the end of a line (only trailing spaces allowed).
fn rw_color_literal_end(cx: &Ctx, i: usize) -> Option<usize> {
    let n = cx.len();
    let mut j = i + 1;
    while j < n && cx.chars[j].is_ascii_hexdigit() {
        j += 1;
    }
    let digits = j - i - 1;
    if digits != 6 && digits != 8 {
        return None;
    }
    let mut k = j;
    while k < n && (cx.chars[k] == ' ' || cx.chars[k] == '\t') {
        k += 1;
    }
    if k == n {
        Some(j)
    } else {
        None
    }
}

fn rw_number_end(cx: &Ctx, i: usize) -> Option<usize> {
    let n = cx.len();
    if i > 0 {
        let p = cx.chars[i - 1];
        if matches!(p, '.' | '+' | '*' | '%' | '@' | '/' | '-') || rw_is_word_char(p) {
            return None;
        }
    }
    let mut j = i;
    while j < n && cx.chars[j].is_ascii_digit() {
        j += 1;
    }
    if j == i {
        return None;
    }
    if j < n {
        let next = cx.chars[j];
        if matches!(next, '.' | '+' | '*' | '%' | '@' | '/' | '-') || rw_is_word_char(next) {
            return None;
        }
    }
    Some(j)
}

fn lex_rw_dollar(cx: &mut Ctx, i: usize) -> usize {
    let n = cx.len();
    if i + 1 < n && cx.chars[i + 1] == '(' {
        cx.push(TokenKind::Keyword, i, i + 2);
        let mut j = i + 2;
        let ns = j;
        while j < n && rw_is_fun_char(cx.chars[j]) {
            j += 1;
        }
        if j > ns {
            cx.push(TokenKind::Type, ns, j);
        }
        let (end, _) = lex_rw_expr(cx, j, Some(')'));
        if end < n && cx.chars[end] == ')' {
            cx.push(TokenKind::Punctuation, end, end + 1);
            return end + 1;
        }
        return end;
    }
    if i + 1 < n && cx.chars[i + 1] == '{' {
        cx.push(TokenKind::Keyword, i, i + 2);
        let (end, _) = lex_rw_expr(cx, i + 2, Some('}'));
        if end < n && cx.chars[end] == '}' {
            cx.push(TokenKind::Punctuation, end, end + 1);
            return end + 1;
        }
        return end;
    }
    if i + 1 < n {
        let c1 = cx.chars[i + 1];
        if c1.is_ascii_alphabetic() || c1 == '_' {
            let mut j = i + 2;
            while j < n && (cx.chars[j].is_alphanumeric() || cx.chars[j] == '_') {
                j += 1;
            }
            cx.push(TokenKind::Property, i, j);
            return j;
        }
        if c1.is_ascii_digit() || matches!(c1, '#' | '*' | '@' | '?' | '$' | '!' | '-') {
            cx.push(TokenKind::Property, i, i + 2);
            return i + 2;
        }
    }
    i + 1
}

fn lex_rw_backtick(cx: &mut Ctx, i: usize) -> usize {
    let n = cx.len();
    let mut j = i + 1;
    let ns = j;
    while j < n && rw_is_fun_char(cx.chars[j]) {
        j += 1;
    }
    if j > ns {
        cx.push(TokenKind::Type, i, j);
    } else {
        cx.push(TokenKind::Type, i, i + 1);
    }
    let (end, _) = lex_rw_expr(cx, j, Some('`'));
    if end < n && cx.chars[end] == '`' {
        cx.push(TokenKind::Type, end, end + 1);
        end + 1
    } else {
        end
    }
}

/// Lex one shell expression region. `stop` closes the region (`)`, `}`, `` ` ``)
/// or `None` for the top level of a line. Returns the stopping index and an
/// unterminated triple-quote carry (only meaningful at top level).
fn lex_rw_expr(cx: &mut Ctx, mut i: usize, stop: Option<char>) -> (usize, Option<u8>) {
    let n = cx.len();
    let mut paren_depth = 0i32;
    // At top level a line starts in "command position"; inside `${…}` / `$(…)`
    // / backticks function names only appear again after `;`, `{` or `|`.
    let mut after_sep = stop.is_none();
    let mut at_line_start = stop.is_none();
    while i < n {
        let c = cx.chars[i];
        if let Some(s) = stop {
            if s == ')' && c == ')' && paren_depth == 0 {
                return (i, None);
            }
            if s != ')' && c == s {
                return (i, None);
            }
        }
        if c.is_whitespace() {
            i += 1;
            continue;
        }
        if stop.is_none() {
            if c == '#' {
                if cx.starts(i, "#!") {
                    cx.push(TokenKind::Constant, i, n);
                    return (n, None);
                }
                if let Some(end) = rw_color_literal_end(cx, i) {
                    cx.push(TokenKind::Number, i, end);
                    i = end;
                    at_line_start = false;
                    continue;
                }
                cx.push(TokenKind::Comment, i, n);
                return (n, None);
            }
            // Section header: a line whose trimmed form is `[...]`.
            if at_line_start && c == '[' {
                let mut e = n;
                while e > i && cx.chars[e - 1].is_whitespace() {
                    e -= 1;
                }
                if e > i && cx.chars[e - 1] == ']' {
                    cx.push(TokenKind::Heading, i, e);
                    return (n, None);
                }
            }
        }
        at_line_start = false;
        if c == '"' && i + 2 < n && cx.chars[i + 1] == '"' && cx.chars[i + 2] == '"' {
            let (end, closed) = scan_until_triple(cx, i + 3, '"');
            cx.push(TokenKind::String, i, end);
            i = end;
            after_sep = false;
            if !closed {
                return (end, Some(b'"'));
            }
            continue;
        }
        if c == '$' {
            i = lex_rw_dollar(cx, i);
            after_sep = false;
            continue;
        }
        if c == '`' {
            i = lex_rw_backtick(cx, i);
            after_sep = false;
            continue;
        }
        if c == '"' {
            // Double-quoted strings may embed `${…}`, `$var`, `$(…)` and backtick
            // calls (the mtsx `str` rule includes `exp`).
            let mut j = i + 1;
            let mut seg = i;
            while j < n {
                let ch = cx.chars[j];
                if ch == '\\' && j + 1 < n {
                    j += 2;
                    continue;
                }
                if ch == '"' {
                    j += 1;
                    break;
                }
                if ch == '$' || ch == '`' {
                    if j > seg {
                        cx.push(TokenKind::String, seg, j);
                    }
                    j = if ch == '$' {
                        lex_rw_dollar(cx, j)
                    } else {
                        lex_rw_backtick(cx, j)
                    };
                    seg = j;
                    continue;
                }
                j += 1;
            }
            if j > seg {
                cx.push(TokenKind::String, seg, j);
            }
            i = j;
            after_sep = false;
            continue;
        }
        if c == '\'' {
            let end = rw_quoted_end(cx, i + 1, '\'');
            cx.push(TokenKind::String, i, end);
            i = end;
            after_sep = false;
            continue;
        }
        if c.is_ascii_digit() {
            if let Some(end) = rw_number_end(cx, i) {
                cx.push(TokenKind::Number, i, end);
                i = end;
                after_sep = false;
                continue;
            }
        }
        if stop == Some(')') {
            if c == '(' {
                paren_depth += 1;
                after_sep = true;
                i += 1;
                continue;
            }
            if c == ')' {
                paren_depth -= 1;
                after_sep = false;
                i += 1;
                continue;
            }
        }
        if matches!(c, ';' | '{' | '|' | '(') {
            after_sep = true;
            i += 1;
            continue;
        }
        if c == ')' {
            after_sep = false;
            i += 1;
            continue;
        }
        if rw_is_word_char(c) || (after_sep && rw_is_fun_char(c)) {
            let mut wj = i;
            while wj < n && rw_is_word_char(cx.chars[wj]) {
                wj += 1;
            }
            let word = cx.word(i, wj);
            let prev = if i > 0 { Some(cx.chars[i - 1]) } else { None };
            let next = if wj < n { Some(cx.chars[wj]) } else { None };
            if rw_is_keyword(word) && !rw_bad_boundary(prev) && !rw_bad_boundary(next) {
                cx.push(TokenKind::Keyword, i, wj);
                i = wj;
                after_sep = false;
                continue;
            }
            if after_sep {
                let mut j = i;
                while j < n && rw_is_fun_char(cx.chars[j]) {
                    j += 1;
                }
                let mut q = j;
                while q < n && (cx.chars[q] == ' ' || cx.chars[q] == '\t') {
                    q += 1;
                }
                let assignment = q < n
                    && (cx.chars[q] == '='
                        || (cx.chars[q] == '+' && q + 1 < n && cx.chars[q + 1] == '='));
                if !assignment && j > i {
                    cx.push(TokenKind::Type, i, j);
                    i = j;
                    after_sep = false;
                    continue;
                }
            }
            let mut q = wj;
            while q < n && (cx.chars[q] == ' ' || cx.chars[q] == '\t') {
                q += 1;
            }
            if q < n && cx.chars[q] == '(' && !rw_bad_boundary(prev) {
                cx.push(TokenKind::Function, i, wj);
                i = wj;
                after_sep = false;
                continue;
            }
            i = wj;
            after_sep = false;
            continue;
        }
        i += 1;
    }
    (n, None)
}

fn lex_rw_shell(line: &str, start: LexState) -> (Vec<Token>, LexState) {
    let mut cx = Ctx::new(line);
    let n = cx.len();
    let mut i = 0usize;
    if let LexState::TripleString(q) = start {
        let (end, closed) = scan_until_triple(&cx, 0, q as char);
        cx.push(TokenKind::String, 0, end);
        if !closed {
            return (cx.tokens, LexState::TripleString(q));
        }
        i = end;
    } else {
        // `function name(` / `name(` at line start (after indentation).
        let mut k = 0;
        while k < n && (cx.chars[k] == ' ' || cx.chars[k] == '\t') {
            k += 1;
        }
        let mut p = k;
        let mut fn_kw: Option<(usize, usize)> = None;
        if cx.starts(p, "function") {
            let after = p + 8;
            if after < n && (cx.chars[after] == ' ' || cx.chars[after] == '\t') {
                let mut q = after;
                while q < n && (cx.chars[q] == ' ' || cx.chars[q] == '\t') {
                    q += 1;
                }
                if q < n && (rw_is_word_char(cx.chars[q]) || cx.chars[q] == '-') {
                    fn_kw = Some((p, after));
                    p = q;
                }
            }
        }
        if p < n && (rw_is_word_char(cx.chars[p]) || cx.chars[p] == '-') {
            let ns = p;
            while p < n && (rw_is_word_char(cx.chars[p]) || cx.chars[p] == '-') {
                p += 1;
            }
            let ne = p;
            let mut q = p;
            while q < n && (cx.chars[q] == ' ' || cx.chars[q] == '\t') {
                q += 1;
            }
            if q < n && cx.chars[q] == '(' {
                if let Some((a, b)) = fn_kw {
                    cx.push(TokenKind::Keyword, a, b);
                }
                cx.push(TokenKind::Function, ns, ne);
                cx.push(TokenKind::Punctuation, q, q + 1);
                i = q + 1;
            }
        }
    }
    let state = if i >= n {
        LexState::Normal
    } else {
        let (_, triple) = lex_rw_expr(&mut cx, i, None);
        match triple {
            Some(q) => LexState::TripleString(q),
            None => LexState::Normal,
        }
    };
    (cx.tokens, state)
}

/// Incremental per-line highlighter cache.
///
/// Invariant: `tokens[i]` holds the tokens of line `i` and `states[i]` is the
/// lexer state at the start of line `i` (so `states.len() == tokens.len() + 1`).
/// Any edit calls [`Highlighter::invalidate_from`] with the first changed line;
/// lines after it are re-lexed lazily and deterministically from the stored state.
#[derive(Clone, Debug)]
pub struct Highlighter {
    lang_id: usize,
    states: Vec<LexState>,
    tokens: Vec<Vec<Token>>,
    cached_tokens: usize,
}

impl Highlighter {
    pub fn new(lang_id: usize) -> Self {
        Self {
            lang_id,
            states: vec![LexState::Normal],
            tokens: Vec::new(),
            cached_tokens: 0,
        }
    }

    pub fn lang_id(&self) -> usize {
        self.lang_id
    }

    pub fn set_language(&mut self, lang_id: usize) {
        if self.lang_id != lang_id {
            self.lang_id = lang_id;
            self.states.clear();
            self.states.push(LexState::Normal);
            self.tokens.clear();
            self.cached_tokens = 0;
        }
    }

    /// Drop cached tokens from `line` onward. Lines before `line` are untouched.
    pub fn invalidate_from(&mut self, line: usize) {
        if line < self.tokens.len() {
            let removed: usize = self.tokens[line..].iter().map(|v| v.len()).sum();
            self.cached_tokens = self.cached_tokens.saturating_sub(removed);
            self.tokens.truncate(line);
            self.states.truncate(line + 1);
        }
        if self.states.is_empty() {
            self.states.push(LexState::Normal);
        }
    }

    pub fn valid_lines(&self) -> usize {
        self.tokens.len()
    }

    /// Total tokens currently held in the per-line cache (always ≤ [`MAX_HIGHLIGHT_TOKENS`]).
    pub fn cached_token_count(&self) -> usize {
        self.cached_tokens
    }

    /// Make sure tokens for lines `0..=up_to_line` are computed, bounded by the
    /// line count of `buf` and the absolute highlighter cache limits
    /// ([`MAX_HIGHLIGHT_LINES`], [`MAX_HIGHLIGHT_TOKENS`]). Lines beyond the
    /// limits simply stay plain.
    pub fn ensure(&mut self, buf: &TextBuffer, up_to_line: usize) {
        let total = buf.line_count();
        let mut target = (up_to_line.saturating_add(1)).min(total);
        target = target.min(MAX_HIGHLIGHT_LINES);
        let lang = language_at(self.lang_id);
        while self.tokens.len() < target {
            if self.cached_tokens >= MAX_HIGHLIGHT_TOKENS {
                break;
            }
            let line_idx = self.tokens.len();
            let state = *self.states.last().unwrap_or(&LexState::Normal);
            let text = buf.line_text(line_idx);
            let (toks, end_state) = lex_line(lang, &text, state);
            self.cached_tokens += toks.len();
            self.tokens.push(toks);
            self.states.push(end_state);
        }
    }

    pub fn tokens_for_line(&self, line: usize) -> &[Token] {
        self.tokens.get(line).map(|v| v.as_slice()).unwrap_or(&[])
    }

    /// Pack `count` lines of tokens starting at `first` into a flat i32 array:
    /// for each line `[count, start, len, kind, ...]`.
    pub fn pack_tokens(&self, first: usize, count: usize) -> Vec<i32> {
        let mut out = Vec::new();
        for line in first..first + count {
            let toks = self.tokens_for_line(line);
            out.push(toks.len() as i32);
            for t in toks {
                out.push(t.start as i32);
                out.push(t.len as i32);
                out.push(t.kind as i32);
            }
        }
        out
    }
}

/// Language entries as `id|Display name` lines (used by the Kotlin language picker).
pub fn language_ids() -> String {
    languages()
        .iter()
        .map(|l| format!("{}|{}", l.id, l.name))
        .collect::<Vec<_>>()
        .join("\n")
}
