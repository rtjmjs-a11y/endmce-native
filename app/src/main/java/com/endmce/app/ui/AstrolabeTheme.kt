package com.endmce.app.ui

import android.graphics.Paint
import android.graphics.Typeface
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ===========================================================================
// "Astrolabe gold" animated background — original vector drawing, no bitmaps.
//
// Everything is drawn with Compose Canvas on a pure black base:
//   base black → outer graduated dial (rotating) → inner orbits (reversed)
//   → zodiac constellations + labels (slow) → compass star + static stars
//   → twinkling stars + an occasional meteor (redrawn, ~15 fps) → soft vignette.
//
// The three dial layers are recorded ONCE and only their layer transform is
// updated each frame (rotation only, no alpha / offscreen buffer), so the dense
// tick rings cost nothing on the CPU side; only the small twinkle layer is
// actually redrawn. No pointer input, so it never steals touches.
// ===========================================================================

private val GoldDeep = Color(0xFFC9A45C)
private val GoldMid = Color(0xFFD9B56A)
private val GoldLight = Color(0xFFE7CF9B)
private val GoldCream = Color(0xFFF4E6C0)

/** Layer transforms refresh at ~30 fps, the redrawn twinkle layer at ~15 fps. */
private const val ROT_FRAME_NS = 33_000_000L
private const val TWINKLE_FRAME_NS = 66_000_000L

private const val OUTER_DEG_PER_SEC = 1.8f     // 200 s per turn
private const val INNER_DEG_PER_SEC = -1.125f  // 320 s per turn, reversed
private const val ZODIAC_DEG_PER_SEC = 0.75f   // 480 s per turn

/** Deterministic 0..1 hash (avoids allocating a Random on every redraw). */
private fun hash01(n: Int): Float {
    var x = n * 374761393 + 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xFFFFFF) / 16777216f
}

/** Pre-computed star field (normalised positions, dp radii, twinkle phase/speed). */
private class StarField(seed: Int, val count: Int, minDp: Float, maxDp: Float) {
    val x = FloatArray(count)
    val y = FloatArray(count)
    val r = FloatArray(count)
    val a = FloatArray(count)
    val phase = FloatArray(count)
    val speed = FloatArray(count)
    val kind = IntArray(count)

    init {
        for (i in 0 until count) {
            x[i] = hash01(seed * 977 + i * 3 + 1)
            y[i] = hash01(seed * 977 + i * 3 + 2)
            val t = hash01(seed * 977 + i * 3 + 3)
            r[i] = minDp + (maxDp - minDp) * t * t
            a[i] = 0.24f + 0.46f * hash01(seed * 977 + i * 3 + 4)
            phase[i] = hash01(seed * 977 + i * 3 + 5) * 6.2832f
            speed[i] = 0.35f + 0.95f * hash01(seed * 977 + i * 3 + 6)
            kind[i] = if (hash01(seed * 977 + i * 3 + 7) < 0.36f) 1 else 0
        }
    }
}

/** One zodiac figure: polyline between star nodes + an English label. */
private class Constellation(
    val label: String,
    val angle: Float,
    val orbit: Float,
    val scale: Float,
    val points: FloatArray,
    val edges: IntArray,
)

