package com.endmce.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.Bookmark
import java.io.File

/**
 * Side bookmark panel on the main browser screen:
 *  - tap: jump to the bookmarked folder/file
 *  - swipe left: reveal a red delete button
 *  - long press + drag vertically: reorder bookmarks
 */
@Composable
fun BookmarkPanel(state: AppState, onClose: () -> Unit) {
    var draggingPath by remember { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(304.dp)
            // 侧栏贴屏幕边：可见的是朝内一侧的柔和投影（外侧/上下被屏幕裁掉，不影响布局）。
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
            FlatIcon(IconKind.Bookmark, Palette.Accent, Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "书签",
                color = Palette.TextHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭书签侧栏",
                size = 36.dp,
                iconSize = 15.dp,
                onClick = onClose,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        val list = state.bookmarks
        if (list.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                FlatIcon(IconKind.Bookmark, Palette.TextLow, Modifier.size(34.dp))
                Spacer(Modifier.height(10.dp))
                Text("还没有书签", color = Palette.TextMid, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "长按文件或文件夹 → 添加书签\n左滑删除 · 长按拖动调整顺序",
                    color = Palette.TextLow,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
            ) {
                list.forEachIndexed { index, bm ->
                    key(bm.path) {
                        BookmarkRow(
                            state = state,
                            bm = bm,
                            index = index,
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
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun BookmarkRow(
    state: AppState,
    bm: Bookmark,
    index: Int,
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
        // Delete button revealed by swiping the card left.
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
            Text("删除", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
                .background(if (dragging) Palette.AccentSoft else Palette.PanelHi)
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
