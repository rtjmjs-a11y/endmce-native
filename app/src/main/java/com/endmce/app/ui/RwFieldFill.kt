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
 * (current code content + 「待填入」 allowed values from the RW code table,
 * the restored 1.15 source field specs and the current INI document).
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
    /** Semantic kind from [RwFieldSpecs] (or a legacy fallback), e.g. `bool`, `time`, `section_ref`. */
    val kind: String = "",
)

/**
 * Data-only helper behind the editor's 「待填入」 suggestions.
 *
 * Section-aware: resolves the key through `RwFieldSpecs` (derived from the
 * restored RW 1.15 source) and offers values for the exact source parser:
 * strict booleans, time/rate, static float/int, Android colors, exact enum
 * constants, logic expressions with `memory.变量`, prefix references indexed
 * from the current file's sections, and current-INI sections/variables
 * (`@copyFromSection`, `setUnitMemory`/`updateUnitMemory`, `shrinkArrays`,
 * turret/projectile/effect/action/animation/resource references, …).
 */
object RwFieldFill {
    private val COMMENT_START_RE = Regex("^[#;]|^//")
    private val COLOR_TOKEN_RE = Regex("^#[0-9a-fA-F]{3,8}(?=\\s|$|[#])")
    private val CJK_PAREN_RE = Regex("[（(][^()（）]*[\\u3400-\\u9fff][^()（）]*[)）]")
    private val ENUM_RUN_RE = Regex(
        "(?<![A-Za-z0-9_])[A-Za-z_][A-Za-z0-9_-]*(?:\\s*[,，/|、]\\s*[A-Za-z_][A-Za-z0-9_-]*)+"
    )
    private val ENUM_SPLIT_RE = Regex("\\s*[,，/|、]\\s*")
    private val DEFAULT_NUMBER_RE = Regex("默认(?:值)?(?:为|是)?\\s*[:：]?\\s*([+-]?\\d+(?:\\.\\d+)?)")
    private val SPECIAL_AT_KEYS = setOf("@copyfromsection", "@copyfrom_skipthissection")

    /**
     * Analyze the line under the cursor. Returns null for blank/comment/section
     * lines and for lines without any key-like content.
     *
     * @param section bracket-less section name active at this line (e.g. `core`,
     *   `action_build`, `turret_1`); null falls back to global lookup.
     * @param doc current document index (sections/memories/unit name) used to
     *   index same-file references and variables.
     */
    fun analyzeLine(
        line: String,
        cursorCol: Int,
        documentPath: String? = null,
        section: String? = null,
        doc: RwDocIndex? = null,
    ): RwFieldInfo? {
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
            // is already an exact code-table / source-spec key.
            var ke = first
            while (ke < line.length && !line[ke].isWhitespace() && line[ke] != '#') ke++
            val key = line.substring(first, ke).trim()
            if (key.isEmpty() || !isKeyToken(key)) return null
            val item = RwCompletion.lookupKey(key, section)
            val spec = RwFieldSpecs.lookup(section, key) ?: resolveLegacySpec(key, section)
            if (item == null && spec == null) return null
            val comment = if (firstHash >= 0) firstHash else -1
            return buildInfo(line, key, item, spec, ke, -1, ke, ke, comment, "", documentPath, section, doc)
        }

