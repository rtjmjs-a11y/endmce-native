package com.endmce.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Built-in GitHub Releases updater for endmce — same flow and robustness as endpix:
 * tag check -> fixed asset `endmce_native_latest.apk` -> resumable HTTP Range download
 * (direct + GitHub mirrors, speed watchdog, multi-round retry) -> size/pkg/sha256 verify
 * -> system installer.
 *
 * Download state is persisted in SharedPreferences + filesDir/update:
 *  - backgrounded / process killed mid-download: resumes from the exact byte offset;
 *  - completed APK: verified and shown as "立即安装" (never re-downloaded).
 *
 * Per product decision endmce stays silent about updates: no popup anywhere, results
 * and actions live in the Settings dialog only.
 */
object UpdateHub {
    private const val REPO = "rtjmjs-a11y/endmce-native"
    private const val ASSET = "endmce_native_latest.apk"
    private const val PREFS = "endmce_update"
    private const val KEY_WAIT_INSTALL_PERM = "waitInstallPerm"
    private const val KEY_A17_APPINFO_DONE = "a17AppInfoGuided"
    private val main = Handler(Looper.getMainLooper())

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
    /** APK downloaded and verified: UI shows 「立即安装」. */
    var readyToInstall by mutableStateOf(false)
        private set
    /** Partial file exists after an interrupted download/process restart. */
    var pausedPartial by mutableStateOf(false)
        private set
    var autoCheck by mutableStateOf(true)
        private set

    private var apkUrl = ""
    private var expectedSize = 0L
    private var expectedSha = ""
    private var restoredFor: Context? = null
    private var lastBytesSaveMs = 0L
    private var autoChecked = false

    private fun ui(block: () -> Unit) = main.post(block)

    private fun prefsOf(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun apkFile(ctx: Context): File {
        val dir = File(ctx.filesDir, "update")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "endmce_update.apk")
    }

    fun init(ctx: Context) {
        autoCheck = prefsOf(ctx).getBoolean("autoCheck", true)
        restore(ctx)
    }

    fun setAutoCheck(ctx: Context, value: Boolean) {
        autoCheck = value
        prefsOf(ctx).edit().putBoolean("autoCheck", value).apply()
    }

