package com.endmce.app.ui

/** A `@define NAME: value` (local) or `@global NAME: value` macro found in the current document. */
data class RwMacro(val name: String, val value: String, val global: Boolean)

/** Document-level context used to resolve `${NAME}` / `${section.key}` macros in annotations. */
class RwDocContext(
    val defines: Map<String, RwMacro>,
    val sectionValues: Map<String, Map<String, String>>,
)

/**
 * Inline one-line annotations shown underneath a Rusted Warfare mod code line
 * (small, low-contrast text). It tries to show the meaning/result of the whole
 * line: the part before the colon (property translation from the code table)
 * and the part after the colon (literal value, translated logic/expression,
 * `${…}` / `%{…}` macro expansion), plus a short code-table description summary.
 */
object RwAnnotations {

    private val SECTION_RE = Regex("^\\s*\\[([^\\[\\]]+)]\\s*$")
    private val KEY_LINE_RE = Regex("^\\s*([@A-Za-z_][A-Za-z0-9_.\\-]*)\\s*[:=]\\s*(.*)$")
    private val DEFINE_RE = Regex("^@(define|global)\\s+([^\\s:=]+)\\s*[:=]\\s*(.*)$")
    private val IDENT_RE = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private val DOTTED_RE = Regex("^[A-Za-z_][A-Za-z0-9_]*\\.[A-Za-z_][A-Za-z0-9_]*$")
    private val MACRO_RE = Regex("\\$\\{([^{}]+)\\}")
    private val DYN_RE = Regex("%\\{([^{}]+)\\}")
    private val DOT_TOKEN_RE = Regex("([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z_][A-Za-z0-9_]*)")

    /** Fallback keyword translations not present (or clearer) than the table. */
    private val WORD_KEYWORDS = mapOf(
        "true" to "真",
        "false" to "假",
        "then" to "则",
        "else" to "否则",
        "elif" to "否则如果",
        "fi" to "结束",
        "for" to "对于",
        "while" to "当",
        "in" to "在",
        "do" to "执行",
        "done" to "结束",
        "case" to "分支",
        "esac" to "结束分支",
    )

    private val SYMBOL_OPS = listOf(
        "<=" to "小于等于",
        ">=" to "大于等于",
        "==" to "等于",
        "!=" to "不等于",
        "&&" to "且",
        "||" to "或",
        "<" to "小于",
        ">" to "大于",
        "!" to "非",
    )

    private val ARITH_OPS = listOf(
        "+" to "加",
        "-" to "减",
        "*" to "乘",
        "/" to "除",
        "%" to "求余",
        "^" to "幂",
    )

    // ------------------------------------------------------------- doc context

