package com.endmce.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.Bookmark
import java.io.File

/**
 * 文件浏览器左侧抽屉（从左上角按钮滑出）：
 *  - 存储位置：工作区 / 内部存储 / 存储卡（点击跳转，未授权时申请权限）
 *  - 快捷目录：RW mods / TIM 下载 / QQ 下载（点击定位，异步解析 + 权限逻辑在 AppState）
 *  - 书签：点击跳转；左滑露出红色删除；长按上下拖动调整顺序
 */
@Composable
fun BrowserSideDrawer(state: AppState, onClose: () -> Unit) {
    var draggingPath by remember { mutableStateOf<String?>(null) }
    // 每次打开抽屉都重新解析一次快捷目录（Root / Shizuku 探测在后台线程）。
    LaunchedEffect(Unit) { state.refreshQuickFoldersAsync() }
    val places = remember(state.allFilesGranted) { state.browserPlaces() }
    val activePath = state.activeDirLabel()

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(304.dp)
            // 抽屉贴屏幕左边：可见的是朝内（右侧）的柔和投影。
            .softBottomShadow(RectangleShape, elevation = 16.dp, strong = true)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "位置与书签",
                color = Palette.TextHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭位置与书签侧栏",
                size = 36.dp,
                iconSize = 15.dp,
                onClick = onClose,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
        ) {
            // ---- 存储位置 ----
            DrawerSectionTitle("存储位置")
            places.forEach { place ->
                DrawerPlaceRow(
                    icon = when {
                        !place.storage -> IconKind.Folder
                        place.label.contains("卡") -> IconKind.SdCard
                        else -> IconKind.Storage
                    },
                    label = place.label,
                    path = place.path,
                    active = activePath == place.path,
                    locked = place.storage && !state.allFilesGranted,
                    onClick = {
                        state.openBrowserPlace(place)
                        onClose()
                    },
                )
            }

            // ---- 快捷目录 ----
            DrawerSectionTitle(
                title = "快捷目录",
                trailing = if (state.quickFolderBusy) "定位中…" else null,
            )
            val quick = state.quickFolders
            if (quick.isEmpty()) {
                Text(
                    text = "正在定位快捷目录…",
                    color = Palette.TextLow,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 4.dp),
                )
            } else {
                quick.forEach { q ->
                    DrawerPlaceRow(
                        icon = if (q.label.startsWith("RW")) IconKind.FileArchive else IconKind.Folder,
                        label = q.label,
                        path = q.path,
                        active = activePath == q.path,
                        onClick = {
                            state.onQuickFolderClick(q)
                            onClose()
                        },
                    )
                }
            }

            // ---- 工具 ----
            DrawerSectionTitle("工具")
            DrawerPlaceRow(
                icon = IconKind.Globe,
                label = "内置浏览器",
                path = "高性能 WebView · 多标签 · 下载",
                active = false,
                onClick = {
                    onClose()
                    state.openBrowser()
                },
            )

            // ---- 书签 ----
            DrawerSectionTitle("书签")
            val list = state.bookmarks
            if (list.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    FlatIcon(IconKind.Bookmark, Palette.TextLow, Modifier.size(26.dp))
                    Spacer(Modifier.height(6.dp))
                    Text("还没有书签", color = Palette.TextMid, fontSize = 12.5.sp)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "长按文件或文件夹 → 添加书签\n左滑删除 · 长按拖动调整顺序",
                        color = Palette.TextLow,
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                list.forEach { bm ->
                    key(bm.path) {
                        BookmarkRow(
                            state = state,
                            bm = bm,
                            dragging = draggingPath == bm.path,
                            onDragging = { on -> draggingPath = if (on) bm.path else null },
                            onOpen = {
                                val f = File(bm.path)
                                if (!state.existsPath(bm.path)) {
                                    state.toast("书签路径不存在：${bm.name}")
                                } else if (state.isDirectoryPath(bm.path)) {
                                    state.selectDir(f)
                                    onClose()
                                } else {
                                    if (state.openFile(f)) onClose()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 分组小标题：强调色小圆点 + 等宽小字（可带右侧状态读数）。 */
@Composable
private fun DrawerSectionTitle(title: String, trailing: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(Palette.Accent))
        Spacer(Modifier.width(7.dp))
        Text(
            text = title,
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (trailing != null) {
            Text(
                text = trailing,
                color = Palette.Accent,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
    }
}

/** 存储位置 / 快捷目录通用行：图标盒 + 名称 + 路径小字；当前目录高亮 + 左侧强调色竖条。 */
@Composable
private fun DrawerPlaceRow(
    icon: IconKind,
    label: String,
    path: String,
    active: Boolean,
    locked: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(if (active) Palette.AccentSoft else Color.Transparent)
            .drawBehind {
                if (active) {
                    drawRect(Palette.Accent, topLeft = Offset.Zero, size = Size(2.dp.toPx(), size.height))
                }
            }
            .pressable(onClick = onClick)
            .padding(start = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .softBottomShadow(ShapeMedium, elevation = 4.dp)
                .clip(ShapeMedium)
                .background(Palette.Accent.copy(alpha = if (active) 0.22f else 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(icon, if (active) Palette.Accent else Palette.TextMid, Modifier.size(15.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (active) Palette.Accent else Palette.TextHi,
                fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = path,
                color = Palette.TextLow,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (locked) {
            Spacer(Modifier.width(6.dp))
            FlatIcon(IconKind.Lock, Palette.Accent, Modifier.size(12.dp))
            Spacer(Modifier.width(3.dp))
            Text("未授权", color = Palette.Accent, fontSize = 10.sp, maxLines = 1)
        }
    }
}

/**
 * 书签行（沿用旧书签面板的手感）：
 *  - 单击：跳转（目录设为操作目录 / 文件直接打开），再次点击先收回删除按钮；
 *  - 左滑：露出红色「删除」；
 *  - 长按 + 上下拖动：调整顺序（拖动中高亮 / 轻微放大）。
 */
@Composable
private fun BookmarkRow(
    state: AppState,
    bm: Bookmark,
    dragging: Boolean,
    onDragging: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val density = LocalDensity.current
    val deleteWidth = 76.dp
    val deletePx = with(density) { deleteWidth.toPx() }
    val rowHeightPx = with(density) { 56.dp.toPx() }
    var offsetPx by remember(bm.path) { mutableFloatStateOf(0f) }
    var dragAccum by remember(bm.path) { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clipToBounds()
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        // 左滑露出的删除按钮
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(deleteWidth)
                .clip(ShapeMedium)
                .background(Palette.Danger)
                .clickable {
                    offsetPx = 0f
                    state.removeBookmark(bm.path)
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("删除", color = Palette.Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = offsetPx
                    if (dragging) {
                        scaleX = 1.02f
                        scaleY = 1.02f
                    }
                }
                .clip(ShapeMedium)
                // 必须不透明：半透明 PanelHi 会让底层红色「删除」按钮透出来。
                // 用 zai-dark 的中性灰（卡片 #2B2B2B / 按下 #363636），保持不透明。
                .background(if (dragging) Color(0xFF363636) else Color(0xFF2B2B2B))
                .border(1.dp, if (dragging) Palette.Accent else Palette.Line, ShapeMedium)
                .pointerInput(bm.path) {
                    detectHorizontalDragGestures(
                        onDragStart = { },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            offsetPx = (offsetPx + dragAmount).coerceIn(-deletePx, 0f)
                        },
                        onDragEnd = {
                            offsetPx = if (offsetPx < -deletePx * 0.45f) -deletePx else 0f
                        },
                        onDragCancel = {
                            offsetPx = if (offsetPx < -deletePx * 0.45f) -deletePx else 0f
                        },
                    )
                }
                .pointerInput(bm.path, state.bookmarks.size) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            offsetPx = 0f
                            dragAccum = 0f
                            onDragging(true)
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            dragAccum += dragAmount.y
                            val steps = (dragAccum / rowHeightPx).toInt()
                            if (steps != 0) {
                                val cur = state.bookmarks.indexOfFirst { it.path == bm.path }
                                if (cur >= 0) {
                                    val target = (cur + steps).coerceIn(0, state.bookmarks.size - 1)
                                    if (target != cur) state.moveBookmark(cur, target)
                                }
                                dragAccum -= steps * rowHeightPx
                            }
                        },
                        onDragEnd = {
                            onDragging(false)
                            dragAccum = 0f
                        },
                        onDragCancel = {
                            onDragging(false)
                            dragAccum = 0f
                        },
                    )
                }
                .clickable {
                    if (offsetPx < -1f) {
                        offsetPx = 0f
                    } else {
                        onOpen()
                    }
                }
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (bm.isDir) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .softBottomShadow(ShapeMedium, elevation = 4.dp)
                        .clip(ShapeMedium)
                        .background(Palette.Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(17.dp))
                }
            } else {
                FileTypeBadge(bm.name, size = 32.dp, iconSize = 18.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = bm.name,
                    color = Palette.TextHi,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = bm.path,
                    color = Palette.TextLow,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(4.dp))
            FlatIcon(
                kind = IconKind.DotsH,
                tint = if (dragging) Palette.Accent else Palette.TextLow,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
