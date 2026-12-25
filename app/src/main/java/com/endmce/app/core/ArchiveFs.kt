package com.endmce.app.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Virtual filesystem for `.rwmod` / `.zip` archives.
 *
 * A virtual path is written as `<archive path>!/<entry path>` (the archive root
 * is `<archive path>!/`). Editing an entry rewrites the archive atomically and
 * keeps the previous bytes as `<entry>.bak` inside the same archive.
 */
object ArchiveFs {
    private val lock = Any()
    const val SEP = "!/"

    fun isArchiveFileName(name: String): Boolean {
        val n = name.lowercase()
        // .apk is browsable/readable like MT Manager (archive contents + DEX viewer);
        // all mutation entry points reject .apk via isReadOnlyArchive().
        return n.endsWith(".rwmod") || n.endsWith(".zip") || n.endsWith(".apk")
    }

    fun isArchiveFile(path: String): Boolean = !path.contains(SEP) && isArchiveFileName(path)

    fun isVirtual(path: String): Boolean = path.contains(SEP)

    fun split(path: String): Pair<String, String> {
        val i = path.indexOf(SEP)
        if (i < 0) return Pair(path, "")
        val archive = path.substring(0, i)
        val entry = norm(path.substring(i + SEP.length)).trim('/')
        return Pair(archive, entry)
    }

    fun archiveOf(path: String): String = split(path).first

    fun entryOf(path: String): String = split(path).second

    private fun norm(name: String): String = name.replace('\\', '/').trimStart('/')

    private fun describe(archivePath: String, entry: String, isDir: Boolean, size: Long, modified: Long): RemoteEntry {
        val vp = if (entry.isEmpty()) "$archivePath$SEP" else "$archivePath$SEP$entry"
        val nm = if (entry.isEmpty()) File(archivePath).name else entry.substringAfterLast('/')
        return RemoteEntry(vp, nm, isDir, size, modified)
    }

