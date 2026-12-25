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
    /** Optional quick-fill action id (e.g. [RwUnitTemplate.FIX_ID]); shown as a fill button in diagnostics. */
    val fix: String? = null,
)

/**
 * Semantic checker for Rusted Warfare unit/mod `.ini` code.
 *
 * The rules are calibrated against the Rusted Warfare 1.15 APK's built-in
 * unit/template files and the game's own parser strings/NDT-CT code table:
 *  - section headers: malformed / empty / unknown (template sections supported);
 *  - `[comment_NAME]` sections contain arbitrary ignored text and are skipped;
 *  - key names: missing colon/name, unknown or incomplete key names; lookup is
 *    section-aware (`drawType` is integer in projectiles but enum in effects,
 *    `isLocked` is boolean in core but LogicBoolean in actions, `frame` is
 *    LogicNumber in decals, …); old inline `action_N_*` / `canBuild_N_*` /
 *    `animation_TYPE_*` keys resolve to the corresponding section's key type;
 *  - values: missing values (strings/unit references may be empty), wrong value
 *    types aligned with the game parser:
 *      integer / float(+ optional `s`/`ms`) / time(`0s`, `1.5`, `250ms`) /
 *      boolean(`true`/`false` or `if …`) / LogicBoolean / color (`#RGB`,
 *      `#ARGB`, `#RRGGBB`, `#AARRGGBB`, or Android color names like `white`) /
 *      price(s) & resource settings (`value`, `res=value`, `res:value`,
 *      `,`/`|` separators, flag ranges) / enum options from the full code-table
 *      description, with list support;
 *    `${…}` / `%{…}` / `$var` macros and `IGNORE` are exempt, malformed `${`
 *    is still reported; `"""…"""` multiline strings/comments are handled;
 *  - light semantics: keys outside a section, `strictLevel: 1` duplicate keys,
 *    strictLevel range 0–1, core techLevel range 1–3, unit name cannot be
 *    `self` / start with `self.`, `copyFrom` cannot contain `..`;
 *  - inline comments: everything from `#` to end of line is ignored (the RW
 *    Shell lexer already paints it grey); color values starting with `#`
 *    remain values on color-capable keys;
 *  - structure: brackets `() [] {}` and quote closure (`'`, `"`, backtick) on
 *    real code/logic values (free-form strings are exempt), logic operator
 *    composition using ONLY the game code table operators (`if` / `and` / `or`
 *    / `not`), and single `=` outside call arguments reported as a comparison
 *    mistake.
 */
