package com.endmce.app.ui

import android.animation.ValueAnimator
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
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.endmce.app.AppState
import com.endmce.app.audio.AudioConvert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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

// ===========================================================================
// Frame
// ===========================================================================

@Composable
fun MediaScreen(state: AppState) {
    val path = state.mediaPath
    if (path == null) {
        LaunchedEffect(Unit) { state.leaveMedia() }
        return
    }
    val kind = state.mediaKind
    val sourcePath = state.mediaSourcePath ?: path
    val displayName = sourcePath.substringAfterLast('/')
    val dir = if (sourcePath.contains('/')) sourcePath.substringBeforeLast('/') else ""
    val sourceFile = File(sourcePath)
    val infoFile = if (sourceFile.exists() && !sourcePath.contains("!/")) sourceFile else File(path)
    val size = remember(path, sourcePath, state.mediaReload) {
        try {
            if (infoFile.exists()) infoFile.length() else 0L
        } catch (e: Exception) {
            0L
        }
    }
    val modified = remember(path, sourcePath, state.mediaReload) {
        try {
            infoFile.lastModified()
        } catch (e: Exception) {
            0L
        }
    }
    val ext = displayName.substringAfterLast('.', "").uppercase(Locale.ROOT)
    val kindLabel = when (kind) {
        "image" -> "图像"
        "audio" -> "音频"
        "video" -> "视频"
        else -> "媒体"
    }
    val typeInfo = remember(displayName) { fileTypeInfo(displayName) }

    var dims by remember(path) { mutableStateOf<Pair<Int, Int>?>(null) }
    var durationMs by remember(path) { mutableStateOf(0L) }
    var probe by remember(path) { mutableStateOf<AudioConvert.Probe?>(null) }
    var probing by remember(path) { mutableStateOf(kind == "audio") }
    var probeFailed by remember(path) { mutableStateOf(false) }
    var infoExpanded by rememberSaveable(path) { mutableStateOf(false) }
    var showConvert by rememberSaveable { mutableStateOf(false) }

    // Real container / codec of the opened sound effect (silent fallback on failure).
    LaunchedEffect(path, displayName, kind) {
        if (kind != "audio") {
            probe = null
            probing = false
            probeFailed = false
            return@LaunchedEffect
        }
        probing = true
        probeFailed = false
        probe = null
        val result: Any = withContext(Dispatchers.IO) {
            try {
                AudioConvert.probe(File(path), displayName)
            } catch (t: Throwable) {
                t
            }
        }
        if (result is AudioConvert.Probe) {
            probe = result
            probeFailed = false
        } else {
            probe = null
            probeFailed = true
        }
        probing = false
    }

    val dimsText = dims?.let { "${it.first} × ${it.second} px" } ?: "读取中…"
    val durationText = formatDuration(durationMs)
    val sizeText = formatMediaSize(size)
    val fields = buildList {
        when (kind) {
            "image" -> {
                add(MediaInfoField("尺寸", dimsText))
                add(MediaInfoField("大小", sizeText))
                add(MediaInfoField("格式", ext.ifEmpty { "—" }))
                add(MediaInfoField("修改", formatMediaTime(modified)))
            }
            "video" -> {
                add(MediaInfoField("分辨率", dimsText))
                add(MediaInfoField("时长", durationText))
                add(MediaInfoField("大小", sizeText))
                add(MediaInfoField("格式", ext.ifEmpty { "—" }))
                add(MediaInfoField("修改", formatMediaTime(modified)))
            }
            "audio" -> {
                add(MediaInfoField("时长", durationText))
                add(MediaInfoField("大小", sizeText))
                add(MediaInfoField("格式", ext.ifEmpty { "—" }))
                add(MediaInfoField("修改", formatMediaTime(modified)))
                probe?.let { p ->
                    add(MediaInfoField("实际格式", "${p.container} · ${p.codec}"))
                    add(MediaInfoField("采样率", if (p.sampleRate > 0) "${p.sampleRate} Hz" else "—"))
                    add(MediaInfoField("声道", channelLabel(p.channels)))
                    add(MediaInfoField("码率", if (p.bitrateKbps > 0) "${p.bitrateKbps} kbps" else "—"))
                }
            }
        }
    }
    val summary = when (kind) {
        "image" -> "$dimsText · $sizeText · ${ext.ifEmpty { "—" }}"
        "video" -> "$dimsText · $durationText · $sizeText"
        "audio" -> "$durationText · $sizeText · ${ext.ifEmpty { "—" }}"
        else -> sizeText
    }
    val probeNote = when {
        kind != "audio" -> null
        probing -> null
        probeFailed -> "无法探测真实格式，仍可正常播放与转换"
        probe?.mismatch == true ->
            "扩展名 .${ext.lowercase(Locale.ROOT)} 与实际格式不符（实际 ${probe?.container} · ${probe?.codec}）"
        else -> null
    }

    val infoCard: @Composable () -> Unit = {
        MediaInfoCard(
            title = "${kindLabel}信息",
            icon = typeInfo.icon,
            accent = typeInfo.color,
            summary = summary,
            fields = fields,
            path = sourcePath,
            expanded = infoExpanded,
            onToggle = { infoExpanded = !infoExpanded },
            note = probeNote,
            noteColor = if (probeFailed) Palette.TextMid else Palette.Warning,
        )
    }

    Column(Modifier.fillMaxSize().background(Palette.Backdrop)) {
        MediaTopBar(
            name = displayName,
            subtitle = "$kindLabel · $sizeText${if (dir.isEmpty()) "" else " · $dir"}",
            icon = typeInfo.icon,
            accent = typeInfo.color,
            infoExpanded = infoExpanded,
            onBack = { state.leaveMedia() },
            onToggleInfo = { infoExpanded = !infoExpanded },
            action = {
                if (kind == "image") {
                    if (state.mediaReadOnly) {
                        FlatPillButton(
                            text = "只读",
                            onClick = { state.toast("CORE 图像不支持编辑") },
                            icon = IconKind.Lock,
                            fontSize = 11,
                        )
                    } else {
                        ImageEditAction(state)
                    }
                } else if (kind == "audio") {
                    FlatPillButton(
                        text = "音效转换",
                        onClick = { showConvert = true },
                        fontSize = 11,
                        leading = { tint -> ConvertIcon(tint, Modifier.size(14.dp)) },
                    )
                }
            },
        )
        if (kind == "audio") {
            // Audio scrolls as one page (player on top, info card below) so an
            // expanded card can never squeeze or cover the playback controls.
            AudioPage(
                modifier = Modifier.weight(1f),
                path = path,
                displayName = displayName,
                probe = probe,
                probing = probing,
                probeFailed = probeFailed,
                infoExpanded = infoExpanded,
                fieldCount = fields.size,
                hasNote = !probeNote.isNullOrEmpty(),
                onDuration = { d -> if (d > 0L) durationMs = d },
                onConvert = { showConvert = true },
                info = infoCard,
            )
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (kind) {
                    "image" -> ImageStage(path, state.mediaReload) { w, h ->
                        if (w > 0 && h > 0) dims = w to h
                    }
                    "video" -> VideoStage(path) { w, h, d ->
                        if (w > 0 && h > 0) dims = w to h
                        if (d > 0L) durationMs = d
                    }
                    else -> MediaUnsupported()
                }
            }
            infoCard()
        }
    }

    if (showConvert && kind == "audio") {
        AudioConvertDialog(
            state = state,
            displayName = displayName,
            localPath = path,
            sourcePath = sourcePath,
            onDismiss = { showConvert = false },
        )
    }
}

