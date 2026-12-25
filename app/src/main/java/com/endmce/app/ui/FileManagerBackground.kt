package com.endmce.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ===========================================================================
// File-manager exclusive astrolabe plate — original vector engraving.
//
// GEOMETRY (this is the important part)
//   The dial axis is NOT the middle of the screen. It sits near the LEFT edge:
//       axis = (FM_AXIS_X * width, FM_AXIS_Y * height) = (0.085 w, 0.48 h)
//   and the outermost graduated rim reaches the RIGHT edge of the screen:
//       axis.x + radius ≈ FM_RIGHT_EDGE * width = 0.97 w
//       radius = (0.97 - 0.085) * width = 0.885 * width
//   So the plate is a huge disc hanging off the left side of the screen, its
//   big arcs sweeping across to the right edge and its outer field cropped by
//   the top / bottom edges — the same composition as the reference artwork.
//   Landscape and tablets keep exactly the same rule (axis on the left, rim on
//   the right), nothing is centred.
//
// ONE AXIS, NOTHING ECCENTRIC
//   Every ring, tick band, dashed orbit, dot ring, constellation orbit and the
//   compass rose is drawn about that single axis. The old eccentric ecliptic
//   circle and the "equant" circle are gone, so no circle can look crooked.
//
// ROTATION SPINS AROUND THE AXIS
//   The animated layers are square canvases of side 2 * radius placed at
//   (axis.x - radius, axis.y - radius). Their own centre IS the axis, so
//   graphicsLayer { rotationZ = … } rotates around the axis and never around
//   the screen centre; the rotating rings stay glued to the static compass.
//
// NO TEXT AT ALL
//   No roman numerals, no zodiac names, no Paint / Typeface / drawText /
//   nativeCanvas anywhere in this file. Constellations are polyline + star
//   dots + four-point glints only.
//
// Layers (bottom → top):
//   ink base → axis glow + cropped outer field + static star dust
//   → outer graduated dial (rotates) → rete: flame pointers, inner graduated
//   circle, orbits, alidade (counter-rotates) → twelve constellations (slow
//   bounded drift) → faceted compass rose on the axis → twinkling stars + a
//   rare meteor → vignette.
//
// All dense layers are recorded ONCE: the animation only updates the layer
// transform (rotationZ) at ~30 fps, and only the small twinkle layer is
// actually redrawn (~15 fps). Nothing allocates per frame and no pointer
// input is consumed, so scrolling the file list is never affected.
// ===========================================================================

private val FmGoldDeep = Color(0xFFC9A45C)
private val FmGoldLight = Color(0xFFE7CF9B)
private val FmGoldCream = Color(0xFFF4E6C0)
private val FmInk = Color(0xFF070605)

private const val FM_ROT_FRAME_NS = 33_000_000L
private const val FM_TWINKLE_FRAME_NS = 66_000_000L

private const val FM_DIAL_DEG_PER_SEC = 1.1f      // ~5.5 min / turn
private const val FM_RETE_DEG_PER_SEC = -0.72f    // reversed

/** The dial axis sits near the left edge; the rim reaches the right edge. */
private const val FM_AXIS_X = 0.085f
private const val FM_AXIS_Y = 0.48f
private const val FM_RIGHT_EDGE = 0.97f

/**
 * The constellations only drift inside a bounded wedge (±6°, ~170 s period)
 * instead of orbiting forever: half of the dial is off-screen to the left, so
 * an unbounded rotation would eventually empty the visible area.
 */
private const val FM_ZODIAC_SWAY_DEG = 6.0f
private const val FM_ZODIAC_SWAY_PERIOD = 170f

/** Deterministic 0..1 hash (no Random allocation). */
private fun fmHash01(n: Int): Float {
    var x = n * 374761393 + 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xFFFFFF) / 16777216f
}

/** Pre-computed star field (normalised positions, dp radii, twinkle phase/speed). */
private class FmStarField(seed: Int, val count: Int, minDp: Float, maxDp: Float, sparkleRatio: Float) {
    val x = FloatArray(count)
    val y = FloatArray(count)
    val r = FloatArray(count)
    val a = FloatArray(count)
    val phase = FloatArray(count)
    val speed = FloatArray(count)
    val sparkle = BooleanArray(count)

    init {
        val s = seed * 1319
        for (i in 0 until count) {
            x[i] = fmHash01(s + i * 7 + 1)
            y[i] = fmHash01(s + i * 7 + 2)
            val t = fmHash01(s + i * 7 + 3)
            r[i] = minDp + (maxDp - minDp) * t * t
            a[i] = 0.18f + 0.46f * fmHash01(s + i * 7 + 4)
            phase[i] = fmHash01(s + i * 7 + 5) * 6.2832f
            speed[i] = 0.30f + 0.90f * fmHash01(s + i * 7 + 6)
            sparkle[i] = fmHash01(s + i * 7 + 7) < sparkleRatio
        }
    }
}

