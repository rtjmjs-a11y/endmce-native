package com.endmce.app.ui

import java.util.Locale

/** One tappable value shown in the editor's 「待填入」 picker. */
data class RwFillOption(
    val value: String,
    val label: String = "",
    /** Optional group heading in the picker (e.g. 原版单位 / 模组单位); empty = ungrouped. */
    val group: String = "",
)

/**
 * Parsed context of the current code line for the cursor-assist panel
 * (current code content + 「待填入」 allowed values from the RW code table).
 */
data class RwFieldInfo(
    val key: String,
    val keyTrans: String,
    val typeRaw: String,
    val typeLabel: String,
    val hint: String,
    val options: List<RwFillOption>,
    /** Range of the value part in the line to replace (relative to line start). */
    val valueStart: Int,
    val valueEnd: Int,
    val keyEnd: Int,
    val colonIndex: Int,
    val commentStart: Int,
    val currentValue: String,
    val known: Boolean,
)

/**
 * Data-only helper behind the editor's 「待填入」 suggestions.
 *
 * Given the text of the line where the cursor currently sits, it finds the RW
 * property key (before `:`) in the game code table and derives what values are
 * allowed for that field: boolean choices, enum options parsed from the table
 * description, time formats (0 / 0s / 1.5s), semantic ranges such as techLevel
 * 1–3, colour templates, etc. The UI in `CodeEditorView` renders these and
 * replaces the value part of the line when an option is tapped.
 */
object RwFieldFill {
    private val ASCII_WORD_RE = Regex("[A-Za-z_][A-Za-z0-9_-]*")
    private val COMMENT_START_RE = Regex("^[#;]|^//")
    private val COLOR_TOKEN_RE = Regex("^#[0-9a-fA-F]{6}(?:[0-9a-fA-F]{2})?(?=\\s|$|[#])")
    private val CJK_PAREN_RE = Regex("[（(][^()（）]*[\\u3400-\\u9fff][^()（）]*[)）]")
    private val ENUM_RUN_RE = Regex(
        "(?<![A-Za-z0-9_])[A-Za-z_][A-Za-z0-9_-]*(?:\\s*[,，/|、]\\s*[A-Za-z_][A-Za-z0-9_-]*)+"
    )
    private val ENUM_SPLIT_RE = Regex("\\s*[,，/|、]\\s*")
    private val DEFAULT_NUMBER_RE = Regex("默认(?:值)?(?:为|是)?\\s*[:：]?\\s*([+-]?\\d+(?:\\.\\d+)?)")