@Composable
private fun MediaTopBar(
    name: String,
    subtitle: String,
    icon: IconKind,
    accent: Color,
    infoExpanded: Boolean,
    onBack: () -> Unit,
    onToggleInfo: () -> Unit,
    action: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Palette.Panel)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIconButton(IconKind.Back, "返回文件列表", size = 40.dp, iconSize = 20.dp, onClick = onBack)
            IconBadge(icon, accent, size = 30.dp, iconSize = 17.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                Text(
                    text = name,
                    color = Palette.TextHi,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(4.dp))
            action()
            FlatIconButton(
                icon = IconKind.Info,
                description = if (infoExpanded) "收起信息" else "展开信息",
                tint = if (infoExpanded) Palette.Accent else Palette.TextMid,
                size = 38.dp,
                iconSize = 18.dp,
                onClick = onToggleInfo,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
    }
}

/**
 * 图像查看器右上角的「编辑」入口（编辑模式）。
 *
 *  - 装了 endpix：按钮展开一个贴右上角的灰白扁平小菜单，只有「轻量编辑 / endpix 编辑」两项；
 *  - 没装 endpix：**不显示菜单、也不显示 endpix 选项**，只留一个直接进入「轻量编辑」的按钮。
 */
@Composable
private fun ImageEditAction(state: AppState) {
    val endpixInstalled = remember(state.mediaPath) { state.isEndpixInstalled() }
    if (!endpixInstalled) {
        FlatPillButton(
            text = "轻量编辑",
            onClick = { state.openLightImageEditor() },
            icon = IconKind.Edit,
            fontSize = 11,
        )
        return
    }
    var menuOpen by remember { mutableStateOf(false) }
    var popupRendered by remember { mutableStateOf(false) }
    LaunchedEffect(menuOpen) {
        if (menuOpen) {
            popupRendered = true
        } else if (popupRendered) {
            delay(150)
            popupRendered = false
        }
    }
    val density = LocalDensity.current
    val densityPx = density.density
    Box {
        FlatPillButton(
            text = "编辑",
            onClick = { menuOpen = true },
            fontSize = 11,
            leading = { tint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlatIcon(IconKind.Edit, tint, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    FlatIcon(IconKind.Down, tint, Modifier.size(11.dp))
                }
            },
        )
        if (popupRendered) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(
                    with(density) { 8.dp.roundToPx() },
                    with(density) { 40.dp.roundToPx() },
                ),
                onDismissRequest = { menuOpen = false },
                properties = PopupProperties(focusable = menuOpen),
            ) {
                val menuScale by animateFloatAsState(
                    targetValue = if (menuOpen) 1f else 0.88f,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    label = "editMenuScale",
                )
                val menuAlpha by animateFloatAsState(
                    targetValue = if (menuOpen) 1f else 0f,
                    animationSpec = tween(140),
                    label = "editMenuAlpha",
                )
                val menuRise by animateFloatAsState(
                    targetValue = if (menuOpen) 0f else -10f,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    label = "editMenuRise",
                )
                Column(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = menuScale
                            scaleY = menuScale
                            alpha = menuAlpha
                            translationY = menuRise * densityPx
                            transformOrigin = TransformOrigin(1f, 0f)
                        }
                        // 投影要画在圆角之外：先留出 SoftShadowRoom，再投影、裁剪。
                        .padding(SoftShadowRoom)
                        .widthIn(min = 172.dp)
                        .softBottomShadow(ShapeLarge, elevation = 16.dp, strong = true)
                        .clip(ShapeLarge)
                        .background(Palette.Panel)
                        .border(1.dp, Palette.Line, ShapeLarge)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    EditModeItem("轻量编辑", IconKind.Edit) {
                        menuOpen = false
                        state.openLightImageEditor()
                    }
                    EditModeItem("endpix 编辑", IconKind.Export) {
                        menuOpen = false
                        state.launchEndpixEdit()
                    }
                }
            }
        }
    }
}

