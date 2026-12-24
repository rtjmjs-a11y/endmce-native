package com.endmce.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ripple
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.endmce.app.AppState
import com.endmce.app.TreeNode
import com.endmce.app.TreeNodeKind
import java.io.File

private data class CopyMoveConflict(
    val source: File,
    val destDir: File,
    val isMove: Boolean,
    val existing: File,
)

private data class RenameConflict(
    val source: File,
    val newName: String,
    val existing: File,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileBrowserScreen(state: AppState) {
    var dialog by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<File?>(null) }
    var menuNode by remember { mutableStateOf<TreeNode?>(null) }
    var bookmarkOpen by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf<File?>(null) }
    var pickerMode by remember { mutableStateOf("copy") }
    var propertiesTarget by remember { mutableStateOf<File?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var restoreBakNode by remember { mutableStateOf<TreeNode?>(null) }
    var copyMoveConflict by remember { mutableStateOf<CopyMoveConflict?>(null) }
    var renameConflictState by remember { mutableStateOf<RenameConflict?>(null) }
    val context = LocalContext.current

    fun shareFile(f: File) {
        val share = state.prepareShareFile(f) ?: return
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", share)
            val ext = share.name.substringAfterLast('.', "").lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(context.contentResolver, "file", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, "分享 ${share.name}").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            state.toast("分享失败：${e.message}")
        }
    }

    // Refresh file sizes / timestamps whenever we come back from the editor
    // (the scroll position and expansion state are preserved).
    LaunchedEffect(Unit) { state.refreshTree() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) state.importUri(uri)
    }
    val legacyPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        state.refreshPermission()
    }
    fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            state.openAllFilesSettings()
        } else {
            legacyPermLauncher.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        PathHeader(state)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        if (!state.allFilesGranted) {
            PermissionBanner(onGrant = { requestAccess() })
        }
        BrowserToolbar(
            onNewFile = { dialog = "newfile" },
            onNewFolder = { dialog = "newfolder" },
            onImport = { importLauncher.launch(arrayOf("*/*")) },
            onRefresh = { state.refreshTree() },
            onBookmarks = { bookmarkOpen = true },
            onSettings = { showSettings = true },
        )
        QuickFolderBar(state)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        val nodes = state.visibleNodes
        if (nodes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FlatIcon(IconKind.Folder, Palette.TextLow, Modifier.size(38.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在读取文件…", color = Palette.TextLow, fontSize = 13.sp)
                }
            }
        } else {
            LazyColumn(state = state.browserListState, modifier = Modifier.fillMaxSize()) {
                items(nodes, key = { it.key }) { node ->
                    val f = node.file
                    val active = f != null && node.kind != TreeNodeKind.Hint &&
                        f.absolutePath == state.activeDir.absolutePath
                    TreeRow(
                        node = node,
                        active = active,
                        mediaRefresh = state.mediaReload,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(260, easing = FastOutSlowInEasing),
                            placementSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            fadeOutSpec = tween(150),
                        ),
                        onClick = {
                            if (node.kind == TreeNodeKind.File && node.name.endsWith(".bak", ignoreCase = true)) {
                                restoreBakNode = node
                            } else if (state.onNodeClick(node)) {
                                requestAccess()
                            }
                        },
                        onLongClick = {
                            if (node.kind == TreeNodeKind.Hint) {
                                if (node.key.startsWith("hint-grant:")) requestAccess()
                                else if (node.key.startsWith("hint-priv:")) state.requestPrivilegedAccess()
                            } else {
                                menuNode = node
                            }
                        },
                    )
                }
                item(key = "tree-footer") { Spacer(Modifier.height(28.dp)) }
            }
        }
    }

    // ---- side bookmark system (slides in from the right) ----
    AnimatedVisibility(
        visible = bookmarkOpen,
        enter = fadeIn(tween(170)),
        exit = fadeOut(tween(130)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { bookmarkOpen = false },
        )
    }
    AnimatedVisibility(
        visible = bookmarkOpen,
        modifier = Modifier.align(Alignment.CenterEnd),
        enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it },
        exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it },
    ) {
        BookmarkPanel(state = state, onClose = { bookmarkOpen = false })
    }
    }

    // ------------------------------------------------------- long-press menu
    val mnode = menuNode
    if (mnode != null) {
        val f = mnode.file
        val primaryPath = Environment.getExternalStorageDirectory()?.absolutePath
        val items = buildList {
            when (mnode.kind) {
                TreeNodeKind.Root -> {
                    if (f != null && f.absolutePath == primaryPath && !state.allFilesGranted) {
                        add(MenuItem("开启全部文件访问", IconKind.Lock) { requestAccess() })
                    }
                    add(MenuItem("刷新", IconKind.Refresh) { state.refreshTree() })
                    add(MenuItem("全部收起", IconKind.Up) { state.collapseAll() })
                }
                TreeNodeKind.Dir -> {
                    if (f != null) {
                        add(MenuItem("在此新建文件", IconKind.NewFile) {
                            state.selectDir(f)
                            dialog = "newfile"
                        })
                        add(MenuItem("在此新建文件夹", IconKind.NewFolder) {
                            state.selectDir(f)
                            dialog = "newfolder"
                        })
                        add(MenuItem("复制到…", IconKind.Copy) {
                            pickerTarget = f
                            pickerMode = "copy"
                        })
                        add(MenuItem("移动到…", IconKind.ArrowRight) {
                            pickerTarget = f
                            pickerMode = "move"
                        })
                        add(MenuItem("重命名", IconKind.Edit) {
                            target = f
                            dialog = "rename"
                        })
                        if (state.isBookmarked(f.absolutePath)) {
                            add(MenuItem("移除书签", IconKind.Bookmark) { state.removeBookmark(f.absolutePath) })
                        } else {
                            add(MenuItem("添加书签", IconKind.Bookmark) { state.addBookmark(f.absolutePath, f.name, true) })
                        }
                        add(MenuItem("属性与详细", IconKind.Info) { propertiesTarget = f })
                        add(MenuItem("删除", IconKind.Trash, danger = true) {
                            target = f
                            dialog = "delete"
                        })
                    }
                }
                TreeNodeKind.File -> {
                    if (f != null) {
                        if (f.name.endsWith(".bak", ignoreCase = true)) {
                            add(MenuItem("复原备份", IconKind.Undo) { restoreBakNode = mnode })
                        }
                        add(MenuItem("打开", IconKind.File) { state.openFile(f) })
                        add(MenuItem("复制到…", IconKind.Copy) {
                            pickerTarget = f
                            pickerMode = "copy"
                        })
                        add(MenuItem("移动到…", IconKind.ArrowRight) {
                            pickerTarget = f
                            pickerMode = "move"
                        })
                        add(MenuItem("重命名", IconKind.Edit) {
                            target = f
                            dialog = "rename"
                        })
                        add(MenuItem("分享", IconKind.Share) { shareFile(f) })
                        if (state.isBookmarked(f.absolutePath)) {
                            add(MenuItem("移除书签", IconKind.Bookmark) { state.removeBookmark(f.absolutePath) })
                        } else {
                            add(MenuItem("添加书签", IconKind.Bookmark) { state.addBookmark(f.absolutePath, f.name, false) })
                        }
                        add(MenuItem("属性与详细", IconKind.Info) { propertiesTarget = f })
                        add(MenuItem("删除", IconKind.Trash, danger = true) {
                            target = f
                            dialog = "delete"
                        })
                    }
                }
                TreeNodeKind.Hint -> {}
            }
        }
        FlatMenuDialog(title = mnode.name, items = items, onDismiss = { menuNode = null })
    }

    // ------------------------------------------------------------- dialogs
    when (dialog) {
        "newfile" -> FlatInputDialog(
            title = "新建文件",
            note = "位置  ${state.activeDirLabel()}",
            hint = "例如 main.rs",
            confirmLabel = "创建",
            onDismiss = { dialog = null },
        ) { name ->
            dialog = null
            val f = state.createFile(name)
            if (f != null) state.openFile(f)
        }
        "newfolder" -> FlatInputDialog(
            title = "新建文件夹",
            note = "位置  ${state.activeDirLabel()}",
            hint = "文件夹名",
            confirmLabel = "创建",
            onDismiss = { dialog = null },
        ) { name ->
            dialog = null
            state.createFolder(name)
        }
        "rename" -> {
            val f = target
            if (f != null) {
                FlatInputDialog(
                    title = "重命名",
                    initial = f.name,
                    note = "位置  ${f.parent ?: ""}",
                    confirmLabel = "重命名",
                    onDismiss = { dialog = null; target = null },
                ) { name ->
                    dialog = null
                    target = null
                    val valid = state.validateName(name)
                    if (valid != null) {
                        val conflict = state.renameConflict(f, valid)
                        if (conflict != null) {
                            renameConflictState = RenameConflict(f, valid, conflict)
                        } else {
                            state.renameFile(f, valid)
                        }
                    }
                }
            }
        }
        "delete" -> {
            val f = target
            if (f != null) {
                val affectedTabs = state.tabsUnder(f)
                val openCount = affectedTabs.size
                val hasDirty = affectedTabs.any { state.tabs[it].dirty }
                val extra = if (openCount > 0) {
                    "\n\n有 $openCount 个已打开的标签会被关闭" + (if (hasDirty) "（包含未保存的修改）" else "")
                } else ""
                val isDir = state.isDirectoryPath(f.absolutePath)
                FlatConfirmDialog(
                    title = if (isDir) "删除文件夹" else "删除文件",
                    message = "确定删除「${f.name}」吗？此操作不可撤销。$extra",
                    confirmLabel = "删除",
                    danger = true,
                    onDismiss = { dialog = null; target = null },
                ) {
                    dialog = null
                    state.deleteFile(f)
                    target = null
                }
            }
        }
    }

    val pickTarget = pickerTarget
    if (pickTarget != null) {
        FolderPickerDialog(
            title = if (pickerMode == "move") "移动到…" else "复制到…",
            startPath = state.activeDirTarget().absolutePath,
            state = state,
            confirmLabel = if (pickerMode == "move") "移动到这里" else "复制到这里",
            onDismiss = { pickerTarget = null },
        ) { dest ->
            pickerTarget = null
            val isMove = pickerMode == "move"
            val conflict = state.existingTargetFor(pickTarget, dest)
            if (conflict != null && conflict.absolutePath != pickTarget.absolutePath) {
                copyMoveConflict = CopyMoveConflict(pickTarget, dest, isMove, conflict)
            } else {
                state.copyOrMoveResolved(pickTarget, dest, isMove, overwrite = false, keepBoth = true)
            }
        }
    }
    val propTarget = propertiesTarget
    if (propTarget != null) {
        FilePropertiesDialog(file = propTarget, state = state, onDismiss = { propertiesTarget = null })
    }
    val cmc = copyMoveConflict
    if (cmc != null) {
        val isDir = state.isDirectoryPath(cmc.source.absolutePath)
        FileConflictDialog(
            title = if (cmc.isMove) "移动冲突" else "复制冲突",
            message = if (cmc.isMove) {
                "目标目录已存在同名${if (isDir) "文件夹" else "文件"}「${cmc.existing.name}」"
            } else {
                "目标目录已存在同名${if (isDir) "文件夹" else "文件"}「${cmc.existing.name}」"
            },
            existingPath = cmc.existing.absolutePath,
            onCancel = { copyMoveConflict = null },
            onKeepBoth = {
                copyMoveConflict = null
                state.copyOrMoveResolved(cmc.source, cmc.destDir, cmc.isMove, overwrite = false, keepBoth = true)
            },
            onOverwrite = {
                copyMoveConflict = null
                state.copyOrMoveResolved(cmc.source, cmc.destDir, cmc.isMove, overwrite = true, keepBoth = false)
            },
        )
    }
    val rc = renameConflictState
    if (rc != null) {
        FileConflictDialog(
            title = "重命名冲突",
            message = "目标位置已存在同名项目「${rc.existing.name}」",
            existingPath = rc.existing.absolutePath,
            onCancel = { renameConflictState = null },
            onKeepBoth = {
                renameConflictState = null
                state.renameFileResolved(rc.source, rc.newName, overwrite = false, keepBoth = true)
            },
            onOverwrite = {
                renameConflictState = null
                state.renameFileResolved(rc.source, rc.newName, overwrite = true, keepBoth = false)
            },
        )
    }
    val bakNode = restoreBakNode
    if (bakNode != null) {
        val bakPath = bakNode.path
        val targetPath = bakPath.dropLast(4)
        val targetName = File(targetPath).name
        FlatConfirmDialog(
            title = "复原备份",
            message = "用「${bakNode.name}」覆盖复原「$targetName」？\n当前内容将被备份内容替换。",
            confirmLabel = "复原",
            onDismiss = { restoreBakNode = null },
        ) {
            restoreBakNode = null
            state.restoreBackup(File(bakPath))
        }
    }
    if (showSettings) {
        SettingsDialog(state = state, onDismiss = { showSettings = false })
    }
}