    fun list(archivePath: String, dirEntry: String): List<RemoteEntry>? {
        val file = File(archivePath)
        if (!file.isFile) return null
        val dirNorm = dirEntry.trim('/')
        val prefix = if (dirNorm.isEmpty()) "" else "$dirNorm/"
        val dirs = LinkedHashMap<String, RemoteEntry>()
        val files = LinkedHashMap<String, RemoteEntry>()
        try {
            ZipFile(file).use { zf ->
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    val rawName = norm(e.name)
                    if (rawName.isEmpty()) continue
                    val isDirEntry = e.isDirectory || rawName.endsWith("/")
                    val clean = rawName.trimEnd('/')
                    if (!clean.startsWith(prefix)) continue
                    val rel = clean.substring(prefix.length)
                    if (rel.isEmpty()) continue
                    val slash = rel.indexOf('/')
                    if (slash >= 0) {
                        val seg = rel.substring(0, slash)
                        if (seg.isNotEmpty() && !dirs.containsKey(seg)) {
                            val childEntry = if (dirNorm.isEmpty()) seg else "$dirNorm/$seg"
                            dirs[seg] = describe(archivePath, childEntry, true, 0L, e.time)
                        }
                    } else if (isDirEntry) {
                        if (!dirs.containsKey(rel)) {
                            val childEntry = if (dirNorm.isEmpty()) rel else "$dirNorm/$rel"
                            dirs[rel] = describe(archivePath, childEntry, true, 0L, e.time)
                        }
                    } else {
                        val childEntry = if (dirNorm.isEmpty()) rel else "$dirNorm/$rel"
                        files[rel] = describe(archivePath, childEntry, false, e.size, e.time)
                    }
                }
            }
        } catch (t: Throwable) {
            return null
        }
        val out = ArrayList<RemoteEntry>(dirs.size + files.size)
        out.addAll(dirs.values)
        out.addAll(files.values)
        out.sortWith(compareBy<RemoteEntry> { !it.isDir }.thenBy { it.name.lowercase() })
        return out
    }

    /** List entries for a virtual path (or archive root path). */
    fun listPath(path: String): List<RemoteEntry>? {
        if (!isVirtual(path)) {
            if (!isArchiveFile(path)) return null
            return list(path, "")
        }
        val (archive, entry) = split(path)
        return list(archive, entry)
    }

    fun readEntry(archivePath: String, entry: String): ByteArray? {
        val target = entry.trim('/')
        if (target.isEmpty()) return null
        try {
            ZipFile(File(archivePath)).use { zf ->
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (!e.isDirectory && norm(e.name).trimEnd('/') == target) {
                        return zf.getInputStream(e).use { it.readBytes() }
                    }
                }
            }
        } catch (t: Throwable) {
        }
        return null
    }

    fun read(path: String): ByteArray? {
        val (archive, entry) = split(path)
        return readEntry(archive, entry)
    }

    fun stat(archivePath: String, entry: String): RemoteEntry? {
        val target = entry.trim('/')
        val archiveFile = File(archivePath)
        if (target.isEmpty()) {
            if (!archiveFile.isFile) return null
            return describe(archivePath, "", true, archiveFile.length(), archiveFile.lastModified())
        }
        return try {
            ZipFile(archiveFile).use { zf ->
                var foundDir = false
                var dirTime = 0L
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    val raw = norm(e.name)
                    val clean = raw.trimEnd('/')
                    if (!e.isDirectory && clean == target) {
                        return describe(archivePath, target, false, e.size, e.time)
                    }
                    if (raw.endsWith("/") && clean == target) {
                        foundDir = true
                        dirTime = e.time
                    }
                    if (raw.startsWith("$target/")) {
                        foundDir = true
                        if (dirTime == 0L) dirTime = e.time
                    }
                }
                if (foundDir) describe(archivePath, target, true, 0L, dirTime) else null
            }
        } catch (t: Throwable) {
            null
        }
    }

    fun exists(path: String): Boolean {
        if (!isVirtual(path)) return isArchiveFile(path) && File(path).isFile
        val (archive, entry) = split(path)
        return stat(archive, entry) != null
    }

    fun isDir(path: String): Boolean {
        if (!isVirtual(path)) return false
        val (archive, entry) = split(path)
        return stat(archive, entry)?.isDir == true
    }

    private fun isReadOnlyArchive(archivePath: String): Boolean =
        archivePath.endsWith(".apk", ignoreCase = true)

    private fun repack(
        archivePath: String,
        mapName: (String) -> String?,
        extras: (ZipOutputStream) -> Unit,
    ): Boolean {
        if (isReadOnlyArchive(archivePath)) return false
        synchronized(lock) {
            val archive = File(archivePath)
            if (!archive.isFile) return false
            val tmp = File(archive.parentFile, archive.name + ".tmp_${System.nanoTime()}")
            try {
                ZipFile(archive).use { zf ->
                    ZipOutputStream(tmp.outputStream().buffered()).use { zos ->
                        val en = zf.entries()
                        while (en.hasMoreElements()) {
                            val e = en.nextElement()
                            val nn = mapName(e.name) ?: continue
                            val ne = ZipEntry(nn)
                            if (e.time >= 0) ne.time = e.time
                            zos.putNextEntry(ne)
                            if (!e.isDirectory) {
                                zf.getInputStream(e).use { it.copyTo(zos) }
                            }
                            zos.closeEntry()
                        }
                        extras(zos)
                    }
                }
                if (archive.exists()) archive.delete()
                if (!tmp.renameTo(archive)) {
                    tmp.copyTo(archive, overwrite = true)
                    tmp.delete()
                }
                return true
            } catch (t: Throwable) {
                try {
                    tmp.delete()
                } catch (e: Throwable) {
                }
                return false
            }
        }
    }

    private fun putEntry(zos: ZipOutputStream, name: String, data: ByteArray?, time: Long) {
        val ne = ZipEntry(name)
        ne.time = if (time > 0) time else System.currentTimeMillis()
        zos.putNextEntry(ne)
        if (data != null) zos.write(data)
        zos.closeEntry()
    }

    /**
     * Write/replace one archive entry. When [backup] is true the previous
     * content is kept as `<entry>.bak` inside the archive.
     */
    fun writeEntry(archivePath: String, entry: String, data: ByteArray, backup: Boolean = true): Boolean {
        if (isReadOnlyArchive(archivePath)) return false
        val target = norm(entry).trim('/')
        if (target.isEmpty()) return false
        val bak = "$target.bak"
        val old = if (backup) readEntry(archivePath, target) else null
        return repack(archivePath, { n ->
            val nn = norm(n).trimEnd('/')
            if (nn == target || (backup && nn == bak)) null else n
        }) { zos ->
            if (backup && old != null && old.isNotEmpty()) {
                putEntry(zos, bak, old, System.currentTimeMillis())
            }
            putEntry(zos, target, data, System.currentTimeMillis())
        }
    }

    fun createEntry(archivePath: String, entry: String, isDir: Boolean): Boolean {
        if (isReadOnlyArchive(archivePath)) return false
        val target = norm(entry).trim('/')
        if (target.isEmpty()) return false
        if (exists("$archivePath$SEP$target")) return false
        return repack(archivePath, { n -> n }) { zos ->
            putEntry(zos, if (isDir) "$target/" else target, ByteArray(0), System.currentTimeMillis())
        }
    }

    fun deleteEntry(archivePath: String, entry: String): Boolean {
        if (isReadOnlyArchive(archivePath)) return false
        val target = norm(entry).trim('/')
        if (target.isEmpty()) return false
        return repack(archivePath, { n ->
            val clean = norm(n).trimEnd('/')
            if (clean == target || clean.startsWith("$target/") || clean == "$target.bak") null else n
        }, {})
    }

    fun renameEntry(archivePath: String, oldEntry: String, newEntry: String): Boolean {
        if (isReadOnlyArchive(archivePath)) return false
        val oldT = norm(oldEntry).trim('/')
        val newT = norm(newEntry).trim('/')
        if (oldT.isEmpty() || newT.isEmpty() || oldT == newT) return false
        if (exists("$archivePath$SEP$newT")) return false
        return repack(archivePath, { n ->
            val raw = norm(n)
            val isDirEntry = raw.endsWith("/")
            val clean = raw.trimEnd('/')
            when {
                clean == oldT -> if (isDirEntry) "$newT/" else newT
                clean == "$oldT.bak" -> "$newT.bak"
                clean.startsWith("$oldT/") -> newT + clean.substring(oldT.length) + (if (isDirEntry) "/" else "")
                else -> n
            }
        }, {})
    }
}
