use crate::buffer::TextBuffer;
use crate::error::CoreError;
use crate::io::{self, Eol};
use crate::languages;
use crate::search::{self, Match};
use crate::syntax::Highlighter;
use encoding_rs::{Encoding, UTF_8};
use std::collections::VecDeque;
use std::path::{Path, PathBuf};

const MAX_UNDO_BYTES: usize = 32 * 1024 * 1024;
const MAX_UNDO_STEPS: usize = 4000;

/// One undoable edit. Revision ids name unique document states, which makes
/// `revision != saved_revision` an exact dirtiness test even across undo/redo.
#[derive(Clone, Debug)]
struct Edit {
    pos: usize,
    deleted: String,
    inserted: String,
    cursor_before: usize,
    cursor_after: usize,
    rev_before: u64,
    rev_after: u64,
}

impl Edit {
    fn cost(&self) -> usize {
        self.deleted.len() + self.inserted.len()
    }
}

pub struct Document {
    buf: TextBuffer,
    path: Option<PathBuf>,
    title: String,
    hl: Highlighter,
    encoding: &'static Encoding,
    bom: bool,
    eol: Eol,
    undo: VecDeque<Edit>,
    redo: Vec<Edit>,
    undo_bytes: usize,
    cursor: usize,
    next_rev: u64,
    revision: u64,
    saved_rev: u64,
    coalesce_insert: bool,
    coalesce_delete: bool,
    max_cells_cache: Option<(u64, u32, usize)>,
}

impl Document {
    fn base(text: String, title: String) -> Self {
        let prefix: String = text.chars().take(512).collect();
        let lang_id = languages::detect(&title, &prefix);
        let eol = Eol::from_text(&text);
        let buf = TextBuffer::new(&text);
        Self {
            buf,
            path: None,
            title,
            hl: Highlighter::new(lang_id),
            encoding: UTF_8,
            bom: false,
            eol,
            undo: VecDeque::new(),
            redo: Vec::new(),
            undo_bytes: 0,
            cursor: 0,
            next_rev: 1,
            revision: 1,
            saved_rev: 1,
            coalesce_insert: false,
            coalesce_delete: false,
            max_cells_cache: None,
        }
    }

    /// Create an in-memory (unsaved) document.
    pub fn new_document(text: String, title: &str) -> Self {
        Self::base(text, title.to_string())
    }

