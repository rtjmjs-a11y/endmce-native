package com.endmce.app.core

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Base64
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

data class RemoteEntry(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
)

/**
 * Privileged file bridge for storage areas Android 11+ (and newer) hides from
 * normal apps, especially `Android/data` and `Android/obb`.
 *
 * Resolution order:
 *  1. Root (`su -c ...`) when the device is rooted.
 *  2. Shizuku (shell UID 2000) when the user has Shizuku installed and granted
 *     access to endmce.
 *
 * Commands run through a POSIX shell; file names are exchanged as base64 so
 * spaces/newlines/unicode survive round-trips.
 */
object PrivilegedFs {
    const val MODE_NONE = 0
    const val MODE_ROOT = 1
    const val MODE_SHIZUKU = 2
    const val MODE_ADB = 3

    @Volatile var hostActivity: Activity? = null
    @Volatile private var appCtx: Context? = null

    /** 初始化应用上下文（EndmceApp.onCreate）：无线调试 ADB 自动重连需要。 */
    fun attachContext(ctx: Context) {
        appCtx = ctx.applicationContext
        AdbShell.init(ctx)
    }

    @Volatile private var rootChecked = false
    @Volatile private var rootAvailable = false
    @Volatile private var rootLastProbeAt = 0L
    @Volatile private var cachedMode = MODE_NONE
    @Volatile private var modeCachedAt = 0L
    @Volatile private var prewarmStarted = false
    @Volatile private var listenerAdded = false