/**
 * One constellation figure. [points] are unit coordinates (roughly ±0.55),
 * [edges] is a flat index pair list, [mags] is the per-node brightness
 * (0 faint, 1 medium, 2 bright — bright nodes also get a four-point glint).
 * There is deliberately no label: the background carries no text.
 */
private class FmConstellation(
    val angle: Float,
    val orbit: Float,
    val scale: Float,
    val tilt: Float,
    val points: FloatArray,
    val edges: IntArray,
    val mags: IntArray,
)

// Twelve figures spread over the visible right-hand sector of the dial
// (-88° … +88°, 0° pointing at the right edge) on two alternating orbits.
private val FmZodiac: List<FmConstellation> = listOf(
    FmConstellation(
        -88f, 0.64f, 0.15f, -8f,
        floatArrayOf(-0.48f, 0.06f, -0.18f, -0.02f, 0.08f, -0.10f, 0.42f, -0.28f, -0.30f, 0.20f),
        intArrayOf(0, 1, 1, 2, 2, 3, 0, 4),
        intArrayOf(2, 1, 0, 0, 0),
    ),
    FmConstellation(
        -72f, 0.46f, 0.15f, 6f,
        floatArrayOf(
            -0.08f, 0.02f, 0.10f, -0.10f, 0.50f, -0.30f, 0.14f, 0.14f,
            0.52f, 0.20f, -0.32f, -0.16f, -0.50f, 0.06f,
        ),
        intArrayOf(0, 1, 1, 2, 0, 3, 3, 4, 0, 5, 5, 6),
        intArrayOf(0, 2, 1, 0, 0, 0, 1),
    ),
    FmConstellation(
        -56f, 0.64f, 0.15f, 12f,
        floatArrayOf(
            -0.22f, -0.44f, 0.20f, -0.40f, -0.30f, -0.12f, 0.14f, -0.08f,
            -0.36f, 0.18f, 0.10f, 0.22f, -0.42f, 0.46f, 0.04f, 0.48f,
        ),
        intArrayOf(0, 1, 0, 2, 2, 4, 4, 6, 1, 3, 3, 5, 5, 7),
        intArrayOf(2, 2, 1, 1, 0, 0, 0, 0),
    ),
    FmConstellation(
        -40f, 0.46f, 0.15f, -6f,
        floatArrayOf(0f, -0.04f, -0.38f, -0.30f, 0.36f, -0.32f, 0.06f, 0.46f, -0.06f, -0.42f),
        intArrayOf(0, 1, 0, 2, 0, 3, 0, 4),
        intArrayOf(0, 1, 1, 1, 0),
    ),
    FmConstellation(
        -24f, 0.64f, 0.15f, -4f,
        floatArrayOf(
            0.48f, 0.22f, 0.16f, 0.32f, -0.10f, 0.26f, -0.32f, 0.12f, -0.46f, -0.14f,
            -0.30f, -0.26f, -0.20f, -0.44f, -0.04f, -0.36f, -0.10f, -0.20f,
        ),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 1, 3, 4, 5, 5, 6, 6, 7, 7, 8, 8, 5),
        intArrayOf(2, 1, 1, 1, 2, 0, 1, 0, 0),
    ),
    FmConstellation(
        -8f, 0.46f, 0.15f, 8f,
        floatArrayOf(
            -0.44f, -0.30f, -0.12f, -0.10f, 0.20f, -0.36f, 0.46f, -0.20f,
            -0.16f, 0.26f, 0.24f, 0.20f, 0.10f, 0.46f, 0.42f, 0.04f,
        ),
        intArrayOf(0, 1, 1, 2, 2, 3, 1, 4, 4, 6, 4, 5, 5, 7, 1, 5),
        intArrayOf(1, 1, 1, 0, 0, 1, 2, 0),
    ),
    FmConstellation(
        8f, 0.64f, 0.15f, -10f,
        floatArrayOf(-0.42f, -0.22f, 0.36f, -0.30f, 0.02f, -0.02f, -0.16f, 0.40f, 0.30f, 0.26f),
        intArrayOf(0, 1, 0, 2, 1, 2, 2, 3, 2, 4),
        intArrayOf(2, 1, 1, 0, 0),
    ),
    FmConstellation(
        24f, 0.46f, 0.15f, 4f,
        floatArrayOf(
            -0.50f, -0.22f, -0.34f, -0.32f, -0.20f, -0.14f, 0.02f, -0.10f, 0.18f, 0.10f,
            0.24f, 0.30f, 0.38f, 0.44f, 0.52f, 0.32f, 0.44f, 0.18f,
        ),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8),
        intArrayOf(1, 1, 0, 2, 1, 0, 1, 1, 0),
    ),
    FmConstellation(
        40f, 0.64f, 0.15f, 10f,
        floatArrayOf(
            -0.32f, -0.32f, -0.16f, -0.14f, 0.10f, -0.22f, 0.42f, -0.10f, 0.16f, 0.06f,
            -0.06f, 0.36f, -0.36f, 0.20f, -0.42f, -0.06f, 0.32f, 0.30f,
        ),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 1, 4, 8, 5, 8),
        intArrayOf(1, 1, 1, 2, 1, 2, 1, 0, 0),
    ),
    FmConstellation(
        56f, 0.46f, 0.15f, -6f,
        floatArrayOf(-0.50f, -0.20f, 0.46f, -0.26f, 0.10f, 0.08f, -0.10f, 0.36f, 0.06f, 0.46f, 0.32f, 0.30f),
        intArrayOf(0, 1, 1, 5, 5, 4, 4, 3, 3, 0, 3, 2, 2, 1),
        intArrayOf(2, 1, 1, 0, 0, 1),
    ),
    FmConstellation(
        72f, 0.64f, 0.15f, 8f,
        floatArrayOf(
            -0.46f, -0.36f, -0.20f, -0.20f, 0.00f, -0.32f, 0.20f, -0.12f, 0.46f, -0.22f,
            0.10f, 0.10f, -0.16f, 0.20f, 0.16f, 0.42f, -0.32f, 0.42f,
        ),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 3, 5, 5, 6, 6, 7, 6, 8),
        intArrayOf(1, 1, 0, 2, 0, 1, 1, 0, 0),
    ),
    FmConstellation(
        88f, 0.46f, 0.15f, -10f,
        floatArrayOf(
            -0.50f, -0.30f, -0.34f, -0.10f, -0.14f, -0.20f, 0.06f, 0.06f, 0.32f, -0.20f,
            0.50f, -0.36f, 0.42f, -0.08f, 0.30f, 0.30f, 0.46f, 0.44f,
        ),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 4, 6, 3, 7, 7, 8),
        intArrayOf(1, 1, 0, 1, 1, 1, 0, 1, 0),
    ),
)

