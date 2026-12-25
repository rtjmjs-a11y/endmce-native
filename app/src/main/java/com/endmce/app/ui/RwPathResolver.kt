package com.endmce.app.ui

import java.io.File
import java.util.Locale

/**
 * Resolve Rusted Warfare file references (`ROOT:…`, `CORE:…`, `SHARED:…` or a
 * plain relative/absolute path) to an existing local or archive-virtual path.
 *
 * Game semantics (decompiled 1.15):
 *  - `ROOT:<p>`  → relative to the current mod root (mod-info.txt ancestor or a
 *                  single mod folder under `units` / `mods`); falls back to an
 *                  ancestor walk for loose files outside mods.
 *  - `CORE:<p>`  → `<gameRoot>/units/<p>` (game root = ancestor containing `units`).
 *  - `SHARED:<p>`→ `<gameRoot>/units/shared/<p>`.
 *  - plain path  → relative to the current file's folder (or archive entry folder).
 *
 * Resolution is candidate-based so the caller can supply the app's layered
 * `existsPath` (shared storage + PrivilegedFs + ArchiveFs).
 */
object RwPathResolver {
    private val PREFIX_RE = Regex("^(ROOT|CORE|SHARED):(.*)$", RegexOption.IGNORE_CASE)

    data class Parsed(val prefix: String, val path: String)

    fun parseRaw(rawValue: String): Parsed? {
        var s = rawValue.trim().trim('"', '\'')
        if (s.isEmpty()) return null
        if (s.equals("NONE", true) || s.equals("IGNORE", true)) return null
        val m = PREFIX_RE.matchEntire(s)
        if (m != null) {
            val prefix = m.groupValues[1].uppercase(Locale.ROOT)
            val rel = m.groupValues[2].trim().trim('"', '\'').replace('\\', '/')
            if (rel.isEmpty()) return null
            return Parsed(prefix, rel)
        }
        return Parsed("", s.replace('\\', '/'))
    }

    fun resolve(
        currentFilePath: String,
        rawValue: String,
        exists: (String) -> Boolean,
    ): String? {
        val parsed = parseRaw(rawValue) ?: return null
        for (cand in candidates(currentFilePath, parsed, exists)) {
            try {
                if (exists(cand)) return cand
            } catch (_: Throwable) {
            }
        }
        return null
    }

    fun candidates(
        currentFilePath: String,
        parsed: Parsed,
        exists: (String) -> Boolean = { false },
    ): List<String> {
        val out = LinkedHashSet<String>()
        val cur = currentFilePath.trim()
        if (cur.isEmpty()) return emptyList()
        // Absolute paths are already self-contained.
        if (parsed.prefix.isEmpty() && (parsed.path.startsWith("/") || parsed.path.startsWith("content://"))) {
            addNormalized(out, parsed.path)
            return out.toList()
        }
        val rel = parsed.path.trimStart('/')
        if (cur.contains("!/")) {
            val idx = cur.indexOf("!/")
            val archive = cur.substring(0, idx)
            val entry = cur.substring(idx + 2).trim('/')
            val curDirEntry = entry.substringBeforeLast('/', "")
            val archiveRoot = "$archive!/"
            fun vAdd(baseEntry: String, child: String) {
                val joined = joinVirtual(baseEntry, child)
                out.add(archiveRoot + joined)
            }
            when (parsed.prefix) {
                "ROOT" -> {
                    val modRoot = findVirtualModRoot(archiveRoot, curDirEntry, exists)
                    if (modRoot != null) vAdd(modRoot, rel)
                    vAdd("", rel)
                    var d = curDirEntry
                    while (true) {
                        vAdd(d, rel)
                        if (d.isEmpty()) break
                        d = d.substringBeforeLast('/', "")
                    }
                }
                "CORE" -> {
                    vAdd("units", rel)
                    vAdd("assets/units", rel)
                }
                "SHARED" -> {
                    vAdd("units/shared", rel)
                    vAdd("assets/units/shared", rel)
                }
                else -> vAdd(curDirEntry, rel)
            }
            return out.toList()
        }

        val curDir: File? = try {
            File(cur).absoluteFile.parentFile
        } catch (_: Throwable) {
            null
        }
        when (parsed.prefix) {
            "ROOT" -> {
                // 1) true mod root (game semantics)
                val modRoot = RwUnitCatalog.findModRoot(cur)
                if (modRoot != null) addFileCandidate(out, modRoot, rel)
                // 2) compatibility fallback: file folder → ancestors
                var d: File? = curDir
                var depth = 0
                while (d != null && depth < 10) {
                    addFileCandidate(out, d, rel)
                    d = d.parentFile
                    depth++
                }
            }
            "CORE" -> {
                var d: File? = curDir
                var depth = 0
                while (d != null && depth < 10) {
                    addFileCandidate(out, File(d, "units"), rel)
                    d = d.parentFile
                    depth++
                }
            }
            "SHARED" -> {
                var d: File? = curDir
                var depth = 0
                while (d != null && depth < 10) {
                    addFileCandidate(out, File(d, "units/shared"), rel)
                    d = d.parentFile
                    depth++
                }
            }
            else -> {
                if (curDir != null) addFileCandidate(out, curDir, rel)
            }
        }
        return out.toList()
    }

    private fun findVirtualModRoot(
        archiveRoot: String,
        curDirEntry: String,
        exists: (String) -> Boolean,
    ): String? {
        var d = curDirEntry
        while (true) {
            val prefix = if (d.isEmpty()) archiveRoot else archiveRoot + d + "/"
            try {
                if (exists(prefix + "mod-info.txt") || exists(prefix + "MOD-INFO.TXT")) return d
            } catch (_: Throwable) {
            }
            if (d.isEmpty()) break
            d = d.substringBeforeLast('/', "")
        }
        return null
    }

    private fun joinVirtual(baseDir: String, rel: String): String {
        val raw = if (baseDir.isEmpty()) rel else "$baseDir/$rel"
        val parts = ArrayList<String>()
        for (p in raw.replace('\\', '/').split('/')) {
            when (p) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(p)
            }
        }
        return parts.joinToString("/")
    }

    private fun addFileCandidate(out: MutableSet<String>, base: File, rel: String) {
        try {
            out.add(File(base, rel).normalize().absolutePath)
        } catch (_: Throwable) {
        }
    }

    private fun addNormalized(out: MutableSet<String>, path: String) {
        try {
            out.add(File(path).normalize().absolutePath)
        } catch (_: Throwable) {
            out.add(path)
        }
    }
}