    /**
     * Analyze the line under the cursor. Returns null for blank/comment/section
     * lines and for lines without any key-like content.
     */
    fun analyzeLine(line: String, cursorCol: Int, documentPath: String? = null): RwFieldInfo? {
        val first = line.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return null
        if (COMMENT_START_RE.containsMatchIn(line.substring(first))) return null

        // Section header lines are handled by the normal completion popup.
        if (line[first] == '[') return null

        // `@memory NAME: TYPE` — unit memory definition, not a normal key/value.
        if (RwMemory.isDefineLine(line)) return memoryDefineInfo(line)

        val firstHash = line.indexOf('#', first)
        val firstColon = line.indexOf(':', first)
        val colon = if (firstColon >= 0 && (firstHash < 0 || firstColon < firstHash)) firstColon else -1

        if (colon < 0) {
            // Bare key (e.g. `maxHp` without a colon yet): only show hints when it
            // is already an exact code-table key.
            var ke = first
            while (ke < line.length && !line[ke].isWhitespace() && line[ke] != '#') ke++
            val key = line.substring(first, ke).trim()
            if (key.isEmpty() || key.startsWith("@") || !key.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
            val item = RwCompletion.lookupKey(key) ?: return null
            val comment = if (firstHash >= 0) firstHash else -1
            return buildInfo(line, key, item, ke, -1, ke, ke, comment, "", documentPath)
        }

        val key = line.substring(first, colon).trim()
        if (key.isEmpty() || key.startsWith("@") || key.any { it.isWhitespace() }) return null
        val item = RwCompletion.lookupKey(key)
        val (vs, ve, comment) = valueRange(line, colon, line.length)
        val current = line.substring(vs, ve)
        return buildInfo(line, key, item, colon + 1, colon, vs, ve, comment, current, documentPath)
    }

    /** 「待填入」 info for `@memory NAME: TYPE` unit memory definition lines. */
    private fun memoryDefineInfo(line: String): RwFieldInfo {
        val def = RwMemory.parseDefineLine(line) ?: return RwFieldInfo(
            key = "@memory", keyTrans = "内存定义", typeRaw = "memory", typeLabel = "内存类型",
            hint = "内存定义格式：@memory 变量名: 类型；类型：${RwMemory.TYPES_HINT}",
            options = emptyList(), valueStart = line.length, valueEnd = line.length,
            keyEnd = line.length, colonIndex = -1, commentStart = -1, currentValue = "", known = true,
        )
        val first = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        val hasSep = def.separatorIndex >= 0
        val keyEnd = if (hasSep) def.separatorIndex else def.nameEnd.coerceAtLeast(first + 7)
        val vs = if (hasSep) def.typeStart.coerceAtLeast(0) else line.length
        val ve = if (hasSep) def.typeEnd.coerceAtLeast(vs) else line.length
        val current = if (hasSep && vs <= ve) line.substring(vs, ve) else ""
        val options = if (hasSep) {
            RwMemory.TYPES.map { RwFillOption(it, RwMemory.typeLabel(it)) }
        } else {
            emptyList()
        }
        val hint = when {
            !hasSep -> "内存定义格式：@memory 变量名: 类型（如 @memory nukeReady: boolean）；类型：${RwMemory.TYPES_HINT}"
            def.name.isEmpty() -> "先填写变量名：@memory 变量名: 类型；类型：${RwMemory.TYPES_HINT}"
            else -> "@memory ${def.name}: 选择内存类型（${RwMemory.TYPES_HINT}）"
        }
        return RwFieldInfo(
            key = if (def.name.isNotEmpty()) "@memory ${def.name}" else "@memory",
            keyTrans = "内存定义",
            typeRaw = "memory",
            typeLabel = "内存类型",
            hint = hint,
            options = options,
            valueStart = vs,
            valueEnd = ve,
            keyEnd = keyEnd.coerceAtLeast(first + 1),
            colonIndex = if (hasSep) def.separatorIndex else -1,
            commentStart = def.commentStart,
            currentValue = current,
            known = true,
        )
    }

    /** Returns (valueStart, valueEnd, commentStart); valueStart==valueEnd when empty. */
    private fun valueRange(line: String, colon: Int, lineLimit: Int): Triple<Int, Int, Int> {
        var vs = colon + 1
        while (vs < lineLimit && line[vs].isWhitespace()) vs++
        var comment = -1
        if (vs >= lineLimit) {
            val h = line.indexOf('#', colon + 1).let { if (it >= 0) it else -1 }
            return Triple(vs, vs, h)
        }
        if (line[vs] == '#') {
            val tail = line.substring(vs, lineLimit)
            val cm = COLOR_TOKEN_RE.find(tail)
            if (cm != null) {
                val tokenEnd = vs + cm.value.length
                val nextHash = line.indexOf('#', tokenEnd)
                comment = if (nextHash >= 0) nextHash else -1
            } else {
                comment = vs
            }
        } else {
            val hash = line.indexOf('#', vs)
            comment = if (hash >= 0) hash else -1
        }
        val limit = if (comment >= 0) comment else lineLimit
        var ve = limit
        while (ve > vs && line[ve - 1].isWhitespace()) ve--
        return Triple(vs, ve, comment)
    }

    private fun buildInfo(
        line: String,
        key: String,
        item: RwItem?,
        keyEnd: Int,
        colon: Int,
        valueStart: Int,
        valueEnd: Int,
        commentStart: Int,
        currentValue: String,
        documentPath: String?,
    ): RwFieldInfo {
        if (item == null) {
            return RwFieldInfo(
                key = key,
                keyTrans = "",
                typeRaw = "",
                typeLabel = "未登记字段",
                hint = "代码表中未找到该字段，可自由填写",
                options = emptyList(),
                valueStart = valueStart,
                valueEnd = valueEnd,
                keyEnd = keyEnd,
                colonIndex = colon,
                commentStart = commentStart,
                currentValue = currentValue,
                known = false,
            )
        }
        val typeRaw = item.type.trim()
        val type = typeRaw.lowercase(Locale.ROOT)
        val (typeLabel, hint, options) = descriptionsFor(key, type, typeRaw, item, documentPath)
        return RwFieldInfo(
            key = key,
            keyTrans = item.trans,
            typeRaw = typeRaw,
            typeLabel = typeLabel,
            hint = hint,
            options = options,
            valueStart = valueStart,
            valueEnd = valueEnd,
            keyEnd = keyEnd,
            colonIndex = colon,
            commentStart = commentStart,
            currentValue = currentValue,
            known = true,
        )
    }

    private fun descriptionsFor(
        key: String,
        type: String,
        typeRaw: String,
        item: RwItem,
        documentPath: String?,
    ): Triple<String, String, List<RwFillOption>> {
        fun opts(vararg values: String): List<RwFillOption> = values.map { RwFillOption(it) }

        return when {
            type == "unit name" || type == "unit name(s)" || type == "unit name/unit ref" ->
                unitInfo(type, typeRaw, documentPath)
            type == "boolean" -> Triple(
                "布尔值",
                "允许填写：true（真）或 false（假）",
                listOf(RwFillOption("true", "真"), RwFillOption("false", "假")),
            )
            type == "boolean/enum" -> {
                val list = ArrayList<RwFillOption>()
                list.add(RwFillOption("true", "真"))
                list.add(RwFillOption("false", "假"))
                for (o in enumOptions(item.desc)) {
                    if (list.none { it.value.equals(o, true) }) list.add(RwFillOption(o))
                }
                Triple("布尔值 / 枚举", "允许填写 true / false 或代码表中的枚举值", list)
            }
            type == "enum" -> {
                val list = enumOptions(item.desc).map { RwFillOption(it) }
                Triple(
                    "枚举",
                    if (list.isEmpty()) "按代码表说明填写枚举值"
                    else "允许填写以下枚举值之一（${list.size} 项）",
                    list,
                )
            }
            type == "enum(s)" -> {
                val list = enumOptions(item.desc).map { RwFillOption(it) }
                Triple(
                    "枚举列表",
                    if (list.isEmpty()) "按代码表说明填写枚举值（多个可用逗号分隔）"
                    else "允许填写以下枚举值，多个可用逗号 / 空格分隔",
                    list,
                )
            }
            type == "integer/enum" -> {
                val list = enumOptions(item.desc).map { RwFillOption(it) }
                Triple(
                    "整数 / 枚举",
                    if (list.isEmpty()) "填写整数或代码表中的名称" else "填写整数，或选择下列名称",
                    list,
                )
            }
            type == "integer" || type == "integers" -> integerInfo(key, item)
            type == "float" -> {
                val dflt = defaultNumber(item.desc)
                val list = ArrayList<RwFillOption>()
                if (dflt != null) list.add(RwFillOption(dflt, "默认值"))
                for (v in listOf("0", "0.5", "1")) {
                    if (list.none { it.value == v }) list.add(RwFillOption(v))
                }
                val hint = if (dflt != null) "数值（可带小数，默认 $dflt）" else "数值（可带小数，如 0.5）"
                Triple("数值", hint, list)
            }
            type == "time" -> {
                val list = listOf(
                    RwFillOption("0", "0 秒"),
                    RwFillOption("0s", "0 秒（带 s）"),
                    RwFillOption("0.5", "0.5 秒"),
                    RwFillOption("1", "1 秒"),
                    RwFillOption("1s", "1 秒（带 s）"),
                )
                Triple("时间（秒）", "允许填写秒数，可带 s 后缀（如 0s / 1.5）；0s 允许", list)
            }
            type == "color" -> Triple(
                "颜色",
                "十六进制 #AARRGGBB（或 #RRGGBB）",
                listOf(
                    RwFillOption("#FFFFFFFF", "不透明白"),
                    RwFillOption("#FF000000", "不透明黑"),
                    RwFillOption("#00000000", "全透明"),
                ),
            )
            type == "price(s)" -> Triple(
                "价格 / 资源",
                "填写数值，或 资源=数值（如 credits=100）",
                opts("0", "100"),
            )
            type.startsWith("logic") -> Triple(
                "逻辑表达式",
                "可填写 true / false、if / and / or / not、比较运算或 \$变量",
                listOf(RwFillOption("true", "真"), RwFillOption("false", "假")),
            )
            type == "memories" -> {
                val snippets = listOf(
                    RwFillOption("boolean name", "布尔"),
                    RwFillOption("float name", "数值(float)"),
                    RwFillOption("number name", "数值(number)"),
                    RwFillOption("unit name", "单位"),
                    RwFillOption("string name", "文本"),
                    RwFillOption("boolean[] name", "布尔数组"),
                    RwFillOption("float[] name", "数值数组"),
                    RwFillOption("unit[] name", "单位数组"),
                )
                Triple(
                    "内存定义列表",
                    "格式：类型 变量名，多个用逗号分隔（如 boolean nukeReady, float experience）；" +
                        "类型：${RwMemory.TYPES_HINT}；点击芯片填入模板后把 name 改成变量名",
                    snippets,
                )
            }
            type == "memory setting(s)" -> Triple(
                "内存赋值",
                "格式：内存名=值，多个用逗号分隔；数组：内存名[下标]=值（如 numArray[0]=2）；" +
                    "内存需先用 @memory 或 defineUnitMemory 定义",
                emptyList(),
            )
            type == "array memory name(s)" -> Triple(
                "数组内存名",
                "填写数组内存变量名，多个用逗号分隔（如 numArray, targets）",
                emptyList(),
            )
            type == "memory" -> Triple(
                "内存定义",
                "@memory 格式：@memory 变量名: 类型（如 @memory nukeReady: boolean）；类型：${RwMemory.TYPES_HINT}",
                emptyList(),
            )
            type == "string" || type == "string(s)" -> Triple(
                "文本",
                "自由填写文本" + if (type == "string(s)") "（多个可用逗号分隔）" else "",
                emptyList(),
            )
            type == "file" || type == "file(s)" -> Triple(
                "文件路径",
                "填写文件路径（如 ROOT:effects/xxx.template 或相对路径）",
                emptyList(),
            )
            type == "特殊值" || type == "special" -> {
                val list = RwCompletion.allItems()
                    .filter { it.kind == "v" }
                    .map { RwFillOption(it.code) }
                Triple("特殊值", "允许填写以下特殊值之一", list)
            }
            type.contains("string") -> Triple("文本", "自由填写文本", emptyList())
            type.contains("code name") || type.contains("unit") || type.contains("name") ||
                type.contains("ref") || type.contains("turret") || type.contains("action") ||
                type.contains("animation") || type.contains("resource") || type.contains("effect") -> Triple(
                "名称 / 引用",
                "填写${typeRaw.ifEmpty { "名称" }}，可引用同文件或模板中的定义",
                if (RwCompletion.allItems().any { it.kind == "v" && it.code == "IGNORE" }) {
                    listOf(RwFillOption("IGNORE", "忽略"))
                } else {
                    emptyList()
                },
            )
            type.isEmpty() -> Triple("未指定", "填写值", emptyList())
            else -> Triple(typeRaw.ifEmpty { "值" }, "按代码表类型填写：$typeRaw", emptyList())
        }
    }

    /**
     * Unit-type fields: keep IGNORE plus 原版单位 (game vanilla units) and
     * 模组单位 (all units indexed from the current mod folder), grouped for the
     * picker's expandable group rows.
     */
    private fun unitInfo(
        type: String,
        typeRaw: String,
        documentPath: String?,
    ): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        val seen = HashSet<String>()
        fun add(value: String, label: String, group: String) {
            if (value.isBlank()) return
            val key = value.lowercase(Locale.ROOT)
            if (!seen.add(key)) return
            list.add(RwFillOption(value, label, group))
        }
        val groups = RwUnitCatalog.unitGroups(documentPath)
        for (g in groups) {
            for (u in g.units) add(u, "", g.label)
        }
        add("IGNORE", "忽略", "特殊")
        val multiple = typeRaw.contains("(s)")
        val hint = when {
            groups.isEmpty() -> "填写单位类型 name（原版 / 模组单位列表尚未索引）"
            multiple -> "填写单位类型 name（原版单位 / 当前模组单位）；多个可用逗号分隔"
            else -> "填写单位类型 name；可展开原版单位 / 当前模组单位选择"
        }
        return Triple("单位类型", hint, list)
    }

