package com.endmce.app.ui

/** One validation problem inside a Rusted Warfare mod code document. */
data class RwIssue(
    /** 0-based line index in the document. */
    val line: Int,
    /** UTF-16 offset inside the raw line (inclusive). */
    val startCol: Int,
    /** UTF-16 offset inside the raw line (exclusive). */
    val endCol: Int,
    /** Human-readable Chinese error message. */
    val message: String,
)

/**
 * Semantic checker for Rusted Warfare unit/mod `.ini` code.
 *
 * Checks (after every edit):
 *  - section headers: malformed / empty / unknown (code-table template sections supported);
 *  - key names: missing colon/name, unknown or incomplete key names;
 *  - values: missing values, wrong value types (integer / float / time / boolean /
 *    price(s) / color / enum options, with list support), `${…}` / `%{}` / `$var`
 *    macros and `IGNORE` are exempt, malformed `${` is still reported;
 *  - light semantics: keys outside a section, strictLevel: 1 duplicate keys,
 *    strictLevel range 0–1, techLevel range 0–3;
 *  - inline comments: everything from `#` to end of line is ignored (the RW Shell
 *    lexer already paints it grey); `#RRGGBB` / `#AARRGGBB` remains a color value.
 */
object RwValidator {
    private val SECTION_RE = Regex("^\\s*\\[([^\\[\\]]*)]\\s*$")
    private val DEFINE_RE = Regex("^@(define|global)\\s+([^\\s:=]+)\\s*[:=]\\s*(.*)$")
    private val INT_RE = Regex("^[+-]?\\d+$")
    private val FLOAT_RE = Regex("^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?$")
    private val COLOR_RE = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    private val IDENT_RE = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private val ASCII_WORD_RE = Regex("[A-Za-z_][A-Za-z0-9_-]*")
    private val PRICE_ITEM_RE = Regex("^[A-Za-z_][A-Za-z0-9_]*\\s*=\\s*[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)$")
    private val LIST_SPLIT_RE = Regex("[,，\\s]+")
    private val LOGIC_SAFE_RE = Regex("^[A-Za-z0-9_\\s.()+\\-*/%<>=!&|,:@$'\"\\[\\]{}`]+$")
    private val CJK_RE = Regex("[\\u3400-\\u9fff\\uf900-\\ufaff]")

    /** Logic block keywords recognised by the structure/if checker. */
    private val LOGIC_WORDS = setOf(
        "if", "then", "elif", "else", "fi",
        "for", "while", "do", "done",
        "case", "in", "esac",
    )

    /** Common action/logic keys used by RW templates that are not in the unit sheet. */
    private val EXTRA_LOGIC_KEYS = setOf("logic", "condition")

    /** Logic expression / statement context (used to decide where if/else keywords are expected). */
    private val LOGIC_KEY_WORDS = setOf("if", "then", "elif", "else", "fi", "for", "while", "do", "done", "case", "esac", "in", "function")

    private data class DupCandidate(
        val line: Int,
        val startCol: Int,
        val endCol: Int,
        val key: String,
        val section: String,
    )

    /**
     * Validation applies to RW code files: `.ini`, `.template`, `mod-info.txt`,
     * and `.txt` files that actually contain a recognised `[section]` (so normal
     * prose `.txt` / `notes.txt` stays untouched).
     */
    fun isValidationTarget(fileName: String, text: String): Boolean {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase()
        if (base.endsWith(".ini") || base.endsWith(".template") || base == "mod-info.txt") return true
        if (base.endsWith(".txt")) {
            return text.lineSequence().any { raw ->
                val m = SECTION_RE.matchEntire(raw.trim())
                if (m != null) RwCompletion.lookupSection(m.groupValues[1].trim()) != null else false
            }
        }
        return false
    }