    private fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "pn0"
    } catch (t: Throwable) {
        "pn0"
    }

    private fun tagNumber(tag: String): Int {
        val s = tag.trim().removePrefix("v").removePrefix("pn")
        return Regex("(\\d+)\\s*$").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    private fun releaseDownloadUrl(tag: String): String =
        "https://github.com/$REPO/releases/download/$tag/$ASSET"

    private fun conn(
        url: String,
        follow: Boolean,
        connectMs: Int = 9000,
        readMs: Int = 15000,
    ): HttpURLConnection {
        val h = URL(url).openConnection() as HttpURLConnection
        h.connectTimeout = connectMs
        h.readTimeout = readMs
        h.instanceFollowRedirects = follow
        h.setRequestProperty("User-Agent", "endmce-updater")
        h.setRequestProperty("Accept", "application/vnd.github+json")
        return h
    }

    /** GitHub's latest redirects to /releases/tag/<tag>; read Location without following. */
    private fun latestTagViaRedirect(): String {
        val h = conn("https://github.com/$REPO/releases/latest", false)
        return try {
            val code = h.responseCode
            if (code in 300..399) {
                val loc = h.getHeaderField("Location") ?: ""
                loc.substringAfterLast("/tag/").substringBefore('?').substringBefore('/')
            } else ""
        } catch (t: Throwable) {
            ""
        } finally {
            try {
                h.disconnect()
            } catch (t: Throwable) {
            }
        }
    }

    private fun latestTagViaApi(): String {
        val h = conn("https://api.github.com/repos/$REPO/releases/latest", true)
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

    private data class AssetInfo(val found: Boolean, val size: Long, val sha: String)

    /** Asset size + optional GitHub sha256 digest for the fixed APK asset. */
    private fun assetInfo(tag: String): AssetInfo {
        val h = conn("https://api.github.com/repos/$REPO/releases/tags/$tag", true)
        return try {
            if (h.responseCode !in 200..299) return AssetInfo(false, 0L, "")
            val txt = h.inputStream.bufferedReader().use { it.readText() }
            val nameAt = txt.indexOf("\"$ASSET\"")
            if (nameAt < 0) return AssetInfo(false, 0L, "")
            val window = txt.substring(nameAt, minOf(txt.length, nameAt + 3000))
            val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(window)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val sha = Regex("\"digest\"\\s*:\\s*\"sha256:([0-9a-fA-F]+)\"").find(window)
                ?.groupValues?.get(1)?.lowercase() ?: ""
            AssetInfo(true, size, sha)
        } catch (t: Throwable) {
            AssetInfo(false, 0L, "")
        } finally {
            try {
                h.disconnect()
            } catch (t: Throwable) {
            }
        }
    }

    private fun findLatestTag(): String {
        try {
            latestTagViaRedirect().takeIf { it.isNotBlank() }?.let { return it }
        } catch (t: Throwable) {
        }
        return try {
            latestTagViaApi()
        } catch (t: Throwable) {
            ""
        }
    }

    private fun persist(ctx: Context, state: String) {
        val f = apkFile(ctx)
        prefsOf(ctx).edit()
            .putString("state", state)
            .putString("tag", latestTag)
            .putString("url", apkUrl)
            .putLong("size", expectedSize)
            .putString("sha", expectedSha)
            .putLong("bytes", if (f.exists()) f.length() else 0L)
            .apply()
    }

    private fun saveBytesThrottled(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastBytesSaveMs < 1000L) return
        lastBytesSaveMs = now
        persist(ctx, "downloading")
    }

    private fun sha256Of(f: File): String = try {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (t: Throwable) {
        ""
    }

    private fun packageOk(ctx: Context, f: File): Boolean {
        if (!f.exists() || f.length() < 100_000L) return false
        if (expectedSize > 0 && f.length() != expectedSize) return false
        val info = try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageArchiveInfo(f.absolutePath, 0)
        } catch (t: Throwable) {
            null
        } ?: return false
        if (info.packageName != ctx.packageName) return false
        if (expectedSha.isNotEmpty() && sha256Of(f) != expectedSha) return false
        return true
    }

    /**
     * Restore persisted download state on start / foreground:
     * completed -> 立即安装; partial -> 继续下载; missing -> 发现新版本.
     */
    fun restore(ctx: Context) {
        val app = ctx.applicationContext
        if (downloading) return
        if (restoredFor === app) return
        restoredFor = app
        val p = prefsOf(app)
        latestTag = p.getString("tag", "") ?: ""
        apkUrl = p.getString("url", "") ?: ""
        if (apkUrl.isBlank() && latestTag.isNotBlank()) apkUrl = releaseDownloadUrl(latestTag)
        expectedSize = p.getLong("size", 0L)
        expectedSha = p.getString("sha", "") ?: ""
        val f = apkFile(app)
        val cur = currentVersion(app)
        val newer = latestTag.isNotBlank() && tagNumber(latestTag) > tagNumber(cur)
        hasUpdate = false
        readyToInstall = false
        pausedPartial = false
        progress = -1
        if (!newer) {
            if (f.exists()) {
                try {
                    f.delete()
                } catch (t: Throwable) {
                }
            }
            prefsOf(app).edit()
                .putBoolean(KEY_WAIT_INSTALL_PERM, false)
                .putBoolean(KEY_A17_APPINFO_DONE, false)
                .apply()
            persist(app, "idle")
            return
        }
        if (f.exists() && f.length() > 0) {
            if (packageOk(app, f)) {
                hasUpdate = true
                readyToInstall = true
                progress = 100
                status = "更新 $latestTag 已下载完成，点「立即安装」"
                persist(app, "ready")
            } else if (expectedSize > 0 && f.length() >= expectedSize) {
                try {
                    f.delete()
                } catch (t: Throwable) {
                }
                hasUpdate = true
                status = "发现新版本 $latestTag（当前 $cur）"
                persist(app, "idle")
            } else {
                hasUpdate = true
                pausedPartial = true
                val total = if (expectedSize > 0) expectedSize else f.length()
                progress = if (total > 0) ((f.length() * 100) / total).toInt().coerceIn(0, 99) else 0
                status = "更新下载中断（${progress}%），点「继续下载」"
            }
        } else {
            hasUpdate = true
            status = "发现新版本 $latestTag（当前 $cur）"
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
        val app = ctx.applicationContext
        checking = true
        if (!silent) status = "正在检查更新…"
        Thread {
            val tag = try {
                findLatestTag()
            } catch (t: Throwable) {
                ""
            }
            val cur = currentVersion(app)
            var info = AssetInfo(false, 0L, "")
            if (tag.isNotBlank() && tagNumber(tag) > tagNumber(cur)) {
                info = try {
                    assetInfo(tag)
                } catch (t: Throwable) {
                    AssetInfo(false, 0L, "")
                }
            }
            ui {
                checking = false
                latestTag = tag
                var found = false
                if (tag.isBlank()) {
                    if (!silent) status = "检查失败：请检查网络后重试"
                } else if (tagNumber(tag) > tagNumber(cur)) {
                    found = true
                    hasUpdate = true
                    apkUrl = releaseDownloadUrl(tag)
                    val f = apkFile(app)
                    val oldSha = prefsOf(app).getString("sha", "") ?: ""
                    val oldUrl = prefsOf(app).getString("url", "") ?: ""
                    val replaced = (info.sha.isNotEmpty() && oldSha.isNotEmpty() && info.sha != oldSha) ||
                        (oldUrl.isNotEmpty() && oldUrl != apkUrl)
                    if (replaced && f.exists()) {
                        try {
                            f.delete()
                        } catch (t: Throwable) {
                        }
                        progress = -1
                    }
                    if (info.size > 0) expectedSize = info.size
                    if (info.sha.isNotEmpty()) expectedSha = info.sha
                    if (packageOk(app, f)) {
                        readyToInstall = true
                        pausedPartial = false
                        progress = 100
                        status = "更新 $tag 已下载完成，点「立即安装」"
                    } else if (f.exists() && f.length() > 0 && (expectedSize <= 0 || f.length() < expectedSize)) {
                        readyToInstall = false
                        pausedPartial = true
                        val total = if (expectedSize > 0) expectedSize else f.length()
                        progress = if (total > 0) ((f.length() * 100) / total).toInt().coerceIn(0, 99) else 0
                        status = "更新下载中断（${progress}%），点「继续下载」"
                    } else {
                        if (f.exists()) {
                            try {
                                f.delete()
                            } catch (t: Throwable) {
                            }
                        }
                        readyToInstall = false
                        pausedPartial = false
                        progress = -1
                        status = if (info.found) {
                            "发现新版本 $tag（当前 $cur）"
                        } else {
                            "发现新版本 $tag（当前 $cur；未能读取附件信息）"
                        }
                    }
                    persist(app, "idle")
                } else {
                    readyToInstall = false
                    pausedPartial = false
                    progress = -1
                    hasUpdate = false
                    val f = apkFile(app)
                    if (f.exists()) {
                        try {
                            f.delete()
                        } catch (t: Throwable) {
                        }
                    }
                    persist(app, "idle")
                    status = "已是最新版本（$cur）"
                }
                onDone?.invoke(found)
            }
        }.start()
    }

    fun installNow(ctx: Context) {
        val app = ctx.applicationContext
        val f = apkFile(app)
        if (!packageOk(app, f)) {
            readyToInstall = false
            pausedPartial = f.exists() && f.length() > 0
            status = "安装包不存在或校验失败，请重新下载"
            return
        }
        install(app, f)
    }

    fun downloadAndInstall(ctx: Context) {
        if (downloading || checking) return
        val app = ctx.applicationContext
        if (readyToInstall && packageOk(app, apkFile(app))) {
            install(app, apkFile(app))
            return
        }
        if (apkUrl.isBlank()) {
            status = "请先检查更新"
            return
        }
        downloading = true
        pausedPartial = false
        val f0 = apkFile(app)
        if (progress < 0) {
            progress = if (f0.exists() && expectedSize > 0) {
                ((f0.length() * 100) / expectedSize).toInt().coerceIn(0, 99)
            } else 0
        }
        status = if (f0.exists() && f0.length() > 0) "正在继续下载更新…" else "正在下载更新…"
        Thread { runDownload(app) }.start()
    }

    private fun runDownload(ctx: Context) {
        val f = apkFile(ctx)
        var wake: PowerManager.WakeLock? = null
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            wake = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "endmce:update")
            wake?.setReferenceCounted(false)
            wake?.acquire(20 * 60 * 1000L)
        } catch (t: Throwable) {
            wake = null
        }
        var ok = false
        var lastErr = "网络错误"
        try {
            val r = downloadWithRetry(ctx, f)
            ok = r.first
            lastErr = r.second
        } catch (t: Throwable) {
            lastErr = t.message ?: "error"
        } finally {
            try {
                wake?.release()
            } catch (t: Throwable) {
            }
        }
        if (ok) {
            persist(ctx, "ready")
            ui {
                progress = 100
                readyToInstall = true
                pausedPartial = false
                downloading = false
                status = "下载完成，正在打开安装器…"
            }
            ui { install(ctx.applicationContext, f) }
        } else {
            persist(ctx, "paused")
            ui {
                downloading = false
                readyToInstall = false
                pausedPartial = f.exists() && f.length() > 0
                if (expectedSize > 0 && f.exists()) {
                    progress = ((f.length() * 100) / expectedSize).toInt().coerceIn(0, 99)
                }
                status = if (pausedPartial) {
                    "下载中断（$progress%）：$lastErr，可点「继续下载」"
                } else {
                    "下载失败：$lastErr"
                }
            }
        }
    }

    /** Route speed sample: first 192KB, KB/s or -1. */
    private fun probeRoute(url: String): Long {
        var h: HttpURLConnection? = null
        return try {
            h = conn(url, true, connectMs = 5000, readMs = 5000)
            h.setRequestProperty("Range", "bytes=0-196607")
            val code = h.responseCode
            if (code !in 200..299) return -1
            var got = 0L
            val t0 = System.currentTimeMillis()
            h.inputStream.use { input ->
                val buf = ByteArray(32 * 1024)
                while (got < 196608L) {
                    val n = input.read(buf)
                    if (n < 0) break
                    got += n
                    if (System.currentTimeMillis() - t0 > 5000L) break
                }
            }
            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(100L)
            if (got < 8192L) -1 else (got * 1000L / ms) / 1024L
        } catch (t: Throwable) {
            -1
        } finally {
            try {
                h?.disconnect()
            } catch (t: Throwable) {
            }
        }
    }

    /**
     * Multi-route resumable download:
     *  - probes direct GitHub + mirrors and ranks them by speed;
     *  - resumes from the real file length via HTTP Range on route failures;
     *  - 20s average <3KB/s switches route (keeping bytes); 3min idle / 15min total cap.
     */
    private fun downloadWithRetry(ctx: Context, f: File): Pair<Boolean, String> {
        var lastErr = "网络错误"
        val t0All = System.currentTimeMillis()
        var start0 = if (f.exists()) f.length() else 0L
        if (start0 > 0 && expectedSize > 0 && start0 >= expectedSize) {
            if (packageOk(ctx, f)) return Pair(true, "")
            try {
                f.delete()
            } catch (t: Throwable) {
            }
            start0 = 0
        }
        val rawRoutes = ArrayList<String>()
        if (apkUrl.isNotBlank()) {
            rawRoutes.add(apkUrl)
            rawRoutes.add("https://ghfast.top/$apkUrl")
            rawRoutes.add("https://gh-proxy.com/$apkUrl")
            rawRoutes.add("https://ghproxy.net/$apkUrl")
        }
        val routes = rawRoutes.distinct()
        val probed = routes.map { u -> Triple(u, probeRoute(u), 0) }
        val ranked = probed.filter { it.second >= 0 }.sortedByDescending { it.second }.map { it.first }
            .ifEmpty { routes }
        val idxOf = HashMap<String, Int>()
        ranked.forEachIndexed { i, u -> idxOf[u] = i + 1 }
        var lastProgressMs = System.currentTimeMillis()
        var round = 0
        val idleCapMs = 180_000L
        val hardCapMs = 15 * 60 * 1000L
        while (true) {
            if (System.currentTimeMillis() - lastProgressMs > idleCapMs) {
                lastErr = "连续 3 分钟没有下载进度"
                break
            }
            if (System.currentTimeMillis() - t0All > hardCapMs) {
                lastErr = "下载总时长超过 15 分钟"
                break
            }
            round++
            var roundWrote = 0L
            for (u in ranked) {
                if (System.currentTimeMillis() - lastProgressMs > idleCapMs) break
                if (System.currentTimeMillis() - t0All > hardCapMs) break
                var start = if (f.exists()) f.length() else 0L
                if (start > 0 && expectedSize > 0 && start >= expectedSize) {
                    if (packageOk(ctx, f)) return Pair(true, "")
                    try {
                        f.delete()
                    } catch (t: Throwable) {
                    }
                    start = 0
                }
                val routeNo = idxOf[u] ?: 1
                ui {
                    status = when {
                        routeNo > 1 -> "正在下载更新（备用线路 $routeNo/${ranked.size}）…"
                        start > 0 -> "正在继续下载更新…"
                        else -> "正在下载更新…"
                    }
                }
                var wrote = 0L
                var h: HttpURLConnection? = null
                var abortSlow = false
                try {
                    h = conn(u, true)
                    if (start > 0) h.setRequestProperty("Range", "bytes=$start-")
                    val code = h.responseCode
                    if (code !in 200..299) {
                        lastErr = "线路返回 HTTP $code"
                    } else {
                        var append = start > 0 && code == 206
                        var routeMismatch = false
                        val cr = h.getHeaderField("Content-Range") ?: ""
                        if (append && expectedSize > 0) {
                            val from = Regex("bytes\\s+(\\d+)-").find(cr)?.groupValues?.get(1)?.toLongOrNull()
                            if (from != null && from != start) append = false
                            val totCr = Regex("/(\\d+)\\s*$").find(cr)?.groupValues?.get(1)?.toLongOrNull()
                            if (totCr != null && totCr != expectedSize) routeMismatch = true
                        } else if (expectedSize > 0 && code == 206) {
                            val totCr = Regex("/(\\d+)\\s*$").find(cr)?.groupValues?.get(1)?.toLongOrNull()
                            if (totCr != null && totCr != expectedSize) routeMismatch = true
                        }
                        if (routeMismatch) {
                            lastErr = "线路缓存版本不一致"
                        } else {
                            if (!append) start = 0
                            val remain = h.contentLengthLong
                            val total = when {
                                expectedSize > 0 -> expectedSize
                                remain > 0 -> start + remain
                                else -> 0L
                            }
                            if (expectedSize <= 0 && total > 0) expectedSize = total
                            val t0 = System.currentTimeMillis()
                            var lastUiMs = 0L
                            var lastPct = -1
                            FileOutputStream(f, append).use { o ->
                                h.inputStream.use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    var read = start
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        o.write(buf, 0, n)
                                        wrote += n
                                        val nowMs = System.currentTimeMillis()
                                        lastProgressMs = nowMs
                                        read += n
                                        if (total > 0) {
                                            val pct = ((read * 100) / total).toInt().coerceIn(0, 100)
                                            if (nowMs - lastUiMs >= 1000L || pct != lastPct) {
                                                lastUiMs = nowMs
                                                lastPct = pct
                                                val secs = ((nowMs - t0) / 1000L).coerceAtLeast(1L)
                                                val kbps = wrote / 1024L / secs
                                                ui {
                                                    progress = pct
                                                    if (downloading) status = "正在下载更新… $pct%（${kbps}KB/s）"
                                                }
                                            }
                                        }
                                        saveBytesThrottled(ctx)
                                        val el = nowMs - t0
                                        if (el > 20_000L && (total <= 0 || read < total) && wrote < el * 3L) {
                                            abortSlow = true
                                            break
                                        }
                                    }
                                }
                                o.flush()
                            }
                            if (packageOk(ctx, f)) return Pair(true, "")
                            if (abortSlow) {
                                lastErr = "线路速度过慢，已切换线路"
                            } else if (expectedSize > 0 && f.length() < expectedSize) {
                                lastErr = "线路中断（已下 ${f.length() * 100 / expectedSize}%）"
                            } else {
                                lastErr = "下载文件不完整"
                            }
                        }
                    }
                } catch (t: Throwable) {
                    lastErr = t.message ?: "网络错误"
                } finally {
                    try {
                        h?.disconnect()
                    } catch (t: Throwable) {
                    }
                }
                roundWrote += wrote
                if (f.exists() && expectedSize > 0 && f.length() >= expectedSize) {
                    if (f.length() > expectedSize || !packageOk(ctx, f)) {
                        try {
                            f.delete()
                        } catch (t: Throwable) {
                        }
                    }
                }
            }
            if (System.currentTimeMillis() - t0All > hardCapMs) {
                lastErr = "下载总时长超过 15 分钟"
                break
            }
            if (roundWrote == 0L) {
                if (System.currentTimeMillis() - lastProgressMs > idleCapMs) break
                if (round > 40) {
                    lastErr = "多轮重试仍无响应"
                    break
                }
                try {
                    Thread.sleep(1500)
                } catch (t: InterruptedException) {
                }
            }
        }
        return Pair(false, lastErr)
    }

    private fun install(ctx: Context, f: File) {
        val app = ctx.applicationContext
        // Without the 「安装未知应用」 app-op, launching the package installer makes
        // Android redirect to Settings → app info / 安装未知应用. Handle it explicitly
        // so the reason is clear and installation resumes automatically after granting.
        val canInstall = try {
            app.packageManager.canRequestPackageInstalls()
        } catch (_: Throwable) {
            true
        }
        if (!canInstall) {
            val pkgUri = Uri.parse("package:${app.packageName}")
            val a17RestrictedStep = try {
                android.os.Build.VERSION.SDK_INT >= 37 &&
                    !prefsOf(app).getBoolean(KEY_A17_APPINFO_DONE, false)
            } catch (_: Throwable) {
                false
            }
            try {
                prefsOf(app).edit().putBoolean(KEY_WAIT_INSTALL_PERM, true).apply()
            } catch (_: Throwable) {
            }
            if (a17RestrictedStep) {
                // Android 17 restricted settings: sideloaded apps must first allow
                // restricted settings from App info (⋮ menu) before the system lets
                // them enable 「安装未知应用」.
                try {
                    prefsOf(app).edit().putBoolean(KEY_A17_APPINFO_DONE, true).apply()
                } catch (_: Throwable) {
                }
                ui { status = "Android 17 受限设置：请在应用信息右上角 ⋮ 点「允许受限设置」，返回后按提示开启「安装未知应用」" }
                try {
                    app.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: Throwable) {
                    ui { status = "请在系统设置的应用信息中允许受限设置后重试" }
                }
                return
            }
            ui { status = "请开启 endmce 的「安装未知应用」权限，返回后自动继续安装" }
            val opened = try {
                app.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                true
            } catch (_: Throwable) {
                false
            }
            if (!opened) {
                try {
                    app.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: Throwable) {
                    ui { status = "请在系统设置中允许 endmce「安装未知应用」后重试" }
                }
            }
            return
        }
        try {
            val uri: Uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", f)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
            ui { status = "已打开系统安装器，请确认安装" }
        } catch (t: Throwable) {
            ui { status = "无法打开安装器：${t.message ?: "请允许安装未知应用"}" }
        }
    }

    /**
     * Called from AppState.onAppResume after returning from the 「安装未知应用」
     * permission page: if permission is now granted and the verified APK is still
     * present, reopen the system installer immediately.
     */
    fun onAppResume(ctx: Context) {
        val app = ctx.applicationContext
        val p = prefsOf(app)
        if (!p.getBoolean(KEY_WAIT_INSTALL_PERM, false)) return
        p.edit().putBoolean(KEY_WAIT_INSTALL_PERM, false).apply()
        val allowed = try {
            app.packageManager.canRequestPackageInstalls()
        } catch (_: Throwable) {
            false
        }
        if (!allowed) {
            status = if (android.os.Build.VERSION.SDK_INT >= 37 &&
                p.getBoolean(KEY_A17_APPINFO_DONE, false)
            ) {
                "已返回应用信息：如已允许受限设置，请再点「立即安装」开启「安装未知应用」，授权后自动继续"
            } else {
                "未开启「安装未知应用」权限，无法安装更新"
            }
            return
        }
        val f = apkFile(app)
        if (!packageOk(app, f)) {
            readyToInstall = false
            pausedPartial = f.exists() && f.length() > 0
            status = if (pausedPartial) "更新下载未完成，点「继续下载」" else "安装包不存在或校验失败，请重新下载"
            return
        }
        status = "已获得安装权限，正在打开安装器…"
        install(app, f)
    }

    fun versionName(ctx: Context): String = currentVersion(ctx)
}
