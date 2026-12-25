package com.endmce.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.TabItem
import com.endmce.app.core.NativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 长按编辑器标签弹出的「标签信息」面板：标题 / 语言 / 保存状态 / 路径 / 行数 /
 * 字符数 / 文件大小 / 修改时间，底部三个动作（复制路径、切换到此标签、关闭标签）。
 *
 * 文档统计走 JNI（主线程，毫秒级）；文件大小与修改时间放到 IO 线程读取，虚拟压缩包
 * 或受限路径读不到时显示「—」。
 */
@Composable
fun TabInfoDialog(
    tab: TabItem,
    isActive: Boolean,
    onDismiss: () -> Unit,
    onCopyPath: (String) -> Unit,
    onSwitch: () -> Unit,
    onClose: () -> Unit,
) {
    var docStats by remember(tab.docId) { mutableStateOf<Pair<Int, Int>?>(null) }
    var fileInfo by remember(tab.docId, tab.path) { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(tab.docId) {
        docStats = try {
            val lines = NativeBridge.nativeDocLineCount(tab.docId)
            val chars = NativeBridge.nativeDocCharCount(tab.docId)
            if (lines < 0 || chars < 0) null else lines to chars
        } catch (e: Exception) {
            null
        }
    }
    LaunchedEffect(tab.docId, tab.path) {
        val path = tab.path
        fileInfo = withContext(Dispatchers.IO) {
            if (path.isBlank()) {
                null
            } else {
                try {
                    val f = File(path)
                    if (f.isFile) formatDetailSize(f.length()) to formatDetailTime(f.lastModified()) else null
                } catch (e: Exception) {
                    null
                }
            }
        }
    }

    val languageName = remember(tab.docId, tab.language) {
        try {
            NativeBridge.nativeDocLanguageName(tab.docId).ifBlank { tab.language }
        } catch (e: Exception) {
            tab.language
        }
    }
    val path = tab.path

    FlatDialog(onDismiss, shadowElevation = 16.dp, strongShadow = true) {
        // ----------------------------------------------------------- header
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(languageColor(tab.language)),
            )
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = tab.title,
                    color = Palette.TextHi,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (tab.dirty) Palette.Warning else Palette.Success),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = (if (tab.dirty) "未保存" else "已保存") + " · " + languageName,
                        color = if (tab.dirty) Palette.Warning else Palette.TextLow,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (isActive) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(ShapeSmall)
                        .background(Palette.AccentSoft.copy(alpha = 0.5f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "当前",
                        color = Palette.Accent,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Spacer(Modifier.height(4.dp))

        // --------------------------------------------------------- details
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            val copyPath: (() -> Unit)? = if (path.isBlank()) {
                null
            } else {
                val handler: () -> Unit = { onCopyPath(path) }
                handler
            }
            PropRow(
                label = "路径",
                value = path.ifBlank { "—" },
                note = if (path.isBlank()) null else "点按或长按复制",
                onClick = copyPath,
                onLongClick = copyPath,
            )
            PropRow(label = "语言", value = languageName, mono = false)
            PropRow(
                label = "状态",
                value = if (tab.dirty) "未保存" else "已保存",
                mono = false,
            )
            val stats = docStats
            PropRow(
                label = "行数",
                value = if (stats == null) "—" else "${stats.first} 行",
                mono = false,
            )
            PropRow(
                label = "字符数",
                value = if (stats == null) "—" else "${stats.second}",
                mono = false,
            )
            val info = fileInfo
            PropRow(
                label = "大小",
                value = info?.first ?: "—",
                mono = false,
            )
            PropRow(
                label = "修改时间",
                value = info?.second ?: "—",
                mono = false,
            )
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Spacer(Modifier.height(12.dp))

        // --------------------------------------------------------- actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabActionButton(
                text = "复制路径",
                color = Palette.TextHi,
                enabled = path.isNotBlank(),
                onClick = { onCopyPath(path) },
            )
            TabActionButton(
                text = "切换到此",
                color = Palette.Accent,
                enabled = !isActive,
                onClick = onSwitch,
            )
            TabActionButton(
                text = "关闭标签",
                color = Palette.Danger,
                onClick = onClose,
            )
        }
    }
}

/** 底部动作按钮：等分整行宽度，文字过长时省略而不撑破对话框。 */
@Composable
private fun RowScope.TabActionButton(
    text: String,
    color: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(Palette.PanelHi)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) color else Palette.TextLow.copy(alpha = 0.6f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Default,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
