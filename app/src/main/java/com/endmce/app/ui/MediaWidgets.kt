package com.endmce.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

// ===========================================================================
// Formatting helpers shared by the media viewers and the audio converter.
// ===========================================================================

internal fun formatMediaSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

internal fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.ROOT, "%02d:%02d", m, s)
}

internal fun formatMediaTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return try {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(ms))
    } catch (e: Exception) {
        "—"
    }
}

internal fun channelLabel(channels: Int): String = when (channels) {
    0 -> "—"
    1 -> "单声道"
    2 -> "立体声"
    else -> "$channels 声道"
}

// ===========================================================================
// Flat controls
// ===========================================================================

/**
 * Shared flat track for sliders/seek bars: recessed 6dp capsule, accent fill,
 * optional tick notches and a crisp round thumb with a dark separation ring.
 * The thumb + halo swell slightly while pressed; the ring colour matches the
 * dark panels so the knob stays readable on every surface.
 */
private fun DrawScope.drawFlatSliderTrack(
    frac: Float,
    activeColor: Color,
    trackColor: Color,
    press: Float,
    tickCount: Int,
) {
    val pad = 12.dp.toPx()
    val trackH = 6.dp.toPx()
    val cy = size.height / 2f
    val usable = (size.width - pad * 2f).coerceAtLeast(1f)
    val x = pad + usable * frac.coerceIn(0f, 1f)
    val cr = CornerRadius(trackH / 2f, trackH / 2f)
    drawRoundRect(
        color = trackColor,
        topLeft = Offset(pad, cy - trackH / 2f),
        size = Size(usable, trackH),
        cornerRadius = cr,
    )
    val fillW = x - pad
    if (fillW > 0.5f) {
        drawRoundRect(
            color = activeColor,
            topLeft = Offset(pad, cy - trackH / 2f),
            size = Size(fillW.coerceAtLeast(1f), trackH),
            cornerRadius = cr,
        )
    }
    if (tickCount > 0) {
        val tickW = 1.5.dp.toPx()
        val tickH = 3.2.dp.toPx()
        for (i in 0..tickCount) {
            val tx = pad + usable * i / tickCount
            val inside = tx <= x + 0.5f
            drawRoundRect(
                color = if (inside) Palette.Ink.copy(alpha = 0.34f) else Palette.TextHi.copy(alpha = 0.20f),
                topLeft = Offset(tx - tickW / 2f, cy - tickH / 2f),
                size = Size(tickW, tickH),
                cornerRadius = CornerRadius(tickW / 2f, tickW / 2f),
            )
        }
    }
    val r = 7.dp.toPx() + 1.4.dp.toPx() * press
    if (press > 0.01f) {
        drawCircle(
            color = activeColor.copy(alpha = 0.15f * press),
            radius = r + 5.dp.toPx() + 3.dp.toPx() * press,
            center = Offset(x, cy),
        )
    }
    drawCircle(Palette.Ink, r + 2.2.dp.toPx(), Offset(x, cy))
    drawCircle(activeColor, r, Offset(x, cy))
    drawCircle(Palette.Ink.copy(alpha = 0.38f), r * 0.30f, Offset(x, cy))
}

/**
 * Flat playback seek bar: rounded track + accent fill + a thumb that swells
 * while dragging. Tap anywhere on the track to jump, drag to scrub.
 * Replaces the Material slider so the media screens stay inside the ZCode look.
 */