    fun validate(fileName: String, text: String): List<RwIssue> {
        if (!isValidationTarget(fileName, text)) return emptyList()
        val lines = text.split('\n').map { it.removeSuffix("\r") }

        // Pass 1: collect @define/@global names so bare macro names are recognised.
        val macros = HashSet<String>()
        for (raw in lines) {
            val t = raw.trim()
            if (t.isEmpty() || isCommentLine(t)) continue
            val d = DEFINE_RE.matchEntire(t)
            if (d != null) macros.add(d.groupValues[2])
        }

        val issues = ArrayList<RwIssue>()
        val dups = ArrayList<DupCandidate>()
        val seenBySection = HashMap<String, HashSet<String>>()
        var section = ""
        var strictLevel = 0

        for ((lineNo, raw) in lines.withIndex()) {
            val line = raw
            val trimmed = line.trim()
            if (trimmed.isEmpty() || isCommentLine(trimmed)) continue

            // ---- section header / malformed bracket line ----
            if (trimmed.startsWith("[")) {
                val hash = line.indexOf('#')
                val codeTrim = (if (hash >= 0) line.substring(0, hash) else line).trim()
                val start = line.indexOf(codeTrim)
                val sec = SECTION_RE.matchEntire(codeTrim)
                if (sec == null) {
                    issues.add(RwIssue(lineNo, start, start + codeTrim.length, "节格式错误：缺少右括号 ] 或有多余内容"))
                    section = ""
                    continue
                }
                val inner = sec.groupValues[1].trim()
                if (inner.isEmpty()) {
                    issues.add(RwIssue(lineNo, start, start + codeTrim.length, "节名不能为空"))
                    section = ""
                    continue
                }
                val item = RwCompletion.lookupSection(inner)
                if (item == null) {
                    issues.add(RwIssue(lineNo, start, start + codeTrim.length, "未知或未完成的节名：[$inner]"))
                }
                section = inner.lowercase()
                continue
            }

            // ---- macro definitions (@define / @global) are exempt from key/value checks ----
            if (trimmed.startsWith("@define") || trimmed.startsWith("@global")) {
                if (DEFINE_RE.matchEntire(trimmed) == null) {
                    val start = line.indexOf(trimmed)
                    issues.add(RwIssue(lineNo, start, start + trimmed.length, "宏定义格式不完整（应为 @define 名称: 值）"))
                }
                continue
            }

            // ---- key : value line ----
            val firstNonSpace = line.indexOfFirst { !it.isWhitespace() }
            if (firstNonSpace < 0) continue
            val firstHash = line.indexOf('#', firstNonSpace)
            val codeLimit = if (firstHash >= 0) firstHash else line.length
            val colon = line.indexOf(':', firstNonSpace).let { if (it in firstNonSpace until codeLimit) it else -1 }
            val eq = line.indexOf('=', firstNonSpace).let { if (it in firstNonSpace until codeLimit) it else -1 }
            val sep = when {
                colon >= 0 && (eq < 0 || colon < eq) -> colon
                eq >= 0 -> eq
                else -> -1
            }
            if (sep < 0) {
                // Bare logic statements (if … then … fi / functions / closing braces) are valid lines.
                if (!isLogicLineStart(trimmed)) {
                    val end = line.substring(0, codeLimit).trimEnd().length
                    issues.add(
                        RwIssue(
                            lineNo,
                            firstNonSpace,
                            end.coerceAtLeast(firstNonSpace + 1),
                            "缺少冒号（代码名或格式不完整）",
                        )
                    )
                }
                continue
            }
            val keyPart = line.substring(firstNonSpace, sep)
            val key = keyPart.trim()
            val keyEnd = firstNonSpace + keyPart.trimEnd().length
            if (key.isEmpty()) {
                issues.add(RwIssue(lineNo, firstNonSpace, sep + 1, "缺少代码名"))
                continue
            }
            val item = lookupKeyOrFallback(key)
            if (item == null) {
                issues.add(
                    RwIssue(
                        lineNo,
                        firstNonSpace,
                        keyEnd.coerceAtLeast(firstNonSpace + 1),
                        "未知或未完成的代码名：$key",
                    )
                )
                continue
            }
            if (section.isEmpty()) {
                issues.add(RwIssue(lineNo, firstNonSpace, keyEnd.coerceAtLeast(firstNonSpace + 1), "代码不在任何 [节] 内"))
            }
            // Duplicate key tracking (only reported when strictLevel: 1 is set).
            val keyLower = key.lowercase()
            val seen = seenBySection.getOrPut(section) { HashSet() }
            if (!seen.add(keyLower)) {
                dups.add(DupCandidate(lineNo, firstNonSpace, keyEnd.coerceAtLeast(firstNonSpace + 1), key, section))
            }

            // ---- value (respecting inline # comments and #RRGGBB color values) ----
            val type = item.type.trim().lowercase()
            val valueSlice = parseValue(line, sep, type)
            val value = valueSlice.text

            // Track strictLevel for duplicate semantics.
            if (item.code.equals("strictLevel", ignoreCase = true)) {
                value.toIntOrNull()?.let { strictLevel = it }
            }

            if (value.isEmpty()) {
                val missingEnd = if (valueSlice.commentStart >= 0) {
                    line.substring(0, valueSlice.commentStart).trimEnd().length
                } else {
                    line.trimEnd().length
                }
                issues.add(
                    RwIssue(
                        lineNo,
                        firstNonSpace,
                        missingEnd.coerceAtLeast(keyEnd.coerceAtLeast(firstNonSpace + 1)),
                        "缺少值（后面不能为空）",
                    )
                )
                continue
            }

            // Malformed macro syntax is reported even though macros are otherwise exempt.
            val macroError = macroBalanceError(value)
            if (macroError != null) {
                issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, macroError))
                continue
            }
            if (isDynamicValue(value, macros)) continue