    private val ROOT_LINK_RE = Regex("(?i)(?<![A-Za-z0-9_])ROOT:([^\\s,;\"'<>|\\]\\)}]+)")

    /**
     * Raw path token to resolve for the 「跳转」 action on the current line:
     * the `ROOT:…` link under the cursor (or on the line), else the current
     * value token for a `file` / `file(s)` field (the comma-separated token
     * under the cursor, or the first one).
     */
    fun jumpCandidate(line: String, cursorCol: Int, info: RwFieldInfo?): String? {
        val cursor = cursorCol.coerceIn(0, line.length)
        val links = ROOT_LINK_RE.findAll(line).toList()
        links.firstOrNull { cursor >= it.range.first && cursor <= it.range.last + 1 }?.let { return it.value }
        if (info != null) {
            val t = info.typeRaw.lowercase(Locale.ROOT)
            if (t == "file" || t == "file(s)") {
                val vs = info.valueStart.coerceIn(0, line.length)
                val ve = info.valueEnd.coerceIn(vs, line.length)
                if (ve > vs) {
                    val tokens = ArrayList<Pair<Int, Int>>()
                    var i = vs
                    while (i < ve) {
                        while (i < ve && (line[i].isWhitespace() || line[i] == ',' || line[i] == '，')) i++
                        val s = i
                        while (i < ve && !(line[i].isWhitespace() || line[i] == ',' || line[i] == '，')) i++
                        if (i > s) tokens.add(Pair(s, i))
                    }
                    val pick = tokens.firstOrNull { cursor in it.first..it.second }
                        ?: tokens.firstOrNull { it.first >= cursor }
                        ?: tokens.lastOrNull()
                    if (pick != null) {
                        val raw = line.substring(pick.first, pick.second).trim().trim('"', '\'')
                        if (raw.isNotEmpty() && !raw.equals("NONE", true) && !raw.equals("IGNORE", true)) return raw
                    }
                }
            }
        }
        links.firstOrNull()?.let { return it.value }
        return null
    }

