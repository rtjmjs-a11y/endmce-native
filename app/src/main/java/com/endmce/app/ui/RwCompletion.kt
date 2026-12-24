package com.endmce.app.ui

import android.content.Context
import java.io.BufferedReader

/**
 * Rusted Warfare mod-code completion table.
 *
 * The table is generated from the “单位代码” sheet of the NDT-CT code table by
 * `tools/gen_rw_completion.py` into `assets/rw_codes.tsv` (no header):
 *
 *   kind   k = property key (inserts `key: `)
 *          e = logic expression / function (inserts `foo()` with caret inside when it takes args)
 *          v = special value keyword (e.g. IGNORE / damagingBorder)
 *          s = section header (inserts `[name]`)
 *   code / insert / cursorOffset / trans / type / desc
 *
 * Loaded once into immutable lists, searched linearly (≈1100 rows → sub-millisecond).
 * Also serves lookups for inline annotations (`RwAnnotations`): keys, sections and
 * logic expressions/operators by name.
 */
data class RwItem(
    val kind: String,
    val code: String,
    val insert: String,
    val cursor: Int,
    val trans: String,
    val type: String,
    val desc: String,
)

object RwCompletion {
    private val lock = Any()
    @Volatile private var loaded = false
    private val all = ArrayList<RwItem>(1200)
    private val sections = ArrayList<RwItem>(32)
    private val codeItems = ArrayList<RwItem>(1200)

    private val keyExact = HashMap<String, RwItem>()
    private val exprExact = HashMap<String, RwItem>()
    private val exprBase = HashMap<String, RwItem>()
    private val sectionExact = HashMap<String, RwItem>()
    private var templatesReady = false
    private val templateKeys = ArrayList<Pair<Regex, RwItem>>()
    private val templateSections = ArrayList<Pair<Regex, RwItem>>()

    private val cjkRegex = Regex("[\\u3400-\\u9fff\\uf900-\\ufaff]")

