use std::collections::HashSet;
use std::sync::OnceLock;

#[derive(Clone, Copy, PartialEq, Eq, Debug, Default)]
pub enum LexMode {
    #[default]
    Plain,
    Code,
    Markup,
    Markdown,
    /// Rusted Warfare shell config language (default `.Rw_Shell.mtsx` definition):
    /// `$var`, `${…}`, `$(func …)`, `` `func …` ``, `[section]`, `#` colour literals / comments.
    RwShell,
}

/// Static description of one language's highlighting rules.
///
/// The table is built once (see [`languages`]) and shared read-only afterwards.
#[derive(Clone, Debug, Default)]
pub struct LanguageDef {
    pub id: &'static str,
    pub name: &'static str,
    pub extensions: &'static [&'static str],
    pub mode: LexMode,
    pub line_comments: &'static [&'static str],
    pub block_comment: Option<(&'static str, &'static str)>,
    pub nested_block_comment: bool,
    pub keywords: HashSet<&'static str>,
    pub types: HashSet<&'static str>,
    pub constants: HashSet<&'static str>,
    pub triple_quotes: bool,
    pub backtick_strings: bool,
    pub single_quote_strings: bool,
    pub rust_lifetimes: bool,
    pub decorators: bool,
    pub hash_attributes: bool,
    pub c_preprocessor: bool,
    pub property_after_dot: bool,
    pub uppercase_constants: bool,
    /// String literals immediately followed by `:` are object keys (JSON).
    pub json_keys: bool,
    /// `name!(...)` / `name![...]` macro invocations are highlighted as functions.
    pub macro_bang: bool,
}

fn set(words: &[&'static str]) -> HashSet<&'static str> {
    words.iter().copied().collect()
}

pub fn languages() -> &'static [LanguageDef] {
    static LANGS: OnceLock<Vec<LanguageDef>> = OnceLock::new();
    LANGS.get_or_init(build_all)
}

pub fn language_at(index: usize) -> &'static LanguageDef {
    let all = languages();
    all.get(index).unwrap_or_else(|| &all[all.len() - 1])
}

pub fn find_by_id(id: &str) -> Option<usize> {
    languages()
        .iter()
        .position(|l| l.id.eq_ignore_ascii_case(id) || l.name.eq_ignore_ascii_case(id))
}

pub fn plain_index() -> usize {
    languages().len() - 1
}

/// Detect a language from a file name (extension) and a content prefix (shebang).
pub fn detect(filename: &str, content_prefix: &str) -> usize {
    let lower = filename.to_ascii_lowercase();
    let base = lower.rsplit(['/', '\\']).next().unwrap_or(&lower);
    if let Some(idx) = detect_by_name(base) {
        return idx;
    }
    if let Some(idx) = detect_by_shebang(content_prefix) {
        return idx;
    }
    plain_index()
}

fn detect_by_name(base: &str) -> Option<usize> {
    // Exact file names first.
    let exact: &[(&str, &str)] = &[
        ("makefile", "shell"),
        ("gnumakefile", "shell"),
        ("dockerfile", "shell"),
        (".bashrc", "shell"),
        (".zshrc", "shell"),
        (".profile", "shell"),
    ];
    for (name, id) in exact {
        if base == *name {
            return find_by_id(id);
        }
    }
    let ext = base.rsplit('.').next()?;
    if ext == base {
        return None; // no dot at all
    }
    for (i, lang) in languages().iter().enumerate() {
        if lang.extensions.iter().any(|e| e.eq_ignore_ascii_case(ext)) {
            return Some(i);
        }
    }
    None
}

fn detect_by_shebang(prefix: &str) -> Option<usize> {
    let first = prefix.lines().next()?.trim();
    if !first.starts_with("#!") {
        return None;
    }
    let line = first.to_ascii_lowercase();
    let id = if line.contains("python") {
        "python"
    } else if line.contains("node") || line.contains("deno") || line.contains("bun") {
        "javascript"
    } else if line.contains("bash") || line.contains("sh") || line.contains("zsh") {
        "shell"
    } else if line.contains("rust") {
        "rust"
    } else {
        return None;
    };
    find_by_id(id)
}

