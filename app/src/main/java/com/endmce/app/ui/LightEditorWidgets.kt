package com.endmce.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

// ===========================================================================
// Light pixel editor — floating panels, sliders, glyphs.
//
// Same structure as the endpix pixel editor (pen / eraser / bucket / shape /
// selection / more-tools submenus, square button grids, compact sliders), but
// drawn with endmce's flat grey-white palette and the shared soft bottom
// shadow.
// ===========================================================================

/** Glyph ids for [LightGlyph] (24×24 grid, same line weight as Icons.kt). */
internal const val LG_BRUSH = 0
internal const val LG_ERASER = 1
internal const val LG_BUCKET = 2
internal const val LG_SHAPE = 3
internal const val LG_SELECT = 4
internal const val LG_MORE = 5
internal const val LG_MOVE = 6
internal const val LG_ZOOM_IN = 7
internal const val LG_ZOOM_OUT = 8
internal const val LG_UNDO = 9
internal const val LG_REDO = 10
internal const val LG_FIT = 11
internal const val LG_FLIP_H = 12
internal const val LG_FLIP_V = 13
internal const val LG_RESIZE = 14
internal const val LG_GRID = 15
internal const val LG_CHECKER = 16
internal const val LG_GRAY = 17
internal const val LG_PICK = 18
internal const val LG_HSV = 19
internal const val LG_LINE = 20
internal const val LG_RECT = 21
internal const val LG_OVAL = 22
internal const val LG_SELECT_ALL = 23
internal const val LG_CLEAR_SEL = 24
internal const val LG_COPY = 25
internal const val LG_CUT = 26
internal const val LG_PASTE = 27
internal const val LG_DELETE = 28
internal const val LG_CROP = 29
internal const val LG_FILL = 30
internal const val LG_ERASE_MODE = 31
internal const val LG_PERFECT = 32
internal const val LG_BUILDUP = 33
internal const val LG_CHECK = 34