private val Zodiac: List<Constellation> = listOf(
    Constellation(
        "Scorpio", 78f, 0.72f, 0.085f,
        floatArrayOf(0f, 0f, 0.25f, -0.15f, 0.5f, -0.1f, 0.7f, 0.1f, 0.75f, 0.35f, 0.6f, 0.55f, 0.4f, 0.5f),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6),
    ),
    Constellation(
        "Sagittarius", 118f, 0.55f, 0.095f,
        floatArrayOf(-0.5f, 0.3f, -0.2f, 0.1f, 0.1f, 0.25f, 0.4f, 0f, 0.6f, -0.3f, 0.2f, -0.35f, -0.1f, -0.1f),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 1),
    ),
    Constellation(
        "Libra", 165f, 0.62f, 0.08f,
        floatArrayOf(-0.5f, 0.2f, 0f, 0f, 0.5f, 0.2f, -0.25f, 0.45f, 0.25f, 0.45f, 0f, -0.3f),
        intArrayOf(0, 1, 1, 2, 0, 3, 2, 4, 1, 5),
    ),
    Constellation(
        "Virgo", 205f, 0.48f, 0.085f,
        floatArrayOf(-0.4f, -0.3f, 0f, 0f, 0.4f, -0.3f, 0f, 0.4f, -0.3f, 0.6f, 0.3f, 0.6f),
        intArrayOf(0, 1, 1, 2, 1, 3, 3, 4, 3, 5),
    ),
    Constellation(
        "Cancer", 245f, 0.70f, 0.075f,
        floatArrayOf(-0.5f, 0.1f, 0f, 0f, 0.5f, 0.1f, 0f, 0.55f),
        intArrayOf(0, 1, 1, 2, 1, 3),
    ),
    Constellation(
        "Leo", 300f, 0.52f, 0.09f,
        floatArrayOf(0f, 0f, 0.3f, -0.2f, 0.55f, 0f, 0.5f, 0.35f, 0.2f, 0.5f, -0.3f, 0.45f, -0.5f, 0.2f),
        intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6),
    ),
)

/** Eight-point compass star in unit coordinates (4 long + 4 short points). */
private fun compassPath(): Path {
    val radii = floatArrayOf(1f, 0.16f, 0.55f, 0.16f)
    val path = Path()
    for (i in 0 until 16) {
        val ang = (i * 22.5f - 90f) * PI.toFloat() / 180f
        val r = radii[i % 4]
        val px = cos(ang) * r
        val py = sin(ang) * r
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    return path
}

/**
 * Full-screen animated astrolabe background. Place it as the lowest layer of
 * the app; screens should paint translucent scrims ([Palette.Backdrop] /
 * [Palette.BackdropSoft] / [Palette.Panel]) on top of it.
 */
@Composable
fun AstrolabeBackground(modifier: Modifier = Modifier) {
    var dialTime by remember { mutableFloatStateOf(0f) }
    var twinkleTime by remember { mutableFloatStateOf(0f) }
    val staticStars = remember { StarField(seed = 7, count = 84, minDp = 0.45f, maxDp = 1.5f) }
    val twinkleStars = remember { StarField(seed = 23, count = 30, minDp = 0.8f, maxDp = 2.1f) }
    val compass = remember { compassPath() }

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
                if (now - lastDial >= ROT_FRAME_NS) {
                    dialTime = sec
                    lastDial = now
                }
                if (now - lastTwinkle >= TWINKLE_FRAME_NS) {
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

        // The dial's centre is the compass star on the left; its huge rings sweep
        // across the frame to the right, like an astrolabe plate cropped by the
        // screen edge (the graduated band stays inside the right edge).
        val cx = wPx * 0.24f
        val cy = hPx * 0.46f
        val radius = min(wPx, hPx) * 0.74f
        val sideDp = with(density) { (radius * 2f).toDp() }
        val originX = (cx - radius).roundToInt()
        val originY = (cy - radius).roundToInt()

        // 1. pure black base
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black)
        }

        // 2. outer graduated dial — recorded once, only the transform animates
        Canvas(
            modifier = Modifier
                .offset { IntOffset(originX, originY) }
                .requiredSize(sideDp)
                .graphicsLayer { rotationZ = dialTime * OUTER_DEG_PER_SEC },
        ) {
            drawOuterDial(radius)
        }

        // 3. inner orbits (reversed, slower)
        Canvas(
            modifier = Modifier
                .offset { IntOffset(originX, originY) }
                .requiredSize(sideDp)
                .graphicsLayer { rotationZ = dialTime * INNER_DEG_PER_SEC },
        ) {
            drawInnerOrbits(radius)
        }

        // 4. zodiac figures + labels (slowest)
        Canvas(
            modifier = Modifier
                .offset { IntOffset(originX, originY) }
                .requiredSize(sideDp)
                .graphicsLayer { rotationZ = dialTime * ZODIAC_DEG_PER_SEC },
        ) {
            drawZodiac(radius)
        }

        // 5. static field: compass star (at the dial centre) + scattered stars
        Canvas(Modifier.fillMaxSize()) {
            drawCompass(cx, cy, radius, compass)
            drawStars(staticStars, wPx, hPx, twinkle = null)
        }

        // 6. twinkling stars + an occasional meteor (the only redrawn layer)
        Canvas(Modifier.fillMaxSize()) {
            drawStars(twinkleStars, wPx, hPx, twinkle = twinkleTime)
            drawMeteor(wPx, hPx, twinkleTime)
        }

        // 7. very light vignette for depth
        Canvas(Modifier.fillMaxSize()) {
            drawVignette(wPx, hPx)
        }
    }
}

