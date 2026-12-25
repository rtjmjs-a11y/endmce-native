package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.FileDetailOption

/**
 * 文件浏览器右上角「详细」弹窗：当前文件夹的完整详情（名称 / 路径 / 类型 /
 * 创建时间 / 修改时间 / 递归大小 / 项目数 / 权限）+「列表显示选项」开关。
 *
 * 详情在 IO 线程读取（MediaStore 创建时间 + 递归统计），离开组合即取消；
 * 选项开关立即持久化并重建文件树，弹窗保持打开以便连续切换。
 */
@Composable
fun BrowserDetailsDialog(state: AppState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val dirLabel = state.activeDirLabel()
    val dirTitle = state.activeDirTitle()
    val options = state.rowDetailOptions
    val detailState by produceState<DetailsState>(DetailsState.Loading, dirLabel) {
        value = loadDetailsState { state.loadActiveDirDetails() }
    }

    fun copyPath(path: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("path", path))
        state.toast("已复制路径")
    }

    // 面板沿用 endpix 子菜单的投影规格：elevation 16dp + strong。
    FlatDialog(onDismiss, shadowElevation = 16.dp, strongShadow = true) {
        // 整块内容可滚动只是兜底（矮屏 / 横屏不裁切）；常规竖屏下一屏放得完。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(IconKind.Info, Palette.Accent, size = 30.dp, iconSize = 17.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    DialogTitle("详细")
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = dirTitle,
                        color = Palette.TextMid,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = dirLabel,
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))

            // 详情区可滚动（上限 190dp）；选项区在它下方，常规屏下始终可见。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 230.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (val s = detailState) {
                    is DetailsState.Ready -> {
                        val d = s.info.details
                        val st = s.info.stats
                        PropRow("名称", dirTitle)
                        PropRow(
                            label = "路径",
                            value = d.path,
                            onClick = { copyPath(d.path) },
                            onLongClick = { copyPath(d.path) },
                        )
                        PropRow("类型", d.typeLabel + if (d.privileged) " · Root/Shizuku" else "")
                        PropRow("创建时间", if (d.created > 0L) formatDetailTime(d.created) else "—（不可用）")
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
                            PropRow("项目", "1 个文件")
                        }
                        val perms = buildList {
                            if (d.readable) add("可读")
                            if (d.writable) add("可写")
                            if (d.executable) add("可执行")
                        }.joinToString(" / ").ifEmpty { "无权限" }
                        PropRow("权限", perms)
                        PropRow("隐藏", if (d.hidden) "是" else "否")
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

            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "列表显示选项",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                FlatChip(
                    text = "恢复默认",
                    mono = false,
                    onClick = { state.resetRowDetailOptions() },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "选择文件列表每行右侧显示的字段；文件夹的递归大小在「详细」中统计。",
                color = Palette.TextLow,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            FileDetailOption.values().toList().chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pair.forEach { option ->
                        DetailOptionTile(
                            option = option,
                            hint = detailOptionHint(option),
                            enabled = options.isEnabled(option),
                            modifier = Modifier.weight(1f),
                        ) {
                            state.setRowDetailOption(option, !options.isEnabled(option))
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
            }

            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FlatTextButton(text = "关闭", onClick = onDismiss, color = Palette.Accent, filled = true)
            }
        }
    }
}

/** One selectable row-detail field: check box + label + where it applies. */
@Composable
private fun DetailOptionTile(
    option: FileDetailOption,
    hint: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    Row(
        modifier = modifier
            .softBottomShadow(ShapeSmall, elevation = 5.dp)
            .clip(ShapeSmall)
            .background(if (enabled) Palette.AccentSoft else Palette.PanelHi)
            .border(
                1.dp,
                if (enabled) Palette.Accent.copy(alpha = 0.55f) else Palette.Line,
                ShapeSmall,
            )
            .pressable(onClick = onToggle)
            .semantics {
                contentDescription = "${option.label}：${if (enabled) "已显示" else "未显示"}"
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(ShapeSmall)
                .border(
                    1.dp,
                    if (enabled) Palette.Accent else Palette.LineStrong,
                    ShapeSmall,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (enabled) FlatIcon(IconKind.Check, Palette.Accent, Modifier.size(10.dp))
        }
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = option.label,
                color = if (enabled) Palette.Accent else Palette.TextHi,
                fontSize = 12.sp,
                fontWeight = if (enabled) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = hint,
                color = Palette.TextLow,
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Short hint telling the user where each field shows up in the row meta. */
private fun detailOptionHint(option: FileDetailOption): String = when (option) {
    FileDetailOption.SIZE -> "文件 / 压缩包"
    FileDetailOption.CREATED -> "建 MM-dd HH:mm"
    FileDetailOption.MODIFIED -> "改 MM-dd HH:mm"
    FileDetailOption.TYPE -> "文件扩展名"
    FileDetailOption.COUNT -> "文件夹子项"
}