@Composable
private fun EditModeItem(label: String, icon: IconKind, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ShapeSmall)
            .pressable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(icon, Palette.TextMid, Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = Palette.TextHi,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun MediaUnsupported() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconBadge(IconKind.FileUnknown, Palette.TextLow, size = 52.dp, iconSize = 28.dp)
            Spacer(Modifier.height(12.dp))
            Text("不支持的媒体类型", color = Palette.TextMid, fontSize = 13.sp)
        }
    }
}

@Composable
private fun LoadingOverlay(text: String) {
    Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlatSpinner(26.dp)
        Spacer(Modifier.height(12.dp))
        Text(text, color = Palette.TextMid, fontSize = 12.5.sp)
    }
}

@Composable
private fun ErrorCard(icon: IconKind, title: String, message: String) {
    Column(
        modifier = Modifier
            .padding(24.dp)
            .softBottomShadow(ShapeLarge, elevation = 8.dp)
            .clip(ShapeLarge)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeLarge)
            .padding(horizontal = 22.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconBadge(icon, Palette.Danger, size = 52.dp, iconSize = 28.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, color = Palette.TextHi, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            color = Palette.TextMid,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HintCapsule(text: String) {
    Row(
        modifier = Modifier
            .softBottomShadow(ShapeLarge, elevation = 6.dp)
            .clip(ShapeLarge)
            .background(Palette.Panel.copy(alpha = 0.88f))
            .border(1.dp, Palette.Line, ShapeLarge)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(IconKind.Info, Palette.TextMid, Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Palette.TextMid, fontSize = 11.5.sp)
    }
}

// ===========================================================================
// Image viewer (pinch zoom / pan / double-tap / animated GIF & WebP)
// ===========================================================================

private data class DecodedImage(val drawable: Drawable, val width: Int, val height: Int)

@Composable
private fun ImageStage(path: String, reloadKey: Int, onDims: (Int, Int) -> Unit) {
    val context = LocalContext.current
    var drawable by remember(path, reloadKey) { mutableStateOf<Drawable?>(null) }
    var loading by remember(path, reloadKey) { mutableStateOf(true) }
    var error by remember(path, reloadKey) { mutableStateOf<String?>(null) }
    var hint by remember(path, reloadKey) { mutableStateOf(true) }
    // 图片查看器背景：0 灰 / 1 白 / 2 棋盘格（跨旋转与进程重建保留）
    var backdrop by rememberSaveable { mutableIntStateOf(0) }
    // Kept out of the stage body on purpose: only the small overlay reads it, so a
    // pinch never recomposes the whole viewer.
    val zoomState = remember { mutableIntStateOf(100) }
    val viewRef = remember { mutableStateOf<ZoomImageView?>(null) }
    val zoomSink = rememberUpdatedState(zoomState)

    LaunchedEffect(path, reloadKey) {
        loading = true
        error = null
        drawable = null
        zoomState.intValue = 100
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

    LaunchedEffect(path, reloadKey) {
        hint = true
        delay(2800)
        hint = false
    }

    Box(Modifier.fillMaxSize().background(Palette.Ink), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                ZoomImageView(ctx).also { v ->
                    v.onZoomChanged = { pct -> zoomSink.value.intValue = pct }
                    viewRef.value = v
                }
            },
            update = { v ->
                v.backdrop = backdrop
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
        ZoomOverlay(
            zoomState = zoomState,
            onReset = { viewRef.value?.animateFit() },
            backdrop = backdrop,
            onBackdrop = { backdrop = it },
            modifier = Modifier.align(Alignment.TopEnd),
        )
        AnimatedVisibility(
            visible = hint && !loading && error == null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
            enter = fadeIn(tween(280)),
            exit = fadeOut(tween(420)),
        ) {
            HintCapsule("双指缩放 · 单指拖动 · 双击放大")
        }
        if (loading) LoadingOverlay("正在解码图像…")
        val err = error
        if (err != null) ErrorCard(IconKind.FileImage, "无法打开图像", err)
    }
}

@Composable
private fun ZoomOverlay(
    zoomState: MutableIntState,
    onReset: () -> Unit,
    backdrop: Int = 0,
    onBackdrop: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val zoom = zoomState.intValue
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = modifier.padding(10.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AnimatedVisibility(
                visible = zoom != 100,
                enter = fadeIn(tween(160)) + scaleIn(tween(200), initialScale = 0.8f),
                exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.8f),
            ) {
                FlatPillButton(
                    text = "适应窗口",
                    onClick = onReset,
                    icon = IconKind.Refresh,
                    fontSize = 11,
                )
            }
            // 背景切换按钮：点击展开「灰 / 白 / 棋盘格」三选一
            Box(
                modifier = Modifier
                    .softBottomShadow(ShapeMedium, elevation = 6.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Panel.copy(alpha = 0.88f))
                    .border(1.dp, Palette.Line, ShapeMedium)
                    .pressable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics { contentDescription = "切换图片背景" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "背景·${backdropLabel(backdrop)}",
                    color = Palette.TextHi,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .softBottomShadow(ShapeMedium, elevation = 6.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Panel.copy(alpha = 0.88f))
                    .border(1.dp, Palette.Line, ShapeMedium)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "$zoom%",
                    color = Palette.TextHi,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + scaleIn(tween(160), initialScale = 0.85f),
            exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (i in 0..2) {
                    val selected = backdrop == i
                    Box(
                        modifier = Modifier
                            .softBottomShadow(ShapeMedium, elevation = 5.dp)
                            .clip(ShapeMedium)
                            .background(if (selected) Palette.AccentSoft else Palette.Panel.copy(alpha = 0.92f))
                            .border(1.dp, if (selected) Palette.Accent else Palette.Line, ShapeMedium)
                            .pressable {
                                onBackdrop(i)
                                expanded = false
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .semantics { contentDescription = "背景 ${backdropLabel(i)}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = backdropLabel(i),
                            color = if (selected) Palette.Accent else Palette.TextHi,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun backdropLabel(mode: Int): String = when (mode) {
    1 -> "白"
    2 -> "棋盘格"
    else -> "灰"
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

/**
 * ImageView driven by a matrix: pinch zoom, drag pan, double-tap zoom / fit,
 * with animated zoom transitions and a zoom-percentage callback.
 */
private class ZoomImageView(context: Context) : ImageView(context) {
    private val matrix = Matrix()
    private var baseScale = 0f
    private var curScale = 0f
    private var maxScale = 1f
    private var transX = 0f
    private var transY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var animator: ValueAnimator? = null

    /** Zoom in percent relative to "fit to view" (100 = fitted). */
    var onZoomChanged: ((Int) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (drawable == null || curScale <= 0f) return false
                cancelAnim()
                val newScale = (curScale * detector.scaleFactor).coerceIn(baseScale, maxScale)
                val fx = detector.focusX
                val fy = detector.focusY
                transX = fx - (fx - transX) * (newScale / curScale)
                transY = fy - (fy - transY) * (newScale / curScale)
                curScale = newScale
                applyMatrix()
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (drawable == null || curScale <= 0f || baseScale <= 0f) return false
                if (curScale > baseScale * 1.35f) {
                    animateFit()
                } else {
                    val target = (baseScale * 2.5f).coerceAtMost(maxScale)
                    val ratio = target / curScale
                    animateTo(target, e.x - (e.x - transX) * ratio, e.y - (e.y - transY) * ratio)
                }
                return true
            }
        },
    )

    init {
        scaleType = ScaleType.MATRIX
        setBackgroundColor(Palette.Ink.toArgb())
        isClickable = true
    }

    /** 查看器背景：0 = 中性灰，1 = 白，2 = 棋盘格。 */
    var backdrop: Int = 0
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val backdropPaint = android.graphics.Paint().apply {
        isAntiAlias = false
        isDither = false
    }

    private val backdropChecker: android.graphics.BitmapShader = run {
        val cell = (resources.displayMetrics.density * 6f).roundToInt().coerceAtLeast(4)
        val size = cell * 2
        val tile = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(tile)
        val p = android.graphics.Paint()
        p.color = 0xFFFFFFFF.toInt()
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.color = 0xFFC8C8C8.toInt()
        c.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), p)
        c.drawRect(cell.toFloat(), cell.toFloat(), size.toFloat(), size.toFloat(), p)
        android.graphics.BitmapShader(
            tile,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        )
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        // 背景画在图片下面：灰 / 白 / 棋盘格（缓存的 shader 平铺，不逐格绘制）
        val w = width
        val h = height
        if (w > 0 && h > 0) {
            when (backdrop) {
                1 -> {
                    backdropPaint.shader = null
                    backdropPaint.color = 0xFFFFFFFF.toInt()
                }
                2 -> {
                    backdropPaint.color = 0xFFFFFFFF.toInt()
                    backdropPaint.shader = backdropChecker
                }
                else -> {
                    backdropPaint.shader = null
                    backdropPaint.color = 0xFF3A3A3A.toInt()
                }
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), backdropPaint)
        }
        super.onDraw(canvas)
    }

    fun setMediaDrawable(d: Drawable?) {
        cancelAnim()
        if (d != null) {
            // 防模糊化：像素画/放大查看时关闭位图双线性过滤，保持最近邻锐利像素。
            try {
                d.setFilterBitmap(false)
            } catch (_: Throwable) {
            }
        }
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
        cancelAnim()
        setImageDrawable(null)
        baseScale = 0f
        curScale = 0f
    }

    override fun onDetachedFromWindow() {
        cancelAnim()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (drawable == null || w <= 0 || h <= 0) return
        if (baseScale <= 0f || curScale <= baseScale * 1.01f) fitToView() else applyMatrix()
    }

    private fun cancelAnim() {
        animator?.cancel()
        animator = null
    }

    private fun fitToView() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth
        val dh = d.intrinsicHeight
        if (dw <= 0 || dh <= 0 || width <= 0 || height <= 0) return
        cancelAnim()
        baseScale = min(width.toFloat() / dw, height.toFloat() / dh)
        if (baseScale <= 0f) return
        maxScale = max(baseScale * 8f, 1f).coerceAtLeast(baseScale)
        curScale = baseScale
        transX = (width - dw * curScale) / 2f
        transY = (height - dh * curScale) / 2f
        applyMatrix()
    }

    /** Animated reset to "fit to view". */
    fun animateFit() {
        val d = drawable ?: return
        if (baseScale <= 0f || width <= 0 || height <= 0) return
        animateTo(
            baseScale,
            (width - d.intrinsicWidth * baseScale) / 2f,
            (height - d.intrinsicHeight * baseScale) / 2f,
        )
    }

    private fun animateTo(targetScale: Float, targetX: Float, targetY: Float) {
        val d = drawable ?: return
        if (baseScale <= 0f || width <= 0 || height <= 0) return
        val endScale = targetScale.coerceIn(baseScale, maxScale)
        val dw = d.intrinsicWidth * endScale
        val dh = d.intrinsicHeight * endScale
        val endX = if (dw <= width) (width - dw) / 2f else targetX.coerceIn(width - dw, 0f)
        val endY = if (dh <= height) (height - dh) / 2f else targetY.coerceIn(height - dh, 0f)
        val startScale = curScale
        val startX = transX
        val startY = transY
        cancelAnim()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                curScale = startScale + (endScale - startScale) * t
                transX = startX + (endX - startX) * t
                transY = startY + (endY - startY) * t
                applyMatrix()
            }
            start()
        }
    }

    private fun applyMatrix() {
        val d = drawable ?: return
        if (curScale <= 0f) return
        val dw = d.intrinsicWidth * curScale
        val dh = d.intrinsicHeight * curScale
        transX = if (dw <= width) (width - dw) / 2f else transX.coerceIn(width - dw, 0f)
        transY = if (dh <= height) (height - dh) / 2f else transY.coerceIn(height - dh, 0f)
        matrix.reset()
        matrix.postScale(curScale, curScale)
        matrix.postTranslate(transX, transY)
        imageMatrix = matrix
        val pct = if (baseScale > 0f) ((curScale / baseScale) * 100f).roundToInt() else 100
        onZoomChanged?.invoke(pct)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return false
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelAnim()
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
                        applyMatrix()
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

/** Height of the always-visible summary row of [MediaInfoCard] (hairline + row). */
private val MediaInfoHeaderHeight = 45.dp

/**
 * Audio viewer page.
 *
 * The player keeps its natural height and the info card lives in the same
 * vertical scroll right below it, so expanding the card can never squeeze or
 * cover the playback controls — the page simply gets taller and scrolls, and
 * both the player and every info field stay fully reachable. While the card is
 * collapsed the player still fills the space above the docked summary row, so
 * the folded layout looks exactly like before.
 */
@Composable
private fun AudioPage(
    modifier: Modifier,
    path: String,
    displayName: String,
    probe: AudioConvert.Probe?,
    probing: Boolean,
    probeFailed: Boolean,
    infoExpanded: Boolean,
    fieldCount: Int,
    hasNote: Boolean,
    onDuration: (Long) -> Unit,
    onConvert: () -> Unit,
    info: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    var revealed by remember(path) { mutableStateOf(false) }

    // Reveal the whole card when it opens (and keep it visible when the format
    // probe adds fields / a note later); return to the player when it is folded.
    LaunchedEffect(infoExpanded, fieldCount, hasNote, path) {
        if (infoExpanded) {
            revealed = true
            // Let the card's expand animation lay out before scrolling to its end.
            delay(300)
            scroll.animateScrollTo(scroll.maxValue)
        } else if (revealed) {
            revealed = false
            scroll.animateScrollTo(0)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val viewport = maxHeight
        val stageMin by animateDpAsState(
            targetValue = if (infoExpanded || !viewport.value.isFinite()) {
                0.dp
            } else {
                (viewport - MediaInfoHeaderHeight).coerceAtLeast(0.dp)
            },
            animationSpec = tween(220),
            label = "audioStageMin",
        )
        Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
            AudioStage(
                path = path,
                displayName = displayName,
                probe = probe,
                probing = probing,
                probeFailed = probeFailed,
                onDuration = onDuration,
                onConvert = onConvert,
                modifier = Modifier.heightIn(min = stageMin),
            )
            info()
        }
    }
}

@Composable
private fun AudioStage(
    path: String,
    displayName: String,
    probe: AudioConvert.Probe?,
    probing: Boolean,
    probeFailed: Boolean,
    onDuration: (Long) -> Unit,
    onConvert: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activityView = LocalView.current
    var prepared by remember(path) { mutableStateOf(false) }
    var playing by remember(path) { mutableStateOf(false) }
    var duration by remember(path) { mutableStateOf(0L) }
    var position by remember(path) { mutableStateOf(0L) }
    var dragging by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    // Rotation is kept in a state object that only the disc reads, so a spinning
    // record never recomposes the whole player.
    val angleState = remember(path) { mutableFloatStateOf(0f) }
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
                duration = mp.duration.coerceAtLeast(0).toLong()
                if (duration > 0L) onDuration(duration)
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
                    if (!dragging) position = mp.currentPosition.toLong()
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

    // Record spins only while playing and freezes in place on pause.
    LaunchedEffect(playing, path) {
        if (!playing) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { t ->
                if (last != 0L) {
                    angleState.floatValue =
                        (angleState.floatValue + ((t - last) / 1_000_000f) * 0.04f) % 360f
                }
                last = t
            }
        }
    }

    val canPlay = prepared && error == null

    fun togglePlay() {
        val mp = playerRef.value ?: return
        if (!canPlay) return
        try {
            if (mp.isPlaying) {
                position = mp.currentPosition.toLong()
                mp.pause()
                playing = false
            } else {
                if (duration > 0L && position >= duration - 150L) {
                    mp.seekTo(0)
                    position = 0L
                }
                mp.start()
                playing = true
            }
        } catch (e: Exception) {
            error = e.message ?: "播放失败"
            playing = false
        }
    }

    fun seekTo(target: Long) {
        val mp = playerRef.value ?: return
        if (!canPlay || duration <= 0L) return
        val v = target.coerceIn(0L, duration)
        try {
            mp.seekTo(v.toInt())
            position = v
        } catch (e: Exception) {
            // Ignore seek errors.
        }
    }

    fun replay() {
        seekTo(0L)
        val mp = playerRef.value ?: return
        try {
            mp.start()
            playing = true
        } catch (e: Exception) {
            error = e.message ?: "播放失败"
            playing = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SpinningDisc(angleState = angleState, accent = Palette.Success)
        Spacer(Modifier.height(16.dp))
        WaveBars(
            playing = playing,
            accent = Palette.Success,
            modifier = Modifier.fillMaxWidth(0.74f).height(30.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = displayName,
            color = Palette.TextHi,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        AudioFormatRow(displayName = displayName, probe = probe, probing = probing, probeFailed = probeFailed)
        Spacer(Modifier.height(16.dp))

        FlatSeekBar(
            positionMs = position.toFloat(),
            durationMs = duration.coerceAtLeast(1L).toFloat(),
            enabled = canPlay && duration > 0L,
            modifier = Modifier.fillMaxWidth(),
            onSeek = { v ->
                dragging = true
                position = v.toLong()
            },
            onSeekFinished = { v ->
                dragging = false
                seekTo(v.toLong())
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatDuration(position),
                color = Palette.TextLow,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = formatDuration(duration),
                color = Palette.TextLow,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(6.dp))
            FlatRoundButton(
                onClick = { replay() },
                enabled = canPlay,
                diameter = 30.dp,
                description = "重播",
            ) { tint ->
                FlatIcon(IconKind.Refresh, tint, Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(14.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            FlatRoundButton(
                onClick = { seekTo(position - 5000L) },
                enabled = canPlay && duration > 0L,
                diameter = 46.dp,
                description = "后退 5 秒",
            ) { tint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlatIcon(IconKind.ArrowLeft, tint, Modifier.size(14.dp))
                    Text("5s", color = tint, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
            FlatRoundButton(
                onClick = { togglePlay() },
                enabled = canPlay,
                diameter = 68.dp,
                filled = true,
                description = if (playing) "暂停" else "播放",
            ) { tint ->
                FlatIcon(
                    kind = if (playing) IconKind.Pause else IconKind.Play,
                    tint = tint,
                    modifier = Modifier.size(28.dp),
                )
            }
            FlatRoundButton(
                onClick = { seekTo(position + 5000L) },
                enabled = canPlay && duration > 0L,
                diameter = 46.dp,
                description = "前进 5 秒",
            ) { tint ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("5s", color = tint, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    FlatIcon(IconKind.ArrowRight, tint, Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        val status = when {
            error != null -> error ?: "播放失败"
            !prepared -> "正在准备音频…"
            else -> ""
        }
        if (status.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (error == null) {
                    FlatSpinner(14.dp, Palette.TextMid, 1.8.dp)
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    text = status,
                    color = if (error != null) Palette.Danger else Palette.TextMid,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        FlatPillButton(
            text = "音效转换",
            onClick = onConvert,
            modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth(),
            fontSize = 13,
            leading = { tint -> ConvertIcon(tint, Modifier.size(16.dp)) },
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "转为 OGG (Opus) 或 WAV，保存到当前文件同目录",
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** Vinyl record bound to a rotation state (only this node recomposes per frame). */
@Composable
private fun SpinningDisc(angleState: MutableFloatState, accent: Color) {
    VinylDisc(diameter = 164.dp, angle = angleState.floatValue, accent = accent)
}

/** Real container / codec line under the audio title. */
@Composable
private fun AudioFormatRow(
    displayName: String,
    probe: AudioConvert.Probe?,
    probing: Boolean,
    probeFailed: Boolean,
) {
    val ext = displayName.substringAfterLast('.', "")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            probing -> Row(verticalAlignment = Alignment.CenterVertically) {
                FlatSpinner(13.dp, Palette.TextMid, 1.8.dp)
                Spacer(Modifier.width(7.dp))
                Text("正在探测真实格式…", color = Palette.TextMid, fontSize = 11.5.sp)
            }
            probe != null -> {
                Text(
                    text = "实际格式 ${probe.container} · ${probe.codec}",
                    color = Palette.Accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = listOf(
                        if (probe.sampleRate > 0) "${probe.sampleRate}Hz" else null,
                        channelLabel(probe.channels),
                        formatDuration(probe.durationMs),
                        if (probe.bitrateKbps > 0) "${probe.bitrateKbps}kbps" else null,
                    ).filterNotNull().joinToString(" · "),
                    color = Palette.TextLow,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
                if (probe.mismatch) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .softBottomShadow(ShapeSmall, elevation = 4.dp)
                            .clip(ShapeSmall)
                            .background(Palette.Warning.copy(alpha = 0.14f))
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlatIcon(IconKind.Info, Palette.Warning, Modifier.size(13.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "扩展名 .$ext 与实际格式不符",
                            color = Palette.Warning,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
            probeFailed -> Text(
                text = "无法探测真实格式（仍可播放与转换）",
                color = Palette.TextLow,
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
            )
            else -> Unit
        }
    }
}

// ===========================================================================
// Video player
// ===========================================================================

/** Centre play button of the video stage (kept out of the stage body on purpose). */
@Composable
private fun PlayOverlay(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.72f),
        exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.86f),
    ) {
        FlatRoundButton(
            onClick = onClick,
            diameter = 76.dp,
            filled = true,
            description = "播放",
        ) { tint ->
            FlatIcon(IconKind.Play, tint, Modifier.size(32.dp))
        }
    }
}

@Composable
private fun VideoStage(path: String, onInfo: (Int, Int, Long) -> Unit) {
    val activityView = LocalView.current
    var prepared by remember(path) { mutableStateOf(false) }
    var playing by remember(path) { mutableStateOf(false) }
    var duration by remember(path) { mutableStateOf(0L) }
    var position by remember(path) { mutableStateOf(0L) }
    var dragging by remember(path) { mutableStateOf(false) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var videoW by remember(path) { mutableIntStateOf(0) }
    var videoH by remember(path) { mutableIntStateOf(0) }
    val playerRef = remember(path) { mutableStateOf<MediaPlayer?>(null) }
    val surfaceRef = remember(path) { mutableStateOf<Surface?>(null) }
    val surface = surfaceRef.value
    val tapInteraction = remember { MutableInteractionSource() }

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
                    duration = p.duration.coerceAtLeast(0).toLong()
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
                    if (!dragging) position = mp.currentPosition.toLong()
                    playing = mp.isPlaying
                } catch (e: Exception) {
                    playing = false
                }
            }
            delay(200)
        }
    }

    val canPlay = prepared && error == null

    fun togglePlay() {
        val mp = playerRef.value ?: return
        if (!canPlay) return
        try {
            if (mp.isPlaying) {
                position = mp.currentPosition.toLong()
                mp.pause()
                playing = false
            } else {
                if (duration > 0L && position >= duration - 200L) {
                    mp.seekTo(0)
                    position = 0L
                }
                mp.start()
                playing = true
            }
        } catch (e: Exception) {
            error = e.message ?: "播放失败"
            playing = false
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.Backdrop)) {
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
            // Tap the picture to play / pause.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = tapInteraction,
                        indication = null,
                        enabled = canPlay,
                    ) { togglePlay() },
            )
            PlayOverlay(
                visible = !playing && canPlay,
                onClick = { togglePlay() },
                modifier = Modifier.align(Alignment.Center),
            )
            val err = error
            if (err != null) {
                ErrorCard(IconKind.FileVideo, "无法打开视频", err)
            } else if (!prepared) {
                LoadingOverlay("正在准备视频…")
            }
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Panel)
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlatRoundButton(
                    onClick = { togglePlay() },
                    enabled = canPlay,
                    diameter = 40.dp,
                    filled = true,
                    description = if (playing) "暂停" else "播放",
                ) { tint ->
                    FlatIcon(
                        kind = if (playing) IconKind.Pause else IconKind.Play,
                        tint = tint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = formatDuration(position),
                    color = Palette.TextMid,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                FlatSeekBar(
                    positionMs = position.toFloat(),
                    durationMs = duration.coerceAtLeast(1L).toFloat(),
                    enabled = canPlay && duration > 0L,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    onSeek = { v ->
                        dragging = true
                        position = v.toLong()
                    },
                    onSeekFinished = { v ->
                        dragging = false
                        position = v.toLong()
                        try {
                            playerRef.value?.seekTo(position.toInt())
                        } catch (e: Exception) {
                            // Ignore seek errors.
                        }
                    },
                )
                Text(
                    text = formatDuration(duration),
                    color = Palette.TextMid,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            val status = when {
                error != null -> error ?: "播放失败"
                !prepared -> "正在准备视频…"
                else -> ""
            }
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = status,
                    color = if (error != null) Palette.Danger else Palette.TextLow,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
