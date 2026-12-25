package com.endmce.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.AudioConvertOutcome
import com.endmce.app.audio.AudioConvert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** One OGG / Opus compression preset. */
private data class OggTier(val label: String, val kbps: Int, val mono: Boolean)

private val OggTiers = listOf(
    OggTier("最强压缩", 24, true),
    OggTier("高压缩", 64, false),
    OggTier("均衡", 128, false),
    OggTier("高音质", 192, false),
    OggTier("极致", 320, false),
)

/**
 * Sound-effect converter for the currently opened audio file.
 *
 * State flow: probe the real container/codec on IO → pick OGG (Opus, 5 tiers)
 * or WAV (PCM16) → [AppState.convertCurrentAudio] with a main-thread progress
 * callback → success (open result / done) or failure (retry / close).
 * Every state lives inside the dialog, so reopening always re-probes and resets
 * to the defaults (OGG + 最强压缩).
 */
@Composable
fun AudioConvertDialog(
    state: AppState,
    displayName: String,
    localPath: String,
    sourcePath: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val bodyMaxHeight = (configuration.screenHeightDp - 270).coerceIn(170, 460).dp

    var probing by remember { mutableStateOf(true) }
    var probe by remember { mutableStateOf<AudioConvert.Probe?>(null) }
    var probeError by remember { mutableStateOf<String?>(null) }
    var format by remember { mutableStateOf("OGG") }
    var tierIndex by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var outcome by remember { mutableStateOf<AudioConvertOutcome?>(null) }

    LaunchedEffect(localPath, displayName) {
        probing = true
        probeError = null
        probe = null
        val result: Any = withContext(Dispatchers.IO) {
            try {
                AudioConvert.probe(File(localPath), displayName)
            } catch (t: Throwable) {
                t
            }
        }
        if (result is AudioConvert.Probe) {
            probe = result
            probeError = null
        } else {
            probe = null
            probeError = (result as? Throwable)?.message ?: "无法探测音频格式"
        }
        probing = false
    }

    val done = outcome
    val succeeded = done != null && done.ok
    val failed = done != null && !done.ok
    val locked = busy || succeeded
    val canStart = !probing && !busy && !succeeded
    val isOgg = format == "OGG"
    val tier = OggTiers[tierIndex]
    val base = displayName.substringBeforeLast('.', displayName)
    val suggestName = if (isOgg) "$base.ogg" else "$base.wav"
    val outDir = if (sourcePath.contains('/')) sourcePath.substringBeforeLast('/') else ""

    fun startConvert() {
        if (!canStart) return
        busy = true
        progress = 0
        outcome = null
        scope.launch {
            val result = state.convertCurrentAudio(
                format = if (isOgg) "OGG" else "WAV",
                kbps = if (isOgg) tier.kbps else 0,
                mono = isOgg && tier.mono,
            ) { p -> progress = p }
            busy = false
            outcome = result
            if (result.ok) state.toast("已转换：${result.outputName}")
        }
    }

    FlatDialog(
        onDismiss = { if (!busy) onDismiss() },
        wide = true,
        strongShadow = true,
    ) {
        // ---- header ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                ConvertIcon(Palette.Accent, Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "音效转换",
                    color = Palette.TextHi,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "按文件头探测真实格式 · 扩展名不符自动纠正",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭音效转换",
                tint = Palette.TextMid,
                enabled = !busy,
                size = 34.dp,
                iconSize = 16.dp,
                onClick = { if (!busy) onDismiss() },
            )
        }
        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = bodyMaxHeight)
                .verticalScroll(rememberScrollState()),
        ) {
            SourceCard(
                displayName = displayName,
                probe = probe,
                probing = probing,
                probeError = probeError,
            )
            Spacer(Modifier.height(12.dp))

            SectionLabel("输出格式")
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FormatCard(
                    name = "OGG",
                    sub = "Opus · 最强压缩",
                    selected = isOgg,
                    enabled = !locked,
                    onClick = { format = "OGG" },
                )
                FormatCard(
                    name = "WAV",
                    sub = "无损 PCM16",
                    selected = !isOgg,
                    enabled = !locked,
                    onClick = { format = "WAV" },
                )
            }
            Spacer(Modifier.height(12.dp))

            if (isOgg) {
                SectionLabel("压缩档位")
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OggTiers.forEachIndexed { index, item ->
                        TierChip(
                            label = item.label,
                            kbps = item.kbps,
                            selected = index == tierIndex,
                            enabled = !locked,
                            onClick = { tierIndex = index },
                        )
                    }
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    text = "Opus ${tier.kbps}kbps · ${if (tier.mono) "单声道" else "保持源声道"} · 48kHz · OGG 容器",
                    color = Palette.TextMid,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
                val durationMs = probe?.durationMs ?: 0L
                if (durationMs > 0L) {
                    Spacer(Modifier.height(3.dp))
                    val kb = durationMs * tier.kbps / 8.0 / 1024.0
                    Text(
                        text = "预计 OGG 大小约 ${String.format(Locale.ROOT, "%.1f", kb)} KB",
                        color = Palette.Accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "最强压缩 = Opus 24kbps 单声道，体积最小且保持可用音效质量",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                )
            } else {
                Text(
                    text = "WAV 保留源采样率/声道，无损 PCM16、体积最大；需要压缩请选 OGG",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                )
            }
            Spacer(Modifier.height(12.dp))

            SectionLabel("输出位置")
            Spacer(Modifier.height(5.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeMedium)
                    .background(Palette.Ink)
                    .border(1.dp, Palette.Line, ShapeMedium)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "保存到当前文件同目录",
                    color = Palette.TextMid,
                    fontSize = 11.sp,
                )
                if (outDir.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = outDir,
                        color = Palette.TextLow,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "建议名 $suggestName（重名自动加 (1)）",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            ConvertProgress(visible = busy, progress = progress)

            if (done != null && !done.ok) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeMedium)
                        .background(Palette.Danger.copy(alpha = 0.10f))
                        .border(1.dp, Palette.Danger.copy(alpha = 0.34f), ShapeMedium)
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    FlatIcon(IconKind.Info, Palette.Danger, Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = done.message,
                        color = Palette.Danger,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            if (done != null && done.ok) {
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeMedium)
                        .background(Palette.Success.copy(alpha = 0.10f))
                        .border(1.dp, Palette.Success.copy(alpha = 0.34f), ShapeMedium)
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(IconKind.Check, Palette.Success, size = 24.dp, iconSize = 14.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "转换完成",
                            color = Palette.TextHi,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = done.outputName,
                        color = Palette.Success,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (done.outputPath.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = done.outputPath,
                            color = Palette.TextLow,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }

        Spacer(Modifier.height(14.dp))
        if (done != null && done.ok) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlatPillButton(
                    text = "完成",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    accent = Palette.TextMid,
                    fontSize = 13,
                )
                FlatPillButton(
                    text = "打开转换结果",
                    onClick = { if (state.openFile(File(done.outputPath))) onDismiss() },
                    modifier = Modifier.weight(1f),
                    accent = Palette.Accent,
                    filled = true,
                    fontSize = 13,
                    leading = { tint -> FlatIcon(IconKind.FileAudio, tint, Modifier.size(15.dp)) },
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlatPillButton(
                    text = "关闭",
                    onClick = { if (!busy) onDismiss() },
                    modifier = Modifier.weight(1f),
                    accent = Palette.Danger,
                    labelColor = Palette.Danger,
                    enabled = !busy,
                    fontSize = 13,
                )
                FlatPillButton(
                    text = if (busy) "转换中…" else if (failed) "重新转换" else "开始转换",
                    onClick = { startConvert() },
                    modifier = Modifier.weight(1f),
                    accent = Palette.Accent,
                    filled = true,
                    enabled = canStart,
                    fontSize = 13,
                )
            }
        }
    }
}

