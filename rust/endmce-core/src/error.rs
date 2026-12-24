use std::fmt;

/// All errors that can cross the core boundary.
///
/// The JNI layer maps each variant to a Java exception class; every message is
/// user-readable (Chinese) so the UI can show it directly.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CoreError {
    Io(String),
    BinaryFile,
    TooLarge { size: u64, limit: u64 },
    InvalidRange { start: usize, end: usize, len: usize },
    InvalidPosition { pos: usize, len: usize },
    UnknownDocument(i64),
    UnknownLanguage(String),
    InvalidLine { line: usize, lines: usize },
    Internal(String),
}

impl CoreError {
    /// Java exception class used by the JNI bridge.
    pub fn java_exception(&self) -> &'static str {
        match self {
            CoreError::Io(_) | CoreError::BinaryFile | CoreError::TooLarge { .. } => {
                "java/io/IOException"
            }
            CoreError::UnknownDocument(_) | CoreError::Internal(_) => {
                "java/lang/IllegalStateException"
            }
            _ => "java/lang/IllegalArgumentException",
        }
    }
}

impl fmt::Display for CoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CoreError::Io(msg) => write!(f, "IO 错误：{}", msg),
            CoreError::BinaryFile => write!(f, "这是二进制文件，暂不支持按文本编辑"),
            CoreError::TooLarge { size, limit } => write!(
                f,
                "文件过大（{} MB），超过 {} MB 上限",
                size / (1024 * 1024),
                limit / (1024 * 1024)
            ),
            CoreError::InvalidRange { start, end, len } => {
                write!(f, "无效范围 [{}, {})，文档长度 {}", start, end, len)
            }
            CoreError::InvalidPosition { pos, len } => {
                write!(f, "无效位置 {}，文档长度 {}", pos, len)
            }
            CoreError::UnknownDocument(id) => write!(f, "文档不存在或已关闭（id={}）", id),
            CoreError::UnknownLanguage(id) => write!(f, "未知语言：{}", id),
            CoreError::InvalidLine { line, lines } => {
                write!(f, "无效行号 {}，共 {} 行", line, lines)
            }
            CoreError::Internal(msg) => write!(f, "内部错误：{}", msg),
        }
    }
}

impl std::error::Error for CoreError {}

impl From<std::io::Error> for CoreError {
    fn from(e: std::io::Error) -> Self {
        CoreError::Io(e.to_string())
    }
}
