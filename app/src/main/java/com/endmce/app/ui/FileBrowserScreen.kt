package com.endmce.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.endmce.app.AppState
import com.endmce.app.FileSortField
import com.endmce.app.TreeNode
import com.endmce.app.TreeNodeKind
import com.endmce.app.UpdateHub
import java.io.File
import kotlinx.coroutines.delay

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
    var drawerOpen by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var pickerTarget by remember { mutableStateOf<File?>(null) }
    var pickerMode by remember { mutableStateOf("copy") }
    var propertiesTarget by remember { mutableStateOf<File?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showDeclaration by remember { mutableStateOf(false) }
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

    val legacyPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        state.refreshPermission()
    }
    fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            state.requestAllFilesAccess()
        } else {
            legacyPermLauncher.launch(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
    // 文件管理器专用星盘背景（未设置自定义背景时）；自定义背景在设置中可选图片或动态 HTML。
    AppBackgroundLayer(Modifier.fillMaxSize()) { m -> FileManagerAstrolabeBackground(m) }
    // 只留一层很轻的暗化遮罩（20%），让背景看得见又不压过文件名与 meta。
    Column(Modifier.fillMaxSize().background(Color(0x33070605))) {
        PathHeader(
            state = state,
            onOpenDrawer = { drawerOpen = true },
            onOpenMenu = { showMenu = true },
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        AnimatedVisibility(
            visible = !state.allFilesGranted,
            enter = expandVertically(tween(240, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(190, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
        ) {
            PermissionBanner(onGrant = { requestAccess() })
        }

        val nodes = state.visibleNodes
        if (nodes.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FlatIcon(IconKind.Folder, Palette.TextLow, Modifier.size(38.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("正在读取文件…", color = Palette.TextLow, fontSize = 13.sp)
                }
            }
        } else {
            LazyColumn(state = state.browserListState, modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(nodes, key = { it.key }) { node ->
                    val f = node.file
                    val active = state.isFolderFocus && f != null &&
                        node.kind != TreeNodeKind.Hint &&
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
                item(key = "tree-footer") { Spacer(Modifier.height(14.dp)) }
            }
        }
        FileBrowserBottomBar(
            state = state,
            onNewFile = { dialog = "newfile" },
            onNewFolder = { dialog = "newfolder" },
        )
    }

    // ---- 左侧抽屉：存储位置 / 快捷目录 / 书签（覆盖整个浏览器，含顶栏与底部栏） ----
    BackHandler(enabled = state.isFolderFocus && !drawerOpen) { state.goUpDir() }
    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    AnimatedVisibility(
        visible = drawerOpen,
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
                ) { drawerOpen = false },
        )
    }
    AnimatedVisibility(
        visible = drawerOpen,
        modifier = Modifier.align(Alignment.CenterStart),
        enter = slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it },
        exit = slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it },
    ) {
        BrowserSideDrawer(state = state, onClose = { drawerOpen = false })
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
        "newfile" -> NewEntryDialog(
            isFolder = false,
            location = state.activeDirLabel(),
            onDismiss = { dialog = null },
        ) { name ->
            dialog = null
            val f = state.createFile(name)
            if (f != null) state.openCreatedFile(f)
        }
        "newfolder" -> NewEntryDialog(
            isFolder = true,
            location = state.activeDirLabel(),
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
    if (showDeclaration) {
        SoftwareDeclarationDialog(onDismiss = { showDeclaration = false })
    }
    if (showDetails) {
        BrowserDetailsDialog(state = state, onDismiss = { showDetails = false })
    }
    // ---- 右上角子菜单：刷新 / 详细 / 排序方式（二级页）/ 设置 ----
    if (showMenu) {
        FlatGroupMenuDialog(
            title = "文件浏览",
            groups = listOf(
                MenuGroup(
                    listOf(
                        MenuEntry("刷新", IconKind.Refresh) { state.refreshTree() },
                        MenuEntry("详细", IconKind.Info) { showDetails = true },
                    ),
                ),
                MenuGroup(
                    listOf(
                        MenuEntry(
                            label = "排序方式",
                            icon = IconKind.Sort,
                            trailing = state.fileSortLabel(),
                            submenu = listOf(
                                MenuGroup(
                                    FileSortField.values().map { field ->
                                        val current = state.fileSortField == field
                                        MenuEntry(
                                            label = field.label,
                                            icon = if (current) IconKind.Check else null,
                                            trailing = if (current) "当前" else null,
                                            trailingAccent = current,
                                        ) { state.setFileSortField(field) }
                                    },
                                ),
                                MenuGroup(
                                    listOf(
                                        MenuEntry(
                                            label = "升序",
                                            icon = if (state.fileSortAscending) IconKind.Check else null,
                                            trailing = if (state.fileSortAscending) "当前" else null,
                                            trailingAccent = state.fileSortAscending,
                                        ) { state.setFileSortAscending(true) },
                                        MenuEntry(
                                            label = "降序",
                                            icon = if (!state.fileSortAscending) IconKind.Check else null,
                                            trailing = if (!state.fileSortAscending) "当前" else null,
                                            trailingAccent = !state.fileSortAscending,
                                        ) { state.setFileSortAscending(false) },
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                MenuGroup(
                    listOf(
                        MenuEntry("内置浏览器", IconKind.Globe) {
                            showMenu = false
                            state.openBrowser()
                        },
                        MenuEntry("软件声明", IconKind.Info) { showDeclaration = true },
                        MenuEntry("设置", IconKind.Settings) { showSettings = true },
                    ),
                ),
            ),
            onDismiss = { showMenu = false },
        )
    }
}

// ------------------------------------------------------------------ header

/**
 * 顶栏：左上角打开侧栏 / 中间当前路径（点按原地编辑并跳转、长按复制）/ 右上角子菜单。
 *
 * 路径条不再弹窗：点一下，这条路径栏就地变成等宽输入框（预填当前目录、光标在
 * 末尾、自动聚焦并弹出软键盘），回车（IME Go）或右侧「提交」按钮调用
 * [AppState.jumpToPath]；成功立即退出编辑态并显示新路径（列表已由 jumpToPath 刷新），
 * 失败则保持编辑态、输入框变红色描边，并在顶栏正下方内联显示一行红色错误文字
 * （不弹窗、不 toast，错误条会把下面的列表整体下推，不遮挡内容）。
 *
 * 退出编辑：返回键；或右侧「清除」图标——输入框还有内容时只清空内容，输入框已经
 * 是空的时候再点一次就等同取消，退出编辑并还原当前路径。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PathHeader(
    state: AppState,
    onOpenDrawer: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val context = LocalContext.current
    val path = state.activeDirLabel()
    val shownPath = if (state.isFolderFocus) path else "根目录 · 存储位置"
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var editing by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var error by remember { mutableStateOf<String?>(null) }

    fun leaveEdit() {
        editing = false
        error = null
        keyboard?.hide()
    }

    fun keepFocus() {
        try {
            focusRequester.requestFocus()
            keyboard?.show()
        } catch (e: Exception) {
            // 焦点只是锦上添花：失败时用户仍可手动点回输入框。
        }
    }

    fun submit() {
        val err = state.jumpToPath(field.text)
        if (err == null) {
            leaveEdit()
        } else {
            error = err
            keepFocus()
        }
    }

    // 进入编辑态后自动聚焦并弹出软键盘。
    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        delay(90)
        keepFocus()
    }

    // 编辑态下返回键 = 取消编辑，还原当前路径。
    BackHandler(enabled = editing) { leaveEdit() }

    Column(Modifier.fillMaxWidth().background(Palette.Panel)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIconButton(
                icon = IconKind.Menu,
                description = "打开位置与书签侧栏",
                tint = Palette.TextHi,
                size = 40.dp,
                iconSize = 18.dp,
                onClick = onOpenDrawer,
            )
            if (editing) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .softBottomShadow(ShapeMedium, elevation = 4.dp)
                        .clip(ShapeMedium)
                        .background(Palette.Ink)
                        .border(
                            1.dp,
                            if (error != null) Palette.Danger else Palette.Accent,
                            ShapeMedium,
                        )
                        .padding(start = 10.dp, end = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(15.dp))
                    Spacer(Modifier.width(7.dp))
                    BasicTextField(
                        value = field,
                        onValueChange = {
                            field = it
                            error = null
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = Palette.TextHi,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(Palette.Accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (field.text.isEmpty()) {
                                    Text(
                                        text = "输入路径后回车跳转",
                                        color = Palette.TextLow,
                                        fontSize = 12.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    FlatIconButton(
                        icon = IconKind.Close,
                        description = "清除输入（已空时取消编辑）",
                        tint = Palette.TextLow,
                        size = 28.dp,
                        iconSize = 13.dp,
                        onClick = {
                            if (field.text.isEmpty()) {
                                leaveEdit()
                            } else {
                                field = TextFieldValue("")
                                error = null
                                keepFocus()
                            }
                        },
                    )
                    FlatIconButton(
                        icon = IconKind.Check,
                        description = "跳转到该路径",
                        tint = Palette.Accent,
                        size = 28.dp,
                        iconSize = 15.dp,
                        onClick = { submit() },
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .softBottomShadow(ShapeMedium, elevation = 4.dp)
                        .clip(ShapeMedium)
                        .background(Palette.PanelHi)
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = Palette.TextHi.copy(alpha = 0.14f)),
                            onClick = {
                                // 原地编辑：预填当前目录，光标放在末尾。
                                field = TextFieldValue(path, selection = TextRange(path.length))
                                error = null
                                editing = true
                            },
                            onLongClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("path", path))
                                state.toast("已复制路径")
                            },
                        )
                        .padding(start = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlatIcon(IconKind.Folder, Palette.Accent, Modifier.size(15.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = shownPath,
                        color = Palette.TextHi,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    // 可点击提示：点按路径可直接输入其它路径并跳转。
                    FlatIcon(IconKind.Edit, Palette.TextLow, Modifier.size(13.dp))
                }
            }
            // 右上角「更多操作」：有新版本时在按钮右上角叠一个扁平绿色小圆点。
            // 圆点完全落在 44dp 按钮范围内，不改变顶栏布局，也不会被裁掉。
            val hasUpdate = UpdateHub.hasUpdate
            Box(contentAlignment = Alignment.TopEnd) {
                FlatIconButton(
                    icon = IconKind.More,
                    description = if (hasUpdate) "更多操作（有可用更新）" else "更多操作",
                    tint = Palette.TextHi,
                    size = 40.dp,
                    iconSize = 18.dp,
                    onClick = onOpenMenu,
                )
                UpdateDot(visible = hasUpdate)
            }
        }
        // 跳转失败：紧贴路径栏下方的一行红色错误（顶栏临时多出 ~20dp，列表整体下推）。
        val err = error
        AnimatedVisibility(
            visible = editing && err != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(110)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .padding(start = 50.dp, end = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlatIcon(IconKind.Info, Palette.Danger, Modifier.size(11.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    text = err ?: "",
                    color = Palette.Danger,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 右上角更新提示：扁平绿色小圆点 + 1dp 面板色描边，出现/消失带轻微缩放淡入。 */
@Composable
private fun UpdateDot(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.6f),
        exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.6f),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp, end = 6.dp)
                .size(9.dp)
                .clip(CircleShape)
                .background(Palette.Success)
                .border(1.dp, Palette.Panel, CircleShape),
        )
    }
}

@Composable
private fun PermissionBanner(onGrant: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .softBottomShadow(ShapeLarge, elevation = 6.dp)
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
                text = if (Build.VERSION.SDK_INT >= 37) {
                    "Android 17 需先在应用信息右上角 ⋮ 允许受限设置，再开启所有文件访问"
                } else {
                    "授权后可浏览并管理设备上的全部文件夹与文件"
                },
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
                color = Palette.Ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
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
    val pinned = node.depth == 0 && (node.kind == TreeNodeKind.Root || node.kind == TreeNodeKind.Dir)
    val rowHeight = if (isHint) 26.dp else 34.dp
    val leadStart: Dp = 6.dp
    val indent: Dp = 8.dp
    val railStart: Dp = 9.dp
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
            .background(if (node.kind == TreeNodeKind.Root || pinned) Palette.Panel else Color.Transparent)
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
            Spacer(Modifier.width(leadStart + indent * node.depth + 18.dp))
            if (isGrant) {
                FlatIcon(IconKind.Lock, Palette.Accent, Modifier.size(11.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "开启「所有文件访问」权限",
                    color = Palette.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 10.dp),
                )
            } else {
                Text(
                    text = node.name,
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontStyle = FontStyle.Italic,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
        } else {
            Spacer(Modifier.width(leadStart + indent * node.depth))
            // chevron slot
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                if (node.kind == TreeNodeKind.Root || node.kind == TreeNodeKind.Dir) {
                    FlatIcon(
                        kind = IconKind.ChevronRight,
                        tint = Palette.TextMid,
                        modifier = Modifier.size(11.dp).rotate(chevronRotation),
                    )
                }
            }
            Spacer(Modifier.width(1.dp))
            // badge
            when (node.kind) {
                TreeNodeKind.Root, TreeNodeKind.Dir -> {
                    if (com.endmce.app.core.ArchiveFs.isArchiveFile(node.path)) {
                        FileTypeBadge(node.name, size = 22.dp, iconSize = 13.dp)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .softBottomShadow(ShapeSmall, elevation = 4.dp)
                                .clip(ShapeSmall)
                                .background(if (node.kind == TreeNodeKind.Root || pinned) Palette.Accent.copy(alpha = 0.22f) else Palette.Accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FlatIcon(
                                kind = IconKind.Folder,
                                tint = Palette.Accent,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                TreeNodeKind.File -> {
                    val mediaKind = mediaKindOf(node.name)
                    if (mediaKind == "image" || mediaKind == "video") {
                        MediaThumbIcon(
                            path = node.path,
                            name = node.name,
                            isVideo = mediaKind == "video",
                            modifier = Modifier.size(22.dp),
                            refreshToken = mediaRefresh,
                        )
                    } else {
                        FileTypeBadge(node.name, size = 22.dp, iconSize = 13.dp)
                    }
                }
                else -> {}
            }
            Spacer(Modifier.width(6.dp))
            // single-line layout: name takes the free space, meta trails it.
            Text(
                text = node.name,
                color = Palette.TextHi,
                fontSize = 12.5.sp,
                fontWeight = if (node.kind == TreeNodeKind.Root || pinned) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (node.meta.isNotEmpty()) {
                Spacer(Modifier.width(5.dp))
                Text(
                    text = node.meta,
                    color = when {
                        node.kind == TreeNodeKind.Root && node.meta.startsWith("未授权") ->
                            Palette.Accent.copy(alpha = 0.9f)
                        active -> Palette.TextMid
                        else -> Palette.TextLow
                    },
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // 新 meta 更长（类型 · 大小 · 项数 · 建/改时间），放宽一点宽度，名称仍优先。
                    modifier = Modifier.weight(0.95f, fill = false),
                )
            }
            if (active) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(ShapeSmall)
                        .background(Palette.AccentSoft)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "目标",
                        color = Palette.Accent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
        }
    }
}
