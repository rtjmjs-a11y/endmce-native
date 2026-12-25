package com.endmce.app.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 轻量图片编辑器（单图层）。
 *
 * 交互方案沿用 endpix 画布：左侧竖排工具列、右侧竖排调色板、双指捏合缩放 + 平移、
 * 最近邻（不插值）像素渲染、endpix 默认调色板色值。这里只保留「缩放 / 移动 / 调色板 /
 * 画笔 / 橡皮 / 油漆桶 / 取色器」——没有图层、时间轴、帧、小地图、选区、裁剪与导出。
 */

// ---- 工具编号（顺序即左侧工具列顺序）----
private const val TOOL_MOVE = 0
private const val TOOL_BRUSH = 1
private const val TOOL_ERASER = 2
private const val TOOL_BUCKET = 3
private const val TOOL_PICK = 4

/** 画笔 / 橡皮大小（单位：图像像素）。 */
private val BRUSH_SIZES = intArrayOf(1, 2, 4, 8, 16, 32)

/** endpix 默认调色板前 32 色（`endpix/ui/Palette.kt` 的 `EP_SIDE_EXT18` + 14 色）。 */
private val EP_SIDE_EXT32: IntArray = intArrayOf(
    0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(),
    0xFFFF8800.toInt(), 0xFFFFFF00.toInt(), 0xFF00FF00.toInt(),
    0xFF5F574F.toInt(), 0xFFC2C3C7.toInt(), 0xFF00FFFF.toInt(),
    0xFF29ADFF.toInt(), 0xFF0000FF.toInt(), 0xFF83769C.toInt(),
    0xFFFF00FF.toInt(), 0xFFFF77A8.toInt(), 0xFF7E2553.toInt(),
    0xFFAB5236.toInt(), 0xFF1D2B53.toInt(), 0xFF008751.toInt(),
    0xFF2E222F.toInt(), 0xFF3E3546.toInt(), 0xFF625565.toInt(),
    0xFF966C6C.toInt(), 0xFFAB947A.toInt(), 0xFFEAD4AA.toInt(),
    0xFFB86F50.toInt(), 0xFFE4A672.toInt(), 0xFFEF7D57.toInt(),
    0xFFFFCD75.toInt(), 0xFFA7F070.toInt(), 0xFF38B764.toInt(),
    0xFF257179.toInt(), 0xFF29366F.toInt(),
)

/** 调色板弹窗用的 60 色（`EP_SIDE_EXT32` + 28 色）。 */
private val EP_SIDE_EXT60: IntArray = EP_SIDE_EXT32 + intArrayOf(
    0xFF1A1C2C.toInt(), 0xFF5D275D.toInt(), 0xFFB13E53.toInt(),
    0xFF41A6F6.toInt(), 0xFF73EFF7.toInt(), 0xFF94B0C2.toInt(),
    0xFF566C86.toInt(), 0xFF333C57.toInt(), 0xFF9B5DE5.toInt(),
    0xFFF15BB5.toInt(), 0xFFFEE440.toInt(), 0xFF00BBF9.toInt(),
    0xFF00F5D4.toInt(), 0xFF7F0622.toInt(), 0xFFD62411.toInt(),
    0xFFFF8426.toInt(), 0xFFFFD100.toInt(), 0xFFA8E72E.toInt(),
    0xFF0B6E4F.toInt(), 0xFF0E7C7B.toInt(), 0xFF4D65B4.toInt(),
    0xFF9D4E15.toInt(), 0xFFE8B796.toInt(), 0xFFC28569.toInt(),
    0xFFD9BD8A.toInt(), 0xFF8F563B.toInt(), 0xFF45283C.toInt(),
    0xFFDFF6E4.toInt(),
)

/** 单张撤销补丁（改动区域的原始像素）。 */
private class Patch(val x: Int, val y: Int, val pixels: Bitmap) {
    val bytes: Long get() = pixels.byteCount.toLong()
}

/** 撤销栈上限：条数 + 字节预算（取堆上限的 1/8，避免大图把内存吃满）。 */
private const val MAX_UNDO_ENTRIES = 20
private const val MAX_UNDO_BYTES = 64L * 1024 * 1024

/** 油漆桶一次最多填充的像素数，超过即放弃（防卡死）。 */
private const val MAX_FILL_PIXELS = 12_000_000

/** 解码安全阈值：单边 8192px / 4000 万像素。 */
private const val MAX_DIMENSION = 8192
private const val MAX_PIXELS = 40_000_000L

private const val STAGE_COLOR = 0xFF101010.toInt()

// ===========================================================================
// Screen
// ===========================================================================