    fun hasCjk(s: String): Boolean = cjkRegex.containsMatchIn(s)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            try {
                context.assets.open("rw_codes.tsv").bufferedReader(Charsets.UTF_8).use { br: BufferedReader ->
                    var line = br.readLine()
                    while (line != null) {
                        if (line.isNotEmpty()) {
                            val c = line.split('\t')
                            if (c.size >= 7) {
                                val item = RwItem(
                                    kind = c[0],
                                    code = c[1],
                                    insert = c[2],
                                    cursor = c[3].toIntOrNull() ?: c[2].length,
                                    trans = c[4],
                                    type = c[5],
                                    desc = c[6],
                                )
                                all.add(item)
                                when (item.kind) {
                                    "s" -> {
                                        sections.add(item)
                                        sectionExact[item.code.removePrefix("[").removeSuffix("]").lowercase()] = item
                                    }
                                    else -> {
                                        codeItems.add(item)
                                        if (item.kind == "k") {
                                            keyExact[item.code.lowercase()] = item
                                        } else if (item.kind == "e") {
                                            val lc = item.code.lowercase()
                                            exprExact[lc] = item
                                            exprBase[lc.removeSuffix("()")] = item
                                        }
                                    }
                                }
                            }
                        }
                        line = br.readLine()
                    }
                }
            } catch (e: Exception) {
                // Missing asset simply disables completion.
            }
            loaded = true
        }
    }

    // ------------------------------------------------------------------ search

    /**
     * Match section headers for the (bracket-less) text typed after `[`.
     * An empty query lists every section. Supports ASCII prefixes and Chinese
     * translation/description matching.
     */
    fun searchSections(query: String): List<RwItem> {
        ensureLoadedSafe()
        val q = query.lowercase()
        if (q.isEmpty()) return sections.take(MAX_RESULTS)
        val chinese = hasCjk(q)
        val scored = ArrayList<Triple<Int, Int, RwItem>>()
        for ((idx, s) in sections.withIndex()) {
            val inner = s.code.removePrefix("[").removeSuffix("]").lowercase()
            val trans = s.trans.lowercase()
            val desc = s.desc.lowercase()
            val score = if (chinese) {
                when {
                    trans.startsWith(q) -> 0
                    trans.contains(q) -> 1
                    inner.contains(q) -> 2
                    desc.contains(q) -> 3
                    else -> -1
                }
            } else {
                when {
                    inner.startsWith(q) -> 0
                    inner.contains(q) -> 1
                    else -> -1
                }
            }
            if (score >= 0) scored.add(Triple(score, idx, s))
        }
        scored.sortWith(
            compareBy<Triple<Int, Int, RwItem>>({ it.first }, { it.third.code.length }, { it.second })
        )
        return scored.take(MAX_RESULTS).map { it.third }
    }

    /**
     * Match property keys / logic expressions / special values for a typed word.
     * ASCII queries match code names (prefix → underscore segment → contains);
     * Chinese queries match the code table's translation (`trans`) and then
     * description (`desc`).
     * @param includeKeys false when the caret sits in a value position (after `:`,
     *   `(`, `,`, `=`), where only logic expressions and special values make sense.
     */
    fun searchCode(query: String, includeKeys: Boolean = true): List<RwItem> {
        ensureLoadedSafe()
        val raw = query.lowercase()
        val q = raw.removePrefix("@")
        if (q.isEmpty()) return emptyList()
        val scored = ArrayList<Triple<Int, Int, RwItem>>()
        if (hasCjk(q)) {
            for ((idx, item) in codeItems.withIndex()) {
                if (!includeKeys && item.kind == "k") continue
                val trans = item.trans.lowercase()
                val desc = item.desc.lowercase()
                val code = item.code.lowercase()
                val score = when {
                    trans.startsWith(q) -> 0
                    trans.contains(q) -> 1
                    code.contains(q) -> 2
                    desc.contains(q) -> 3
                    else -> -1
                }
                if (score >= 0) scored.add(Triple(score, idx, item))
            }
            scored.sortWith(
                compareBy<Triple<Int, Int, RwItem>>(
                    { it.first }, { it.third.trans.length }, { it.third.code.length }, { it.second }
                )
            )
            return scored.take(MAX_RESULTS).map { it.third }
        }
        for ((idx, item) in codeItems.withIndex()) {
            if (!includeKeys && item.kind == "k") continue
            val code = item.code.lowercase()
            val bare = code.removePrefix("@")
            var score = -1
            if (bare.startsWith(q)) {
                score = 0
            } else if (code.contains('_')) {
                // Match the start of any underscore-separated segment (maxHp → "hp").
                var p = code.indexOf('_')
                while (p >= 0) {
                    if (code.startsWith(q, p + 1)) {
                        score = 1
                        break
                    }
                    p = code.indexOf('_', p + 1)
                }
            }
            if (score < 0 && code.contains(q)) score = 2
            if (score >= 0) scored.add(Triple(score, idx, item))
        }
        // Shorter codes first within the same score band; original order is stable.
        scored.sortWith(compareBy<Triple<Int, Int, RwItem>>({ it.first }, { it.third.code.length }, { it.second }))
        return scored.take(MAX_RESULTS).map { it.third }
    }

    /** Every loaded code-table entry in table order (sections first, then keys/logic/values). */
    fun allItems(): List<RwItem> {
        ensureLoadedSafe()
        return all
    }

    /** Special value keywords from the table (IGNORE / reclaim / repair / setRally …). */
    fun specialValues(): Set<String> {
        ensureLoadedSafe()
        return all.asSequence().filter { it.kind == "v" }.map { it.code.lowercase() }.toSet()
    }

    // ----------------------------------------------------------------- lookups

    /** Look up a property key by exact name or by table placeholder pattern. */
    fun lookupKey(key: String): RwItem? {
        ensureLoadedSafe()
        val k = key.lowercase()
        keyExact[k]?.let { return it }
        ensureTemplates()
        for ((re, item) in templateKeys) {
            if (re.matches(k)) return item
        }
        return null
    }

    /** Look up a section by its bracket-less name (`core`, `turret_1`, …). */
    fun lookupSection(inner: String): RwItem? {
        ensureLoadedSafe()
        val k = inner.lowercase()
        sectionExact[k]?.let { return it }
        ensureTemplates()
        for ((re, item) in templateSections) {
            if (re.matches(k)) return item
        }
        return null
    }

    /** Look up a logic expression / function / operator name (`self.hp`, `self.hp()`, `and`, …). */
    fun lookupExpr(token: String): RwItem? {
        ensureLoadedSafe()
        val k = token.lowercase()
        exprExact[k]?.let { return it }
        exprBase[k]?.let { return it }
        if (k.endsWith("()")) {
            exprBase[k.removeSuffix("()")]?.let { return it }
        }
        return null
    }

    // --------------------------------------------------------------- templates

    private fun hasPlaceholder(code: String): Boolean =
        code.contains('[') || code.contains('#') || code.contains("NAME") ||
            code.contains("TYPE") || code.contains("_name")

    private fun templateRegex(template: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        val n = template.length
        while (i < n) {
            val c = template[i]
            if (c == '[') {
                val j = template.indexOf(']', i + 1)
                if (j > i) {
                    sb.append(".*")
                    i = j + 1
                    continue
                }
            }
            if (c == '#') {
                sb.append("\\d+")
                i++
                continue
            }
            if (template.startsWith("NAME", i)) {
                sb.append(".*")
                i += 4
                continue
            }
            if (template.startsWith("TYPE", i)) {
                sb.append(".*")
                i += 4
                continue
            }
            if (template.startsWith("name", i) && (i == 0 || template[i - 1] == '_')) {
                sb.append(".*")
                i += 4
                continue
            }
            sb.append(Regex.escape(c.toString()))
            i++
        }
        sb.append("$")
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }

    private fun ensureTemplates() {
        if (templatesReady) return
        synchronized(lock) {
            if (templatesReady) return
            for (item in codeItems) {
                if (item.kind == "k" && hasPlaceholder(item.code)) {
                    templateKeys.add(templateRegex(item.code) to item)
                }
            }
            for (item in sections) {
                val inner = item.code.removePrefix("[").removeSuffix("]")
                if (hasPlaceholder(inner)) {
                    templateSections.add(templateRegex(inner) to item)
                }
            }
            templatesReady = true
        }
    }

    private fun ensureLoadedSafe() {
        // The view always calls ensureLoaded(context) before searching; this is a
        // guard for direct calls in tests.
        if (!loaded) {
            val ctx = sContext
            if (ctx != null) ensureLoaded(ctx)
        }
    }

    /** Application context handed over by the UI so the object can lazy-load. */
    @Volatile var sContext: Context? = null

    const val MAX_RESULTS = 60
}