    private fun integerInfo(key: String, item: RwItem): Triple<String, String, List<RwFillOption>> {
        if (key.equals("techLevel", ignoreCase = true)) {
            return Triple(
                "整数（科技等级）",
                "科技等级 1–3（1 级绿色，2/3 级黄色）",
                listOf("1", "2", "3").map { RwFillOption(it) },
            )
        }
        if (key.equals("strictLevel", ignoreCase = true)) {
            return Triple(
                "整数（严格级别）",
                "0 忽略重复代码检查，1 同节重复代码报错",
                listOf(RwFillOption("0", "忽略重复"), RwFillOption("1", "严格查重")),
            )
        }
        val dflt = defaultNumber(item.desc)
        val list = ArrayList<RwFillOption>()
        if (dflt != null) list.add(RwFillOption(dflt, "默认值"))
        for (v in listOf("0", "1")) {
            if (list.none { it.value == v }) list.add(RwFillOption(v))
        }
        val hint = if (dflt != null) "整数（默认 $dflt）" else "整数（如 0 / 1 / 100）"
        return Triple("整数", hint, list)
    }

    private fun defaultNumber(desc: String): String? {
        val m = DEFAULT_NUMBER_RE.find(desc) ?: return null
        return m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    /** Extract enum option tokens from the code table description. */
    fun enumOptions(desc: String): List<String> {
        val cleaned = CJK_PAREN_RE.replace(desc, " ")
        val out = ArrayList<String>()
        for (run in ENUM_RUN_RE.findAll(cleaned)) {
            for (tok in run.value.split(ENUM_SPLIT_RE)) {
                val t = tok.trim().trimEnd('.', ';', '。', '；')
                if (t.isEmpty()) continue
                if (out.none { it.equals(t, ignoreCase = true) }) out.add(t)
            }
        }
        if (out.isNotEmpty()) return out
        // Fallback: ASCII tokens in the description when no explicit list was found.
        val fallback = ArrayList<String>()
        val noise = setOf(
            "options", "option", "default", "defaults", "true", "false", "or", "and", "the", "to",
            "of", "in", "when", "can", "be", "is", "if", "at", "for", "with", "from", "this",
            "that", "only", "use", "add", "set", "not", "null", "res", "png", "mod",
        )
        for (m in ASCII_WORD_RE.findAll(cleaned)) {
            val t = m.value
            if (t.lowercase(Locale.ROOT) in noise) continue
            if (t.length < 2) continue
            if (fallback.none { it.equals(t, ignoreCase = true) }) fallback.add(t)
        }
        return fallback
    }

    /**
     * Return the line with its value replaced by [value], plus the caret column
     * (relative to line start) right after the inserted value. For a bare key
     * without a colon this inserts `: value`.
     */
    fun fillLine(line: String, info: RwFieldInfo, value: String): Pair<String, Int> {
        if (info.colonIndex < 0) {
            val before = line.substring(0, info.keyEnd)
            val tail = line.substring(info.keyEnd)
            val prefix = "$before: "
            val newLine = if (tail.isBlank()) "$prefix$value" else "$prefix$value$tail"
            return Pair(newLine, prefix.length + value.length)
        }
        val sb = StringBuilder()
        sb.append(line, 0, info.valueStart)
        val emptyValue = info.valueStart == info.valueEnd
        if (emptyValue && info.valueStart == info.colonIndex + 1) sb.append(' ')
        sb.append(value)
        val cursorCol = sb.length
        val rest = line.substring(info.valueEnd)
        if (rest.isNotEmpty()) {
            if (!rest[0].isWhitespace() && sb.isNotEmpty() && !sb[sb.length - 1].isWhitespace()) sb.append(' ')
            sb.append(rest)
        }
        return Pair(sb.toString(), cursorCol)
    }
}
