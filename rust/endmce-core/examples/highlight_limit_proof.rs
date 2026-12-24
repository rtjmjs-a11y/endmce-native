//! Empirical proof of the syntax-highlighting absolute limits.
//!
//! Run with: `cargo run --release -p endmce-core --example highlight_limit_proof`
//!
//! It exercises the two worst cases (longest allowed line, maximum token
//! density) and the full cache budget, and prints the deterministic memory
//! upper bound derived from `size_of`.

use endmce_core::buffer::TextBuffer;
use endmce_core::languages;
use endmce_core::syntax::{
    lex_line, Highlighter, LexState, Token, MAX_HIGHLIGHT_LINES, MAX_HIGHLIGHT_LINE_UTF8_BYTES,
    MAX_HIGHLIGHT_TOKENS, MAX_TOKENS_PER_LINE,
};
use std::mem::size_of;
use std::time::Instant;

fn main() {
    let rust = languages::find_by_id("rust").unwrap();
    let rust = languages::language_at(rust);
    let rw = languages::find_by_id("rw_shell").unwrap();
    let rw = languages::language_at(rw);

    // 1) Over-limit line: rejected in O(1) without touching the lexer.
    let over = "a;".repeat(MAX_HIGHLIGHT_LINE_UTF8_BYTES); // 128 KiB
    let t0 = Instant::now();
    let (toks, st) = lex_line(rw, &over, LexState::Normal);
    let over_ns = t0.elapsed().as_nanos();
    assert!(toks.is_empty() && st == LexState::Normal);
    println!(
        "[1] line > {} bytes: {} bytes -> 0 tokens, {:?}",
        MAX_HIGHLIGHT_LINE_UTF8_BYTES,
        over.len(),
        over_ns
    );

    // 2) Worst case at the limit: 64 KiB densely packed tokens.
    let line = "if ".repeat(MAX_HIGHLIGHT_LINE_UTF8_BYTES / 3); // 65535 bytes
    let iters = 200;
    let t0 = Instant::now();
    let mut last = 0usize;
    for _ in 0..iters {
        let (toks, _) = lex_line(rust, &line, LexState::Normal);
        last = toks.len();
    }
    let per_line = t0.elapsed() / iters;
    assert_eq!(last, MAX_TOKENS_PER_LINE);
    println!(
        "[2] worst-case line {} bytes: {} tokens (cap {}), avg {:?}/line",
        line.len(),
        last,
        MAX_TOKENS_PER_LINE,
        per_line
    );

    // 3) Full cache budget: dense lines until the global token budget is hit.
    let dense = "if ".repeat(1000); // 1000 tokens / 3000 bytes
    let want_lines = (MAX_HIGHLIGHT_TOKENS / 1000) + 100;
    let mut body = String::with_capacity(want_lines * (dense.len() + 1));
    for _ in 0..want_lines {
        body.push_str(&dense);
        body.push('\n');
    }
    let buf = TextBuffer::new(&body);
    let mut hl = Highlighter::new(languages::find_by_id("rust").unwrap());
    let t0 = Instant::now();
    hl.ensure(&buf, want_lines - 1);
    let fill = t0.elapsed();
    assert!(hl.cached_token_count() <= MAX_HIGHLIGHT_TOKENS);
    assert_eq!(hl.cached_token_count(), MAX_HIGHLIGHT_TOKENS);
    assert!(hl.valid_lines() < want_lines);
    println!(
        "[3] token budget: {} tokens cached over {} lines, fill {:?} ({:.1} MB of input)",
        hl.cached_token_count(),
        hl.valid_lines(),
        fill,
        body.len() as f64 / (1024.0 * 1024.0)
    );

    // 4) Line cache budget: 200k tiny lines.
    let mut many = String::with_capacity((MAX_HIGHLIGHT_LINES + 10) * 2);
    for _ in 0..(MAX_HIGHLIGHT_LINES + 10) {
        many.push_str("x\n");
    }
    let buf2 = TextBuffer::new(&many);
    let mut hl2 = Highlighter::new(languages::find_by_id("rw_shell").unwrap());
    let t0 = Instant::now();
    hl2.ensure(&buf2, MAX_HIGHLIGHT_LINES + 9);
    let fill2 = t0.elapsed();
    assert_eq!(hl2.valid_lines(), MAX_HIGHLIGHT_LINES);
    println!(
        "[4] line budget: {} lines cached (cap {}), fill {:?}",
        hl2.valid_lines(),
        MAX_HIGHLIGHT_LINES,
        fill2
    );

    // 5) Deterministic memory ceiling for the highlighter cache.
    //    Vec growth can keep up to <2x capacity; account for that explicitly.
    let per_line_overhead = size_of::<Vec<Token>>() + size_of::<LexState>();
    let tokens_bytes = MAX_HIGHLIGHT_TOKENS * size_of::<Token>() * 2;
    let lines_bytes = MAX_HIGHLIGHT_LINES * per_line_overhead;
    let total = tokens_bytes + lines_bytes;
    println!(
        "[5] structural bound: Token={}B, Vec<Token>={}B, LexState={}B\n    \
         <= {} tokens x {}B x2 = {:.1} MB + {} lines x {}B = {:.1} MB\n    \
         => highlighter cache <= {:.1} MB; document text itself <= 256.0 MB (MAX_FILE_BYTES)",
        size_of::<Token>(),
        size_of::<Vec<Token>>(),
        size_of::<LexState>(),
        MAX_HIGHLIGHT_TOKENS,
        size_of::<Token>(),
        tokens_bytes as f64 / (1024.0 * 1024.0),
        MAX_HIGHLIGHT_LINES,
        per_line_overhead,
        lines_bytes as f64 / (1024.0 * 1024.0),
        total as f64 / (1024.0 * 1024.0),
    );
}