@Composable
fun LightImageEditorScreen(state: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val path = state.mediaPath
    val sourcePath = state.mediaSourcePath ?: path
    val displayName = (sourcePath ?: "").substringAfterLast('/').ifEmpty { "图像" }

    val view = remember { PixelCanvasView(context) }
    var tick by remember { mutableIntStateOf(0) }
    var zoomPct by remember { mutableIntStateOf(100) }
    var tool by remember { mutableIntStateOf(TOOL_BRUSH) }
    var lastDrawTool by remember { mutableIntStateOf(TOOL_BRUSH) }
    var color by remember { mutableIntStateOf(EP_SIDE_EXT32[0]) }
    var brushSize by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var dims by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var savedRevision by remember { mutableIntStateOf(0) }
    var showDiscard by remember { mutableStateOf(false) }
    var showPalette by remember { mutableStateOf(false) }

    // 读一次 tick 以订阅：撤销/重做可用性与「未保存」都跟着它重组。
    val revisionTick = tick
    val canUndo = revisionTick >= 0 && view.canUndo
    val canRedo = revisionTick >= 0 && view.canRedo
    val dirty = revisionTick >= 0 && view.revision != savedRevision

    val selectTool: (Int) -> Unit = { t ->
        tool = t
        if (t == TOOL_BRUSH || t == TOOL_ERASER) lastDrawTool = t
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
        view.onChanged = { tick++ }
        view.onZoom = { zoomPct = it }
        view.onColorPicked = { picked ->
            color = picked
            tool = lastDrawTool
        }
        view.onMessage = { state.toast(it) }
        onDispose {
            view.onChanged = null
            view.onZoom = null
            view.onColorPicked = null
            view.onMessage = null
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
        // ---- 顶栏 ----
        Row(
            modifier = Modifier.fillMaxWidth().height(50.dp).background(Palette.Panel).padding(horizontal = 4.dp),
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
            FlatIconButton(
                icon = IconKind.Undo,
                description = "撤销",
                tint = Palette.TextHi,
                enabled = canUndo && !saving,
                size = 38.dp,
                iconSize = 18.dp,
                onClick = { view.undo() },
            )
            FlatIconButton(
                icon = IconKind.Redo,
                description = "重做",
                tint = Palette.TextHi,
                enabled = canRedo && !saving,
                size = 38.dp,
                iconSize = 18.dp,
                onClick = { view.redo() },
            )
            Spacer(Modifier.width(4.dp))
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

        // ---- 画布 + 左侧工具列 + 右侧调色板 ----
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                // 互操作 View 不会被 Compose 自动裁到节点边界（见 PixelCanvasView.onDraw 的注释），
                // 这里用 clipToBounds 把画布绘制锁在节点范围内，顶栏 / 底栏不再被覆盖。
                modifier = Modifier.fillMaxSize().clipToBounds(),
                factory = { view },
                update = { v ->
                    v.tool = tool
                    v.color = color
                    v.brushSize = brushSize
                    v.interactionEnabled = !saving && !loading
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
                Column(
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ToolButton(TOOL_MOVE, tool, "移动") { selectTool(TOOL_MOVE) }
                    ToolButton(TOOL_BRUSH, tool, "画笔") { selectTool(TOOL_BRUSH) }
                    ToolButton(TOOL_ERASER, tool, "橡皮") { selectTool(TOOL_ERASER) }
                    ToolButton(TOOL_BUCKET, tool, "油漆桶") { selectTool(TOOL_BUCKET) }
                    ToolButton(TOOL_PICK, tool, "取色器") { selectTool(TOOL_PICK) }
                }
                Column(
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(ShapeSmall)
                            .background(Color(color))
                            .border(1.dp, Palette.LineStrong, ShapeSmall)
                            .pressable { showPalette = true }
                            .semantics { contentDescription = "当前颜色，点击展开调色板" },
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        EP_SIDE_EXT32.forEach { c ->
                            PaletteSwatch(c, c == color) { color = c }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(ShapeSmall)
                            .background(Palette.PanelHi)
                            .border(1.dp, Palette.Line, ShapeSmall)
                            .pressable { showPalette = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        FlatIcon(IconKind.DotsH, Palette.TextMid, Modifier.size(16.dp))
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AnimatedVisibility(
                        visible = zoomPct != 100,
                        enter = fadeIn(tween(160)) + scaleIn(tween(200), initialScale = 0.8f),
                        exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.8f),
                    ) {
                        FlatPillButton(
                            text = "适应窗口",
                            onClick = { view.animateFit() },
                            icon = IconKind.Refresh,
                            fontSize = 11,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(ShapeMedium)
                            .background(Palette.Panel.copy(alpha = 0.9f))
                            .border(1.dp, Palette.Line, ShapeMedium)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$zoomPct%",
                            color = Palette.TextHi,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))

        // ---- 底栏：画笔大小 / 工具提示 + 缩放步进 ----
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).background(Palette.Panel).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tool == TOOL_BRUSH || tool == TOOL_ERASER) {
                Text("大小", color = Palette.TextLow, fontSize = 10.5.sp, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BRUSH_SIZES.forEach { s ->
                        SizeChip(s, brushSize == s) { brushSize = s }
                    }
                }
            } else {
                Text(
                    text = toolHint(tool),
                    color = Palette.TextLow,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.width(6.dp))
            ZoomStepButton("−", "缩小") { view.zoomBy(1f / 1.5f) }
            Spacer(Modifier.width(4.dp))
            ZoomStepButton("+", "放大") { view.zoomBy(1.5f) }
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
            onPick = { color = it },
            onDismiss = { showPalette = false },
        )
    }
}

private fun toolHint(tool: Int): String = when (tool) {
    TOOL_MOVE -> "单指拖动 · 双指缩放 · 双击放大"
    TOOL_BUCKET -> "点击填充相邻同色区域"
    TOOL_PICK -> "点击或拖动取色，取色后回到画笔"
    else -> "单指绘制 · 双指缩放"
}

// ===========================================================================
// Small UI pieces
// ===========================================================================

@Composable
private fun ToolButton(tool: Int, current: Int, label: String, onClick: () -> Unit) {
    val active = tool == current
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(ShapeMedium)
            .background(if (active) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (active) Palette.Accent else Palette.Line, ShapeMedium)
            .pressable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        LightToolGlyph(tool, if (active) Palette.Accent else Palette.TextHi, Modifier.size(22.dp))
    }
}

@Composable
private fun PaletteSwatch(color: Int, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(28.dp)
            .height(18.dp)
            .clip(ShapeSmall)
            .background(Color(color))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Palette.Accent else Palette.Line,
                shape = ShapeSmall,
            )
            .pressable(onClick = onClick),
    )
}

