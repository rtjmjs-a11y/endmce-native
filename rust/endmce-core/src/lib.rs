//! endmce-core — the Rust engine behind the end Modular code editor.
//!
//! Design goals:
//! * **Performance**: rope text storage, per-line incremental lexing, streaming
//!   search, zero full-document copies on the hot paths.
//! * **Lowest error rate**: every operation validates its range, the lexer is a
//!   total function, and the public API speaks one offset unit (UTF-16) end to end.
//! * **Modularity**: text buffer, languages, incremental highlighting, search,
//!   file IO and document/undo are separate modules with no Android dependency.

pub mod buffer;
pub mod document;
pub mod error;
pub mod io;
pub mod languages;
pub mod search;
pub mod syntax;

pub use document::Document;
pub use error::CoreError;
pub use io::Eol;
pub use search::Match;
pub use syntax::{Token, TokenKind};

/// Core library version reported through JNI.
pub const VERSION: &str = env!("CARGO_PKG_VERSION");