@Composable
fun FlatSeekBar(
    positionMs: Float,
    durationMs: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Accent,
    onSeek: (Float) -> Unit,
    onSeekFinished: (Float) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "seekPress",
    )
    val frac = if (durationMs > 0f) (positionMs / durationMs).coerceIn(0f, 1f) else 0f
    val trackColor = if (enabled) Palette.PanelActive else Palette.PanelHi.copy(alpha = 0.55f)
    val fillColor = if (enabled) accent else Palette.TextLow
    // Always call the latest callbacks (the gesture block itself is not restarted
    // when only the caller's state changes).
    val seekSink = rememberUpdatedState(onSeek)
    val finishSink = rememberUpdatedState(onSeekFinished)

    Box(
        modifier = modifier
            .height(32.dp)
            .pointerInput(enabled, durationMs) {
                if (!enabled || durationMs <= 0f) return@pointerInput
                val pad = 12.dp.toPx()
                val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                fun valueAt(x: Float): Float =
                    (((x - pad) / usable).coerceIn(0f, 1f)) * durationMs
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    var v = valueAt(down.position.x)
                    seekSink.value(v)
                    down.consume()
                    drag(down.id) { change ->
                        v = valueAt(change.position.x)
                        seekSink.value(v)
                        change.consume()
                    }
                    dragging = false
                    finishSink.value(v)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(32.dp)) {
            drawFlatSliderTrack(frac, fillColor, trackColor, press, 0)
        }
    }
}

/**
 * Flat slider used by engineering controls (replaces the Material slider):
 * same flat capsule track + tick notches + crisp ringed thumb, with tap-to-jump
 * and drag support. Set [tickCount] for a visible scale (e.g. 12 → 30° marks).
 */
@Composable
fun FlatSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    accent: Color = Palette.Accent,
    height: Dp = 34.dp,
    tickCount: Int = 0,
) {
    val latest = rememberUpdatedState(onValueChange)
    var dragging by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        targetValue = if (dragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "sliderPress",
    )
    val span = (valueRange.endInclusive - valueRange.start).let { if (it == 0f) 1f else it }
    val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val clampValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val activeColor = if (enabled) accent else Palette.TextLow
    val trackColor = if (enabled) Palette.PanelActive else Palette.PanelHi.copy(alpha = 0.55f)

    Box(
        modifier = modifier
            .height(height)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clampValue, valueRange)
            }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                val pad = 12.dp.toPx()
                val usable = (size.width - pad * 2f).coerceAtLeast(1f)
                fun valueAt(x: Float): Float =
                    valueRange.start + ((x - pad) / usable).coerceIn(0f, 1f) * span
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    var v = valueAt(down.position.x)
                    latest.value(v)
                    down.consume()
                    drag(down.id) { change ->
                        v = valueAt(change.position.x)
                        latest.value(v)
                        change.consume()
                    }
                    dragging = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            drawFlatSliderTrack(frac, activeColor, trackColor, press, tickCount)
        }
    }
}

/** Flat determinate progress bar: recessed capsule track + inset accent fill. */
@Composable
fun FlatProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Accent,
    height: Dp = 10.dp,
) {
    val anim by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "progress",
    )
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(anim, 0f..1f) },
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(Palette.PanelActive, Offset.Zero, size, radius)
        val border = 1.dp.toPx()
        drawRoundRect(
            color = Palette.Line,
            topLeft = Offset(border / 2f, border / 2f),
            size = Size(size.width - border, size.height - border),
            cornerRadius = CornerRadius((size.height - border) / 2f, (size.height - border) / 2f),
            style = Stroke(border),
        )
        val inset = 2.dp.toPx()
        val innerH = (size.height - inset * 2f).coerceAtLeast(1f)
        val innerW = (size.width - inset * 2f).coerceAtLeast(1f)
        if (anim > 0.001f) {
            val w = (innerW * anim).coerceAtLeast(innerH).coerceAtMost(innerW)
            drawRoundRect(
                color = accent,
                topLeft = Offset(inset, inset),
                size = Size(w, innerH),
                cornerRadius = CornerRadius(innerH / 2f, innerH / 2f),
            )
        }
    }
}

/** Flat indeterminate spinner (rotating arc) used by every loading state. */
@Composable
fun FlatSpinner(
    diameter: Dp = 22.dp,
    color: Color = Palette.Accent,
    stroke: Dp = 2.4.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "spinnerAngle",
    )
    Canvas(modifier.size(diameter)) {
        val sw = stroke.toPx()
        val inset = sw / 2f
        val arcSize = Size(size.width - sw, size.height - sw)
        drawArc(
            color = color.copy(alpha = 0.18f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 92f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = sw, cap = StrokeCap.Round),
        )
    }
}

