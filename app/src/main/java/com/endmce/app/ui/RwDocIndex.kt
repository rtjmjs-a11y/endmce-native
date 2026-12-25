package com.endmce.app.ui

import java.util.Locale

/** One key occurrence collected from the current RW document (first wins). */
data class RwSectionKey(
    val key: String,
    val value: String,
    val line: Int,
)

/** One `[section]` found in the current RW document. */
class RwSectionInfo(
    val name: String,
    val line: Int,
) {
    val keys: LinkedHashMap<String, RwSectionKey> = LinkedHashMap()
}

/** One unit memory variable defined in the current document's [core] section. */
data class RwMemoryVar(
    val name: String,
    /** Canonical ReturnType: bool / number / unit / string / boolArray / numberArray / unitArray. */
    val canonical: String,
    val rawType: String,
    val line: Int,
)

/**
 * Light-weight index of the current RW INI document, used by validation and
 * 「待填入」 to resolve references within the same file:
 *  - existing sections and their keys (`@copyFromSection`, `@copyFrom_skipThisSection`);
 *  - `turret_*` / `projectile_*` / `effect_*` / `action_*` / … section suffixes;
 *  - unit memory variables from `@memory NAME: TYPE` and `defineUnitMemory`;
 *  - `[core] name` (current unit name);
 *  - the section active at each line for section-aware key typing.
 *
 * Parsing is intentionally lenient: malformed lines are skipped here and
 * reported by [RwValidator].
 */
