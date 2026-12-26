package com.endmce.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import kotlinx.coroutines.launch
import java.io.File

/**
 * 网页音效捕获弹窗：显示当前正在播放的 aigei 音源 → 选择导出文件夹 →
 * 捕获并自动转换为 OGG (Opus 128kbps 立体声) 写入目标目录。
 */
@Composable
fun BrowserAudioCaptureDialog(
    state: AppState,
    play: BrowserAudioPlay,
    pageUrl: String,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var destDir by remember { mutableStateOf(BrowserAudioCapture.loadExportDir(ctx)) }
    var pickFolder by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<BrowserAudioCaptureResult?>(null) }

    LaunchedEffect(play.url, play.title) {
        if (!busy) {
            progress = 0
            result = null
        }
    }

    val sourceLabel = remember(play.url) {
        try {
            val u = Uri.parse(play.url)
            val host = u.host ?: ""
            val leaf = u.lastPathSegment ?: ""
            when {
                host.isNotBlank() && leaf.isNotBlank() -> "$host/$leaf"
                host.isNotBlank() -> host
                leaf.isNotBlank() -> leaf
                else -> "网页音频"
            }
        } catch (_: Throwable) {
            "网页音频"
        }
    }
    val durationLabel = remember(play.durationMs) {
        if (play.durationMs <= 0L) ""
        else {
            val total = play.durationMs / 1000
            String.format(java.util.Locale.ROOT, "%d:%02d", total / 60, total % 60)
        }
    }
    val statusText = when {
        !busy -> ""
        progress < 30 -> "正在捕获音源…"
        progress < 100 -> "正在转换为 OGG…"
        else -> "处理完成"
    }

    fun start() {
        if (busy) return
        busy = true
        progress = 0
        result = null
        scope.launch {
            val r = BrowserAudioCapture.capture(ctx, pageUrl, play, destDir) { p ->
                progress = p
            }
            busy = false
            progress = if (r.ok) 100 else progress
            result = r
            if (r.ok) state.toast(r.message)
        }
    }

    FlatDialog(onDismiss = { if (!busy) onDismiss() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.Music, Palette.Accent, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                DialogTitle("捕获音效")
                Text(
                    text = "正在播放 · ${play.title.ifBlank { "网页音效" }}",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭捕获音效",
                tint = Palette.TextMid,
                enabled = !busy,
                size = 32.dp,
                iconSize = 15.dp,
                onClick = { if (!busy) onDismiss() },
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(horizontal = 10.dp, vertical = 9.dp),
        ) {
            Text(
                text = "音源  $sourceLabel" + if (durationLabel.isNotEmpty()) " · $durationLabel" else "",
                color = Palette.TextMid,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "输出  OGG (Opus) · 128 kbps · 立体声",
                color = Palette.TextMid,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(8.dp))
            Text("导出到", color = Palette.TextLow, fontSize = 9.5.sp)
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = destDir.absolutePath,
                    color = Palette.TextHi,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FlatTextButton(
                    text = "选择文件夹",
                    onClick = { pickFolder = true },
                    color = Palette.Accent,
                    enabled = !busy,
                    container = Palette.PanelHi,
                )
            }
        }
        if (busy) {
            Spacer(Modifier.height(10.dp))
            FlatProgressBar(progress = progress / 100f, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(5.dp))
            Text(
                text = "$statusText $progress%",
                color = Palette.TextMid,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        val r = result
        if (r != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = r.message,
                color = if (r.ok) Palette.Success else Palette.Danger,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontFamily = if (r.ok) FontFamily.Monospace else FontFamily.Default,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton(
                text = "关闭",
                onClick = { if (!busy) onDismiss() },
                enabled = !busy,
                color = Palette.TextHi,
                container = Palette.PanelHi,
            )
            Spacer(Modifier.width(8.dp))
            if (r?.ok == true) {
                FlatTextButton(
                    text = "完成",
                    onClick = onDismiss,
                    color = Palette.Accent,
                    filled = true,
                )
            } else {
                FlatTextButton(
                    text = if (busy) "捕获中…" else "捕获并转换",
                    onClick = { start() },
                    enabled = !busy && play.url.isNotBlank(),
                    color = Palette.Accent,
                    filled = true,
                )
            }
        }
    }

    if (pickFolder) {
        FolderPickerDialog(
            title = "选择导出文件夹",
            startPath = destDir.absolutePath,
            state = state,
            confirmLabel = "导出到这里",
            onDismiss = { pickFolder = false },
        ) { dir ->
            pickFolder = false
            destDir = dir
            BrowserAudioCapture.saveExportDir(ctx, dir)
        }
    }
}