/** Round transport button (play / pause / skip) with a spring press. */
@Composable
fun FlatRoundButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    diameter: Dp = 44.dp,
    filled: Boolean = false,
    accent: Color = Palette.Accent,
    description: String = "",
    content: @Composable (Color) -> Unit,
) {
    val tint = when {
        !enabled -> Palette.TextLow
        filled -> Palette.Ink
        else -> accent
    }
    Box(
        modifier = Modifier
            .size(diameter)
            .softBottomShadow(CircleShape, elevation = 6.dp)
            .clip(CircleShape)
            .background(
                when {
                    !enabled -> Palette.PanelHi
                    filled -> accent
                    else -> accent.copy(alpha = 0.16f)
                },
            )
            .border(
                1.dp,
                if (enabled && !filled) accent.copy(alpha = 0.32f) else Color.Transparent,
                CircleShape,
            )
            .pressable(enabled = enabled, onClick = onClick)
            .semanticsDescription(description),
        contentAlignment = Alignment.Center,
    ) {
        content(tint)
    }
}

private fun Modifier.semanticsDescription(text: String): Modifier =
    if (text.isEmpty()) this else this.semantics { contentDescription = text }

/** Capsule button with a leading glyph (flat, tinted or filled). */
@Composable
fun FlatPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: IconKind? = null,
    accent: Color = Palette.Accent,
    filled: Boolean = false,
    enabled: Boolean = true,
    fontSize: Int = 12,
    labelColor: Color = Palette.TextHi,
    leading: (@Composable (Color) -> Unit)? = null,
) {
    val tint = when {
        !enabled -> Palette.TextLow
        filled -> Palette.Ink
        else -> accent
    }
    Box(
        modifier = modifier
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(
                when {
                    !enabled -> Palette.PanelHi
                    filled -> accent
                    else -> accent.copy(alpha = 0.14f)
                },
            )
            .border(
                1.dp,
                when {
                    !enabled -> Palette.Line
                    filled -> Color.Transparent
                    else -> accent.copy(alpha = 0.34f)
                },
                ShapeMedium,
            )
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                leading != null -> leading(tint)
                icon != null -> FlatIcon(icon, tint, Modifier.size(15.dp))
            }
            if (leading != null || icon != null) Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                color = when {
                    !enabled -> Palette.TextLow
                    filled -> Palette.Ink
                    else -> labelColor
                },
                fontSize = fontSize.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ===========================================================================
// Hand-drawn flat glyphs that IconKind does not cover
// ===========================================================================

/** "Convert / swap" glyph — two opposing flat arrows on the 24×24 grid. */
@Composable
fun ConvertIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val ox = (size.width - 24f * s) / 2f
        val oy = (size.height - 24f * s) / 2f
        fun pt(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
        val w = 2f * s
        val stroke = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, pt(4f, 8.5f), pt(19.5f, 8.5f), w, StrokeCap.Round)
        val top = Path()
        top.moveTo(pt(15.5f, 4.5f).x, pt(15.5f, 4.5f).y)
        top.lineTo(pt(20f, 8.5f).x, pt(20f, 8.5f).y)
        top.lineTo(pt(15.5f, 12.5f).x, pt(15.5f, 12.5f).y)
        drawPath(top, tint, style = stroke)
        drawLine(tint, pt(20f, 15.5f), pt(4.5f, 15.5f), w, StrokeCap.Round)
        val bottom = Path()
        bottom.moveTo(pt(8.5f, 11.5f).x, pt(8.5f, 11.5f).y)
        bottom.lineTo(pt(4f, 15.5f).x, pt(4f, 15.5f).y)
        bottom.lineTo(pt(8.5f, 19.5f).x, pt(8.5f, 19.5f).y)
        drawPath(bottom, tint, style = stroke)
    }
}

// ===========================================================================
// Audio stage pieces
// ===========================================================================