fn build_all() -> Vec<LanguageDef> {
    let mut v = Vec::new();

    // ---------------- Rust ----------------
    v.push(LanguageDef {
        id: "rust",
        name: "Rust",
        extensions: &["rs"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        nested_block_comment: true,
        keywords: set(&[
            "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum",
            "extern", "fn", "for", "if", "impl", "in", "let", "loop", "match", "mod", "move",
            "mut", "pub", "ref", "return", "self", "Self", "static", "struct", "super", "trait",
            "type", "unsafe", "use", "where", "while", "union", "macro", "macro_rules", "yield",
            "try", "gen",
        ]),
        types: set(&[
            "i8", "i16", "i32", "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128",
            "usize", "f32", "f64", "bool", "char", "str", "String", "Vec", "Option", "Result",
            "Box", "Rc", "Arc", "Cell", "RefCell", "HashMap", "HashSet", "BTreeMap", "BTreeSet",
            "PathBuf", "Path", "Cow", "Pin", "Ordering", "Duration", "Instant", "Mutex", "RwLock",
            "Sender", "Receiver", "Iterator", "Clone", "Copy", "Debug", "Default", "Display",
            "Error", "Send", "Sync", "Sized", "Drop", "Fn", "FnMut", "FnOnce", "From", "Into",
            "TryFrom", "TryInto", "AsRef", "AsMut", "Deref", "PartialEq", "Eq", "PartialOrd", "Ord",
            "Hash", "serde", "Serialize", "Deserialize",
        ]),
        constants: set(&["true", "false", "None", "Some", "Ok", "Err"]),
        rust_lifetimes: true,
        hash_attributes: true,
        macro_bang: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- Kotlin ----------------
    v.push(LanguageDef {
        id: "kotlin",
        name: "Kotlin",
        extensions: &["kt", "kts"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        nested_block_comment: true,
        keywords: set(&[
            "as", "break", "class", "continue", "do", "else", "for", "fun", "if", "in",
            "interface", "is", "object", "package", "return", "super", "this", "throw", "try",
            "typealias", "typeof", "val", "var", "when", "while", "by", "catch", "constructor",
            "delegate", "dynamic", "field", "file", "finally", "get", "import", "init", "param",
            "property", "receiver", "set", "setparam", "where", "actual", "abstract", "annotation",
            "companion", "const", "crossinline", "data", "enum", "expect", "external", "final",
            "infix", "inline", "inner", "internal", "lateinit", "noinline", "open", "operator",
            "out", "override", "private", "protected", "public", "reified", "sealed", "suspend",
            "tailrec", "vararg", "value", "soft", "yield",
        ]),
        types: set(&[
            "Int", "Long", "Short", "Byte", "Float", "Double", "Boolean", "Char", "String", "Unit",
            "Any", "Nothing", "List", "Map", "Set", "Array", "MutableList", "MutableMap",
            "MutableSet", "Pair", "Triple", "Sequence", "IntArray", "LongArray", "ByteArray",
            "CharArray", "BooleanArray", "FloatArray", "DoubleArray", "Throwable", "Exception",
            "Comparable", "Iterable", "Collection", "Result", "Nothing",
        ]),
        constants: set(&["true", "false", "null"]),
        triple_quotes: true,
        single_quote_strings: true,
        decorators: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- Java ----------------
    v.push(LanguageDef {
        id: "java",
        name: "Java",
        extensions: &["java"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "abstract", "assert", "break", "case", "catch", "class", "const", "continue", "default",
            "do", "else", "enum", "extends", "final", "finally", "for", "goto", "if", "implements",
            "import", "instanceof", "interface", "native", "new", "package", "private", "protected",
            "public", "return", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "var", "volatile", "while", "record", "sealed",
            "permits", "yield", "assert",
        ]),
        types: set(&[
            "boolean", "byte", "char", "double", "float", "int", "long", "short", "void", "String",
            "Object", "Integer", "Long", "Boolean", "Double", "Float", "Character", "Byte", "Short",
            "List", "Map", "Set", "ArrayList", "HashMap", "HashSet", "Collection", "Iterable",
            "Optional", "Stream", "Throwable", "Exception", "RuntimeException", "Thread", "Runnable",
        ]),
        constants: set(&["true", "false", "null"]),
        triple_quotes: true,
        single_quote_strings: true,
        decorators: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- JavaScript ----------------
    v.push(LanguageDef {
        id: "javascript",
        name: "JavaScript",
        extensions: &["js", "mjs", "cjs", "jsx"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger",
            "default", "delete", "do", "else", "export", "extends", "finally", "for", "from",
            "function", "get", "if", "import", "in", "instanceof", "let", "new", "of", "return",
            "set", "static", "super", "switch", "this", "throw", "try", "typeof", "var", "void",
            "while", "with", "yield",
        ]),
        types: set(&[
            "Array", "Object", "String", "Number", "Boolean", "Promise", "Map", "Set", "WeakMap",
            "WeakSet", "Date", "RegExp", "Error", "JSON", "Symbol", "BigInt", "Function", "Math",
            "console", "window", "document",
        ]),
        constants: set(&["true", "false", "null", "undefined", "NaN", "Infinity"]),
        backtick_strings: true,
        single_quote_strings: true,
        property_after_dot: true,
        uppercase_constants: true,
        ..Default::default()
    });

    // ---------------- TypeScript ----------------
    v.push(LanguageDef {
        id: "typescript",
        name: "TypeScript",
        extensions: &["ts", "tsx", "mts", "cts"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger",
            "default", "delete", "do", "else", "export", "extends", "finally", "for", "from",
            "function", "get", "if", "import", "in", "instanceof", "let", "new", "of", "return",
            "set", "static", "super", "switch", "this", "throw", "try", "typeof", "var", "void",
            "while", "with", "yield", "interface", "type", "enum", "implements", "namespace",
            "module", "declare", "abstract", "as", "is", "keyof", "readonly", "public", "private",
            "protected", "infer", "satisfies", "override", "out", "asserts", "accessor", "using",
        ]),
        types: set(&[
            "any", "unknown", "never", "number", "string", "boolean", "object", "void", "bigint",
            "symbol", "Array", "Object", "String", "Number", "Boolean", "Promise", "Map", "Set",
            "Date", "RegExp", "Error", "JSON", "Record", "Partial", "Required", "Readonly", "Pick",
            "Omit", "Exclude", "Extract", "NonNullable", "ReturnType", "Parameters", "Function",
        ]),
        constants: set(&["true", "false", "null", "undefined", "NaN", "Infinity"]),
        backtick_strings: true,
        single_quote_strings: true,
        decorators: true,
        property_after_dot: true,
        uppercase_constants: true,
        ..Default::default()
    });

    // ---------------- JSON ----------------
    v.push(LanguageDef {
        id: "json",
        name: "JSON",
        extensions: &["json", "jsonc", "json5"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[]),
        types: set(&[]),
        constants: set(&["true", "false", "null"]),
        single_quote_strings: true,
        property_after_dot: false,
        json_keys: true,
        ..Default::default()
    });

    // ---------------- Python ----------------
    v.push(LanguageDef {
        id: "python",
        name: "Python",
        extensions: &["py", "pyw", "pyi"],
        mode: LexMode::Code,
        line_comments: &["#"],
        keywords: set(&[
            "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del",
            "elif", "else", "except", "finally", "for", "from", "global", "if", "import", "in",
            "is", "lambda", "nonlocal", "not", "or", "pass", "raise", "return", "try", "while",
            "with", "yield", "match", "case", "True", "False", "None",
        ]),
        types: set(&[
            "int", "float", "str", "bool", "list", "dict", "set", "tuple", "bytes", "object",
            "type", "print", "len", "range", "open", "enumerate", "zip", "map", "filter", "sum",
            "min", "max", "abs", "isinstance", "super", "sorted", "reversed", "any", "all",
            "input", "format", "Exception", "ValueError", "TypeError", "KeyError", "RuntimeError",
        ]),
        constants: set(&["True", "False", "None", "self", "cls"]),
        triple_quotes: true,
        single_quote_strings: true,
        decorators: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- C ----------------
    v.push(LanguageDef {
        id: "c",
        name: "C",
        extensions: &["c", "h"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "auto", "break", "case", "const", "continue", "default", "do", "else", "enum", "extern",
            "for", "goto", "if", "inline", "register", "restrict", "return", "sizeof", "static",
            "struct", "switch", "typedef", "union", "volatile", "while", "_Alignas", "_Alignof",
            "_Atomic", "_Bool", "_Generic", "_Noreturn", "_Static_assert", "_Thread_local",
        ]),
        types: set(&[
            "char", "double", "float", "int", "long", "short", "signed", "unsigned", "void",
            "size_t", "ssize_t", "ptrdiff_t", "int8_t", "int16_t", "int32_t", "int64_t", "uint8_t",
            "uint16_t", "uint32_t", "uint64_t", "bool", "FILE", "uintptr_t", "intptr_t",
        ]),
        constants: set(&["NULL", "true", "false", "EOF", "stdin", "stdout", "stderr"]),
        single_quote_strings: true,
        c_preprocessor: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- C++ ----------------
    v.push(LanguageDef {
        id: "cpp",
        name: "C++",
        extensions: &["cpp", "cc", "cxx", "hpp", "hh", "hxx", "ino"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "alignas", "alignof", "and", "and_eq", "asm", "auto", "bitand", "bitor", "break",
            "case", "catch", "class", "compl", "concept", "const", "consteval", "constexpr",
            "constinit", "const_cast", "continue", "co_await", "co_return", "co_yield", "decltype",
            "default", "delete", "do", "dynamic_cast", "else", "enum", "explicit", "export",
            "extern", "for", "friend", "goto", "if", "inline", "mutable", "namespace", "new",
            "noexcept", "not", "not_eq", "operator", "or", "or_eq", "private", "protected", "public",
            "register", "reinterpret_cast", "requires", "return", "sizeof", "static", "static_assert",
            "static_cast", "struct", "switch", "template", "this", "thread_local", "throw", "try",
            "typedef", "typeid", "typename", "union", "using", "virtual", "volatile", "while",
            "xor", "xor_eq", "override", "final", "import", "module",
        ]),
        types: set(&[
            "bool", "char", "char8_t", "char16_t", "char32_t", "double", "float", "int", "long",
            "short", "signed", "unsigned", "void", "wchar_t", "size_t", "ssize_t", "ptrdiff_t",
            "int8_t", "int16_t", "int32_t", "int64_t", "uint8_t", "uint16_t", "uint32_t", "uint64_t",
            "std", "string", "vector", "map", "set", "unordered_map", "unordered_set", "shared_ptr",
            "unique_ptr", "weak_ptr", "optional", "string_view", "array", "pair", "tuple",
            "function", "thread", "mutex", "cout", "cerr", "cin", "endl",
        ]),
        constants: set(&["true", "false", "nullptr", "NULL"]),
        single_quote_strings: true,
        c_preprocessor: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- C# ----------------
    v.push(LanguageDef {
        id: "csharp",
        name: "C#",
        extensions: &["cs"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "abstract", "as", "async", "await", "base", "break", "case", "catch", "checked", "class",
            "const", "continue", "default", "delegate", "do", "else", "enum", "event", "explicit",
            "extern", "finally", "fixed", "for", "foreach", "goto", "if", "implicit", "in",
            "interface", "internal", "is", "lock", "namespace", "new", "operator", "out", "override",
            "params", "private", "protected", "public", "readonly", "ref", "return", "sealed",
            "sizeof", "stackalloc", "static", "struct", "switch", "this", "throw", "try", "typeof",
            "unchecked", "unsafe", "using", "var", "virtual", "volatile", "while", "yield", "record",
            "init", "required", "file", "global", "with", "when", "where", "get", "set", "partial",
        ]),
        types: set(&[
            "bool", "byte", "char", "decimal", "double", "float", "int", "long", "object", "sbyte",
            "short", "string", "uint", "ulong", "ushort", "void", "Task", "List", "Dictionary",
            "IEnumerable", "IList", "String", "Int32", "Int64", "Boolean", "Double", "Single",
            "Exception", "Action", "Func", "Nullable", "Span", "Guid", "DateTime", "TimeSpan",
        ]),
        constants: set(&["true", "false", "null"]),
        triple_quotes: true,
        single_quote_strings: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- Go ----------------
    v.push(LanguageDef {
        id: "go",
        name: "Go",
        extensions: &["go"],
        mode: LexMode::Code,
        line_comments: &["//"],
        block_comment: Some(("/*", "*/")),
        keywords: set(&[
            "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough",
            "for", "func", "go", "goto", "if", "import", "interface", "map", "package", "range",
            "return", "select", "struct", "switch", "type", "var",
        ]),
        types: set(&[
            "bool", "byte", "complex64", "complex128", "error", "float32", "float64", "int", "int8",
            "int16", "int32", "int64", "rune", "string", "uint", "uint8", "uint16", "uint32",
            "uint64", "uintptr", "any", "make", "len", "cap", "append", "new", "panic", "recover",
            "print", "println", "delete", "copy", "close",
        ]),
        constants: set(&["true", "false", "nil", "iota"]),
        single_quote_strings: true,
        backtick_strings: true,
        uppercase_constants: true,
        property_after_dot: true,
        ..Default::default()
    });

    // ---------------- Shell ----------------
    v.push(LanguageDef {
        id: "shell",
        name: "Shell",
        extensions: &["sh", "bash", "zsh"],
        mode: LexMode::Code,
        line_comments: &["#"],
        keywords: set(&[
            "if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case",
            "esac", "in", "function", "select", "time", "coproc", "local", "export", "readonly",
            "declare", "typeset", "unset", "shift", "return", "exit", "break", "continue", "source",
            "alias", "eval", "exec", "trap", "set",
        ]),
        types: set(&[
            "echo", "printf", "read", "cd", "pwd", "test", "cat", "grep", "sed", "awk", "find",
            "xargs", "ls", "cp", "mv", "rm", "mkdir", "touch", "chmod", "chown", "curl", "wget",
            "git", "sudo", "chmod", "cut", "sort", "uniq", "head", "tail", "wc", "tr", "tee",
        ]),
        constants: set(&["true", "false", "HOME", "PATH"]),
        single_quote_strings: true,
        uppercase_constants: false,
        ..Default::default()
    });

    // ---------------- TOML ----------------
    v.push(LanguageDef {
        id: "toml",
        name: "TOML",
        extensions: &["toml"],
        mode: LexMode::Code,
        line_comments: &["#"],
        constants: set(&["true", "false"]),
        triple_quotes: true,
        single_quote_strings: true,
        ..Default::default()
    });

    // ---------------- YAML ----------------
    v.push(LanguageDef {
        id: "yaml",
        name: "YAML",
        extensions: &["yml", "yaml"],
        mode: LexMode::Code,
        line_comments: &["#"],
        constants: set(&["true", "false", "null", "yes", "no", "on", "off"]),
        single_quote_strings: true,
        ..Default::default()
    });

    // ---------------- HTML / XML ----------------
    v.push(LanguageDef {
        id: "html",
        name: "HTML",
        extensions: &["html", "htm", "vue", "svelte"],
        mode: LexMode::Markup,
        ..Default::default()
    });
    v.push(LanguageDef {
        id: "xml",
        name: "XML",
        extensions: &["xml", "svg", "xhtml", "plist", "xsd", "xsl"],
        mode: LexMode::Markup,
        ..Default::default()
    });

    // ---------------- Markdown ----------------
    v.push(LanguageDef {
        id: "markdown",
        name: "Markdown",
        extensions: &["md", "markdown", "mdx"],
        mode: LexMode::Markdown,
        ..Default::default()
    });

    // ---------------- Rusted Warfare Shell (default-assembled .Rw_Shell.mtsx) ----------------
    v.push(LanguageDef {
        id: "rw_shell",
        name: "Rusted Warfare Shell",
        extensions: &["ini", "txt", "template", "rw_shell"],
        mode: LexMode::RwShell,
        ..Default::default()
    });

    // ---------------- Plain text (must stay last) ----------------
    v.push(LanguageDef {
        id: "plain",
        name: "纯文本",
        extensions: &["log", "text", "csv", "tsv", "conf", "cfg", "properties"],
        mode: LexMode::Plain,
        ..Default::default()
    });

    v
}
