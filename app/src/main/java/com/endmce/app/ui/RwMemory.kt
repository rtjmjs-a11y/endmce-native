package com.endmce.app.ui

import java.util.Locale

/**
 * Rusted Warfare unit memory definitions (`@memory NAME: TYPE` in `[core]` and
 * `defineUnitMemory: TYPE NAME, ...`).
 *
 * Mirrors the 1.15 parser:
 *  - VariableScope.getUserType: boolean/bool, number/float, unit, text/string,
 *    and arrays number[]/float[]/bool[]/boolean[]/unit[].
 *  - VariableScope.checkNameReserved: reserved words + symbols + spaces.
 *  - 每个 `@memory` 行只能定义一个变量；`defineUnitMemory` 可逗号分隔多个 “类型 变量名”。
 */
object RwMemory {
    /** Allowed memory types exactly as VariableScope.getUserType accepts them. */
    val TYPES: List<String> = listOf(
        "boolean", "bool",
        "float", "number",
        "unit",
        "string", "text",
        "boolean[]", "bool[]",
        "float[]", "number[]",
        "unit[]",
    )

    val TYPES_HINT: String =
        "boolean/bool、float/number、unit、string/text，数组 boolean[]/bool[]/float[]/number[]/unit[]"

    private val RESERVED = setOf(
        "game", "parent", "self", "this",
        "boolean", "bool", "unit", "void", "null", "number", "float",
    )

    private val BAD_SYMBOLS = charArrayOf(
        '.', '=', '(', ')', '\'', '"', '?', '|', '\\', '/', '[', ']', ':', ';',
    )

    fun isValidType(raw: String): Boolean = TYPES.contains(raw.trim().lowercase(Locale.ROOT))

    fun typeLabel(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "boolean", "bool" -> "布尔"
        "float", "number" -> "数值"
        "unit" -> "单位"
        "string", "text" -> "文本"
        "boolean[]", "bool[]" -> "布尔数组"
        "float[]", "number[]" -> "数值数组"
        "unit[]" -> "单位数组"
        else -> raw.trim()
    }

    /** Returns an error message or null when [rawName] is a valid memory variable name. */
    fun nameError(rawName: String): String? {
        val n = rawName.trim()
        if (n.isEmpty()) return "内存变量名不能为空"
        val lower = n.lowercase(Locale.ROOT)
        if (lower in RESERVED) return "内存变量名不能使用保留字：$n"
        if (n.any { it.isWhitespace() }) return "内存变量名不能包含空格：$n"
        val bad = BAD_SYMBOLS.firstOrNull { n.contains(it) }
        if (bad != null) return "内存变量名包含保留符号 '$bad'：$n"
        return null
    }

    /** True when the line starts with `@memory` as a whole keyword (space/colon/equals/end). */
    fun isDefineLine(rawLine: String): Boolean {
        val first = rawLine.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return false
        if (!rawLine.regionMatches(first, "@memory", 0, 7, ignoreCase = true)) return false
        val after = first + 7
        if (after >= rawLine.length) return true
        val c = rawLine[after]
        return c.isWhitespace() || c == ':' || c == '='
    }

    data class DefineLine(
        /** Variable name between `@memory` and the separator (trimmed). */
        val name: String,
        /** Absolute column range of the name token (start inclusive, end exclusive; may be equal when empty). */
        val nameStart: Int,
        val nameEnd: Int,
        /** Type value after the separator (trimmed, before `#` comment). */
        val type: String,
        val typeStart: Int,
        val typeEnd: Int,
        /** Separator (`:` or `=`) index, or -1 when malformed/missing. */
        val separatorIndex: Int,
        /** `#` comment start index, or -1. */
        val commentStart: Int,
    )

    /**
     * Parse one `@memory NAME: TYPE` line (supports `=` too, like the game INI
     * parser). Returns null only when [rawLine] does not start with `@memory`.
     */
    fun parseDefineLine(rawLine: String): DefineLine? {
        if (!isDefineLine(rawLine)) return null
        val first = rawLine.indexOfFirst { !it.isWhitespace() }
        val after = first + 7
        val hash = rawLine.indexOf('#', after).let { if (it >= 0) it else -1 }
        val limit = if (hash >= 0) hash else rawLine.length
        val colon = rawLine.indexOf(':', after).let { if (it in after until limit) it else -1 }
        val eq = rawLine.indexOf('=', after).let { if (it in after until limit) it else -1 }
        val sep = when {
            colon >= 0 && (eq < 0 || colon < eq) -> colon
            eq >= 0 -> eq
            else -> -1
        }
        val nameAreaEnd = if (sep >= 0) sep else limit
        var ns = after
        while (ns < nameAreaEnd && rawLine[ns].isWhitespace()) ns++
        var ne = nameAreaEnd
        while (ne > ns && rawLine[ne - 1].isWhitespace()) ne--
        val name = rawLine.substring(ns, ne)
        var ts = -1
        var te = -1
        var type = ""
        if (sep >= 0) {
            ts = sep + 1
            while (ts < limit && rawLine[ts].isWhitespace()) ts++
            te = limit
            while (te > ts && rawLine[te - 1].isWhitespace()) te--
            type = rawLine.substring(ts, te)
        }
        return DefineLine(name, ns, ne, type, ts, te, sep, hash)
    }

    data class MemoryWriterError(val message: String)

    /**
     * Validate a `defineUnitMemory` value (comma-separated `TYPE NAME` pairs).
     * Returns the first format error or null.
     */
    fun validateDefineList(value: String): String? {
        for (raw in value.split(',')) {
            val seg = raw.trim()
            if (seg.isEmpty()) continue
            val sp = seg.indexOfFirst { it.isWhitespace() }
            if (sp <= 0) {
                return "内存定义格式错误：每项应为 “类型 变量名”（如 boolean nukeReady），当前为「${seg.take(28)}」"
            }
            val typ = seg.substring(0, sp).trim()
            val name = seg.substring(sp + 1).trim()
            if (!isValidType(typ)) {
                return "未知的内存类型：$typ（可用：$TYPES_HINT）"
            }
            nameError(name)?.let { return it }
        }
        return null
    }
}
