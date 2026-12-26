package com.endmce.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.endmce.app.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * 轻量图片编辑器（单图层）—— 布局与交互对齐 endpix 像素编辑器：
 *
 *  · 左侧竖排 6 个工具按钮：画笔 / 橡皮 / 油漆桶 / 图形 / 框选 / 更多工具；
 *  · 右侧竖排 32 色调色板（可滚动，选中白边，半透明色块带棋盘底）；
 *  · 底栏：移动（单指平移开关）/ 放大 / 缩小 / 缩放百分比 / 适应窗口 / 撤销 / 重做；
 *  · 点已选中的工具弹出它的子菜单（同一时间只开一个浮层），点画布只关闭浮层不落笔；
 *  · 选中色块再点一下 → 取色器 / HSV；长按色块 → 60 色调色板 + HEX。
 *
 * 画布是自定义 View（LightPixelCanvasView）：最近邻渲染、脏矩形撤销补丁、
 * 迭代扫描线填充、选区 / 浮动粘贴 / 图形预览。
 */

// ===========================================================================
// Screen
// ===========================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LightImageEditorScreen(state: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val path = state.mediaPath
    val sourcePath = state.mediaSourcePath ?: path
    val displayName = (sourcePath ?: "").substringAfterLast('/').ifEmpty { "图像" }

    val view = remember { LightPixelCanvasView(context) }

    var tick by remember { mutableIntStateOf(0) }
    var selTick by remember { mutableIntStateOf(0) }
    val zoomState = remember { mutableIntStateOf(100) }

    var tool by remember { mutableIntStateOf(LT_BRUSH) }
    var lastDrawTool by remember { mutableIntStateOf(LT_BRUSH) }
    var openMenu by remember { mutableIntStateOf(-1) }
    var colorMenu by remember { mutableStateOf(false) }

    var color by remember { mutableIntStateOf(EP_SIDE_EXT32[0]) }
    var paletteIdx by remember { mutableIntStateOf(0) }
    var brushAlpha by remember { mutableIntStateOf(255) }
    var penPx by remember { mutableIntStateOf(1) }
    var eraserPx by remember { mutableIntStateOf(1) }
    var penMax by remember { mutableIntStateOf(60) }
    var eraserMax by remember { mutableIntStateOf(60) }
    var perfectLine by remember { mutableStateOf(false) }
    var buildup by remember { mutableStateOf(false) }
    var bucketErase by remember { mutableStateOf(false) }
    var shapeType by remember { mutableIntStateOf(LS_LINE) }
    var shapeFilled by remember { mutableStateOf(false) }
    var shapeLinePx by remember { mutableIntStateOf(1) }
    var gridOn by remember { mutableStateOf(true) }
    var checkerOn by remember { mutableStateOf(true) }
    var grayOn by remember { mutableStateOf(false) }
    var checkerColorA by remember { mutableIntStateOf(0xFF3A3A3A.toInt()) }
    var checkerColorB by remember { mutableIntStateOf(0xFF2B2B2B.toInt()) }
    var checkerCellDp by remember { mutableStateOf(5f) }
    var gridColor by remember { mutableIntStateOf(0x30FFFFFF) }
    var gridLinePx by remember { mutableStateOf(1f) }
    var stylePicker by remember { mutableIntStateOf(-1) }
    var panMode by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var dims by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var savedRevision by remember { mutableIntStateOf(0) }
    var showDiscard by remember { mutableStateOf(false) }
    var showPalette by remember { mutableStateOf(false) }
    var showHsv by remember { mutableStateOf(false) }
    var hsvStart by remember { mutableIntStateOf(0) }
    var showResize by remember { mutableStateOf(false) }

    val revisionTick = tick
    val canUndo = revisionTick >= 0 && view.canUndo
    val canRedo = revisionTick >= 0 && view.canRedo
    val undoCount = if (revisionTick >= 0) view.undoCount else 0
    val redoCount = if (revisionTick >= 0) view.redoCount else 0
    val dirty = revisionTick >= 0 && view.revision != savedRevision
    val hasSelection = selTick >= 0 && view.hasSelection
    val hasClipboard = selTick >= 0 && view.hasClipboard
    val hasFloat = selTick >= 0 && view.hasFloat

    val penArgb = (color and 0x00FFFFFF) or (brushAlpha shl 24)

    // ---- tool column behaviour (endpix): only one floating panel at a time ----
    val onToolClick: (Int) -> Unit = { t ->
        val wasOpen = openMenu
        openMenu = -1
        colorMenu = false
        if (t == LT_MORE) {
            openMenu = if (wasOpen == LT_MORE) -1 else LT_MORE
        } else if (tool != t) {
            tool = t
            if (t == LT_BRUSH || t == LT_ERASER) lastDrawTool = t
            panMode = false
            view.commitFloat()
        } else {
            openMenu = if (wasOpen == t) -1 else t
        }
    }

    LaunchedEffect(path) {
        loading = true
        error = null
        dims = null
        val result: Any = withContext(Dispatchers.IO) { decodeEditableBitmap(path ?: "") }
        if (result is Bitmap) {
            view.setBitmap(result)
            dims = result.width to result.height
            loading = false
        } else {
            error = result.toString()
            loading = false
        }
    }

    DisposableEffect(view) {
        view.onChanged = {
            tick++
            val b = view.bitmap
            if (b != null) dims = b.width to b.height
        }
        view.onZoom = { zoomState.intValue = it }
        view.onColorPicked = { picked ->
            color = picked
            tool = lastDrawTool
        }
        view.onMessage = { state.toast(it) }
        view.onSelectionChanged = { selTick++ }
        view.onMenuCloseRequest = {
            openMenu = -1
            colorMenu = false
        }
        onDispose {
            view.onChanged = null
            view.onZoom = null
            view.onColorPicked = null
            view.onMessage = null
            view.onSelectionChanged = null
            view.onMenuCloseRequest = null
            view.release()
        }
    }

    val leave: () -> Unit = {
        state.screen = if (state.mediaPath != null) "media" else "browser"
    }
    val requestBack: () -> Unit = {
        when {
            saving -> Unit
            dirty -> showDiscard = true
            else -> leave()
        }
    }
    BackHandler(enabled = true) { requestBack() }

    val save: () -> Unit = {
        if (saving || loading || error != null) {
            Unit
        } else {
            val bmp = view.bitmap
            if (bmp == null) {
                state.toast("没有可保存的图像")
            } else {
                val rev = view.revision
                saving = true
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) { state.encodeEditedImage(bmp) }
                    val ok = if (bytes != null && bytes.isNotEmpty()) {
                        state.saveEditedImageBytes(bytes)
                    } else {
                        state.toast("编码失败，未保存")
                        false
                    }
                    if (ok) savedRevision = rev
                    saving = false
                }
            }
        }
    }

    val subtitle = buildString {
        val d = dims
        if (d != null) {
            append("${d.first}×${d.second}")
            append(" · ")
        }
        append(if (dirty) "未保存" else "已保存")
    }

    Column(Modifier.fillMaxSize().background(Palette.Ink)) {
        // ---- 顶栏：返回 / 文件名 + 尺寸与保存状态 / 保存 ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .background(Palette.Panel)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIconButton(
                icon = IconKind.Back,
                description = "返回图像查看器",
                size = 40.dp,
                iconSize = 20.dp,
                onClick = requestBack,
            )
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    text = displayName,
                    color = Palette.TextHi,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = if (dirty) Palette.Warning else Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (saving) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlatSpinner(16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("保存中", color = Palette.TextMid, fontSize = 11.sp, maxLines = 1)
                }
            } else {
                FlatPillButton(
                    text = "保存",
                    onClick = save,
                    icon = IconKind.Save,
                    fontSize = 11,
                    enabled = !loading && error == null,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        // ---- 画布 + 左工具列 + 右调色板 + 浮层 ----
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                // 互操作 View 不会被 Compose 自动裁到节点边界，画布内部还有 clipRect 双保险，
                // 顶栏 / 工具列不会被画布盖住。
                modifier = Modifier.fillMaxSize().clipToBounds(),
                factory = { view },
                update = { v ->
                    v.tool = tool
                    v.penColor = penArgb
                    v.penPx = penPx
                    v.eraserPx = eraserPx
                    v.perfectLine = perfectLine
                    v.buildup = buildup
                    v.bucketErase = bucketErase
                    v.shapeType = shapeType
                    v.shapeFilled = shapeFilled
                    v.shapeLinePx = shapeLinePx
                    v.gridOn = gridOn
                    v.checkerOn = checkerOn
                    v.grayOn = grayOn
                    v.checkerColorA = checkerColorA
                    v.checkerColorB = checkerColorB
                    v.checkerCellDp = checkerCellDp
                    v.gridColor = gridColor
                    v.gridLinePx = gridLinePx
                    v.panMode = panMode
                    v.menuOpen = openMenu >= 0 || colorMenu
                    v.interactionEnabled = !saving && !loading
                    // Plain Kotlin properties above have no setters; without an explicit
                    // invalidate, toggling 网格/棋盘格 (or pan indicator) only updates on the
                    // next touch/resize. Redraw once per state push keeps them live.
                    v.invalidate()
                },
            )

            if (loading) {
                LightEditorStatus(
                    icon = IconKind.FileImage,
                    accent = Palette.Accent,
                    title = "正在解码图像…",
                    message = "单图层轻量编辑",
                    spinner = true,
                )
            }
            val err = error
            if (err != null) {
                LightEditorStatus(
                    icon = IconKind.FileImage,
                    accent = Palette.Danger,
                    title = "无法编辑这张图像",
                    message = err,
                    spinner = false,
                )
            }

            if (!loading && err == null) {
                // 左侧工具列：画笔 / 橡皮 / 油漆桶 / 图形 / 框选 / 更多工具
                // 8dp 间距 + 300dp 列高给底部柔和阴影留足空间（阴影约 6.7dp + 顶部余量）。
                Column(
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp).height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LightToolButton(LG_BRUSH, "画笔", tool == LT_BRUSH, penPx) { onToolClick(LT_BRUSH) }
                    LightToolButton(LG_ERASER, "橡皮", tool == LT_ERASER, eraserPx) { onToolClick(LT_ERASER) }
                    LightToolButton(LG_BUCKET, "油漆桶", tool == LT_BUCKET, 0, badgeDot = bucketErase) {
                        onToolClick(LT_BUCKET)
                    }
                    LightToolButton(LG_SHAPE, "图形", tool == LT_SHAPE, 0) { onToolClick(LT_SHAPE) }
                    LightToolButton(LG_SELECT, "框选", tool == LT_SELECT, 0) { onToolClick(LT_SELECT) }
                    LightToolButton(LG_MORE, "更多工具", openMenu == LT_MORE, 0) { onToolClick(LT_MORE) }
                }

                // 右侧调色板列：与左侧 6 个 42dp 工具按钮对称（可见 6 格 42×42，可滚动余下颜色/更多颜色）
                // 6 × 42dp + 5 × 8dp = 292dp，列高 300dp：顶部对齐工具列并给最下方色块阴影留余量。
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 6.dp)
                        .width(42.dp)
                        .height(300.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EP_SIDE_EXT32.forEachIndexed { i, c ->
                        val selected = i == paletteIdx
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = Palette.TextHi.copy(alpha = 0.14f)),
                                    onClick = {
                                        if (selected) {
                                            colorMenu = !colorMenu
                                            if (colorMenu) openMenu = -1
                                        } else {
                                            paletteIdx = i
                                            color = c
                                            colorMenu = false
                                            panMode = false
                                        }
                                    },
                                    onLongClick = {
                                        colorMenu = false
                                        showPalette = true
                                    },
                                )
                                .semantics { contentDescription = "调色板色块 $i" },
                            contentAlignment = Alignment.Center,
                        ) {
                            LightCheckerSwatch(
                                color = if (selected) color else c,
                                selected = selected,
                                width = 42.dp,
                                height = 42.dp,
                            )
                        }
                    }
                    LightGlyphButton(LG_MORE, "更多颜色", Palette.TextMid, size = 42.dp, iconSize = 20.dp) {
                        colorMenu = false
                        showPalette = true
                    }
                }

                // 子菜单：悬浮在工具列右侧（淡入 + 从按钮方向轻滑入；关闭淡出）
                val subEnter = fadeIn(tween(150)) +
                    slideInHorizontally(tween(190, easing = FastOutSlowInEasing)) { -it / 6 } +
                    scaleIn(tween(190, easing = FastOutSlowInEasing), initialScale = 0.94f)
                val subExit = fadeOut(tween(120)) +
                    slideOutHorizontally(tween(140)) { -it / 8 } +
                    scaleOut(tween(140), targetScale = 0.96f)
                androidx.compose.animation.AnimatedVisibility(
                    visible = openMenu == LT_BRUSH || openMenu == LT_ERASER,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 48.dp),
                    enter = subEnter,
                    exit = subExit,
                ) {
                    key(openMenu) {
                        val isPen = openMenu == LT_BRUSH
                        LightPenSubmenu(
                            isPen = isPen,
                            color = color,
                            px = if (isPen) penPx else eraserPx,
                            maxPx = if (isPen) penMax else eraserMax,
                            alpha = brushAlpha,
                            onPx = { if (isPen) penPx = it else eraserPx = it },
                            onMaxPx = { if (isPen) penMax = it else eraserMax = it },
                            onAlpha = { brushAlpha = it },
                            perfectLine = perfectLine,
                            onPerfectLine = { perfectLine = it },
                            buildup = buildup,
                            onBuildup = { buildup = it },
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = openMenu == LT_BUCKET,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 48.dp),
                    enter = subEnter,
                    exit = subExit,
                ) {
                    LightBucketSubmenu(erase = bucketErase, onErase = { bucketErase = it })
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = openMenu == LT_SHAPE,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 48.dp),
                    enter = subEnter,
                    exit = subExit,
                ) {
                    LightShapeSubmenu(
                        type = shapeType,
                        filled = shapeFilled,
                        linePx = shapeLinePx,
                        onType = { shapeType = it },
                        onFilled = { shapeFilled = it },
                        onLinePx = { shapeLinePx = it },
                    )
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = openMenu == LT_SELECT,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 48.dp),
                    enter = subEnter,
                    exit = subExit,
                ) {
                    LightSelectSubmenu(
                        hasSelection = hasSelection,
                        hasClipboard = hasClipboard,
                        hasFloat = hasFloat,
                        onSelectAll = { view.selectAll() },
                        onClear = { view.clearSelection() },
                        onCopy = { view.copySelection() },
                        onCut = { view.cutSelection() },
                        onPaste = { view.pasteClipboard() },
                        onDelete = { view.deleteSelection() },
                        onCrop = { view.cropToSelection() },
                        onCommitFloat = { view.commitFloat() },
                        onCancelFloat = { view.cancelFloat() },
                    )
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = openMenu == LT_MORE,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 48.dp),
                    enter = subEnter,
                    exit = subExit,
                ) {
                    LightMoreToolsMenu(
                        gridOn = gridOn,
                        checkerOn = checkerOn,
                        grayOn = grayOn,
                        checkerColorA = checkerColorA,
                        checkerColorB = checkerColorB,
                        checkerCellDp = checkerCellDp,
                        gridColor = gridColor,
                        gridLinePx = gridLinePx,
                        onFit = { view.recenter() },
                        onFlipH = { view.flipHorizontal() },
                        onFlipV = { view.flipVertical() },
                        onResize = {
                            openMenu = -1
                            showResize = true
                        },
                        onGrid = { gridOn = it },
                        onChecker = { checkerOn = it },
                        onGray = { grayOn = it },
                        onPickCheckerColor = { stylePicker = it },
                        onCheckerSize = { checkerCellDp = it },
                        onPickGridColor = { stylePicker = 2 },
                        onGridLinePx = { gridLinePx = it },
                    )
                }

                // 颜色菜单：选中色块左侧（从右侧轻滑入）
                androidx.compose.animation.AnimatedVisibility(
                    visible = colorMenu,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 40.dp),
                    enter = fadeIn(tween(150)) +
                        slideInHorizontally(tween(190, easing = FastOutSlowInEasing)) { it / 6 } +
                        scaleIn(tween(190, easing = FastOutSlowInEasing), initialScale = 0.94f),
                    exit = fadeOut(tween(120)) +
                        slideOutHorizontally(tween(140)) { it / 8 } +
                        scaleOut(tween(140), targetScale = 0.96f),
                ) {
                    LightColorMenu(
                        onPick = {
                            colorMenu = false
                            panMode = false
                            tool = LT_PICK
                        },
                        onHsv = {
                            colorMenu = false
                            hsvStart = color
                            showHsv = true
                        },
                    )
                }

                // 浮动像素：确认 / 取消（底部轻弹入）
                androidx.compose.animation.AnimatedVisibility(
                    visible = hasFloat,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                    enter = fadeIn(tween(150)) +
                        slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 2 } +
                        scaleIn(tween(200, easing = FastOutSlowInEasing), initialScale = 0.94f),
                    exit = fadeOut(tween(120)) +
                        slideOutVertically(tween(140)) { it / 3 } +
                        scaleOut(tween(140), targetScale = 0.96f),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FlatPillButton(
                            text = "取消",
                            onClick = { view.cancelFloat() },
                            fontSize = 11,
                        )
                        FlatPillButton(
                            text = "确认",
                            onClick = { view.commitFloat() },
                            fontSize = 11,
                            filled = true,
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        // ---- 底栏：移动 / 放大 / 缩小 / 缩放徽标 / 适应窗口 / 撤销 / 重做 ----
        // 54dp 高：38/40dp 圆角方形按钮上下各留 ≥7dp，底部柔和阴影不被底栏裁掉。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(Palette.Panel)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LightGlyphButton(LG_MOVE, "移动（单指平移）", active = panMode, size = 38.dp, iconSize = 19.dp) {
                panMode = !panMode
                if (panMode) {
                    openMenu = -1
                    colorMenu = false
                }
            }
            Spacer(Modifier.width(4.dp))
            LightGlyphButton(LG_ZOOM_IN, "放大", size = 38.dp, iconSize = 19.dp) { view.zoomBy(1.5f) }
            Spacer(Modifier.width(4.dp))
            LightGlyphButton(LG_ZOOM_OUT, "缩小", size = 38.dp, iconSize = 19.dp) { view.zoomBy(1f / 1.5f) }
            Spacer(Modifier.width(8.dp))
            LightZoomCluster(zoomState) { view.animateFit() }
            Spacer(Modifier.weight(1f))
            LightStepButton(LG_UNDO, "撤销", undoCount, enabled = canUndo && !saving) { view.undo() }
            Spacer(Modifier.width(4.dp))
            LightStepButton(LG_REDO, "重做", redoCount, enabled = canRedo && !saving) { view.redo() }
        }
    }

    if (showDiscard) {
        FlatConfirmDialog(
            title = "放弃修改？",
            message = "当前图像有未保存的修改，返回查看器会丢失这些修改。",
            confirmLabel = "放弃修改",
            danger = true,
            onDismiss = { showDiscard = false },
            onConfirm = {
                showDiscard = false
                leave()
            },
        )
    }

    if (showPalette) {
        LightPaletteDialog(
            current = color,
            onPick = { c ->
                color = c
                val idx = EP_SIDE_EXT32.indexOf(c)
                if (idx >= 0) paletteIdx = idx
            },
            onDismiss = { showPalette = false },
        )
    }

    if (stylePicker >= 0) {
        val target = stylePicker
        val title = when (target) {
            0 -> "棋盘格颜色 A"
            1 -> "棋盘格颜色 B"
            else -> "网格线颜色"
        }
        val current = when (target) {
            0 -> checkerColorA
            1 -> checkerColorB
            else -> gridColor
        }
        key(target) {
            LightPaletteDialog(
                current = current,
                onPick = { c ->
                    when (target) {
                        0 -> checkerColorA = c
                        1 -> checkerColorB = c
                        else -> gridColor = c
                    }
                },
                onDismiss = { stylePicker = -1 },
                title = title,
            )
        }
    }

    androidx.compose.animation.AnimatedVisibility(
        visible = showHsv,
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(160)),
    ) {
        LightHsvDialog(
            initial = hsvStart,
            onColor = { color = it },
            onConfirm = { c ->
                color = c
                showHsv = false
            },
            onCancel = {
                color = hsvStart
                showHsv = false
            },
        )
    }

    if (showResize) {
        val d = dims
        LightResizeDialog(
            currentW = d?.first ?: 1,
            currentH = d?.second ?: 1,
            onDismiss = { showResize = false },
            onApply = { w, h, ax, ay ->
                showResize = false
                view.resize(w, h, ax, ay)
            },
        )
    }
}

