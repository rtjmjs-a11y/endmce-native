package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.audio.AudioConvert
import com.endmce.app.core.ArchiveFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max

/** Loaded preview data for a path-jump target (image / audio / video / text). */
private data class JumpPreview(
    val kind: String,
    val size: Long,
    val bitmap: Bitmap? = null,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val audioFile: File? = null,
    val probe: AudioConvert.Probe? = null,
    val textSnippet: String? = null,
    /** Complete text for the scrollable preview and the 「复制文本」 action. */
    val fullText: String? = null,
    val textLines: Int = 0,
    /** True for .ini/.template/.txt: show inline code annotations (代码注释) in preview. */
    val textIni: Boolean = false,
    val error: String? = null,
)

/**
 * Path jump dialog (long-press ROOT:/CORE:/SHARED: link): shows a compact preview
 * of the resolved target — image thumbnail (checkerboard), playable audio card,
 * video first frame, text snippet — before jumping.
 */
@Composable
fun PathJumpDialog(
    rawLink: String,
    info: AppState.CodePathInfo,
    state: AppState,
    onDismiss: () -> Unit,
    onJump: (String) -> Unit,
) {
    val ctx = LocalContext.current
    try {
        RwCompletion.ensureLoaded(ctx)
    } catch (_: Throwable) {
    }
    val resolved = info.path
    var preview by remember(rawLink, resolved) { mutableStateOf<JumpPreview?>(null) }
    var loading by remember(rawLink, resolved) { mutableStateOf(resolved != null) }
    LaunchedEffect(rawLink, resolved) {
        if (resolved == null) {
            loading = false
            preview = null
            return@LaunchedEffect
        }
        loading = true
        preview = withContext(Dispatchers.IO) {
            try {
                loadJumpPreview(ctx, state, resolved, rawLink)
            } catch (_: Throwable) {
                null
            }
        }
        loading = false
    }
    DisposableEffect(preview) {
        val p = preview
        onDispose {
            val f = p?.audioFile ?: return@onDispose
            try {
                val cacheDir = File(ctx.cacheDir, "jump_preview").canonicalFile
                if (f.canonicalFile.parentFile == cacheDir) f.delete()
            } catch (_: Throwable) {
            }
        }
    }

    FlatDialog(onDismiss, shadowElevation = 16.dp, strongShadow = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rawLink,
                color = Palette.TextMid,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val p = preview
            if (p != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(ShapeSmall)
                        .background(Palette.PanelActive)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = previewKindLabel(p.kind),
                        color = Palette.TextMid,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (preview?.kind == "text") 300.dp else 184.dp)
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium),
            contentAlignment = Alignment.Center,
        ) {
            val p = preview
            when {
                info.blockedNoGameSample -> PreviewMessage(
                    icon = IconKind.Lock,
                    text = "需要游戏安装包样品",
                    sub = "CORE:/SHARED: 文件位于游戏 APK 内",
                )
                resolved == null -> PreviewMessage(
                    icon = IconKind.FileUnknown,
                    text = "未找到目标文件",
                    sub = "请检查路径是否正确",
                )
                loading -> PreviewMessage(
                    icon = IconKind.File,
                    text = "正在加载预览…",
                    sub = null,
                )
                p == null || p.error != null && p.bitmap == null && p.audioFile == null && p.fullText == null && p.textSnippet == null ->
                    PreviewMessage(
                        icon = IconKind.FileUnknown,
                        text = p?.error ?: "无法生成预览",
                        sub = null,
                    )
                p.kind == "image" && p.bitmap != null -> ImagePreviewContent(p)
                p.kind == "audio" -> AudioPreviewContent(p)
                p.kind == "video" && p.bitmap != null -> VideoPreviewContent(p)
                p.kind == "text" && p.fullText != null -> TextPreviewContent(p.fullText, p.textIni)
                p.kind == "text" && p.textSnippet != null -> TextPreviewContent(p.textSnippet, false)
                else -> PreviewMessage(
                    icon = previewKindIcon(p.kind),
                    text = p.error ?: "此类型暂无预览",
                    sub = fmtSize(p.size),
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        val p = preview
        when {
            info.blockedNoGameSample -> Text(
                text = "未备份游戏安装包样品，无法解析 CORE:/SHARED: 路径。请到 文件管理 → 设置 → 游戏安装包样品 备份 Rusted Warfare APK。",
                color = Palette.Warning,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
            )
            info.fromGameSample && info.path != null && p != null -> Text(
                text = "游戏安装包样品 · 原版文件只读，不支持编辑",
                color = Palette.TextLow,
                fontSize = 10.sp,
            )
            else -> {}
        }
        if (p != null && resolved != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = previewSummary(p),
                color = Palette.TextMid,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (p.error != null) {
                Spacer(Modifier.height(2.dp))
                Text(p.error, color = Palette.Warning, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            preview?.fullText?.let { text ->
                FlatTextButton(
                    text = "复制文本",
                    onClick = {
                        try {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("text", text))
                            state.toast("已复制文件文本")
                        } catch (_: Throwable) {
                            state.toast("复制失败")
                        }
                    },
                    color = Palette.Accent,
                    container = Palette.PanelHi,
                )
                Spacer(Modifier.width(6.dp))
            }
            FlatTextButton(
                text = "复制路径",
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("path", resolved ?: rawLink))
                    state.toast("已复制路径")
                    onDismiss()
                },
                color = Palette.TextHi,
                container = Palette.PanelHi,
            )
            Spacer(Modifier.weight(1f))
            FlatTextButton(
                text = "取消",
                onClick = onDismiss,
                color = Palette.TextHi,
                container = Palette.PanelHi,
            )
            Spacer(Modifier.width(6.dp))
            FlatTextButton(
                text = if (resolved != null) "跳转" else "无法跳转",
                onClick = { resolved?.let { onJump(it) } },
                color = Palette.Accent,
                enabled = resolved != null,
                filled = resolved != null,
            )
        }
    }
}