// ---------------------------------------------------------------------------
// Dial layers
// ---------------------------------------------------------------------------

private fun DrawScope.drawOuterDial(radius: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val stroke = 1.dp.toPx()
    drawCircle(GoldLight, radius, c, alpha = 0.26f, style = Stroke(stroke))
    drawCircle(GoldLight, radius * 0.985f, c, alpha = 0.18f, style = Stroke(stroke * 0.8f))

    val ticks = 300
    val step = 2f * PI.toFloat() / ticks
    for (i in 0 until ticks) {
        val a = i * step
        val ca = cos(a)
        val sa = sin(a)
        val inner = when {
            i % 15 == 0 -> radius * 0.930f
            i % 5 == 0 -> radius * 0.948f
            else -> radius * 0.962f
        }
        val outer = radius * 0.985f
        drawLine(
            color = GoldLight,
            start = Offset(c.x + ca * inner, c.y + sa * inner),
            end = Offset(c.x + ca * outer, c.y + sa * outer),
            strokeWidth = stroke * 0.8f,
            alpha = if (i % 5 == 0) 0.30f else 0.17f,
        )
    }
    for (i in 0 until 12) {
        val a = i * (2f * PI.toFloat() / 12f)
        drawCircle(
            color = GoldCream,
            radius = 2.1.dp.toPx(),
            center = Offset(c.x + cos(a) * radius * 0.915f, c.y + sin(a) * radius * 0.915f),
            alpha = 0.42f,
        )
    }
    drawCircle(GoldLight, radius * 0.930f, c, alpha = 0.20f, style = Stroke(stroke * 0.8f))
    drawCircle(GoldLight, radius * 0.900f, c, alpha = 0.13f, style = Stroke(stroke * 0.7f))

    val fine = 120
    val fineStep = 2f * PI.toFloat() / fine
    for (i in 0 until fine) {
        val a = i * fineStep
        val ca = cos(a)
        val sa = sin(a)
        drawLine(
            color = GoldLight,
            start = Offset(c.x + ca * radius * 0.900f, c.y + sa * radius * 0.900f),
            end = Offset(c.x + ca * radius * 0.912f, c.y + sa * radius * 0.912f),
            strokeWidth = stroke * 0.7f,
            alpha = 0.14f,
        )
    }
}