            val err = validateValue(item, type, value)
            if (err != null) {
                issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, err))
                continue
            }

            // Light semantic range checks.
            when {
                item.code.equals("strictLevel", ignoreCase = true) -> {
                    val n = value.toIntOrNull()
                    if (n != null && n != 0 && n != 1) {
                        issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, "语义错误：strictLevel 只能是 0 或 1"))
                    }
                }
                item.code.equals("techLevel", ignoreCase = true) -> {
                    val n = value.toIntOrNull()
                    if (n != null && n !in 0..3) {
                        issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, "语义错误：techLevel 范围为 0–3"))
                    }
                }
            }
        }

        if (strictLevel >= 1) {
            for (d in dups) {
                issues.add(
                    RwIssue(
                        d.line, d.startCol, d.endCol,
                        "重复的代码名：${d.key}（strictLevel: 1 会报错）",
                    )
                )
            }
        }

        issues.addAll(validateStructure(lines))

        issues.sortWith(compareBy<RwIssue>({ it.line }, { it.startCol }))
        return if (issues.size > 200) issues.subList(0, 200) else issues
    }

    private fun lookupKeyOrFallback(key: String): RwItem? {
        RwCompletion.lookupKey(key)?.let { return it }
        val lower = key.lowercase()
        if (lower in EXTRA_LOGIC_KEYS) {
            return RwItem("k", key, "$key: ", key.length + 2, key, "logic", "")
        }
        return null
    }

    private fun isLogicLineStart(trimmed: String): Boolean {
        if (trimmed == "}" || trimmed == "{") return true
        var j = 0
        while (j < trimmed.length && (trimmed[j].isLetter() || trimmed[j].isDigit() || trimmed[j] == '_')) j++
        val first = trimmed.substring(0, j).lowercase()
        return first in LOGIC_KEY_WORDS
    }

    // ---------------------------------------------------- structure checks

    private data class StructToken(val word: String, val line: Int, val col: Int)

    private data class OpenBracket(val ch: Char, val line: Int, val col: Int, val logicContext: Boolean)

    private data class LogicFrame(
        val kind: String,
        val line: Int,
        val col: Int,
        var hasThen: Boolean = false,
        var hasElse: Boolean = false,
        var hasDo: Boolean = false,
    )

    /**
     * Checks brackets / quotes across the whole document and validates the
     * structure of boolean/control statements (`if … then … [elif … then …]
     * [else …] fi`, `for/while … do … done`, `case … esac`).
     *
     * Logic keywords are only interpreted inside real logic contexts (values of
     * logic/condition keys, `$(...)` / `%{...}` / backtick expressions, or bare
     * `if …` statement lines) so ordinary prose in `name:` / `displayText:` is
     * never mistaken for control flow.
     */
    private fun validateStructure(lines: List<String>): List<RwIssue> {
        val out = ArrayList<RwIssue>()
        val brackets = ArrayList<OpenBracket>()
        val tokens = ArrayList<StructToken>()
        var triple: String? = null
        var tripleLine = 0
        var tripleCol = 0

        fun add(line: Int, col: Int, len: Int, msg: String) {
            val l = lines.getOrNull(line)?.length ?: 0
            val s = col.coerceIn(0, maxOf(0, l))
            val e = (s + maxOf(1, len)).coerceAtMost(maxOf(s + 1, l))
            out.add(RwIssue(line, s, e, msg))
        }

        fun runTokens(toks: List<StructToken>, frames: MutableList<LogicFrame>) {
            for (tok in toks) {
                val w = tok.word
                when (w) {
                    "if" -> frames.add(LogicFrame("if", tok.line, tok.col))
                    "elif" -> {
                        val top = frames.lastOrNull()
                        if (top == null || top.kind != "if") {
                            add(tok.line, tok.col, 4, "elif 没有对应的 if")
                        } else {
                            if (!top.hasThen) add(tok.line, tok.col, 4, "if 缺少 then")
                            if (top.hasElse) add(tok.line, tok.col, 4, "elif 不能出现在 else 之后")
                            top.hasThen = false
                        }
                    }
                    "then" -> {
                        val top = frames.lastOrNull()
                        if (top == null || top.kind != "if") {
                            add(tok.line, tok.col, 4, "then 没有对应的 if")
                        } else if (top.hasThen) {
                            add(tok.line, tok.col, 4, "重复的 then")
                        } else {
                            top.hasThen = true
                        }
                    }
                    "else" -> {
                        val top = frames.lastOrNull()
                        if (top == null || top.kind != "if") {
                            add(tok.line, tok.col, 4, "else 没有对应的 if")
                        } else {
                            if (!top.hasThen) add(tok.line, tok.col, 4, "if 缺少 then")
                            else if (top.hasElse) add(tok.line, tok.col, 4, "重复的 else")
                            top.hasElse = true
                        }
                    }
                    "fi" -> {
                        val top = frames.lastOrNull()
                        if (top == null || top.kind != "if") {
                            add(tok.line, tok.col, 2, "fi 没有对应的 if")
                        } else {
                            if (!top.hasThen) add(tok.line, tok.col, 2, "if 缺少 then")
                            frames.removeAt(frames.size - 1)
                        }
                    }
                    "for" -> frames.add(LogicFrame("for", tok.line, tok.col))
                    "while" -> frames.add(LogicFrame("while", tok.line, tok.col))
                    "do" -> {
                        val top = frames.lastOrNull()
                        if (top == null || (top.kind != "for" && top.kind != "while")) {
                            add(tok.line, tok.col, 2, "do 没有对应的 for/while")
                        } else {
                            top.hasDo = true
                        }
                    }
                    "done" -> {
                        val top = frames.lastOrNull()
                        if (top == null || (top.kind != "for" && top.kind != "while")) {
                            add(tok.line, tok.col, 4, "done 没有对应的 for/while")
                        } else {
                            if (!top.hasDo) add(tok.line, tok.col, 4, "${top.kind} 缺少 do")
                            frames.removeAt(frames.size - 1)
                        }
                    }
                    "case" -> frames.add(LogicFrame("case", tok.line, tok.col))
                    "esac" -> {
                        val top = frames.lastOrNull()
                        if (top == null || top.kind != "case") {
                            add(tok.line, tok.col, 4, "esac 没有对应的 case")
                        } else {
                            frames.removeAt(frames.size - 1)
                        }
                    }
                }
            }
        }

        fun reportLeftovers(frames: List<LogicFrame>) {
            for (f in frames) {
                val msg = when (f.kind) {
                    // RW expression form `$(if cond then a else b)` needs no trailing fi;
                    // statement form without else still requires fi.
                    "if" -> when {
                        !f.hasThen -> "if 缺少 then"
                        f.hasElse -> null
                        else -> "if 缺少 else 或 fi"
                    }
                    "for" -> "for 缺少 done"
                    "while" -> "while 缺少 done"
                    "case" -> "case 缺少 esac"
                    else -> "${f.kind} 未闭合"
                }
                if (msg != null) add(f.line, f.col, f.kind.length, msg)
            }
        }

        for ((lineNo, line) in lines.withIndex()) {
            val trimmed = line.trim()
            // Determine whether this is a logic key value line / bare logic statement.
            var logicValueStart = -1
            var bareLogic = false
            if (triple == null) {
                if (trimmed.isEmpty() || isCommentLine(trimmed)) continue
                if (trimmed.startsWith("[")) {
                    val hash = line.indexOf('#')
                    val codeTrim = (if (hash >= 0) line.substring(0, hash) else line).trim()
                    if (SECTION_RE.matchEntire(codeTrim) != null) continue
                }
                if (trimmed.startsWith("@define") || trimmed.startsWith("@global")) {
                    // Macro lines: only check syntax inside $()/%{}/backtick, no bare keywords.
                } else {
                    val firstNonSpace = line.indexOfFirst { !it.isWhitespace() }
                    val firstHash = line.indexOf('#', firstNonSpace)
                    val codeLimit = if (firstHash >= 0) firstHash else line.length
                    val colon = line.indexOf(':', firstNonSpace).let { if (it in firstNonSpace until codeLimit) it else -1 }
                    val eq = line.indexOf('=', firstNonSpace).let { if (it in firstNonSpace until codeLimit) it else -1 }
                    val sep = when {
                        colon >= 0 && (eq < 0 || colon < eq) -> colon
                        eq >= 0 -> eq
                        else -> -1
                    }
                    if (sep >= 0) {
                        val key = line.substring(firstNonSpace, sep).trim()
                        val keyLower = key.lowercase()
                        val item = if (keyLower in EXTRA_LOGIC_KEYS) null else RwCompletion.lookupKey(key)
                        val type = item?.type?.lowercase() ?: ""
                        if (type.contains("logic") || keyLower.contains("logic") ||
                            keyLower.contains("condition") || keyLower in EXTRA_LOGIC_KEYS
                        ) {
                            logicValueStart = sep + 1
                        }
                    } else if (isLogicLineStart(trimmed)) {
                        bareLogic = true
                    }
                }
            }

            var i = 0
            var logicNest = 0
            val lineTokens = ArrayList<StructToken>()
            if (triple != null) {
                val closeIdx = line.indexOf(triple, i)
                if (closeIdx < 0) continue
                i = closeIdx + 3
                triple = null
                if (i >= line.length) continue
            }
            while (i < line.length) {
                val c = line[i]
                if (c == '#') break
                // triple quotes / normal quotes
                if (c == '"' || c == '\'') {
                    val tri = if (i + 2 < line.length && line[i + 1] == c && line[i + 2] == c) {
                        "$c$c$c"
                    } else null
                    if (tri != null) {
                        val close = line.indexOf(tri, i + 3)
                        if (close < 0) {
                            triple = tri
                            tripleLine = lineNo
                            tripleCol = i
                            i = line.length
                            break
                        }
                        i = close + 3
                        continue
                    }
                    val q = c
                    var j = i + 1
                    var closed = false
                    while (j < line.length) {
                        val ch = line[j]
                        if (ch == '\\' && j + 1 < line.length) {
                            j += 2
                            continue
                        }
                        if (ch == q) {
                            closed = true
                            j++
                            break
                        }
                        j++
                    }
                    if (!closed) {
                        add(lineNo, i, 1, "引号未闭合：$q")
                        i = line.length
                        break
                    }
                    i = j
                    continue
                }
                if (c == '`') {
                    var j = i + 1
                    var closed = false
                    while (j < line.length) {
                        if (line[j] == '\\' && j + 1 < line.length) {
                            j += 2
                            continue
                        }
                        if (line[j] == '`') {
                            closed = true
                            j++
                            break
                        }
                        j++
                    }
                    if (!closed) {
                        add(lineNo, i, 1, "反引号未闭合")
                        i = line.length
                        break
                    }
                    collectLogicWords(line, i + 1, j - 1, lineNo, lineTokens)
                    i = j
                    continue
                }
                // brackets
                if (c == '(' || c == '[' || c == '{') {
                    val isLogicOpen = (c == '(' && i > 0 && line[i - 1] == '$') ||
                        (c == '{' && i > 0 && line[i - 1] == '%')
                    if (isLogicOpen) logicNest++
                    brackets.add(OpenBracket(c, lineNo, i, isLogicOpen))
                    i++
                    continue
                }
                if (c == ')' || c == ']' || c == '}') {
                    val want = when (c) {
                        ')' -> '('
                        ']' -> '['
                        else -> '{'
                    }
                    if (brackets.isEmpty()) {
                        add(lineNo, i, 1, "多余的右括号：$c")
                    } else {
                        val top = brackets.removeAt(brackets.size - 1)
                        if (top.ch != want) {
                            add(
                                lineNo, i, 1,
                                "括号不匹配：$c 对应应有 ${closeCharOf(top.ch)}",
                            )
                        } else if (top.logicContext && logicNest > 0) {
                            logicNest--
                        }
                    }
                    i++
                    continue
                }
                if (c.isLetter() || c == '_') {
                    var j = i + 1
                    while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '_')) j++
                    if (logicNest > 0 || bareLogic || (logicValueStart >= 0 && i >= logicValueStart)) {
                        val word = line.substring(i, j).lowercase()
                        if (word in LOGIC_WORDS) {
                            lineTokens.add(StructToken(word, lineNo, i))
                            if (word == "if" || word == "elif" || word == "while") {
                                var p = j
                                while (p < line.length && line[p].isWhitespace()) p++
                                var q = p
                                while (q < line.length && (line[q].isLetterOrDigit() || line[q] == '_')) q++
                                val nextW = if (q > p) line.substring(p, q).lowercase() else ""
                                if (p < line.length && (
                                        nextW in setOf("then", "else", "fi", "elif", "do", "done") ||
                                            line[p] == ')'
                                        )
                                ) {
                                    add(lineNo, i, word.length, "$word 缺少条件")
                                }
                            }
                        }
                    }
                    i = j
                    continue
                }
                i++
            }
            if (bareLogic) {
                tokens.addAll(lineTokens)
            } else if (lineTokens.isNotEmpty()) {
                // Key-value logic expressions / macros are single-line statements:
                // validate each line's if/then/else structure independently.
                val localFrames = ArrayList<LogicFrame>()
                runTokens(lineTokens, localFrames)
                reportLeftovers(localFrames)
            }
        }

        if (triple != null) {
            add(tripleLine, tripleCol, 3, "三引号未闭合：$triple")
        }
        for (b in brackets) {
            add(b.line, b.col, 1, "括号未闭合：${b.ch}")
        }

        // Bare logic statement lines may span multiple lines (if … then … fi across lines).
        val frames = ArrayList<LogicFrame>()
        runTokens(tokens, frames)
        reportLeftovers(frames)
        return out
    }

    private fun closeCharOf(open: Char): Char = when (open) {
        '(' -> ')'
        '[' -> ']'
        else -> '}'
    }

    private fun collectLogicWords(
        line: String,
        from: Int,
        toExclusive: Int,
        lineNo: Int,
        out: MutableList<StructToken>,
    ) {
        var i = from
        while (i < toExclusive) {
            val c = line[i]
            if (c.isLetter() || c == '_') {
                var j = i + 1
                while (j < toExclusive && (line[j].isLetterOrDigit() || line[j] == '_')) j++
                val w = line.substring(i, j).lowercase()
                if (w in LOGIC_WORDS) out.add(StructToken(w, lineNo, i))
                i = j
            } else {
                i++
            }
        }
    }

    private fun isCommentLine(trimmed: String): Boolean =
        trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//")

    private data class ValueSlice(
        val text: String,
        val start: Int,
        val end: Int,
        val commentStart: Int,
    )

    /**
     * Extract the value before an inline `#` comment. For color-typed keys a
     * leading `#RRGGBB` / `#AARRGGBB` token is the value itself, not a comment.
     */
    private fun parseValue(line: String, sep: Int, type: String): ValueSlice {
        var first = sep + 1
        while (first < line.length && line[first].isWhitespace()) first++
        if (first >= line.length) return ValueSlice("", first, first, -1)
        var limit = line.length
        var commentStart = -1
        if (type.contains("color") && line[first] == '#') {
            var tokenEnd = first
            while (tokenEnd < line.length && !line[tokenEnd].isWhitespace()) tokenEnd++
            val nextHash = line.indexOf('#', tokenEnd)
            if (nextHash >= 0) {
                commentStart = nextHash
                limit = nextHash
            }
        } else {
            val hash = line.indexOf('#', first)
            if (hash >= 0) {
                commentStart = hash
                limit = hash
            }
        }
        var end = limit
        while (end > first && line[end - 1].isWhitespace()) end--
        if (end <= first) return ValueSlice("", first, first, commentStart)
        return ValueSlice(line.substring(first, end), first, end, commentStart)
    }

    /** Detect `${...}` / `%{...}` left unclosed; empty `${}` is also invalid. */
    private fun macroBalanceError(value: String): String? {
        for (prefix in listOf("\${", "%{")) {
            var idx = value.indexOf(prefix)
            while (idx >= 0) {
                val close = value.indexOf('}', idx + 2)
                if (close < 0) return "宏引用未闭合（缺少 }）"
                if (close == idx + 2) return "宏引用为空：$prefix}"
                idx = value.indexOf(prefix, close + 1)
            }
        }
        return null
    }

    /** Local/global macros and dynamic expressions are exempt from static type checks. */
    private fun isDynamicValue(value: String, macros: Set<String>): Boolean {
        val v = value.trim()
        if (v.contains("\${") || v.contains("%{") || v.contains("$") || v.contains("`")) return true
        if (macros.contains(v)) return true
        return false
    }

    private fun validateValue(item: RwItem, type: String, value: String): String? {
        if (value == "IGNORE") return null
        val special = RwCompletion.specialValues()
        val isStringLike = type.isEmpty() || type.contains("string") || type.contains("file") ||
            type.contains("path") || type.contains("code name") || type.contains("unit") ||
            type.contains("enum") || type.contains("special") || type.contains("特殊") ||
            type.contains("list") || type.contains("tags") || type.contains("memory") ||
            type.contains("resources") || type.contains("location") || type.contains("eventdata")
        if (isStringLike && value.lowercase() in special) return null

        return when {
            type == "integer" -> if (INT_RE.matches(value)) null else
                "值类型错误：需要 integer（整数），当前为「${value.take(24)}」"
            type == "integer(s)" || type == "integers" ->
                validateList(value, "integer 列表") { INT_RE.matches(it) }
            type == "float" -> if (FLOAT_RE.matches(value)) null else
                "值类型错误：需要 float（数值），当前为「${value.take(24)}」"
            type == "time" -> if (FLOAT_RE.matches(value)) null else
                "值类型错误：需要 time（秒数），当前为「${value.take(24)}」"
            type == "boolean" -> if (value.equals("true", true) || value.equals("false", true)) null else
                "值类型错误：需要 boolean（true / false），当前为「${value.take(24)}」"
            type == "color" -> if (COLOR_RE.matches(value)) null else
                "值类型错误：需要 color（#RRGGBB 或 #AARRGGBB），当前为「${value.take(24)}」"
            type == "price(s)" -> validatePriceList(value)
            type == "enum" -> validateEnum(item, value, single = true)
            type == "enum(s)" -> validateEnum(item, value, single = false)
            type == "boolean/enum" -> {
                if (value.equals("true", true) || value.equals("false", true)) null
                else validateEnum(item, value, single = true, label = "boolean/enum")
            }
            type == "integer/enum" -> {
                if (INT_RE.matches(value)) null
                else validateEnum(item, value, single = true, label = "integer/enum")
            }
            type == "logicinteger" || type == "logicnumber" || type == "logicbooleanean" -> {
                if (CJK_RE.containsMatchIn(value) || !LOGIC_SAFE_RE.matches(value)) {
                    "值类型错误：需要逻辑表达式（${item.type}），当前为「${value.take(24)}」"
                } else null
            }
            type == "enum setting(s)" || type.contains("setting(s)") -> null
            else -> null
        }
    }

    private fun validateList(value: String, label: String, ok: (String) -> Boolean): String? {
        val parts = value.split(LIST_SPLIT_RE).filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { !ok(it) }) {
            return "值类型错误：需要 $label，当前为「${value.take(24)}」"
        }
        return null
    }

    private fun validatePriceList(value: String): String? {
        val parts = value.split(Regex("[,，]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "值类型错误：需要 price(s) 数值"
        for (p in parts) {
            // Allow a single whitespace-separated token too, e.g. "100 200" or resource=number.
            if (FLOAT_RE.matches(p) || PRICE_ITEM_RE.matches(p)) continue
            val tokens = p.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isNotEmpty() && tokens.all { FLOAT_RE.matches(it) }) continue
            return "值类型错误：需要 price(s)（数值或 资源=数值），当前为「${value.take(24)}」"
        }
        return null
    }

    /**
     * Validate enum values against the ASCII option tokens present in the code
     * table description (options/可填 lists are English identifiers in the sheet).
     * Descriptions with no ASCII option tokens skip enum checking to avoid false
     * positives on Chinese-only documentation.
     */
    private fun validateEnum(item: RwItem, value: String, single: Boolean, label: String = "enum"): String? {
        val options = ASCII_WORD_RE.findAll(item.desc)
            .map { it.value.lowercase() }
            .toSet()
        if (options.isEmpty()) return null
        val parts = if (single) listOf(value.trim()) else value.split(LIST_SPLIT_RE).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "值类型错误：需要 $label（${item.type}）"
        for (p in parts) {
            // Complex arguments such as func(withTag=x) or expressions are accepted.
            if (p.any { it == '(' || it == ')' || it == '=' || it == '[' || it == ']' }) continue
            if (p.lowercase() !in options) {
                return "值类型错误：不是 ${item.code} 的有效枚举值（${item.type}），当前为「${p.take(24)}」"
            }
        }
        return null
    }
}