@Composable
private fun PreviewMessage(icon: IconKind, text: String, sub: String?) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlatIcon(icon, Palette.TextLow, Modifier.size(28.dp))
        Spacer(Modifier.height(8.dp))
        Text(text, color = Palette.TextMid, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!sub.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(sub, color = Palette.TextLow, fontSize = 9.5.sp)
        }
    }
}

@Composable
private fun CheckerboardBackground(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cell = 10.dp.toPx()
        drawRect(Color(0xFF2A2E35))
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = 0f
            var col = row
            while (x < size.width) {
                if (col % 2 == 0) {
                    drawRect(Color(0xFF3A3F48), Offset(x, y), Size(cell, cell))
                }
                x += cell
                col++
            }
            y += cell
            row++
        }
    }
}

@Composable
private fun ImagePreviewContent(p: JumpPreview) {
    val bmp = p.bitmap ?: return
    val img = remember(bmp) { bmp.asImageBitmap() }
    Box(Modifier.fillMaxSize()) {
        CheckerboardBackground(Modifier.fillMaxSize())
        Image(
            bitmap = img,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().padding(8.dp),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
        )
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(7.dp)
                .clip(ShapeSmall)
                .background(Color(0xCC000000))
                .padding(horizontal = 6.dp, vertical = 3.dp),
        ) {
            Text(
                text = "${p.width}×${p.height}",
                color = Color(0xFFE6EDF3),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun VideoPreviewContent(p: JumpPreview) {
    val bmp = p.bitmap ?: return
    val img = remember(bmp) { bmp.asImageBitmap() }
    Box(Modifier.fillMaxSize()) {
        CheckerboardBackground(Modifier.fillMaxSize())
        Image(
            bitmap = img,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().padding(8.dp),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.None,
        )
        Box(
            Modifier
                .align(Alignment.Center)
                .size(46.dp)
                .softBottomShadow(CircleShape, elevation = 5.dp)
                .clip(CircleShape)
                .background(Color(0xB3000000)),
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(IconKind.Play, Color(0xFFE6E6E6), Modifier.size(24.dp))
        }
        if (p.durationMs > 0) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(7.dp)
                    .clip(ShapeSmall)
                    .background(Color(0xCC000000))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            ) {
                Text(
                    text = fmtDuration(p.durationMs),
                    color = Color(0xFFE6EDF3),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun TextPreviewContent(text: String, showAnnotations: Boolean) {
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val ctx = remember(text, showAnnotations) {
        if (showAnnotations) {
            try {
                RwAnnotations.scanContext(text)
            } catch (_: Throwable) {
                null
            }
        } else null
    }
    val block = remember(text, showAnnotations) {
        buildAnnotatedString {
            val lines = text.split('\n')
            for ((li, rawLine) in lines.withIndex()) {
                val line = rawLine.removeSuffix("\r")
                val trimmed = line.trim()
                val isComment = trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//")
                when {
                    isComment -> withStyle(SpanStyle(color = Palette.TextLow, fontStyle = FontStyle.Italic)) {
                        append(line)
                    }
                    trimmed.startsWith("[") && trimmed.contains(']') ->
                        withStyle(SpanStyle(color = Palette.TextHi, fontWeight = FontWeight.Bold)) {
                            append(line)
                        }
                    else -> {
                        val sep = line.indexOfFirst { it == ':' || it == '=' }
                        if (sep > 0 && line.substring(0, sep).trim().isNotEmpty()) {
                            withStyle(SpanStyle(color = Palette.Cyan)) { append(line.substring(0, sep + 1)) }
                            withStyle(SpanStyle(color = Palette.TextHi)) { append(line.substring(sep + 1)) }
                        } else {
                            withStyle(SpanStyle(color = Palette.TextMid)) { append(line) }
                        }
                    }
                }
                if (showAnnotations && trimmed.isNotEmpty() && !isComment) {
                    val ann = try {
                        RwAnnotations.describe(line, ctx).substringBefore("·").trim()
                    } catch (_: Throwable) {
                        ""
                    }
                    if (ann.isNotEmpty()) {
                        append("\n")
                        withStyle(
                            SpanStyle(
                                color = Palette.TextLow,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Normal,
                                fontStyle = FontStyle.Normal,
                            ),
                        ) {
                            append("  $ann")
                        }
                    }
                }
                if (li != lines.lastIndex) append("\n")
            }
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(vScroll)
            .horizontalScroll(hScroll)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = block,
            fontSize = 10.sp,
            lineHeight = 14.5.sp,
            fontFamily = FontFamily.Monospace,
            softWrap = false,
        )
    }
}

@Composable
private fun AudioPreviewContent(p: JumpPreview) {
    val file = p.audioFile
    var player by remember(file) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(file) { mutableStateOf(false) }
    var positionMs by remember(file) { mutableLongStateOf(0L) }
    var durationMs by remember(file) { mutableLongStateOf(p.durationMs) }

    LaunchedEffect(file) {
        if (file == null) return@LaunchedEffect
        val mp = withContext(Dispatchers.IO) {
            try {
                MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                }
            } catch (_: Throwable) {
                null
            }
        }
        if (mp != null) {
            player = mp
            val d = try { mp.duration.toLong() } catch (_: Throwable) { 0L }
            if (d > 0L) durationMs = d
            mp.setOnCompletionListener {
                playing = false
                positionMs = 0L
                try { it.seekTo(0) } catch (_: Throwable) { }
            }
        }
    }
    DisposableEffect(player) {
        val mp = player
        onDispose {
            try { mp?.release() } catch (_: Throwable) { }
        }
    }
    LaunchedEffect(playing, player) {
        val mp = player ?: return@LaunchedEffect
        while (playing) {
            val pos = try { mp.currentPosition.toLong() } catch (_: Throwable) { 0L }
            positionMs = pos
            val still = try { mp.isPlaying } catch (_: Throwable) { false }
            if (!still) {
                playing = false
                break
            }
            delay(60)
        }
    }

    val frac = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .softBottomShadow(CircleShape, elevation = 6.dp)
                .clip(CircleShape)
                .background(if (player != null) Palette.Accent else Palette.PanelActive)
                .pressable(enabled = player != null) {
                    val mp = player ?: return@pressable
                    try {
                        if (playing) {
                            mp.pause()
                            playing = false
                            positionMs = mp.currentPosition.toLong()
                        } else {
                            if (durationMs > 0L && positionMs >= durationMs - 80L) {
                                mp.seekTo(0)
                                positionMs = 0L
                            }
                            mp.start()
                            playing = true
                        }
                    } catch (_: Throwable) {
                        playing = false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(
                kind = if (playing) IconKind.Pause else IconKind.Play,
                tint = if (player != null) Palette.Ink else Palette.TextLow,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = when {
                player == null -> "无法播放预览"
                playing -> "正在试听…"
                else -> "点击试听"
            },
            color = if (player == null) Palette.TextLow else Palette.TextMid,
            fontSize = 10.5.sp,
        )
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(ShapeSmall)
                .background(Palette.PanelActive),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(frac)
                    .height(4.dp)
                    .background(Palette.Accent),
            )
        }
        Spacer(Modifier.height(5.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = fmtDuration(positionMs),
                color = Palette.TextMid,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = fmtDuration(durationMs),
                color = Palette.TextMid,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

private fun previewKindLabel(kind: String): String = when (kind) {
    "image" -> "图像"
    "audio" -> "音效"
    "video" -> "视频"
    "text" -> "文本"
    else -> "文件"
}

private fun previewKindIcon(kind: String): IconKind = when (kind) {
    "image" -> IconKind.FileImage
    "audio" -> IconKind.FileAudio
    "video" -> IconKind.FileVideo
    "text" -> IconKind.FileText
    else -> IconKind.FileUnknown
}

private fun previewSummary(p: JumpPreview): String {
    val size = fmtSize(p.size)
    return when (p.kind) {
        "image" -> "图像 · ${p.width} × ${p.height} px · $size"
        "audio" -> {
            val parts = ArrayList<String>()
            parts.add("音效")
            p.probe?.let { pr ->
                parts.add(pr.container)
                parts.add(pr.codec)
                if (pr.sampleRate > 0) parts.add("${pr.sampleRate} Hz")
                if (pr.channels > 0) parts.add("${pr.channels} ch")
                if (pr.bitrateKbps > 0) parts.add("${pr.bitrateKbps} kbps")
            }
            if (p.durationMs > 0L) parts.add(fmtDuration(p.durationMs))
            parts.add(size)
            parts.joinToString(" · ")
        }
        "video" -> {
            val parts = ArrayList<String>()
            parts.add("视频")
            if (p.durationMs > 0L) parts.add(fmtDuration(p.durationMs))
            if (p.width > 0 && p.height > 0) parts.add("${p.width} × ${p.height}")
            parts.add(size)
            parts.joinToString(" · ")
        }
        "text" -> "文本 · ${if (p.textLines > 0) "${p.textLines} 行 · " else ""}$size"
        else -> "文件 · $size"
    }
}

private fun fmtSize(bytes: Long): String = when {
    bytes < 0L -> "大小未知"
    bytes >= 1048576L -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun fmtDuration(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSec = (ms + 500L) / 1000L
    return String.format(Locale.ROOT, "%d:%02d", totalSec / 60L, totalSec % 60L)
}

private fun loadJumpPreview(ctx: Context, state: AppState, resolved: String, rawLink: String): JumpPreview {
    val name = if (ArchiveFs.isVirtual(resolved)) {
        ArchiveFs.entryOf(resolved).substringAfterLast('/')
    } else {
        File(resolved).name
    }.ifBlank { rawLink.substringAfterLast('/') }
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val size = when {
        ArchiveFs.isVirtual(resolved) -> {
            val (archive, entry) = ArchiveFs.split(resolved)
            ArchiveFs.stat(archive, entry)?.size ?: -1L
        }
        else -> try {
            File(resolved).length()
        } catch (_: Throwable) {
            -1L
        }
    }
    return when (mediaKindOf(name)) {
        "image" -> {
            val bytes = state.readPathBytes(resolved)
                ?: return JumpPreview("image", size, error = "无法读取图像")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val ow = bounds.outWidth
            val oh = bounds.outHeight
            if (ow <= 0 || oh <= 0) {
                return JumpPreview("image", bytes.size.toLong(), error = "无法解码图像")
            }
            var sample = 1
            while (max(ow, oh) / (sample * 2) >= 360) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            JumpPreview(
                kind = "image",
                size = bytes.size.toLong(),
                bitmap = bmp,
                width = ow,
                height = oh,
                error = if (bmp == null) "无法解码图像" else null,
            )
        }
        "audio" -> {
            val local = materializePreviewFile(ctx, state, resolved, name, ext)
            val probe = local?.let {
                try {
                    AudioConvert.probe(it, name)
                } catch (_: Throwable) {
                    null
                }
            }
            JumpPreview(
                kind = "audio",
                size = if (size >= 0L) size else (local?.length() ?: -1L),
                durationMs = probe?.durationMs ?: 0L,
                audioFile = local,
                probe = probe,
                error = if (local == null) "无法读取音频" else null,
            )
        }
        "video" -> {
            val local = materializePreviewFile(ctx, state, resolved, name, ext)
            var frame: Bitmap? = null
            var durMs = 0L
            var vw = 0
            var vh = 0
            if (local != null) {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(local.absolutePath)
                    durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (Build.VERSION.SDK_INT >= 27) {
                        vw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        vh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    }
                    frame = mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (_: Throwable) {
                } finally {
                    try { mmr.release() } catch (_: Throwable) { }
                }
            }
            JumpPreview(
                kind = "video",
                size = if (size >= 0L) size else (local?.length() ?: -1L),
                bitmap = frame,
                width = vw,
                height = vh,
                durationMs = durMs,
                error = if (local == null) "无法读取视频" else null,
            )
        }
        else -> {
            val maxRead = 2L * 1024L * 1024L
            val bytes = if (size in 0L..maxRead) state.readPathBytes(resolved) else null
            if (bytes != null) {
                val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                val lineCount = text.count { it == '\n' } + 1
                val isIni = ext == "ini" || ext == "template" || ext == "txt"
                JumpPreview(
                    kind = "text",
                    size = bytes.size.toLong(),
                    fullText = text,
                    textLines = lineCount,
                    textIni = isIni,
                )
            } else if (size > maxRead) {
                JumpPreview("other", size, error = "文件较大（> 2 MB），暂不预览全文")
            } else {
                JumpPreview("other", size)
            }
        }
    }
}

private fun materializePreviewFile(
    ctx: Context,
    state: AppState,
    resolved: String,
    name: String,
    ext: String,
): File? {
    try {
        if (!ArchiveFs.isVirtual(resolved)) {
            val f = File(resolved)
            if (f.isFile && f.canRead()) return f
        }
    } catch (_: Throwable) {
    }
    val bytes = state.readPathBytes(resolved) ?: return null
    return try {
        val dir = File(ctx.cacheDir, "jump_preview").apply { mkdirs() }
        val safe = name.replace(Regex("[^A-Za-z0-9._-]+"), "_").take(48).ifBlank { "preview" }
        val dst = File(dir, "pv_${System.currentTimeMillis()}_${if (ext.isEmpty()) "" else "$ext."}$safe")
        dst.writeBytes(bytes)
        dst
    } catch (_: Throwable) {
        null
    }
}