/**
 * File-manager background: an engraved astrolabe plate whose axis sits near
 * the left edge and whose rim sweeps to the right edge. Place it as the
 * lowest layer of the file browser; the browser then paints only a light
 * scrim on top of it.
 */
@Composable
fun FileManagerAstrolabeBackground(modifier: Modifier = Modifier) {
    var dialTime by remember { mutableFloatStateOf(0f) }
    var twinkleTime by remember { mutableFloatStateOf(0f) }
    val dust = remember { FmStarField(seed = 11, count = 150, minDp = 0.35f, maxDp = 1.05f, sparkleRatio = 0.0f) }
    val mid = remember { FmStarField(seed = 29, count = 46, minDp = 0.7f, maxDp = 1.7f, sparkleRatio = 0.55f) }
    val twinkle = remember { FmStarField(seed = 53, count = 26, minDp = 0.9f, maxDp = 2.2f, sparkleRatio = 0.85f) }

    LaunchedEffect(Unit) {
        var start = 0L
        var lastDial = 0L
        var lastTwinkle = 0L
        while (true) {
            withFrameNanos { now ->
                if (start == 0L) {
                    start = now
                    lastDial = now
                    lastTwinkle = now
                }
                val sec = (now - start) / 1_000_000_000f
                if (now - lastDial >= FM_ROT_FRAME_NS) {
                    dialTime = sec
                    lastDial = now
                }
                if (now - lastTwinkle >= FM_TWINKLE_FRAME_NS) {
                    twinkleTime = sec
                    lastTwinkle = now
                }
            }
        }
    }

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        if (wPx <= 0f || hPx <= 0f) return@BoxWithConstraints

        // Axis near the left edge, outermost rim at the right edge:
        // radius = (rightEdge - axisX) * width = 0.885 w, side = 2 * radius.
        // The side is forced to an even pixel count so the centre of the square
        // canvas is exactly the axis pixel — rotating and static layers agree.
        val radiusPx = (FM_RIGHT_EDGE - FM_AXIS_X) * wPx
        val sidePx = (((radiusPx * 2f).roundToInt()) / 2) * 2
        val radius = sidePx / 2f
        val originX = (FM_AXIS_X * wPx).roundToInt() - sidePx / 2
        val originY = (FM_AXIS_Y * hPx).roundToInt() - sidePx / 2
        val sideDp = with(density) { sidePx.toFloat().toDp() }
        // The one and only centre used by every layer in this file.
        val axis = Offset(originX + radius, originY + radius)

        // 0. opaque ink base — the browser never shows whatever is underneath
        Canvas(Modifier.fillMaxSize()) {
            drawRect(FmInk)
        }

        // 1. axis glow + cropped outer field + static stars (recorded once)
        Canvas(Modifier.fillMaxSize()) {
            drawFmGlow(axis, radius)
            drawFmOuterField(axis, radius)
            drawFmStars(dust, size.width, size.height, null)
            drawFmStars(mid, size.width, size.height, null)
        }

        // 2. outer graduated dial — recorded once, only the transform animates.
        //    The square canvas is centred on the axis, so rotationZ spins
        //    around the axis (never around the screen centre).
        Canvas(
            modifier = Modifier
                .offset { IntOffset(originX, originY) }
                .requiredSize(sideDp)
                .graphicsLayer { rotationZ = dialTime * FM_DIAL_DEG_PER_SEC },
        ) {
            drawFmOuterDial(radius)
        }

        // 3. rete: flame pointers, inner graduated circle, orbits, alidade
        //    (counter-rotating, same axis)
        Canvas(
            modifier = Modifier
                .offset { IntOffset(originX, originY) }
                .requiredSize(sideDp)
                .graphicsLayer { rotationZ = dialTime * FM_RETE_DEG_PER_SEC },
        ) {
            drawFmRete(radius)
        }

        // 4. twelve constellations, slow bounded drift (same axis)
        Canvas(
            modifier = Modifier
                .offset { IntOffset(originX, originY) }
                .requiredSize(sideDp)
                .graphicsLayer {
                    rotationZ = FM_ZODIAC_SWAY_DEG *
                        sin(dialTime * (2f * PI.toFloat() / FM_ZODIAC_SWAY_PERIOD))
                },
        ) {
            drawFmZodiac(radius)
        }

        // 5. faceted compass rose exactly on the axis (static)
        Canvas(Modifier.fillMaxSize()) {
            drawFmCompass(axis, radius)
        }

        // 6. twinkling stars + a rare meteor — the only redrawn layer
        Canvas(Modifier.fillMaxSize()) {
            drawFmStars(twinkle, size.width, size.height, twinkleTime)
            drawFmMeteor(size.width, size.height, twinkleTime)
        }

        // 7. vignette for depth
        Canvas(Modifier.fillMaxSize()) {
            drawFmVignette(size.width, size.height)
        }
    }
}

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

