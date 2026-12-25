package com.endmce.app.ui

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * Unit-name catalog for the 「待填入」 assistant on unit-type fields.
 *
 *  - 原版单位: 121 vanilla unit names shipped with Rusted Warfare 1.15
 *    (`assets/rw_units.tsv`, extracted from the game's assets/units).
 *  - 模组单位: units defined by `.ini` files inside the **current mod folder**
 *    (detected from the edited file path: nearest ancestor with mod-info.txt,
 *    or a single mod folder directly under `rustedWarfare/units|mods`).
 *
 * The mod folder scan is cached by root directory mtime; [invalidateModCache]
 * is called after saving so renamed/added units are picked up.
 */
object RwUnitCatalog {
    private val lock = Any()
    @Volatile private var vanillaLoaded = false
    private val vanilla = ArrayList<String>()
    private val modCache = HashMap<String, ModCacheEntry>()

    private data class ModCacheEntry(val rootMtime: Long, val names: List<String>)

    data class UnitGroup(val label: String, val units: List<String>)

    fun ensureLoaded(context: Context) {
        if (vanillaLoaded) return
        synchronized(lock) {
            if (vanillaLoaded) return
            try {
                context.assets.open("rw_units.tsv").bufferedReader(Charsets.UTF_8).useLines { seq ->
                    for (raw in seq) {
                        val n = raw.trim()
                        if (n.isEmpty() || n.startsWith("#")) continue
                        if (vanilla.none { it.equals(n, ignoreCase = true) }) vanilla.add(n)
                    }
                }
            } catch (_: Throwable) {
                // Missing asset simply leaves the vanilla list empty.
            }
            vanillaLoaded = true
        }
    }

    fun vanillaUnits(): List<String> = synchronized(lock) { vanilla.toList() }

    fun invalidateModCache() {
        synchronized(lock) { modCache.clear() }
    }

    /** Add vanilla names without a Context (used by JVM regression tests). */
    internal fun loadVanillaForTest(names: List<String>) {
        synchronized(lock) {
            vanilla.clear()
            for (n in names) {
                val t = n.trim()
                if (t.isNotEmpty() && vanilla.none { it.equals(t, true) }) vanilla.add(t)
            }
            vanillaLoaded = true
        }
    }

    /** Locate the current mod folder for [filePath], or null when outside a mod folder. */
    fun findModRoot(filePath: String?): File? {
        if (filePath.isNullOrBlank()) return null
        var p = filePath
        if (p.startsWith("content://")) return null
        val bang = p.indexOf("!/")
        if (bang >= 0) p = p.substring(0, bang)
        val self = try {
            File(p).absoluteFile
        } catch (_: Throwable) {
            return null
        }
        var cur: File? = self.parentFile
        var fallback: File? = null
        var depth = 0
        while (cur != null && depth < 12) {
            if (cur.isDirectory) {
                if (hasModInfo(cur)) return cur
                val parent = cur.parentFile
                if (fallback == null && parent != null &&
                    (parent.name.equals("units", ignoreCase = true) || parent.name.equals("mods", ignoreCase = true))
                ) {
                    fallback = cur
                }
            }
            cur = cur.parentFile
            depth++
        }
        return fallback
    }

    private fun hasModInfo(dir: File): Boolean {
        return try {
            if (File(dir, "mod-info.txt").isFile) return true
            dir.listFiles()?.any { it.isFile && it.name.equals("mod-info.txt", ignoreCase = true) } == true
        } catch (_: Throwable) {
            false
        }
    }

    /** All unit names found in the current mod folder (sorted, cached). */
    fun modUnits(filePath: String?): List<String> {
        val root = findModRoot(filePath) ?: return emptyList()
        val rootPath = try {
            root.absolutePath
        } catch (_: Throwable) {
            return emptyList()
        }
        val mtime = try {
            root.lastModified()
        } catch (_: Throwable) {
            0L
        }
        synchronized(lock) {
            val hit = modCache[rootPath]
            if (hit != null && hit.rootMtime == mtime) return hit.names
        }
        val names = scanModUnits(root)
        synchronized(lock) { modCache[rootPath] = ModCacheEntry(mtime, names) }
        return names
    }

    private fun scanModUnits(root: File): List<String> {
        val out = LinkedHashSet<String>()
        var files = 0
        val maxFiles = 2000
        fun visit(dir: File, depth: Int) {
            if (depth > 8 || files >= maxFiles) return
            val list = try {
                dir.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return
            val sorted = list.sortedBy { it.name.lowercase(Locale.ROOT) }
            for (f in sorted) {
                if (files >= maxFiles) return
                val name = f.name
                if (name.startsWith(".")) continue
                val isDir = try {
                    f.isDirectory
                } catch (_: Throwable) {
                    false
                }
                if (isDir) {
                    visit(f, depth + 1)
                    continue
                }
                if (!name.endsWith(".ini", ignoreCase = true)) continue
                if (name.endsWith(".bak", ignoreCase = true)) continue
                val len = try {
                    f.length()
                } catch (_: Throwable) {
                    0L
                }
                if (len <= 0L || len > 2_000_000L) continue
                files++
                parseUnitName(f)?.let { if (!it.equals("IGNORE", true)) out.add(it) }
            }
        }
        visit(root, 0)
        return out.toList().sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun parseUnitName(file: File): String? {
        return try {
            var section = ""
            var name: String? = null
            var dontLoad = false
            file.bufferedReader(Charsets.UTF_8).useLines { seq ->
                var guard = 0
                for (raw in seq) {
                    if (++guard > 40_000) break
                    val line = raw.removeSuffix("\r")
                    val s = line.trim()
                    if (s.isEmpty() || s.startsWith("#") || s.startsWith(";") || s.startsWith("//")) continue
                    if (s.startsWith("[") && s.contains("]")) {
                        val end = s.indexOf(']')
                        if (end > 1) section = s.substring(1, end).trim().lowercase(Locale.ROOT)
                        continue
                    }
                    if (section != "core") continue
                    val colon = line.indexOf(':')
                    val eq = line.indexOf('=')
                    val sep = when {
                        colon >= 0 && (eq < 0 || colon < eq) -> colon
                        eq >= 0 -> eq
                        else -> -1
                    }
                    if (sep <= 0) continue
                    val key = line.substring(0, sep).trim().lowercase(Locale.ROOT)
                    var value = line.substring(sep + 1).trim()
                    val hash = value.indexOf('#')
                    if (hash >= 0) value = value.substring(0, hash).trim()
                    if (value.length >= 2 &&
                        ((value.startsWith("\"") && value.endsWith("\"")) ||
                            (value.startsWith("'") && value.endsWith("'")))
                    ) {
                        value = value.substring(1, value.length - 1).trim()
                    }
                    when (key) {
                        "name" -> name = value
                        "dont_load" -> dontLoad = value.equals("true", true) || value == "1"
                    }
                }
            }
            if (dontLoad) null else name?.takeIf { it.isNotEmpty() && it.length <= 120 }
        } catch (_: Throwable) {
            null
        }
    }

    /** Groups for the 「待填入」 picker: 原版单位 followed by 当前模组单位. */
    fun unitGroups(filePath: String?): List<UnitGroup> {
        val groups = ArrayList<UnitGroup>(2)
        val v = vanillaUnits()
        if (v.isNotEmpty()) groups.add(UnitGroup("原版单位", v))
        val m = modUnits(filePath)
        if (m.isNotEmpty()) groups.add(UnitGroup("模组单位", m))
        return groups
    }
}
