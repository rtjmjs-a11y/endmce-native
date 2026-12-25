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
    /** Optional `|`-separated section templates this key is valid in; empty = any section. */
    val scope: String = "",
)

/** Collapsible category for the right-side code-table panel. */
data class RwCatalogGroup(
    val id: String,
    val title: String,
    val subtitle: String,
    val hint: String,
    val items: List<RwItem>,
    val isGlobal: Boolean = false,
)

object RwCompletion {
    private val lock = Any()
    @Volatile private var loaded = false
    private val all = ArrayList<RwItem>(1200)
    private val sections = ArrayList<RwItem>(32)
    private val codeItems = ArrayList<RwItem>(1200)

    private val keyExact = HashMap<String, ArrayList<RwItem>>()
    private val allKeys = ArrayList<RwItem>()
    private val exprExact = HashMap<String, RwItem>()
    private val exprBase = HashMap<String, RwItem>()
    private val sectionExact = HashMap<String, RwItem>()
    private var templatesReady = false
    private val templateKeys = ArrayList<Pair<Regex, RwItem>>()
    private val templateSections = ArrayList<Pair<Regex, RwItem>>()
    @Volatile private var catalogCache: List<RwCatalogGroup>? = null

    private val cjkRegex = Regex("[\\u3400-\\u9fff\\uf900-\\ufaff]")

    fun hasCjk(s: String): Boolean = cjkRegex.containsMatchIn(s)

    fun ensureLoaded(context: Context) {
        sContext = context.applicationContext
        if (loaded) return
        var tsv: String? = null
        try {
            tsv = context.assets.open("rw_codes.tsv").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            // Missing asset simply disables completion.
        }
        if (tsv != null) loadTableFromTsv(tsv)
        try {
            RwFieldSpecs.ensureLoaded(context)
        } catch (_: Throwable) {
        }
    }

