use crate::error::CoreError;
use encoding_rs::{Encoding, GB18030, UTF_16BE, UTF_16LE, UTF_8};
use std::fs;
use std::io::Write;
use std::path::Path;

/// Largest file we are willing to load into memory (256 MB).
pub const MAX_FILE_BYTES: u64 = 256 * 1024 * 1024;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Eol {
    Lf,
    CrLf,
}

impl Eol {
    pub fn label(self) -> &'static str {
        match self {
            Eol::Lf => "LF",
            Eol::CrLf => "CRLF",
        }
    }

    pub fn from_text(text: &str) -> Self {
        if text.contains("\r\n") {
            Eol::CrLf
        } else {
            Eol::Lf
        }
    }
}

pub struct LoadedFile {
    pub text: String,
    pub encoding: &'static Encoding,
    pub bom: bool,
    pub eol: Eol,
}

/// Decode raw bytes into text, detecting BOM / UTF-8 / GB18030 and rejecting
/// binary data.
pub fn decode_bytes(bytes: &[u8]) -> Result<LoadedFile, CoreError> {
    // UTF-8 BOM
    if bytes.starts_with(&[0xEF, 0xBB, 0xBF]) {
        let (cow, _) = UTF_8.decode_without_bom_handling(&bytes[3..]);
        let text = cow.into_owned();
        let eol = Eol::from_text(&text);
        return Ok(LoadedFile {
            text,
            encoding: UTF_8,
            bom: true,
            eol,
        });
    }
    // UTF-16 BOMs
    if bytes.starts_with(&[0xFF, 0xFE]) {
        let text = decode_utf16_strict(&bytes[2..], UTF_16LE);
        let eol = Eol::from_text(&text);
        return Ok(LoadedFile {
            text,
            encoding: UTF_16LE,
            bom: true,
            eol,
        });
    }
    if bytes.starts_with(&[0xFE, 0xFF]) {
        let text = decode_utf16_strict(&bytes[2..], UTF_16BE);
        let eol = Eol::from_text(&text);
        return Ok(LoadedFile {
            text,
            encoding: UTF_16BE,
            bom: true,
            eol,
        });
    }

    // Binary sniff: NUL bytes in the first 8 KiB are not text.
    let sniff_len = bytes.len().min(8192);
    if bytes[..sniff_len].contains(&0) {
        return Err(CoreError::BinaryFile);
    }

    // Valid UTF-8 fast path.
    if let Ok(s) = std::str::from_utf8(bytes) {
        let text = s.to_owned();
        let eol = Eol::from_text(&text);
        return Ok(LoadedFile {
            text,
            encoding: UTF_8,
            bom: false,
            eol,
        });
    }

    // Chinese legacy text: try GB18030 strictly before falling back to lossy UTF-8.
    if let Some(cow) = GB18030.decode_without_bom_handling_and_without_replacement(bytes) {
        let text = cow.into_owned();
        let eol = Eol::from_text(&text);
        return Ok(LoadedFile {
            text,
            encoding: GB18030,
            bom: false,
            eol,
        });
    }

    // Lossy UTF-8 fallback (keeps the file editable instead of failing).
    let (cow, _) = UTF_8.decode_without_bom_handling(bytes);
    let text = cow.into_owned();
    let eol = Eol::from_text(&text);
    Ok(LoadedFile {
        text,
        encoding: UTF_8,
        bom: false,
        eol,
    })
}

fn decode_utf16_strict(bytes: &[u8], enc: &'static Encoding) -> String {
    // UTF-16 without replacement; odd trailing byte is ignored.
    let even = &bytes[..bytes.len() - (bytes.len() % 2)];
    enc.decode_without_bom_handling_and_without_replacement(even)
        .map(|c| c.into_owned())
        .unwrap_or_else(|| enc.decode_without_bom_handling(bytes).0.into_owned())
}

pub fn load_file(path: &Path) -> Result<LoadedFile, CoreError> {
    let meta = fs::metadata(path)
        .map_err(|e| CoreError::Io(format!("无法读取 {}：{}", path.display(), e)))?;
    if !meta.is_file() {
        return Err(CoreError::Io(format!("不是文件：{}", path.display())));
    }
    if meta.len() > MAX_FILE_BYTES {
        return Err(CoreError::TooLarge {
            size: meta.len(),
            limit: MAX_FILE_BYTES,
        });
    }
    let bytes =
        fs::read(path).map_err(|e| CoreError::Io(format!("无法读取 {}：{}", path.display(), e)))?;
    decode_bytes(&bytes)
}

fn bom_bytes(encoding: &'static Encoding) -> Option<&'static [u8]> {
    if encoding == UTF_8 {
        Some(&[0xEF, 0xBB, 0xBF])
    } else if encoding == UTF_16LE {
        Some(&[0xFF, 0xFE])
    } else if encoding == UTF_16BE {
        Some(&[0xFE, 0xFF])
    } else {
        None
    }
}

/// Encode text for saving, preserving the original encoding and BOM.
pub fn encode_text(text: &str, encoding: &'static Encoding, bom: bool) -> Vec<u8> {
    // encoding_rs can decode UTF-16 but cannot encode to it; do it by hand.
    if encoding == UTF_16LE || encoding == UTF_16BE {
        let mut data = Vec::with_capacity(text.len() * 2 + 2);
        if bom {
            if let Some(b) = bom_bytes(encoding) {
                data.extend_from_slice(b);
            }
        }
        let le = encoding == UTF_16LE;
        for u in text.encode_utf16() {
            let bytes = if le { u.to_le_bytes() } else { u.to_be_bytes() };
            data.extend_from_slice(&bytes);
        }
        return data;
    }
    let (encoded, _, _) = encoding.encode(text);
    let mut data = Vec::with_capacity(encoded.len() + 3);
    if bom {
        if let Some(b) = bom_bytes(encoding) {
            data.extend_from_slice(b);
        }
    }
    data.extend_from_slice(&encoded);
    data
}

/// Write `data` atomically: temp file in the same directory, fsync, rename.
/// Falls back to a direct write when the temp file cannot be created/renamed.
pub fn write_file_atomic(path: &Path, data: &[u8]) -> Result<(), CoreError> {
    let parent = path.parent().filter(|p| !p.as_os_str().is_empty());
    let file_name = path
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| "file".to_string());
    let tmp = match parent {
        Some(dir) => dir.join(format!(".{}.endmce.tmp", file_name)),
        None => Path::new(&format!(".{}.endmce.tmp", file_name)).to_path_buf(),
    };

    let tmp_result = (|| -> std::io::Result<()> {
        let mut f = fs::File::create(&tmp)?;
        f.write_all(data)?;
        f.sync_all()?;
        drop(f);
        fs::rename(&tmp, path)?;
        Ok(())
    })();

    match tmp_result {
        Ok(()) => Ok(()),
        Err(tmp_err) => {
            let _ = fs::remove_file(&tmp);
            fs::write(path, data).map_err(|e| {
                CoreError::Io(format!(
                    "保存失败 {}：{}（临时文件：{}）",
                    path.display(),
                    e,
                    tmp_err
                ))
            })
        }
    }
}