@Composable
private fun SizeChip(size: Int, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(ShapeSmall)
            .background(if (selected) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (selected) Palette.Accent else Palette.Line, ShapeSmall)
            .pressable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = size.toString(),
            color = if (selected) Palette.Accent else Palette.TextMid,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun ZoomStepButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(ShapeSmall)
            .background(Palette.PanelHi)
            .border(1.dp, Palette.Line, ShapeSmall)
            .pressable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Palette.TextHi,
            fontSize = 15.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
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

/** 60 色调色板 + 十六进制输入。 */
@Composable
private fun LightPaletteDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var hex by remember { mutableStateOf(hexOf(current)) }
    FlatDialog(onDismiss) {
        DialogTitle("调色板")
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(ShapeSmall)
                    .background(Color(current))
                    .border(1.dp, Palette.LineStrong, ShapeSmall),
            )
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = hex,
                onValueChange = { v ->
                    hex = v
                    parseHexColor(v)?.let(onPick)
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = Palette.TextHi,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(ShapeSmall)
                            .background(Palette.Ink)
                            .border(1.dp, Palette.Line, ShapeSmall)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        inner()
                    }
                },
            )
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            EP_SIDE_EXT60.toList().chunked(6).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    row.forEach { c ->
                        val selected = c == current
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(ShapeSmall)
                                .background(Color(c))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) Palette.Accent else Palette.Line,
                                    shape = ShapeSmall,
                                )
                                .pressable {
                                    onPick(c)
                                    hex = hexOf(c)
                                },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FlatTextButton("关闭", onDismiss, Palette.TextHi, container = Palette.PanelHi)
        }
    }
}

private fun hexOf(c: Int): String =
    if ((c ushr 24) == 0xFF) {
        String.format(Locale.ROOT, "#%06X", c and 0xFFFFFF)
    } else {
        String.format(Locale.ROOT, "#%08X", c)
    }

/** `#RRGGBB` / `#AARRGGBB`（可省略 `#`）；非法输入返回 null。 */
private fun parseHexColor(text: String): Int? {
    val t = text.trim().removePrefix("#")
    if (t.length != 6 && t.length != 8) return null
    if (!t.all { it.isDigit() || (it.lowercaseChar() in 'a'..'f') }) return null
    val v = t.toLongOrNull(16) ?: return null
    return if (t.length == 6) (0xFF000000L or v).toInt() else v.toInt()
}