    /**
     * Parse the TSV code table without an Android Context. Used by [ensureLoaded]
     * and by the JVM validator regression harness (`tools/rw_selftest`).
     */
    internal fun loadTableFromTsv(tsv: String) {
        synchronized(lock) {
            if (loaded) return
            val displaySeen = HashSet<String>()
            for (line in tsv.lineSequence()) {
                if (line.isEmpty()) continue
                val c = line.split('\t')
                if (c.size < 7) continue
                val item = RwItem(
                    kind = c[0],
                    code = c[1],
                    insert = c[2],
                    cursor = c[3].toIntOrNull() ?: c[2].length,
                    trans = c[4],
                    type = c[5],
                    desc = c[6],
                    scope = c.getOrElse(7) { "" }.trim(),
                )
                val displayKey = item.kind + "\u0000" + item.code.lowercase()
                val firstDisplay = displaySeen.add(displayKey)
                if (firstDisplay) all.add(item)
                when (item.kind) {
                    "s" -> {
                        val inner = item.code.removePrefix("[").removeSuffix("]").lowercase()
                        if (!sectionExact.containsKey(inner)) {
                            sections.add(item)
                            sectionExact[inner] = item
                        }
                    }
                    "k" -> {
                        allKeys.add(item)
                        keyExact.getOrPut(item.code.lowercase()) { ArrayList() }.add(item)
                        if (firstDisplay) codeItems.add(item)
                    }
                    "e" -> {
                        if (firstDisplay) {
                            codeItems.add(item)
                            val lc = item.code.lowercase()
                            exprExact[lc] = item
                            exprBase[lc.removeSuffix("()")] = item
                        }
                    }
                    else -> {
                        if (firstDisplay) codeItems.add(item)
                    }
                }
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

    /**
     * Code table grouped by `[section]` for the right-side panel. Scoped keys are
     * assigned to every section template in their scope (leg_#/arm_# and
     * action_NAME/hiddenAction_NAME are merged into one group each); global
     * logic expressions, special values and unscoped keys become the trailing
     * `isGlobal` groups.
     */
    fun catalogGroups(): List<RwCatalogGroup> {
        ensureLoadedSafe()
        catalogCache?.let { return it }
        synchronized(lock) {
            catalogCache?.let { return it }
            val out = ArrayList<RwCatalogGroup>(32)
            val aliasDefs = listOf(
                Triple("action_hidden", listOf("action_name", "hiddenaction_name"), "[action_NAME] / [hiddenAction_NAME]"),
                Triple("leg_arm", listOf("leg_#", "arm_#"), "[leg_#] / [arm_#]"),
            )
            val aliasByInner = HashMap<String, String>()
            val aliasInners = HashMap<String, List<String>>()
            val aliasTitles = HashMap<String, String>()
            for ((id, inners, title) in aliasDefs) {
                aliasInners[id] = inners
                aliasTitles[id] = title
                for (inner in inners) aliasByInner[inner] = id
            }
            val emitted = HashSet<String>()
            for (sec in sections) {
                val inner = sec.code.removePrefix("[").removeSuffix("]").lowercase()
                val aliasId = aliasByInner[inner]
                if (aliasId != null) {
                    if (!emitted.add(aliasId)) continue
                    val inners = aliasInners[aliasId] ?: listOf(inner)
                    val items = allKeys.filter { key ->
                        val tokens = key.scope.split('|').map { it.trim().lowercase() }
                        tokens.any { it in inners }
                    }
                    out.add(
                        RwCatalogGroup(
                            id = aliasId,
                            title = aliasTitles[aliasId] ?: sec.code,
                            subtitle = sec.trans,
                            hint = sec.desc,
                            items = items,
                        )
                    )
                } else {
                    if (!emitted.add(inner)) continue
                    val items = allKeys.filter { key ->
                        key.scope.split('|').any { it.trim().equals(inner, ignoreCase = true) }
                    }
                    out.add(
                        RwCatalogGroup(
                            id = inner,
                            title = sec.code,
                            subtitle = sec.trans,
                            hint = sec.desc,
                            items = items,
                        )
                    )
                }
            }
            val logic = all.filter { it.kind == "e" }
            val values = all.filter { it.kind == "v" }
            val common = allKeys.filter { it.scope.isBlank() }
            if (logic.isNotEmpty()) {
                out.add(
                    RwCatalogGroup(
                        id = "global_logic",
                        title = "逻辑表达式",
                        subtitle = "通用",
                        hint = "所有节均可使用的条件 / 函数 / 变量",
                        items = logic,
                        isGlobal = true,
                    )
                )
            }
            if (values.isNotEmpty()) {
                out.add(
                    RwCatalogGroup(
                        id = "global_values",
                        title = "特殊值",
                        subtitle = "通用",
                        hint = "特殊关键字",
                        items = values,
                        isGlobal = true,
                    )
                )
            }
            if (common.isNotEmpty()) {
                out.add(
                    RwCatalogGroup(
                        id = "global_common",
                        title = "通用键",
                        subtitle = "通用",
                        hint = "任意节均可使用的特殊键",
                        items = common,
                        isGlobal = true,
                    )
                )
            }
            catalogCache = out
            return out
        }
    }

    /** Special value keywords from the table (IGNORE / reclaim / repair / setRally …). */
    fun specialValues(): Set<String> {
        ensureLoadedSafe()
        return all.asSequence().filter { it.kind == "v" }.map { it.code.lowercase() }.toSet()
    }

    // ----------------------------------------------------------------- lookups

    /**
     * Look up a property key by exact name or by table placeholder pattern.
     * When [section] is supplied (bracket-less section name such as `effect_x`
     * or `action_build`), entries declared for that section win over entries
     * from other sections. Keys without a section match are used as fallback.
     */
    fun lookupKey(key: String, section: String? = null): RwItem? {
        ensureLoadedSafe()
        val k = key.lowercase()
        val exact = keyExact[k]
        if (!exact.isNullOrEmpty()) {
            if (!section.isNullOrBlank()) {
                val sec = section.lowercase()
                exact.firstOrNull { it.scope.isNotBlank() && scopeMatches(it.scope, sec) }?.let { return it }
            }
            exact.firstOrNull { it.scope.isBlank() }?.let { return it }
            return exact[0]
        }
        ensureTemplates()
        if (!section.isNullOrBlank()) {
            val sec = section.lowercase()
            for ((re, item) in templateKeys) {
                if (item.scope.isNotBlank() && scopeMatches(item.scope, sec) && re.matches(k)) return item
            }
        }
        for ((re, item) in templateKeys) {
            if (re.matches(k)) return item
        }
        return null
    }

    private fun scopeMatches(scope: String, sectionLower: String): Boolean {
        for (part in scope.split('|')) {
            val p = part.trim().lowercase()
            if (p.isNotEmpty() && templateRegex(p).matches(sectionLower)) return true
        }
        return false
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
                // `effect#_[time]（#处可以为空）` in the code table: the index is optional.
                val optional = template.regionMatches(0, "effect#_", 0, 8, ignoreCase = true)
                sb.append(if (optional) "\\d*" else "\\d+")
                i++
                continue
            }
            if (template.regionMatches(i, "NAME", 0, 4, ignoreCase = true)) {
                sb.append(".*")
                i += 4
                continue
            }
            if (template.regionMatches(i, "TYPE", 0, 4, ignoreCase = true)) {
                sb.append(".*")
                i += 4
                continue
            }
            if (template.regionMatches(i, "name", 0, 4, ignoreCase = true) &&
                (i == 0 || template[i - 1] == '_')
            ) {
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
            for (item in allKeys) {
                if (hasPlaceholder(item.code)) {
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
