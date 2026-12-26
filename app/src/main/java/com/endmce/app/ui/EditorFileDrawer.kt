package com.endmce.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import com.endmce.app.TreeNode
import com.endmce.app.TreeNodeKind

/**
 * Simplified folder browser shown in the editor's left side drawer (opened by
 * swiping right from the left edge of the code area). Expanding a folder pins
 * it at the top with only its contents below; tapping a child folder enters it
 * and tapping the pinned folder / another subfolder replaces the pinned one.
 * Tapping a file switches the editor to that file.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EditorFileDrawer(
    state: AppState,
    currentPath: String,
    onClose: () -> Unit,
) {
    val listState = rememberLazyListState()
    var scrolledToCurrent by remember { mutableStateOf(false) }
    val nodes = state.visibleNodes
    val openPaths = remember(state.tabs.size, state.tabs.map { it.path }) {
        state.tabs.map { it.path }.toSet()
    }

    // Refresh sizes/entries in the background each time the drawer opens.
    LaunchedEffect(Unit) {
        state.refreshTree()
    }
    // When the tree is ready, bring the currently edited file into view.
    LaunchedEffect(nodes, currentPath) {
        if (!scrolledToCurrent && nodes.isNotEmpty()) {
            val idx = nodes.indexOfFirst { it.kind == TreeNodeKind.File && it.path == currentPath }
            if (idx >= 0) {
                listState.scrollToItem((idx - 4).coerceAtLeast(0))
                scrolledToCurrent = true
            }
        }
    }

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
                text = "文件夹",
                color = Palette.TextHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭文件夹侧栏",
                size = 36.dp,
                iconSize = 15.dp,
                onClick = onClose,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        if (nodes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取文件…", color = Palette.TextMid, fontSize = 12.5.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
            ) {
                items(nodes, key = { it.key }) { node ->
                    Box(
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(170, easing = FastOutSlowInEasing),
                            placementSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            fadeOutSpec = tween(110),
                        ),
                    ) {
                        DrawerTreeRow(
                            node = node,
                            currentPath = currentPath,
                            openPaths = openPaths,
                            state = state,
                            onClose = onClose,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerTreeRow(
    node: TreeNode,
    currentPath: String,
    openPaths: Set<String>,
    state: AppState,
    onClose: () -> Unit,
) {
    val isDir = node.kind == TreeNodeKind.Root || node.kind == TreeNodeKind.Dir
    val isFile = node.kind == TreeNodeKind.File
    val pinned = node.depth == 0 && isDir
    val selected = isFile && node.path == currentPath
    val opened = isFile && node.path in openPaths
    val indent = (8 + node.depth.coerceAtMost(14) * 14).dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(
                when {
                    selected -> Palette.AccentSoft
                    pinned -> Palette.PanelHi.copy(alpha = 0.45f)
                    else -> Color.Transparent
                }
            )
            .clickable(enabled = node.kind != TreeNodeKind.Hint) {
                when (node.kind) {
                    TreeNodeKind.File -> {
                        val f = node.file
                        if (f != null && state.openFile(f)) onClose()
                    }
                    TreeNodeKind.Root, TreeNodeKind.Dir -> {
                        state.onNodeClick(node)
                    }
                    TreeNodeKind.Hint -> {}
                }
            }
            .padding(start = indent, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            isDir -> {
                val chevronRotation by animateFloatAsState(
                    targetValue = if (node.expanded) 90f else 0f,
                    animationSpec = tween(170),
                    label = "editorDrawerChevron",
                )
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    FlatIcon(
                        kind = IconKind.ChevronRight,
                        tint = if (node.kind == TreeNodeKind.Root || pinned) Palette.Accent else Palette.TextMid,
                        modifier = Modifier
                            .size(11.dp)
                            .graphicsLayer { rotationZ = chevronRotation },
                    )
                }
                Spacer(Modifier.width(4.dp))
                FlatIcon(
                    kind = IconKind.Folder,
                    tint = if (node.kind == TreeNodeKind.Root || pinned) Palette.Accent else Palette.TextMid,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = node.name,
                    color = if (node.kind == TreeNodeKind.Root || pinned) Palette.TextHi else Palette.TextMid,
                    fontSize = 12.5.sp,
                    fontWeight = if (node.kind == TreeNodeKind.Root || pinned) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            isFile -> {
                Spacer(Modifier.width(20.dp))
                val badge = fileTypeInfo(node.name)
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(badge.color)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = node.name,
                    color = when {
                        selected -> Palette.Accent
                        opened -> Palette.TextHi
                        else -> Palette.TextMid
                    },
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (opened) {
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Palette.Accent)
                    )
                }
            }
            else -> {
                Text(
                    text = node.name,
                    color = Palette.TextLow,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 20.dp),
                )
            }
        }
    }
}