/** 工具列图标（24×24 网格，与 Icons.kt 同一套线宽 / 圆头风格）。 */
@Composable
private fun LightToolGlyph(tool: Int, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val ox = (size.width - 24f * s) / 2f
        val oy = (size.height - 24f * s) / 2f
        fun pt(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float = 2f) {
            drawLine(tint, pt(x1, y1), pt(x2, y2), strokeWidth = w * s, cap = StrokeCap.Round)
        }
        fun poly(vararg pts: Float, close: Boolean = false, w: Float = 2f) {
            val p = Path()
            var i = 0
            while (i + 1 < pts.size) {
                val o = pt(pts[i], pts[i + 1])
                if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
                i += 2
            }
            if (close) p.close()
            drawPath(p, tint, style = Stroke(width = w * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false, w: Float = 2f) {
            if (fill) drawCircle(tint, r * s, pt(cx, cy))
            else drawCircle(tint, r * s, pt(cx, cy), style = Stroke(width = w * s))
        }
        when (tool) {
            TOOL_MOVE -> {
                line(12f, 3f, 12f, 21f)
                line(3f, 12f, 21f, 12f)
                poly(9f, 6f, 12f, 3f, 15f, 6f)
                poly(9f, 18f, 12f, 21f, 15f, 18f)
                poly(6f, 9f, 3f, 12f, 6f, 15f)
                poly(18f, 9f, 21f, 12f, 18f, 15f)
            }
            TOOL_BRUSH -> {
                poly(4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f, close = true)
                line(14f, 6f, 18f, 10f)
            }
            TOOL_ERASER -> {
                poly(14f, 4f, 20f, 10f, 10f, 20f, 4f, 14f, close = true)
                line(8.5f, 9.5f, 14.5f, 15.5f)
                line(4f, 20f, 20f, 20f)
            }
            TOOL_BUCKET -> {
                poly(5f, 9f, 19f, 9f, 18f, 20f, 6f, 20f, close = true)
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = pt(6.5f, 4f),
                    size = Size(11f * s, 10f * s),
                    style = Stroke(width = 2f * s, cap = StrokeCap.Round),
                )
                circle(20.5f, 15f, 1.6f, fill = true)
            }
            else -> {
                line(4f, 20f, 8.5f, 15.5f)
                poly(8f, 12.5f, 13.5f, 7f, 17f, 10.5f, 11.5f, 16f, close = true)
                circle(18f, 6f, 2.6f, fill = true)
            }
        }
    }
}

// ===========================================================================
// Decode
// ===========================================================================

/** 解码成可变 ARGB_8888 位图；失败返回错误文案。 */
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
        if (max(w, h) > MAX_DIMENSION || pixels > MAX_PIXELS) {
            return "图像过大（$w×$h），轻量编辑最多支持 ${MAX_DIMENSION}px / 4000 万像素"
        }
        val heap = Runtime.getRuntime().maxMemory()
        // 位图 + 一次描边/填充前的整幅备份 + 撤销补丁余量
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

// ===========================================================================
// Canvas view
// ===========================================================================

private class IntStack {
    private var data = IntArray(4096)
    var size = 0
        private set

    fun push(v: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun pop(): Int = data[--size]
}

private class PixelCanvasView(context: android.content.Context) : View(context) {

    var bitmap: Bitmap? = null
        private set
    var tool: Int = TOOL_BRUSH
    var color: Int = 0xFF000000.toInt()
    var brushSize: Int = 1
    var interactionEnabled: Boolean = true