/** Flat vinyl record: grooves + rotating accent arcs + centre label. */
@Composable
fun VinylDisc(
    diameter: Dp,
    angle: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(diameter).softBottomShadow(CircleShape, elevation = 10.dp, strong = true)) {
        val r = size.minDimension / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        val hair = 1.dp.toPx()
        drawCircle(Palette.PanelHi, r, c)
        drawCircle(Palette.LineStrong, r - hair / 2f, c, style = Stroke(hair))
        listOf(0.88f, 0.76f, 0.64f).forEach { k ->
            drawCircle(Palette.Line, r * k, c, style = Stroke(hair))
        }
        rotate(angle, c) {
            drawArc(
                color = accent.copy(alpha = 0.60f),
                startAngle = -34f,
                sweepAngle = 68f,
                useCenter = false,
                topLeft = Offset(c.x - r * 0.82f, c.y - r * 0.82f),
                size = Size(r * 1.64f, r * 1.64f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = accent.copy(alpha = 0.28f),
                startAngle = 146f,
                sweepAngle = 52f,
                useCenter = false,
                topLeft = Offset(c.x - r * 0.70f, c.y - r * 0.70f),
                size = Size(r * 1.40f, r * 1.40f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        drawCircle(accent.copy(alpha = 0.16f), r * 0.42f, c)
        drawCircle(accent, r * 0.42f, c, style = Stroke(1.5.dp.toPx()))
        drawCircle(accent, r * 0.10f, c)
    }
}

/** Equalizer-style bars that breathe while playing and settle when paused. */
@Composable
fun WaveBars(
    playing: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    bars: Int = 28,
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.2832f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "wavePhase",
    )
    val level by animateFloatAsState(
        targetValue = if (playing) 1f else 0f,
        animationSpec = tween(320),
        label = "waveLevel",
    )
    Canvas(modifier) {
        val gap = 3.dp.toPx()
        val w = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(1.5f)
        val cy = size.height / 2f
        val minH = 3.dp.toPx()
        for (i in 0 until bars) {
            val speed = 1f + (i % 5) * 0.32f
            val k = 0.5f + 0.5f * sin(phase * speed + i * 0.85f)
            val amp = abs(k) * level
            val h = (size.height * (0.16f + 0.84f * amp)).coerceAtLeast(minH)
            val x = i * (w + gap)
            drawRoundRect(
                color = accent.copy(alpha = 0.30f + 0.70f * amp),
                topLeft = Offset(x, cy - h / 2f),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2f, w / 2f),
            )
        }
    }
}

// ===========================================================================
// Info card
// ===========================================================================

data class MediaInfoField(val label: String, val value: String)

/**
 * Docked, collapsible information card. The header row always shows the key
 * facts (size / duration / format); expanding reveals every field plus the full
 * path so nothing required is ever hidden for good.
 */
@Composable
fun MediaInfoCard(
    title: String,
    icon: IconKind,
    accent: Color,
    summary: String,
    fields: List<MediaInfoField>,
    path: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    note: String? = null,
    noteColor: Color = Palette.Warning,
) {
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
        label = "infoChevron",
    )
    Column(Modifier.fillMaxWidth().background(Palette.Panel)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon, accent, size = 26.dp, iconSize = 15.dp)
            Spacer(Modifier.width(9.dp))
            Text(
                text = title,
                color = Palette.TextHi,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = summary,
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            FlatIcon(
                kind = IconKind.Down,
                tint = Palette.TextMid,
                modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = chevron },
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            ) {
                fields.chunked(2).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { field ->
                            MediaInfoCell(field, Modifier.weight(1f))
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (!note.isNullOrEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(ShapeSmall)
                            .background(noteColor.copy(alpha = 0.12f))
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlatIcon(IconKind.Info, noteColor, Modifier.size(14.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = note,
                            color = noteColor,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = "完整路径",
                    color = Palette.TextLow,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeSmall)
                        .background(Palette.Ink)
                        .border(1.dp, Palette.Line, ShapeSmall)
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = path,
                        color = Palette.TextMid,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 15.sp,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaInfoCell(field: MediaInfoField, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .softBottomShadow(ShapeSmall, elevation = 4.dp)
            .clip(ShapeSmall)
            .background(Palette.PanelHi)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(
            text = field.label,
            color = Palette.TextLow,
            fontSize = 10.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = field.value,
            color = Palette.TextHi,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
