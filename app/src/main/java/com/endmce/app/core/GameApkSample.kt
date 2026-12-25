package com.endmce.app.core

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Persistent backup sample of the Rusted Warfare game APK.
 *
 * `CORE:` / `SHARED:` mod references live inside the game installation package
 * (`assets/units/…` / `assets/units/shared/…`). Jumping to such images (and the
 * INI unit preview) is only allowed while this sample exists; the sample is a
 * read-only copy kept in app-private storage so mods can be inspected without
 * the game installed or with Android/data restrictions.
 */
object GameApkSample {
    private const val PREFS = "endmce_prefs"
    private const val KEY = "gameApkSamplePath"
    private const val DIR = "game_sources"
    private const val KEEP_MAX = 2

    fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, DIR)
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Current game APK sample, or null when none has been backed up. */
    fun latest(ctx: Context): File? {
        val p = prefs(ctx).getString(KEY, null)
        if (!p.isNullOrBlank()) {
            val f = File(p)
            if (f.isFile && f.length() > 0L && f.name.endsWith(".apk", true)) return f
        }
        val newest = dir(ctx).listFiles { f ->
            f.isFile && f.length() > 0L && f.name.endsWith(".apk", true) && !f.name.startsWith(".tmp")
        }?.maxByOrNull { it.lastModified() }
        if (newest != null) setLatest(ctx, newest)
        return newest
    }

    fun has(ctx: Context): Boolean = latest(ctx) != null

    /** True when [path] is the sample APK itself or an archive entry virtual path inside it. */
    fun isSamplePath(ctx: Context, path: String): Boolean {
        val s = latest(ctx) ?: return false
        return path == s.absolutePath || path.startsWith(s.absolutePath + ArchiveFs.SEP)
    }

    /** Validate that [file] looks like the Rusted Warfare APK (units assets + manifest). */
    fun isRwApk(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return try {
            ZipFile(file).use { zf ->
                var units = false
                var manifest = false
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val n = en.nextElement().name
                    if (n.startsWith("assets/units/")) units = true
                    if (n == "AndroidManifest.xml") manifest = true
                    if (units && manifest) return true
                }
                units && manifest
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val v = c.getString(0)
                        if (!v.isNullOrBlank()) return v
                    }
                }
        } catch (_: Throwable) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "rusted_warfare.apk"
    }

    private fun safeBase(displayName: String): String {
        var s = displayName.substringBeforeLast('.').trim()
        s = s.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(40)
        return s.ifBlank { "rusted_warfare" }
    }

    private fun copyWithDigest(ins: InputStream, out: FileOutputStream, md: MessageDigest) {
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
            out.write(buf, 0, n)
        }
    }

    private fun finalizeCopy(ctx: Context, displayName: String, write: (FileOutputStream, MessageDigest) -> Unit): File? {
        val d = dir(ctx)
        val tmp = File(d, ".tmp_${System.nanoTime()}.apk")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(tmp).use { out ->
                write(out, md)
                out.flush()
                out.fd.sync()
            }
            if (tmp.length() <= 0L || !isRwApk(tmp)) {
                tmp.delete()
                return null
            }
            val hash = md.digest().joinToString("") { "%02x".format(it) }.take(12)
            val dst = File(d, "${safeBase(displayName)}_${hash}.apk")
            if (dst.isFile && dst.length() == tmp.length()) {
                tmp.delete()
            } else {
                if (dst.exists()) dst.delete()
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, true)
                    tmp.delete()
                }
            }
            setLatest(ctx, dst)
            prune(ctx, dst)
            return dst
        } catch (_: Throwable) {
            try { tmp.delete() } catch (_: Throwable) { }
            return null
        }
    }

    /** Copy a SAF-selected APK into the persistent sample; returns null when it is not a RW APK. */
    fun saveUri(ctx: Context, uri: Uri): File? {
        val name = displayName(ctx, uri)
        return finalizeCopy(ctx, name) { out, md ->
            val ins = ctx.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取安装包")
            ins.use { copyWithDigest(it, out, md) }
        }
    }

    /** Copy an existing local APK file into the persistent sample. */
    fun saveFile(ctx: Context, src: File, displayName: String = src.name): File? {
        if (!src.isFile || src.length() <= 0L) return null
        return finalizeCopy(ctx, displayName) { out, md ->
            src.inputStream().use { copyWithDigest(it, out, md) }
        }
    }

    fun clear(ctx: Context) {
        try {
            prefs(ctx).edit().remove(KEY).apply()
        } catch (_: Throwable) {
        }
        try {
            dir(ctx).listFiles()?.forEach { f ->
                if (f.isFile) f.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun setLatest(ctx: Context, f: File) {
        try {
            prefs(ctx).edit().putString(KEY, f.absolutePath).apply()
        } catch (_: Throwable) {
        }
    }

    private fun prune(ctx: Context, keep: File) {
        try {
            val files = dir(ctx).listFiles { f ->
                f.isFile && f.name.endsWith(".apk", true) && !f.name.startsWith(".tmp")
            }?.sortedByDescending { it.lastModified() } ?: return
            var kept = 0
            for (f in files) {
                if (f.absolutePath == keep.absolutePath) {
                    kept++
                    continue
                }
                if (kept < KEEP_MAX) {
                    kept++
                } else {
                    f.delete()
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun formatSize(bytes: Long): String =
        if (bytes >= 1024L * 1024L) String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        else String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
}