// ===========================================================================
// Small UI pieces
// ===========================================================================

/** Left tool column button (42dp) with an optional px badge / erase dot. */
@Composable
private fun LightToolButton(
    glyph: Int,
    label: String,
    active: Boolean,
    badge: Int,
    badgeDot: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(if (active) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (active) Palette.Accent else Palette.Line, ShapeMedium)
            .pressable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        LightGlyph(glyph, if (active) Palette.Accent else Palette.TextHi, Modifier.size(22.dp))
        if (badge > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .clip(ShapeSmall)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 3.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = badge.toString(),
                    color = Color.White,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    maxLines = 1,
                )
            }
        }
        if (badgeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(7.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Palette.Danger),
            )
        }
    }
}

/** Undo / redo button with a step-count badge. */
@Composable
private fun LightStepButton(
    glyph: Int,
    label: String,
    count: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(Palette.PanelHi)
            .border(1.dp, Palette.Line, ShapeMedium)
            .pressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        LightGlyph(glyph, if (enabled) Palette.TextHi else Palette.TextLow, Modifier.size(20.dp))
        if (count > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .clip(ShapeSmall)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (count > 99) "99+" else count.toString(),
                    color = Color.White,
                    fontSize = 7.sp,
                    lineHeight = 8.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Zoom badge + "适应窗口" — reads the state directly so a pinch only recomposes this. */
@Composable
private fun LightZoomCluster(
    zoomState: androidx.compose.runtime.MutableIntState,
    onFit: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .softBottomShadow(ShapeMedium, elevation = 5.dp)
                .clip(ShapeMedium)
                .background(Palette.PanelHi)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${zoomState.intValue}%",
                color = Palette.TextHi,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(6.dp))
        androidx.compose.animation.AnimatedVisibility(
            visible = zoomState.intValue != 100,
            enter = fadeIn(tween(160)) + scaleIn(tween(200), initialScale = 0.8f),
            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.8f),
        ) {
            FlatPillButton(
                text = "适应窗口",
                onClick = onFit,
                icon = IconKind.Refresh,
                fontSize = 11,
            )
        }
    }
}

