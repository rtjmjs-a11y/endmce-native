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
 * Optional external source resolver for cross-file template validation:
 * source game `[core] copyFrom:` merges other files, and every unit implicitly
 * includes `all-units.template`. [resolvePath] resolves ROOT:/relative tokens
 * from a base file path; [readText] reads the resolved path (plain or archive).
 */
class RwExternalContext(
    val resolvePath: (fromPath: String, rawPath: String) -> String?,
    val readText: (resolvedPath: String) -> String?,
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
 *    types aligned with the 1.15 source parsers (`assets/rw_field_specs.tsv`):
 *      strict boolean (true/false/1/0) vs LogicBoolean (if/and/or/not expression),
 *      static float (no suffix), time/rate (optional lowercase `s`, no ms),
 *      integer/32-bit, rect, color (`#RRGGBB`/`#AARRGGBB` or Android color names),
 *      exact enum constants, price(s)/resource settings, tags and references;
 *    `${…}` / `%{…}` / `$var` macros and `IGNORE` are exempt, malformed `${`
 *    is still reported; `"""…"""` multiline strings/comments are handled;
 *  - memory / sections / references: canonical type conflicts, memory writer
 *    syntax (`=`, arrays, index, type/null rules), `shrinkArrays`, `memory.NAME`
 *    references, `@copyFromSection` graph (missing/empty/self/cycle/depth),
 *    turret/projectile/leg-arm references and cross-key constraints;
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
    // IniReader.getFloat/getFloatWithDefault: Java Float.parseFloat, no unit suffix.
    private val FLOAT_RE = Regex(
        "^[+-]?(?:NaN|Infinity|(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?[fFdD]?)$",
    )
    // IniReader.getTime/getRate: parseTime() strips a lowercase 's' then Float.parseFloat.
    // (The error string mentions ms, but the parser does NOT support an ms suffix.)
    private val TIME_RE = Regex(
        "^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?s?$",
    )
    // Android Color.parseColor: #RRGGBB / #AARRGGBB (no #RGB/#ARGB) or named colors.
    private val COLOR_HEX_RE = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    // Android Color.parseColor named colors (the game calls Color.parseColor).
    private val COLOR_NAMES = setOf(
        "black", "darkgray", "gray", "lightgray", "white", "red", "green", "blue",
        "yellow", "cyan", "magenta", "aqua", "fuchsia", "darkgrey", "grey",
        "lightgrey", "lime", "maroon", "navy", "olive", "purple", "silver", "teal",
        "transparent",
    )
    private val MEMORY_REF_RE = Regex("(?i)(?<![\\p{L}\\p{N}_])memory\\.([\\p{L}_][\\p{L}\\p{N}_]*)")
    private val NUMBER_LITERAL_RE = Regex("^[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?$")
    private val IDENT_ONLY_RE = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private val BARE_WORD_RE = Regex("^[\\p{L}_][\\p{L}\\p{N}_]*$")
    private val PRICE_SPLIT_RE = Regex("[,，|]")
    private val PRICE_ITEM_RE = Regex("^\\s*([^:=]+?)\\s*[:=]\\s*(.*)$")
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
        val always: Boolean = false,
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

    private data class Resolved(val item: RwItem, val spec: RwSpec?, val kind: String)
    private data class LegacyMatch(val item: RwItem, val specSection: String, val specKey: String)
    private data class MemDefSeen(val canonical: String, val rawType: String, val line: Int)
    private data class SectionVal(val value: String, val line: Int, val start: Int, val end: Int)
    private data class CopyEdge(
        val from: String,
        val to: String,
        val line: Int,
        val start: Int,
        val end: Int,
    )
    private data class MemErr(val start: Int, val end: Int, val message: String)
    private data class Seg(val text: String, val start: Int, val end: Int)

    private fun isCommentSectionName(name: String): Boolean {
        val lower = name.lowercase()
        return lower == "comment" || lower.startsWith("comment_")
    }

    private fun resolveKey(key: String, section: String): Resolved? {
        val legacy = resolveLegacyMatch(key, section)
        if (legacy != null) {
            val spec = RwFieldSpecs.lookup(legacy.specSection, legacy.specKey)
            val kind = spec?.kind?.takeIf { it.isNotEmpty() }
                ?: RwFieldFill.kindFromType(legacy.item.type, key)
            return Resolved(legacy.item, spec, kind)
        }
        val direct = RwCompletion.lookupKey(key, section)
        val spec = RwFieldSpecs.lookup(section, key)
        if (direct == null) {
            if (spec == null) {
                // Localized text variants: `baseKey_<locale>` (e.g. displayName_zh,
                // showMessageToAllPlayers_zh, isLockedAltMessage_zh) — IniReader
                // getLocalizedString treats every same-section `baseKey_*` key as a
                // locale variant of a string key (suffix any language code).
                resolveLocalizedVariant(key, section)?.let { return it }
                if (section.startsWith("template_")) {
                    val loose = RwFieldSpecs.lookupAnyScope(key)
                    if (loose != null) {
                        val item = RwItem("k", key, "$key: ", key.length + 2, loose.kind, loose.kind, "", scope = "")
                        return Resolved(item, loose, loose.kind)
                    }
                }
                if (key.lowercase() in EXTRA_LOGIC_KEYS) {
                    val item = RwItem("k", key, "$key: ", key.length + 2, key, "logic", "", scope = "")
                    return Resolved(item, null, "logic_generic")
                }
                return null
            }
            val item = RwItem("k", key, "$key: ", key.length + 2, "", spec.kind, "", scope = "")
            return Resolved(item, spec, spec.kind)
        }
        val kind = spec?.kind?.takeIf { it.isNotEmpty() } ?: RwFieldFill.kindFromType(direct.type, key)
        return Resolved(direct, spec, kind)
    }

    private fun resolveLocalizedVariant(key: String, section: String): Resolved? {
        var idx = key.lastIndexOf('_')
        var guard = 0
        while (idx > 0 && guard++ < 6) {
            val base = key.substring(0, idx)
            val suffix = key.substring(idx + 1)
            if (suffix.isNotEmpty()) {
                val baseSpec = RwFieldSpecs.lookup(section, base)
                val baseDirect = RwCompletion.lookupKey(base, section)
                val baseKind = baseSpec?.kind?.takeIf { it.isNotEmpty() }
                    ?: baseDirect?.let { RwFieldFill.kindFromType(it.type, base) }
                if (baseKind == "string") {
                    val item = (baseDirect
                        ?: RwItem("k", base, "$base: ", base.length + 2, "string", "string", "", scope = ""))
                        .copy(code = key)
                    return Resolved(item, baseSpec, "string")
                }
            }
            idx = key.lastIndexOf('_', idx - 1)
        }
        return null
    }

    private fun resolveLegacyMatch(key: String, section: String): LegacyMatch? {
        val sec = section.lowercase()
        if (sec == "core") {
            LEGACY_ACTION_RE.matchEntire(key)?.let { m ->
                val base = m.groupValues[1]
                RwCompletion.lookupKey(base, "action_1")?.let {
                    return LegacyMatch(it.copy(code = key), "action_1", base)
                }
            }
            LEGACY_CANBUILD_RE.matchEntire(key)?.let { m ->
                val base = m.groupValues[1]
                RwCompletion.lookupKey(base, "canBuild_1")?.let {
                    return LegacyMatch(it.copy(code = key), "canBuild_1", base)
                }
            }
        }
        if (sec == "graphics" && key.lowercase().startsWith("animation_")) {
            val body = key.substring("animation_".length)
            var idx = body.indexOf('_')
            while (idx >= 0) {
                val sub = body.substring(idx + 1)
                if (sub.isNotEmpty()) {
                    RwCompletion.lookupKey(sub, "animation_1")?.let {
                        return LegacyMatch(it.copy(code = key), "animation_1", sub)
                    }
                }
                idx = body.indexOf('_', idx + 1)
            }
        }
        return null
    }

    fun validate(
        fileName: String,
        text: String,
        docContext: RwDocIndex? = null,
        external: RwExternalContext? = null,
    ): List<RwIssue> {
        if (!isValidationTarget(fileName, text)) return emptyList()
        val cleanText = if (text.startsWith("\uFEFF")) text.substring(1) else text
        val lines = cleanText.split('\n').map { it.removeSuffix("\r") }
        val doc0 = docContext ?: RwDocIndex.parse(cleanText)
        val doc = if (external != null) mergeExternalDoc(fileName, cleanText, doc0, external) else doc0
        // Template/snippet files (no [core] name) are merged into real units via
        // copyFrom; undefined memories / external @copyFromSection targets are not errors there.
        val coreNameVal = doc0.section("core")?.keys?.get("name")?.value?.trim().orEmpty()
        val partial = coreNameVal.isEmpty() || coreNameVal.contains("\${") || coreNameVal.contains("%{")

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
        val memSeen = HashMap<String, MemDefSeen>()
        val sectionValues = HashMap<String, HashMap<String, SectionVal>>()
        val copyEdges = ArrayList<CopyEdge>()
        var section = ""
        var inCommentSection = false
        var strictLevel = 0

        for ((lineNo, raw) in lines.withIndex()) {
            if (lineNo in triple.skipAll) continue
            val line = raw
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            if (inCommentSection) {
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
                section = inner.lowercase()
                if (isCommentSectionName(section)) {
                    inCommentSection = true
                    continue
                }
                val item = RwCompletion.lookupSection(inner)
                if (item == null) {
                    issues.add(RwIssue(lineNo, start, start + codeTrim.length, "未知或未完成的节名：[$inner]"))
                }
                inCommentSection = false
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
                if (value.isNotEmpty() && (value.contains("\${") || value.contains("%{"))) {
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
                    if (section != "core" && !section.startsWith("template_")) {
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
                        val rawType = mem.type.trim()
                        val canon = RwMemory.canonicalType(rawType)
                        if (canon != null) {
                            val old = memSeen[lower]
                            if (old != null && old.canonical != canon) {
                                issues.add(RwIssue(lineNo, mem.nameStart, mem.nameEnd.coerceAtLeast(mem.nameStart + 1), "内存变量 ${mem.name} 已定义为 ${old.rawType}（第 ${old.line + 1} 行），不能改为 $rawType"))
                            } else if (old == null) {
                                memSeen[lower] = MemDefSeen(canon, rawType, lineNo)
                            }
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
                if (!isLogicLineStart(trimmed)) {
                    val codePart = line.substring(firstNonSpace, codeLimit).trim()
                    val firstTok = codePart.substringBefore(' ').substringBefore('\t')
                    val ch = firstTok.firstOrNull()
                    // The game only logs a warning for colonless decorative/prose lines
                    // (e.g. —————section divider—————); keep flagging code-like typo lines.
                    val looksLikeCode = ch != null && ch.code < 128 &&
                        (ch.isLetter() || ch == '_' || ch == '@')
                    if (looksLikeCode) {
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
            val resolved = resolveKey(key, section)
            if (resolved == null) {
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
            val item = resolved.item
            val spec = resolved.spec
            val kind = resolved.kind
            if (section.isEmpty()) {
                issues.add(RwIssue(lineNo, firstNonSpace, keyEnd.coerceAtLeast(firstNonSpace + 1), "代码不在任何 [节] 内"))
            }
            val keyLower = key.lowercase()
            val seen = seenBySection.getOrPut(section) { HashSet() }
            if (!seen.add(keyLower)) {
                val always = section.startsWith("hiddenaction_") || section.startsWith("canbuild_")
                dups.add(DupCandidate(lineNo, firstNonSpace, keyEnd.coerceAtLeast(firstNonSpace + 1), key, section, always))
            }

            // ---- value (respecting inline # comments and #RRGGBB color values) ----
            val type = item.type.trim().lowercase()
            val valueSlice = parseValue(line, sep, type, key)
            val value = valueSlice.text

            if (keyLower == "strictlevel") {
                value.toIntOrNull()?.let { strictLevel = it }
            }

            if (value.isEmpty()) {
                if (allowsEmptyValue(type, kind)) continue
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

            if (value.startsWith("\"\"\"")) continue

            val macroError = macroBalanceError(value)
            if (macroError != null) {
                issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, macroError))
                continue
            }
            if (isDynamicValue(value, macros)) continue

            sectionValues.getOrPut(section) { HashMap() }[keyLower] =
                SectionVal(value, lineNo, valueSlice.start, valueSlice.end)

            val templateScope = section.startsWith("template_")
            when (kind) {
                "memories" -> {
                    validateDefineMemoryEntries(value, valueSlice, lineNo, memSeen, issues)
                    continue
                }
                "memory_set" -> {
                    addMemErrors(validateMemoryWriter(value, doc, true, allowUndefined = partial || templateScope), valueSlice, lineNo, issues)
                    continue
                }
                "memory_kv" -> {
                    addMemErrors(validateMemoryWriter(value, doc, false), valueSlice, lineNo, issues)
                    continue
                }
                "memory_array_names" -> {
                    addMemErrors(validateShrinkArrays(value, doc, allowUndefined = partial || templateScope), valueSlice, lineNo, issues)
                    continue
                }
                "section_ref" -> {
                    validateCopyFromSectionValue(value, section, lineNo, valueSlice, doc, issues, copyEdges, allowMissingTarget = partial || templateScope)
                    continue
                }
                "turret_copy_ref" -> {
                    validateTurretReference(value, section, copyFrom = true, lineNo, valueSlice, doc)?.let { issues.add(it) }
                    continue
                }
                "leg_arm_copy_index" -> {
                    validateLegArmCopy(value, section, lineNo, valueSlice, doc)?.let { issues.add(it) }
                    continue
                }
            }

            // Template sections are copied into typed sections via @copyFromSection;
            // when the scope spec cannot be inferred, skip strict value typing.
            val lenientTemplate = templateScope && spec == null
            val err = if (lenientTemplate) null else validateValue(kind, key, section, item, spec, item.type, value)
            if (err != null) {
                issues.add(RwIssue(lineNo, valueSlice.start, valueSlice.end, err))
                continue
            }

            if (kind == "logic_bool" || kind == "logic_number" || kind == "logic_unit" ||
                kind == "logic_generic" || kind == "logic_string"
            ) {
                validateMemoryRefs(value, valueSlice.start, lineNo, doc, issues, allowUndefined = partial || templateScope)
            }
            validateReferenceTargets(kind, key, section, value, lineNo, valueSlice, doc)?.let { issues.add(it) }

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
                keyLower == "copyfrom" && section == "core" && value.contains("..") -> {
                    issues.add(
                        RwIssue(
                            lineNo, valueSlice.start, valueSlice.end,
                            "语义错误：copyFrom 路径不允许包含 ..",
                        )
                    )
                }
            }
        }

        issues.addAll(validateCopySectionGraph(copyEdges))
        issues.addAll(validateCrossKeySemantics(sectionValues))

        for (d in dups) {
            if (d.always) {
                issues.add(
                    RwIssue(
                        d.line, d.startCol, d.endCol,
                        "重复的代码名：${d.key}（[${d.section}] 节不允许重复键）",
                    )
                )
            } else if (strictLevel >= 1) {
                issues.add(
                    RwIssue(
                        d.line, d.startCol, d.endCol,
                        "重复的代码名：${d.key}（strictLevel: 1 会报错）",
                    )
                )
            }
        }

        issues.addAll(validateStructure(lines, triple.skipStructure))
        issues.addAll(RwUnitTemplate.validateBasics(fileName, cleanText))

        issues.sortWith(compareBy<RwIssue>({ it.line }, { it.startCol }))
        return if (issues.size > 200) issues.subList(0, 200) else issues
    }

    private fun validateDefineMemoryEntries(
        value: String,
        slice: ValueSlice,
        lineNo: Int,
        memSeen: HashMap<String, MemDefSeen>,
        issues: MutableList<RwIssue>,
    ) {
        for (e in RwMemory.parseDefineEntries(value)) {
            val s = slice.start + e.start.coerceIn(0, value.length)
            val en = (slice.start + e.end.coerceIn(0, value.length)).coerceAtLeast(s + 1)
            if (e.error != null) {
                issues.add(RwIssue(lineNo, s, en, e.error))
                continue
            }
            val canon = RwMemory.canonicalType(e.type) ?: continue
            val rawType = e.type.trim()
            val lower = e.name.lowercase()
            val old = memSeen[lower]
            if (old != null && old.canonical != canon) {
                issues.add(
                    RwIssue(
                        lineNo, s, en,
                        "内存变量 ${e.name} 已定义为 ${old.rawType}（第 ${old.line + 1} 行），不能改为 $rawType",
                    )
                )
            } else if (old == null) {
                memSeen[lower] = MemDefSeen(canon, rawType, lineNo)
            }
        }
    }

    private fun addMemErrors(
        errs: List<MemErr>,
        slice: ValueSlice,
        lineNo: Int,
        issues: MutableList<RwIssue>,
    ) {
        val len = slice.text.length
        for (e in errs) {
            val s = slice.start + e.start.coerceIn(0, len)
            val en = (slice.start + e.end.coerceIn(0, len)).coerceAtLeast(s + 1)
            issues.add(RwIssue(lineNo, s, en, e.message))
        }
    }

    // ---------------------------------------------------------- memory writers

    private fun splitTopLevel(value: String, delim: Char = ','): List<Seg> {
        val out = ArrayList<Seg>()
        var depthParen = 0
        var depthBracket = 0
        var depthBrace = 0
        var quote = '\u0000'
        var escape = false
        var start = 0
        var i = 0
        fun flush(endExclusive: Int) {
            var s = start
            var e = endExclusive
            while (s < e && value[s].isWhitespace()) s++
            while (e > s && value[e - 1].isWhitespace()) e--
            if (e > s) out.add(Seg(value.substring(s, e), s, e))
        }
        while (i < value.length) {
            val c = value[i]
            if (quote != '\u0000') {
                if (escape) {
                    escape = false
                } else if (c == '\\') {
                    escape = true
                } else if (c == quote) {
                    quote = '\u0000'
                }
                i++
                continue
            }
            when (c) {
                '\'', '"', '`' -> quote = c
                '(' -> depthParen++
                ')' -> if (depthParen > 0) depthParen--
                '[' -> depthBracket++
                ']' -> if (depthBracket > 0) depthBracket--
                '{' -> depthBrace++
                '}' -> if (depthBrace > 0) depthBrace--
                delim -> if (depthParen == 0 && depthBracket == 0 && depthBrace == 0) {
                    flush(i)
                    start = i + 1
                }
            }
            i++
        }
        flush(value.length)
        return out
    }

    private fun findTopLevelChar(s: String, target: Char): Int {
        var depthParen = 0
        var depthBracket = 0
        var depthBrace = 0
        var quote = '\u0000'
        var escape = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quote != '\u0000') {
                if (escape) escape = false
                else if (c == '\\') escape = true
                else if (c == quote) quote = '\u0000'
                i++
                continue
            }
            when (c) {
                '\'', '"', '`' -> quote = c
                '(' -> depthParen++
                ')' -> if (depthParen > 0) depthParen--
                '[' -> depthBracket++
                ']' -> if (depthBracket > 0) depthBracket--
                '{' -> depthBrace++
                '}' -> if (depthBrace > 0) depthBrace--
                target -> if (depthParen == 0 && depthBracket == 0 && depthBrace == 0) return i
            }
            i++
        }
        return -1
    }

    /**
     * Validate `setUnitMemory` / `updateUnitMemory` (requireDefined=true) and
     * `sendMessageWithData` (requireDefined=false, generic key-value writer)
     * following VariableScope.CachedWriter.addWriterElements / MemoryWriterFactory.
     */
    private fun validateMemoryWriter(
        value: String,
        doc: RwDocIndex,
        requireDefined: Boolean,
        allowUndefined: Boolean = false,
    ): List<MemErr> {
        val out = ArrayList<MemErr>()
        fun err(seg: Seg, msg: String) = out.add(MemErr(seg.start, seg.end, msg))
        for (seg in splitTopLevel(value, ',')) {
            val text = seg.text
            val eq = findTopLevelChar(text, '=')
            if (eq < 0) {
                err(seg, "内存赋值缺少 '='：${text.take(30)}（应为 名称=值 或 名称[下标]=值）")
                continue
            }
            var lhs = text.substring(0, eq).trim()
            val rhs = text.substring(eq + 1).trim()
            if (lhs.isEmpty()) {
                err(seg, "内存赋值缺少变量名")
                continue
            }
            if (rhs.isEmpty()) {
                err(seg, "内存赋值缺少值：$lhs=")
                continue
            }
            var indexExpr: String? = null
            var trailingOp = ""
            val lb = lhs.indexOf('[')
            if (lb >= 0) {
                var depth = 0
                var rb = -1
                for (i in lb until lhs.length) {
                    if (lhs[i] == '[') depth++
                    else if (lhs[i] == ']') {
                        depth--
                        if (depth == 0) {
                            rb = i
                            break
                        }
                    }
                }
                if (rb < 0) {
                    err(seg, "数组下标格式错误（缺少 ]）：$lhs")
                    continue
                }
                indexExpr = lhs.substring(lb + 1, rb).trim()
                val trailing = lhs.substring(rb + 1).trim()
                if (trailing.isNotEmpty() && trailing.any { it != '+' && it != '-' && it != '*' && it != '/' }) {
                    err(seg, "数组下标后有多余内容：${lhs.substring(rb + 1)}")
                    continue
                }
                trailingOp = trailing
                lhs = lhs.substring(0, lb).trim()
            } else {
                var t = lhs.length
                while (t > 0 && (lhs[t - 1] == '+' || lhs[t - 1] == '-' || lhs[t - 1] == '*' || lhs[t - 1] == '/')) t--
                if (t < lhs.length) {
                    trailingOp = lhs.substring(t)
                    lhs = lhs.substring(0, t).trim()
                }
            }
            if (trailingOp.isNotEmpty()) {
                err(seg, "内存赋值仅支持 '='（不支持 ${trailingOp.trim()}= 复合赋值）")
                continue
            }
            if (lhs.isEmpty()) {
                err(seg, "内存赋值缺少变量名")
                continue
            }
            val bad = lhs.firstOrNull { it.isWhitespace() || it == '[' || it == ']' || it == '(' || it == ')' || it == '.' }
            if (bad != null) {
                err(seg, "内存变量名不能包含 '${bad}'：$lhs")
                continue
            }
            if (indexExpr != null && indexExpr.isEmpty()) {
                err(seg, "数组下标不能为空：$lhs[]")
                continue
            }
            if (!requireDefined) {
                if (indexExpr != null) {
                    validateIndexExpression(indexExpr)?.let { err(seg, it) }
                }
                continue
            }
            val variable = doc.memory(lhs)
            if (variable == null) {
                if (!allowUndefined) {
                    err(seg, "未知内存变量：$lhs（未在 @memory / defineUnitMemory 中定义）")
                } else if (indexExpr != null) {
                    validateIndexExpression(indexExpr)?.let { err(seg, it) }
                }
                continue
            }
            if (indexExpr != null) {
                if (!RwMemory.isArrayType(variable.canonical)) {
                    err(seg, "内存变量 $lhs 不是数组类型（${RwMemory.canonicalUser(variable.canonical)}），不能使用 [下标]")
                    continue
                }
                val idxErr = validateIndexExpression(indexExpr)
                if (idxErr != null) {
                    err(seg, "$lhs[下标]：$idxErr")
                    continue
                }
                val base = RwMemory.arrayBaseType(variable.canonical)
                if (base != null) {
                    checkRhsLiteralType(base, rhs, RwMemory.canBeNull(base))?.let {
                        err(seg, "内存变量 $lhs（${RwMemory.canonicalUser(variable.canonical)}）赋值类型错误：$it")
                    }
                }
            } else {
                if (RwMemory.isArrayType(variable.canonical)) {
                    if (!rhs.equals("null", true)) {
                        err(seg, "数组变量 $lhs（${RwMemory.canonicalUser(variable.canonical)}）必须使用 $lhs[下标]=值 或 $lhs=null 格式")
                    }
                } else {
                    checkRhsLiteralType(variable.canonical, rhs, RwMemory.canBeNull(variable.canonical))?.let {
                        err(seg, "内存变量 $lhs（${RwMemory.canonicalUser(variable.canonical)}）赋值类型错误：$it")
                    }
                }
            }
        }
        return out
    }

    private fun validateIndexExpression(expr: String): String? {
        val v = expr.trim()
        if (v.isEmpty()) return "下标不能为空"
        if (v.equals("true", true) || v.equals("false", true)) return "数组下标必须是数值表达式，不能是布尔值"
        if (v.startsWith("\"") || v.startsWith("'")) return "数组下标必须是数值表达式，不能是文本"
        if (BARE_WORD_RE.matches(v)) {
            val lower = v.lowercase()
            if (lower != "self" && lower != "game" && lower != "parent" && lower != "this" && lower != "memory") {
                return "数组下标必须是数值表达式（$v 不是已定义数值/函数，请写数字或 self.xxx 这类表达式）"
            }
        }
        return null
    }

    private fun checkRhsLiteralType(expected: String, rhsRaw: String, allowNull: Boolean): String? {
        val rhs = rhsRaw.trim()
        if (rhs.equals("null", true)) {
            return if (allowNull) null else "类型 ${RwMemory.canonicalUser(expected)} 不能设为 null"
        }
        val quoted = (rhs.startsWith("\"") && rhs.endsWith("\"")) || (rhs.startsWith("'") && rhs.endsWith("'"))
        if (quoted) {
            return if (expected == "string" || expected == "unit") null
            else "期望 ${RwMemory.canonicalUser(expected)} 类型，得到文本 $rhs"
        }
        if (rhs.equals("true", true) || rhs.equals("false", true)) {
            return if (expected == "bool") null
            else "期望 ${RwMemory.canonicalUser(expected)} 类型，得到布尔值 $rhs"
        }
        if (NUMBER_LITERAL_RE.matches(rhs)) {
            return if (expected == "number") null
            else "期望 ${RwMemory.canonicalUser(expected)} 类型，得到数值 $rhs"
        }
        // Complex logic expressions / function calls / self.* / memory.*: leave dynamic.
        return null
    }

    /** ActionUnitMemoryAction: shrinkArrays names must be number[] / unit[] arrays. */
    private fun validateShrinkArrays(
        value: String,
        doc: RwDocIndex,
        allowUndefined: Boolean = false,
    ): List<MemErr> {
        val out = ArrayList<MemErr>()
        for (seg in splitTopLevel(value, ',')) {
            val t = seg.text.trim()
            if (t.isEmpty()) continue
            if (t.contains('[')) {
                out.add(MemErr(seg.start, seg.end, "shrinkArrays 只能填写数组变量名，不能使用 [下标]：$t"))
                continue
            }
            if (t.contains('=')) {
                out.add(MemErr(seg.start, seg.end, "shrinkArrays 不能包含 '='：$t"))
                continue
            }
            if (t.any { it.isWhitespace() || it == '(' || it == ')' || it == '.' }) {
                out.add(MemErr(seg.start, seg.end, "shrinkArrays 变量名格式错误：$t"))
                continue
            }
            val v = doc.memory(t)
            if (v == null) {
                if (!allowUndefined) {
                    out.add(MemErr(seg.start, seg.end, "未知内存变量：$t（未在 @memory / defineUnitMemory 中定义）"))
                }
                continue
            }
            if (!RwMemory.isArrayType(v.canonical)) {
                out.add(MemErr(seg.start, seg.end, "内存变量 $t 不是数组类型（当前为 ${RwMemory.canonicalUser(v.canonical)}），shrinkArrays 需要数组"))
                continue
            }
            if (v.canonical != "numberArray" && v.canonical != "unitArray") {
                out.add(MemErr(seg.start, seg.end, "内存变量 $t 是 ${RwMemory.canonicalUser(v.canonical)}，shrinkArrays 仅支持 number[] / unit[] 数组"))
            }
        }
        return out
    }

    private fun validateMemoryRefs(
        value: String,
        valueStart: Int,
        lineNo: Int,
        doc: RwDocIndex,
        issues: MutableList<RwIssue>,
        allowUndefined: Boolean = false,
    ) {
        for (m in MEMORY_REF_RE.findAll(value)) {
            val name = m.groupValues[1]
            if (doc.memory(name) == null && !allowUndefined) {
                val s = valueStart + m.range.first
                val e = valueStart + m.range.last + 1
                issues.add(
                    RwIssue(
                        lineNo, s, e.coerceAtLeast(s + 1),
                        "未知内存变量：$name（未在 @memory / defineUnitMemory 中定义）",
                    )
                )
            }
        }
    }

    // ------------------------------------------------ cross-file template merge

    private fun mergeExternalDoc(
        fileName: String,
        text: String,
        doc0: RwDocIndex,
        external: RwExternalContext,
    ): RwDocIndex {
        val extras = ArrayList<RwDocIndex>()
        val visited = HashSet<String>()
        fun load(resolved: String, content: String, depth: Int) {
            if (depth > 12) return
            val key = resolved.lowercase()
            if (!visited.add(key)) return
            val clean = if (content.startsWith("\uFEFF")) content.substring(1) else content
            val d = RwDocIndex.parse(clean)
            extras.add(d)
            for (raw in extractCopyFromTokens(clean)) {
                if (raw.contains("..")) continue
                val rp = try { external.resolvePath(resolved, raw) } catch (_: Throwable) { null } ?: continue
                val t = try { external.readText(rp) } catch (_: Throwable) { null } ?: continue
                load(rp, t, depth + 1)
            }
        }
        // Source CustomUnitLoader: apply current copyFrom files first, then the
        // implicit templateDirectory/all-units.template fills missing sections.
        for (raw in extractCopyFromTokens(text)) {
            if (raw.contains("..")) continue
            val rp = try { external.resolvePath(fileName, raw) } catch (_: Throwable) { null } ?: continue
            val t = try { external.readText(rp) } catch (_: Throwable) { null } ?: continue
            load(rp, t, 1)
        }
        val baseName = fileName.substringAfterLast('/').substringAfterLast('\\')
        if (!baseName.equals("all-units.template", ignoreCase = true)) {
            val rp = try { external.resolvePath(fileName, "ROOT:all-units.template") } catch (_: Throwable) { null }
            if (rp != null) {
                val t = try { external.readText(rp) } catch (_: Throwable) { null }
                if (t != null) load(rp, t, 1)
            }
        }
        return if (extras.isEmpty()) doc0 else doc0.mergedExternal(extras)
    }

    /** Extract `[core] copyFrom:` file paths (comma separated, supports `"""` multiline). */
    private fun extractCopyFromTokens(text: String): List<String> {
        val out = ArrayList<String>()
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        var section = ""
        var collecting = false
        val buf = StringBuilder()
        fun flush() {
            val raw = buf.toString().replace("\"\"\"", "")
            for (p in raw.split(',', '\n')) {
                val t = p.trim().trim('"', '\'')
                if (t.isNotEmpty() && !t.equals("IGNORE", true) && !t.equals("NONE", true)) out.add(t)
            }
            buf.clear()
            collecting = false
        }
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (collecting) {
                val end = line.indexOf("\"\"\"")
                if (end >= 0) {
                    buf.append(' ').append(line.substring(0, end))
                    flush()
                } else {
                    buf.append(' ').append(line)
                }
                continue
            }
            if (line.startsWith("[")) {
                section = line.removePrefix("[").substringBefore(']').trim().lowercase()
                continue
            }
            if (section != "core") continue
            if (!line.startsWith("copyFrom", ignoreCase = true)) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            if (!line.substring(0, colon).trim().equals("copyFrom", ignoreCase = true)) continue
            val v = line.substring(colon + 1).trim()
            if (v.startsWith("\"\"\"")) {
                val rest = v.substring(3)
                val end = rest.indexOf("\"\"\"")
                if (end >= 0) {
                    buf.append(rest.substring(0, end))
                    flush()
                } else {
                    buf.append(rest)
                    collecting = true
                }
            } else {
                buf.append(v.substringBefore(" #"))
                flush()
            }
        }
        if (collecting) flush()
        return out
    }

    // --------------------------------------------------- copyFromSection graph

    private fun validateCopyFromSectionValue(
        value: String,
        section: String,
        lineNo: Int,
        slice: ValueSlice,
        doc: RwDocIndex,
        issues: MutableList<RwIssue>,
        edges: MutableList<CopyEdge>,
        allowMissingTarget: Boolean = false,
    ) {
        val from = section.lowercase()
        for (seg in splitTopLevel(value, ',')) {
            val target = seg.text.trim()
            if (target.isEmpty()) continue
            val s = slice.start + seg.start
            val e = (slice.start + seg.end).coerceAtLeast(s + 1)
            if (target.any { it.isWhitespace() || it == '[' || it == ']' || it == ':' }) {
                issues.add(RwIssue(lineNo, s, e, "@copyFromSection 节名格式错误：$target"))
                continue
            }
            val info = doc.section(target)
            if (info == null) {
                if (!allowMissingTarget && !hasCoreCopyFrom(doc)) {
                    issues.add(RwIssue(lineNo, s, e, "@copyFromSection 目标节不存在：[$target]"))
                }
                continue
            }
            if (info.keys.isEmpty()) {
                issues.add(RwIssue(lineNo, s, e, "@copyFromSection 目标节没有任何键：[$target]"))
                continue
            }
            if (target.lowercase() == from) {
                issues.add(RwIssue(lineNo, s, e, "@copyFromSection 不能引用自身：[$target]（会循环复制）"))
                continue
            }
            edges.add(CopyEdge(from, target.lowercase(), lineNo, s, e))
        }
    }

    private fun validateCopySectionGraph(edges: List<CopyEdge>): List<RwIssue> {
        val out = ArrayList<RwIssue>()
        if (edges.isEmpty()) return out
        val byFrom = edges.groupBy { it.from }
        fun reaches(from: String, target: String): Boolean {
            val visited = HashSet<String>()
            val stack = ArrayDeque<String>()
            stack.add(from)
            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                if (!visited.add(cur)) continue
                if (cur == target) return true
                for (e in byFrom[cur].orEmpty()) stack.add(e.to)
            }
            return false
        }
        fun maxDepth(from: String, visiting: HashSet<String>): Int {
            if (!visiting.add(from)) return Int.MAX_VALUE
            var best = 0
            for (e in byFrom[from].orEmpty()) {
                val d = maxDepth(e.to, visiting)
                if (d != Int.MAX_VALUE) best = maxOf(best, 1 + d)
            }
            visiting.remove(from)
            return best
        }
        for (e in edges) {
            if (reaches(e.to, e.from)) {
                out.add(RwIssue(e.line, e.start, e.end, "@copyFromSection 存在循环引用：${e.from} → ${e.to}"))
            } else if (maxDepth(e.from, HashSet()) > 10) {
                out.add(RwIssue(e.line, e.start, e.end, "@copyFromSection 嵌套超过 10 层（最多 10 层）"))
            }
        }
        return out
    }

    // -------------------------------------------------------- typed references

    private fun hasCoreCopyFrom(doc: RwDocIndex): Boolean {
        val v = doc.section("core")?.keys?.get("copyfrom")?.value?.trim().orEmpty()
        return v.isNotEmpty() && !v.equals("IGNORE", true) && !v.equals("NONE", true)
    }

    private fun turretNames(doc: RwDocIndex): List<String> {
        val list = doc.sectionsWithPrefixes(listOf("turret_")).map { it.second }
        return if (list.isEmpty()) listOf("1") else list
    }

    private fun projectileNames(doc: RwDocIndex): List<String> {
        val list = doc.sectionsWithPrefixes(listOf("projectile_")).map { it.second }
        return if (list.isEmpty()) listOf("1") else list
    }

    private fun validateTurretReference(
        value: String,
        section: String,
        copyFrom: Boolean,
        lineNo: Int,
        slice: ValueSlice,
        doc: RwDocIndex,
    ): RwIssue? {
        val v = value.trim()
        if (v.isEmpty() || v.equals("NONE", true) || v.equals("IGNORE", true)) return null
        if (v.any { it.isWhitespace() }) {
            return RwIssue(lineNo, slice.start, slice.end, "炮塔名称不能包含空格：$v")
        }
        val cur = section.lowercase()
        val selfSuffix = if (cur.startsWith("turret_")) cur.substring("turret_".length) else null
        if (copyFrom && selfSuffix != null && v.equals(selfSuffix, true)) {
            return RwIssue(lineNo, slice.start, slice.end, "炮塔 copyFrom 不能复制自身：$v（会无限循环）")
        }
        val names = turretNames(doc)
        if (names.none { it.equals(v, true) } && !hasCoreCopyFrom(doc)) {
            val avail = names.joinToString(", ")
            return RwIssue(
                lineNo, slice.start, slice.end,
                "未找到炮塔：$v（当前文件可用炮塔：$avail；没有 turret_ 节时默认为 1）",
            )
        }
        return null
    }

    private fun validateTurretCopyFrom(
        value: String,
        section: String,
        lineNo: Int,
        slice: ValueSlice,
        doc: RwDocIndex,
    ): RwIssue? = validateTurretReference(value, section, copyFrom = true, lineNo, slice, doc)

    private fun validateLegArmCopy(
        value: String,
        section: String,
        lineNo: Int,
        slice: ValueSlice,
        doc: RwDocIndex,
    ): RwIssue? {
        val v = value.trim()
        val n = v.toIntOrNull()
            ?: return RwIssue(lineNo, slice.start, slice.end, "值类型错误：需要 integer（Leg/Arm copyFrom 索引），当前为「${value.take(24)}」")
        val cur = section.lowercase()
        val prefix = when {
            cur.startsWith("leg_") -> "leg_"
            cur.startsWith("arm_") -> "arm_"
            else -> ""
        }
        if (prefix.isEmpty()) return null
        if (n == 0) return null
        val count = doc.sectionsWithPrefixes(listOf(prefix)).size
        if ((n < 1 || n > count) && !hasCoreCopyFrom(doc)) {
            val range = if (count == 0) "当前文件没有 $prefix 节" else "当前共 $count 个 $prefix 节，索引 1–$count"
            return RwIssue(
                lineNo, slice.start, slice.end,
                "Leg/Arm copyFrom 索引超出范围：$n（$range）",
            )
        }
        // A leg/arm list is loaded before parsing its own @copyFromSection; no self check in source.
        return null
    }

    private fun validateReferenceTargets(
        kind: String,
        key: String,
        section: String,
        value: String,
        lineNo: Int,
        slice: ValueSlice,
        doc: RwDocIndex,
    ): RwIssue? {
        val lowerKey = key.lowercase()
        if (kind == "turret_ref") {
            val checked = when {
                section == "core" && lowerKey == "fireturretxatselfondeath" -> true
                section == "attack" && lowerKey == "setmainturretas" -> true
                section.startsWith("turret_") && lowerKey in setOf("attachedto", "linkdelaywithturret") -> true
                (section.startsWith("action_") || section.startsWith("hiddenaction_")) &&
                    lowerKey in setOf("whenbuilding_rotateto_rotateturretx", "fireturretxatground") -> true
                section.startsWith("decal_") && lowerKey == "basepositionfromturret" -> true
                else -> false
            }
            if (checked) {
                val err = validateTurretReference(value, section, copyFrom = false, lineNo, slice, doc)
                if (err != null) return err
            }
        }
        if (kind == "projectile_ref") {
            val checked = when {
                section.startsWith("turret_") && lowerKey in setOf("projectile", "altprojectile") -> true
                (section.startsWith("action_") || section.startsWith("hiddenaction_")) &&
                    lowerKey == "fireturretxatground_withprojectile" -> true
                else -> false
            }
            if (checked) {
                val v = value.trim()
                if (!v.equals("IGNORE", true)) {
                    val names = projectileNames(doc)
                    val zeroAlias = section.lowercase().startsWith("turret_") &&
                        lowerKey == "projectile" && v == "0" && names == listOf("1")
                    if (!zeroAlias && names.none { it.equals(v, true) } && !hasCoreCopyFrom(doc)) {
                        return RwIssue(
                            lineNo, slice.start, slice.end,
                            "未找到抛射物：$v（当前文件可用抛射物：${names.joinToString(", ")}；没有 projectile_ 节时默认为 1）",
                        )
                    }
                }
            }
        }
        return null
    }

    // ------------------------------------------------------- cross-key checks

    private fun validateCrossKeySemantics(
        values: Map<String, Map<String, SectionVal>>,
    ): List<RwIssue> {
        val out = ArrayList<RwIssue>()
        fun sec(name: String): Map<String, SectionVal>? = values[name.lowercase()]
        fun present(v: SectionVal?): Boolean =
            v != null && v.value.isNotBlank() && !v.value.equals("IGNORE", true)
        fun add(v: SectionVal, msg: String) {
            out.add(RwIssue(v.line, v.start, v.end, "语义错误：$msg"))
        }
        fun addAt(v: SectionVal, length: Int, msg: String) {
            out.add(RwIssue(v.line, v.start, (v.start + length).coerceAtLeast(v.start + 1), "语义错误：$msg"))
        }
        fun boolVal(v: SectionVal?): Boolean? = when (v?.value?.trim()?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        fun floatVal(v: SectionVal?): Float? {
            val raw = v?.value?.trim() ?: return null
            if (raw.contains('$') || raw.contains("{")) return null
            return raw.toFloatOrNull()
        }
        fun secondsVal(v: SectionVal?): Float? {
            val raw = v?.value?.trim() ?: return null
            if (raw.contains('$') || raw.contains("{")) return null
            if (!TIME_RE.matches(raw)) return null
            val s = if (raw.endsWith("s")) raw.dropLast(1) else raw
            return s.toFloatOrNull()
        }
        fun dynamic(v: SectionVal?): Boolean {
            val t = v?.value ?: return false
            return t.contains('$') || t.contains("%{")
        }

        val core = sec("core")
        val graphics = sec("graphics")
        val attack = sec("attack")
        val ai = sec("ai")

        // strictLevel / techLevel already checked inline; total_frames must be >= 1.
        graphics?.get("total_frames")?.let { tf ->
            if (present(tf)) {
                val n = tf.value.trim().toIntOrNull()
                if (n != null && n < 1) add(tf, "TOTAL_FRAMES 必须为 1 或更大（当前 $n）")
            }
        }

        core?.get("autotriggercooldowntime")?.let { ct ->
            if (present(ct)) {
                val t = secondsVal(ct)
                if (t != null) {
                    if (t < 0f) {
                        add(ct, "autoTriggerCooldownTime 不能小于 0")
                    } else if (t > 120f) {
                        add(ct, "autoTriggerCooldownTime 不能大于 120 秒")
                    } else if (t < 5f) {
                        // Source throws without autoTriggerCooldownTime_allowDangerousHighCPU, but
                        // the game's own official flare_10s.ini uses 0.1s without the flag, so do
                        // not flag it as a hard error (待填入 explains the source rule).
                    }
                }
            }
        }

        core?.let { c ->
            val switch = boolVal(c["switchpricewithstreamingcost"]) == true
            if (switch) {
                c["streamingcost"]?.let { sc ->
                    if (present(sc)) add(sc, "streamingCost 与 switchPriceWithStreamingCost=true 不能同时使用")
                }
                c["resourcerate"]?.let { rr ->
                    if (present(rr)) {
                        val f = floatVal(rr)
                        if (f != null && f != 0f) add(rr, "resourceRate 不能与 switchPriceWithStreamingCost=true 同时使用")
                    }
                }
            }
            c["cannotbedirectlyattacked"]?.let { cn ->
                if (boolVal(cn) == true) {
                    c["canonlybeattackedbyunitswithtags"]?.let { tags ->
                        if (present(tags)) add(tags, "canNotBeDirectlyAttacked 与 canOnlyBeAttackedByUnitsWithTags 不能同时使用")
                    }
                }
            }
            val repairUnits = c["canrepairunits"]
            val repairBuildings = c["canrepairbuildings"]
            val repairDyn = dynamic(repairUnits) || dynamic(repairBuildings)
            val canRepair = boolVal(repairUnits) == true || boolVal(repairBuildings) == true
            if (!repairDyn && !canRepair) {
                c["canreclaimunitsonlywithtags"]?.let { t ->
                    if (present(t)) add(t, "canReclaimUnitsOnlyWithTags 需要 canRepairUnits: true 或 canRepairBuildings: true")
                }
                c["canrepairunitsonlywithtags"]?.let { t ->
                    if (present(t)) add(t, "canRepairUnitsOnlyWithTags 需要 canRepairUnits: true 或 canRepairBuildings: true")
                }
            }
            c["maxtransportingunits"]?.let { mt ->
                if (present(mt)) {
                    val n = mt.value.trim().toIntOrNull()
                    if (n != null && n < 0) add(mt, "maxTransportingUnits 不能小于 0（当前 $n）")
                }
            }
        }

        graphics?.let { g ->
            if (present(g["teamcoloringmode"]) && present(g["teamcolorsusehue"])) {
                g["teamcolorsusehue"]?.let { add(it, "teamColoringMode 与 teamColorsUseHue 不能同时使用") }
            }
        }

        ai?.get("ai_upgradepriority")?.let { p ->
            if (present(p)) {
                val f = floatVal(p)
                if (f != null && f != -1f && (f < 0f || f > 1f)) {
                    add(p, "ai_upgradePriority 必须在 0–1 之间，或 -1 表示默认")
                }
            }
        }

        // Per-action checks.
        for ((secName, map) in values) {
            if (!secName.startsWith("action_") && !secName.startsWith("hiddenaction_")) continue
            map["forceunloadtransportnow_onlyonslot"]?.let { slot ->
                if (present(slot)) {
                    val n = slot.value.trim().toIntOrNull()
                    if (n != null && n != -1) {
                        val flag = map["forceunloadtransportnow"]
                        val fv = boolVal(flag)
                        if (fv != true && !dynamic(flag)) {
                            add(slot, "forceUnloadTransportNow_onlyOnSlot 需要 forceUnloadTransportNow: true")
                        }
                    }
                }
            }
            map["autotriggeroneventrecursionlimit"]?.let { lim ->
                if (present(lim)) {
                    val n = lim.value.trim().toIntOrNull()
                    if (n != null) {
                        if (n < 0) add(lim, "autoTriggerOnEventRecursionLimit 不能小于 0")
                        else if (n > 50) add(lim, "autoTriggerOnEventRecursionLimit 不能大于 50（源码报错上限；范围 0–50）")
                    }
                }
            }
            if (boolVal(map["switchpricewithstreamingcost"]) == true) {
                map["streamingcost"]?.let { sc ->
                    if (present(sc)) add(sc, "streamingCost 与 switchPriceWithStreamingCost=true 不能同时使用")
                }
            }
        }

        // Per-turret checks: altProjectile requires altProjectileCondition.
        for ((secName, map) in values) {
            if (!secName.startsWith("turret_")) continue
            val ap = map["altprojectile"]
            if (present(ap)) {
                val cond = map["altprojectilecondition"]
                if (!present(cond)) add(ap!!, "altProjectile 需要同时设置 altProjectileCondition")
            }
        }

        // Per-decal checks: basePositionFromTurret / basePositionFromLegEnd / basePosition exclusive.
        for ((secName, map) in values) {
            if (!secName.startsWith("decal_")) continue
            val fromTurret = map["basepositionfromturret"]
            val fromLeg = map["basepositionfromlegend"]
            val basePos = map["baseposition"]
            if (present(fromTurret) && present(fromLeg)) {
                add(fromTurret!!, "basePositionFromTurret 与 basePositionFromLegEnd 不能同时使用")
            }
            if ((present(fromTurret) || present(fromLeg)) && present(basePos)) {
                add(basePos!!, "basePosition 不能与 basePositionFromTurret / basePositionFromLegEnd 同时使用")
            }
        }

        return out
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
                    inCommentSection = isCommentSectionName(inner)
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
    private fun allowsEmptyValue(type: String, kind: String = ""): Boolean {
        val k = kind.trim().lowercase()
        if (k.isNotEmpty()) {
            return when (k) {
                "string", "string_list", "file", "file_list", "file_enum", "copy_file", "tags",
                "unit_ref", "unit_ref_list", "turret_ref", "turret_copy_ref", "projectile_ref",
                "projectile_ref_list", "effect_ref", "effect_ref_list", "action_ref",
                "action_ref_list", "animation_ref", "animation_ref_list", "resource_ref",
                "resource_ref_list", "attachment_ref", "attachment_ref_list", "decal_ref",
                "placement_rule_ref", "section_ref", "bool_effect", "bool_resource",
                "special", "memory", "memories", "memory_set", "memory_kv", "memory_array_names",
                "price_list", "resource_setting", "logic_string", "logic_generic",
                "logic_function", "enum_setting" -> true
                else -> false
            }
        }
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
                    inCommentSection = isCommentSectionName(inner)
                }
                continue
            }
            if (inCommentSection) continue
            if (isCommentLine(trimmed)) continue
            // @define / @global values can be free-form text (e.g. English sentences
            // with apostrophes) or macros; the game does not parse them as code here.
            if (trimmed.startsWith("@define") || trimmed.startsWith("@global")) continue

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

    private fun validateLogicBoolValue(value: String): String? {
        val v = value.trim()
        val lv = v.lowercase()
        if (lv == "true" || lv == "false" || lv == "1" || lv == "0") return null
        // `if ...` conditions plus bare boolean expressions (operators / calls / properties / memory refs).
        if (lv.startsWith("if ") || lv.startsWith("if\t") || lv.startsWith("if(") || lv == "if" ||
            lv.startsWith("not ") || lv.startsWith("not(")
        ) return null
        if (v.any { it == '(' || it == ')' || it == '.' || it == '>' || it == '<' || it == '=' ||
                it == '!' || it == '&' || it == '|' || it == '?' || it == ' ' || it == '\t' || it == ','
            }
        ) return null
        if (CJK_RE.containsMatchIn(v)) {
            return "值类型错误：需要 boolean（true / false / LogicBoolean 表达式），当前为「${value.take(24)}」"
        }
        // A single bare word (e.g. `maybe`) is not a valid boolean literal / logic expression.
        if (IDENT_ONLY_RE.matches(v)) {
            return "值类型错误：需要 boolean（true / false / if 条件或 LogicBoolean 表达式），当前为「${value.take(24)}」"
        }
        return "值类型错误：需要 boolean（true / false / LogicBoolean 表达式），当前为「${value.take(24)}」"
    }

    private fun validateLogicNumberValue(value: String, typeLabel: String): String? {
        val v = value.trim()
        if (v.any { it == '\n' || it == '\r' || it == '\u0000' }) {
            return "值类型错误：需要逻辑数值表达式（$typeLabel），当前为「${value.take(24)}」"
        }
        if (NUMBER_LITERAL_RE.matches(v)) return null
        // Any operator / call / member access marks a logic expression. Custom
        // resource and memory names may contain CJK / arbitrary Unicode characters
        // (self.resource.屋顶透明-0.1, memory.背包容量, select(...'白天'...)), so do
        // not restrict the expression charset to ASCII.
        if (v.any { it == '.' || it == '(' || it == ')' || it == '+' || it == '-' || it == '*' ||
                it == '/' || it == '%' || it == '>' || it == '<' || it == '=' || it == '!' ||
                it == '&' || it == '|' || it == '?' || it == ' ' || it == '\t' || it == ','
            }
        ) return null
        val lower = v.lowercase()
        if (lower.startsWith("self") || lower.startsWith("game") || lower.startsWith("parent") ||
            lower.startsWith("this") || lower.startsWith("unit") || lower.startsWith("memory")
        ) return null
        if (BARE_WORD_RE.matches(v)) {
            return "值类型错误：需要逻辑数值表达式（$typeLabel），当前为「${value.take(24)}」"
        }
        return null
    }

    private fun validateColor(value: String): String? {
        val v = value.trim()
        if (v.startsWith("#")) {
            return if (COLOR_HEX_RE.matches(v)) null else
                "值类型错误：需要 color（#RRGGBB / #AARRGGBB，Android Color.parseColor 不支持 #RGB/#ARGB），当前为「${v.take(24)}」"
        }
        if (v.lowercase() in COLOR_NAMES) return null
        return "值类型错误：需要 color（#RRGGBB / #AARRGGBB 或颜色名如 white），当前为「${v.take(24)}」"
    }

    private fun validateValue(
        kind: String,
        key: String,
        section: String,
        item: RwItem,
        spec: RwSpec?,
        type: String,
        value: String,
    ): String? {
        if (value == "IGNORE") return null
        val k = kind.trim().lowercase()
        val special = RwCompletion.specialValues()
        val stringLikeKinds = setOf(
            "string", "string_list", "file", "file_list", "file_enum", "copy_file", "tags",
            "unit_ref", "unit_ref_list", "turret_ref", "projectile_ref", "projectile_ref_list",
            "effect_ref", "effect_ref_list", "action_ref", "action_ref_list", "animation_ref",
            "animation_ref_list", "resource_ref", "resource_ref_list", "attachment_ref",
            "attachment_ref_list", "decal_ref", "placement_rule_ref", "section_ref",
            "bool_effect", "bool_resource", "special", "memory", "memories", "memory_set",
            "memory_kv", "memory_array_names", "logic_string", "logic_generic", "logic_function",
            "price_list", "resource_setting", "enum_setting",
        )
        if (k in stringLikeKinds && value.lowercase() in special) return null

        return when (k) {
            "bool", "bool_flag" -> {
                val lv = value.trim().lowercase()
                if (lv == "true" || lv == "false" || lv == "1" || lv == "0") null
                else "值类型错误：需要 boolean（仅 true / false / 1 / 0），当前为「${value.take(24)}」"
            }
            "int" -> {
                val n = value.trim().toIntOrNull()
                if (INT_RE.matches(value.trim()) && n != null) null
                else "值类型错误：需要 integer（32 位静态整数），当前为「${value.take(24)}」"
            }
            "int_list" -> validateList(value, "integer 列表") { INT_RE.matches(it) && it.toIntOrNull() != null }
            "float" -> {
                if (FLOAT_RE.matches(value.trim())) null
                else "值类型错误：需要 float（静态数值，不支持 s/ms 后缀），当前为「${value.take(24)}」"
            }
            "time" -> {
                if (TIME_RE.matches(value.trim())) null
                else "值类型错误：需要 time（秒数，可带小写 s，如 0s / 1.5 / 5s；不支持 ms），当前为「${value.take(24)}」"
            }
            "rate" -> {
                if (TIME_RE.matches(value.trim())) null
                else "值类型错误：需要 time / rate（秒数或速率，可带小写 s，如 0s / 1.5 / 5s；不支持 ms），当前为「${value.take(24)}」"
            }
            "color" -> validateColor(value)
            "price_list" -> validatePriceList(value, "price(s)")
            "resource_setting" -> validateResourceSettings(value)
            "enum" -> validateEnum(spec, item, key, value, single = true)
            "enum_list" -> validateEnum(spec, item, key, value, single = false)
            "bool_enum" -> {
                val lv = value.trim().lowercase()
                if (lv == "true" || lv == "false" || lv == "1" || lv == "0") null
                else validateEnum(spec, item, key, value, single = true, label = "boolean/enum")
            }
            "int_enum" -> {
                if (INT_RE.matches(value.trim())) null
                else validateEnum(spec, item, key, value, single = true, label = "integer/enum")
            }
            "logic_bool" -> validateLogicBoolValue(value)
            "logic_number" -> validateLogicNumberValue(value, "LogicNumber")
            "logic_unit", "logic_generic", "logic_function" -> null
            "rect" -> validateRect(value)
            "enum_setting" -> null
            "string", "string_list", "file", "file_list", "file_enum", "copy_file", "tags",
            "unit_ref", "unit_ref_list", "turret_ref", "projectile_ref", "projectile_ref_list",
            "effect_ref", "effect_ref_list", "action_ref", "action_ref_list", "animation_ref",
            "animation_ref_list", "resource_ref", "resource_ref_list", "attachment_ref",
            "attachment_ref_list", "decal_ref", "placement_rule_ref", "special",
            "memory", "logic_string" -> null
            "memory_set", "memory_kv", "memory_array_names", "memories", "section_ref",
            "turret_copy_ref", "leg_arm_copy_index" -> null
            else -> {
                // Legacy type fallback (for keys resolved only through the code table).
                val t = type.trim().lowercase()
                when {
                    t == "integer" -> if (INT_RE.matches(value.trim())) null else
                        "值类型错误：需要 integer（整数），当前为「${value.take(24)}」"
                    t == "float" -> if (FLOAT_RE.matches(value.trim())) null else
                        "值类型错误：需要 float（静态数值），当前为「${value.take(24)}」"
                    t == "time" -> if (TIME_RE.matches(value.trim())) null else
                        "值类型错误：需要 time（秒数，可带小写 s；不支持 ms），当前为「${value.take(24)}」"
                    t == "boolean" -> {
                        val lv = value.trim().lowercase()
                        if (lv == "true" || lv == "false" || lv == "1" || lv == "0") null
                        else "值类型错误：需要 boolean（仅 true / false / 1 / 0），当前为「${value.take(24)}」"
                    }
                    t == "color" -> validateColor(value)
                    t == "price(s)" -> validatePriceList(value, "price(s)")
                    t.startsWith("logic") -> validateLogicBoolValue(value)
                    else -> null
                }
            }
        }
    }

    private fun validateRect(value: String): String? {
        val parts = value.split(',').map { it.trim() }
        if (parts.size != 4 || parts.any { !INT_RE.matches(it) || it.toIntOrNull() == null }) {
            return "值类型错误：需要 rect（四个整数：左,上,右,下，如 -1,-1,1,1），当前为「${value.take(24)}」"
        }
        return null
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
                val rawName = m.groupValues[1].trim()
                val rhs = m.groupValues[2].trim()
                if (rawName.isEmpty()) {
                    return "值类型错误：需要 $label（缺少资源名），当前为「${value.take(24)}」"
                }
                if (rhs.isEmpty()) {
                    return "值类型错误：需要 $label（$rawName 后缺少数值），当前为「${value.take(24)}」"
                }
                val name = rawName.lowercase()
                // UnitPrice.parse accepts arbitrary (including Chinese) custom resource
                // names; built-ins have stricter numeric types, flags accept ranges.
                val ok = when {
                    name in FLAG_RESOURCES -> FLOAT_RE.matches(rhs) || FLAG_RANGE_RE.matches(rhs)
                    name == "credits" || name == "ammo" -> INT_RE.matches(rhs)
                    else -> FLOAT_RE.matches(rhs)
                }
                if (!ok) {
                    return "值类型错误：需要 $label（资源值无效），当前为「${p.take(24)}」"
                }
                continue
            }
            if (INT_RE.matches(p) || FLOAT_RE.matches(p)) continue
            return "值类型错误：需要 $label（数值或 资源=数值 / 资源:数值，支持 , 或 | 分隔），当前为「${value.take(24)}」"
        }
        return null
    }

    /** Split comma/pipe separated resource entries at top level (inside () [] {} / quotes kept). */
    private fun splitTopLevelEntries(value: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var paren = 0
        var bracket = 0
        var brace = 0
        var quote = '\u0000'
        var escape = false
        for (c in value) {
            if (quote != '\u0000') {
                sb.append(c)
                if (escape) escape = false
                else if (c == '\\') escape = true
                else if (c == quote) quote = '\u0000'
                continue
            }
            when (c) {
                '\'', '"', '`' -> { quote = c; sb.append(c) }
                '(' -> { paren++; sb.append(c) }
                ')' -> { if (paren > 0) paren--; sb.append(c) }
                '[' -> { bracket++; sb.append(c) }
                ']' -> { if (bracket > 0) bracket--; sb.append(c) }
                '{' -> { brace++; sb.append(c) }
                '}' -> { if (brace > 0) brace--; sb.append(c) }
                ',', '，', '|' -> if (paren == 0 && bracket == 0 && brace == 0) {
                    out.add(sb.toString())
                    sb.clear()
                } else sb.append(c)
                else -> sb.append(c)
            }
        }
        out.add(sb.toString())
        return out
    }

    private fun validateResourceSettings(value: String): String? {
        // addResourcesWithLogic / setResourcesWithLogic (and addResources):
        // DynamicResourcePrice.parse splits by ,/| outside parentheses, then each
        // `resource=value` RHS is parsed as a LogicNumber block (so
        // `屋顶透明=self.resource.屋顶透明-0.1` is valid); a bare number means credits.
        val entries = splitTopLevelEntries(value).map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.isEmpty()) return "值类型错误：需要 资源设置 数值"
        for (entry in entries) {
            val eq = entry.indexOf('=')
            val colon = entry.indexOf(':')
            val idx = when {
                eq < 0 -> colon
                colon < 0 -> eq
                else -> minOf(eq, colon)
            }
            if (idx < 0) {
                if (INT_RE.matches(entry) || FLOAT_RE.matches(entry)) continue
                return "值类型错误：需要 资源设置（资源值无效），当前为「${entry.take(24)}」"
            }
            val rawName = entry.substring(0, idx).trim()
            val rhs = entry.substring(idx + 1).trim()
            if (rawName.isEmpty()) {
                return "值类型错误：需要 资源设置（缺少资源名），当前为「${entry.take(24)}」"
            }
            if (rhs.isEmpty()) {
                return "值类型错误：需要 资源设置（$rawName 后缺少数值），当前为「${entry.take(24)}」"
            }
            if (rawName.lowercase() in FLAG_RESOURCES) {
                if (!(FLOAT_RE.matches(rhs) || FLAG_RANGE_RE.matches(rhs))) {
                    return "值类型错误：需要 资源设置（资源值无效），当前为「${entry.take(24)}」"
                }
                continue
            }
            val rhsErr = validateLogicNumberValue(rhs, "LogicNumber")
            if (rhsErr != null) {
                return "值类型错误：需要 资源设置（资源值无效），当前为「${entry.take(24)}」"
            }
        }
        return null
    }

    /**
     * Validate enum values against the exact constants carried by the source
     * spec (`spec.arg`, e.g. MovementType) or, when the code table has no
     * explicit constant list, the ASCII option tokens in the description.
     * Complex arguments like func(withTag=x) are skipped.
     */
    private fun validateEnum(
        spec: RwSpec?,
        item: RwItem,
        key: String,
        value: String,
        single: Boolean,
        label: String = "enum",
    ): String? {
        val arg = spec?.arg.orEmpty().trim()
        val options: Set<String> = if (arg.isNotEmpty()) {
            arg.split('|').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        } else {
            ASCII_WORD_RE.findAll(item.desc).map { it.value.lowercase() }.toSet()
        }
        if (options.isEmpty()) return null
        val parts = if (single) listOf(value.trim()) else value.split(LIST_SPLIT_RE).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "值类型错误：需要 $label（${item.type}）"
        for (p in parts) {
            if (p.any { it == '(' || it == ')' || it == '=' || it == '[' || it == ']' }) continue
            if (p.lowercase() !in options) {
                val expect = options.joinToString(", ").take(90)
                return "值类型错误：不是 $key 的有效枚举值（${item.type}；期望：$expect），当前为「${p.take(24)}」"
            }
        }
        return null
    }
}
