use crate::buffer::TextBuffer;
use ropey::{Rope, RopeSlice};

/// A match range in UTF-16 offsets.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Match {
    pub start: usize,
    pub end: usize,
}

fn needle_bytes(query: &str, case_sensitive: bool) -> Vec<u8> {
    if case_sensitive {
        query.as_bytes().to_vec()
    } else {
        query.bytes().map(|b| b.to_ascii_lowercase()).collect()
    }
}

fn is_utf8_boundary(bytes: &[u8], idx: usize) -> bool {
    idx == 0 || idx >= bytes.len() || (bytes[idx] & 0xC0) != 0x80
}

/// Streaming substring search over a rope slice.
///
/// Works chunk by chunk with a small carry buffer, so even a 100 MB document is
/// searched without flattening it into one String. Case-insensitive mode folds
/// ASCII letters only (non-ASCII bytes compare exactly), which keeps byte
/// offsets and UTF-16 conversion exact.
fn search_slice(
    slice: &RopeSlice,
    needle: &[u8],
    case_sensitive: bool,
    limit: usize,
    base_utf16: usize,
) -> Vec<Match> {
    let mut out = Vec::new();
    let qlen = needle.len();
    if qlen == 0 || limit == 0 {
        return out;
    }
    let carry_max = qlen - 1;
    let mut carry: Vec<u8> = Vec::new();
    let mut chunk_global = 0usize;

    for chunk in slice.chunks() {
        let cb = chunk.as_bytes();
        let carry_len = carry.len();
        let mut combo = Vec::with_capacity(carry_len + cb.len());
        combo.extend_from_slice(&carry);
        combo.extend_from_slice(cb);
        let combo_base = chunk_global - carry_len;
        let n = combo.len();
        let mut i = 0usize;
        while i + qlen <= n {
            let matched = if case_sensitive {
                &combo[i..i + qlen] == needle
            } else {
                combo[i..i + qlen]
                    .iter()
                    .zip(needle.iter())
                    .all(|(a, b)| a.to_ascii_lowercase() == *b)
            };
            if matched {
                if i + qlen > carry_len {
                    let gb = combo_base + i;
                    let ge = gb + qlen;
                    if let (Ok(c0), Ok(c1)) = (slice.try_byte_to_char(gb), slice.try_byte_to_char(ge)) {
                        out.push(Match {
                            start: base_utf16 + slice.char_to_utf16_cu(c0),
                            end: base_utf16 + slice.char_to_utf16_cu(c1),
                        });
                        if out.len() >= limit {
                            return out;
                        }
                    }
                    i += qlen;
                } else {
                    // Already reported while scanning the previous chunk.
                    i += 1;
                }
            } else {
                i += 1;
            }
        }
        if carry_max > 0 {
            let keep = carry_max.min(combo.len());
            let mut idx = combo.len() - keep;
            while idx < combo.len() && !is_utf8_boundary(&combo, idx) {
                idx += 1;
            }
            carry = combo[idx..].to_vec();
        }
        chunk_global += cb.len();
    }
    out
}

/// Find all non-overlapping matches of `query` in the buffer.
pub fn search_all(buf: &TextBuffer, query: &str, case_sensitive: bool, limit: usize) -> Vec<Match> {
    if query.is_empty() || limit == 0 {
        return Vec::new();
    }
    let needle = needle_bytes(query, case_sensitive);
    let rope = buf.as_rope();
    search_slice(&rope.slice(..), &needle, case_sensitive, limit, 0)
}

/// Find the next match at or after `from` (forward) or the last match starting
/// before `from` (backward).
pub fn find_next(
    buf: &TextBuffer,
    query: &str,
    from: usize,
    case_sensitive: bool,
    forward: bool,
) -> Option<Match> {
    if query.is_empty() {
        return None;
    }
    let needle = needle_bytes(query, case_sensitive);
    let rope: &Rope = buf.as_rope();
    let total = rope.len_utf16_cu();
    let from = from.min(total);
    let from_char = rope.utf16_cu_to_char(from);
    let from_exact = rope.char_to_utf16_cu(from_char);
    if forward {
        let byte_start = rope.char_to_byte(from_char);
        let slice = rope.byte_slice(byte_start..);
        search_slice(&slice, &needle, case_sensitive, 1, from_exact)
            .into_iter()
            .next()
    } else {
        let prefix = rope.slice(..from_char);
        let matches = search_slice(&prefix, &needle, case_sensitive, 2_000_000, 0);
        let mut best = None;
        for m in matches {
            if m.start < from {
                best = Some(m);
            } else {
                break;
            }
        }
        best
    }
}
