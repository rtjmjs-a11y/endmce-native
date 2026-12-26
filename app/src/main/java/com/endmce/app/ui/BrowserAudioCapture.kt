package com.endmce.app.ui

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import com.endmce.app.audio.AudioConvert
import com.endmce.app.core.PrivilegedFs
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 网页中正在播放的音频信息（由 BrowserHub 注入脚本上报）。 */
data class BrowserAudioPlay(
    val url: String,
    val title: String,
    val durationMs: Long = 0L,
)

data class BrowserAudioCaptureResult(
    val ok: Boolean,
    val file: File? = null,
    val message: String = "",
)

/**
 * aigei 网页音效捕获：下载当前正在播放的音源 → 校验 → 自动转为 OGG (Opus 128kbps 立体声)
 * → 写入用户选择的导出文件夹。
 */
object BrowserAudioCapture {
    private const val PREF = "endmce_browser_capture"
    private const val KEY_DIR = "export_dir"

    fun defaultExportDir(): File =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    fun loadExportDir(ctx: Context): File {
        val p = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val path = p.getString(KEY_DIR, "") ?: ""
        if (path.isNotBlank()) {
            val f = File(path)
            if (f.isDirectory) return f
        }
        return defaultExportDir()
    }

    fun saveExportDir(ctx: Context, dir: File) {
        try {
            ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putString(KEY_DIR, dir.absolutePath).apply()
        } catch (_: Throwable) {
        }
    }

    private fun sanitizeName(raw: String): String {
        var s = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_").trim('.', ' ')
        if (s.isEmpty()) s = "sound"
        if (s.length > 80) s = s.substring(0, 80).trim()
        return s.ifEmpty { "sound" }
    }

    private fun stemFromUrlOrTitle(play: BrowserAudioPlay): String {
        try {
            val path = Uri.parse(play.url).path ?: ""
            val name = path.substringAfterLast('/').trim()
            if (name.isNotEmpty()) {
                val stem = name.substringBeforeLast('.', name)
                val decoded = try {
                    URLDecoder.decode(stem, "UTF-8")
                } catch (_: Throwable) {
                    stem
                }
                if (decoded.isNotBlank() && !decoded.matches(Regex("^[0-9a-fA-F]{16,}$"))) {
                    return sanitizeName(decoded)
                }
            }
        } catch (_: Throwable) {
        }
        val t = play.title.trim()
        if (t.isNotEmpty()) return sanitizeName(t)
        return "sound_" + System.currentTimeMillis()
    }

