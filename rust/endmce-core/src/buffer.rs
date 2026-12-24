use crate::error::CoreError;
use ropey::Rope;

/// Rope-backed text buffer.
///
/// Every public position/length in this module is a **UTF-16 code unit offset**,
/// which is exactly what Android / Kotlin / Java strings and `Selection` indices
/// use. Keeping one unit at the API boundary removes a whole class of
/// off-by-one bugs around CJK and emoji.
#[derive(Clone, Debug)]
pub struct TextBuffer {
    rope: Rope,
}

impl TextBuffer {
    pub fn new(text: &str) -> Self {
        Self {
            rope: Rope::from_str(text),
        }
    }

    pub fn as_rope(&self) -> &Rope {
        &self.rope
    }

    pub fn text(&self) -> String {
        self.rope.to_string()
    }

    pub fn len_utf16(&self) -> usize {
        self.rope.len_utf16_cu()
    }

    pub fn len_chars(&self) -> usize {
        self.rope.len_chars()
    }

    pub fn len_bytes(&self) -> usize {
        self.rope.len_bytes()
    }

    /// Number of lines. Always at least 1 (an empty document has one empty line).
    pub fn line_count(&self) -> usize {
        self.rope.len_lines().max(1)
    }

    /// Start offset (UTF-16) of a line. Clamped to the last line.
    pub fn line_start_utf16(&self, line: usize) -> usize {
        let line = line.min(self.line_count().saturating_sub(1));
        let c = self.rope.line_to_char(line);
        self.rope.char_to_utf16_cu(c)
    }

    /// Content length of a line (UTF-16), excluding the line terminator (`\n` or `\r\n`).
    pub fn line_content_len(&self, line: usize) -> usize {
        if line >= self.line_count() {
            return 0;
        }
        let cs = self.rope.line(line);
        let nchars = cs.len_chars();
        if nchars == 0 {
            return 0;
        }
        let mut len = cs.len_utf16_cu();
        if cs.char(nchars - 1) == '\n' {
            len -= 1;
            if nchars >= 2 && cs.char(nchars - 2) == '\r' {
                len -= 1;
            }
        }
        len
    }

    /// Line content as a String without the trailing `\n` / `\r\n`.
    pub fn line_text(&self, line: usize) -> String {
        if line >= self.line_count() {
            return String::new();
        }
        let raw = self.rope.line(line).to_string();
        let s = raw.strip_suffix('\n').unwrap_or(&raw);
        let s = s.strip_suffix('\r').unwrap_or(s);
        s.to_string()
    }

    /// Convert a UTF-16 offset to `(line, column)` where column is UTF-16 units
    /// inside the line (clamped to the line's content length).
    pub fn pos_to_line_col(&self, pos: usize) -> (usize, usize) {
        let pos = pos.min(self.len_utf16());
        let char_idx = self.rope.utf16_cu_to_char(pos);
        let line = self.rope.char_to_line(char_idx);
        let line_start = self.line_start_utf16(line);
        let col = pos
            .saturating_sub(line_start)
            .min(self.line_content_len(line));
        (line, col)
    }

    /// Convert `(line, column)` to a UTF-16 offset. Both components are clamped.
    pub fn line_col_to_pos(&self, line: usize, col: usize) -> usize {
        let line = line.min(self.line_count().saturating_sub(1));
        let col = col.min(self.line_content_len(line));
        self.line_start_utf16(line) + col
    }

    /// Insert `text` at UTF-16 offset `pos`; returns the offset after the insert.
    pub fn insert(&mut self, pos: usize, text: &str) -> Result<usize, CoreError> {
        let len = self.len_utf16();
        if pos > len {
            return Err(CoreError::InvalidPosition { pos, len });
        }
        let char_idx = self.rope.utf16_cu_to_char(pos);
        self.rope.insert(char_idx, text);
        Ok(pos + text.encode_utf16().count())
    }

    /// Delete the range `[start, end)` (UTF-16); returns the removed text.
    pub fn remove(&mut self, start: usize, end: usize) -> Result<String, CoreError> {
        let len = self.len_utf16();
        if start > end || end > len {
            return Err(CoreError::InvalidRange { start, end, len });
        }
        if start == end {
            return Ok(String::new());
        }
        let c0 = self.rope.utf16_cu_to_char(start);
        let c1 = self.rope.utf16_cu_to_char(end);
        let removed = self.rope.slice(c0..c1).to_string();
        self.rope.remove(c0..c1);
        Ok(removed)
    }

    /// Slice `[start, end)` (UTF-16) as a String.
    pub fn slice(&self, start: usize, end: usize) -> Result<String, CoreError> {
        let len = self.len_utf16();
        if start > end || end > len {
            return Err(CoreError::InvalidRange { start, end, len });
        }
        if start == end {
            return Ok(String::new());
        }
        let c0 = self.rope.utf16_cu_to_char(start);
        let c1 = self.rope.utf16_cu_to_char(end);
        Ok(self.rope.slice(c0..c1).to_string())
    }
}