// ------------------------------------------------------------------ header

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PathHeader(state: AppState) {
    val context = LocalContext.current
    val path = state.activeDirLabel()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Palette.Panel)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
                onLongClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("path", path))
                    state.toast("已复制路径")
                },
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = path,
            color = Palette.TextHi,
            fontSize = 12.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PermissionBanner(onGrant: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(ShapeLarge)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeLarge)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(30.dp).clip(ShapeMedium).background(Palette.AccentSoft),
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(IconKind.Lock, Palette.Accent, Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = "所有文件访问未开启",
                color = Palette.TextHi,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "授权后可浏览并管理设备上的全部文件夹与文件",
                color = Palette.TextMid,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(ShapeMedium)
                .background(Palette.Accent)
                .pressable(onClick = onGrant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                text = "去授权",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun BrowserToolbar(
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onImport: () -> Unit,
    onRefresh: () -> Unit,
    onBookmarks: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Ink)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolButton(IconKind.NewFile, "新建文件", onNewFile)
        ToolButton(IconKind.NewFolder, "新建文件夹", onNewFolder)
        ToolButton(IconKind.Import, "导入文件", onImport)
        ToolButton(IconKind.Bookmark, "书签", onBookmarks)
        ToolButton(IconKind.Refresh, "刷新", onRefresh)
        ToolButton(IconKind.Settings, "设置", onSettings)
    }
}