private fun DrawScope.fmRing(c: Offset, r: Float, color: Color, alpha: Float, width: Float) {
    drawCircle(color, r, c, alpha = alpha, style = Stroke(width))
}

private fun DrawScope.fmDashed(c: Offset, r: Float, dashes: Int, fill: Float, color: Color, alpha: Float, width: Float) {
    val step = 360f / dashes
    val d = r * 2f
    val topLeft = Offset(c.x - r, c.y - r)
    for (i in 0 until dashes) {
        drawArc(
            color = color,
            startAngle = i * step,
            sweepAngle = step * fill,
            useCenter = false,
            topLeft = topLeft,
            size = Size(d, d),
            alpha = alpha,
            style = Stroke(width),
        )
    }
}

private fun DrawScope.fmDotRing(c: Offset, r: Float, count: Int, dot: Float, color: Color, alpha: Float) {
    val step = 2f * PI.toFloat() / count
    for (i in 0 until count) {
        val a = i * step
        drawCircle(color, dot, Offset(c.x + cos(a) * r, c.y + sin(a) * r), alpha = alpha)
    }
}

/** Four-point glint (two crossed hairlines) — the only "star shape" we use. */
private fun DrawScope.fmGlint(c: Offset, arm: Float, alpha: Float, width: Float) {
    drawLine(FmGoldCream, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), strokeWidth = width, alpha = alpha)
    drawLine(FmGoldCream, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), strokeWidth = width, alpha = alpha)
}

// ---------------------------------------------------------------------------
// Static field: glow + rings outside the rim
// ---------------------------------------------------------------------------

private fun DrawScope.drawFmGlow(c: Offset, radius: Float) {
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(FmGoldDeep.copy(alpha = 0.13f), FmGoldDeep.copy(alpha = 0.05f), Color.Transparent),
            center = c,
            radius = radius * 1.02f,
        ),
        size = size,
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.Transparent, FmGoldDeep.copy(alpha = 0.035f), Color.Transparent),
            center = c,
            radius = radius * 1.90f,
        ),
        size = size,
    )
}

/**
 * Very faint rings and spokes OUTSIDE the rim — they are cropped by the screen
 * edges, which is what makes the plate read as a huge disc hanging off the
 * left side.
 */
private fun DrawScope.drawFmOuterField(c: Offset, radius: Float) {
    val thin = 0.7.dp.toPx()
    fmRing(c, radius * 1.045f, FmGoldDeep, 0.10f, thin)
    fmDashed(c, radius * 1.085f, 120, 0.42f, FmGoldDeep, 0.09f, thin)
    fmRing(c, radius * 1.160f, FmGoldDeep, 0.07f, thin)
    fmDashed(c, radius * 1.300f, 144, 0.35f, FmGoldDeep, 0.06f, thin)
    fmRing(c, radius * 1.480f, FmGoldDeep, 0.05f, thin)
    fmRing(c, radius * 1.720f, FmGoldDeep, 0.04f, thin)

    val spokes = 48
    for (i in 0 until spokes) {
        val a = i * (2f * PI.toFloat() / spokes)
        val ca = cos(a)
        val sa = sin(a)
        val from = radius * (if (i % 2 == 0) 1.045f else 1.300f)
        val to = radius * (if (i % 2 == 0) 1.720f else 1.480f)
        drawLine(
            color = FmGoldDeep,
            start = Offset(c.x + ca * from, c.y + sa * from),
            end = Offset(c.x + ca * to, c.y + sa * to),
            strokeWidth = thin,
            alpha = if (i % 2 == 0) 0.055f else 0.04f,
        )
    }
}