object RwValidator {
    private val SECTION_RE = Regex("^\\s*\\[([^\\[\\]]*)]\\s*$")
    private val DEFINE_RE = Regex("^@(define|global)\\s+([^\\s:=]+)\\s*[:=]\\s*(.*)$")
    private val INT_RE = Regex("^[+-]?\\d+$")
    // Game parser: "expected a float with optional 's' or 'ms' postfix".
    private val FLOAT_RE = Regex(
        "^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?(?:ms|s)?$",
        RegexOption.IGNORE_CASE,
    )
    // Time values accept plain seconds, `s`, or `ms` (0s is valid).
    private val TIME_RE = Regex(
        "^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?(?:ms|s)?$",
        RegexOption.IGNORE_CASE,
    )
    private val COLOR_HEX_RE = Regex("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    // Android Color.parseColor named colors (the game calls Color.parseColor).
    private val COLOR_NAMES = setOf(
        "black", "darkgray", "gray", "lightgray", "white", "red", "green", "blue",
        "yellow", "cyan", "magenta", "aqua", "fuchsia", "darkgrey", "grey",
        "lightgrey", "lime", "maroon", "navy", "olive", "purple", "silver", "teal",
    )
    private val PRICE_SPLIT_RE = Regex("[,，|]")
    private val PRICE_ITEM_RE = Regex("^([A-Za-z_][A-Za-z0-9_.-]*)\\s*[:=]\\s*(.*)$")
    private val FLAG_RANGE_RE = Regex("^\\d+-\\d+$")
    private val ASCII_WORD_RE = Regex("[A-Za-z_][A-Za-z0-9_-]*")
    private val LIST_SPLIT_RE = Regex("[,，\\s]+")
    private val LOGIC_SAFE_RE = Regex("^[A-Za-z0-9_\\s.()+\\-*/%^<>=!&|,:@$'\"\\[\\]{}`]+$")
    private val CJK_RE = Regex("[\\u3400-\\u9fff\\uf900-\\ufaff]")
    private val TRIPLE_QUOTE_RE = Regex("\"\"\"")
    private val LEGACY_ACTION_RE = Regex("^action_\\d+_(.+)$", RegexOption.IGNORE_CASE)
    private val LEGACY_CANBUILD_RE = Regex("^canBuild_\\d+_(.+)$", RegexOption.IGNORE_CASE)

    /** Extra logic keys understood by action/condition contexts. */
    private val EXTRA_LOGIC_KEYS = setOf("logic", "condition")

    /** Reserved characters for @define/@global variable names (code-table notes). */
    private val MACRO_NAME_BAD_CHARS = setOf('=', '}', '$', '.', '{', '-', '+', ':', '(')

    /** Built-in resource names whose price values are integer flags (ranges allowed). */
    private val FLAG_RESOURCES = setOf("hasflag", "hasmissingflag", "setflag", "unsetflag")

    private data class DupCandidate(
        val line: Int,
        val startCol: Int,
        val endCol: Int,
        val key: String,
        val section: String,
    )

    private data class TripleScan(
        val skipAll: Set<Int>,
        val skipStructure: Set<Int>,
        val errors: List<RwIssue>,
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
        val cleanText = if (text.startsWith("﻿")) text.substring(1) else text
        val lines = cleanText.split('\n').map { it.removeSuffix("\r") }

        // Pre-scan `"""` multiline strings/comments (outside comment_ sections).
        val triple = scanTripleRegions(lines)

        // Pass 1: collect @define/@global names so bare macro names are recognised.
        val macros = HashSet<String>()
        for ((lineNo, raw) in lines.withIndex()) {
            if (lineNo in triple.skipAll || lineNo in triple.skipStructure) continue
            val t = raw.trim()
            if (t.isEmpty() || isCommentLine(t)) continue
            val d = DEFINE_RE.matchEntire(t)
            if (d != null) macros.add(d.groupValues[2])
        }

        val issues = ArrayList<RwIssue>()
        issues.addAll(triple.errors)
        val dups = ArrayList<DupCandidate>()
        val seenBySection = HashMap<String, HashSet<String>>()
        val memoryDefs = HashMap<String, Pair<String, Int>>()
        var section = ""
        var inCommentSection = false
        var strictLevel = 0

        for ((lineNo, raw) in lines.withIndex()) {
            if (lineNo in triple.skipAll) continue
            val line = raw
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            if (inCommentSection) {
                // Only a valid [section] header closes a comment_ section; other
                // content is ignored verbatim (the game does not parse it).
                if (SECTION_RE.matchEntire(trimmed) == null) continue
            }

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
                inCommentSection = section.startsWith("comment_")
                continue
            }

            if (isCommentLine(trimmed)) continue

            val tripleSingle = trimmed.indexOf("'''")
            if (tripleSingle >= 0) {
                val start = line.indexOf("'''")
                issues.add(
                    RwIssue(
                        lineNo, start, (start + 3).coerceAtMost(line.length.coerceAtLeast(start + 1)),
                        "不支持的引号：三单引号 '''（游戏仅支持三双引号 \"\"\"）",
                    )
                )
                continue
            }

            // ---- macro definitions (@define / @global) ----
            if (trimmed.startsWith("@define") || trimmed.startsWith("@global")) {
                val d = DEFINE_RE.matchEntire(trimmed)
                if (d == null) {
                    val start = line.indexOf(trimmed)
                    issues.add(RwIssue(lineNo, start, start + trimmed.length, "宏定义格式不完整（应为 @define 名称: 值）"))
                    continue
                }
                val name = d.groupValues[2]
                val value = d.groupValues[3].trim()
                val nameStart = line.indexOf(name)
                when {
                    name[0].isDigit() -> issues.add(
                        RwIssue(
                            lineNo, nameStart, nameStart + name.length,
                            "宏变量名不能以数字开头：$name",
                        )
                    )
                    name.any { it in MACRO_NAME_BAD_CHARS } -> issues.add(
                        RwIssue(
                            lineNo, nameStart, nameStart + name.length,
                            "宏变量名包含非法字符：$name",
                        )
                    )
                }
                if (value.isEmpty()) {
                    val start = line.indexOf(trimmed)
                    issues.add(RwIssue(lineNo, start, start + trimmed.length, "宏定义缺少值"))
                } else if (value.contains("\${") || value.contains("%{")) {
                    val valueStart = line.indexOf(value, d.groupValues[0].length.coerceAtMost(line.length))
                        .let { if (it < 0) line.lastIndexOf(value) else it }
                    val s = valueStart.coerceAtLeast(0)
                    issues.add(
                        RwIssue(
                            lineNo, s, (s + value.length).coerceAtMost(line.length),
                            "宏定义的值中不能嵌套宏引用（禁止套娃）",
                        )
                    )
                }
                continue
            }

            // ---- @memory NAME: TYPE (unit memory definition) ----
            if (RwMemory.isDefineLine(line)) {
                val first = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val mem = RwMemory.parseDefineLine(line)
                if (mem == null) {
                    issues.add(RwIssue(lineNo, first, line.trimEnd().length.coerceAtLeast(first + 1), "内存定义格式错误：应为 @memory 变量名: 类型"))
                } else {
                    var hasError = false
                    if (section != "core") {
                        issues.add(RwIssue(lineNo, first, (first + 7).coerceAtMost(line.length), "内存定义只能写在 [core] 节"))
                        hasError = true
                    }
                    if (mem.name.isEmpty()) {
                        issues.add(RwIssue(lineNo, first, line.trimEnd().length.coerceAtLeast(first + 1), "内存定义格式错误：缺少变量名（应为 @memory 变量名: 类型）"))
                        hasError = true
                    } else {
                        RwMemory.nameError(mem.name)?.let {
                            issues.add(RwIssue(lineNo, mem.nameStart, mem.nameEnd.coerceAtLeast(mem.nameStart + 1), it))
                            hasError = true
                        }
                    }
                    if (mem.separatorIndex < 0) {
                        issues.add(RwIssue(lineNo, first, line.trimEnd().length.coerceAtLeast(first + 1), "内存定义格式错误：缺少冒号（应为 @memory 变量名: 类型）"))
                        hasError = true
                    } else if (mem.type.isEmpty()) {
                        issues.add(RwIssue(lineNo, mem.separatorIndex, (mem.separatorIndex + 1).coerceAtMost(line.length), "内存定义缺少类型（可用：${RwMemory.TYPES_HINT}）"))
                        hasError = true
                    } else if (mem.type.contains(',')) {
                        issues.add(RwIssue(lineNo, mem.typeStart, mem.typeEnd.coerceAtLeast(mem.typeStart + 1), "@memory 每行只能定义一个变量（不能包含逗号）"))
                        hasError = true
                    } else if (!RwMemory.isValidType(mem.type)) {
                        issues.add(RwIssue(lineNo, mem.typeStart, mem.typeEnd.coerceAtLeast(mem.typeStart + 1), "未知的内存类型：${mem.type.trim()}（可用：${RwMemory.TYPES_HINT}）"))
                        hasError = true
                    }
                    if (!hasError && mem.name.isNotEmpty()) {
                        val lower = mem.name.lowercase()
                        val type = mem.type.trim().lowercase()
                        val old = memoryDefs[lower]
                        if (old != null && old.first != type) {
                            issues.add(RwIssue(lineNo, mem.nameStart, mem.nameEnd.coerceAtLeast(mem.nameStart + 1), "内存变量 ${mem.name} 已定义为 ${old.first}（第 ${old.second + 1} 行），不能改为 $type"))
                        } else if (old == null) {
                            memoryDefs[lower] = type to lineNo
                        }
                    }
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
                // Bare `if …` logic lines (code-table logic) are valid lines without a colon.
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
            val item = lookupKeyOrFallback(key, section)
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
            val valueSlice = parseValue(line, sep, type, key)
            val value = valueSlice.text

            // Track strictLevel for duplicate semantics.
            if (keyLower == "strictlevel") {
                value.toIntOrNull()?.let { strictLevel = it }
            }

            if (value.isEmpty()) {
                if (allowsEmptyValue(type)) continue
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

            // Multiline triple-quoted values are free-form / dynamic.
            if (value.startsWith("\"\"\"")) continue

            // Malformed macro syntax is reported even though macros are otherwise exempt.
            val macroError = macroBalanceError(value)
            if (macroError != null) {
                issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, macroError))
                continue
            }
            if (isDynamicValue(value, macros)) continue

            val err = validateValue(item, key, type, value)
            if (err != null) {
                issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, err))
                continue
            }

            // Light semantic checks from the game parser / code-table notes.
            when {
                keyLower == "strictlevel" -> {
                    val n = value.toIntOrNull()
                    if (n != null && n != 0 && n != 1) {
                        issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, "语义错误：strictLevel 只能是 0 或 1"))
                    }
                }
                keyLower == "techlevel" && section == "core" -> {
                    val n = value.toIntOrNull()
                    if (n != null && n !in 1..3) {
                        issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, "语义错误：techLevel 范围为 1–3"))
                    }
                }
                keyLower == "name" && section == "core" -> {
                    if (value == "self" || value.startsWith("self.")) {
                        issues.add(
                            RwIssue(
                                lineNo, valueSlice.start, valueSlice.end,
                                "语义错误：单位名称不能为 self 或 self. 开头",
                            )
                        )
                    }
                }
                keyLower == "copyfrom" && value.contains("..") -> {
                    issues.add(
                        RwIssue(
                            lineNo, valueSlice.start, valueSlice.end,
                            "语义错误：copyFrom 路径不允许包含 ..",
                        )
                    )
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

        issues.addAll(validateStructure(lines, triple.skipStructure))
        // Mod-folder .ini unit files must contain the basic unit template pieces
        // (name/price/maxHp/mass/radius, graphics image, attack flags, movementType,
        // conditional moveSpeed). Plain .txt/.template files skip completeness.
        issues.addAll(RwUnitTemplate.validateBasics(fileName, cleanText))

        issues.sortWith(compareBy<RwIssue>({ it.line }, { it.startCol }))
        return if (issues.size > 200) issues.subList(0, 200) else issues
    }

    /**
     * Scan `"""` multiline regions. Returns lines to skip completely (delimiter /
     * body lines) and lines whose structural scanning should be skipped (key
     * lines opening a triple-quoted value). An unclosed triple is reported once.
     */
    private fun scanTripleRegions(lines: List<String>): TripleScan {
        val skipAll = HashSet<Int>()
        val skipStructure = HashSet<Int>()
        val errors = ArrayList<RwIssue>()
        var section = ""
        var inCommentSection = false
        var inTriple = false
        var tripleStart = -1
        var tripleCol = 0

        for ((lineNo, raw) in lines.withIndex()) {
            val trimmed = raw.trim()
            if (inTriple) {
                skipAll.add(lineNo)
                skipStructure.add(lineNo)
                if (trimmed.contains("\"\"\"")) inTriple = false
                continue
            }
            if (trimmed.startsWith("[")) {
                val hash = raw.indexOf('#')
                val codeTrim = (if (hash >= 0) raw.substring(0, hash) else raw).trim()
                val m = SECTION_RE.matchEntire(codeTrim)
                if (m != null) {
                    val inner = m.groupValues[1].trim().lowercase()
                    section = inner
                    inCommentSection = inner.startsWith("comment_")
                    continue
                }
            }
            if (inCommentSection) continue
            if (trimmed.isEmpty() || isCommentLine(trimmed)) continue
            if (trimmed.contains("'''")) {
                skipStructure.add(lineNo)
                continue
            }
            if (trimmed.startsWith("\"\"\"")) {
                skipAll.add(lineNo)
                skipStructure.add(lineNo)
                val rest = trimmed.substring(3)
                if (!rest.contains("\"\"\"")) {
                    inTriple = true
                    tripleStart = lineNo
                    tripleCol = raw.indexOf("\"\"\"")
                }
                continue
            }
            if (trimmed.contains("\"\"\"")) {
                skipStructure.add(lineNo)
                val count = TRIPLE_QUOTE_RE.findAll(trimmed).count()
                if (count % 2 == 1) {
                    inTriple = true
                    tripleStart = lineNo
                    tripleCol = raw.indexOf("\"\"\"")
                }
            }
        }
        if (inTriple) {
            errors.add(RwIssue(tripleStart, tripleCol.coerceAtLeast(0), tripleCol.coerceAtLeast(0) + 3, "三引号未闭合：\"\"\""))
        }
        return TripleScan(skipAll, skipStructure, errors)
    }

    private fun lookupKeyOrFallback(key: String, section: String): RwItem? {
        val direct = RwCompletion.lookupKey(key, section)
        resolveLegacyKey(key, section, direct)?.let { return it }
        if (direct != null) return direct
        val lower = key.lowercase()
        if (lower in EXTRA_LOGIC_KEYS) {
            return RwItem("k", key, "$key: ", key.length + 2, key, "logic", "", scope = "")
        }
        return null
    }

    /**
     * Old inline section syntax from the game:
     *  - `action_1_price` is the `price` key of `[action_1]`
     *  - `canBuild_1_pos` is the `pos` key of `[canBuild_1]`
     *  - `animation_moving_speed` is the `speed` key of `[animation_*]`
     * Resolve them to the section's schema so their value types get checked.
     */
    private fun resolveLegacyKey(key: String, section: String, direct: RwItem?): RwItem? {
        val sec = section.lowercase()
        if (sec == "core") {
            LEGACY_ACTION_RE.matchEntire(key)?.let { m ->
                RwCompletion.lookupKey(m.groupValues[1], "action_1")?.let { return it.copy(code = key) }
            }
            LEGACY_CANBUILD_RE.matchEntire(key)?.let { m ->
                RwCompletion.lookupKey(m.groupValues[1], "canBuild_1")?.let { return it.copy(code = key) }
            }
        }
        if (sec == "graphics" && key.lowercase().startsWith("animation_")) {
            // Prefer the longest recognised suffix (scale_start before start).
            val body = key.substring("animation_".length)
            var idx = body.indexOf('_')
            while (idx >= 0) {
                val sub = body.substring(idx + 1)
                if (sub.isNotEmpty()) {
                    RwCompletion.lookupKey(sub, "animation_1")?.let { return it.copy(code = key) }
                }
                idx = body.indexOf('_', idx + 1)
            }
        }
        // Old flattened keys that the table already templates (e.g. builtFrom_1_*)
        // are kept as-is; the table carries their proper value types.
        if (direct != null && direct.code.equals(key, ignoreCase = true)) return null
        return null
    }

    private fun isLogicLineStart(trimmed: String): Boolean {
        var j = 0
        while (j < trimmed.length && (trimmed[j].isLetter() || trimmed[j].isDigit() || trimmed[j] == '_')) j++
        val first = trimmed.substring(0, j).lowercase()
        return first == "if" && "if" in logicOperators()
    }

    // ---------------------------------------------------- structure checks

    private enum class LogicKind { OPERAND, OP, LP, RP, OTHER }

    private data class LogicToken(
        val kind: LogicKind,
        val word: String,
        val line: Int,
        val col: Int,
    )

    private data class OpenBracket(
        val ch: Char,
        val line: Int,
        val col: Int,
        val logicOpen: Boolean,
        val macroBrace: Boolean = false,
    )

    private fun isStringLikeType(type: String): Boolean {
        val t = type.trim().lowercase()
        if (t.isEmpty()) return false
        return t.contains("string") || t == "file" || t == "file(s)" || t == "file/enum" ||
            t == "path" || t == "tags" || t.contains("eventdata") || t == "list" ||
            t.contains("unit name") || t == "unit ref" || t == "unit / marker" ||
            t.contains("code name")
    }

    /** Empty values are accepted for free-form strings and unit/code references (official units do this). */
    private fun allowsEmptyValue(type: String): Boolean {
        val t = type.trim().lowercase()
        if (t.isEmpty()) return false
        return t.contains("string") || t == "file" || t == "file(s)" || t == "file/enum" ||
            t == "path" || t == "tags" || t.contains("eventdata") || t.contains("unit name") ||
            t == "unit ref" || t == "unit" || t == "unit / marker" || t == "marker" ||
            t.contains("code name") || t == "location" || t == "memory" || t == "memories" ||
            t == "memory setting(s)"
    }

    /**
     * Logic operators come straight from the game code table (`rw_codes.tsv`
     * kind `e` entries whose type is `IfEvent` / `connect`: currently
     * if / and / or / not). Nothing outside the table is invented — there is
     * no then / elif / fi / for / while grammar here.
     */
    private fun logicOperators(): Set<String> {
        val out = HashSet<String>()
        try {
            for (item in RwCompletion.allItems()) {
                if (item.kind != "e") continue
                val type = item.type.trim().lowercase()
                if (type == "ifevent" || type == "connect") {
                    val code = item.code.trim().lowercase()
                    if (code.isNotEmpty()) out.add(code)
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /**
     * Checks:
     *  - brackets `() [] {}` across lines and quote/backtick closure (single,
     *    double and backtick forms), ignoring comments and quoted text;
     *  - logic operator composition using ONLY the game code table operators
     *    (if / and / or / not): `if` needs a following condition, `and` / `or`
     *    need operands on both sides, `not` needs an operand;
     *  - a single `=` at the top level of a logic expression is reported (the
     *    game says "Unexpected assignment operator: '=', use '==' for
     *    comparison"); named arguments inside `(...)` calls stay valid.
     */
    private fun validateStructure(lines: List<String>, skipStructure: Set<Int>): List<RwIssue> {
        val out = ArrayList<RwIssue>()
        val brackets = ArrayList<OpenBracket>()
        val ops = logicOperators()
        val quoteBrokenLines = HashSet<Int>()
        var section = ""
        var inCommentSection = false

        fun add(line: Int, col: Int, len: Int, msg: String) {
            val l = lines.getOrNull(line)?.length ?: 0
            val s = col.coerceIn(0, maxOf(0, l))
            val e = (s + maxOf(1, len)).coerceAtMost(maxOf(s + 1, l))
            out.add(RwIssue(line, s, e, msg))
        }

        fun validateLogicTokens(toks: List<LogicToken>) {
            fun canStart(t: LogicToken?): Boolean =
                t != null && (t.kind == LogicKind.OPERAND || t.kind == LogicKind.LP ||
                    (t.kind == LogicKind.OP && t.word == "not"))
            fun canEnd(t: LogicToken?): Boolean =
                t != null && (t.kind == LogicKind.OPERAND || t.kind == LogicKind.RP)
            for ((idx, t) in toks.withIndex()) {
                if (t.kind != LogicKind.OP) continue
                when (t.word) {
                    "if" -> {
                        if (!canStart(toks.getOrNull(idx + 1))) {
                            add(t.line, t.col, t.word.length, "if 缺少条件")
                        }
                    }
                    "not" -> {
                        if (!canStart(toks.getOrNull(idx + 1))) {
                            add(t.line, t.col, t.word.length, "not 缺少条件")
                        }
                    }
                    "and", "or" -> {
                        if (!canEnd(toks.getOrNull(idx - 1))) {
                            add(t.line, t.col, t.word.length, "${t.word} 缺少左侧条件")
                        }
                        if (!canStart(toks.getOrNull(idx + 1))) {
                            add(t.line, t.col, t.word.length, "${t.word} 缺少右侧条件")
                        }
                    }
                }
            }
        }

        for ((lineNo, line) in lines.withIndex()) {
            if (lineNo in skipStructure) continue
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("[")) {
                val hash = line.indexOf('#')
                val codeTrim = (if (hash >= 0) line.substring(0, hash) else line).trim()
                val m = SECTION_RE.matchEntire(codeTrim)
                if (m != null) {
                    val inner = m.groupValues[1].trim().lowercase()
                    section = inner
                    inCommentSection = inner.startsWith("comment_")
                }
                continue
            }
            if (inCommentSection) continue
            if (isCommentLine(trimmed)) continue

            var logicValueStart = -1
            var bareLogic = false
            if (!trimmed.startsWith("@define") && !trimmed.startsWith("@global")) {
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
                    val logicalKey = keyLower.contains("logic") || keyLower.contains("condition") ||
                        keyLower in EXTRA_LOGIC_KEYS
                    val item = if (keyLower in EXTRA_LOGIC_KEYS) null else lookupKeyOrFallback(key, section)
                    val type = item?.type?.lowercase() ?: ""
                    // Unit names / descriptions / messages / tags / paths are free-form
                    // text, not code: apostrophes, parentheses and triple quotes there must
                    // never trigger quote/bracket errors.
                    if (item != null && isStringLikeType(type)) continue
                    // Unknown keys already have their own error; don't run code-structure
                    // checks on their values unless they are logic/condition keys.
                    if (item == null && !logicalKey) continue
                    if (type.contains("logic") || type.contains("boolean") || logicalKey) {
                        logicValueStart = sep + 1
                    }
                } else if (isLogicLineStart(trimmed)) {
                    bareLogic = true
                }
            }

            var i = 0
            var logicNest = 0
            var parenDepth = 0
            val lineTokens = ArrayList<LogicToken>()
            fun inLogic(pos: Int): Boolean =
                logicNest > 0 || bareLogic || (logicValueStart >= 0 && pos >= logicValueStart)

            while (i < line.length) {
                val c = line[i]
                if (c == '#') break
                if (c == '"' || c == '\'') {
                    val q = c
                    if (inLogic(i)) lineTokens.add(LogicToken(LogicKind.OPERAND, q.toString(), lineNo, i))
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
                        quoteBrokenLines.add(lineNo)
                        i = line.length
                        break
                    }
                    i = j
                    continue
                }
                if (c == '`') {
                    if (inLogic(i)) lineTokens.add(LogicToken(LogicKind.OPERAND, "`", lineNo, i))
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
                        quoteBrokenLines.add(lineNo)
                        i = line.length
                        break
                    }
                    i = j
                    continue
                }
                if (c == '(' || c == '[' || c == '{') {
                    val isLogicOpen = (c == '(' && i > 0 && line[i - 1] == '$') ||
                        (c == '{' && i > 0 && line[i - 1] == '%')
                    val isMacroBrace = c == '{' && i > 0 && (line[i - 1] == '$' || line[i - 1] == '%')
                    if ((inLogic(i) || isLogicOpen) && c == '(') {
                        lineTokens.add(LogicToken(LogicKind.LP, "(", lineNo, i))
                        parenDepth++
                    }
                    if (isLogicOpen) logicNest++
                    brackets.add(OpenBracket(c, lineNo, i, isLogicOpen, isMacroBrace))
                    i++
                    continue
                }
                if (c == ')' || c == ']' || c == '}') {
                    val want = when (c) {
                        ')' -> '('
                        ']' -> '['
                        else -> '{'
                    }
                    if (inLogic(i) && c == ')') {
                        lineTokens.add(LogicToken(LogicKind.RP, ")", lineNo, i))
                        if (parenDepth > 0) parenDepth--
                    }
                    if (brackets.isEmpty()) {
                        add(lineNo, i, 1, "多余的右括号：$c")
                    } else {
                        val top = brackets.removeAt(brackets.size - 1)
                        if (top.ch != want) {
                            add(lineNo, i, 1, "括号不匹配：$c 对应应有 ${closeCharOf(top.ch)}")
                        } else if (top.logicOpen && logicNest > 0) {
                            logicNest--
                        }
                    }
                    i++
                    continue
                }
                if (c.isDigit()) {
                    var j = i + 1
                    while (j < line.length && (line[j].isDigit() || line[j] == '.')) j++
                    if (inLogic(i)) {
                        lineTokens.add(LogicToken(LogicKind.OPERAND, line.substring(i, j), lineNo, i))
                    }
                    i = j
                    continue
                }
                if (c.isLetter() || c == '_') {
                    var j = i + 1
                    while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '_')) j++
                    if (inLogic(i)) {
                        val raw = line.substring(i, j)
                        val lower = raw.lowercase()
                        if (lower in ops) {
                            lineTokens.add(LogicToken(LogicKind.OP, lower, lineNo, i))
                        } else {
                            lineTokens.add(LogicToken(LogicKind.OPERAND, raw, lineNo, i))
                        }
                    }
                    i = j
                    continue
                }
                if (c == '=' && inLogic(i)) {
                    val prev = if (i > 0) line[i - 1] else ' '
                    val next = if (i + 1 < line.length) line[i + 1] else ' '
                    val isComparison = next == '=' || prev == '!' || prev == '<' || prev == '>' || prev == '='
                    if (!isComparison && parenDepth == 0) {
                        add(lineNo, i, 1, "逻辑错误：赋值符号 '=' 应改为 '==' 进行比较")
                    }
                }
                if (inLogic(i) && c in "+-*/%<>=!&|?,") {
                    lineTokens.add(LogicToken(LogicKind.OTHER, c.toString(), lineNo, i))
                }
                i++
            }
            if (lineTokens.isNotEmpty()) validateLogicTokens(lineTokens)
        }

        for (b in brackets) {
            // Don't pile on bracket errors for openers on a line whose quote was
            // already reported unclosed (the rest of that line was swallowed).
            if (b.line in quoteBrokenLines) continue
            // `${` and `%{` macro delimiters are already reported by macroBalanceError.
            if (b.macroBrace) continue
            add(b.line, b.col, 1, "括号未闭合：${b.ch}")
        }
        return out
    }

    private fun closeCharOf(open: Char): Char = when (open) {
        '(' -> ')'
        '[' -> ']'
        else -> '}'
    }

    private fun isCommentLine(trimmed: String): Boolean =
        trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//")

    private data class ValueSlice(
        val text: String,
        val start: Int,
        val end: Int,
        val commentStart: Int,
    )

    private fun isColorKey(type: String, key: String): Boolean {
        val t = type.trim().lowercase()
        val k = key.lowercase()
        return t.contains("color") || k.contains("color") || k.contains("colour")
    }

    /**
     * Extract the value before an inline `#` comment. For color-capable keys a
     * leading `#RGB` / `#ARGB` / `#RRGGBB` / `#AARRGGBB` token is the value
     * itself, not a comment (including old inline `action_1_iconExtraColor`).
     */
    private fun parseValue(line: String, sep: Int, type: String, key: String): ValueSlice {
        var first = sep + 1
        while (first < line.length && line[first].isWhitespace()) first++
        if (first >= line.length) return ValueSlice("", first, first, -1)

        if (line[first] == '#' && isColorKey(type, key)) {
            var tokenEnd = first
            while (tokenEnd < line.length && !line[tokenEnd].isWhitespace()) tokenEnd++
            val token = line.substring(first, tokenEnd)
            if (token.length > 1) {
                val commentStart = line.indexOf('#', tokenEnd)
                return ValueSlice(token, first, tokenEnd, commentStart)
            }
            // `# comment` with no color text is a comment-only value.
            return ValueSlice("", first, first, first)
        }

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

    private fun validateBooleanLike(value: String): String? {
        val lv = value.trim().lowercase()
        if (lv == "true" || lv == "false") return null
        if (lv == "if" || lv.startsWith("if ") || lv.startsWith("if\t") || lv.startsWith("if(")) return null
        return "值类型错误：需要 boolean（true / false 或 if 条件表达式），当前为「${value.take(24)}」"
    }

    private fun validateColor(value: String): String? {
        val v = value.trim()
        if (v.startsWith("#")) {
            return if (COLOR_HEX_RE.matches(v)) null else
                "值类型错误：需要 color（#RGB / #ARGB / #RRGGBB / #AARRGGBB），当前为「${v.take(24)}」"
        }
        if (v.lowercase() in COLOR_NAMES) return null
        return "值类型错误：需要 color（#RRGGBB / #AARRGGBB 或颜色名如 white），当前为「${v.take(24)}」"
    }

    private fun validateValue(item: RwItem, key: String, type: String, value: String): String? {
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
                "值类型错误：需要 float（数值，可带 s / ms 后缀），当前为「${value.take(24)}」"
            type == "time" -> if (TIME_RE.matches(value)) null else
                "值类型错误：需要 time（秒数，可带 s / ms 后缀，如 0s / 1.5 / 250ms），当前为「${value.take(24)}」"
            type == "boolean" || type == "logicbooleanean" || type == "logicboolean" || type == "booleanean" ->
                validateBooleanLike(value)
            type == "color" -> validateColor(value)
            type == "price(s)" -> validatePriceList(value, "price(s)")
            type == "(global) resource code name setting(s)" -> validateResourceSettings(value)
            type == "enum" -> validateEnum(item, key, value, single = true)
            type == "enum(s)" -> validateEnum(item, key, value, single = false)
            type == "boolean/enum" -> {
                if (value.equals("true", true) || value.equals("false", true)) null
                else validateEnum(item, key, value, single = true, label = "boolean/enum")
            }
            type == "integer/enum" -> {
                if (INT_RE.matches(value)) null
                else validateEnum(item, key, value, single = true, label = "integer/enum")
            }
            type == "logicinteger" || type == "logicnumber" || type == "logicfloat" -> {
                if (CJK_RE.containsMatchIn(value) || !LOGIC_SAFE_RE.matches(value)) {
                    "值类型错误：需要逻辑数值表达式（${item.type}），当前为「${value.take(24)}」"
                } else null
            }
            type == "memories" -> RwMemory.validateDefineList(value)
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

    /**
     * `price(s)` and action resource settings, matching the game's price parser:
     * entries are split by `,` or `|`; each entry is either a plain number
     * (credits) or `resource=value` / `resource:value`; flag resources also
     * accept ranges like `1-10`.
     */
    private fun validatePriceList(value: String, label: String): String? {
        val parts = value.split(PRICE_SPLIT_RE).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "值类型错误：需要 $label 数值"
        for (p in parts) {
            val m = PRICE_ITEM_RE.matchEntire(p)
            if (m != null) {
                val name = m.groupValues[1].lowercase()
                val rhs = m.groupValues[2].trim()
                if (rhs.isEmpty()) {
                    return "值类型错误：需要 $label（${m.groupValues[1]} 后缺少数值），当前为「${value.take(24)}」"
                }
                val ok = if (name in FLAG_RESOURCES) {
                    FLOAT_RE.matches(rhs) || FLAG_RANGE_RE.matches(rhs)
                } else {
                    FLOAT_RE.matches(rhs)
                }
                if (!ok) {
                    return "值类型错误：需要 $label（资源值无效），当前为「${p.take(24)}」"
                }
                continue
            }
            if (INT_RE.matches(p)) continue
            return "值类型错误：需要 $label（数值或 资源=数值 / 资源:数值，支持 , 或 | 分隔），当前为「${value.take(24)}」"
        }
        return null
    }

    private fun validateResourceSettings(value: String): String? {
        // addResourcesWithLogic / setResourcesWithLogic allow full logic expressions.
        if (value.any { it == '(' || it == ')' || it == '?' }) return null
        return validatePriceList(value, "资源设置")
    }

    /**
     * Validate enum values against the ASCII option tokens present in the full
     * code table description (options/可填 lists are English identifiers in the
     * sheet). Descriptions with no ASCII option tokens skip enum checking to
     * avoid false positives; complex arguments like func(withTag=x) are skipped.
     */
    private fun validateEnum(
        item: RwItem, key: String, value: String, single: Boolean, label: String = "enum",
    ): String? {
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
                return "值类型错误：不是 $key 的有效枚举值（${item.type}），当前为「${p.take(24)}」"
            }
        }
        return null
    }
}