/** Progress strip shown while the backend converts (fade in / out). */
@Composable
private fun ConvertProgress(visible: Boolean, progress: Int) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(160)),
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            FlatProgressBar(progress / 100f)
            Spacer(Modifier.height(5.dp))
            Text(
                text = "转换中 $progress%",
                color = Palette.TextMid,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {    Text(
        text = text,
        color = Palette.TextLow,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun SourceCard(
    displayName: String,
    probe: AudioConvert.Probe?,
    probing: Boolean,
    probeError: String?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ShapeMedium)
            .background(Palette.Ink)
            .border(1.dp, Palette.Line, ShapeMedium)
            .padding(horizontal = 11.dp, vertical = 10.dp),
    ) {
        Text(
            text = displayName,
            color = Palette.TextHi,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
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
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(7.dp))
                if (probe.mismatch) {
                    val ext = displayName.substringAfterLast('.', "")
                    StatusLine(
                        color = Palette.Warning,
                        text = "扩展名 .$ext 与实际格式不符，将按 ${probe.container} 纠正转换",
                    )
                } else {
                    StatusLine(color = Palette.Success, text = "格式校验一致")
                }
            }
            else -> StatusLine(
                color = Palette.TextMid,
                text = "无法探测真实格式（${probeError ?: "未知错误"}），仍可直接转换",
            )
        }
    }
}

@Composable
private fun StatusLine(color: Color, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ShapeSmall)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        FlatIcon(IconKind.Info, color, Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            color = color,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun RowScope.FormatCard(
    name: String,
    sub: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .softBottomShadow(ShapeMedium, elevation = 5.dp)
            .clip(ShapeMedium)
            .background(if (selected) Palette.Accent.copy(alpha = 0.16f) else Palette.PanelHi)
            .border(
                1.dp,
                if (selected) Palette.Accent.copy(alpha = 0.55f) else Palette.Line,
                ShapeMedium,
            )
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = name,
                color = if (selected) Palette.Accent else Palette.TextHi,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.weight(1f))
            if (selected) {
                FlatIcon(IconKind.Check, Palette.Accent, Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = sub,
            color = if (selected) Palette.Accent.copy(alpha = 0.85f) else Palette.TextLow,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RowScope.TierChip(
    label: String,
    kbps: Int,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .softBottomShadow(ShapeSmall, elevation = 4.dp)
            .clip(ShapeSmall)
            .background(if (selected) Palette.Accent.copy(alpha = 0.18f) else Palette.PanelHi)
            .border(
                1.dp,
                if (selected) Palette.Accent.copy(alpha = 0.5f) else Palette.Line,
                ShapeSmall,
            )
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            color = if (selected) Palette.Accent else Palette.TextMid,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "${kbps}k",
            color = if (selected) Palette.Accent.copy(alpha = 0.8f) else Palette.TextLow,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}