    /** Called (on the main thread) after the Shizuku permission dialog returns. */
    @Volatile var onPermissionResult: ((Boolean) -> Unit)? = null

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        invalidateModeCache()
        try {
            onPermissionResult?.invoke(grantResult == PackageManager.PERMISSION_GRANTED)
        } catch (_: Throwable) {
        }
    }

    fun ensurePermissionListener() {
        if (listenerAdded) return
        synchronized(this) {
            if (listenerAdded) return
            try {
                Shizuku.addRequestPermissionResultListener(permissionListener)
                listenerAdded = true
            } catch (_: Throwable) {
            }
        }
    }

    fun invalidateModeCache() {
        modeCachedAt = 0L
    }

    /** Probe Root/Shizuku once on a background thread so UI calls never spawn `su`. */
    fun prewarm() {
        if (prewarmStarted) return
        synchronized(this) {
            if (prewarmStarted) return
            prewarmStarted = true
        }
        try {
            Thread({
                try {
                    mode()
                } catch (_: Throwable) {
                }
            }, "endmce-priv-warm").apply { isDaemon = true }.start()
        } catch (_: Throwable) {
        }
    }

    private data class ShellResult(val code: Int, val out: ByteArray, val err: ByteArray)

    /** Paths under Android/data or Android/obb (exact directory or below). */
    fun isRestricted(path: String): Boolean {
        val p = path.replace('\\', '/').trimEnd('/')
        return p.endsWith("/Android/data") || p.contains("/Android/data/") ||
            p.endsWith("/Android/obb") || p.contains("/Android/obb/")
    }

    fun isShizukuBinderAlive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (t: Throwable) {
        false
    }

    fun shizukuPermissionGranted(): Boolean = try {
        isShizukuBinderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    /** Ask Shizuku for permission (must be called on the main thread). */
    fun requestShizukuPermission(): Boolean {
        return try {
            if (!isShizukuBinderAlive()) return false
            if (shizukuPermissionGranted()) return false
            val act = hostActivity
            if (act != null) {
                act.runOnUiThread {
                    try {
                        Shizuku.requestPermission(0)
                    } catch (t: Throwable) {
                        // Shizuku may have died between checks.
                    }
                }
            } else {
                Handler(Looper.getMainLooper()).post {
                    try {
                        Shizuku.requestPermission(0)
                    } catch (t: Throwable) {
                    }
                }
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Current privileged backend (null when neither Root nor Shizuku is usable).
     * The result is cached briefly. On the main thread `su` is never spawned;
     * call [prewarm] at startup (and run calls from a background thread) so the
     * cached Root state is ready without ever stalling the UI.
     */
    fun mode(): Int? {
        val now = SystemClock.elapsedRealtime()
        if (modeCachedAt != 0L && now - modeCachedAt < 2500L) {
            return if (cachedMode == MODE_NONE) null else cachedMode
        }
        val main = Looper.myLooper() == Looper.getMainLooper()
        if (main) {
            if (shizukuPermissionGranted()) {
                cachedMode = MODE_SHIZUKU
                modeCachedAt = now
                return MODE_SHIZUKU
            }
            if (rootAvailable) {
                cachedMode = MODE_ROOT
                modeCachedAt = now
                return MODE_ROOT
            }
            if (AdbShell.isConnected()) {
                cachedMode = MODE_ADB
                modeCachedAt = now
                return MODE_ADB
            }
            return null
        }
        val m = when {
            shizukuPermissionGranted() -> MODE_SHIZUKU
            checkRoot() -> MODE_ROOT
            AdbShell.isConnected() -> MODE_ADB
            appCtx != null && AdbShell.tryReconnect(appCtx!!) -> MODE_ADB
            else -> MODE_NONE
        }
        cachedMode = m
        modeCachedAt = now
        return if (m == MODE_NONE) null else m
    }

    fun modeLabel(): String = when (cachedMode) {
        MODE_ROOT -> "Root"
        MODE_SHIZUKU -> "Shizuku"
        MODE_ADB -> "无线调试"
        else -> "未授权"
    }

    private fun checkRoot(): Boolean {
        if (rootChecked) return rootAvailable
        synchronized(this) {
            if (rootChecked) return rootAvailable
            val now = SystemClock.elapsedRealtime()
            // A root prompt may still be on screen; don't spam `su` every call.
            if (rootLastProbeAt != 0L && now - rootLastProbeAt < 15_000L) return false
            rootLastProbeAt = now
            try {
                val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
                // Wait BEFORE reading: readText() would block forever while a
                // root-manager prompt is waiting for the user's answer.
                val done = p.waitFor(3500, TimeUnit.MILLISECONDS)
                if (!done) {
                    try {
                        p.destroyForcibly()
                    } catch (_: Throwable) {
                    }
                    try {
                        p.inputStream.close()
                    } catch (_: Throwable) {
                    }
                    // Root manager dialog may still be waiting: don't remember
                    // this as a permanent "no root" result.
                    rootAvailable = false
                    return false
                }
                val out = try {
                    p.inputStream.bufferedReader().use { it.readText() }
                } catch (_: Throwable) {
                    ""
                }
                rootAvailable = p.exitValue() == 0 && out.contains("uid=0")
                rootChecked = true
                return rootAvailable
            } catch (_: Throwable) {
                // No su binary at all: remember "no root" permanently.
                rootAvailable = false
                rootChecked = true
                return false
            }
        }
    }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun joinPath(dir: String, name: String): String =
        if (dir.endsWith("/")) dir + name else "$dir/$name"

    private fun exec(mode: Int, cmd: String, stdin: ByteArray? = null): ShellResult? {
        return try {
            if (mode == MODE_ADB) {
                val r = AdbShell.exec(cmd, stdin, 8000L) ?: return null
                return ShellResult(r.code, r.out, r.err)
            }
            if (mode == MODE_ROOT) {
                val proc = ProcessBuilder("su", "-c", cmd).start()
                execStreams(proc.inputStream, proc.errorStream, proc.outputStream, stdin) {
                    val done = proc.waitFor(8000, TimeUnit.MILLISECONDS)
                    if (!done) {
                        try {
                            proc.destroyForcibly()
                        } catch (_: Throwable) {
                        }
                        -1
                    } else {
                        proc.exitValue()
                    }
                }
            } else {
                if (!shizukuPermissionGranted()) return null
                val binder = Shizuku.getBinder() ?: return null
                val service = moe.shizuku.server.IShizukuService.Stub.asInterface(binder)
                val rp = service.newProcess(arrayOf("sh", "-c", cmd), null, null)
                val outStream = ParcelFileDescriptor.AutoCloseInputStream(rp.inputStream)
                val errStream = ParcelFileDescriptor.AutoCloseInputStream(rp.errorStream)
                val inStream = ParcelFileDescriptor.AutoCloseOutputStream(rp.outputStream)
                execStreams(outStream, errStream, inStream, stdin) {
                    val done = try {
                        rp.waitForTimeout(8000, "MILLISECONDS")
                    } catch (_: Throwable) {
                        false
                    }
                    if (!done) {
                        try {
                            rp.destroy()
                        } catch (_: Throwable) {
                        }
                        -1
                    } else {
                        try {
                            rp.exitValue()
                        } catch (_: Throwable) {
                            -1
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun execStreams(
        out: InputStream,
        err: InputStream,
        inp: OutputStream,
        stdin: ByteArray?,
        wait: () -> Int,
    ): ShellResult? {
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val tOut = Thread {
            try {
                out.copyTo(outBuf)
            } catch (t: Throwable) {
            }
        }.also { it.start() }
        val tErr = Thread {
            try {
                err.copyTo(errBuf)
            } catch (t: Throwable) {
            }
        }.also { it.start() }
        val tIn = Thread {
            try {
                if (stdin != null) inp.write(stdin)
            } catch (t: Throwable) {
            }
            try {
                inp.close()
            } catch (t: Throwable) {
            }
        }.also { it.start() }
        val code = try {
            wait()
        } catch (t: Throwable) {
            try {
                out.close()
            } catch (e: Throwable) {
            }
            return null
        }
        try {
            tIn.join(2000)
        } catch (t: Throwable) {
        }
        try {
            tOut.join(5000)
        } catch (t: Throwable) {
        }
        try {
            tErr.join(5000)
        } catch (t: Throwable) {
        }
        try {
            out.close()
        } catch (t: Throwable) {
        }
        try {
            err.close()
        } catch (t: Throwable) {
        }
        return ShellResult(code, outBuf.toByteArray(), errBuf.toByteArray())
    }

    // ------------------------------------------------------------- operations

    fun list(path: String): List<RemoteEntry>? {
        val m = mode() ?: return null
        // Batched stat (single fork for all entries) + pure-shell loop + one final
        // printf/base64: per-entry forks (stat/basename/base64/tr/printf) cost ~30 ms
        // each on vivo, so a 100-entry directory took >8 s and timed out. Whole output
        // is base64-wrapped at 4000 chars/line so adbd's PTY emits only a couple of
        // packets instead of one per entry.
        val script = buildString {
            append("d=").append(shQuote(path)).append('\n')
            append("if [ ! -d \"\$d\" ]; then exit 2; fi\n")
            append("stat -L -c '%F\t%s\t%Y\t%n' \"\$d\"/* \"\$d\"/.[!.]* \"\$d\"/..?* 2>/dev/null | {\n")
            append("out=''\n")
            append("while IFS='\t' read -r ft s m name; do\n")
            append("  case \"\$ft\" in directory) t=d;; 'regular file') t=f;; *) t=o;; esac\n")
            append("  out=\"\$out\$t\t\$s\t\$m\t\${name##*/}\n\"\n")
            append("done\n")
            append("printf '%s' \"\$out\"\n")
            append("} | base64 -w 4000\n")
        }
        val res = exec(m, script) ?: return null
        if (res.code != 0) return null
        val b64 = String(res.out, Charsets.US_ASCII).filterNot { it.isWhitespace() }
        val text = try {
            if (b64.isEmpty()) "" else String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Throwable) {
            return null
        }
        val out = ArrayList<RemoteEntry>()
        for (line in text.lineSequence()) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size < 4) continue
            val name = parts[3]
            if (name.isEmpty() || name == "." || name == "..") continue
            val isDir = parts[0] == "d"
            val size = parts[1].toLongOrNull() ?: 0L
            val mtime = (parts[2].toLongOrNull() ?: 0L) * 1000L
            out.add(RemoteEntry(joinPath(path, name), name, isDir, size, mtime))
        }
        out.sortWith(compareBy<RemoteEntry> { !it.isDir }.thenBy { it.name.lowercase() })
        return out
    }

    fun stat(path: String): RemoteEntry? {
        val m = mode() ?: return null
        val script = buildString {
            append("p=").append(shQuote(path)).append('\n')
            append("if [ -d \"\$p\" ]; then printf 'd\\t'; elif [ -e \"\$p\" ]; then printf 'f\\t'; else exit 3; fi\n")
            // 注意：Android toybox stat 不解析格式串里的 \t（会原样输出），用 printf 生成分隔符。
            append("printf '%s\\t%s\\n' \"\$(stat -c %s \"\$p\" 2>/dev/null || echo 0)\" \"\$(stat -c %Y \"\$p\" 2>/dev/null || echo 0)\"")
        }
        val res = exec(m, script) ?: return null
        if (res.code != 0) return null
        val text = String(res.out, Charsets.UTF_8).trim()
        val parts = text.split('\t')
        if (parts.size < 3) return null
        val isDir = parts[0] == "d"
        val size = parts[1].toLongOrNull() ?: 0L
        val modified = (parts[2].toLongOrNull() ?: 0L) * 1000L
        val name = FileUtilName.of(path)
        return RemoteEntry(path, name, isDir, size, modified)
    }

    fun readBytes(path: String): ByteArray? {
        val m = mode() ?: return null
        // Base64 with long wrapped lines: avoids PTY newline translation and keeps the
        // number of adbd WRTE packets small (one per 4000-char line instead of one per
        // source line), so bigger restricted files don't take seconds to stream.
        val res = exec(m, "base64 -w 4000 < " + shQuote(path) + " 2>/dev/null") ?: return null
        if (res.code != 0) return null
        val b64 = String(res.out, Charsets.US_ASCII).filterNot { it.isWhitespace() }
        return try {
            if (b64.isEmpty()) ByteArray(0) else Base64.decode(b64, Base64.DEFAULT)
        } catch (_: Throwable) {
            null
        }
    }

    fun writeBytes(path: String, data: ByteArray): Boolean {
        val m = mode() ?: return false
        // ADB 走 exec: 服务字符串（base64 内联），按 64KB 分块避免超长 OPEN 包。
        val chunkSize = 64 * 1024
        if (data.size <= chunkSize) {
            val res = exec(m, "cat > " + shQuote(path), data) ?: return false
            return res.code == 0
        }
        var off = 0
        var first = true
        while (off < data.size) {
            val n = minOf(chunkSize, data.size - off)
            val chunk = data.copyOfRange(off, off + n)
            val redir = if (first) ">" else ">>"
            val res = exec(m, "cat $redir " + shQuote(path), chunk) ?: return false
            if (res.code != 0) return false
            off += n
            first = false
        }
        return true
    }

    fun delete(path: String): Boolean {
        val m = mode() ?: return false
        val res = exec(m, "rm -rf -- " + shQuote(path)) ?: return false
        return res.code == 0
    }

    fun mkdirs(path: String): Boolean {
        val m = mode() ?: return false
        val res = exec(m, "mkdir -p -- " + shQuote(path)) ?: return false
        return res.code == 0
    }

    fun move(src: String, dst: String): Boolean {
        val m = mode() ?: return false
        val res = exec(m, "mv -- " + shQuote(src) + " " + shQuote(dst)) ?: return false
        return res.code == 0
    }

    fun copy(src: String, dst: String): Boolean {
        val m = mode() ?: return false
        val res = exec(m, "cp -r -- " + shQuote(src) + " " + shQuote(dst)) ?: return false
        return res.code == 0
    }
}

/** Tiny path-name helper (kept separate from java.io.File which needs read access). */
private object FileUtilName {
    fun of(path: String): String {
        val p = path.trimEnd('/')
        val idx = p.lastIndexOf('/')
        return if (idx >= 0) p.substring(idx + 1) else p
    }
}
