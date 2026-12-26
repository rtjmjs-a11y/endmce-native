package com.endmce.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

/**
 * 自定义编辑器 / 界面背景：
 *  - 静态图片（图像文件，可选 填充裁剪 / 完整适应 / 拉伸铺满，带编辑器遮罩）；
 *  - 动态 HTML（单文件，支持 CSS/JS 动画，使用后台透明 WebView 渲染）；
 *  - 备份复制到应用私有目录，重启后恢复；提供恢复默认背景。
 */
object BackgroundStore {
    const val MODE_DEFAULT = "default"
    const val MODE_IMAGE = "image"
    const val MODE_HTML = "html"

    const val REQ_IMAGE = 0x4B01
    const val REQ_HTML = 0x4B02

    const val SCALE_CROP = 0
    const val SCALE_FIT = 1
    const val SCALE_STRETCH = 2

    private const val PREF = "endmce_bg_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_FILE = "file"
    private const val KEY_NAME = "name"
    private const val KEY_SCALE = "scale"
    private const val KEY_DIM = "dim"
    private const val KEY_CROP_SCALE = "crop_scale"
    private const val KEY_CROP_X = "crop_x"
    private const val KEY_CROP_Y = "crop_y"
    const val CROP_MIN_SCALE = 1f
    const val CROP_MAX_SCALE = 3f
    private const val MAX_HTML_BYTES = 16L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 48L * 1024 * 1024
    private const val MAX_BITMAP_DIM = 2048

    var mode by mutableStateOf(MODE_DEFAULT)
        private set
    var filePath by mutableStateOf("")
        private set
    var displayName by mutableStateOf("")
        private set
    var scaleMode by mutableIntStateOf(SCALE_CROP)
        private set
    var dimPercent by mutableIntStateOf(45)
        private set
    /** 填充裁剪的裁剪区域：缩放倍数（1..3）与 -1..1 归一化平移（相对可移动余量）。 */
    var cropScale by mutableFloatStateOf(1f)
        private set
    var cropPanX by mutableFloatStateOf(0f)
        private set
    var cropPanY by mutableFloatStateOf(0f)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var importing by mutableStateOf(false)
        private set
    var imageBitmap by mutableStateOf<ImageBitmap?>(null)
        private set

    private var initialized = false
    private var appCtx: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val bgWebViews = ArrayList<WebView>()
    private var foreground = true

    private class Imported(
        val mode: String,
        val file: File,
        val name: String,
        val bmp: Bitmap?,
    )

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun dir(ctx: Context): File = File(ctx.filesDir, "custom_bg").apply { mkdirs() }