// ---------------------------------------------------------------------------
// Layer 2 — outer graduated dial (all rings concentric on the canvas centre)
// ---------------------------------------------------------------------------

private fun DrawScope.drawFmOuterDial(radius: Float) {
    // The canvas is a 2 * radius square centred on the axis.
    val c = Offset(size.width / 2f, size.height / 2f)
    val hair = 1.dp.toPx()
    val thin = 0.7.dp.toPx()

    // rim
    fmRing(c, radius, FmGoldLight, 0.42f, hair)
    fmRing(c, radius * 0.992f, FmGoldLight, 0.22f, thin)
    fmRing(c, radius * 0.985f, FmGoldLight, 0.16f, thin)

    // 360° scale, four tiers (1° / 5° / 10° / 30°) — no numerals
    for (i in 0 until 360) {
        val a = i * (PI / 180.0).toFloat()
        val ca = cos(a)
        val sa = sin(a)
        val inner = radius * when {
            i % 30 == 0 -> 0.940f
            i % 10 == 0 -> 0.950f
            i % 5 == 0 -> 0.958f
            else -> 0.968f
        }
        val alpha = when {
            i % 30 == 0 -> 0.46f
            i % 10 == 0 -> 0.34f
            i % 5 == 0 -> 0.26f
            else -> 0.15f
        }
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + ca * inner, c.y + sa * inner),
            end = Offset(c.x + ca * radius * 0.985f, c.y + sa * radius * 0.985f),
            strokeWidth = if (i % 5 == 0) hair else thin,
            alpha = alpha,
        )
    }

    // second band: 2° steps
    fmRing(c, radius * 0.940f, FmGoldLight, 0.20f, thin)
    for (i in 0 until 180) {
        val a = i * (2f * PI.toFloat() / 180f)
        val ca = cos(a)
        val sa = sin(a)
        val long = i % 5 == 0
        val inner = radius * (if (long) 0.918f else 0.928f)
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + ca * inner, c.y + sa * inner),
            end = Offset(c.x + ca * radius * 0.940f, c.y + sa * radius * 0.940f),
            strokeWidth = thin,
            alpha = if (long) 0.26f else 0.13f,
        )
    }

    // dot ring + inner rim of the band
    fmRing(c, radius * 0.918f, FmGoldLight, 0.15f, thin)
    fmDotRing(c, radius * 0.906f, 240, 0.6.dp.toPx(), FmGoldCream, 0.22f)
    fmRing(c, radius * 0.894f, FmGoldLight, 0.13f, thin)

    // twelve houses: long dividers + a small glint marker (no roman numerals)
    for (i in 0 until 12) {
        val deg = i * 30f
        val a = (deg * PI / 180.0).toFloat()
        val ca = cos(a)
        val sa = sin(a)
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + ca * radius * 0.838f, c.y + sa * radius * 0.838f),
            end = Offset(c.x + ca * radius * 0.894f, c.y + sa * radius * 0.894f),
            strokeWidth = thin,
            alpha = 0.18f,
        )
        val b = ((deg + 15f) * PI / 180.0).toFloat()
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + cos(b) * radius * 0.838f, c.y + sin(b) * radius * 0.838f),
            end = Offset(c.x + cos(b) * radius * 0.894f, c.y + sin(b) * radius * 0.894f),
            strokeWidth = thin,
            alpha = 0.10f,
        )
        // house marker: a dot plus a four-point glint, sitting on the same radius
        val mark = Offset(c.x + ca * radius * 0.866f, c.y + sa * radius * 0.866f)
        fmGlint(mark, 3.2.dp.toPx(), 0.34f, thin)
        drawCircle(FmGoldCream, 1.3.dp.toPx(), mark, alpha = 0.40f)
    }

    fmRing(c, radius * 0.838f, FmGoldLight, 0.17f, thin)
    fmRing(c, radius * 0.830f, FmGoldLight, 0.09f, thin)
}

// ---------------------------------------------------------------------------
// Layer 3 — rete: flame pointers, inner graduated circle, orbits, alidade.
// Every circle here is centred on the canvas centre (the axis); the former
// eccentric ecliptic and equant circles were removed on purpose.
// ---------------------------------------------------------------------------

