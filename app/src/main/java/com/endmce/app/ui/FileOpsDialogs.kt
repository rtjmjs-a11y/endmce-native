package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.endmce.app.FileDetails
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

/** Detailed file properties dialog. */
@Composable
fun FilePropertiesDialog(file: File, state: AppState, onDismiss: () -> Unit) {
    val info: FileDetails = remember(file.absolutePath) { state.fileDetails(file) }
    val context = LocalContext.current
    FlatDialog(onDismiss) {
        DialogTitle("属性与详细")
        Spacer(Modifier.height(4.dp))
        Text(
            text = info.name,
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
            PropRow("名称", info.name)
            PropRow("路径", info.path, onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("path", info.path))
                state.toast("已复制路径")
            })
            PropRow("类型", info.typeLabel + if (info.privileged) " · Root/Shizuku" else "")
            if (info.isDir) {
                PropRow("大小", "${info.childCount} 项")
            } else {
                PropRow("大小", "${formatDetailSize(info.size)}（${info.size} 字节）")
            }
            PropRow("修改时间", formatDetailTime(info.modified))
            val perms = buildList {
                if (info.readable) add("可读")
                if (info.writable) add("可写")
                if (info.executable) add("可执行")
            }.joinToString(" / ").ifEmpty { "无权限" }
            PropRow("权限", perms)
            PropRow("隐藏", if (info.hidden) "是" else "否")
            PropRow("状态", if (info.exists) "存在" else "不存在")
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FlatTextButton(text = "关闭", onClick = onDismiss, color = Palette.Accent, filled = true)
        }
    }
}

@Composable
private fun PropRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = Palette.TextLow,
            fontSize = 11.5.sp,
            modifier = Modifier.width(66.dp),
        )
        Text(
            text = value,
            color = Palette.TextHi,
            fontSize = 12.sp,
            fontFamily = if (label == "路径" || label == "名称") FontFamily.Monospace else FontFamily.Default,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatDetailSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

private fun formatDetailTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return try {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(ms))
    } catch (e: Exception) {
        "—"
    }
}
