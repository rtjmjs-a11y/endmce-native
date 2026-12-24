//! JNI bridge between Kotlin (`com.endmce.app.core.NativeBridge`) and endmce-core.
//!
//! Rules for keeping crashes out of the app:
//! * every entry point runs inside `catch_unwind`; a Rust panic becomes a Java
//!   exception instead of aborting the process;
//! * core errors are thrown as Java exceptions with readable messages;
//! * documents live in one global registry keyed by id, so a stale id can only
//!   produce an exception, never a dangling pointer.

use endmce_core::{CoreError, Document};
use jni::objects::{JClass, JIntArray, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Mutex, OnceLock};

static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn docs() -> &'static Mutex<HashMap<i64, Document>> {
    static DOCS: OnceLock<Mutex<HashMap<i64, Document>>> = OnceLock::new();
    DOCS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn jerr(e: jni::errors::Error) -> CoreError {
    CoreError::Internal(format!("JNI: {}", e))
}

fn jbool(b: bool) -> jboolean {
    if b {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

fn java_str(env: &mut JNIEnv, s: &JString) -> Result<String, CoreError> {
    env.get_string(s).map(|js| js.into()).map_err(jerr)
}

fn run<R>(env: &mut JNIEnv, f: impl FnOnce(&mut JNIEnv) -> Result<R, CoreError>) -> Option<R> {
    let result = catch_unwind(AssertUnwindSafe(|| f(&mut *env)));
    match result {
        Ok(Ok(v)) => Some(v),
        Ok(Err(e)) => {
            let _ = env.throw_new(e.java_exception(), e.to_string());
            None
        }
        Err(_) => {
            let _ = env.throw_new("java/lang/RuntimeException", "endmce native panic");
            None
        }
    }
}

fn with_doc<R>(
    id: jlong,
    f: impl FnOnce(&mut Document) -> Result<R, CoreError>,
) -> Result<R, CoreError> {
    let mut map = docs()
        .lock()
        .map_err(|_| CoreError::Internal("文档表锁失效".to_string()))?;
    let doc = map
        .get_mut(&id)
        .ok_or(CoreError::UnknownDocument(id as i64))?;
    f(doc)
}

fn new_string(env: &mut JNIEnv, s: &str) -> Result<jstring, CoreError> {
    Ok(env.new_string(s).map_err(jerr)?.into_raw())
}

fn new_int_array(env: &mut JNIEnv, values: &[jint]) -> Result<jintArray, CoreError> {
    let arr: JIntArray = env
        .new_int_array(values.len() as i32)
        .map_err(jerr)?;
    env.set_int_array_region(&arr, 0, values).map_err(jerr)?;
    Ok(arr.into_raw())
}

// ------------------------------------------------------------------ lifecycle

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeVersion<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    run(&mut env, |env| new_string(env, endmce_core::VERSION))
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeOpenFile<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jlong {
    run(&mut env, |env| {
        let path = java_str(env, &path)?;
        let doc = Document::open_file(Path::new(&path))?;
        let id = NEXT_ID.fetch_add(1, Ordering::SeqCst);
        let mut map = docs()
            .lock()
            .map_err(|_| CoreError::Internal("文档表锁失效".to_string()))?;
        map.insert(id, doc);
        Ok(id)
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeNewDoc<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    text: JString<'local>,
    title: JString<'local>,
) -> jlong {
    run(&mut env, |env| {
        let text = java_str(env, &text)?;
        let title = java_str(env, &title)?;
        let doc = Document::new_document(text, &title);
        let id = NEXT_ID.fetch_add(1, Ordering::SeqCst);
        let mut map = docs()
            .lock()
            .map_err(|_| CoreError::Internal("文档表锁失效".to_string()))?;
        map.insert(id, doc);
        Ok(id)
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeCloseDoc<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jboolean {
    run(&mut env, |_env| {
        let mut map = docs()
            .lock()
            .map_err(|_| CoreError::Internal("文档表锁失效".to_string()))?;
        Ok(jbool(map.remove(&id).is_some()))
    })
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeSaveDoc<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jboolean {
    run(&mut env, |_env| {
        with_doc(id, |doc| {
            doc.save()?;
            Ok(jbool(true))
        })
    })
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeSaveDocAs<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    path: JString<'local>,
) -> jboolean {
    run(&mut env, |env| {
        let path = java_str(env, &path)?;
        with_doc(id, |doc| {
            doc.save_as(Path::new(&path))?;
            Ok(jbool(true))
        })
    })
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeRelocateDoc<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    path: JString<'local>,
) -> jboolean {
    run(&mut env, |env| {
        let path = java_str(env, &path)?;
        with_doc(id, |doc| {
            doc.relocate(Path::new(&path));
            Ok(jbool(true))
        })
    })
    .unwrap_or(JNI_FALSE)
}

// ------------------------------------------------------------------ metadata

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocTitle<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jstring {
    run(&mut env, |env| {
        let s = with_doc(id, |d| Ok(d.title().to_string()))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocPath<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jstring {
    run(&mut env, |env| {
        let s = with_doc(id, |d| Ok(d.path_string()))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocLanguage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jstring {
    run(&mut env, |env| {
        let s = with_doc(id, |d| Ok(d.language_id().to_string()))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocLanguageName<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jstring {
    run(&mut env, |env| {
        let s = with_doc(id, |d| Ok(d.language_name().to_string()))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocEncoding<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jstring {
    run(&mut env, |env| {
        let s = with_doc(id, |d| Ok(d.encoding_name().to_string()))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocEol<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jstring {
    run(&mut env, |env| {
        let s = with_doc(id, |d| Ok(d.eol().label().to_string()))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocLineCount<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jint {
    run(&mut env, |_env| with_doc(id, |d| Ok(d.line_count() as jint))).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocMaxLineCells<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    tab_spaces: jint,
) -> jint {
    run(&mut env, |_env| {
        with_doc(id, |d| {
            let tabs = if tab_spaces <= 0 {
                4u32
            } else {
                (tab_spaces as u32).min(64)
            };
            Ok(d.max_line_cells(tabs).min(i32::MAX as usize) as jint)
        })
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocCharCount<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jint {
    run(&mut env, |_env| {
        with_doc(id, |d| Ok(d.len_utf16().min(i32::MAX as usize) as jint))
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocRevision<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jlong {
    run(&mut env, |_env| with_doc(id, |d| Ok(d.revision() as jlong))).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocDirty<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jboolean {
    run(&mut env, |_env| with_doc(id, |d| Ok(jbool(d.is_dirty())))).unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocCanUndo<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jboolean {
    run(&mut env, |_env| with_doc(id, |d| Ok(jbool(d.can_undo())))).unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocCanRedo<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jboolean {
    run(&mut env, |_env| with_doc(id, |d| Ok(jbool(d.can_redo())))).unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDocCursor<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jint {
    run(&mut env, |_env| with_doc(id, |d| Ok(d.cursor() as jint))).unwrap_or(0)
}

// ------------------------------------------------------------------ content

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeGetLines<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    first: jint,
    count: jint,
) -> jstring {
    run(&mut env, |env| {
        if first < 0 || count < 0 {
            return Err(CoreError::InvalidPosition {
                pos: first.max(count) as usize,
                len: 0,
            });
        }
        let s = with_doc(id, |d| {
            Ok(d.get_lines_joined(first as usize, count as usize))
        })?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeGetTokens<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    first: jint,
    count: jint,
) -> jintArray {
    run(&mut env, |env| {
        if first < 0 || count < 0 {
            return Err(CoreError::Internal("无效的 token 范围".to_string()));
        }
        let count = (count as usize).min(4096);
        let vals = with_doc(id, |d| Ok(d.get_tokens_packed(first as usize, count)))?;
        new_int_array(env, &vals)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeLineStarts<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    first: jint,
    count: jint,
) -> jintArray {
    run(&mut env, |env| {
        if first < 0 || count < 0 {
            return Err(CoreError::Internal("无效的行范围".to_string()));
        }
        let count = (count as usize).min(4096);
        let vals = with_doc(id, |d| Ok(d.line_starts(first as usize, count)))?;
        new_int_array(env, &vals)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeGetText<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    start: jint,
    end: jint,
) -> jstring {
    run(&mut env, |env| {
        if start < 0 || end < start {
            return Err(CoreError::InvalidRange {
                start: start.max(0) as usize,
                end: end.max(0) as usize,
                len: 0,
            });
        }
        let s = with_doc(id, |d| d.get_text(start as usize, end as usize))?;
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

// ------------------------------------------------------------------- editing

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeInsert<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    pos: jint,
    text: JString<'local>,
) -> jint {
    run(&mut env, |env| {
        let text = java_str(env, &text)?;
        if pos < 0 {
            return Err(CoreError::InvalidPosition {
                pos: pos as usize,
                len: 0,
            });
        }
        with_doc(id, |d| Ok(d.insert(pos as usize, &text)? as jint))
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeDelete<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    start: jint,
    end: jint,
) -> jint {
    run(&mut env, |_env| {
        if start < 0 || end < 0 {
            return Err(CoreError::InvalidRange {
                start: start.max(0) as usize,
                end: end.max(0) as usize,
                len: 0,
            });
        }
        with_doc(id, |d| Ok(d.delete(start as usize, end as usize)? as jint))
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeReplace<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    start: jint,
    end: jint,
    text: JString<'local>,
) -> jint {
    run(&mut env, |env| {
        let text = java_str(env, &text)?;
        if start < 0 || end < 0 {
            return Err(CoreError::InvalidRange {
                start: start.max(0) as usize,
                end: end.max(0) as usize,
                len: 0,
            });
        }
        with_doc(id, |d| Ok(d.replace(start as usize, end as usize, &text)? as jint))
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeReplaceAll<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    query: JString<'local>,
    replacement: JString<'local>,
    case_sensitive: jboolean,
) -> jint {
    run(&mut env, |env| {
        let query = java_str(env, &query)?;
        let replacement = java_str(env, &replacement)?;
        with_doc(id, |d| {
            Ok(d.replace_all(&query, &replacement, case_sensitive != 0)? as jint)
        })
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeUndo<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jint {
    run(&mut env, |_env| {
        with_doc(id, |d| Ok(d.undo().map(|p| p as jint).unwrap_or(-1)))
    })
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeRedo<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jint {
    run(&mut env, |_env| {
        with_doc(id, |d| Ok(d.redo().map(|p| p as jint).unwrap_or(-1)))
    })
    .unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeSetCursor<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    pos: jint,
) -> jint {
    run(&mut env, |_env| {
        if pos < 0 {
            return Err(CoreError::InvalidPosition {
                pos: pos as usize,
                len: 0,
            });
        }
        with_doc(id, |d| Ok(d.set_cursor(pos as usize) as jint))
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeBreakUndoGroup<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
) -> jboolean {
    run(&mut env, |_env| {
        with_doc(id, |d| {
            d.break_undo_group();
            Ok(jbool(true))
        })
    })
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativePosToLineCol<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    pos: jint,
) -> jintArray {
    run(&mut env, |env| {
        let (line, col) = with_doc(id, |d| Ok(d.pos_to_line_col(pos.max(0) as usize)))?;
        new_int_array(env, &[line as jint, col as jint])
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeLineColToPos<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    line: jint,
    col: jint,
) -> jint {
    run(&mut env, |_env| {
        with_doc(id, |d| {
            Ok(d.line_col_to_pos(line.max(0) as usize, col.max(0) as usize) as jint)
        })
    })
    .unwrap_or(0)
}

// ------------------------------------------------------------------ language

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeSetLanguage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    lang: JString<'local>,
) -> jboolean {
    run(&mut env, |env| {
        let lang = java_str(env, &lang)?;
        with_doc(id, |d| Ok(jbool(d.set_language(&lang)?)))
    })
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeLanguageList<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    run(&mut env, |env| {
        let s = endmce_core::syntax::language_ids();
        new_string(env, &s)
    })
    .unwrap_or(std::ptr::null_mut())
}

// -------------------------------------------------------------------- search

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeSearchAll<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    query: JString<'local>,
    case_sensitive: jboolean,
    limit: jint,
) -> jintArray {
    run(&mut env, |env| {
        let query = java_str(env, &query)?;
        let limit = (limit.max(0) as usize).min(200_000);
        let matches = with_doc(id, |d| {
            Ok(d.search_all(&query, case_sensitive != 0, limit))
        })?;
        let mut flat: Vec<jint> = Vec::with_capacity(matches.len() * 2);
        for m in matches {
            flat.push(m.start.min(i32::MAX as usize) as jint);
            flat.push(m.end.min(i32::MAX as usize) as jint);
        }
        new_int_array(env, &flat)
    })
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_endmce_app_core_NativeBridge_nativeFindNext<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    id: jlong,
    query: JString<'local>,
    from: jint,
    case_sensitive: jboolean,
    forward: jboolean,
) -> jintArray {
    run(&mut env, |env| {
        let query = java_str(env, &query)?;
        let found = with_doc(id, |d| {
            Ok(d.find_next(
                &query,
                from.max(0) as usize,
                case_sensitive != 0,
                forward != 0,
            ))
        })?;
        let vals: Vec<jint> = match found {
            Some(m) => vec![m.start as jint, m.end as jint],
            None => Vec::new(),
        };
        new_int_array(env, &vals)
    })
    .unwrap_or(std::ptr::null_mut())
}