private fun DrawScope.drawFmRete(radius: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val hair = 1.dp.toPx()
    val thin = 0.7.dp.toPx()

    // rete rim
    fmRing(c, radius * 0.800f, FmGoldLight, 0.26f, hair)
    fmRing(c, radius * 0.790f, FmGoldLight, 0.11f, thin)
    for (i in 0 until 72) {
        val a = i * (2f * PI.toFloat() / 72f)
        val ca = cos(a)
        val sa = sin(a)
        val inner = radius * (if (i % 6 == 0) 0.762f else 0.776f)
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + ca * inner, c.y + sa * inner),
            end = Offset(c.x + ca * radius * 0.790f, c.y + sa * radius * 0.790f),
            strokeWidth = thin,
            alpha = if (i % 6 == 0) 0.24f else 0.12f,
        )
    }

    // flame pointers curling inwards from the rim
    for (i in 0 until 12) {
        val deg = i * 30f + 15f
        drawFmFlame(c, deg, radius * 0.790f, radius * (if (i % 2 == 0) 0.660f else 0.700f), 9f, 0.24f, thin)
    }

    // inner graduated circle — concentric with everything else
    val er = radius * 0.520f
    fmRing(c, er, FmGoldLight, 0.34f, hair)
    fmRing(c, er * 0.972f, FmGoldLight, 0.20f, thin)
    for (i in 0 until 72) {
        val a = i * (2f * PI.toFloat() / 72f)
        val ca = cos(a)
        val sa = sin(a)
        val inner = er * (if (i % 6 == 0) 0.935f else 0.952f)
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + ca * inner, c.y + sa * inner),
            end = Offset(c.x + ca * er * 0.972f, c.y + sa * er * 0.972f),
            strokeWidth = thin,
            alpha = if (i % 6 == 0) 0.26f else 0.12f,
        )
    }
    fmDashed(c, er * 0.900f, 60, 0.45f, FmGoldLight, 0.11f, thin)

    // planet orbits
    fmDashed(c, radius * 0.660f, 72, 0.45f, FmGoldLight, 0.13f, thin)
    fmDashed(c, radius * 0.430f, 60, 0.45f, FmGoldLight, 0.11f, thin)

    // alidade (rule) across the plate — a diameter through the axis
    val al = (38f * PI / 180.0).toFloat()
    val dx = cos(al)
    val dy = sin(al)
    val nx = -dy
    val ny = dx
    drawLine(
        color = FmGoldLight,
        start = Offset(c.x - dx * radius * 0.790f, c.y - dy * radius * 0.790f),
        end = Offset(c.x + dx * radius * 0.790f, c.y + dy * radius * 0.790f),
        strokeWidth = hair,
        alpha = 0.26f,
    )
    for (i in -19..19) {
        if (i == 0) continue
        val t = i * 0.040f * radius
        val len = if (i % 5 == 0) 4.dp.toPx() else 2.dp.toPx()
        val px = c.x + dx * t
        val py = c.y + dy * t
        drawLine(
            color = FmGoldLight,
            start = Offset(px, py),
            end = Offset(px + nx * len, py + ny * len),
            strokeWidth = thin,
            alpha = if (i % 5 == 0) 0.26f else 0.14f,
        )
    }
    drawCircle(FmGoldCream, 2.2.dp.toPx(), Offset(c.x - dx * radius * 0.790f, c.y - dy * radius * 0.790f), alpha = 0.30f)
    drawCircle(FmGoldCream, 2.2.dp.toPx(), Offset(c.x + dx * radius * 0.790f, c.y + dy * radius * 0.790f), alpha = 0.30f)
}

private fun DrawScope.drawFmFlame(c: Offset, deg: Float, rOuter: Float, rInner: Float, curlDeg: Float, alpha: Float, width: Float) {
    val a = (deg * PI / 180.0).toFloat()
    val a2 = ((deg + curlDeg) * PI / 180.0).toFloat()
    val p0 = Offset(c.x + cos(a) * rOuter, c.y + sin(a) * rOuter)
    val p2 = Offset(c.x + cos(a2) * rInner, c.y + sin(a2) * rInner)
    val ctrl = Offset(c.x + cos(a) * (rOuter * 0.90f), c.y + sin(a) * (rOuter * 0.90f))
    val path = Path()
    path.moveTo(p0.x, p0.y)
    // quadratic control point expressed as an exact cubic (no deprecated quad API)
    path.cubicTo(
        p0.x + (ctrl.x - p0.x) * 0.6667f,
        p0.y + (ctrl.y - p0.y) * 0.6667f,
        p2.x + (ctrl.x - p2.x) * 0.6667f,
        p2.y + (ctrl.y - p2.y) * 0.6667f,
        p2.x,
        p2.y,
    )
    drawPath(path, FmGoldLight, alpha = alpha, style = Stroke(width, cap = StrokeCap.Round))
    drawCircle(FmGoldCream, 1.1.dp.toPx(), p2, alpha = alpha + 0.12f)
}

