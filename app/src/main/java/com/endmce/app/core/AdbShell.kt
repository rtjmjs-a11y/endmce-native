package com.endmce.app.core

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.PrivateKeyUsageExtension
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 内置无线调试 ADB（uid 2000 shell）客户端：
 *  - 使用 Android 11+ 系统「无线调试」配对码完成 TLS 配对（mDNS 自动发现配对/连接端口）；
 *  - 无需 Root 或安装 Shizuku，即可获得读取/写入 Android/data、Android/obb 的 shell 权限；
 *  - 配对密钥持久化在应用私有目录，之后无线调试开启时可自动重连。
 */
object AdbShell {
    data class Res(val code: Int, val out: ByteArray, val err: ByteArray)

    private const val PREF = "endmce_adb"
    private const val KEY_PAIRED = "paired"
    private const val KEY_HOST = "host"
    private const val KEY_PORT = "port"

    @Volatile private var appCtx: Context? = null
    @Volatile private var manager: EndmceAdbManager? = null
    @Volatile private var connected = false
    @Volatile private var lastError: String = ""
    @Volatile private var lastReconnectAt = 0L
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())

    /** Optional callback invoked (main thread) when an automatic reconnect succeeds. */
    @Volatile var onConnected: (() -> Unit)? = null

    fun init(ctx: Context) {
        if (appCtx == null) appCtx = ctx.applicationContext
    }

    fun isConnected(): Boolean = connected

    fun isPaired(ctx: Context): Boolean = try {
        prefs(ctx).getBoolean(KEY_PAIRED, false)
    } catch (_: Throwable) {
        false
    }

    fun lastError(): String = lastError

    private fun dlog(msg: String) {
        try {
            android.util.Log.d("endmce-adb", msg)
        } catch (_: Throwable) {
        }
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun saveHostPort(ctx: Context, host: String, port: Int) {
        try {
            prefs(ctx).edit().putString(KEY_HOST, host).putInt(KEY_PORT, port).apply()
        } catch (_: Throwable) {
        }
    }

    /** 同步 mDNS 发现某类服务（配对/连接）的 host:port；无结果返回 null。 */
    private fun discoverHostPort(ctx: Context, serviceType: String, timeoutMs: Long): Pair<String, Int>? {
        val hostRef = AtomicReference<String?>(null)
        val portRef = AtomicInteger(-1)
        val latch = CountDownLatch(1)
        val mdns = try {
            AdbMdns(ctx, serviceType) { addr, p ->
                if (addr != null && p > 0) {
                    hostRef.set(addr.hostAddress)
                    portRef.set(p)
                    latch.countDown()
                }
            }
        } catch (_: Throwable) {
            return null
        }
        try {
            mdns.start()
            if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                val h = hostRef.get()
                val p = portRef.get()
                if (!h.isNullOrBlank() && p > 0) {
                    return h to p
                }
            }
        } catch (t: Throwable) {
        } finally {
            try {
                mdns.stop()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun getManager(ctx: Context): EndmceAdbManager {
        init(ctx)
        synchronized(lock) {
            manager?.let { return it }
            val m = EndmceAdbManager(ctx.applicationContext)
            manager = m
            return m
        }
    }

    /** mDNS 发现「使用配对码配对设备」服务端口（回调在主线程）。 */
    fun discoverPairing(timeoutMs: Long, onFound: (host: String, port: Int) -> Unit) {
        val ctx = appCtx ?: return
        Thread({
            val hostRef = AtomicReference<String?>(null)
            val portRef = AtomicInteger(-1)
            val latch = CountDownLatch(1)
            val mdns = AdbMdns(ctx, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { addr, port ->
                if (addr != null && port > 0) {
                    hostRef.set(addr.hostAddress)
                    portRef.set(port)
                    latch.countDown()
                }
            }
            try {
                mdns.start()
                if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    val h = hostRef.get()
                    val p = portRef.get()
                    if (!h.isNullOrBlank() && p > 0) {
                        main.post { onFound(h, p) }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    mdns.stop()
                } catch (_: Throwable) {
                }
            }
        }, "endmce-adb-pair-mdns").apply { isDaemon = true }.start()
    }

    /**
     * 使用 6 位配对码配对并立即连接无线调试。
     * host/port 为空时通过 mDNS 自动发现（需要在系统弹窗显示配对码期间）。
     * 返回 null 表示成功，否则为错误提示。
     */
    fun pairAndConnect(ctx: Context, host: String?, port: Int?, code: String): String? {
        val app = ctx.applicationContext
        init(app)
        val cleanCode = code.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) return "请输入 6 位数字配对码"
        var useHost = host?.trim().orEmpty()
        var usePort = port ?: 0
        if (useHost.isBlank() || usePort <= 0) {
            val hostRef = AtomicReference<String?>(null)
            val portRef = AtomicInteger(-1)
            val latch = CountDownLatch(1)
            val mdns = AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { addr, p ->
                if (addr != null && p > 0) {
                    hostRef.set(addr.hostAddress)
                    portRef.set(p)
                    latch.countDown()
                }
            }
            try {
                mdns.start()
                if (!latch.await(45_000L, TimeUnit.MILLISECONDS)) {
                    return "未发现配对端口：请先在系统「无线调试」点「使用配对码配对设备」"
                }
                if (useHost.isBlank()) useHost = hostRef.get().orEmpty()
                if (usePort <= 0) usePort = portRef.get()
            } catch (t: Throwable) {
                return "发现配对端口失败：${t.message ?: "网络错误"}"
            } finally {
                try {
                    mdns.stop()
                } catch (_: Throwable) {
                }
            }
        }
        if (useHost.isBlank()) useHost = "127.0.0.1"
        if (usePort <= 0) return "配对端口无效"
        val m = getManager(app)
        return try {
            m.setTimeout(15000, TimeUnit.MILLISECONDS)
            m.pair(useHost, usePort, cleanCode)
            prefs(app).edit().putBoolean(KEY_PAIRED, true).apply()
            // 优先自己 mDNS 发现连接端口并直连（同时记下 host/port，供下次秒连）。
            val disc = discoverHostPort(app, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 8000L)
            if (disc != null && directConnect(m, disc.first, disc.second, 8000L)) {
                saveHostPort(app, disc.first, disc.second)
                notifyConnected()
                null
            } else if (connectInternal(app, m, 8000L)) {
                notifyConnected()
                null
            } else {
                "配对成功，但连接无线调试失败：请保持无线调试开启后重试\n${lastError}".trim()
            }
        } catch (t: Throwable) {
            lastError = t.message ?: "配对失败"
            "配对失败：$lastError"
        }
    }

    private fun directConnect(m: EndmceAdbManager, host: String, port: Int, timeoutMs: Long): Boolean {
        if (m.isConnected) {
            connected = true
            enableTcpNoDelay(m)
            return true
        }
        return try {
            m.setTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            val ok = m.connect(host, port)
            if (ok && m.isConnected) {
                connected = true
                lastError = ""
                enableTcpNoDelay(m)
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            lastError = t.message ?: "连接失败"
            dlog("directConnect $host:$port error: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    /**
     * ADB shell output through the TLS socket is sent as many small WRTE packets
     * (one per line from adbd's PTY). Without TCP_NODELAY, Nagle + delayed ACK on
     * the host A_OKAY packets throttles that to ~30–50 ms per line, so a 100-entry
     * directory listing takes several seconds and can exceed the command timeout.
     * LibADB does not expose the socket, but its AdbConnection keeps it in mSocket.
     */
    private fun enableTcpNoDelay(m: AbsAdbConnectionManager) {
        try {
            val conn = m.adbConnection ?: return
            val f = conn.javaClass.getDeclaredField("mSocket")
            f.isAccessible = true
            val sock = f.get(conn) as? java.net.Socket ?: return
            sock.tcpNoDelay = true
        } catch (t: Throwable) {
        }
    }

    private fun connectInternal(ctx: Context, m: EndmceAdbManager, timeoutMs: Long): Boolean {
        return try {
            m.setTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            val ok = try {
                m.connectTls(ctx, timeoutMs)
            } catch (_: Throwable) {
                false
            }
            if (ok && m.isConnected) {
                connected = true
                lastError = ""
                enableTcpNoDelay(m)
                return true
            }
            val ok2 = try {
                m.autoConnect(ctx, timeoutMs)
            } catch (_: Throwable) {
                false
            }
            if (ok2 && m.isConnected) {
                connected = true
                lastError = ""
                enableTcpNoDelay(m)
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            lastError = t.message ?: "连接失败"
            false
        }
    }

    /** 已配对时尝试自动重连（节流，后台线程调用；返回当前是否已连接）。 */
    fun tryReconnect(ctx: Context): Boolean {
        if (connected && manager?.isConnected == true) return true
        if (!isPaired(ctx)) return false
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (connected && manager?.isConnected == true) return true
            if (now - lastReconnectAt < 6000L) return false
            lastReconnectAt = now
        }
        val app = ctx.applicationContext
        val m = getManager(app)
        if (m.isConnected) {
            connected = true
            notifyConnected()
            return true
        }
        // 1) 上次成功连接的 host:port 直连（端口未变时最快，无需 mDNS）。
        val p = prefs(app)
        val savedHost = p.getString(KEY_HOST, null)
        val savedPort = p.getInt(KEY_PORT, -1)
        if (!savedHost.isNullOrBlank() && savedPort > 0) {
            if (directConnect(m, savedHost, savedPort, 2500L)) {
                notifyConnected()
                return true
            }
        }
        // 2) mDNS 发现无线调试连接端口（vivo 等设备首轮发现可能超过 2.5s，给足 5s）。
        val disc = discoverHostPort(app, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 5000L)
        if (disc != null) {
            if (directConnect(m, disc.first, disc.second, 5000L)) {
                saveHostPort(app, disc.first, disc.second)
                notifyConnected()
                return true
            }
        }
        return false
    }

    /** 配对/重连成功后通知上层刷新目录树。 */
    fun notifyConnected() {
        PrivilegedFs.invalidateModeCache()
        try {
            onConnected?.invoke()
        } catch (_: Throwable) {
        }
    }

    fun disconnect() {
        connected = false
        try {
            manager?.disconnect()
        } catch (_: Throwable) {
        }
        PrivilegedFs.invalidateModeCache()
    }

    /**
     * 通过 ADB `exec:` 服务执行一条 POSIX shell 命令（可选 stdin 字节），返回退出码与 stdout。
     * 非交互执行无 PTY 回显；以唯一标记行读取退出码，避免污染命令输出。
     */
    fun exec(cmd: String, stdin: ByteArray?, timeoutMs: Long = 8000L): Res? {
        val ctx = appCtx ?: return null
        if (!connected || manager?.isConnected != true) {
            if (!tryReconnect(ctx)) return null
        }
        val m = manager ?: return null
        if (!m.isConnected) return null
        val token = "MCE" + java.lang.Long.toString(System.nanoTime(), 36)
        val script = buildString {
            if (stdin != null) {
                // 单行管道（Android sh 对 "| (" 后换行的写法会报 syntax error）。
                append("base64 -d <<'__MCE_DATA__' | sh -c ")
                    .append(shQuote(cmd))
                    .append(" 2>/dev/null\n")
                val b64 = Base64.encodeToString(stdin, Base64.NO_WRAP)
                var i = 0
                while (i < b64.length) {
                    val e = minOf(i + 4096, b64.length)
                    append(b64, i, e)
                    append('\n')
                    i = e
                }
                append("__MCE_DATA__\n")
            } else {
                append("(\n")
                append(cmd)
                append("\n) 2>/dev/null\n")
            }
            append("echo __MCE_DONE_").append(token).append("__:\$?\n")
        }
        val resultRef = AtomicReference<Res?>(null)
        val streamRef = AtomicReference<AdbStream?>(null)
        val worker = Thread({
            var st: AdbStream? = null
            val acc = ByteArrayOutputStream()
            try {
                // shell:<cmd> 直接以命令参数运行脚本（非交互，无输入回显）。
                st = m.openStream("shell:" + script)
                streamRef.set(st)
                val ins = st.openInputStream()
                val buf = ByteArray(4096)
                val marker = "__MCE_DONE_${token}__:"
                val markerBytes = marker.toByteArray(Charsets.UTF_8)
                var markerIdx = -1
                var readCount = 0
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) {
                        dlog("eof reads=$readCount acc=${acc.size()}")
                        break
                    }
                    readCount++
                    acc.write(buf, 0, n)
                    val arr = acc.toByteArray()
                    if (markerIdx < 0) markerIdx = findBytes(arr, markerBytes)
                    if (markerIdx >= 0) {
                        val start = markerIdx + markerBytes.size
                        var j = start
                        while (j < arr.size && arr[j] >= '0'.code.toByte() && arr[j] <= '9'.code.toByte()) j++
                        if (j < arr.size || j > start) {
                            // 数字后需要换行或流尾；若刚好读满数字但还没换行，再读一次
                            if (j == arr.size) {
                                val n2 = ins.read(buf)
                                if (n2 > 0) {
                                    acc.write(buf, 0, n2)
                                    continue
                                }
                            }
                            val code = String(arr, start, j - start, Charsets.US_ASCII).toIntOrNull() ?: 0
                            var outEnd = markerIdx
                            if (outEnd > 0 && arr[outEnd - 1] == '\n'.code.toByte()) outEnd--
                            if (outEnd > 0 && arr[outEnd - 1] == '\r'.code.toByte()) outEnd--
                            val outBytes = arr.copyOfRange(0, outEnd.coerceAtLeast(0))
                            resultRef.set(Res(code, outBytes, ByteArray(0)))
                            break
                        }
                    }
                }
                if (resultRef.get() == null) {
                    val raw = acc.toByteArray()
                    dlog("exec eof no-marker out=${String(raw, 0, minOf(raw.size, 180), Charsets.UTF_8).replace('\n', '|')}")
                }
            } catch (t: Throwable) {
                lastError = t.message ?: "ADB 命令失败"
                val raw = acc.toByteArray()
                val tailStart = maxOf(0, raw.size - 200)
                dlog("exec error: ${t.javaClass.simpleName}: ${t.message} acc=${raw.size} tail=${String(raw, tailStart, raw.size - tailStart, Charsets.UTF_8).replace('\n', '|')}")
            } finally {
                try {
                    st?.close()
                } catch (_: Throwable) {
                }
            }
        }, "endmce-adb-exec")
        worker.isDaemon = true
        worker.start()
        try {
            worker.join(timeoutMs)
        } catch (_: InterruptedException) {
        }
        if (worker.isAlive) {
            try {
                streamRef.get()?.close()
            } catch (_: Throwable) {
            }
            lastError = "ADB 命令超时"
            return null
        }
        return resultRef.get()
    }

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun findBytes(hay: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || hay.size < needle.size) return -1
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) {
                if (hay[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    // ------------------------------------------------------------- manager

    private class EndmceAdbManager(context: Context) : AbsAdbConnectionManager() {
        private val app = context.applicationContext
        private val privateKey: PrivateKey
        private val certificate: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            val loaded = loadOrGenerate(app)
            privateKey = loaded.first
            certificate = loaded.second
            setTimeout(15000, TimeUnit.MILLISECONDS)
        }

        override fun getPrivateKey(): PrivateKey = privateKey
        override fun getCertificate(): Certificate = certificate
        override fun getDeviceName(): String = "endmce"

        private fun loadOrGenerate(ctx: Context): Pair<PrivateKey, Certificate> {
            val keyFile = File(ctx.filesDir, "adb_client.key")
            val certFile = File(ctx.filesDir, "adb_client.der")
            try {
                if (keyFile.isFile && certFile.isFile) {
                    val kf = KeyFactory.getInstance("RSA")
                    val priv = kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                    val cert = CertificateFactory.getInstance("X.509")
                        .generateCertificate(ByteArrayInputStream(certFile.readBytes()))
                    return priv to cert
                }
            } catch (_: Throwable) {
            }
            return try {
                val generated = generate(ctx)
                keyFile.writeBytes(generated.first.encoded)
                certFile.writeBytes(generated.second.encoded)
                generated
            } catch (t: Throwable) {
                throw IllegalStateException("生成 ADB 密钥失败：${t.message}", t)
            }
        }

        private fun generate(ctx: Context): Pair<PrivateKey, Certificate> {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom.getInstance("SHA1PRNG"))
            val kp = kpg.generateKeyPair()
            val publicKey = kp.public
            val priv = kp.private
            val algorithmName = "SHA512withRSA"
            val now = System.currentTimeMillis()
            val notBefore = Date(now)
            val notAfter = Date(now + 10L * 365 * 24 * 3600 * 1000)
            val extensions = CertificateExtensions()
            extensions.set(
                "SubjectKeyIdentifier",
                SubjectKeyIdentifierExtension(KeyIdentifier(publicKey.encoded).identifier),
            )
            val x500 = X500Name("CN=endmce")
            extensions.set("PrivateKeyUsage", PrivateKeyUsageExtension(notBefore, notAfter))
            val validity = CertificateValidity(notBefore, notAfter)
            val info = X509CertInfo()
            info.set("version", CertificateVersion(2))
            info.set("serialNumber", CertificateSerialNumber(Random().nextInt() and Int.MAX_VALUE))
            info.set("algorithmID", CertificateAlgorithmId(AlgorithmId.get(algorithmName)))
            info.set("subject", CertificateSubjectName(x500))
            info.set("key", CertificateX509Key(publicKey))
            info.set("validity", validity)
            info.set("issuer", CertificateIssuerName(x500))
            info.set("extensions", extensions)
            val impl = X509CertImpl(info)
            impl.sign(priv, algorithmName)
            return priv to (impl as Certificate)
        }
    }
}