@Composable
private fun ToolButton(icon: IconKind, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(ShapeMedium)
            .background(Palette.PanelHi)
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(icon, Palette.Accent, Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Palette.TextHi, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun QuickFolderBar(state: AppState) {
    val folders = state.quickFolders()
    if (folders.isEmpty()) return
    val activePath = state.activeDirTarget().absolutePath
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Ink)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        folders.forEach { q ->
            val active = activePath == q.path
            Row(
                modifier = Modifier
                    .clip(ShapeMedium)
                    .background(if (active) Palette.AccentSoft else Palette.PanelHi)
                    .border(1.dp, if (active) Palette.Accent.copy(alpha = 0.55f) else Palette.Line, ShapeMedium)
                    .pressable {
                        val f = File(q.path)
                        if (state.existsPath(q.path) && state.isDirectoryPath(q.path)) {
                            state.selectDir(f)
                        } else {
                            state.toast("目录不存在或无法访问：${q.path}")
                            if (q.path.contains("/Android/data") || q.path.contains("/Android/obb")) {
                                state.requestPrivilegedAccess()
                            }
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlatIcon(
                    kind = IconKind.Folder,
                    tint = if (active) Palette.Accent else Palette.TextMid,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = q.label,
                    color = if (active) Palette.Accent else Palette.TextHi,
                    fontSize = 11.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

// ------------------------------------------------------------------- rows

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeRow(
    node: TreeNode,
    active: Boolean,
    modifier: Modifier = Modifier,
    mediaRefresh: Int = 0,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val isHint = node.kind == TreeNodeKind.Hint
    val rowHeight = if (isHint) 36.dp else 54.dp
    val indent: Dp = 15.dp
    val railStart: Dp = 13.dp
    val interaction = remember { MutableInteractionSource() }
    val chevronRotation by animateFloatAsState(
        targetValue = if (node.expanded) 90f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "chevron",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(rowHeight)
            .background(if (node.kind == TreeNodeKind.Root) Palette.Panel else Palette.Ink)
            .drawBehind {
                val indentPx = indent.toPx()
                val startPx = railStart.toPx()
                val stroke = 1.dp.toPx()
                for (d in 0 until node.depth) {
                    val x = startPx + d * indentPx
                    drawLine(Palette.Line, Offset(x, 0f), Offset(x, size.height), strokeWidth = stroke)
                }
                if (active) {
                    drawRect(Palette.Accent, topLeft = Offset(0f, 0f), size = Size(2.dp.toPx(), size.height))
                }
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(color = Palette.TextHi.copy(alpha = 0.14f)),
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isHint) {
            val isGrant = node.key.startsWith("hint-grant:")
            Spacer(Modifier.width(8.dp + indent * node.depth + 26.dp))
            if (isGrant) {
                FlatIcon(IconKind.Lock, Palette.Accent, Modifier.size(12.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "开启「所有文件访问」权限",
                    color = Palette.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 14.dp),
                )
            } else {
                Text(
                    text = node.name,
                    color = Palette.TextLow,
                    fontSize = 11.5.sp,
                    fontStyle = FontStyle.Italic,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 14.dp),
                )
            }
        } else {
            Spacer(Modifier.width(8.dp + indent * node.depth))
            // chevron slot
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (node.kind == TreeNodeKind.Root || node.kind == TreeNodeKind.Dir) {
                    FlatIcon(
                        kind = IconKind.ChevronRight,
                        tint = Palette.TextMid,
                        modifier = Modifier.size(14.dp).rotate(chevronRotation),
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            // badge
            when (node.kind) {
                TreeNodeKind.Root, TreeNodeKind.Dir -> Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(ShapeMedium)
                        .background(if (node.kind == TreeNodeKind.Root) Palette.Accent.copy(alpha = 0.22f) else Palette.Accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    FlatIcon(
                        kind = IconKind.Folder,
                        tint = Palette.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                TreeNodeKind.File -> {
                    val mediaKind = mediaKindOf(node.name)
                    if (mediaKind == "image" || mediaKind == "video") {
                        MediaThumbIcon(
                            path = node.path,
                            name = node.name,
                            isVideo = mediaKind == "video",
                            modifier = Modifier.size(32.dp),
                            refreshToken = mediaRefresh,
                        )
                    } else {
                        FileTypeBadge(node.name, size = 32.dp, iconSize = 18.dp)
                    }
                }
                else -> {}
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    color = Palette.TextHi,
                    fontSize = 13.5.sp,
                    fontWeight = if (node.kind == TreeNodeKind.Root) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = node.meta,
                    color = when {
                        node.kind == TreeNodeKind.Root && node.meta.startsWith("未授权") ->
                            Palette.Accent.copy(alpha = 0.9f)
                        active -> Palette.TextMid
                        else -> Palette.TextLow
                    },
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (active) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(ShapeSmall)
                        .background(Palette.AccentSoft)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "目标",
                        color = Palette.Accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
        }
    }
}
