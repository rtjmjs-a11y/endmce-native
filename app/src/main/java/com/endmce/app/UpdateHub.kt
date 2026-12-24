package com.endmce.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Online update checker for endmce (same GitHub Releases flow as endpix):
 * tag check → optional APK download → system installer.
 *
 * Unlike endpix there is NO popup at all: results/status are only shown inside
 * the in-app Settings dialog. Automatic startup checks are silent too.
 */
object UpdateHub {
    private val REPO_CANDIDATES = listOf("rtjmjs-a11y/endmce-native", "rtjmjs-a11y/endmce")
    private const val PREFS = "endmce_update"

    var checking by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(-1)
        private set
    var status by mutableStateOf("点「检查更新」获取最新版本")
        private set
    var latestTag by mutableStateOf("")
        private set
    var hasUpdate by mutableStateOf(false)
        private set
    var readyToInstall by mutableStateOf(false)
        private set
    var autoCheck by mutableStateOf(true)
        private set

    private var repo = ""
    private var tag = ""
    private var apkUrl = ""
    private var expectedSize = 0L
    private var autoChecked = false
    private val main = Handler(Looper.getMainLooper())

    private fun ui(block: () -> Unit) = main.post(block)

    fun init(ctx: Context) {
        autoCheck = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("autoCheck", true)
        restore(ctx)
    }

    fun setAutoCheck(ctx: Context, value: Boolean) {
        autoCheck = value
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("autoCheck", value).apply()
    }

