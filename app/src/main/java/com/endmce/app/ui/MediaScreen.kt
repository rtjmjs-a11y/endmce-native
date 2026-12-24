package com.endmce.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.endmce.app.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Media types opened inside the app (image viewer / audio player / video player). */
fun mediaKindOf(name: String): String? {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "ico", "tif", "tiff" -> "image"
        "mp3", "flac", "wav", "m4a", "ogg", "aac", "ape", "opus", "mid", "midi", "amr" -> "audio"
        "mp4", "mkv", "mov", "avi", "webm", "3gp", "flv", "m4v", "mpg", "mpeg" -> "video"
        else -> null
    }
}

private fun formatMediaSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun formatDuration(ms: Int): String {
    if (ms <= 0) return "00:00"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}

@Composable
fun MediaScreen(state: AppState) {
    val path = state.mediaPath
    if (path == null) {
        LaunchedEffect(Unit) { state.screen = "browser" }
        return
    }
    val file = File(path)
    val kindLabel = when (state.mediaKind) {
        "image" -> "图像"
        "audio" -> "音频"
        "video" -> "视频"
        else -> "媒体"
    }
    val sourcePath = state.mediaSourcePath ?: path
    val sourceFile = File(sourcePath)
    val infoFile = if (sourceFile.exists() && !sourcePath.contains("!/")) sourceFile else file
    val size = try {
        if (infoFile.exists()) infoFile.length() else 0L
    } catch (e: Exception) {
        0L
    }
    val modified = try {
        infoFile.lastModified()
    } catch (e: Exception) {
        0L
    }
    val ext = sourceFile.name.substringAfterLast('.', "").uppercase(Locale.ROOT)
    var dims by remember(path) { mutableStateOf<Pair<Int, Int>?>(null) }
    var durationMs by remember(path) { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        // Top bar (same rhythm as the editor).
        Row(
            modifier = Modifier.fillMaxWidth().height(50.dp).background(Palette.Panel).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIconButton(IconKind.Back, "返回文件列表", size = 40.dp, iconSize = 20.dp) {
                state.screen = "browser"
            }
            FileTypeBadge(file.name, size = 30.dp, iconSize = 17.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                Text(
                    text = file.name,
                    color = Palette.TextHi,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = "$kindLabel · ${formatMediaSize(size)} · ${file.parent ?: ""}",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.mediaKind == "image") {
                Box(
                    modifier = Modifier
                        .clip(ShapeMedium)
                        .background(Palette.PanelHi)
                        .border(1.dp, Palette.Line, ShapeMedium)
                        .pressable { state.launchEndpixEdit() }
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FlatIcon(IconKind.Edit, Palette.Accent, Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "endpix 编辑",
                            color = Palette.TextHi,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (state.mediaKind) {
                "image" -> ImageMedia(path, state.mediaReload) { w, h ->
                    if (w > 0 && h > 0) dims = Pair(w, h)
                }
                "audio" -> AudioMedia(path) { d ->
                    if (d > 0) durationMs = d
                }
                "video" -> VideoMedia(path) { w, h, d ->
                    if (w > 0 && h > 0) dims = Pair(w, h)
                    if (d > 0) durationMs = d
                }
                else -> MediaError("不支持的媒体类型")
            }
        }
        MediaInfoBar(
            kind = state.mediaKind,
            dims = dims,
            durationMs = durationMs,
            size = size,
            modified = modified,
            ext = ext,
            displayPath = sourcePath,
        )
    }
}

@Composable
private fun MediaInfoBar(
    kind: String,
    dims: Pair<Int, Int>?,
    durationMs: Int,
    size: Long,
    modified: Long,
    ext: String,
    displayPath: String,
) {
    Column(Modifier.fillMaxWidth().background(Palette.Panel)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (kind == "image" || kind == "video") {
                    MediaInfoPair("尺寸", dims?.let { "${it.first} × ${it.second} px" } ?: "读取中…")
                }
                if (kind == "audio" || kind == "video") {
                    MediaInfoPair("时长", formatDuration(durationMs))
                }
                MediaInfoPair("大小", formatMediaSize(size))
            }
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (ext.isNotEmpty()) MediaInfoPair("格式", ext)
                MediaInfoPair("修改", formatMediaTime(modified))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = displayPath,
                color = Palette.TextLow,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MediaInfoPair(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.TextLow, fontSize = 10.sp)
        Spacer(Modifier.width(4.dp))
        Text(
            text = value,
            color = Palette.TextHi,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

private fun formatMediaTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return try {
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(java.util.Date(ms))
    } catch (e: Exception) {
        "—"
    }
}

// ===========================================================================
// Image viewer (pinch zoom / pan / double-tap / animated GIF & WebP)
// ===========================================================================

private data class DecodedImage(val drawable: Drawable, val width: Int, val height: Int)

@Composable
private fun ImageMedia(path: String, reloadKey: Int, onDims: (Int, Int) -> Unit) {
    val context = LocalContext.current
    var drawable by remember(path, reloadKey) { mutableStateOf<Drawable?>(null) }
    var loading by remember(path, reloadKey) { mutableStateOf(true) }
    var error by remember(path, reloadKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(path, reloadKey) {
        loading = true
        error = null
        drawable = null
        val result: Any? = withContext(Dispatchers.IO) {
            try {
                decodeImage(context, path)
            } catch (t: Throwable) {
                t
            }
        }
        when (result) {
            is DecodedImage -> {
                drawable = result.drawable
                if (result.width > 0 && result.height > 0) onDims(result.width, result.height)
                error = null
            }
            is Throwable -> error = result.message ?: "无法解码图像"
            else -> error = "无法解码图像"
        }
        loading = false
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx -> ZoomImageView(ctx) },
            update = { v ->
                if (loading) {
                    v.clearMedia()
                } else {
                    val d = drawable
                    if (d != null && v.tag !== d) {
                        v.tag = d
                        v.setMediaDrawable(d)
                    }
                }
            },
        )
        if (loading) {
            Text("正在加载图像…", color = Palette.TextMid, fontSize = 13.sp)
        }
        if (error != null) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconBadge(IconKind.FileImage, Palette.Danger, size = 56.dp, iconSize = 30.dp)
                Spacer(Modifier.height(12.dp))
                Text("无法打开图像", color = Palette.TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Text(
                    error ?: "",
                    color = Palette.TextMid,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun decodeImage(context: Context, path: String): DecodedImage? {
    val file = File(path)
    if (!file.exists()) throw java.io.IOException("文件不存在")
    if (Build.VERSION.SDK_INT >= 28) {
        try {
            val source = ImageDecoder.createSource(file)
            var origW = 0
            var origH = 0
            val d = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                val w = info.size.width.coerceAtLeast(1)
                val h = info.size.height.coerceAtLeast(1)
                origW = w
                origH = h
                val maxDim = max(w, h)
                val limit = 4096
                if (maxDim > limit) {
                    val s = limit.toFloat() / maxDim
                    decoder.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            return DecodedImage(d, origW, origH)
        } catch (t: Throwable) {
            // Some formats (e.g. ICO) are handled by BitmapFactory below.
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val maxDim = max(bounds.outWidth, bounds.outHeight)
    while (maxDim / sample > 4096) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
    return DecodedImage(BitmapDrawable(context.resources, bmp), bounds.outWidth, bounds.outHeight)
}

/** ImageView driven by a matrix: pinch zoom, drag pan, double-tap zoom/fit. */
private class ZoomImageView(context: Context) : ImageView(context) {
    private val matrix = Matrix()
    private var baseScale = 1f
    private var curScale = 1f
    private var maxScale = 4f
    private var transX = 0f
    private var transY = 0f
    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (drawable == null || curScale <= 0f) return false
            val factor = detector.scaleFactor
            val newScale = (curScale * factor).coerceIn(baseScale * 0.5f, maxScale)
            val fx = detector.focusX
            val fy = detector.focusY
            transX = fx - (fx - transX) * (newScale / curScale)
            transY = fy - (fy - transY) * (newScale / curScale)
            curScale = newScale
            clampAndApply()
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (drawable == null || curScale <= 0f) return false
            if (curScale > baseScale * 1.35f) {
                fitToView()
            } else {
                val newScale = (baseScale * 2.5f).coerceAtMost(maxScale)
                transX = e.x - (e.x - transX) * (newScale / curScale)
                transY = e.y - (e.y - transY) * (newScale / curScale)
                curScale = newScale
                clampAndApply()
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        setBackgroundColor(Palette.Ink.toArgb())
        isClickable = true
    }

    fun setMediaDrawable(d: Drawable?) {
        setImageDrawable(d)
        if (d == null) return
        if (Build.VERSION.SDK_INT >= 28 && d is android.graphics.drawable.AnimatedImageDrawable) {
            try {
                if (!d.isRunning) d.start()
            } catch (t: Throwable) {
                // Static fallback still renders.
            }
        }
        if (width > 0 && height > 0) fitToView() else post { fitToView() }
    }

    fun clearMedia() {
        setImageDrawable(null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (drawable != null && w > 0 && h > 0 && baseScale <= 0f) fitToView()
    }

    private fun fitToView() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth
        val dh = d.intrinsicHeight
        if (dw <= 0 || dh <= 0 || width <= 0 || height <= 0) return
        baseScale = min(width.toFloat() / dw, height.toFloat() / dh)
        if (baseScale <= 0f) return
        maxScale = max(baseScale * 8f, min(baseScale * 8f, 8f)).coerceAtLeast(baseScale)
        curScale = baseScale
        transX = (width - dw * curScale) / 2f
        transY = (height - dh * curScale) / 2f
        clampAndApply()
    }

    private fun clampAndApply() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth * curScale
        val dh = d.intrinsicHeight * curScale
        transX = if (dw <= width) (width - dw) / 2f else transX.coerceIn(width - dw, 0f)
        transY = if (dh <= height) (height - dh) / 2f else transY.coerceIn(height - dh, 0f)
        matrix.reset()
        matrix.postScale(curScale, curScale)
        matrix.postTranslate(transX, transY)
        imageMatrix = matrix
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return false
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (abs(dx) > 0.5f || abs(dy) > 0.5f) {
                        transX += dx
                        transY += dy
                        clampAndApply()
                    }
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                if (remaining < event.pointerCount) {
                    lastX = event.getX(remaining)
                    lastY = event.getY(remaining)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }
}

// ===========================================================================
// Audio player
// ===========================================================================

@Composable
private fun AudioMedia(path: String, onDuration: (Int) -> Unit) {
    val file = File(path)
    val activityView = LocalView.current
    var prepared by remember(path) { mutableStateOf(false) }
    var playing by remember(path) { mutableStateOf(false) }
    var duration by remember(path) { mutableStateOf(0) }
    var position by remember(path) { mutableStateOf(0) }
    var dragging by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    val playerRef = remember(path) { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(path, playing) {
        activityView.keepScreenOn = playing
        onDispose { activityView.keepScreenOn = false }
    }

    DisposableEffect(path) {
        val player = MediaPlayer()
        playerRef.value = player
        try {
            player.setDataSource(path)
            player.setOnPreparedListener { mp ->
                duration = mp.duration.coerceAtLeast(0)
                if (duration > 0) onDuration(duration)
                prepared = true
            }
            player.setOnCompletionListener {
                playing = false
                position = duration
            }
            player.setOnErrorListener { _, what, extra ->
                error = "播放失败（$what, $extra）"
                playing = false
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            error = e.message ?: "无法打开音频"
        }
        onDispose {
            try {
                player.release()
            } catch (e: Exception) {
                // Already released.
            }
            playerRef.value = null
        }
    }

    LaunchedEffect(playing, path) {
        while (playing) {
            val mp = playerRef.value
            if (mp != null) {
                try {
                    if (!dragging) position = mp.currentPosition
                } catch (e: Exception) {
                    // Ignore transient player state errors.
                }
                try {
                    playing = mp.isPlaying
                } catch (e: Exception) {
                    playing = false
                }
            }
            delay(200)
        }
    }

    fun togglePlay() {
        val mp = playerRef.value ?: return
        if (!prepared || error != null) return
        try {
            if (mp.isPlaying) {
                mp.pause()
                playing = false
            } else {
                if (duration > 0 && position >= duration - 150) {
                    mp.seekTo(0)
                    position = 0
                }
                mp.start()
                playing = true
            }
        } catch (e: Exception) {
            error = e.message ?: "播放失败"
            playing = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(132.dp)
                .clip(ShapeLarge)
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, ShapeLarge),
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(IconKind.Music, Palette.Success, Modifier.size(58.dp))
        }
        Spacer(Modifier.height(22.dp))
        Text(
            text = file.name,
            color = Palette.TextHi,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        val info = when {
            error != null -> error ?: "播放失败"
            !prepared -> "正在准备音频…"
            else -> "音频 · ${formatDuration(duration)}"
        }
        Text(
            text = info,
            color = if (error != null) Palette.Danger else Palette.TextMid,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(30.dp))

        val maxMs = duration.coerceAtLeast(1)
        Slider(
            value = position.toFloat().coerceIn(0f, maxMs.toFloat()),
            onValueChange = { v ->
                dragging = true
                position = v.toInt().coerceIn(0, maxMs)
            },
            onValueChangeFinished = {
                dragging = false
                try {
                    playerRef.value?.seekTo(position)
                } catch (e: Exception) {
                    // Ignore seek errors.
                }
            },
            valueRange = 0f..maxMs.toFloat(),
            enabled = prepared && error == null && duration > 0,
            colors = SliderDefaults.colors(
                thumbColor = Palette.Accent,
                activeTrackColor = Palette.Accent,
                inactiveTrackColor = Palette.PanelActive,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDuration(position), color = Palette.TextLow, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(formatDuration(duration), color = Palette.TextLow, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(26.dp))
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(if (prepared && error == null) Palette.Accent else Palette.PanelActive)
                .pressable(enabled = prepared && error == null) { togglePlay() },
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(
                kind = if (playing) IconKind.Pause else IconKind.Play,
                tint = if (prepared && error == null) Palette.Ink else Palette.TextLow,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

// ===========================================================================
// Video player
// ===========================================================================

@Composable
private fun VideoMedia(path: String, onInfo: (Int, Int, Int) -> Unit) {
    val file = File(path)
    val activityView = LocalView.current
    var prepared by remember(path) { mutableStateOf(false) }
    var playing by remember(path) { mutableStateOf(false) }
    var duration by remember(path) { mutableStateOf(0) }
    var position by remember(path) { mutableStateOf(0) }
    var dragging by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var videoW by remember(path) { mutableStateOf(0) }
    var videoH by remember(path) { mutableStateOf(0) }
    val playerRef = remember(path) { mutableStateOf<MediaPlayer?>(null) }
    val surfaceRef = remember(path) { mutableStateOf<Surface?>(null) }
    val surface = surfaceRef.value

    DisposableEffect(path, playing) {
        activityView.keepScreenOn = playing
        onDispose { activityView.keepScreenOn = false }
    }

    // TextureView (not SurfaceView) keeps the video inside the normal view
    // hierarchy, so it renders reliably under Compose overlays and animations.
    DisposableEffect(path, surface) {
        val surf = surface
        if (surf == null) {
            onDispose { }
        } else {
            val mp = MediaPlayer()
            playerRef.value = mp
            try {
                mp.setDataSource(path)
                mp.setSurface(surf)
                mp.setOnPreparedListener { p ->
                    duration = p.duration.coerceAtLeast(0)
                    videoW = p.videoWidth
                    videoH = p.videoHeight
                    onInfo(videoW, videoH, duration)
                    prepared = true
                }
                mp.setOnVideoSizeChangedListener { _, w, h ->
                    if (w > 0 && h > 0) {
                        videoW = w
                        videoH = h
                        onInfo(w, h, duration)
                    }
                }
                mp.setOnCompletionListener {
                    playing = false
                    position = duration
                }
                mp.setOnErrorListener { _, what, extra ->
                    error = "无法播放视频（$what, $extra）"
                    playing = false
                    true
                }
                mp.prepareAsync()
            } catch (e: Exception) {
                error = e.message ?: "无法打开视频"
            }
            onDispose {
                try {
                    mp.release()
                } catch (e: Exception) {
                    // Already released.
                }
                if (playerRef.value === mp) playerRef.value = null
            }
        }
    }

    LaunchedEffect(playing, path) {
        while (playing) {
            val mp = playerRef.value
            if (mp != null) {
                try {
                    if (!dragging) position = mp.currentPosition
                    playing = mp.isPlaying
                } catch (e: Exception) {
                    playing = false
                }
            }
            delay(200)
        }
    }

    fun togglePlay() {
        val mp = playerRef.value ?: return
        if (!prepared || error != null) return
        try {
            if (mp.isPlaying) {
                position = mp.currentPosition
                mp.pause()
                playing = false
            } else {
                if (duration > 0 && position >= duration - 200) {
                    mp.seekTo(0)
                    position = 0
                }
                mp.start()
                playing = true
            }
        } catch (e: Exception) {
            error = e.message ?: "播放失败"
            playing = false
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val aspect = if (videoW > 0 && videoH > 0) videoW.toFloat() / videoH else 16f / 9f
                val boxAspect = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
                val vw = if (boxAspect > aspect) maxHeight * aspect else maxWidth
                val vh = if (boxAspect > aspect) maxHeight else maxWidth / aspect
                AndroidView(
                    modifier = Modifier.size(vw, vh),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    surfaceRef.value = Surface(st)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    surfaceRef.value = null
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                            }
                        }
                    },
                )
            }
            if (error != null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    IconBadge(IconKind.FileVideo, Palette.Danger, size = 56.dp, iconSize = 30.dp)
                    Spacer(Modifier.height(12.dp))
                    Text("无法打开视频", color = Palette.TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text(error ?: "", color = Palette.TextMid, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            } else if (!playing) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(if (prepared) Palette.Accent.copy(alpha = 0.92f) else Palette.PanelActive.copy(alpha = 0.85f))
                        .pressable(enabled = prepared) { togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    FlatIcon(
                        IconKind.Play,
                        if (prepared) Palette.Ink else Palette.TextLow,
                        Modifier.size(30.dp),
                    )
                }
            } else {
                // Hide the centre overlay while the video is playing.
                Spacer(Modifier.size(1.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Column(
            modifier = Modifier.fillMaxWidth().background(Palette.Panel).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = when {
                    error != null -> error ?: "播放失败"
                    !prepared -> "正在准备视频…"
                    else -> file.name
                },
                color = if (error != null) Palette.Danger else Palette.TextMid,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (prepared && error == null) Palette.Accent else Palette.PanelActive)
                        .pressable(enabled = prepared && error == null) { togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    FlatIcon(
                        if (playing) IconKind.Pause else IconKind.Play,
                        if (prepared && error == null) Palette.Ink else Palette.TextLow,
                        Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                val maxMs = duration.coerceAtLeast(1)
                Slider(
                    modifier = Modifier.weight(1f),
                    value = position.toFloat().coerceIn(0f, maxMs.toFloat()),
                    onValueChange = { v ->
                        dragging = true
                        position = v.toInt().coerceIn(0, maxMs)
                    },
                    onValueChangeFinished = {
                        dragging = false
                        try {
                            playerRef.value?.seekTo(position)
                        } catch (e: Exception) {
                            // Ignore seek errors.
                        }
                    },
                    valueRange = 0f..maxMs.toFloat(),
                    enabled = prepared && error == null && duration > 0,
                    colors = SliderDefaults.colors(
                        thumbColor = Palette.Accent,
                        activeTrackColor = Palette.Accent,
                        inactiveTrackColor = Palette.PanelActive,
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "${formatDuration(position)} / ${formatDuration(duration)}",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MediaError(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, color = Palette.TextMid, fontSize = 13.sp)
    }
}