    /** Collect `@define` / `@global` macros and `[section] key: value` pairs. */
    fun scanContext(text: String): RwDocContext {
        val defines = HashMap<String, RwMacro>()
        val sections = HashMap<String, HashMap<String, String>>()
        var curSection = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#") || line.startsWith(";") || line.startsWith("//")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                curSection = line.substring(1, line.length - 1).trim().lowercase()
                continue
            }
            val def = DEFINE_RE.matchEntire(line)
            if (def != null) {
                val global = def.groupValues[1] == "global"
                val name = def.groupValues[2]
                val value = cleanMacroValue(def.groupValues[3])
                defines[name] = RwMacro(name, value, global)
                continue
            }
            if (curSection.isNotEmpty()) {
                val km = KEY_LINE_RE.matchEntire(line)
                if (km != null && !km.groupValues[1].startsWith("@")) {
                    val k = km.groupValues[1].lowercase()
                    val v = cleanMacroValue(km.groupValues[2])
                    sections.getOrPut(curSection) { HashMap() }[k] = v
                }
            }
        }
        return RwDocContext(defines, sections)
    }

    private fun cleanMacroValue(v: String): String {
        var s = v.trim()
        if (s.length >= 2 &&
            ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))
        ) {
            s = s.substring(1, s.length - 1)
        }
        return s
    }

    // ------------------------------------------------------------------ describe

    /** Annotation text for one raw document line; empty when nothing applies. */
    fun describe(rawLine: String, ctx: RwDocContext? = null): String {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//")) return ""

        // [section]
        val sec = SECTION_RE.matchEntire(trimmed)
        if (sec != null) {
            val inner = sec.groupValues[1].trim()
            val item = RwCompletion.lookupSection(inner)
            return if (item != null && item.trans.isNotEmpty()) "节：${item.trans}" else ""
        }

        // @memory NAME: TYPE — unit memory definition
        if (RwMemory.isDefineLine(trimmed)) {
            val mem = RwMemory.parseDefineLine(trimmed)
            if (mem != null) {
                if (mem.name.isEmpty()) {
                    return "内存定义格式：@memory 变量名: 类型（如 @memory nukeReady: boolean）"
                }
                if (mem.type.isEmpty()) return "内存定义 ${mem.name}：缺少类型"
                val label = if (RwMemory.isValidType(mem.type)) RwMemory.typeLabel(mem.type) else "未知类型"
                return "内存定义 ${mem.name}：$label（${mem.type.trim()}）"
            }
        }

        // @define NAME: value / @global NAME: value
        val def = DEFINE_RE.matchEntire(trimmed)
        if (def != null) {
            val global = def.groupValues[1] == "global"
            val name = def.groupValues[2]
            val value = def.groupValues[3].trim()
            val label = if (global) "全局变量" else "局部变量"
            val back = describeValue(value, ctx)
            return if (back.isNullOrEmpty()) "$label $name" else "$label $name = $back"
        }

        // key: value (also key = value)
        val km = KEY_LINE_RE.matchEntire(trimmed)
        if (km != null) {
            val key = km.groupValues[1]
            val value = km.groupValues[2].trim()
            val item = RwCompletion.lookupKey(key)
            val front = item?.trans?.takeIf { it.isNotEmpty() }
            val back = describeValue(value, ctx)
            val summary = item?.desc?.let { firstSentence(it) }
            val sb = StringBuilder()
            if (front != null) {
                sb.append(front)
                if (!back.isNullOrEmpty() && back != front) sb.append("：").append(back)
            } else if (!back.isNullOrEmpty()) {
                sb.append(back)
            }
            if (!summary.isNullOrEmpty() && (value.isNotEmpty() || sb.isNotEmpty())) {
                if (sb.isNotEmpty()) sb.append(" · ")
                sb.append(summary)
            }
            return sb.toString()
        }

        // Free-form logic lines (conditions / expressions / function bodies).
        val logic = translateLogic(trimmed, ctx) ?: return ""
        val notes = ArrayList<String>()
        collectMacroNotes(trimmed, ctx, notes)
        return if (notes.isEmpty()) logic else logic + " · " + notes.joinToString("；")
    }

    private fun firstSentence(desc: String): String? {
        val s = desc.trim().replace('\n', ' ').replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return null
        val cut = s.indexOfAny(charArrayOf('。', '；', ';'))
        var out = if (cut > 0) s.substring(0, cut) else s
        if (out.length > 34) out = out.take(32) + "…"
        return out
    }

    // -------------------------------------------------------------------- values

    private fun describeValue(rawValue: String, ctx: RwDocContext?): String? {
        var value = rawValue.trim()
        if (value.isEmpty()) return null

        val notes = ArrayList<String>()
        var expanded = value
        var changed = false
        // Expand ${...} references up to a few levels.
        repeat(3) {
            val matches = MACRO_RE.findAll(expanded).toList()
            if (matches.isEmpty()) return@repeat
            val sb = StringBuilder()
            var last = 0
            var any = false
            for (m in matches) {
                sb.append(expanded, last, m.range.first)
                val res = resolveMacro(m.groupValues[1].trim(), ctx)
                if (res.first != null) {
                    sb.append(res.first)
                    any = true
                } else {
                    sb.append(m.value)
                }
                if (!res.second.isNullOrEmpty() && res.second !in notes) notes.add(res.second!!)
                last = m.range.last + 1
            }
            sb.append(expanded.substring(last))
            if (any) {
                expanded = sb.toString()
                changed = true
            } else {
                return@repeat
            }
        }
        // Dynamic %{...} expressions: annotate only.
        for (m in DYN_RE.findAll(value)) {
            val inner = m.groupValues[1].trim()
            val gloss = translateExpr(inner, ctx) ?: inner
            val note = "动态表达式：$gloss"
            if (note !in notes) notes.add(note)
        }

        // If an unresolved ${…} / %{…} remains, keep the raw expression and let
        // the macro note explain it (avoids half-translated `${…}` fragments).
        val hasMacroSyntax = MACRO_RE.containsMatchIn(expanded) || DYN_RE.containsMatchIn(value)
        val logic = if (hasMacroSyntax) null else translateLogic(expanded, ctx)
        var back: String? = when {
            logic != null -> logic
            changed -> expanded
            value.length <= 48 -> value
            else -> value.take(46) + "…"
        }
        if (notes.isNotEmpty()) {
            val joined = notes.joinToString("；")
            back = if (back.isNullOrEmpty()) joined else "$back · $joined"
        }
        return back
    }

    /** Resolve one `${inner}` reference → (expansion or null, explanation note or null). */
    private fun resolveMacro(inner: String, ctx: RwDocContext?): Pair<String?, String?> {
        if (DOTTED_RE.matches(inner)) {
            val dot = inner.indexOf('.')
            val sec = inner.substring(0, dot).trim().lowercase()
            val key = inner.substring(dot + 1).trim().lowercase()
            val secItem = RwCompletion.lookupSection(sec)
            val keyItem = RwCompletion.lookupKey(key)
            val label = buildString {
                append("值引用")
                if (!secItem?.trans.isNullOrEmpty() || !keyItem?.trans.isNullOrEmpty()) {
                    append(' ')
                    append(secItem?.trans ?: sec)
                    append('.')
                    append(keyItem?.trans ?: key)
                } else {
                    append(' ')
                    append(inner)
                }
            }
            val resolved = ctx?.sectionValues?.get(sec)?.get(key)
            if (resolved != null) {
                val exp = expandMacrosShallow(resolved, ctx)
                return Pair(exp, "$label = $exp")
            }
            return Pair(null, label)
        }
        if (IDENT_RE.matches(inner)) {
            val macro = ctx?.defines?.get(inner)
            if (macro != null) {
                val exp = expandMacrosShallow(macro.value, ctx)
                val kind = if (macro.global) "全局变量" else "局部变量"
                return Pair(exp, "$kind $inner = $exp")
            }
            return Pair(null, "变量引用 $inner")
        }
        val gloss = translateExpr(inner, ctx)
        return Pair(null, "值引用：${gloss ?: inner}")
    }

    private fun expandMacrosShallow(value: String, ctx: RwDocContext?): String {
        if (ctx == null || !value.contains("\${")) return value
        var cur = value
        repeat(3) {
            val next = MACRO_RE.replace(cur) { m ->
                val inner = m.groupValues[1].trim()
                if (DOTTED_RE.matches(inner)) {
                    val dot = inner.indexOf('.')
                    val sec = inner.substring(0, dot).trim().lowercase()
                    val key = inner.substring(dot + 1).trim().lowercase()
                    val v = ctx.sectionValues[sec]?.get(key)
                    v ?: m.value
                } else {
                    ctx.defines[inner]?.value ?: m.value
                }
            }
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    private fun collectMacroNotes(text: String, ctx: RwDocContext?, out: MutableList<String>) {
        for (m in MACRO_RE.findAll(text)) {
            val note = resolveMacro(m.groupValues[1].trim(), ctx).second
            if (!note.isNullOrEmpty() && note !in out) out.add(note)
        }
        for (m in DYN_RE.findAll(text)) {
            val inner = m.groupValues[1].trim()
            val note = "动态表达式：${translateExpr(inner, ctx) ?: inner}"
            if (note !in out) out.add(note)
        }
    }

    // -------------------------------------------------------------------- logic

    private fun translateWord(token: String, lower: String): String? {
        WORD_KEYWORDS[lower]?.let { return it }
        val item = RwCompletion.lookupExpr(token)
        if (item != null && item.trans.isNotEmpty()) return item.trans
        return null
    }

    /** Translate expression with arithmetic operators (used inside `${…}` / `%{…}`). */
    private fun translateExpr(expr: String, ctx: RwDocContext?): String? {
        var text = expr
        // section.key → 核心.价格 style (skip self.* chains)
        text = DOT_TOKEN_RE.replace(text) { m ->
            val sec = m.groupValues[1]
            val key = m.groupValues[2]
            if (sec.equals("self", ignoreCase = true)) {
                m.value
            } else {
                val sItem = RwCompletion.lookupSection(sec)
                val kItem = RwCompletion.lookupKey(key)
                if (sItem != null || kItem != null) {
                    (sItem?.trans ?: sec) + "." + (kItem?.trans ?: key)
                } else {
                    m.value
                }
            }
        }
        val logic = translateLogic(text, ctx)
        var out = logic ?: text
        var changed = logic != null
        for ((op, cn) in ARITH_OPS) {
            if (out.contains(op)) {
                out = out.replace(op, " $cn ")
                changed = true
            }
        }
        out = out.replace(Regex("\\s+"), " ").trim()
        return if (changed) out else null
    }

    /**
     * Translate boolean/logic keywords, operators and known functions inside
     * `text`. Returns null when nothing was translated (so callers can omit
     * the annotation for plain values such as `name: demoUnit`).
     */
    private fun translateLogic(text: String, ctx: RwDocContext?): String? {
        val tokens = ArrayList<Pair<String, Boolean>>()
        var changed = false
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c.isWhitespace()) {
                i++
                continue
            }
            // Quoted strings stay verbatim except for embedded ${…} / %{…}.
            if (c == '"' || c == '\'') {
                val q = c
                var j = i + 1
                while (j < n) {
                    val d = text[j]
                    if (d == '\\' && j + 1 < n) {
                        j += 2
                        continue
                    }
                    if (d == q) {
                        j++
                        break
                    }
                    j++
                }
                if (j > n) j = n
                tokens.add(Pair(text.substring(i, j), false))
                i = j
                continue
            }
            // $variable / $1 — keep atomic so variable names are not translated.
            if (c == '$') {
                var j = i + 1
                if (j < n && (text[j].isLetter() || text[j] == '_')) {
                    j++
                    while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                    tokens.add(Pair(text.substring(i, j), true))
                    i = j
                    continue
                }
                tokens.add(Pair("$", false))
                i++
                continue
            }
            // Identifiers (dots allowed for self.xxx functions and section.key).
            if (c.isLetter() || c == '_') {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '_' || text[j] == '.')) j++
                var end = j
                while (end > i && text[end - 1] == '.') end--
                val token = text.substring(i, end)
                val lower = token.lowercase()
                var mapped = translateWord(token, lower)
                if (mapped == null && token.contains('.') && !lower.startsWith("self.")) {
                    val dot = token.indexOf('.')
                    val sec = token.substring(0, dot).lowercase()
                    val key = token.substring(dot + 1).lowercase()
                    val sItem = RwCompletion.lookupSection(sec)
                    val kItem = RwCompletion.lookupKey(key)
                    if (sItem != null || kItem != null) {
                        mapped = (sItem?.trans ?: sec) + "." + (kItem?.trans ?: key)
                    }
                }
                if (mapped != null) {
                    changed = true
                    tokens.add(Pair(mapped, true))
                } else {
                    tokens.add(Pair(token, true))
                }
                i = end
                if (i < j) {
                    val rest = text.substring(i, j)
                    for (ch in rest) tokens.add(Pair(ch.toString(), false))
                    i = j
                }
                continue
            }
            if (c.isDigit()) {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '.')) j++
                tokens.add(Pair(text.substring(i, j), true))
                i = j
                continue
            }
            var opMatched = false
            for ((op, cn) in SYMBOL_OPS) {
                if (text.startsWith(op, i)) {
                    tokens.add(Pair(cn, true))
                    changed = true
                    i += op.length
                    opMatched = true
                    break
                }
            }
            if (opMatched) continue
            tokens.add(Pair(c.toString(), false))
            i++
        }
        if (!changed) return null
        val sb = StringBuilder()
        for ((tok, word) in tokens) {
            if (word) {
                if (sb.isNotEmpty()) {
                    val last = sb[sb.length - 1]
                    if (last != '(' && last != '[' && last != '{' && last != '.' && last != '$' && last != '`' && last != '-') {
                        sb.append(' ')
                    }
                }
                sb.append(tok)
            } else {
                sb.append(tok)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }
}