@Composable
private fun LightEditorStatus(
    icon: IconKind,
    accent: Color,
    title: String,
    message: String,
    spinner: Boolean,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .softBottomShadow(ShapeLarge, elevation = 8.dp)
                .clip(ShapeLarge)
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, ShapeLarge)
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (spinner) {
                FlatSpinner(26.dp)
            } else {
                IconBadge(icon, accent, size = 52.dp, iconSize = 28.dp)
            }
            Spacer(Modifier.height(12.dp))
            Text(title, color = Palette.TextHi, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                color = Palette.TextMid,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ===========================================================================
// Decode
// ===========================================================================

/** Decode into a mutable ARGB_8888 bitmap; returns an error message on failure. */
private fun decodeEditableBitmap(path: String): Any {
    if (path.isEmpty()) return "没有可编辑的图像"
    val file = File(path)
    if (!file.isFile) return "图像文件不存在"
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return "无法解码图像"
        val pixels = w.toLong() * h.toLong()
        if (max(w, h) > LIGHT_MAX_DIMENSION || pixels > LIGHT_MAX_PIXELS) {
            return "图像过大（$w×$h），轻量编辑最多支持 $LIGHT_MAX_DIMENSION px / 4000 万像素"
        }
        val heap = Runtime.getRuntime().maxMemory()
        // 位图 + 一次整图撤销补丁 + 形状缓冲余量
        if (pixels * 4L * 3L > (heap * 6L) / 10L) {
            return "图像过大（$w×$h），当前可用内存不足"
        }
        val raw: Bitmap? = if (Build.VERSION.SDK_INT >= 28) {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inMutable = true
                    inScaled = false
                },
            )
        }
        if (raw == null) return "无法解码图像"
        if (raw.isMutable && raw.config == Bitmap.Config.ARGB_8888) {
            raw
        } else {
            val copy = raw.copy(Bitmap.Config.ARGB_8888, true)
            if (copy == null) {
                raw.recycle()
                "无法创建可编辑位图"
            } else {
                raw.recycle()
                copy
            }
        }
    } catch (t: Throwable) {
        "无法解码图像：${t.message ?: t.javaClass.simpleName}"
    }
}