    /// Open a text file from disk.
    pub fn open_file(path: &Path) -> Result<Self, CoreError> {
        let loaded = io::load_file(path)?;
        let title = path
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| "untitled".to_string());
        let mut doc = Self::base(loaded.text, title);
        doc.path = Some(path.to_path_buf());
        doc.encoding = loaded.encoding;
        doc.bom = loaded.bom;
        doc.eol = loaded.eol;
        Ok(doc)
    }

    // ------------------------------------------------------------------ meta

    pub fn title(&self) -> &str {
        &self.title
    }

    pub fn path_string(&self) -> String {
        self.path
            .as_ref()
            .map(|p| p.to_string_lossy().to_string())
            .unwrap_or_default()
    }

    pub fn language_id(&self) -> &'static str {
        languages::language_at(self.hl.lang_id()).id
    }

    pub fn language_name(&self) -> &'static str {
        languages::language_at(self.hl.lang_id()).name
    }

    pub fn encoding_name(&self) -> &'static str {
        self.encoding.name()
    }

    pub fn eol(&self) -> Eol {
        self.eol
    }

    pub fn line_count(&self) -> usize {
        self.buf.line_count()
    }

    pub fn len_utf16(&self) -> usize {
        self.buf.len_utf16()
    }

    pub fn revision(&self) -> u64 {
        self.revision
    }

    pub fn is_dirty(&self) -> bool {
        self.revision != self.saved_rev
    }

    pub fn can_undo(&self) -> bool {
        !self.undo.is_empty()
    }

    pub fn can_redo(&self) -> bool {
        !self.redo.is_empty()
    }

    pub fn cursor(&self) -> usize {
        self.cursor
    }

    pub fn text(&self) -> String {
        self.buf.text()
    }

    // ------------------------------------------------------------ save / load

    pub fn save(&mut self) -> Result<(), CoreError> {
        let path = self
            .path
            .clone()
            .ok_or_else(|| CoreError::Io("文档没有保存路径，请使用「另存为」".to_string()))?;
        self.write_to(&path)?;
        self.saved_rev = self.revision;
        // Saving ends the current undo group so undo can never skip past the
        // saved state (dirty detection stays exact).
        self.coalesce_insert = false;
        self.coalesce_delete = false;
        Ok(())
    }

    pub fn save_as(&mut self, path: &Path) -> Result<(), CoreError> {
        self.write_to(path)?;
        self.path = Some(path.to_path_buf());
        self.title = path
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| self.title.clone());
        self.saved_rev = self.revision;
        self.coalesce_insert = false;
        self.coalesce_delete = false;
        self.redetect_language();
        Ok(())
    }

    /// Update the document's path/title after the underlying file was renamed
    /// or moved outside the editor (no file IO, content and undo history kept).
    pub fn relocate(&mut self, path: &Path) {
        self.path = Some(path.to_path_buf());
        if let Some(name) = path.file_name() {
            self.title = name.to_string_lossy().to_string();
        }
        self.redetect_language();
    }

    fn write_to(&self, path: &Path) -> Result<(), CoreError> {
        let text = self.buf.text();
        let data = io::encode_text(&text, self.encoding, self.bom);
        io::write_file_atomic(path, &data)
    }

    fn redetect_language(&mut self) {
        let prefix: String = self.buf.text().chars().take(512).collect();
        let lang_id = languages::detect(&self.title, &prefix);
        self.hl.set_language(lang_id);
    }

    pub fn set_language(&mut self, id: &str) -> Result<bool, CoreError> {
        let idx = languages::find_by_id(id).ok_or_else(|| CoreError::UnknownLanguage(id.to_string()))?;
        let changed = idx != self.hl.lang_id();
        self.hl.set_language(idx);
        Ok(changed)
    }

    // -------------------------------------------------------------- cursor/edit

    fn alloc_rev(&mut self) -> u64 {
        self.next_rev += 1;
        self.next_rev
    }

    pub fn set_cursor(&mut self, pos: usize) -> usize {
        let pos = pos.min(self.buf.len_utf16());
        if pos != self.cursor {
            self.cursor = pos;
            self.coalesce_insert = false;
            self.coalesce_delete = false;
        }
        self.cursor
    }

    /// Explicitly end the current undo coalescing group (e.g. toolbar Undo).
    pub fn break_undo_group(&mut self) {
        self.coalesce_insert = false;
        self.coalesce_delete = false;
    }

    pub fn insert(&mut self, pos: usize, text: &str) -> Result<usize, CoreError> {
        if text.is_empty() {
            return Ok(pos);
        }
        let len = self.buf.len_utf16();
        if pos > len {
            return Err(CoreError::InvalidPosition { pos, len });
        }
        let new_pos = pos + text.encode_utf16().count();
        let new_rev = self.alloc_rev();
        let line = self.buf.pos_to_line_col(pos).0;

        let can_merge = self.coalesce_insert
            && !text.contains('\n')
            && self.undo.back().map_or(false, |e| {
                e.deleted.is_empty()
                    && !e.inserted.contains('\n')
                    && e.pos + e.inserted.encode_utf16().count() == pos
            });

        if can_merge {
            if let Some(e) = self.undo.back_mut() {
                e.inserted.push_str(text);
                e.rev_after = new_rev;
                e.cursor_after = new_pos;
            }
            self.undo_bytes += text.len();
        } else {
            self.push_undo(Edit {
                pos,
                deleted: String::new(),
                inserted: text.to_string(),
                cursor_before: self.cursor,
                cursor_after: new_pos,
                rev_before: self.revision,
                rev_after: new_rev,
            });
        }

        self.buf.insert(pos, text)?;
        self.revision = new_rev;
        self.cursor = new_pos;
        self.coalesce_insert = true;
        self.coalesce_delete = false;
        self.redo.clear();
        self.hl.invalidate_from(line);
        self.trim_undo();
        Ok(new_pos)
    }

    pub fn delete(&mut self, start: usize, end: usize) -> Result<usize, CoreError> {
        let len = self.buf.len_utf16();
        if start > end || end > len {
            return Err(CoreError::InvalidRange { start, end, len });
        }
        if start == end {
            self.set_cursor(start);
            return Ok(start);
        }
        let removed = self.buf.slice(start, end)?;
        let new_rev = self.alloc_rev();
        let line = self.buf.pos_to_line_col(start).0;

        let mut merged = false;
        if self.coalesce_delete && !removed.contains('\n') {
            if let Some(e) = self.undo.back_mut() {
                if e.inserted.is_empty() && !e.deleted.contains('\n') {
                    if end == e.pos {
                        // Backspace: the new deletion is immediately before the old one.
                        e.deleted = format!("{}{}", removed, e.deleted);
                        e.pos = start;
                        e.rev_after = new_rev;
                        e.cursor_after = start;
                        merged = true;
                    } else if start == e.pos {
                        // Forward delete: text shifted left, so the same position
                        // now points at the next character → append.
                        e.deleted.push_str(&removed);
                        e.rev_after = new_rev;
                        e.cursor_after = start;
                        merged = true;
                    }
                }
            }
        }
        if merged {
            self.undo_bytes += removed.len();
            // undo_bytes cap is enforced by trim_undo below.
        } else {
            self.push_undo(Edit {
                pos: start,
                deleted: removed.clone(),
                inserted: String::new(),
                cursor_before: self.cursor,
                cursor_after: start,
                rev_before: self.revision,
                rev_after: new_rev,
            });
        }

        self.buf.remove(start, end)?;
        self.revision = new_rev;
        self.cursor = start;
        self.coalesce_delete = true;
        self.coalesce_insert = false;
        self.redo.clear();
        self.hl.invalidate_from(line);
        self.trim_undo();
        Ok(start)
    }

    /// Replace `[start, end)` with `text` as ONE undoable edit; returns the new cursor.
    pub fn replace(&mut self, start: usize, end: usize, text: &str) -> Result<usize, CoreError> {
        let len = self.buf.len_utf16();
        if start > end || end > len {
            return Err(CoreError::InvalidRange { start, end, len });
        }
        if start == end {
            return self.insert(start, text);
        }
        let removed = self.buf.slice(start, end)?;
        if text.is_empty() {
            return self.delete(start, end);
        }
        let text_len = text.encode_utf16().count();
        let new_rev = self.alloc_rev();
        let line = self.buf.pos_to_line_col(start).0;
        self.push_undo(Edit {
            pos: start,
            deleted: removed,
            inserted: text.to_string(),
            cursor_before: self.cursor,
            cursor_after: start + text_len,
            rev_before: self.revision,
            rev_after: new_rev,
        });
        self.buf.remove(start, end)?;
        self.buf.insert(start, text)?;
        self.revision = new_rev;
        self.cursor = start + text_len;
        self.coalesce_insert = false;
        self.coalesce_delete = false;
        self.redo.clear();
        self.hl.invalidate_from(line);
        self.trim_undo();
        Ok(self.cursor)
    }

    /// Replace every non-overlapping match of `query` with `replacement` as ONE
    /// undoable edit (the span from the first to the last match). Returns the count.
    pub fn replace_all(
        &mut self,
        query: &str,
        replacement: &str,
        case_sensitive: bool,
    ) -> Result<usize, CoreError> {
        if query.is_empty() {
            return Ok(0);
        }
        let matches = search::search_all(&self.buf, query, case_sensitive, 100_000);
        if matches.is_empty() {
            return Ok(0);
        }
        let first = matches[0].start;
        let last = matches[matches.len() - 1].end;
        let old_span = self.buf.slice(first, last)?;
        let mut new_span = String::with_capacity(old_span.len());
        let mut cur = first;
        for m in &matches {
            if m.start > cur {
                new_span.push_str(&self.buf.slice(cur, m.start)?);
            }
            new_span.push_str(replacement);
            cur = m.end;
        }
        let added = new_span.encode_utf16().count();
        let new_rev = self.alloc_rev();
        let line = self.buf.pos_to_line_col(first).0;
        self.push_undo(Edit {
            pos: first,
            deleted: old_span,
            inserted: new_span.clone(),
            cursor_before: self.cursor,
            cursor_after: first + added,
            rev_before: self.revision,
            rev_after: new_rev,
        });
        self.buf.remove(first, last)?;
        self.buf.insert(first, &new_span)?;
        self.revision = new_rev;
        self.cursor = (first + added).min(self.buf.len_utf16());
        self.coalesce_insert = false;
        self.coalesce_delete = false;
        self.redo.clear();
        self.hl.invalidate_from(line);
        self.trim_undo();
        Ok(matches.len())
    }

    fn push_undo(&mut self, edit: Edit) {
        self.undo_bytes += edit.cost();
        self.undo.push_back(edit);
    }

    fn trim_undo(&mut self) {
        while self.undo_bytes > MAX_UNDO_BYTES || self.undo.len() > MAX_UNDO_STEPS {
            if let Some(old) = self.undo.pop_front() {
                self.undo_bytes = self.undo_bytes.saturating_sub(old.cost());
            } else {
                self.undo_bytes = 0;
                break;
            }
        }
    }

    pub fn undo(&mut self) -> Option<usize> {
        let e = self.undo.pop_back()?;
        self.undo_bytes = self.undo_bytes.saturating_sub(e.cost());
        let inserted_len = e.inserted.encode_utf16().count();
        if inserted_len > 0 {
            let _ = self.buf.remove(e.pos, e.pos + inserted_len);
        }
        if !e.deleted.is_empty() {
            let _ = self.buf.insert(e.pos, &e.deleted);
        }
        self.revision = e.rev_before;
        self.cursor = e.cursor_before.min(self.buf.len_utf16());
        self.coalesce_insert = false;
        self.coalesce_delete = false;
        let line = self.buf.pos_to_line_col(e.pos).0;
        self.hl.invalidate_from(line);
        self.redo.push(e);
        Some(self.cursor)
    }

    pub fn redo(&mut self) -> Option<usize> {
        let e = self.redo.pop()?;
        let deleted_len = e.deleted.encode_utf16().count();
        if deleted_len > 0 {
            let _ = self.buf.remove(e.pos, e.pos + deleted_len);
        }
        if !e.inserted.is_empty() {
            let _ = self.buf.insert(e.pos, &e.inserted);
        }
        self.revision = e.rev_after;
        self.cursor = e.cursor_after.min(self.buf.len_utf16());
        self.coalesce_insert = false;
        self.coalesce_delete = false;
        let line = self.buf.pos_to_line_col(e.pos).0;
        self.hl.invalidate_from(line);
        self.undo_bytes += e.cost();
        self.undo.push_back(e);
        self.trim_undo();
        Some(self.cursor)
    }

    // ------------------------------------------------------------------ query

    pub fn pos_to_line_col(&self, pos: usize) -> (usize, usize) {
        self.buf.pos_to_line_col(pos)
    }

    pub fn line_col_to_pos(&self, line: usize, col: usize) -> usize {
        self.buf.line_col_to_pos(line, col)
    }

    pub fn get_text(&self, start: usize, end: usize) -> Result<String, CoreError> {
        self.buf.slice(start, end)
    }

    /// Maximum display cells of any line, matching the editor's monospace
    /// layout: tabs expand to `tab_spaces` cells and wide CJK/full-width/emoji
    /// code points take two cells. Cached per `(revision, tab_spaces)` so
    /// repeated scroll/draw calls stay O(1); only a new revision rescans.
    pub fn max_line_cells(&mut self, tab_spaces: u32) -> usize {
        if let Some((rev, tabs, cells)) = self.max_cells_cache {
            if rev == self.revision && tabs == tab_spaces {
                return cells;
            }
        }
        let tab_w = tab_spaces as usize;
        let mut max_cells = 0usize;
        let mut cur = 0usize;
        for chunk in self.buf.as_rope().chunks() {
            for ch in chunk.chars() {
                match ch {
                    '\n' => {
                        if cur > max_cells {
                            max_cells = cur;
                        }
                        cur = 0;
                    }
                    // Line terminators / CRLF do not occupy display cells.
                    '\r' => {}
                    '\t' => cur = cur.saturating_add(tab_w),
                    _ => {
                        let cp = ch as u32;
                        let wide = (0x1100..=0x115F).contains(&cp)
                            || (0x2E80..=0xA4CF).contains(&cp)
                            || (0xAC00..=0xD7A3).contains(&cp)
                            || (0xF900..=0xFAFF).contains(&cp)
                            || (0xFE30..=0xFE4F).contains(&cp)
                            || (0xFF00..=0xFF60).contains(&cp)
                            || (0xFFE0..=0xFFE6).contains(&cp)
                            || (0x1F300..=0x1FAFF).contains(&cp)
                            || (0x20000..=0x3FFFD).contains(&cp);
                        cur = cur.saturating_add(if wide { 2 } else { 1 });
                    }
                }
            }
        }
        if cur > max_cells {
            max_cells = cur;
        }
        self.max_cells_cache = Some((self.revision, tab_spaces, max_cells));
        max_cells
    }

    /// UTF-16 start offsets of `count` lines starting at `first` (-1 out of range).
    pub fn line_starts(&self, first: usize, count: usize) -> Vec<i32> {
        let total = self.buf.line_count();
        let mut out = Vec::with_capacity(count);
        for k in 0..count {
            let line = first.saturating_add(k);
            if line < total {
                out.push(self.buf.line_start_utf16(line).min(i32::MAX as usize) as i32);
            } else {
                out.push(-1);
            }
        }
        out
    }

    /// Lines `[first, first+count)` joined by `\n`; always exactly `count`
    /// segments when split on `\n` (out-of-range lines become empty).
    pub fn get_lines_joined(&self, first: usize, count: usize) -> String {
        let total = self.buf.line_count();
        let mut out = String::new();
        for k in 0..count {
            if k > 0 {
                out.push('\n');
            }
            let line = first.saturating_add(k);
            if line < total {
                out.push_str(&self.buf.line_text(line));
            }
        }
        out
    }

    /// Packed highlight tokens for `count` lines starting at `first`.
    /// Layout per line: `[n, start0, len0, kind0, ...]`.
    pub fn get_tokens_packed(&mut self, first: usize, count: usize) -> Vec<i32> {
        let total = self.buf.line_count();
        let mut out = Vec::new();
        if count == 0 {
            return out;
        }
        let end = first.saturating_add(count).min(total);
        if first < total && end > first {
            self.hl.ensure(&self.buf, end - 1);
            for line in first..end {
                let toks = self.hl.tokens_for_line(line);
                out.push(toks.len() as i32);
                for t in toks {
                    out.push(t.start as i32);
                    out.push(t.len as i32);
                    out.push(t.kind as i32);
                }
            }
        }
        // Pad out-of-range lines so the caller always sees `count` entries.
        let produced = end.saturating_sub(first).min(count);
        for _ in produced..count {
            out.push(0);
        }
        out
    }

    pub fn search_all(&self, query: &str, case_sensitive: bool, limit: usize) -> Vec<Match> {
        search::search_all(&self.buf, query, case_sensitive, limit)
    }

    pub fn find_next(
        &self,
        query: &str,
        from: usize,
        case_sensitive: bool,
        forward: bool,
    ) -> Option<Match> {
        search::find_next(&self.buf, query, from, case_sensitive, forward)
    }

}