        val key = line.substring(first, colon).trim()
        if (key.isEmpty() || key.any { it.isWhitespace() } || !isKeyToken(key)) return null
        val item = RwCompletion.lookupKey(key, section)
        val spec = RwFieldSpecs.lookup(section, key) ?: resolveLegacySpec(key, section)
        val (vs, ve, comment) = valueRange(line, colon, line.length)
        val current = line.substring(vs, ve)
        return buildInfo(line, key, item, spec, colon + 1, colon, vs, ve, comment, current, documentPath, section, doc)
    }

    private fun isKeyToken(key: String): Boolean {
        if (key.startsWith("@")) return key.lowercase(Locale.ROOT) in SPECIAL_AT_KEYS
        return key.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }

    /** Legacy inline section keys (`action_1_price`, `animation_idle_speed`, …). */
    private fun resolveLegacySpec(key: String, section: String?): RwSpec? {
        val sec = section?.lowercase(Locale.ROOT) ?: return null
        val legacyAction = Regex("^action_\\d+_(.+)$", RegexOption.IGNORE_CASE).matchEntire(key)
        val legacyCanBuild = Regex("^canBuild_\\d+_(.+)$", RegexOption.IGNORE_CASE).matchEntire(key)
        if (sec == "core") {
            if (legacyAction != null) return RwFieldSpecs.lookup("action_1", legacyAction.groupValues[1])
            if (legacyCanBuild != null) return RwFieldSpecs.lookup("canBuild_1", legacyCanBuild.groupValues[1])
        }
        if (sec == "graphics" && key.startsWith("animation_", ignoreCase = true)) {
            val body = key.substring("animation_".length)
            var idx = body.indexOf('_')
            while (idx >= 0) {
                val sub = body.substring(idx + 1)
                if (sub.isNotEmpty()) {
                    RwFieldSpecs.lookup("animation_1", sub)?.let { return it }
                }
                idx = body.indexOf('_', idx + 1)
            }
        }
        return null
    }

    /** 「待填入」 info for `@memory NAME: TYPE` unit memory definition lines. */
    private fun memoryDefineInfo(line: String): RwFieldInfo {
        val def = RwMemory.parseDefineLine(line) ?: return RwFieldInfo(
            key = "@memory", keyTrans = "内存定义", typeRaw = "memory", typeLabel = "内存类型",
            hint = "内存定义格式：@memory 变量名: 类型；类型：${RwMemory.TYPES_HINT}",
            options = emptyList(), valueStart = line.length, valueEnd = line.length,
            keyEnd = line.length, colonIndex = -1, commentStart = -1, currentValue = "", known = true,
            kind = "memory",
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
            kind = "memory",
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
        spec: RwSpec?,
        keyEnd: Int,
        colon: Int,
        valueStart: Int,
        valueEnd: Int,
        commentStart: Int,
        currentValue: String,
        documentPath: String?,
        section: String?,
        doc: RwDocIndex?,
    ): RwFieldInfo {
        if (item == null && spec == null) {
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
                kind = "",
            )
        }
        val typeRaw = item?.type?.trim().orEmpty().ifEmpty { spec?.kind.orEmpty() }
        val type = typeRaw.lowercase(Locale.ROOT)
        val kind = if (RwRegenCalc.fieldFor(section, key) != null) "regen"
        else spec?.kind?.takeIf { it.isNotEmpty() } ?: kindFromType(type, key)
        val (typeLabel, hint, options) = descriptionsFor(
            key, kind, typeRaw, item, spec, section, doc, documentPath,
        )
        return RwFieldInfo(
            key = key,
            keyTrans = item?.trans.orEmpty(),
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
            kind = kind,
        )
    }

    fun kindFromType(type: String, key: String = ""): String {
        val t = type.trim().lowercase(Locale.ROOT)
        return when {
            t.isEmpty() || t == "string" -> "string"
            t.startsWith("logic") -> when {
                t.contains("number") || t.contains("float") -> "logic_number"
                t.contains("unit") -> "logic_unit"
                t.contains("string") -> "logic_string"
                else -> "logic_bool"
            }
            t == "boolean" -> "bool"
            t == "boolean/enum" -> "bool_enum"
            t == "integer/enum" -> "int_enum"
            t == "integer" -> "int"
            t == "integers" || t == "integer(s)" -> "int_list"
            t == "float" || t == "double" -> "float"
            t == "time" -> "time"
            t == "rate" -> "rate"
            t == "enum" -> "enum"
            t == "enum(s)" -> "enum_list"
            t == "enum setting(s)" -> "enum_setting"
            t == "color" -> "color"
            t == "price(s)" || t == "price" -> "price_list"
            t == "memories" -> "memories"
            t == "memory" -> "memory"
            t == "memory setting(s)" -> "memory_set"
            t == "array memory name(s)" -> "memory_array_names"
            t == "tags" -> "tags"
            t == "file" -> "file"
            t == "file(s)" -> "file_list"
            t == "file/enum" -> "file_enum"
            t == "unit name" || t == "unit" || t == "unit ref" || t == "unit name/unit ref" ||
                t == "unit / marker" || t == "marker" -> "unit_ref"
            t == "unit name(s)" || t == "unit(s)" -> "unit_ref_list"
            t == "special" || t == "特殊值" || t == "特殊键" -> "special"
            t == "(global) resource code name setting(s)" -> "resource_setting"
            t == "boolean/effect(s) code name" -> "bool_effect"
            t == "boolean/(global) resource(s) code name" -> "bool_resource"
            t == "turret code name" -> "turret_ref"
            t == "projectile code name" -> "projectile_ref"
            t == "projectile(s) code name" -> "projectile_ref_list"
            t == "effect code name" -> "effect_ref"
            t == "effect(s) code name" -> "effect_ref_list"
            t == "action(s) code name" || t == "(hidden) action(s) code name" -> "action_ref_list"
            t == "animation code name" -> "animation_ref"
            t == "animation(s) code name" -> "animation_ref_list"
            t == "resource code name" -> "resource_ref"
            t == "resource(s) code name" -> "resource_ref_list"
            t == "(global) resource code name" -> "resource_ref"
            t == "(global) resource(s) code name" -> "resource_ref_list"
            t == "attachment code name" -> "attachment_ref"
            t == "attachment(s) code name" -> "attachment_ref_list"
            t == "decal code name" -> "decal_ref"
            t == "placementRule code name" -> "placement_rule_ref"
            t == "string(s)" || t == "strings(s)" || t == "list" || t == "resources" ||
                t == "location" || t == "eventdata" -> "string_list"
            t == "function" || t == "functiom" || t == "connect" -> "logic_generic"
            t.contains("code name") || t.contains("ref") || t.contains("turret") ||
                t.contains("action") || t.contains("animation") || t.contains("resource") ||
                t.contains("effect") || t.contains("name") -> "string_list"
            else -> t
        }
    }

    private fun descriptionsFor(
        key: String,
        kind: String,
        typeRaw: String,
        item: RwItem?,
        spec: RwSpec?,
        section: String?,
        doc: RwDocIndex?,
        documentPath: String?,
    ): Triple<String, String, List<RwFillOption>> {
        val desc = item?.desc.orEmpty()
        val default = spec?.default.orEmpty()
        fun opts(vararg values: String): List<RwFillOption> = values.map { RwFillOption(it) }
        fun withDefault(list: ArrayList<RwFillOption>, value: String) {
            if (value.isBlank()) return
            if (list.none { it.value.equals(value, true) }) list.add(0, RwFillOption(value, "默认值"))
        }
        fun enumValues(): List<String> {
            val arg = spec?.arg.orEmpty()
            if (arg.isNotBlank()) return arg.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            return enumOptions(desc)
        }

        return when (kind) {
            "bool", "bool_flag" -> Triple(
                "布尔值",
                "允许填写 true（真）/ false（假），也可用 1 / 0；不再接受 if 条件（那是 LogicBoolean 字段）",
                listOf(RwFillOption("true", "真"), RwFillOption("false", "假")),
            )
            "bool_enum" -> {
                val list = ArrayList<RwFillOption>()
                list.add(RwFillOption("true", "真"))
                list.add(RwFillOption("false", "假"))
                for (o in enumOptions(desc)) {
                    if (list.none { it.value.equals(o, true) }) list.add(RwFillOption(o))
                }
                Triple("布尔值 / 枚举", "允许填写 true / false / 1 / 0 或代码表中的枚举值", list)
            }
            "enum" -> {
                val values = enumValues()
                val list = values.map { RwFillOption(it) }
                val hint = when {
                    values.isEmpty() -> "按代码表说明填写枚举值（区分大小写无关，仅允许枚举常量名）"
                    else -> "允许填写以下枚举值之一（${values.size} 项）：${values.joinToString(" / ")}"
                }
                Triple("枚举", hint, list)
            }
            "enum_list" -> {
                val values = enumValues()
                val list = values.map { RwFillOption(it) }
                val hint = when {
                    values.isEmpty() -> "按代码表说明填写枚举值（多个可用逗号分隔）"
                    else -> "允许填写以下枚举值，多个用逗号分隔：${values.joinToString(" / ")}"
                }
                Triple("枚举列表", hint, list)
            }
            "enum_setting" -> Triple(
                "枚举 / 资源设置",
                "格式：名称=值 或 名称:值；多个用逗号分隔（如 hp=5, ammo=10）",
                emptyList(),
            )
            "int_enum" -> {
                val list = enumOptions(desc).map { RwFillOption(it) }
                Triple(
                    "整数 / 枚举",
                    if (list.isEmpty()) "填写整数或代码表中的名称" else "填写整数，或选择下列枚举值（${list.joinToString(" / ") { it.value }}）",
                    list,
                )
            }
            "int" -> integerInfo(key, item, spec)
            "int_list" -> Triple(
                "整数列表",
                "填写整数列表，多个用逗号分隔（如 1,2,3）" + if (default.isNotEmpty()) "（源默认 $default）" else "",
                emptyList(),
            )
            "regen" -> {
                val rf = RwRegenCalc.fieldByKey(key)
                val title = rf?.title ?: "恢复速度"
                val dflt = default.ifEmpty { defaultNumber(desc).orEmpty() }
                val list = ArrayList<RwFillOption>()
                if (dflt.isNotEmpty()) {
                    val dv = RwRegenCalc.parseNumber(dflt)
                    val dfltLabel = if (dv != null) {
                        "默认 · 每秒 ${RwRegenCalc.fmt(RwRegenCalc.iniToPerSecond(dv))}"
                    } else {
                        "默认值"
                    }
                    list.add(RwFillOption(dflt, dfltLabel))
                }
                for (v in listOf("0", "0.5", "1")) {
                    if (list.none { it.value == v }) list.add(RwFillOption(v))
                }
                for ((perSec, label) in RwRegenCalc.perSecondPresets()) {
                    val v = RwRegenCalc.fmt(RwRegenCalc.perSecondToIni(perSec))
                    if (list.none { it.value == v }) list.add(RwFillOption(v, label, "每秒换算"))
                }
                val hint = buildString {
                    append("$title：源码按游戏帧累加（60 帧/秒）——每秒恢复 = INI × 60，INI = 每秒恢复 ÷ 60")
                    if (dflt.isNotEmpty()) {
                        append("；默认 $dflt")
                        RwRegenCalc.parseNumber(dflt)?.let {
                            append("（每秒 ${RwRegenCalc.fmt(RwRegenCalc.iniToPerSecond(it))}）")
                        }
                    }
                    append("。点「换算」打开计算器")
                }
                Triple("恢复速度", hint, list)
            }
            "float" -> {
                val dflt = default.ifEmpty { defaultNumber(desc).orEmpty() }
                val list = ArrayList<RwFillOption>()
                withDefault(list, dflt)
                for (v in listOf("0", "0.5", "1")) {
                    if (list.none { it.value == v }) list.add(RwFillOption(v))
                }
                val hint = buildString {
                    append("静态数值（可带小数，如 0.5；按源码 Float.parseFloat 解析，不支持 s/ms 后缀）")
                    if (dflt.isNotEmpty()) append("，默认 $dflt")
                }
                Triple("数值", hint, list)
            }
            "time" -> {
                val list = ArrayList<RwFillOption>()
                withDefault(list, default)
                for (v in listOf("0", "0s", "0.5", "1", "1s")) {
                    if (list.none { it.value == v }) list.add(RwFillOption(v))
                }
                val hint = buildString {
                    append("时间（秒）：数值或带小写 s 后缀（如 0s / 1.5 / 5s）；源码不支持 ms 后缀")
                    if (default.isNotEmpty()) append("，默认 $default")
                }
                Triple("时间（秒）", hint, list)
            }
            "rate" -> {
                val list = ArrayList<RwFillOption>()
                withDefault(list, default)
                for (v in listOf("1", "0.5", "0.1", "1s")) {
                    if (list.none { it.value == v }) list.add(RwFillOption(v))
                }
                val hint = buildString {
                    append("速率：数值或带小写 s 的秒数换算（如 1 / 0.5s）；源码不支持 ms 后缀")
                    if (default.isNotEmpty()) append("，默认 $default")
                }
                Triple("速率", hint, list)
            }
            "color" -> Triple(
                "颜色",
                "十六进制 #RRGGBB 或 #AARRGGBB（Android Color.parseColor），或颜色名 white / black / red …",
                listOf(
                    RwFillOption("#FFFFFFFF", "不透明白"),
                    RwFillOption("#FF000000", "不透明黑"),
                    RwFillOption("#80FFFFFF", "半透明白"),
                    RwFillOption("#00000000", "全透明"),
                    RwFillOption("white", "白"),
                    RwFillOption("black", "黑"),
                    RwFillOption("red", "红"),
                ),
            )
            "price_list" -> priceInfo(doc)
            "resource_setting" -> resourceSettingInfo(doc)
            "unit_ref", "unit_ref_list" -> unitInfo(kind == "unit_ref_list", typeRaw, documentPath, doc)
            "logic_bool" -> {
                val list = ArrayList<RwFillOption>()
                list.add(RwFillOption("true", "真"))
                list.add(RwFillOption("false", "假"))
                addMemoryOptions(list, doc, setOf("bool", "boolArray"), "memory.")
                val n = doc?.memories?.size ?: 0
                Triple(
                    "逻辑表达式",
                    "可填写 true / false、if / and / or / not、比较与函数调用；" +
                        "引用当前文件内存变量写作 memory.变量名（已定义 $n 个）",
                    list,
                )
            }
            "logic_number" -> {
                val list = ArrayList<RwFillOption>()
                for (v in listOf("0", "1")) list.add(RwFillOption(v))
                addMemoryOptions(list, doc, setOf("number", "numberArray"), "memory.")
                val n = doc?.memories?.size ?: 0
                Triple(
                    "逻辑数值表达式",
                    "可填写数值、self.hp 等函数/属性表达式或 memory.变量名（当前文件已定义 $n 个内存变量）",
                    list,
                )
            }
            "logic_unit" -> {
                val list = ArrayList<RwFillOption>()
                list.add(RwFillOption("null", "空单位"))
                addMemoryOptions(list, doc, setOf("unit", "unitArray"), "memory.")
                Triple(
                    "逻辑单位表达式",
                    "可填写单位引用、null、self / parent 等表达式或 memory.变量名",
                    list,
                )
            }
            "logic_string" -> Triple(
                "逻辑文本表达式",
                "可填写文本或 logic string 表达式（如 self.name）",
                emptyList(),
            )
            "logic_generic", "logic_function" -> Triple(
                "逻辑表达式",
                "可填写 true / false、if / and / or / not、比较运算、函数或 memory.变量名",
                listOf(RwFillOption("true", "真"), RwFillOption("false", "假")),
            )
            "memories" -> {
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
            "memory_set" -> memorySetInfo(key, doc)
            "memory_kv" -> memoryKvInfo(doc)
            "memory_array_names" -> memoryArrayNamesInfo(doc)
            "memory" -> Triple(
                "内存定义",
                "@memory 格式：@memory 变量名: 类型（如 @memory nukeReady: boolean）；类型：${RwMemory.TYPES_HINT}",
                emptyList(),
            )
            "section_ref" -> copyFromSectionInfo(section, doc)
            "copy_file" -> Triple(
                "复制文件路径",
                "[core] copyFrom：复制基础 INI 文件（相对路径 / CORE: / ROOT:，禁止 ..，最多 10 层）",
                listOf(
                    RwFillOption("ROOT:common.ini", "模组根 common.ini"),
                    RwFillOption("CORE:common.ini", "游戏核心 common.ini"),
                    RwFillOption("all-units.template", "同目录模板"),
                ),
            )
            "turret_copy_ref" -> turretRefInfo(section, doc, copyFrom = true)
            "turret_ref" -> turretRefInfo(section, doc, copyFrom = false)
            "projectile_ref", "projectile_ref_list" -> prefixRefInfo(doc, listOf("projectile_"), "抛射物引用", kind == "projectile_ref_list", addDefaultOne = true)
            "effect_ref", "effect_ref_list" -> prefixRefInfo(doc, listOf("effect_"), "特效引用", kind == "effect_ref_list", addNone = true)
            "action_ref", "action_ref_list" -> prefixRefInfo(doc, listOf("action_", "hiddenAction_"), "动作引用", true, groupLabel = "当前文件")
            "animation_ref", "animation_ref_list" -> prefixRefInfo(doc, listOf("animation_"), "动画引用", kind == "animation_ref_list")
            "resource_ref", "resource_ref_list" -> prefixRefInfo(doc, listOf("resource_", "global_resource_"), "资源引用", kind == "resource_ref_list")
            "attachment_ref", "attachment_ref_list" -> prefixRefInfo(doc, listOf("attachment_"), "附着物引用", kind == "attachment_ref_list")
            "decal_ref" -> prefixRefInfo(doc, listOf("decal_"), "贴花引用", false)
            "placement_rule_ref" -> prefixRefInfo(doc, listOf("placementRule_"), "放置规则引用", false)
            "leg_arm_copy_index" -> legArmCopyInfo(section, doc)
            "bool_effect" -> {
                val list = ArrayList<RwFillOption>()
                list.add(RwFillOption("true", "真"))
                list.add(RwFillOption("false", "假"))
                for (p in doc?.sectionsWithPrefixes(listOf("effect_")).orEmpty()) {
                    if (list.none { it.value.equals(p.second, true) }) {
                        list.add(RwFillOption(p.second, p.first, "当前文件特效"))
                    }
                }
                Triple("布尔值 / 特效引用", "填写 true / false 或当前文件的 effect_* 节名后缀", list)
            }
            "bool_resource" -> {
                val list = ArrayList<RwFillOption>()
                list.add(RwFillOption("true", "真"))
                list.add(RwFillOption("false", "假"))
                for (p in doc?.sectionsWithPrefixes(listOf("resource_", "global_resource_")).orEmpty()) {
                    if (list.none { it.value.equals(p.second, true) }) {
                        list.add(RwFillOption(p.second, p.first, "当前文件资源"))
                    }
                }
                Triple("布尔值 / 资源引用", "填写 true / false 或资源代码名", list)
            }
            "tags" -> Triple(
                "标签",
                "标签列表，多个用逗号分隔（如 tagA, tagB）；strictLevel 1 时标签内不能有空格",
                emptyList(),
            )
            "rect" -> Triple(
                "矩形",
                "四个整数：左,上,右,下（单位格子；向左/上为负值；如 -1,-1,1,1）",
                listOf(RwFillOption("0,0,1,1", "单格"), RwFillOption("-1,-1,1,1", "3×3")),
            )
            "string" -> Triple("文本", "自由填写文本", emptyList())
            "string_list" -> Triple("文本列表", "自由填写文本（多个可用逗号分隔）", emptyList())
            "file", "file_list", "file_enum" -> Triple(
                "文件路径",
                if (kind == "file_list") "填写文件路径列表（多个用逗号分隔；如 ROOT:effects/xxx.template）"
                else "填写文件路径（如 ROOT:effects/xxx.template、CORE:… 或相对路径）",
                emptyList(),
            )
            "special" -> {
                val list = RwCompletion.allItems()
                    .filter { it.kind == "v" }
                    .map { RwFillOption(it.code) }
                Triple("特殊值", "允许填写以下特殊值之一", list)
            }
            else -> {
                // Unknown legacy type text: preserve a readable hint.
                Triple("值", "按源码/代码表类型填写：${typeRaw.ifEmpty { "未知" }}", emptyList())
            }
        }
    }

    private fun addMemoryOptions(
        list: ArrayList<RwFillOption>,
        doc: RwDocIndex?,
        types: Set<String>,
        prefix: String,
    ) {
        if (doc == null) return
        for (v in doc.memoryVars()) {
            if (v.canonical !in types) continue
            val value = "$prefix${v.name}"
            if (list.none { it.value.equals(value, true) }) {
                list.add(RwFillOption(value, RwMemory.typeLabel(v.rawType), "当前文件内存"))
            }
        }
    }

    private fun memorySetInfo(key: String, doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        if (doc != null) {
            for (v in doc.memoryVars()) {
                val label = RwMemory.typeLabel(v.rawType)
                when (v.canonical) {
                    "bool" -> list.add(RwFillOption("${v.name}=true", label, "当前文件内存"))
                    "number" -> list.add(RwFillOption("${v.name}=0", label, "当前文件内存"))
                    "unit" -> list.add(RwFillOption("${v.name}=null", "$label（空单位）", "当前文件内存"))
                    "string" -> list.add(RwFillOption("${v.name}=text", label, "当前文件内存"))
                    "boolArray" -> {
                        list.add(RwFillOption("${v.name}[0]=true", "$label 下标赋值", "当前文件内存"))
                        list.add(RwFillOption("${v.name}=null", "$label 清空", "当前文件内存"))
                    }
                    "numberArray" -> {
                        list.add(RwFillOption("${v.name}[0]=0", "$label 下标赋值", "当前文件内存"))
                        list.add(RwFillOption("${v.name}=null", "$label 清空", "当前文件内存"))
                    }
                    "unitArray" -> {
                        list.add(RwFillOption("${v.name}[0]=null", "$label 下标赋值", "当前文件内存"))
                        list.add(RwFillOption("${v.name}=null", "$label 清空", "当前文件内存"))
                    }
                }
            }
        }
        val n = doc?.memories?.size ?: 0
        val names = doc?.memoryVars()?.joinToString("、") { "${it.name}(${RwMemory.canonicalUser(it.canonical)})" }.orEmpty()
        val hint = buildString {
            append("格式：内存名=值，数组 内存名[下标]=值 或 内存名=null，多个用逗号分隔；")
            if (n == 0) append("当前文件未定义内存变量，请先在 [core] 用 @memory 或 defineUnitMemory 定义")
            else append("当前文件已定义 $n 个内存变量：$names")
        }
        return Triple("内存赋值", hint, list)
    }

    private fun memoryKvInfo(doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        if (doc != null) {
            for (v in doc.memoryVars()) {
                val rhs = when (v.canonical) {
                    "bool" -> "true"
                    "number" -> "0"
                    "unit" -> "null"
                    "string" -> "text"
                    "boolArray" -> "[0]=true"
                    "numberArray" -> "[0]=0"
                    "unitArray" -> "[0]=null"
                    else -> "value"
                }
                val value = if (rhs.startsWith("[")) "${v.name}$rhs" else "${v.name}=$rhs"
                list.add(RwFillOption(value, RwMemory.typeLabel(v.rawType), "当前文件内存"))
            }
        }
        list.add(RwFillOption("key=value", "通用键值模板"))
        return Triple(
            "数据键值",
            "sendMessageWithData：格式 键=值，多个用逗号分隔（通用键值写入器，不要求变量预先定义；可填入当前文件的变量名）",
            list,
        )
    }

    private fun memoryArrayNamesInfo(doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        if (doc != null) {
            for (v in doc.memoryVars()) {
                if (v.canonical == "numberArray" || v.canonical == "unitArray") {
                    list.add(RwFillOption(v.name, RwMemory.typeLabel(v.rawType), "当前文件数组内存"))
                }
            }
        }
        val hint = if (list.isEmpty()) {
            "shrinkArrays：填写数组内存变量名，多个用逗号分隔；仅支持 number[] / unit[] 数组（当前文件没有可用数组变量）"
        } else {
            "shrinkArrays：填写数组内存变量名，多个用逗号分隔；仅支持 number[] / unit[]（当前可用：${list.joinToString("、") { it.value }}）"
        }
        return Triple("数组内存名", hint, list)
    }

    private fun copyFromSectionInfo(section: String?, doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        val cur = section?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase(Locale.ROOT).orEmpty()
        if (doc != null) {
            for (s in doc.sections.values) {
                val lower = s.name.lowercase(Locale.ROOT)
                if (lower == cur) continue
                if (s.keys.isEmpty()) continue
                list.add(RwFillOption(s.name, "${s.keys.size} 键", "当前文件节"))
            }
        }
        val hint = if (doc == null) {
            "@copyFromSection：填写当前 INI 中要复制的节名（多个用逗号分隔；目标节必须存在且有键）"
        } else {
            "@copyFromSection：从当前 INI 的节复制键（多个用逗号分隔；当前文件共 ${doc.sections.size} 个节，目标必须有键且不能循环引用）"
        }
        return Triple("复制节", hint, list)
    }

    private fun turretRefInfo(section: String?, doc: RwDocIndex?, copyFrom: Boolean): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        val cur = section?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val selfSuffix = if (cur.startsWith("turret_")) cur.substring("turret_".length) else null
        if (doc != null) {
            val turrets = doc.sectionsWithPrefixes(listOf("turret_"))
            if (turrets.isEmpty()) {
                if (!copyFrom || selfSuffix != "1") {
                    list.add(RwFillOption("1", "默认炮塔（无 turret_ 节）", "当前文件"))
                }
            } else {
                for ((name, suffix) in turrets) {
                    if (copyFrom && selfSuffix != null && suffix.equals(selfSuffix, true)) continue
                    list.add(RwFillOption(suffix, name, "当前文件炮塔"))
                }
            }
        }
        val hint = if (copyFrom) {
            "turret copyFrom：填写当前文件 turret_* 节名后缀（如 turret_2 → 2；不能复制自身或形成循环）"
        } else {
            "炮塔名称：填写当前文件 turret_* 节名后缀（如 turret_1 → 1；没有 turret_ 节时默认为 1）"
        }
        return Triple("炮塔引用", hint, list)
    }

    private fun prefixRefInfo(
        doc: RwDocIndex?,
        prefixes: List<String>,
        label: String,
        multiple: Boolean,
        addDefaultOne: Boolean = false,
        addNone: Boolean = false,
        groupLabel: String = "当前文件",
    ): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        if (doc != null) {
            for ((name, suffix) in doc.sectionsWithPrefixes(prefixes)) {
                if (list.none { it.value.equals(suffix, true) }) {
                    list.add(RwFillOption(suffix, name, groupLabel))
                }
            }
        }
        if (addDefaultOne && list.isEmpty() && doc != null) {
            list.add(RwFillOption("1", "默认（无 ${prefixes.first()} 节）", groupLabel))
        }
        if (addNone && list.none { it.value.equals("NONE", true) }) {
            list.add(RwFillOption("NONE", "无", "特殊"))
        }
        val hint = buildString {
            append("填写").append(label)
            val names = prefixes.joinToString(" / ") { "$it*" }
            append("：当前 INI 中对应节名的后缀（$names，如 ${prefixes.first()}1 → 1）")
            if (multiple) append("；多个用逗号分隔")
        }
        return Triple(label, hint, list)
    }

    private fun legArmCopyInfo(section: String?, doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        val cur = section?.lowercase(Locale.ROOT).orEmpty()
        val prefix = when {
            cur.startsWith("leg_") -> "leg_"
            cur.startsWith("arm_") -> "arm_"
            else -> ""
        }
        if (doc != null && prefix.isNotEmpty()) {
            val siblings = doc.sectionsWithPrefixes(listOf(prefix))
            for ((idx, pair) in siblings.withIndex()) {
                val label = if (pair.first.lowercase(Locale.ROOT) == cur) "${pair.first}（当前）" else pair.first
                list.add(RwFillOption((idx + 1).toString(), label, "当前文件${if (prefix == "leg_") "腿" else "臂"}"))
            }
        }
        val hint = if (doc == null) {
            "Leg/Arm copyFrom：填写同类型节的有序索引（从 1 开始，对应 leg_1 / leg_2 …）"
        } else {
            "Leg/Arm copyFrom：填写同类型节的有序索引（1–${list.size}，对应当前文件的 ${prefix}1…）"
        }
        return Triple("Leg/Arm 复制索引", hint, list)
    }

    private fun priceInfo(doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        list.add(RwFillOption("0"))
        list.add(RwFillOption("100"))
        val seen = HashSet<String>()
        for ((name, suffix) in doc?.sectionsWithPrefixes(listOf("resource_", "global_resource_")).orEmpty()) {
            if (seen.add(suffix.lowercase(Locale.ROOT))) {
                list.add(RwFillOption("$suffix=100", name, "当前文件资源"))
            }
        }
        return Triple(
            "价格 / 资源",
            "填写数值，或 资源=数值（如 credits=100，多个用逗号或 | 分隔；当前文件资源可直接点选）",
            list,
        )
    }

    private fun resourceSettingInfo(doc: RwDocIndex?): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        list.add(RwFillOption("hp=-100"))
        list.add(RwFillOption("ammo=10"))
        for ((name, suffix) in doc?.sectionsWithPrefixes(listOf("resource_", "global_resource_")).orEmpty()) {
            list.add(RwFillOption("$suffix=10", name, "当前文件资源"))
        }
        return Triple(
            "资源设置",
            "资源=数值（支持逻辑表达式/运算符如 hp=-100），多个用逗号或 | 分隔；可点选当前文件资源",
            list,
        )
    }

    /**
     * Unit-type fields: current-file unit name, 原版单位 (game vanilla units) and
     * 模组单位 (all units indexed from the current mod folder), grouped.
     */
    private fun unitInfo(
        multiple: Boolean,
        typeRaw: String,
        documentPath: String?,
        doc: RwDocIndex?,
    ): Triple<String, String, List<RwFillOption>> {
        val list = ArrayList<RwFillOption>()
        val seen = HashSet<String>()
        fun add(value: String, label: String, group: String) {
            if (value.isBlank()) return
            val key = value.lowercase(Locale.ROOT)
            if (!seen.add(key)) return
            list.add(RwFillOption(value, label, group))
        }
        val currentUnit = doc?.unitName
        if (!currentUnit.isNullOrBlank()) add(currentUnit, "当前文件单位", "当前单位")
        val groups = RwUnitCatalog.unitGroups(documentPath)
        for (g in groups) {
            for (u in g.units) add(u, "", g.label)
        }
        add("IGNORE", "忽略", "特殊")
        val hint = when {
            groups.isEmpty() -> "填写单位类型 name（原版 / 模组单位列表尚未索引）"
            multiple || typeRaw.contains("(s)") -> "填写单位类型 name（当前单位 / 原版单位 / 当前模组单位）；多个可用逗号分隔"
            else -> "填写单位类型 name；可展开当前单位 / 原版单位 / 当前模组单位选择"
        }
        return Triple("单位类型", hint, list)
    }

    private val ROOT_LINK_RE = Regex("(?i)(?<![A-Za-z0-9_])(ROOT|CORE|SHARED):([^\\s,;\"'<>|\\]\\)}]+)")

    /**
     * Raw path token to resolve for the 「跳转」 action on the current line:
     * the `ROOT:…` link under the cursor (or on the line), else the current
     * value token for a `file` / `file(s)` / copy_file field (the comma-separated
     * token under the cursor, or the first one).
     */
    fun jumpCandidate(line: String, cursorCol: Int, info: RwFieldInfo?): String? {
        val cursor = cursorCol.coerceIn(0, line.length)
        val links = ROOT_LINK_RE.findAll(line).toList()
        links.firstOrNull { cursor >= it.range.first && cursor <= it.range.last + 1 }?.let { return it.value }
        if (info != null) {
            val t = info.typeRaw.lowercase(Locale.ROOT)
            val pathField = info.kind == "file" || info.kind == "file_list" || info.kind == "copy_file" ||
                t == "file" || t == "file(s)"
            if (pathField) {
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

    private fun integerInfo(key: String, item: RwItem?, spec: RwSpec?): Triple<String, String, List<RwFillOption>> {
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
                "0 忽略重复代码检查，1 同节重复代码报错（<0 或 >1 报错）",
                listOf(RwFillOption("0", "忽略重复"), RwFillOption("1", "严格查重")),
            )
        }
        if (key.equals("total_frames", ignoreCase = true)) {
            return Triple("整数（帧数）", "总帧数必须 ≥ 1（默认 1）", listOf(RwFillOption("1"), RwFillOption("2"), RwFillOption("4")))
        }
        if (key.equals("maxTransportingUnits", ignoreCase = true)) {
            return Triple("整数（运输量）", "最大运输单位数，必须 ≥ 0（默认 0）", listOf(RwFillOption("0"), RwFillOption("1"), RwFillOption("4")))
        }
        if (key.equals("autoTriggerOnEventRecursionLimit", ignoreCase = true)) {
            return Triple("整数（递归上限）", "自动触发事件递归上限，范围 0–50（源码 >50 报错）", listOf(RwFillOption("0"), RwFillOption("10")))
        }
        val dflt = spec?.default.orEmpty().ifEmpty { defaultNumber(item?.desc.orEmpty()).orEmpty() }
        val list = ArrayList<RwFillOption>()
        if (dflt.isNotEmpty()) list.add(RwFillOption(dflt, "默认值"))
        for (v in listOf("0", "1")) {
            if (list.none { it.value == v }) list.add(RwFillOption(v))
        }
        val hint = if (dflt.isNotEmpty()) "静态整数（默认 $dflt）" else "静态整数（如 0 / 1 / 100；不支持小数）"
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
        for (m in Regex("[A-Za-z_][A-Za-z0-9_-]*").findAll(cleaned)) {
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