    private fun apkFile(ctx: Context): File {
        val dir = File(ctx.filesDir, "update")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "endmce_update.apk")
    }

    private fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "pn0"
    } catch (t: Throwable) {
        "pn0"
    }

    private fun tagNumber(t: String): Int {
        val s = t.trim().removePrefix("v").removePrefix("pn")
        return Regex("(\\d+)\\s*$").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun conn(url: String, follow: Boolean, connectMs: Int = 9000, readMs: Int = 15000): HttpURLConnection {
        val h = URL(url).openConnection() as HttpURLConnection
        h.connectTimeout = connectMs
        h.readTimeout = readMs
        h.instanceFollowRedirects = follow
        h.setRequestProperty("User-Agent", "endmce-updater")
        h.setRequestProperty("Accept", "application/vnd.github+json")
        return h
    }

    private fun latestTagViaRedirect(repoName: String): String {
        val h = conn("https://github.com/$repoName/releases/latest", false)
        return try {
            val code = h.responseCode
            if (code in 300..399) {
                val loc = h.getHeaderField("Location") ?: ""
                loc.substringAfterLast("/tag/").substringBefore('?').substringBefore('/')
            } else {
                ""
            }
        } catch (t: Throwable) {
            ""
        } finally {
            try {
                h.disconnect()
            } catch (t: Throwable) {
            }
        }
    }

    private fun latestTagViaApi(repoName: String): String {
        val h = conn("https://api.github.com/repos/$repoName/releases/latest", true)
        return try {
            if (h.responseCode !in 200..299) return ""
            val txt = h.inputStream.bufferedReader().use { it.readText() }
            Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(txt)?.groupValues?.get(1) ?: ""
        } catch (t: Throwable) {
            ""
        } finally {
            try {
                h.disconnect()
            } catch (t: Throwable) {
            }
        }
    }

    /** Find an APK asset of the release: name, download URL, size. */
    private fun findApkAsset(repoName: String, tagName: String): Triple<String, String, Long> {
        val h = conn("https://api.github.com/repos/$repoName/releases/tags/$tagName", true)
        return try {
            if (h.responseCode !in 200..299) return Triple("", "", 0L)
            val txt = h.inputStream.bufferedReader().use { it.readText() }
            // Prefer an asset that looks like endmce; otherwise the first .apk.
            val names = Regex("\"name\"\\s*:\\s*\"([^\"]+\\.apk)\"").findAll(txt).toList()
            if (names.isEmpty()) return Triple("", "", 0L)
            val chosen = names.firstOrNull { it.groupValues[1].contains("endmce", ignoreCase = true) } ?: names.first()
            val name = chosen.groupValues[1]
            val window = txt.substring(chosen.range.first, minOf(txt.length, chosen.range.last + 4000))
            val url = Regex("\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"").find(window)?.groupValues?.get(1) ?: ""
            val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(window)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            Triple(name, url, size)
        } catch (t: Throwable) {
            Triple("", "", 0L)
        } finally {
            try {
                h.disconnect()
            } catch (t: Throwable) {
            }
        }
    }

    /** Silent startup check: only updates state for the Settings dialog, never pops up. */
    fun autoCheckIfNeeded(ctx: Context) {
        if (autoChecked) return
        autoChecked = true
        if (!autoCheck) return
        check(ctx, silent = true)
    }

    fun check(ctx: Context, silent: Boolean = false, onDone: ((Boolean) -> Unit)? = null) {
        if (checking || downloading) return
        checking = true
        if (!silent) status = "正在检查更新…"
        Thread {
            var foundTag = ""
            var foundRepo = ""
            var err = ""
            for (r in REPO_CANDIDATES) {
                try {
                    var t = latestTagViaRedirect(r)
                    if (t.isBlank()) t = latestTagViaApi(r)
                    if (t.isNotBlank()) {
                        foundTag = t
                        foundRepo = r
                        break
                    }
                } catch (t: Throwable) {
                    err = t.message ?: "网络错误"
                }
            }
            val cur = currentVersion(ctx)
            val curNum = tagNumber(cur)
            if (foundTag.isBlank()) {
                if (!silent) status = if (err.isNotBlank()) "检查失败：$err" else "检查失败：未找到发布信息"
                ui {
                    checking = false
                    onDone?.invoke(false)
                }
                return@Thread
            }
            val newNum = tagNumber(foundTag)
            val newer = newNum > curNum && newNum > 0
            var asset = Triple("", "", 0L)
            if (newer) asset = findApkAsset(foundRepo, foundTag)
            ui {
                repo = foundRepo
                tag = foundTag
                latestTag = foundTag
                if (newer && asset.second.isNotBlank()) {
                    hasUpdate = true
                    apkUrl = asset.second
                    expectedSize = asset.third
                    status = "发现新版本 $foundTag（当前 $cur）"
                } else if (newer) {
                    hasUpdate = false
                    apkUrl = ""
                    status = "发现新版本 $foundTag（该发布未附带 APK）"
                } else {
                    hasUpdate = false
                    status = "已是最新版本（$cur）"
                }
                checking = false
                onDone?.invoke(newer && asset.second.isNotBlank())
            }
        }.start()
    }

    /** Restore an already-downloaded update (survives restart); no popup. */
    fun restore(ctx: Context) {
        val apk = apkFile(ctx)
        if (!apk.exists() || apk.length() <= 0L) return
        try {
            @Suppress("DEPRECATION")
            val info = ctx.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
            if (info?.packageName == ctx.packageName) {
                readyToInstall = true
                status = "更新已下载，可立即安装"
            }
        } catch (t: Throwable) {
        }
    }

    fun downloadAndInstall(ctx: Context) {
        if (downloading || checking) return
        val url = apkUrl
        if (url.isBlank()) {
            status = "请先检查更新"
            return
        }
        downloading = true
        progress = 0
        readyToInstall = false
        status = "正在下载更新…"
        Thread {
            val dir = File(ctx.filesDir, "update")
            dir.mkdirs()
            val part = File(dir, "endmce_update.apk.part")
            val out = File(dir, "endmce_update.apk")
            var err = ""
            try {
                part.delete()
                val h = conn(url, true, 10000, 30000)
                try {
                    val code = h.responseCode
                    if (code !in 200..299) throw IllegalStateException("HTTP $code")
                    val total = if (h.contentLength > 0) h.contentLength.toLong() else expectedSize
                    h.inputStream.use { ins ->
                        part.outputStream().use { os ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastUi = 0L
                            while (true) {
                                val n = ins.read(buf)
                                if (n <= 0) break
                                os.write(buf, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (total > 0 && now - lastUi > 150) {
                                    lastUi = now
                                    val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                                    ui { progress = pct }
                                }
                            }
                        }
                    }
                } finally {
                    try {
                        h.disconnect()
                    } catch (t: Throwable) {
                    }
                }
                if (!part.exists() || part.length() <= 0L) throw IllegalStateException("下载内容为空")
                if (out.exists()) out.delete()
                if (!part.renameTo(out)) {
                    part.copyTo(out, overwrite = true)
                    part.delete()
                }
                // Verify package name / version before offering install.
                @Suppress("DEPRECATION")
                val info = ctx.packageManager.getPackageArchiveInfo(out.absolutePath, 0)
                if (info == null || info.packageName != ctx.packageName) {
                    out.delete()
                    throw IllegalStateException("安装包校验失败")
                }
            } catch (t: Throwable) {
                err = t.message ?: "网络错误"
            }
            ui {
                downloading = false
                if (err.isBlank() && apkFile(ctx).exists()) {
                    progress = 100
                    readyToInstall = true
                    hasUpdate = false
                    status = "更新已下载（${tag.ifBlank { latestTag }}），点击立即安装"
                } else {
                    progress = -1
                    status = "下载失败：$err"
                }
            }
        }.start()
    }

    fun installNow(ctx: Context) {
        val apk = apkFile(ctx)
        if (!apk.exists()) {
            status = "没有已下载的安装包，请先检查更新"
            return
        }
        try {
            val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (t: Throwable) {
            status = "无法启动安装：${t.message}"
        }
    }

    fun versionName(ctx: Context): String = currentVersion(ctx)
}