class RwDocIndex(
    val sections: LinkedHashMap<String, RwSectionInfo>,
    val memories: LinkedHashMap<String, RwMemoryVar>,
    val unitName: String?,
    private val lineSections: List<String>,
) {
    fun sectionAtLine(line: Int): String? =
        lineSections.getOrNull(line)?.takeIf { it.isNotEmpty() }

    fun section(name: String): RwSectionInfo? =
        sections[name.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)]

    fun sectionNames(): List<String> = sections.values.map { it.name }

    /** Sections matching any of the raw prefixes, paired with their suffix name. */
    fun sectionsWithPrefixes(prefixes: List<String>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (s in sections.values) {
            val lower = s.name.lowercase(Locale.ROOT)
            for (p in prefixes) {
                val pl = p.lowercase(Locale.ROOT)
                if (pl.isNotEmpty() && lower.startsWith(pl) && lower.length > pl.length) {
                    out.add(s.name to s.name.substring(pl.length))
                    break
                }
            }
        }
        return out
    }

    fun memoryVars(): Collection<RwMemoryVar> = memories.values

    fun memory(name: String): RwMemoryVar? = memories[name.trim().lowercase(Locale.ROOT)]

    fun memoriesOfTypes(vararg canonical: String): List<RwMemoryVar> {
        val set = canonical.toSet()
        return memories.values.filter { it.canonical in set }
    }

    /**
     * Merge referenced template/copyFrom documents for validation only:
     * sections/keys and memory variables from [extras] (in order, earlier wins)
     * are added first, then this document overrides them (source copyFrom puts
     * only missing keys from the included file, current-file keys win).
     */
    fun mergedExternal(extras: List<RwDocIndex>): RwDocIndex {
        val secs = LinkedHashMap<String, RwSectionInfo>()
        fun addSection(name: String, line: Int, keys: Map<String, RwSectionKey>, overwrite: Boolean) {
            val cur = secs[name]
            if (cur == null) {
                val info = RwSectionInfo(name, line)
                info.keys.putAll(keys)
                secs[name] = info
            } else if (overwrite) {
                for ((k, v) in keys) if (!cur.keys.containsKey(k)) cur.keys[k] = v
            } else {
                for ((k, v) in keys) if (!cur.keys.containsKey(k)) cur.keys[k] = v
            }
        }
        for (e in extras) {
            for ((name, info) in e.sections) addSection(name, info.line, info.keys, overwrite = false)
        }
        for ((name, info) in sections) addSection(name, info.line, info.keys, overwrite = true)
        val mem = LinkedHashMap<String, RwMemoryVar>()
        for (e in extras) for ((k, v) in e.memories) if (!mem.containsKey(k)) mem[k] = v
        for ((k, v) in memories) mem[k] = v
        return RwDocIndex(secs, mem, unitName, lineSections)
    }

    companion object {
        private val SECTION_RE = Regex("^\\s*\\[([^\\[\\]]*)]\\s*$")
        private val COLOR_TOKEN_RE = Regex("^#[0-9a-fA-F]{6}(?:[0-9a-fA-F]{2})?(?=\\s|$|[#])")

        fun parse(text: String): RwDocIndex {
            val clean = if (text.startsWith("\uFEFF")) text.substring(1) else text
            val lines = clean.split('\n').map { it.removeSuffix("\r") }
            val sections = LinkedHashMap<String, RwSectionInfo>()
            val memories = LinkedHashMap<String, RwMemoryVar>()
            val lineSections = ArrayList<String>(lines.size)
            var unitName: String? = null
            var section = ""
            var inCommentSection = false
            var inTriple = false

            for ((lineNo, line) in lines.withIndex()) {
                val trimmed = line.trim()
                if (inTriple) {
                    lineSections.add(section)
                    if (trimmed.contains("\"\"\"")) inTriple = false
                    continue
                }
                if (trimmed.startsWith("[")) {
                    val hash = line.indexOf('#')
                    val codeTrim = (if (hash >= 0) line.substring(0, hash) else line).trim()
                    val m = SECTION_RE.matchEntire(codeTrim)
                    if (m != null) {
                        val inner = m.groupValues[1].trim()
                        val lower = inner.lowercase(Locale.ROOT)
                        section = lower
                        inCommentSection = lower == "comment" || lower.startsWith("comment_")
                        if (inner.isNotEmpty() && !inCommentSection) {
                            sections.getOrPut(lower) { RwSectionInfo(inner, lineNo) }
                        }
                    }
                    lineSections.add(section)
                    continue
                }
                lineSections.add(section)
                if (trimmed.isEmpty() || inCommentSection) continue
                if (trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//")) continue
                if (trimmed.contains("\"\"\"")) {
                    val count = Regex("\"\"\"").findAll(trimmed).count()
                    if (count % 2 == 1) inTriple = true
                }
                if (trimmed.startsWith("'''")) continue

                val info = sections[section]
                val first = line.indexOfFirst { !it.isWhitespace() }
                if (first < 0) continue

                // @memory NAME: TYPE
                if (RwMemory.isDefineLine(line)) {
                    val def = RwMemory.parseDefineLine(line) ?: continue
                    val canon = RwMemory.canonicalType(def.type)
                    if ((section == "core" || section.startsWith("template_")) &&
                        canon != null && def.name.isNotEmpty() &&
                        RwMemory.nameError(def.name) == null && !def.type.contains(',')
                    ) {
                        val lk = def.name.lowercase(Locale.ROOT)
                        if (!memories.containsKey(lk)) {
                            memories[lk] = RwMemoryVar(def.name, canon, def.type.trim(), lineNo)
                        }
                    }
                    info?.keys?.putIfAbsent("@memory ${def.name}".lowercase(Locale.ROOT),
                        RwSectionKey("@memory ${def.name}", def.type, lineNo))
                    continue
                }

                val firstHash = line.indexOf('#', first)
                val codeLimit = if (firstHash >= 0) firstHash else line.length
                val colon = line.indexOf(':', first).let { if (it in first until codeLimit) it else -1 }
                val eq = line.indexOf('=', first).let { if (it in first until codeLimit) it else -1 }
                val sep = when {
                    colon >= 0 && (eq < 0 || colon < eq) -> colon
                    eq >= 0 -> eq
                    else -> -1
                }
                if (sep < 0) continue
                val key = line.substring(first, sep).trim()
                if (key.isEmpty()) continue
                val value = extractValue(line, sep)
                val keyLower = key.lowercase(Locale.ROOT)
                info?.keys?.putIfAbsent(keyLower, RwSectionKey(key, value, lineNo))

                if (section == "core") {
                    when (keyLower) {
                        "name" -> if (unitName == null && value.isNotEmpty()) unitName = value
                        "defineunitmemory" -> {
                            for (e in RwMemory.parseDefineEntries(value)) {
                                if (e.error != null) continue
                                val canon = RwMemory.canonicalType(e.type) ?: continue
                                val lk = e.name.lowercase(Locale.ROOT)
                                if (!memories.containsKey(lk)) {
                                    memories[lk] = RwMemoryVar(e.name, canon, e.type.trim(), lineNo)
                                }
                            }
                        }
                    }
                }
            }
            return RwDocIndex(sections, memories, unitName, lineSections)
        }

        private fun extractValue(line: String, sep: Int): String {
            var first = sep + 1
            while (first < line.length && line[first].isWhitespace()) first++
            if (first >= line.length) return ""
            if (line[first] == '#') {
                val tail = line.substring(first)
                val cm = COLOR_TOKEN_RE.find(tail)
                if (cm != null) {
                    val tokenEnd = first + cm.value.length
                    val nextHash = line.indexOf('#', tokenEnd)
                    val limit = if (nextHash >= 0) nextHash else line.length
                    return line.substring(first, limit).trim()
                }
                return ""
            }
            val hash = line.indexOf('#', first)
            val limit = if (hash >= 0) hash else line.length
            return line.substring(first, limit).trim()
        }
    }
}
