package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import com.endmce.app.DetailedInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** Lightweight folder chooser used by "复制到…" / "移动到…". */
@Composable
fun FolderPickerDialog(
    title: String,
    startPath: String,
    state: AppState,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (File) -> Unit,
) {
    var current by remember { mutableStateOf(startPath) }
    val entries = remember(current) {
        state.entriesFor(File(current))?.filter { it.isDir }
    }
    val parent = remember(current) {
        val p = current.trimEnd('/')
        val i = p.lastIndexOf('/')
        if (i > 0) p.substring(0, i) else null
    }
    FlatDialog(onDismiss) {
        DialogTitle(title)
        Spacer(Modifier.height(6.dp))
        Text(
            text = current,
            color = Palette.TextMid,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlatTextButton(
                text = "上一级",
                enabled = parent != null,
                onClick = { parent?.let { current = it } },
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp)
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium),
        ) {
            when {
                entries == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("无法访问此目录", color = Palette.TextLow, fontSize = 12.sp)
                }
                entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("（没有子文件夹）", color = Palette.TextLow, fontSize = 12.sp)
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(entries, key = { it.path }) { e ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .clickable { current = e.path }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(15.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = e.name,
                                color = Palette.TextHi,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton(text = "取消", onClick = onDismiss)
            Spacer(Modifier.width(8.dp))
            FlatTextButton(
                text = confirmLabel,
                onClick = { onConfirm(File(current)) },
                color = Palette.Accent,
                filled = true,
            )
        }
    }
}

/** Conflict prompt for copy/move/rename when the destination already exists. */
@Composable
fun FileConflictDialog(
    title: String,
    message: String,
    existingPath: String,
    onCancel: () -> Unit,
    onKeepBoth: () -> Unit,
    onOverwrite: () -> Unit,
) {
    FlatDialog(onCancel) {
        DialogTitle(title)
        Spacer(Modifier.height(8.dp))
        Text(text = message, color = Palette.TextHi, fontSize = 12.5.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            text = existingPath,
            color = Palette.TextMid,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "请选择处理方式：覆盖会替换已有项目；保留两者会自动改名（如 名称 (1)）；取消则不做任何改动。",
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton(text = "取消", onClick = onCancel, color = Palette.TextHi, container = Palette.PanelHi)
            Spacer(Modifier.weight(1f))
            FlatTextButton(text = "保留两者", onClick = onKeepBoth, color = Palette.Accent, filled = true)
            FlatTextButton(text = "覆盖", onClick = onOverwrite, color = Palette.Danger, filled = true)
        }
    }
}

/**
 * Loading state for the asynchronous details read (IO thread, cancellable by
 * leaving composition).
 */
internal sealed class DetailsState {
    object Loading : DetailsState()
    data class Ready(val info: DetailedInfo) : DetailsState()
    object Failed : DetailsState()
}

/** Reads details without letting a failure (or cancellation) reach the UI. */
internal suspend fun loadDetailsState(read: suspend () -> DetailedInfo): DetailsState = try {
    DetailsState.Ready(read())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    DetailsState.Failed
}

/**
 * Detailed file properties dialog. Details are loaded off the main thread
 * (MediaStore lookup + recursive folder walk) and cancelled when the dialog
 * leaves composition.
 */
@Composable
fun FilePropertiesDialog(file: File, state: AppState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val detailState by produceState<DetailsState>(DetailsState.Loading, file.absolutePath) {
        value = loadDetailsState { state.loadDetails(file) }
    }
    FlatDialog(onDismiss) {
        DialogTitle("属性与详细")
        Spacer(Modifier.height(4.dp))
        Text(
            text = file.name,
            color = Palette.TextMid,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            when (val s = detailState) {
                is DetailsState.Ready -> {
                    val d = s.info.details
                    val st = s.info.stats
                    PropRow("名称", d.name)
                    PropRow("路径", d.path, onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("path", d.path))
                        state.toast("已复制路径")
                    })
                    PropRow("类型", d.typeLabel + if (d.privileged) " · Root/Shizuku" else "")
                    PropRow("创建时间", formatDetailTime(d.created))
                    PropRow("修改时间", formatDetailTime(d.modified))
                    if (s.info.directoryLike) {
                        val prefix = if (st.complete) "" else "≥ "
                        PropRow(
                            label = "大小",
                            value = "$prefix${formatDetailSize(st.totalBytes)}（${st.totalBytes} 字节）",
                            note = if (st.complete) null else "统计未完成（达到时间或条目上限）",
                        )
                        PropRow(
                            label = "项目",
                            value = "${st.fileCount} 个文件 · ${st.dirCount} 个文件夹",
                            note = if (st.complete) null else "统计未完成",
                        )
                    } else {
                        PropRow("大小", "${formatDetailSize(d.size)}（${d.size} 字节）")
                    }
                    val perms = buildList {
                        if (d.readable) add("可读")
                        if (d.writable) add("可写")
                        if (d.executable) add("可执行")
                    }.joinToString(" / ").ifEmpty { "无权限" }
                    PropRow("权限", perms)
                    PropRow("隐藏", if (d.hidden) "是" else "否")
                    PropRow("状态", if (d.exists) "存在" else "不存在")
                }
                DetailsState.Loading -> DetailsLoading()
                DetailsState.Failed -> Text(
                    text = "无法读取详细信息",
                    color = Palette.TextLow,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FlatTextButton(text = "关闭", onClick = onDismiss, color = Palette.Accent, filled = true)
        }
    }
}

/** Label + value row shared by the properties dialog and the 「详细」 dialog. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PropRow(
    label: String,
    value: String,
    note: String? = null,
    mono: Boolean = label == "路径" || label == "名称",
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null || onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = { onClick?.invoke() },
                        onLongClick = { onLongClick?.invoke() },
                    )
                } else {
                    Modifier
                },
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = Palette.TextLow,
            fontSize = 11.5.sp,
            modifier = Modifier.width(66.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = value,
                color = Palette.TextHi,
                fontSize = 12.sp,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            )
            if (!note.isNullOrEmpty()) {
                Text(
                    text = note,
                    color = Palette.TextLow,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

/** Placeholder shown while the (possibly slow) details are being read. */
@Composable
internal fun DetailsLoading(text: String = "正在读取详细…") {
    val pulse = rememberInfiniteTransition(label = "detailsLoading")
    val alpha by pulse.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(720, easing = LinearEasing), RepeatMode.Reverse),
        label = "detailsLoadingAlpha",
    )
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(text = text, color = Palette.TextLow, fontSize = 11.5.sp)
        Spacer(Modifier.height(7.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(ShapeSmall)
                .background(Palette.Accent.copy(alpha = alpha)),
        )
    }
}

internal fun formatDetailSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

internal fun formatDetailTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return try {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(ms))
    } catch (e: Exception) {
        "—"
    }
}