// ---------------------------------------------------------------------------
// Layer 4 — twelve constellations, polyline + star dots + glints, no text
// ---------------------------------------------------------------------------

private fun DrawScope.drawFmZodiac(radius: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    for (k in FmZodiac) {
        val a = (k.angle * PI / 180.0).toFloat()
        val px = c.x + cos(a) * radius * k.orbit
        val py = c.y + sin(a) * radius * k.orbit
        val s = radius * k.scale
        val lineW = 0.8.dp.toPx() / s
        withTransform({
            translate(px, py)
            rotate(k.tilt, Offset.Zero)
            scale(s, s, Offset.Zero)
        }) {
            var e = 0
            while (e + 1 < k.edges.size) {
                val i0 = k.edges[e] * 2
                val i1 = k.edges[e + 1] * 2
                drawLine(
                    color = FmGoldLight,
                    start = Offset(k.points[i0], k.points[i0 + 1]),
                    end = Offset(k.points[i1], k.points[i1 + 1]),
                    strokeWidth = lineW,
                    alpha = 0.32f,
                )
                e += 2
            }
            var p = 0
            var idx = 0
            while (p + 1 < k.points.size) {
                val mag = if (idx < k.mags.size) k.mags[idx] else 0
                val node = Offset(k.points[p], k.points[p + 1])
                when (mag) {
                    2 -> {
                        drawCircle(FmGoldCream, 2.0.dp.toPx() / s, node, alpha = 0.70f)
                        val arm = 5.5.dp.toPx() / s
                        drawLine(FmGoldCream, Offset(node.x - arm, node.y), Offset(node.x + arm, node.y), strokeWidth = lineW, alpha = 0.48f)
                        drawLine(FmGoldCream, Offset(node.x, node.y - arm), Offset(node.x, node.y + arm), strokeWidth = lineW, alpha = 0.48f)
                    }
                    1 -> drawCircle(FmGoldCream, 1.5.dp.toPx() / s, node, alpha = 0.60f)
                    else -> drawCircle(FmGoldCream, 1.1.dp.toPx() / s, node, alpha = 0.50f)
                }
                p += 2
                idx++
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Layer 5 — faceted compass rose on the axis
// ---------------------------------------------------------------------------

private fun DrawScope.drawFmCompass(axis: Offset, radius: Float) {
    val c = axis
    val thin = 0.7.dp.toPx()
    val hair = 1.dp.toPx()
    // Small enough to stay fully inside the left edge: the star must not be
    // cut in half by the screen border.
    val starR = min(radius * 0.082f, c.x * 0.82f)

    // soft gold glow behind the rose
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(FmGoldDeep.copy(alpha = 0.20f), FmGoldDeep.copy(alpha = 0.07f), Color.Transparent),
            center = c,
            radius = starR * 3.4f,
        ),
        size = size,
    )

    // dotted burst around the star
    val rays = 72
    for (i in 0 until rays) {
        val a = i * (2f * PI.toFloat() / rays)
        val ca = cos(a)
        val sa = sin(a)
        for (j in 0 until 7) {
            val rr = starR * (1.14f + j * 0.17f)
            drawCircle(
                FmGoldLight,
                0.7.dp.toPx(),
                Offset(c.x + ca * rr, c.y + sa * rr),
                alpha = (0.36f - j * 0.040f) * (if (i % 6 == 0) 1.35f else 1f),
            )
        }
    }

    fmRing(c, starR * 2.32f, FmGoldLight, 0.16f, thin)
    fmRing(c, starR * 2.44f, FmGoldLight, 0.10f, thin)
    for (i in 0 until 120) {
        val a = i * (2f * PI.toFloat() / 120f)
        val ca = cos(a)
        val sa = sin(a)
        val inner = starR * (if (i % 10 == 0) 2.32f else 2.38f)
        drawLine(
            color = FmGoldLight,
            start = Offset(c.x + ca * inner, c.y + sa * inner),
            end = Offset(c.x + ca * starR * 2.44f, c.y + sa * starR * 2.44f),
            strokeWidth = thin,
            alpha = if (i % 10 == 0) 0.26f else 0.13f,
        )
    }

    // 16-point faceted rose: 4 cardinal, 4 intercardinal, 8 minor points
    val innerR = starR * 0.20f
    val light = Path()
    val dark = Path()
    val outline = Path()
    for (i in 0 until 16) {
        val deg = i * 22.5f - 90f
        val a = (deg * PI / 180.0).toFloat()
        val len = starR * when {
            i % 4 == 0 -> 1.0f
            i % 4 == 2 -> 0.74f
            else -> 0.50f
        }
        val aPrev = ((deg - 11.25f) * PI / 180.0).toFloat()
        val aNext = ((deg + 11.25f) * PI / 180.0).toFloat()
        val tip = Offset(c.x + cos(a) * len, c.y + sin(a) * len)
        val vPrev = Offset(c.x + cos(aPrev) * innerR, c.y + sin(aPrev) * innerR)
        val vNext = Offset(c.x + cos(aNext) * innerR, c.y + sin(aNext) * innerR)
        light.moveTo(c.x, c.y)
        light.lineTo(vPrev.x, vPrev.y)
        light.lineTo(tip.x, tip.y)
        light.close()
        dark.moveTo(c.x, c.y)
        dark.lineTo(tip.x, tip.y)
        dark.lineTo(vNext.x, vNext.y)
        dark.close()
        if (i == 0) outline.moveTo(tip.x, tip.y) else outline.lineTo(tip.x, tip.y)
        outline.lineTo(vNext.x, vNext.y)
    }
    outline.close()
    drawPath(light, FmGoldCream, alpha = 0.58f)
    drawPath(dark, FmGoldDeep, alpha = 0.48f)
    drawPath(outline, FmGoldCream, alpha = 0.34f, style = Stroke(thin))

    fmRing(c, starR * 0.32f, FmGoldCream, 0.30f, thin)
    drawCircle(FmGoldCream, starR * 0.09f, c, alpha = 0.70f)
    fmRing(c, starR * 2.62f, FmGoldLight, 0.10f, hair)
}

// ---------------------------------------------------------------------------
// Layer 6/7 — stars, meteor, vignette
// ---------------------------------------------------------------------------

private fun DrawScope.drawFmStars(field: FmStarField, w: Float, h: Float, twinkle: Float?) {
    for (i in 0 until field.count) {
        val alpha = if (twinkle == null) {
            field.a[i]
        } else {
            val pulse = 0.5f + 0.5f * sin(twinkle * field.speed[i] + field.phase[i])
            field.a[i] * (0.20f + 0.80f * pulse)
        }
        val c = Offset(field.x[i] * w, field.y[i] * h)
        val r = field.r[i] * density
        if (field.sparkle[i]) {
            drawFmSparkle(c, r * 3.0f, alpha)
        } else {
            drawCircle(FmGoldCream, r, c, alpha = alpha)
        }
    }
}

private fun DrawScope.drawFmSparkle(c: Offset, arm: Float, alpha: Float) {
    val w = 0.8.dp.toPx()
    drawLine(FmGoldCream, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), strokeWidth = w, cap = StrokeCap.Round, alpha = alpha)
    drawLine(FmGoldCream, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), strokeWidth = w, cap = StrokeCap.Round, alpha = alpha)
    val d = arm * 0.42f
    drawLine(FmGoldCream, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d), strokeWidth = w * 0.8f, cap = StrokeCap.Round, alpha = alpha * 0.6f)
    drawLine(FmGoldCream, Offset(c.x - d, c.y + d), Offset(c.x + d, c.y - d), strokeWidth = w * 0.8f, cap = StrokeCap.Round, alpha = alpha * 0.6f)
    drawCircle(FmGoldCream, arm * 0.24f, c, alpha = (alpha * 1.2f).coerceAtMost(1f))
}