/** endpix default palette, first 32 slots (the scrollable side column). */
internal val EP_SIDE_EXT32: IntArray = intArrayOf(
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

/** 60 colours for the long-press palette dialog. */
internal val EP_SIDE_EXT60: IntArray = EP_SIDE_EXT32 + intArrayOf(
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

internal fun lightHexOf(c: Int): String =
    if ((c ushr 24) == 0xFF) {
        String.format(Locale.ROOT, "#%06X", c and 0xFFFFFF)
    } else {
        String.format(Locale.ROOT, "#%08X", c)
    }

/** `#RRGGBB` / `#AARRGGBB` (the `#` may be omitted); null when invalid. */
internal fun lightParseHex(text: String): Int? {
    val t = text.trim().removePrefix("#")
    if (t.length != 6 && t.length != 8) return null
    if (!t.all { it.isDigit() || (it.lowercaseChar() in 'a'..'f') }) return null
    val v = t.toLongOrNull(16) ?: return null
    return if (t.length == 6) (0xFF000000L or v).toInt() else v.toInt()
}

// ---------------------------------------------------------------------------
// Glyphs
// ---------------------------------------------------------------------------

/** Flat line glyph on a 24×24 grid (same weight / caps as Icons.kt). */
@Composable
internal fun LightGlyph(kind: Int, tint: Color, modifier: Modifier = Modifier) {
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
        fun rect(l: Float, t: Float, r: Float, b: Float, fill: Boolean = false, w: Float = 2f) {
            val tl = pt(l, t)
            val sz = Size((r - l) * s, (b - t) * s)
            if (fill) drawRect(tint, tl, sz)
            else drawRect(tint, tl, sz, style = Stroke(width = w * s))
        }
        when (kind) {
            LG_BRUSH -> {
                poly(4f, 20f, 5f, 15f, 16f, 4f, 20f, 8f, 9f, 19f, close = true)
                line(14f, 6f, 18f, 10f)
            }
            LG_ERASER -> {
                poly(14f, 4f, 20f, 10f, 10f, 20f, 4f, 14f, close = true)
                line(8.5f, 9.5f, 14.5f, 15.5f)
                line(4f, 20f, 20f, 20f)
            }
            LG_BUCKET -> {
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
            LG_SHAPE -> {
                rect(4f, 4f, 13f, 13f)
                circle(15.5f, 15.5f, 5f)
            }
            LG_SELECT -> {
                rect(4f, 4f, 20f, 20f, w = 2f)
                line(4f, 9f, 8f, 9f, w = 1.4f)
                line(12f, 4f, 12f, 8f, w = 1.4f)
            }
            LG_MORE -> {
                rect(4f, 4f, 11f, 11f)
                rect(13f, 4f, 20f, 11f)
                rect(4f, 13f, 11f, 20f)
                rect(13f, 13f, 20f, 20f)
            }
            LG_MOVE -> {
                line(12f, 3f, 12f, 21f)
                line(3f, 12f, 21f, 12f)
                poly(9f, 6f, 12f, 3f, 15f, 6f)
                poly(9f, 18f, 12f, 21f, 15f, 18f)
                poly(6f, 9f, 3f, 12f, 6f, 15f)
                poly(18f, 9f, 21f, 12f, 18f, 15f)
            }
            LG_ZOOM_IN -> {
                circle(11f, 11f, 6.5f)
                line(16f, 16f, 20f, 20f)
                line(8f, 11f, 14f, 11f)
                line(11f, 8f, 11f, 14f)
            }
            LG_ZOOM_OUT -> {
                circle(11f, 11f, 6.5f)
                line(16f, 16f, 20f, 20f)
                line(8f, 11f, 14f, 11f)
            }
            LG_UNDO -> {
                poly(9f, 6f, 5f, 10f, 9f, 14f)
                line(5f, 10f, 15f, 10f)
                circle(15f, 14f, 5f)
            }
            LG_REDO -> {
                poly(15f, 6f, 19f, 10f, 15f, 14f)
                line(19f, 10f, 9f, 10f)
                circle(9f, 14f, 5f)
            }
            LG_FIT -> {
                poly(4f, 9f, 4f, 4f, 9f, 4f)
                poly(15f, 4f, 20f, 4f, 20f, 9f)
                poly(20f, 15f, 20f, 20f, 15f, 20f)
                poly(9f, 20f, 4f, 20f, 4f, 15f)
            }
            LG_FLIP_H -> {
                line(12f, 3f, 12f, 21f, w = 1.4f)
                poly(9f, 7f, 4f, 12f, 9f, 17f, close = true)
                poly(15f, 7f, 20f, 12f, 15f, 17f, close = true)
            }
            LG_FLIP_V -> {
                line(3f, 12f, 21f, 12f, w = 1.4f)
                poly(7f, 9f, 12f, 4f, 17f, 9f, close = true)
                poly(7f, 15f, 12f, 20f, 17f, 15f, close = true)
            }
            LG_RESIZE -> {
                rect(4f, 4f, 14f, 14f, w = 1.6f)
                rect(10f, 10f, 20f, 20f)
            }
            LG_GRID -> {
                rect(4f, 4f, 20f, 20f, w = 1.8f)
                line(9.3f, 4f, 9.3f, 20f, w = 1.2f)
                line(14.6f, 4f, 14.6f, 20f, w = 1.2f)
                line(4f, 9.3f, 20f, 9.3f, w = 1.2f)
                line(4f, 14.6f, 20f, 14.6f, w = 1.2f)
            }
            LG_CHECKER -> {
                rect(4f, 4f, 20f, 20f, w = 1.8f)
                rect(4f, 4f, 12f, 12f, fill = true)
                rect(12f, 12f, 20f, 20f, fill = true)
            }
            LG_GRAY -> {
                circle(12f, 12f, 8f)
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = pt(4f, 4f),
                    size = Size(16f * s, 16f * s),
                )
            }
            LG_PICK -> {
                line(4f, 20f, 8.5f, 15.5f)
                poly(8f, 12.5f, 13.5f, 7f, 17f, 10.5f, 11.5f, 16f, close = true)
                circle(18f, 6f, 2.6f, fill = true)
            }
            LG_HSV -> {
                circle(12f, 12f, 8f)
                line(12f, 4f, 12f, 20f, w = 1.4f)
                line(4f, 12f, 20f, 12f, w = 1.4f)
                circle(12f, 12f, 2.2f, fill = true)
            }
            LG_LINE -> {
                line(5f, 19f, 19f, 5f)
                circle(5f, 19f, 1.8f, fill = true)
                circle(19f, 5f, 1.8f, fill = true)
            }
            LG_RECT -> rect(4f, 6f, 20f, 18f)
            LG_OVAL -> drawOval(
                color = tint,
                topLeft = pt(4f, 6f),
                size = Size(16f * s, 12f * s),
                style = Stroke(width = 2f * s),
            )
            LG_SELECT_ALL -> {
                rect(4f, 4f, 20f, 20f, w = 1.8f)
                rect(8f, 8f, 16f, 16f, fill = true)
            }
            LG_CLEAR_SEL -> {
                rect(4f, 4f, 20f, 20f, w = 1.8f)
                line(9f, 9f, 15f, 15f)
                line(15f, 9f, 9f, 15f)
            }
            LG_COPY -> {
                rect(4f, 4f, 15f, 15f, w = 1.8f)
                rect(9f, 9f, 20f, 20f)
            }
            LG_CUT -> {
                circle(7f, 18f, 2.6f)
                circle(17f, 18f, 2.6f)
                line(7f, 15.4f, 15f, 5f)
                line(17f, 15.4f, 9f, 5f)
            }
            LG_PASTE -> {
                rect(6f, 5f, 18f, 20f)
                rect(9f, 3f, 15f, 6f, fill = true)
                line(9f, 11f, 15f, 11f, w = 1.6f)
                line(9f, 15f, 15f, 15f, w = 1.6f)
            }
            LG_DELETE -> {
                rect(6f, 7f, 18f, 20f)
                line(4f, 7f, 20f, 7f)
                line(10f, 4f, 14f, 4f)
                line(10f, 11f, 10f, 17f, w = 1.6f)
                line(14f, 11f, 14f, 17f, w = 1.6f)
            }
            LG_CROP -> {
                line(7f, 3f, 7f, 17f)
                line(3f, 7f, 17f, 7f)
                line(17f, 7f, 17f, 21f)
                line(7f, 17f, 21f, 17f)
            }
            LG_FILL -> {
                poly(5f, 9f, 19f, 9f, 18f, 20f, 6f, 20f, close = true)
                rect(8f, 12f, 16f, 17f, fill = true)
            }
            LG_ERASE_MODE -> {
                poly(5f, 9f, 19f, 9f, 18f, 20f, 6f, 20f, close = true)
                line(9f, 12f, 15f, 18f)
                line(15f, 12f, 9f, 18f)
            }
            LG_PERFECT -> {
                line(4f, 20f, 4f, 12f)
                line(4f, 12f, 20f, 12f)
                line(20f, 12f, 20f, 4f)
                circle(4f, 20f, 1.8f, fill = true)
            }
            LG_BUILDUP -> {
                rect(4f, 10f, 14f, 20f, w = 1.8f)
                rect(10f, 4f, 20f, 14f, w = 1.8f)
            }
            else -> {
                poly(5f, 12f, 10f, 17f, 19f, 7f)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Panel shell + shared controls
// ---------------------------------------------------------------------------

/** Floating submenu shell: soft bottom shadow, rounded, titled, scrollable. */
@Composable
internal fun LightSubmenuPanel(
    title: String,
    width: Dp = 208.dp,
    maxHeight: Dp = 380.dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.padding(SoftShadowRoom)) {
        Column(
            modifier = Modifier
                .width(width)
                .heightIn(max = maxHeight)
                .softBottomShadow(ShapeMedium, elevation = 14.dp, strong = true)
                .clip(ShapeMedium)
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(10.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = title,
                color = Palette.TextHi,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

/** Compact slider: label, draggable track, value text. */
@Composable
internal fun LightSubSlider(
    label: String,
    value: Float,
    valueText: String,
    onChange: (Float) -> Unit,
    track: DrawScope.() -> Unit,
) {
    val latest = rememberUpdatedState(onChange)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(26.dp),
    ) {
        Text(label, color = Palette.TextLow, fontSize = 10.sp, modifier = Modifier.width(30.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        latest.value((down.position.x / w).coerceIn(0f, 1f))
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.pressed } ?: break
                            ch.consume()
                            latest.value((ch.position.x / w).coerceIn(0f, 1f))
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.fillMaxWidth().height(14.dp).clip(ShapeSmall)) {
                Canvas(Modifier.fillMaxSize()) {
                    track()
                    val px = value.coerceIn(0f, 1f) * size.width
                    val hw = 3.5.dp.toPx()
                    val bx = (px - hw / 2f).coerceIn(0f, (size.width - hw).coerceAtLeast(0f))
                    val out = 1.2.dp.toPx()
                    drawRoundRect(
                        color = Palette.Ink.copy(alpha = 0.88f),
                        topLeft = Offset(bx - out, 0f),
                        size = Size(hw + out * 2f, size.height),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(bx, out),
                        size = Size(hw, (size.height - out * 2f).coerceAtLeast(1f)),
                        cornerRadius = CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx()),
                    )
                }
            }
        }
        Text(
            text = valueText,
            color = Palette.Accent,
            fontSize = 10.sp,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(40.dp),
        )
    }
}

internal class LightMenuBtn(
    val id: Int,
    val glyph: Int,
    val label: String,
    val selected: Boolean = false,
    val dim: Boolean = false,
)

/** Square icon+label button used by every submenu grid. */
@Composable
internal fun LightSquareBtn(
    btn: LightMenuBtn,
    modifier: Modifier = Modifier,
    onClick: (Int) -> Unit,
) {
    val tint = when {
        btn.dim -> Palette.TextLow
        btn.selected -> Palette.Accent
        else -> Palette.TextHi
    }
    Column(
        modifier = modifier
            .width(58.dp)
            .height(44.dp)
            .softBottomShadow(ShapeSmall, elevation = 5.dp)
            .clip(ShapeSmall)
            .background(if (btn.selected) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (btn.selected) Palette.Accent else Palette.Line, ShapeSmall)
            .pressable(enabled = !btn.dim) { onClick(btn.id) }
            .semantics { contentDescription = btn.label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LightGlyph(btn.glyph, tint, Modifier.size(18.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            text = btn.label,
            color = tint,
            fontSize = 8.5.sp,
            lineHeight = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Two-column square grid (endpix "更多工具" layout); 8dp 行距避免上一行底部阴影被下一行裁掉。 */
@Composable
internal fun LightSquareGrid(
    items: List<LightMenuBtn>,
    onClick: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { LightSquareBtn(it, onClick = onClick) }
                if (row.size == 1) Spacer(Modifier.width(58.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Submenus
// ---------------------------------------------------------------------------

/** Pen / eraser submenu (endpix PenSubmenu). */
@Composable
internal fun LightPenSubmenu(
    isPen: Boolean,
    color: Int,
    px: Int,
    maxPx: Int,
    alpha: Int,
    onPx: (Int) -> Unit,
    onMaxPx: (Int) -> Unit,
    onAlpha: (Int) -> Unit,
    perfectLine: Boolean,
    onPerfectLine: (Boolean) -> Unit,
    buildup: Boolean,
    onBuildup: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LightSubmenuPanel(if (isPen) "画笔" else "橡皮", modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (isPen) "当前色" else "擦除为透明",
                color = Palette.TextLow,
                fontSize = 10.sp,
                modifier = Modifier.weight(1f),
            )
            // 10px ↔ 60px 档位切换
            Box(
                modifier = Modifier
                    .height(22.dp)
                    .softBottomShadow(ShapeSmall, elevation = 4.dp)
                    .clip(ShapeSmall)
                    .background(Palette.PanelHi)
                    .border(1.dp, Palette.Line, ShapeSmall)
                    .pressable {
                        val next = if (maxPx >= 60) 10 else 60
                        onMaxPx(next)
                        onPx(next)
                    }
                    .padding(horizontal = 8.dp)
                    .semantics { contentDescription = "笔刷档位切换" },
                contentAlignment = Alignment.Center,
            ) {
                Text("${maxPx}px", color = Palette.Accent, fontSize = 10.sp, maxLines = 1)
            }
            if (isPen) {
                Spacer(Modifier.width(6.dp))
                LightCheckerSwatch(color, selected = false, size = 20.dp, round = true)
            }
        }
        Spacer(Modifier.height(6.dp))
        val denom = (maxPx - 1).coerceAtLeast(1).toFloat()
        LightSubSlider(
            label = "像素",
            value = ((px - 1f) / denom).coerceIn(0f, 1f),
            valueText = "${px}px",
            onChange = { f -> onPx((1f + f * denom).roundToInt().coerceIn(1, maxPx)) },
        ) {
            drawRect(Color(0xFF30363D))
            drawRect(Brush.horizontalGradient(listOf(Palette.PanelHi, Palette.Accent)))
        }
        if (isPen) {
            LightSubSlider(
                label = "透明",
                value = (alpha / 255f).coerceIn(0f, 1f),
                valueText = "${(alpha * 100f / 255f).roundToInt()}%",
                onChange = { f -> onAlpha((f * 255f).roundToInt().coerceIn(0, 255)) },
            ) {
                val cell = 6.dp.toPx()
                drawRect(Color.White)
                val cols = (size.width / cell).toInt() + 1
                val rows = (size.height / cell).toInt() + 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        if (((r + c) and 1) == 0) {
                            drawRect(Color(0xFFCCCCCC), Offset(c * cell, r * cell), Size(cell, cell))
                        }
                    }
                }
                drawRect(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color((color and 0xFFFFFF) or (255 shl 24))),
                    ),
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                LightSquareBtn(
                    LightMenuBtn(0, LG_PERFECT, "完美线条", selected = perfectLine),
                ) { onPerfectLine(!perfectLine) }
                LightSquareBtn(
                    LightMenuBtn(1, LG_BUILDUP, "叠色", selected = buildup),
                ) { onBuildup(!buildup) }
            }
        }
    }
}

/** Bucket submenu: fill / remove pixels. */
@Composable
internal fun LightBucketSubmenu(
    erase: Boolean,
    onErase: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LightSubmenuPanel("油漆桶", modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LightSquareBtn(LightMenuBtn(0, LG_FILL, "填充", selected = !erase)) { onErase(false) }
            LightSquareBtn(LightMenuBtn(1, LG_ERASE_MODE, "移除像素", selected = erase)) { onErase(true) }
        }
    }
}

/** Shape submenu: line / rect / oval + fill + line width. */
@Composable
internal fun LightShapeSubmenu(
    type: Int,
    filled: Boolean,
    linePx: Int,
    onType: (Int) -> Unit,
    onFilled: (Boolean) -> Unit,
    onLinePx: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LightSubmenuPanel("图形", width = 180.dp, modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LightSquareBtn(LightMenuBtn(LS_LINE, LG_LINE, "直线", selected = type == LS_LINE)) { onType(LS_LINE) }
            LightSquareBtn(LightMenuBtn(LS_RECT, LG_RECT, "矩形", selected = type == LS_RECT)) { onType(LS_RECT) }
            LightSquareBtn(LightMenuBtn(LS_OVAL, LG_OVAL, "椭圆", selected = type == LS_OVAL)) { onType(LS_OVAL) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LightSquareBtn(LightMenuBtn(0, LG_FILL, "填充", selected = filled)) { onFilled(!filled) }
        }
        Spacer(Modifier.height(4.dp))
        LightSubSlider(
            label = "线宽",
            value = ((linePx - 1f) / 15f).coerceIn(0f, 1f),
            valueText = "${linePx}px",
            onChange = { f -> onLinePx((1f + f * 15f).roundToInt().coerceIn(1, 16)) },
        ) {
            drawRect(Color(0xFF30363D))
            drawRect(Brush.horizontalGradient(listOf(Palette.PanelHi, Palette.Accent)))
        }
    }
}

/** Selection submenu: rect select + clipboard / crop operations. */
@Composable
internal fun LightSelectSubmenu(
    hasSelection: Boolean,
    hasClipboard: Boolean,
    hasFloat: Boolean,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onPaste: () -> Unit,
    onDelete: () -> Unit,
    onCrop: () -> Unit,
    onCommitFloat: () -> Unit,
    onCancelFloat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LightSubmenuPanel("框选", width = 180.dp, modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LightSquareBtn(LightMenuBtn(0, LG_SELECT, "方框选择", selected = true)) { }
        }
        Spacer(Modifier.height(6.dp))
        LightSquareGrid(
            listOf(
                LightMenuBtn(1, LG_SELECT_ALL, "全选"),
                LightMenuBtn(2, LG_CLEAR_SEL, "取消选区", dim = !hasSelection && !hasFloat),
                LightMenuBtn(3, LG_COPY, "复制", dim = !hasSelection || hasFloat),
                LightMenuBtn(4, LG_CUT, "剪切", dim = !hasSelection || hasFloat),
                LightMenuBtn(5, LG_PASTE, "粘贴", dim = !hasClipboard),
                LightMenuBtn(6, LG_DELETE, "删除", dim = !hasSelection || hasFloat),
                LightMenuBtn(7, LG_CROP, "裁剪到选区", dim = !hasSelection || hasFloat),
            ),
        ) { id ->
            when (id) {
                1 -> onSelectAll()
                2 -> onClear()
                3 -> onCopy()
                4 -> onCut()
                5 -> onPaste()
                6 -> onDelete()
                else -> onCrop()
            }
        }
        if (hasFloat) {
            Spacer(Modifier.height(6.dp))
            Text("浮动像素：拖动定位", color = Palette.TextLow, fontSize = 9.5.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                LightSquareBtn(LightMenuBtn(8, LG_CHECK, "确认", selected = true)) { onCommitFloat() }
                LightSquareBtn(LightMenuBtn(9, LG_CLEAR_SEL, "取消")) { onCancelFloat() }
            }
        }
    }
}

/**
 * Small tappable colour swatch used by the backdrop / grid style rows.
 * 点击层必须在阴影之后（内部），否则 pressable 的 graphicsLayer 会把阴影裁成按钮边界。
 */
@Composable
private fun LightStyleSwatch(
    color: Int,
    description: String,
    onClick: () -> Unit,
) {
    LightCheckerSwatch(
        color = color,
        selected = false,
        size = 22.dp,
        description = description,
        onClick = onClick,
    )
}

/** More-tools submenu: 2-column grid (endpix layout) + backdrop/grid style controls. */
@Composable
internal fun LightMoreToolsMenu(
    gridOn: Boolean,
    checkerOn: Boolean,
    grayOn: Boolean,
    checkerColorA: Int,
    checkerColorB: Int,
    checkerCellDp: Float,
    gridColor: Int,
    gridLinePx: Float,
    onFit: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onResize: () -> Unit,
    onGrid: (Boolean) -> Unit,
    onChecker: (Boolean) -> Unit,
    onGray: (Boolean) -> Unit,
    onPickCheckerColor: (Int) -> Unit,
    onCheckerSize: (Float) -> Unit,
    onPickGridColor: () -> Unit,
    onGridLinePx: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    LightSubmenuPanel("更多工具", width = 196.dp, modifier = modifier) {
        LightSquareGrid(
            listOf(
                LightMenuBtn(0, LG_FIT, "重回中心"),
                LightMenuBtn(1, LG_RESIZE, "调整大小"),
                LightMenuBtn(2, LG_FLIP_H, "翻转横向"),
                LightMenuBtn(3, LG_FLIP_V, "翻转纵向"),
                LightMenuBtn(4, LG_GRID, "网格", selected = gridOn),
                LightMenuBtn(5, LG_CHECKER, "棋盘格", selected = checkerOn),
                LightMenuBtn(6, LG_GRAY, "灰度", selected = grayOn),
            ),
        ) { id ->
            when (id) {
                0 -> onFit()
                1 -> onResize()
                2 -> onFlipH()
                3 -> onFlipV()
                4 -> onGrid(!gridOn)
                5 -> onChecker(!checkerOn)
                else -> onGray(!grayOn)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("棋盘格颜色", color = Palette.TextLow, fontSize = 10.sp, modifier = Modifier.weight(1f))
            LightStyleSwatch(checkerColorA, "棋盘格颜色 A") { onPickCheckerColor(0) }
            Spacer(Modifier.width(5.dp))
            LightStyleSwatch(checkerColorB, "棋盘格颜色 B") { onPickCheckerColor(1) }
        }
        LightSubSlider(
            label = "大小",
            value = ((checkerCellDp - 2f) / 18f).coerceIn(0f, 1f),
            valueText = "${checkerCellDp.roundToInt()}dp",
            onChange = { f -> onCheckerSize((2f + f * 18f).roundToInt().toFloat()) },
        ) {
            drawRect(Color(0xFF30363D))
            drawRect(Brush.horizontalGradient(listOf(Palette.PanelHi, Palette.Accent)))
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("网格线颜色", color = Palette.TextLow, fontSize = 10.sp, modifier = Modifier.weight(1f))
            LightStyleSwatch(gridColor, "网格线颜色") { onPickGridColor() }
        }
        LightSubSlider(
            label = "线宽",
            value = ((gridLinePx - 1f) / 5f).coerceIn(0f, 1f),
            valueText = "${gridLinePx.roundToInt()}px",
            onChange = { f -> onGridLinePx((1f + f * 5f).roundToInt().toFloat()) },
        ) {
            drawRect(Color(0xFF30363D))
            drawRect(Brush.horizontalGradient(listOf(Palette.PanelHi, Palette.Accent)))
        }
    }
}

/** Colour menu shown to the left of the selected swatch: eyedropper + HSV. */
@Composable
internal fun LightColorMenu(
    onPick: () -> Unit,
    onHsv: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .padding(SoftShadowRoom)
            .softBottomShadow(ShapeMedium, elevation = 6.dp, strong = true)
            .clip(ShapeMedium)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeMedium)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightGlyphButton(LG_PICK, "取色器", Palette.TextHi) { onPick() }
        LightGlyphButton(LG_HSV, "HSV 调色", Palette.TextHi) { onHsv() }
    }
}

/** 44dp flat icon button used by the floating menus / bars. */
@Composable
internal fun LightGlyphButton(
    glyph: Int,
    description: String,
    tint: Color = Palette.TextHi,
    active: Boolean = false,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(if (active) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (active) Palette.Accent else Palette.Line, ShapeMedium)
            .pressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        LightGlyph(glyph, if (enabled) tint else Palette.TextLow, Modifier.size(iconSize))
    }
}

/** Colour swatch: translucent colours get a checker backdrop, selection = white border. */
@Composable
internal fun LightCheckerSwatch(
    color: Int,
    selected: Boolean,
    size: Dp = 28.dp,
    width: Dp = size,
    height: Dp = size,
    round: Boolean = false,
    modifier: Modifier = Modifier,
    description: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = if (round) androidx.compose.foundation.shape.CircleShape else ShapeSmall
    val translucent = ((color ushr 24) and 0xFF) < 255
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .softBottomShadow(shape, elevation = 5.dp)
            .clip(shape)
            .then(
                if (translucent) {
                    Modifier.drawBehind {
                        val cell = 4.dp.toPx()
                        drawRect(Color(0xFF3A3F48))
                        var y = 0f
                        var row = 0
                        while (y < this.size.height) {
                            var x = 0f
                            var col = 0
                            while (x < this.size.width) {
                                if (((row + col) and 1) == 0) {
                                    drawRect(Color(0xFF2A2E35), Offset(x, y), Size(cell, cell))
                                }
                                x += cell
                                col++
                            }
                            y += cell
                            row++
                        }
                    }
                } else {
                    Modifier
                },
            )
            .background(Color(color))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Color.White else Palette.Line,
                shape = shape,
            )
            .then(
                if (onClick != null) {
                    Modifier
                        .clickable(
                            interactionSource = interaction,
                            indication = ripple(color = Palette.TextHi.copy(alpha = 0.24f)),
                            onClick = onClick,
                        )
                        .then(
                            if (description != null) {
                                Modifier.semantics { contentDescription = description }
                            } else {
                                Modifier
                            },
                        )
                } else {
                    Modifier
                },
            ),
    )
}

/** 60-colour palette + hex entry (long press on a swatch). */
@Composable
internal fun LightPaletteDialog(
    current: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
    title: String = "调色板",
) {
    var hex by remember { mutableStateOf(lightHexOf(current)) }
    val focus = remember { FocusRequester() }
    FlatDialog(onDismiss) {
        DialogTitle(title)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LightCheckerSwatch(current, selected = false, size = 30.dp)
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = hex,
                onValueChange = { v ->
                    hex = v
                    lightParseHex(v)?.let(onPick)
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = Palette.TextHi,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.weight(1f).focusRequester(focus),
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
                                .softBottomShadow(ShapeSmall, elevation = 4.dp)
                                .clip(ShapeSmall)
                                .background(Color(c))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) Color.White else Palette.Line,
                                    shape = ShapeSmall,
                                )
                                .pressable {
                                    onPick(c)
                                    hex = lightHexOf(c)
                                }
                                .semantics { contentDescription = "调色板颜色" },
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