    private fun uniqueTarget(dir: File, base: String, ext: String): File {
        var f = File(dir, "$base.$ext")
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i).$ext")
            i++
        }
        return f
    }

    private fun downloadHttp(
        referer: String,
        url: String,
        dest: File,
        onProgress: (Int) -> Unit,
    ): Long {
        var current = url
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", BrowserHub.currentUserAgent())
                setRequestProperty("Accept", "*/*")
                if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                try {
                    android.webkit.CookieManager.getInstance().getCookie(current)?.let {
                        if (it.isNotBlank()) setRequestProperty("Cookie", it)
                    }
                } catch (_: Throwable) {
                }
            }
            val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                conn.disconnect()
                throw IllegalStateException("无法连接音频地址：${t.message ?: "网络错误"}")
            }
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || redirects++ > 6) throw IllegalStateException("音频地址重定向失败")
                current = URL(URL(current), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("音频下载失败（HTTP $code）")
            }
            val total = try {
                conn.contentLengthLong
            } catch (_: Throwable) {
                -1L
            }
            var read = 0L
            conn.inputStream.use { ins ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    var lastPct = -1
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = ((read * 25L) / total).toInt().coerceIn(0, 25)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            conn.disconnect()
            if (read <= 0L) throw IllegalStateException("音频内容为空")
            return read
        }
    }

    suspend fun capture(
        ctx: Context,
        pageUrl: String,
        play: BrowserAudioPlay,
        destDir: File,
        onProgress: (Int) -> Unit,
    ): BrowserAudioCaptureResult = withContext(Dispatchers.IO) {
        val main = Handler(Looper.getMainLooper())
        var lastPct = -1
        val report: (Int) -> Unit = { p ->
            val v = p.coerceIn(0, 100)
            if (v != lastPct) {
                lastPct = v
                main.post { onProgress(v) }
            }
        }
        val cacheDir = File(ctx.cacheDir, "webcapture").apply { mkdirs() }
        val stamp = System.nanoTime()
        val srcTmp = File(cacheDir, "cap_${stamp}.bin")
        val outTmp = File(cacheDir, "cap_${stamp}.ogg")
        try {
            if (!destDir.isDirectory) {
                val ok = try {
                    destDir.mkdirs()
                } catch (_: Throwable) {
                    false
                }
                if (!ok && !destDir.isDirectory) {
                    return@withContext BrowserAudioCaptureResult(false, message = "导出文件夹不存在：${destDir.absolutePath}")
                }
            }
            report(1)
            val raw = play.url.trim()
            if (raw.isEmpty()) return@withContext BrowserAudioCaptureResult(false, message = "没有可捕获的音频地址")
            val jsBytes: ByteArray? = when {
                raw.startsWith("blob:", true) || raw.startsWith("data:", true) -> BrowserHub.fetchAudioViaJs(raw)
                else -> null
            }
            if (jsBytes != null) {
                srcTmp.writeBytes(jsBytes)
                report(25)
            } else if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
                downloadHttp(pageUrl, raw, srcTmp) { p -> report(p) }
            } else if (raw.startsWith("file://", true)) {
                val f = File(Uri.parse(raw).path ?: throw IllegalStateException("无效音频地址"))
                if (!f.isFile) return@withContext BrowserAudioCaptureResult(false, message = "音频文件不存在")
                f.copyTo(srcTmp, overwrite = true)
                report(25)
            } else {
                return@withContext BrowserAudioCaptureResult(false, message = "不支持的音频地址")
            }
            val probe = try {
                AudioConvert.probe(srcTmp, "capture.mp3")
            } catch (t: Throwable) {
                return@withContext BrowserAudioCaptureResult(false, message = "捕获内容不是有效音频：${t.message ?: "未知错误"}")
            }
            report(30)
            AudioConvert.toOgg(srcTmp, outTmp, 128, 0) { p ->
                report(30 + (p.coerceIn(0, 100) * 65) / 100)
            }
            val ogg = outTmp.readBytes()
            if (ogg.isEmpty()) return@withContext BrowserAudioCaptureResult(false, message = "OGG 转换结果为空")
            val target = uniqueTarget(destDir, stemFromUrlOrTitle(play), "ogg")
            val targetPath = target.absolutePath
            try {
                if (PrivilegedFs.isRestricted(destDir.absolutePath) || PrivilegedFs.isRestricted(targetPath)) {
                    if (PrivilegedFs.mode() == null) {
                        return@withContext BrowserAudioCaptureResult(false, message = "该目录需要 Root / Shizuku 权限")
                    }
                    if (!PrivilegedFs.writeBytes(targetPath, ogg)) {
                        return@withContext BrowserAudioCaptureResult(false, message = "写入导出文件失败")
                    }
                } else {
                    target.writeBytes(ogg)
                }
            } catch (t: Throwable) {
                return@withContext BrowserAudioCaptureResult(false, message = "写入导出文件失败：${t.message ?: "无权限"}")
            }
            report(100)
            val dur = if (probe.durationMs > 0) " · ${String.format(java.util.Locale.ROOT, "%.1f", probe.durationMs / 1000.0)}s" else ""
            BrowserAudioCaptureResult(true, target, "已捕获并转换：${target.name}$dur")
        } catch (t: Throwable) {
            BrowserAudioCaptureResult(false, message = t.message ?: "捕获失败")
        } finally {
            try {
                srcTmp.delete()
            } catch (_: Throwable) {
            }
            try {
                outTmp.delete()
            } catch (_: Throwable) {
            }
        }
    }
}