    var onChanged: (() -> Unit)? = null
    var onZoom: ((Int) -> Unit)? = null
    var onColorPicked: ((Int) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null

    /** 每次位图内容变化（落笔 / 填充 / 撤销 / 重做）+1。 */
    var revision: Int = 0
        private set
    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    private val undo = ArrayDeque<Patch>()
    private val redo = ArrayDeque<Patch>()
    private var undoBytes = 0L
    private var redoBytes = 0L
    private val undoBudget: Long = min(MAX_UNDO_BYTES, Runtime.getRuntime().maxMemory() / 8L)

    private var bitmapCanvas: android.graphics.Canvas? = null

    private var scale = 1f
    private var transX = 0f
    private var transY = 0f
    private var fitScale = 0f
    private var minScale = 0.05f
    private var maxScale = 32f
    private var needsFit = true
    private var animator: ValueAnimator? = null

    // ---- gesture state ----
    private var panning = false
    private var multiTouch = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastDist = 0f
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    // ---- stroke state ----
    private var strokeActive = false
    private var strokeBackup: Bitmap? = null
    private var strokeMinX = Int.MAX_VALUE
    private var strokeMinY = Int.MAX_VALUE
    private var strokeMaxX = Int.MIN_VALUE
    private var strokeMaxY = Int.MIN_VALUE
    private var lastImgX = 0
    private var lastImgY = 0
    private var fillMinX = Int.MAX_VALUE
    private var fillMinY = Int.MAX_VALUE
    private var fillMaxX = Int.MIN_VALUE
    private var fillMaxY = Int.MIN_VALUE

    private val maskCache = HashMap<Int, Array<IntArray>>()

    private val blitPaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
    }
    private val drawPaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    private val stampPaint = Paint().apply {
        isAntiAlias = false
        isDither = false
        style = Paint.Style.FILL
    }
    private val erasePaint = Paint().apply {
        isAntiAlias = false
        isDither = false
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val framePaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x40FFFFFF
    }
    private val cursorPaint = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = 0xFFFFFFFF.toInt()
    }
    private val checkerPaint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    private val checkerMatrix = Matrix()
    private val checkerShader: BitmapShader = run {
        val cell = (resources.displayMetrics.density * 5f).roundToInt().coerceAtLeast(4)
        val size = cell * 2
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(tile)
        val p = Paint()
        p.color = 0xFF2B2B2B.toInt()
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.color = 0xFF3A3A3A.toInt()
        c.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), p)
        c.drawRect(cell.toFloat(), cell.toFloat(), size.toFloat(), size.toFloat(), p)
        BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val bmp = bitmap ?: return false
                if (tool != TOOL_MOVE || fitScale <= 0f) return false
                if (scale > fitScale * 1.35f) {
                    animateFit()
                } else {
                    val target = (fitScale * 2.5f).coerceIn(minScale, maxScale)
                    val ratio = target / scale
                    animateTo(target, e.x - (e.x - transX) * ratio, e.y - (e.y - transY) * ratio)
                }
                return bmp.width > 0
            }
        },
    )

    init {
        checkerPaint.shader = checkerShader
        isClickable = true
    }

    // ------------------------------------------------------------------ public

    fun setBitmap(bmp: Bitmap) {
        cancelAnim()
        bitmap = bmp
        bitmapCanvas = android.graphics.Canvas(bmp)
        clearStacks()
        revision = 0
        strokeActive = false
        strokeBackup?.recycle()
        strokeBackup = null
        needsFit = true
        if (width > 0 && height > 0) {
            fitToView(animated = false)
        } else {
            post { fitToView(animated = false) }
        }
        invalidate()
        onChanged?.invoke()
    }

    fun undo() {
        val bmp = bitmap ?: return
        val patch = undo.removeLastOrNull() ?: return
        undoBytes -= patch.bytes
        val current = copyRegion(bmp, patch.x, patch.y, patch.pixels.width, patch.pixels.height)
        if (current != null) {
            redo.addLast(Patch(patch.x, patch.y, current))
            redoBytes += current.byteCount.toLong()
        }
        bitmapCanvas?.drawBitmap(patch.pixels, patch.x.toFloat(), patch.y.toFloat(), blitPaint)
        patch.pixels.recycle()
        revision++
        invalidate()
        onChanged?.invoke()
    }

    fun redo() {
        val bmp = bitmap ?: return
        val patch = redo.removeLastOrNull() ?: return
        redoBytes -= patch.bytes
        val current = copyRegion(bmp, patch.x, patch.y, patch.pixels.width, patch.pixels.height)
        if (current != null) {
            undo.addLast(Patch(patch.x, patch.y, current))
            undoBytes += current.byteCount.toLong()
        }
        bitmapCanvas?.drawBitmap(patch.pixels, patch.x.toFloat(), patch.y.toFloat(), blitPaint)
        patch.pixels.recycle()
        revision++
        invalidate()
        onChanged?.invoke()
    }

    fun animateFit() {
        val bmp = bitmap ?: return
        if (fitScale <= 0f || width <= 0 || height <= 0) return
        animateTo(
            fitScale,
            (width - bmp.width * fitScale) / 2f,
            (height - bmp.height * fitScale) / 2f,
        )
    }

    fun zoomBy(factor: Float) {
        if (bitmap == null || width <= 0 || height <= 0) return
        cancelAnim()
        zoomAround(width / 2f, height / 2f, factor)
        applyTransform()
    }

    fun release() {
        cancelAnim()
        strokeActive = false
        strokeBackup?.recycle()
        strokeBackup = null
    }

    // ------------------------------------------------------------------ view

    override fun onDetachedFromWindow() {
        release()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmap == null || w <= 0 || h <= 0) return
        if (needsFit) fitToView(animated = false) else applyTransform()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        // Compose 的互操作绘制走 AndroidViewsHandler.drawView → holder.draw(canvas)，
        // 画布直接就是 AndroidComposeView 的整屏画布，这条路径不做 clipChildren 裁剪
        // （AndroidViewsHandler / DrawChildContainer 都 setClipChildren(false)）。
        // 原来这里 drawColor(STAGE_COLOR) 会铺满整个窗口，把同一帧里先画好的顶栏
        // （以及状态栏留白）全部盖掉——顶栏节点仍在、也能点，只是像素被覆盖。
        // 与 CodeEditorView 同样显式裁到自身边界；外层 AndroidView 也加了 clipToBounds 双保险。
        val saved = canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        drawStage(canvas)
        canvas.restoreToCount(saved)
    }

    private fun drawStage(canvas: android.graphics.Canvas) {
        canvas.drawColor(STAGE_COLOR)
        val bmp = bitmap ?: return
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        if (dw <= 0f || dh <= 0f) return
        checkerMatrix.reset()
        checkerMatrix.postTranslate(transX, transY)
        checkerShader.setLocalMatrix(checkerMatrix)
        canvas.save()
        canvas.clipRect(transX, transY, transX + dw, transY + dh)
        canvas.drawPaint(checkerPaint)
        canvas.restore()
        canvas.save()
        canvas.translate(transX, transY)
        canvas.scale(scale, scale)
        canvas.drawBitmap(bmp, 0f, 0f, drawPaint)
        canvas.restore()
        canvas.drawRect(transX - 0.5f, transY - 0.5f, transX + dw + 0.5f, transY + dh + 0.5f, framePaint)
        if (strokeActive && (tool == TOOL_BRUSH || tool == TOOL_ERASER)) {
            val s = brushSize * scale
            val cx = transX + (lastImgX + 0.5f) * scale
            val cy = transY + (lastImgY + 0.5f) * scale
            canvas.drawRect(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f, cursorPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = bitmap ?: return false
        if (!interactionEnabled) return true
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelAnim()
                parent?.requestDisallowInterceptTouchEvent(true)
                panning = false
                multiTouch = false
                lastX = event.x
                lastY = event.y
                when (tool) {
                    TOOL_MOVE -> panning = true
                    TOOL_BRUSH, TOOL_ERASER -> beginStroke(bmp, event.x, event.y)
                    TOOL_PICK -> pickAt(bmp, event.x, event.y)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    if (strokeActive) cancelStroke(bmp)
                    panning = false
                    multiTouch = true
                    lastDist = spacing(event)
                    lastFocusX = focusX(event)
                    lastFocusY = focusY(event)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val dist = spacing(event)
                    val fx = focusX(event)
                    val fy = focusY(event)
                    if (lastDist > 0f && dist > 0f) {
                        zoomAround(fx, fy, dist / lastDist)
                        transX += fx - lastFocusX
                        transY += fy - lastFocusY
                        applyTransform()
                    }
                    lastDist = dist
                    lastFocusX = fx
                    lastFocusY = fy
                } else if (!multiTouch) {
                    when {
                        panning -> {
                            transX += event.x - lastX
                            transY += event.y - lastY
                            applyTransform()
                        }
                        strokeActive -> drawTo(bmp, event.x, event.y)
                        tool == TOOL_PICK -> pickAt(bmp, event.x, event.y)
                    }
                    lastX = event.x
                    lastY = event.y
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                lastDist = 0f
                multiTouch = true
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (strokeActive) {
                    endStroke(bmp)
                } else if (!multiTouch && tool == TOOL_BUCKET) {
                    bucketAt(bmp, event.x, event.y)
                }
                panning = false
                multiTouch = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (strokeActive) cancelStroke(bmp)
                panning = false
                multiTouch = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    // ------------------------------------------------------------------ transform

    private fun cancelAnim() {
        animator?.cancel()
        animator = null
    }

    private fun fitToView(animated: Boolean) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        cancelAnim()
        fitScale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height).coerceAtLeast(0.01f)
        minScale = (fitScale * 0.25f).coerceAtLeast(0.01f)
        maxScale = max(fitScale * 32f, 32f).coerceAtMost(512f).coerceAtLeast(fitScale)
        needsFit = false
        val tx = (width - bmp.width * fitScale) / 2f
        val ty = (height - bmp.height * fitScale) / 2f
        if (animated) {
            animateTo(fitScale, tx, ty)
        } else {
            scale = fitScale
            transX = tx
            transY = ty
            applyTransform()
        }
    }

    private fun animateTo(targetScale: Float, targetX: Float, targetY: Float) {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val endScale = targetScale.coerceIn(minScale, maxScale)
        val dw = bmp.width * endScale
        val dh = bmp.height * endScale
        val endX = if (dw <= width) (width - dw) / 2f else targetX.coerceIn(width - dw, 0f)
        val endY = if (dh <= height) (height - dh) / 2f else targetY.coerceIn(height - dh, 0f)
        val startScale = scale
        val startX = transX
        val startY = transY
        cancelAnim()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                scale = startScale + (endScale - startScale) * t
                transX = startX + (endX - startX) * t
                transY = startY + (endY - startY) * t
                applyTransform()
            }
            start()
        }
    }

    private fun zoomAround(fx: Float, fy: Float, factor: Float) {
        if (scale <= 0f || factor <= 0f) return
        val newScale = (scale * factor).coerceIn(minScale, maxScale)
        val ratio = newScale / scale
        transX = fx - (fx - transX) * ratio
        transY = fy - (fy - transY) * ratio
        scale = newScale
    }

    private fun applyTransform() {
        val bmp = bitmap ?: return
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        transX = if (dw <= width) (width - dw) / 2f else transX.coerceIn(width - dw, 0f)
        transY = if (dh <= height) (height - dh) / 2f else transY.coerceIn(height - dh, 0f)
        invalidate()
        val pct = if (fitScale > 0f) ((scale / fitScale) * 100f).roundToInt() else 100
        onZoom?.invoke(pct)
    }

    private fun spacing(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun focusX(event: MotionEvent): Float =
        if (event.pointerCount < 2) event.x else (event.getX(0) + event.getX(1)) / 2f

    private fun focusY(event: MotionEvent): Float =
        if (event.pointerCount < 2) event.y else (event.getY(0) + event.getY(1)) / 2f

    private fun toImageX(sx: Float): Int = kotlin.math.floor((sx - transX) / scale).toInt()

    private fun toImageY(sy: Float): Int = kotlin.math.floor((sy - transY) / scale).toInt()

    // ------------------------------------------------------------------ strokes

    private fun beginStroke(bmp: Bitmap, sx: Float, sy: Float) {
        val backup = try {
            bmp.copy(Bitmap.Config.ARGB_8888, false)
        } catch (t: Throwable) {
            null
        }
        if (backup == null) {
            onMessage?.invoke("内存不足，无法开始绘制")
            return
        }
        strokeBackup = backup
        strokeActive = true
        strokeMinX = Int.MAX_VALUE
        strokeMinY = Int.MAX_VALUE
        strokeMaxX = Int.MIN_VALUE
        strokeMaxY = Int.MIN_VALUE
        val ix = toImageX(sx)
        val iy = toImageY(sy)
        lastImgX = ix
        lastImgY = iy
        stampAt(bmp, ix, iy)
        invalidate()
    }

    private fun drawTo(bmp: Bitmap, sx: Float, sy: Float) {
        val ix = toImageX(sx)
        val iy = toImageY(sy)
        if (ix == lastImgX && iy == lastImgY) return
        strokeLine(bmp, lastImgX, lastImgY, ix, iy)
        lastImgX = ix
        lastImgY = iy
        invalidate()
    }

    private fun endStroke(bmp: Bitmap) {
        val backup = strokeBackup
        strokeActive = false
        strokeBackup = null
        if (backup == null) return
        if (strokeMaxX < strokeMinX || strokeMaxY < strokeMinY) {
            backup.recycle()
            onChanged?.invoke()
            return
        }
        val w = strokeMaxX - strokeMinX + 1
        val h = strokeMaxY - strokeMinY + 1
        val patch = copyRegion(backup, strokeMinX, strokeMinY, w, h)
        backup.recycle()
        if (patch == null) {
            onMessage?.invoke("内存不足，无法记录撤销")
            return
        }
        pushUndo(Patch(strokeMinX, strokeMinY, patch))
        revision++
        invalidate()
        onChanged?.invoke()
    }

    private fun cancelStroke(bmp: Bitmap) {
        val backup = strokeBackup
        strokeActive = false
        strokeBackup = null
        if (backup != null) {
            bitmapCanvas?.drawBitmap(backup, 0f, 0f, blitPaint)
            backup.recycle()
        }
        invalidate()
    }

    private fun strokeLine(bmp: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int) {
        var cx = x0
        var cy = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            stampAt(bmp, cx, cy)
            if (cx == x1 && cy == y1) break
            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                cx += sx
            }
            if (e2 <= dx) {
                err += dx
                cy += sy
            }
        }
    }

    private fun stampAt(bmp: Bitmap, x: Int, y: Int) {
        val mask = maskFor(brushSize)
        val paint = if (tool == TOOL_ERASER) erasePaint else stampPaint.apply { color = this@PixelCanvasView.color }
        val canvas = bitmapCanvas ?: return
        for (span in mask) {
            val py = y + span[0]
            if (py < 0 || py >= bmp.height) continue
            val x0 = (x + span[1]).coerceAtLeast(0)
            val x1 = (x + span[2]).coerceAtMost(bmp.width - 1)
            if (x0 > x1) continue
            canvas.drawRect(x0.toFloat(), py.toFloat(), (x1 + 1).toFloat(), (py + 1).toFloat(), paint)
            if (x0 < strokeMinX) strokeMinX = x0
            if (x1 > strokeMaxX) strokeMaxX = x1
            if (py < strokeMinY) strokeMinY = py
            if (py > strokeMaxY) strokeMaxY = py
        }
    }

    /** 硬边圆形笔刷的行跨度 `[dy, xStart, xEnd]`（含端点），按大小缓存。 */
    private fun maskFor(size: Int): Array<IntArray> {
        maskCache[size]?.let { return it }
        val r = size / 2f
        val center = if (size % 2 == 1) 0.5f else 0f
        val from = -(size / 2)
        val to = if (size % 2 == 1) size / 2 else size / 2 - 1
        val rows = ArrayList<IntArray>(to - from + 1)
        for (py in from..to) {
            val dy = py + 0.5f - center
            var first = Int.MIN_VALUE
            var last = Int.MIN_VALUE
            for (px in from..to) {
                val dx = px + 0.5f - center
                if (dx * dx + dy * dy <= r * r + 0.001f) {
                    if (first == Int.MIN_VALUE) first = px
                    last = px
                }
            }
            if (first != Int.MIN_VALUE) rows.add(intArrayOf(py, first, last))
        }
        val mask = rows.toTypedArray()
        maskCache[size] = mask
        return mask
    }

    // ------------------------------------------------------------------ bucket / pick

    private fun bucketAt(bmp: Bitmap, sx: Float, sy: Float) {
        val ix = toImageX(sx)
        val iy = toImageY(sy)
        if (ix < 0 || iy < 0 || ix >= bmp.width || iy >= bmp.height) return
        val backup = try {
            bmp.copy(Bitmap.Config.ARGB_8888, false)
        } catch (t: Throwable) {
            null
        }
        if (backup == null) {
            onMessage?.invoke("内存不足，无法填充")
            return
        }
        fillMinX = Int.MAX_VALUE
        fillMinY = Int.MAX_VALUE
        fillMaxX = Int.MIN_VALUE
        fillMaxY = Int.MIN_VALUE
        val filled = floodFill(bmp, ix, iy, color)
        if (filled < 0) {
            bitmapCanvas?.drawBitmap(backup, 0f, 0f, blitPaint)
            backup.recycle()
            invalidate()
            onMessage?.invoke("填充区域过大，已取消")
            return
        }
        if (filled == 0 || fillMaxX < fillMinX || fillMaxY < fillMinY) {
            backup.recycle()
            return
        }
        val w = fillMaxX - fillMinX + 1
        val h = fillMaxY - fillMinY + 1
        val patch = copyRegion(backup, fillMinX, fillMinY, w, h)
        backup.recycle()
        if (patch == null) {
            onMessage?.invoke("内存不足，无法记录撤销")
            return
        }
        pushUndo(Patch(fillMinX, fillMinY, patch))
        revision++
        invalidate()
        onChanged?.invoke()
    }

    /** 扫描线洪泛填充（精确 ARGB 匹配）。返回填充像素数，-1 表示超出预算被放弃。 */
    private fun floodFill(bmp: Bitmap, sx: Int, sy: Int, newColor: Int): Int {
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        val row2 = IntArray(w)
        bmp.getPixels(row, 0, w, 0, sy, w, 1)
        val target = row[sx]
        if (target == newColor) return 0
        val stack = IntStack()
        stack.push(sy * w + sx)
        var count = 0
        while (stack.size > 0) {
            val p = stack.pop()
            val x = p % w
            val y = p / w
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            if (row[x] != target) continue
            var lx = x
            while (lx > 0 && row[lx - 1] == target) lx--
            var rx = x
            while (rx < w - 1 && row[rx + 1] == target) rx++
            for (i in lx..rx) row[i] = newColor
            bmp.setPixels(row, 0, w, 0, y, w, 1)
            count += rx - lx + 1
            if (count > MAX_FILL_PIXELS) return -1
            if (lx < fillMinX) fillMinX = lx
            if (rx > fillMaxX) fillMaxX = rx
            if (y < fillMinY) fillMinY = y
            if (y > fillMaxY) fillMaxY = y
            for (k in 0..1) {
                val ny = if (k == 0) y - 1 else y + 1
                if (ny < 0 || ny >= h) continue
                bmp.getPixels(row2, 0, w, 0, ny, w, 1)
                var i = lx
                while (i <= rx) {
                    if (row2[i] == target) {
                        val start = i
                        while (i <= rx && row2[i] == target) i++
                        stack.push(ny * w + start)
                    } else {
                        i++
                    }
                }
            }
        }
        return count
    }

    private fun pickAt(bmp: Bitmap, sx: Float, sy: Float) {
        val ix = toImageX(sx)
        val iy = toImageY(sy)
        if (ix < 0 || iy < 0 || ix >= bmp.width || iy >= bmp.height) return
        onColorPicked?.invoke(bmp.getPixel(ix, iy))
    }

    // ------------------------------------------------------------------ undo

    private fun pushUndo(patch: Patch) {
        while (redo.isNotEmpty()) {
            val old = redo.removeLast()
            redoBytes -= old.bytes
            old.pixels.recycle()
        }
        undo.addLast(patch)
        undoBytes += patch.bytes
        while (undo.size > MAX_UNDO_ENTRIES || (undoBytes > undoBudget && undo.size > 1)) {
            val old = undo.removeFirst()
            undoBytes -= old.bytes
            old.pixels.recycle()
        }
    }

    private fun clearStacks() {
        while (undo.isNotEmpty()) undo.removeLast().pixels.recycle()
        while (redo.isNotEmpty()) redo.removeLast().pixels.recycle()
        undoBytes = 0
        redoBytes = 0
    }

    /** 精确拷贝一块区域（SRC 混合，不做插值 / 预乘换算）。 */
    private fun copyRegion(src: Bitmap, x: Int, y: Int, w: Int, h: Int): Bitmap? = try {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawBitmap(src, Rect(x, y, x + w, y + h), RectF(0f, 0f, w.toFloat(), h.toFloat()), blitPaint)
        out
    } catch (t: Throwable) {
        null
    }
}