/** One soft, slow meteor every ~26 s — a thin fading trail with a bright head. */
private fun DrawScope.drawFmMeteor(w: Float, h: Float, t: Float) {
    val period = 26f
    val cycle = t / period
    val idx = cycle.toInt()
    val p = (cycle - idx) * period / 3.4f
    if (p <= 0f || p >= 1f) return
    val startX = w * (0.10f + 0.50f * fmHash01(idx * 7 + 1))
    val startY = h * (0.10f + 0.34f * fmHash01(idx * 7 + 2))
    val endX = startX + w * (0.22f + 0.26f * fmHash01(idx * 7 + 3))
    val endY = startY + h * (0.08f + 0.16f * fmHash01(idx * 7 + 4))
    val bend = h * 0.018f
    val head = sin(p * PI.toFloat()).coerceIn(0f, 1f)
    val steps = 22
    val base = 1.3.dp.toPx()
    for (i in 0 until steps) {
        val tt = p - i * 0.011f
        if (tt < 0f) break
        val x = startX + (endX - startX) * tt
        val y = startY + (endY - startY) * tt + bend * sin(tt * PI.toFloat())
        val fade = 1f - i / steps.toFloat()
        drawCircle(FmGoldCream, base * (0.35f + 0.65f * fade), Offset(x, y), alpha = 0.46f * head * fade * fade)
    }
    val hx = startX + (endX - startX) * p
    val hy = startY + (endY - startY) * p + bend * sin(p * PI.toFloat())
    drawCircle(FmGoldCream, 2.4.dp.toPx(), Offset(hx, hy), alpha = 0.30f * head)
    drawCircle(FmGoldCream, 1.1.dp.toPx(), Offset(hx, hy), alpha = 0.62f * head)
}

private fun DrawScope.drawFmVignette(w: Float, h: Float) {
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.42f)),
            center = Offset(w * 0.5f, h * 0.5f),
            radius = max(w, h) * 0.72f,
        ),
        size = Size(w, h),
    )
}