private fun DrawScope.drawInnerOrbits(radius: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val stroke = 0.8.dp.toPx()
    val orbits = floatArrayOf(0.78f, 0.66f, 0.54f, 0.42f, 0.30f)
    for (i in orbits.indices) {
        drawCircle(
            color = GoldDeep,
            radius = radius * orbits[i],
            center = c,
            alpha = 0.10f + 0.03f * (i % 2),
            style = Stroke(stroke),
        )
    }
    drawDashedOrbit(radius * 0.72f, 72, 0.16f)
    drawDashedOrbit(radius * 0.48f, 60, 0.14f)
    for (i in 0 until 12) {
        val a = i * (2f * PI.toFloat() / 12f)
        val ca = cos(a)
        val sa = sin(a)
        drawLine(
            color = GoldLight,
            start = Offset(c.x + ca * radius * 0.635f, c.y + sa * radius * 0.635f),
            end = Offset(c.x + ca * radius * 0.685f, c.y + sa * radius * 0.685f),
            strokeWidth = stroke,
            alpha = 0.22f,
        )
    }
}

private fun DrawScope.drawDashedOrbit(r: Float, dashes: Int, alpha: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val step = 360f / dashes
    for (i in 0 until dashes) {
        drawArc(
            color = GoldLight,
            startAngle = i * step,
            sweepAngle = step * 0.5f,
            useCenter = false,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(r * 2f, r * 2f),
            alpha = alpha,
            style = Stroke(0.8.dp.toPx()),
        )
    }
}

private fun DrawScope.drawZodiac(radius: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        textSize = 9.sp.toPx()
        color = android.graphics.Color.argb(96, 231, 207, 155)
    }
    for (k in Zodiac) {
        val a = (k.angle * PI / 180.0).toFloat()
        val px = c.x + cos(a) * radius * k.orbit
        val py = c.y + sin(a) * radius * k.orbit
        val s = radius * k.scale
        val lineW = 0.8.dp.toPx() / s
        val dotR = 1.5.dp.toPx() / s
        withTransform({
            translate(px, py)
            rotate(k.angle + 90f, Offset.Zero)
            scale(s, s, Offset.Zero)
        }) {
            var e = 0
            while (e + 1 < k.edges.size) {
                val i0 = k.edges[e] * 2
                val i1 = k.edges[e + 1] * 2
                drawLine(
                    color = GoldLight,
                    start = Offset(k.points[i0], k.points[i0 + 1]),
                    end = Offset(k.points[i1], k.points[i1 + 1]),
                    strokeWidth = lineW,
                    alpha = 0.22f,
                )
                e += 2
            }
            var p = 0
            while (p + 1 < k.points.size) {
                drawCircle(GoldCream, dotR, Offset(k.points[p], k.points[p + 1]), alpha = 0.52f)
                p += 2
            }
            // the anchor star of the figure gets a small sparkle
            val head = Offset(k.points[0], k.points[1])
            val arm = 4.5.dp.toPx() / s
            drawLine(GoldCream, Offset(head.x - arm, head.y), Offset(head.x + arm, head.y), strokeWidth = lineW, alpha = 0.45f)
            drawLine(GoldCream, Offset(head.x, head.y - arm), Offset(head.x, head.y + arm), strokeWidth = lineW, alpha = 0.45f)
        }
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.save()
            canvas.nativeCanvas.translate(px, py)
            canvas.nativeCanvas.rotate(k.angle + 90f)
            canvas.nativeCanvas.drawText(k.label, 8.dp.toPx(), -8.dp.toPx(), labelPaint)
            canvas.nativeCanvas.restore()
        }
    }
}

// ---------------------------------------------------------------------------
// Stars / compass / meteor / vignette
// ---------------------------------------------------------------------------

private fun DrawScope.drawStars(field: StarField, w: Float, h: Float, twinkle: Float?) {
    for (i in 0 until field.count) {
        val alpha = if (twinkle == null) {
            field.a[i]
        } else {
            val pulse = 0.5f + 0.5f * sin(twinkle * field.speed[i] + field.phase[i])
            field.a[i] * (0.22f + 0.78f * pulse)
        }
        val c = Offset(field.x[i] * w, field.y[i] * h)
        val r = field.r[i] * density
        if (field.kind[i] == 0) {
            drawCircle(GoldCream, r, c, alpha = alpha)
        } else {
            drawSparkle(c, r * 3.2f, alpha)
        }
    }
}