    fun init(ctx: Context) {
        if (initialized) return
        initialized = true
        val app = ctx.applicationContext ?: ctx
        appCtx = app
        val p = prefs(app)
        val m = p.getString(KEY_MODE, MODE_DEFAULT) ?: MODE_DEFAULT
        val fp = p.getString(KEY_FILE, "") ?: ""
        val f = File(fp)
        if (m != MODE_DEFAULT && (fp.isBlank() || !f.isFile)) {
            mode = MODE_DEFAULT
            filePath = ""
            displayName = ""
            p.edit().clear().apply()
        } else {
            mode = m
            filePath = if (m == MODE_DEFAULT) "" else fp
            displayName = if (m == MODE_DEFAULT) "" else (p.getString(KEY_NAME, "") ?: f.name)
            scaleMode = p.getInt(KEY_SCALE, SCALE_CROP).coerceIn(0, 2)
            dimPercent = p.getInt(KEY_DIM, 45).coerceIn(0, 90)
            cropScale = p.getFloat(KEY_CROP_SCALE, 1f).coerceIn(CROP_MIN_SCALE, CROP_MAX_SCALE)
            cropPanX = p.getFloat(KEY_CROP_X, 0f).coerceIn(-1f, 1f)
            cropPanY = p.getFloat(KEY_CROP_Y, 0f).coerceIn(-1f, 1f)
            if (m == MODE_IMAGE && fp.isNotBlank()) {
                val targetPath = fp
                // 冷启动异步解码，避免拖慢首帧。
                Thread {
                    val bmp = decodeFile(File(targetPath))
                    main.post {
                        if (mode == MODE_IMAGE && filePath == targetPath) {
                            imageBitmap = bmp?.asImageBitmap()
                        }
                    }
                }.start()
            }
        }
        // 清理可能残留的临时文件
        try {
            dir(app).listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".tmp")) f.delete()
            }
        } catch (_: Throwable) {
        }
    }

    fun isCustomActive(): Boolean =
        mode != MODE_DEFAULT && filePath.isNotBlank() && File(filePath).isFile

    fun updateScaleMode(value: Int) {
        val v = value.coerceIn(0, 2)
        if (v == scaleMode) return
        scaleMode = v
        appCtx?.let { prefs(it).edit().putInt(KEY_SCALE, v).apply() }
    }

    fun updateDimPercent(percent: Int) {
        val v = percent.coerceIn(0, 90)
        if (v == dimPercent) return
        dimPercent = v
        appCtx?.let { prefs(it).edit().putInt(KEY_DIM, v).apply() }
    }

    /** 更新填充裁剪的裁剪区域（缩放 1..3、平移 -1..1 归一化）并持久化。 */
    fun updateCrop(scale: Float, panX: Float, panY: Float) {
        val s = scale.coerceIn(CROP_MIN_SCALE, CROP_MAX_SCALE)
        val x = panX.coerceIn(-1f, 1f)
        val y = panY.coerceIn(-1f, 1f)
        if (s == cropScale && x == cropPanX && y == cropPanY) return
        cropScale = s
        cropPanX = x
        cropPanY = y
        appCtx?.let {
            prefs(it).edit()
                .putFloat(KEY_CROP_SCALE, s)
                .putFloat(KEY_CROP_X, x)
                .putFloat(KEY_CROP_Y, y)
                .apply()
        }
    }

    fun restoreDefault(ctx: Context) {
        val app = ctx.applicationContext ?: ctx
        try {
            dir(app).listFiles()?.forEach { f ->
                if (f.isFile) {
                    try {
                        f.delete()
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            prefs(app).edit().clear().apply()
        } catch (_: Throwable) {
        }
        mode = MODE_DEFAULT
        filePath = ""
        displayName = ""
        scaleMode = SCALE_CROP
        dimPercent = 45
        cropScale = 1f
        cropPanX = 0f
        cropPanY = 0f
        imageBitmap = null
        revision += 1
    }

    fun findActivity(ctx: Context?): Activity? {
        var c = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    fun launchPicker(activity: Activity, kind: String): Boolean {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            if (kind == MODE_HTML) {
                type = "*/*"
            } else {
                type = "image/*"
            }
        }
        val code = if (kind == MODE_HTML) REQ_HTML else REQ_IMAGE
        return try {
            activity.startActivityForResult(intent, code)
            true
        } catch (_: Throwable) {
            try {
                val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = if (kind == MODE_HTML) "*/*" else "image/*"
                }
                activity.startActivityForResult(fallback, code)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    /** Import SAF result off the main thread, then apply state + report toast message. */
    fun importAsync(ctx: Context, kind: String, uri: Uri, onDone: ((String) -> Unit)? = null) {
        val app = ctx.applicationContext ?: ctx
        importing = true
        Thread {
            var imported: Imported? = null
            var error = ""
            try {
                imported = copyAndValidate(app, kind, uri)
            } catch (e: Throwable) {
                error = e.message ?: "导入失败"
            }
            val result = imported
            main.post {
                importing = false
                if (result != null) {
                    applyImported(app, result)
                    val msg = if (result.mode == MODE_IMAGE) {
                        "已设置图片背景：${result.name}"
                    } else {
                        "已设置动态 HTML 背景：${result.name}"
                    }
                    onDone?.invoke(msg)
                } else {
                    onDone?.invoke(error.ifBlank { "导入失败" })
                }
            }
        }.start()
    }

    private fun copyAndValidate(ctx: Context, kind: String, uri: Uri): Imported {
        val resolver = ctx.contentResolver
        val name = queryDisplayName(ctx, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "background"
        val folder = dir(ctx)
        val stamp = System.currentTimeMillis()
        if (kind == MODE_HTML) {
            val bytes = readLimited(resolver.openInputStream(uri), MAX_HTML_BYTES, "HTML 文件过大（上限 16MB）")
            if (bytes.isEmpty()) throw IllegalStateException("HTML 文件为空")
            val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n').lowercase()
            val lowerName = name.lowercase()
            val htmlLike = lowerName.endsWith(".html") || lowerName.endsWith(".htm") ||
                lowerName.endsWith(".xhtml") || head.startsWith("<")
            if (!htmlLike) throw IllegalStateException("请选择 .html 文件")
            val dst = File(folder, "bg_html_$stamp.html")
            dst.writeBytes(bytes)
            return Imported(MODE_HTML, dst, name, null)
        } else {
            val dst = File(folder, "bg_image_$stamp.img")
            var total = 0L
            try {
                val ins = resolver.openInputStream(uri) ?: throw IllegalStateException("无法读取图片文件")
                ins.use { input ->
                    dst.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_IMAGE_BYTES) throw IllegalStateException("图片文件过大（上限 48MB）")
                            out.write(buf, 0, n)
                        }
                    }
                }
                val bmp = decodeFile(dst) ?: throw IllegalStateException("无法解析图片文件")
                return Imported(MODE_IMAGE, dst, name, bmp)
            } catch (e: Throwable) {
                try {
                    dst.delete()
                } catch (_: Throwable) {
                }
                throw e
            }
        }
    }

    private fun applyImported(ctx: Context, imp: Imported) {
        try {
            dir(ctx).listFiles()?.forEach { f ->
                if (f.isFile && f.absolutePath != imp.file.absolutePath) {
                    try {
                        f.delete()
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
        mode = imp.mode
        filePath = imp.file.absolutePath
        displayName = imp.name
        imageBitmap = if (imp.mode == MODE_IMAGE) imp.bmp?.asImageBitmap() else null
        if (imp.mode == MODE_IMAGE) {
            cropScale = 1f
            cropPanX = 0f
            cropPanY = 0f
        }
        revision += 1
        try {
            prefs(ctx).edit()
                .putString(KEY_MODE, imp.mode)
                .putString(KEY_FILE, imp.file.absolutePath)
                .putString(KEY_NAME, imp.name)
                .putInt(KEY_SCALE, scaleMode)
                .putInt(KEY_DIM, dimPercent)
                .putFloat(KEY_CROP_SCALE, cropScale)
                .putFloat(KEY_CROP_X, cropPanX)
                .putFloat(KEY_CROP_Y, cropPanY)
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun readLimited(input: java.io.InputStream?, limit: Long, tooLargeMsg: String): ByteArray {
        val ins = input ?: throw IllegalStateException("无法读取文件")
        ins.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > limit) throw IllegalStateException(tooLargeMsg)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() } else null
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeFile(file: File): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val maxDim = maxOf(w, h)
                    if (maxDim > MAX_BITMAP_DIM && maxDim > 0) {
                        val scale = MAX_BITMAP_DIM.toFloat() / maxDim
                        decoder.setTargetSize(
                            (w * scale).toInt().coerceAtLeast(1),
                            (h * scale).toInt().coerceAtLeast(1),
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_BITMAP_DIM) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    },
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    // -------------------------------------------------------- background WebViews

    internal fun registerWebView(wv: WebView) {
        if (!bgWebViews.contains(wv)) bgWebViews.add(wv)
        if (!foreground) {
            try {
                wv.onPause()
            } catch (_: Throwable) {
            }
        }
    }

    internal fun unregisterWebView(wv: WebView) {
        bgWebViews.remove(wv)
    }

    fun setForeground(on: Boolean) {
        foreground = on
        bgWebViews.toList().forEach { wv ->
            try {
                if (on) wv.onResume() else wv.onPause()
            } catch (_: Throwable) {
            }
        }
    }
}

/**
 * 渲染背景图片：填充裁剪使用可调裁剪区域（缩放 cropScale 1..3 + 归一化平移 panX/panY），
 * 完整适应 / 拉伸铺满沿用 ContentScale。背景设置的小窗与裁剪预览均复用此实现。
 */
@Composable
fun BackgroundImageLayer(
    bitmap: ImageBitmap,
    scaleMode: Int,
    cropScale: Float,
    panX: Float,
    panY: Float,
    modifier: Modifier = Modifier,
) {
    if (scaleMode == BackgroundStore.SCALE_CROP) {
        Canvas(modifier) {
            val bw = bitmap.width.toFloat()
            val bh = bitmap.height.toFloat()
            if (bw <= 0f || bh <= 0f || size.width <= 0f || size.height <= 0f) return@Canvas
            val base = maxOf(size.width / bw, size.height / bh)
            val s = base * cropScale.coerceIn(BackgroundStore.CROP_MIN_SCALE, BackgroundStore.CROP_MAX_SCALE)
            val dw = bw * s
            val dh = bh * s
            val maxPanX = ((dw - size.width) / 2f).coerceAtLeast(0f)
            val maxPanY = ((dh - size.height) / 2f).coerceAtLeast(0f)
            val cx = size.width / 2f + panX.coerceIn(-1f, 1f) * maxPanX
            val cy = size.height / 2f + panY.coerceIn(-1f, 1f) * maxPanY
            val dstW = dw.roundToInt().coerceAtLeast(1)
            val dstH = dh.roundToInt().coerceAtLeast(1)
            drawImage(
                image = bitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bitmap.width, bitmap.height),
                dstOffset = IntOffset(
                    (cx - dw / 2f).roundToInt(),
                    (cy - dh / 2f).roundToInt(),
                ),
                dstSize = IntSize(dstW, dstH),
                filterQuality = FilterQuality.Medium,
            )
        }
    } else {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = modifier,
            contentScale = if (scaleMode == BackgroundStore.SCALE_FIT) ContentScale.Fit else ContentScale.FillBounds,
        )
    }
}

/**
 * 自定义背景层：有自定义设置时渲染图片或动态 HTML，否则回退到传入的默认背景。
 */
@Composable
fun AppBackgroundLayer(modifier: Modifier = Modifier, default: @Composable (Modifier) -> Unit) {
    val ctx = LocalContext.current
    BackgroundStore.init(ctx)
    val mode = BackgroundStore.mode
    val path = BackgroundStore.filePath
    val active = mode != BackgroundStore.MODE_DEFAULT && path.isNotBlank()
    if (!active) {
        default(modifier)
        return
    }
    if (mode == BackgroundStore.MODE_IMAGE) {
        val bmp = BackgroundStore.imageBitmap
        val scaleMode = BackgroundStore.scaleMode
        val cropScale = BackgroundStore.cropScale
        val panX = BackgroundStore.cropPanX
        val panY = BackgroundStore.cropPanY
        Box(modifier.background(Palette.Ink), contentAlignment = Alignment.Center) {
            if (bmp != null) {
                BackgroundImageLayer(
                    bitmap = bmp,
                    scaleMode = scaleMode,
                    cropScale = cropScale,
                    panX = panX,
                    panY = panY,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    } else {
        val rev = BackgroundStore.revision
        Box(modifier.background(Palette.Ink)) {
            key(path, rev) {
                HtmlBackgroundView(path = path, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/**
 * 等 WebView 完成首次布局（拿到真实宽高）后再加载页面。
 * 注意：WebView 必须放在 FrameLayout 里并带 MATCH_PARENT LayoutParams，
 * 否则 Compose 直接托管时 Chromium 的初始包含块高度会按 0 计算，
 * html/body 的 height:100% 与 vh/vmax 全部失效（动态背景只显示绝对定位元素）。
 */
private fun loadHtmlWhenSized(wv: WebView, url: String) {
    var fired = false
    var scheduled = false
    fun scheduleFire(delayMs: Long) {
        if (fired || scheduled) return
        scheduled = true
        wv.postDelayed({
            scheduled = false
            if (fired) return@postDelayed
            if (wv.width <= 0 || wv.height <= 0) return@postDelayed
            fired = true
            try {
                wv.loadUrl(url)
            } catch (_: Throwable) {
            }
        }, delayMs)
    }
    var tries = 80
    val poll = object : Runnable {
        override fun run() {
            if (fired) return
            if (wv.width > 0 && wv.height > 0) {
                scheduleFire(32)
            } else if (tries-- > 0) {
                wv.postDelayed(this, 25)
            } else {
                fired = true
                try {
                    wv.loadUrl(url)
                } catch (_: Throwable) {
                }
            }
        }
    }
    wv.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
        if (r - l > 0 && b - t > 0) scheduleFire(32)
    }
    wv.post(poll)
}

/**
 * 透明、不可交互的后台 WebView：运行本地 HTML 动态背景（JS/CSS/媒体），拦截触摸与跳转。
 */
@Composable
private fun HtmlBackgroundView(path: String, modifier: Modifier = Modifier) {
    val holder = remember { arrayOfNulls<WebView>(1) }
    DisposableEffect(path) {
        onDispose {
            val wv = holder[0]
            holder[0] = null
            if (wv != null) {
                BackgroundStore.unregisterWebView(wv)
                try {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.destroy()
                } catch (_: Throwable) {
                }
            }
        }
    }
    val fileUrl = remember(path) { Uri.fromFile(File(path)).toString() }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val frame = FrameLayout(ctx)
            val web = WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                isClickable = false
                isLongClickable = false
                setOnTouchListener { _, _ -> true }
                val s = settings
                s.javaScriptEnabled = true
                s.domStorageEnabled = true
                s.allowFileAccess = true
                s.mediaPlaybackRequiresUserGesture = false
                s.loadsImagesAutomatically = true
                s.cacheMode = WebSettings.LOAD_DEFAULT
                s.useWideViewPort = false
                s.loadWithOverviewMode = false
                s.builtInZoomControls = false
                s.displayZoomControls = false
                s.setSupportZoom(false)
                s.javaScriptCanOpenWindowsAutomatically = false
                s.setSupportMultipleWindows(false)
                s.textZoom = 100
                if (Build.VERSION.SDK_INT >= 33) s.setAlgorithmicDarkeningAllowed(false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val u = request.url?.toString() ?: return true
                        return !u.startsWith(fileUrl)
                    }

                }
                webChromeClient = object : WebChromeClient() {
                    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                        result?.confirm()
                        return true
                    }

                    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                        result?.confirm()
                        return true
                    }

                    override fun onJsPrompt(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        defaultValue: String?,
                        result: JsPromptResult?,
                    ): Boolean {
                        result?.confirm()
                        return true
                    }
                }
                holder[0] = this
                BackgroundStore.registerWebView(this)
                loadHtmlWhenSized(this, fileUrl)
            }
            frame.addView(
                web,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            frame
        },
        update = { },
    )
}
