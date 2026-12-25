package com.endmce.app.ui

import android.content.Context
import java.util.Locale

/**
 * One field specification derived from the restored Rusted Warfare 1.15 game
 * source (`assets/rw_field_specs.tsv`, columns: scope, key, kind, arg, default).
 *
 * [kind] is the exact parser/validator semantic of the key in its section, e.g.
 * `bool` (strict true/false/1/0), `logic_bool` (logic expression), `time`
 * (seconds with optional lowercase `s`), `rate`, `float`, `int`, `color`,
 * `enum`, `unit_ref`, `turret_ref`, `projectile_ref`, `section_ref`,
 * `memory_set`, `memory_array_names`, `memories`, `logic_unit`, `rect`, …
 * For enum kinds [arg] holds the `|`-separated allowed constants; for reference
 * kinds it holds the `|`-separated section prefixes (e.g. `turret_`).
 * [default] is the cleaned source default when the game supplies a simple one.
 */
data class RwSpec(
    val scope: String,
    val key: String,
    val kind: String,
    val arg: String,
    val default: String,
)

object RwFieldSpecs {
    private val lock = Any()
    @Volatile private var loaded = false
    private val rows = ArrayList<RwSpec>(1400)
    private val byKey = HashMap<String, ArrayList<Entry>>()
    private val templateKeys = ArrayList<Entry>()

    private data class Entry(
        val spec: RwSpec,
        val keyRegex: Regex?,
        val scopeTokens: List<ScopeToken>,
        val anyScope: Boolean,
    )

    private data class ScopeToken(val raw: String, val regex: Regex?, val template: Boolean)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        var tsv: String? = null
        try {
            tsv = context.assets.open("rw_field_specs.tsv").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
        }
        if (tsv != null) loadFromTsv(tsv)
    }

    /** Parse the TSV without Android Context (used by the JVM regression harness). */
    internal fun loadFromTsv(tsv: String) {
        synchronized(lock) {
            if (loaded) return
            for (line in tsv.lineSequence()) {
                if (line.isEmpty()) continue
                val c = line.split('\t')
                if (c.size < 5) continue
                val spec = RwSpec(
                    scope = c[0].trim(),
                    key = c[1].trim(),
                    kind = c[2].trim().lowercase(Locale.ROOT),
                    arg = c[3].trim(),
                    default = c[4].trim(),
                )
                if (spec.key.isEmpty() || spec.kind.isEmpty()) continue
                rows.add(spec)
                val k = spec.key.lowercase(Locale.ROOT)
                val tokens = ArrayList<ScopeToken>()
                var anyScope = spec.scope.isEmpty()
                for (part in spec.scope.split('|')) {
                    val t = part.trim()
                    if (t.isEmpty()) {
                        anyScope = true
                        continue
                    }
                    if (t.equals("@any", true)) {
                        anyScope = true
                        continue
                    }
                    if (t.equals("any", true) && spec.kind == "section_ref") {
                        anyScope = true
                        continue
                    }
                    tokens.add(scopeToken(t))
                }
                val keyRegex = if (hasPlaceholder(spec.key)) templateRegex(spec.key) else null
                val entry = Entry(spec, keyRegex, tokens, anyScope)
                if (keyRegex != null) templateKeys.add(entry)
                byKey.getOrPut(k) { ArrayList() }.add(entry)
            }
            loaded = true
        }
    }

    private fun ensureLoadedSafe() {
        if (!loaded) {
            val ctx = RwCompletion.sContext
            if (ctx != null) ensureLoaded(ctx)
        }
    }

    fun isLoaded(): Boolean = loaded

    /**
     * Section-aware lookup. [section] is the bracket-less section name
     * (`core`, `turret_1`, `action_build`, …). Returns the most specific spec:
     * exact key in matching scope → template key in matching scope → global key.
     */
    fun lookup(section: String?, key: String): RwSpec? {
        ensureLoadedSafe()
        val k = key.lowercase(Locale.ROOT)
        val sec = section?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase(Locale.ROOT).orEmpty()
        val direct = byKey[k]
        if (sec.isEmpty()) {
            val any = direct?.firstOrNull { it.anyScope }
            if (any != null) return any.spec
            val distinctKinds = direct?.map { it.spec.kind }?.distinct().orEmpty()
            if (distinctKinds.size == 1 && direct != null && direct.isNotEmpty()) return direct[0].spec
            val tAny = templateKeys.firstOrNull { it.anyScope && (it.keyRegex == null || it.keyRegex.matches(key)) }
            if (tAny != null) return tAny.spec
            return null
        }
        val directBest = if (direct != null) bestMatch(direct, sec, key) else null
        if (directBest != null) return directBest
        if (templateKeys.isEmpty()) return null
        return bestMatch(templateKeys, sec, key)
    }

    private fun bestMatch(entries: List<Entry>, sec: String, key: String): RwSpec? {
        var best: RwSpec? = null
        var bestScore = -1
        for (e in entries) {
            var scopeMatch = e.anyScope
            var concreteMatch = false
            var templateMatch = false
            if (sec.isNotEmpty()) {
                for (t in e.scopeTokens) {
                    if (t.regex == null) {
                        if (t.raw == sec) {
                            scopeMatch = true
                            concreteMatch = true
                            break
                        }
                    } else if (t.regex.matches(sec)) {
                        scopeMatch = true
                        templateMatch = true
                    }
                }
            }
            if (!scopeMatch) continue
            if (e.keyRegex != null && !e.keyRegex.matches(key)) continue
            val exactKey = !hasPlaceholder(e.spec.key)
            val score = (if (exactKey) 8 else 0) + (if (concreteMatch) 4 else if (templateMatch) 2 else 0) +
                (if (sec.isNotEmpty() && !e.anyScope) 1 else 0)
            if (score > bestScore) {
                bestScore = score
                best = e.spec
            }
        }
        return best
    }

    /**
     * Loose lookup used for `template_*` sections (whose final target scope is only
     * known when a unit copies them): any-scope exact key first, then any key
     * template pattern such as `mutatorX_*` regardless of section scope.
     */
    fun lookupAnyScope(key: String): RwSpec? {
        ensureLoadedSafe()
        val k = key.lowercase(Locale.ROOT)
        byKey[k]?.firstOrNull()?.let { return it.spec }
        for (e in templateKeys) {
            val r = e.keyRegex
            if (r != null && r.matches(key)) return e.spec
        }
        return null
    }

    /** All loaded specs in table order (debug / tests). */
    fun all(): List<RwSpec> {
        ensureLoadedSafe()
        return rows
    }

    private fun hasPlaceholder(code: String): Boolean =
        code.contains('[') || code.contains('#') || code.contains("NAME") || code.contains("TYPE") ||
            code.contains("mutatorX_", ignoreCase = true)

    private fun scopeToken(raw: String): ScopeToken {
        val template = hasPlaceholder(raw)
        val lower = raw.lowercase(Locale.ROOT)
        return ScopeToken(lower, if (template) templateRegex(raw) else null, template)
    }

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
            if (template.regionMatches(i, "mutatorX_", 0, 9, ignoreCase = true)) {
                sb.append("mutator[^_]*_")
                i += 9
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
            sb.append(Regex.escape(c.toString()))
            i++
        }
        sb.append("$")
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }
}