private fun DrawScope.drawSparkle(c: Offset, arm: Float, alpha: Float) {
    val w = 0.9.dp.toPx()
    drawLine(GoldCream, Offset(c.x - arm, c.y), Offset(c.x + arm, c.y), strokeWidth = w, cap = StrokeCap.Round, alpha = alpha)
    drawLine(GoldCream, Offset(c.x, c.y - arm), Offset(c.x, c.y + arm), strokeWidth = w, cap = StrokeCap.Round, alpha = alpha)
    val d = arm * 0.45f
    drawLine(GoldCream, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d), strokeWidth = w * 0.8f, cap = StrokeCap.Round, alpha = alpha * 0.7f)
    drawLine(GoldCream, Offset(c.x - d, c.y + d), Offset(c.x + d, c.y - d), strokeWidth = w * 0.8f, cap = StrokeCap.Round, alpha = alpha * 0.7f)
    drawCircle(GoldCream, arm * 0.26f, c, alpha = (alpha * 1.2f).coerceAtMost(1f))
}

/**
 * Compass star sitting at the dial centre: dotted rays reach out to the
 * innermost orbit, the eight-point star itself is flat filled gold.
 */
private fun DrawScope.drawCompass(cx: Float, cy: Float, dialRadius: Float, path: Path) {
    val c = Offset(cx, cy)
    val starR = dialRadius * 0.13f
    val dot = 0.9.dp.toPx()
    val rays = 32
    for (i in 0 until rays) {
        val a = i * (2f * PI.toFloat() / rays)
        val ca = cos(a)
        val sa = sin(a)
        for (j in 0 until 5) {
            val rr = dialRadius * (0.17f + j * 0.0325f)
            drawCircle(GoldLight, dot, Offset(cx + ca * rr, cy + sa * rr), alpha = 0.28f - j * 0.035f)
        }
    }
    drawCircle(GoldLight, dialRadius * 0.155f, c, alpha = 0.16f, style = Stroke(0.8.dp.toPx()))
    drawCircle(GoldLight, dialRadius * 0.30f, c, alpha = 0.11f, style = Stroke(0.8.dp.toPx()))
    withTransform({
        translate(cx, cy)
        scale(starR, starR, Offset.Zero)
    }) {
        drawPath(path, GoldMid, alpha = 0.42f)
    }
    drawCircle(GoldCream, starR * 0.07f, c, alpha = 0.6f)
}

private fun DrawScope.drawMeteor(w: Float, h: Float, t: Float) {
    val period = 14f
    val cycle = t / period
    val idx = cycle.toInt()
    val p = (cycle - idx) * period / 3.2f
    if (p <= 0f || p >= 1f) return
    val startX = w * (0.04f + 0.34f * hash01(idx * 7 + 1))
    val startY = h * (0.08f + 0.52f * hash01(idx * 7 + 2))
    val endX = startX + w * (0.24f + 0.30f * hash01(idx * 7 + 3))
    val endY = startY + h * (0.05f + 0.16f * hash01(idx * 7 + 4))
    val bend = h * 0.02f
    val head = sin(p * PI.toFloat()).coerceIn(0f, 1f)
    val steps = 14
    val base = 1.5.dp.toPx()
    for (i in 0 until steps) {
        val tt = p - i * 0.012f
        if (tt < 0f) break
        val x = startX + (endX - startX) * tt
        val y = startY + (endY - startY) * tt + bend * sin(tt * PI.toFloat())
        val fade = 1f - i / steps.toFloat()
        drawCircle(GoldCream, base * (0.4f + 0.6f * fade), Offset(x, y), alpha = 0.5f * head * fade)
    }
}

private fun DrawScope.drawVignette(w: Float, h: Float) {
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.40f)),
            center = Offset(w * 0.62f, h * 0.5f),
            radius = max(w, h) * 0.78f,
        ),
        size = Size(w, h),
    )
}
