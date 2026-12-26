package com.endmce.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ===========================================================================
// HSV colour picker (endpix HsvDialog, endmce grey-white styling).
//
// Square mode  : vertical hue strip (cached 1×256 bitmap) + SV square
//                (cached 128×128 bitmap, rebuilt only when the hue moves by
//                more than 2°).
// Wheel mode   : sweep-gradient hue ring + the same cached SV square inside.
// H / S / V / A sliders, old/new swatches, hex field, cancel / confirm.
//
// The brush colour is pushed live (throttled to ~30 fps) so the canvas follows
// the finger; cancel restores the original colour, confirm keeps the new one.
// ===========================================================================

private fun buildHueBitmap(n: Int = 256): ImageBitmap {
    val px = IntArray(n)
    val hsv = FloatArray(3)
    hsv[1] = 1f
    hsv[2] = 1f
    for (i in 0 until n) {
        hsv[0] = i * 360f / n
        px[i] = android.graphics.Color.HSVToColor(hsv)
    }
    return Bitmap.createBitmap(px, 1, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private fun buildSvBitmap(hue: Float, n: Int = 128): ImageBitmap {
    val pure = android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
    val hr = (pure shr 16) and 255
    val hg = (pure shr 8) and 255
    val hb = pure and 255
    val px = IntArray(n * n)
    for (y in 0 until n) {
        val vv = 1f - (y + 0.5f) / n
        val base = y * n
        for (x in 0 until n) {
            val ss = (x + 0.5f) / n
            val r = ((255f * (1f - ss) + hr * ss) * vv).roundToInt().coerceIn(0, 255)
            val g = ((255f * (1f - ss) + hg * ss) * vv).roundToInt().coerceIn(0, 255)
            val b = ((255f * (1f - ss) + hb * ss) * vv).roundToInt().coerceIn(0, 255)
            px[base + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
internal fun LightHsvDialog(
    initial: Int,
    onColor: (Int) -> Unit,
    onConfirm: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    val startHsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var h by remember { mutableFloatStateOf(startHsv[0]) }
    var s by remember { mutableFloatStateOf(startHsv[1]) }
    var v by remember { mutableFloatStateOf(startHsv[2]) }
    var a by remember { mutableFloatStateOf(((initial ushr 24) and 255) / 255f) }
    var mode by remember { mutableIntStateOf(0) }
    var hex by remember { mutableStateOf(lightHexOf(initial)) }
    val tmp = remember { FloatArray(3) }
    val lastPush = remember { longArrayOf(0L) }
    val onColorLatest = rememberUpdatedState(onColor)

    fun argb(): Int {
        tmp[0] = h
        tmp[1] = s
        tmp[2] = v
        val c = android.graphics.Color.HSVToColor(tmp)
        return (c and 0x00FFFFFF) or ((a * 255f).roundToInt().coerceIn(0, 255) shl 24)
    }

    fun push(force: Boolean = false) {
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now - lastPush[0] < 33L) return
        lastPush[0] = now
        val c = argb()
        hex = lightHexOf(c)
        onColorLatest.value(c)
    }

    fun applyArgb(c: Int) {
        android.graphics.Color.colorToHSV(c, tmp)
        h = tmp[0]
        s = tmp[1]
        v = tmp[2]
        a = ((c ushr 24) and 255) / 255f
    }

    BackHandler { onCancel() }

    val cfg = LocalConfiguration.current
    val panelMaxH = (cfg.screenHeightDp * 0.92f).dp
    val landscape = cfg.screenHeightDp < cfg.screenWidthDp
    val pickerH = if (landscape) 132.dp else 216.dp

    // Cached pickers: the hue strip never changes, the SV square only rebuilds
    // when the hue moves by more than 2 degrees.
    val hueBitmap = remember { buildHueBitmap() }
    val hueKey = (h / 2f).roundToInt() * 2f
    val svBitmap = remember(hueKey) { buildSvBitmap(hueKey) }
    val current = argb()

    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scrimAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "hsvScrim",
    )
    val panelScale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.90f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "hsvScale",
    )
    val panelRise by animateFloatAsState(
        targetValue = if (shown) 0f else 20f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "hsvRise",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f * scrimAlpha)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(336.dp)
                .heightIn(max = panelMaxH)
                .graphicsLayer {
                    scaleX = panelScale
                    scaleY = panelScale
                    alpha = scrimAlpha
                    translationY = panelRise * density
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .padding(SoftShadowRoom)
                .softBottomShadow(ShapeLarge, elevation = 14.dp, strong = true)
                .clip(ShapeLarge)
                .background(Palette.Panel)
                .border(1.dp, Palette.Line, ShapeLarge)
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "HSV",
                    color = Palette.TextHi,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                HsvModeChip("方块", mode == 0) { mode = 0 }
                Spacer(Modifier.width(6.dp))
                HsvModeChip("色环", mode == 1) { mode = 1 }
            }
            Spacer(Modifier.height(10.dp))

            // old / new + hex
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("原色", color = Palette.TextLow, fontSize = 10.sp)
                Spacer(Modifier.width(4.dp))
                LightCheckerSwatch(initial, selected = false, size = 22.dp)
                Spacer(Modifier.width(10.dp))
                Text("新色", color = Palette.TextLow, fontSize = 10.sp)
                Spacer(Modifier.width(4.dp))
                LightCheckerSwatch(current, selected = false, size = 22.dp)
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = hex,
                    onValueChange = { text ->
                        hex = text
                        val c = lightParseHex(text)
                        if (c != null) {
                            applyArgb(c)
                            push(force = true)
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = Palette.TextHi,
                        fontSize = 11.5.sp,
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
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            inner()
                        }
                    },
                )
            }
            Spacer(Modifier.height(10.dp))

            if (mode == 0) {
                Row(Modifier.fillMaxWidth().height(pickerH)) {
                    HsvHueStrip(h, hueBitmap, Modifier.width(28.dp).fillMaxSize()) {
                        h = it
                        push()
                    }
                    Spacer(Modifier.width(8.dp))
                    HsvSvSquare(s, v, svBitmap, Modifier.weight(1f).fillMaxSize()) { ns, nv ->
                        s = ns
                        v = nv
                        push()
                    }
                }
            } else {
                HsvWheel(h, s, v, svBitmap, Modifier.fillMaxWidth().height(pickerH)) { nh, ns, nv ->
                    h = nh
                    s = ns
                    v = nv
                    push()
                }
            }

            Spacer(Modifier.height(8.dp))
            HsvSlider("H", h / 360f, "${h.roundToInt()}°", { f ->
                h = (f * 360f).coerceIn(0f, 360f)
                push()
            }) {
                drawRect(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Red, Color.Yellow, Color.Green, Color.Cyan,
                            Color.Blue, Color.Magenta, Color.Red,
                        ),
                    ),
                )
            }
            HsvSlider("S", s, "${(s * 100f).roundToInt()}%", { f ->
                s = f.coerceIn(0f, 1f)
                push()
            }) {
                val pure = android.graphics.Color.HSVToColor(floatArrayOf(h, 1f, v))
                drawRect(Brush.horizontalGradient(listOf(Color(0xFFFFFFFF), Color(pure))))
            }
            HsvSlider("V", v, "${(v * 100f).roundToInt()}%", { f ->
                v = f.coerceIn(0f, 1f)
                push()
            }) {
                val pure = android.graphics.Color.HSVToColor(floatArrayOf(h, s, 1f))
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF000000), Color(pure))))
            }
            HsvSlider("A", a, "${(a * 100f).roundToInt()}%", { f ->
                a = f.coerceIn(0f, 1f)
                push()
            }) {
                val opaque = current or (0xFF shl 24)
                drawRect(Color(0xFF3A3F48))
                drawRect(Brush.horizontalGradient(listOf(Color(0x00FFFFFF), Color(opaque))))
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlatTextButton("取消", onCancel, Palette.TextHi, container = Palette.PanelHi)
                Spacer(Modifier.width(8.dp))
                FlatTextButton(
                    text = "确认",
                    onClick = { onConfirm(argb()) },
                    color = Palette.Accent,
                    filled = true,
                )
            }
        }
    }
}

@Composable
private fun HsvModeChip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(26.dp)
            .softBottomShadow(ShapeSmall, elevation = 4.dp)
            .clip(ShapeSmall)
            .background(if (on) Palette.AccentSoft else Palette.PanelHi)
            .border(1.dp, if (on) Palette.Accent else Palette.Line, ShapeSmall)
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (on) Palette.Accent else Palette.TextHi, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun HsvHueStrip(
    h: Float,
    bitmap: ImageBitmap,
    modifier: Modifier,
    onChange: (Float) -> Unit,
) {
    val latest = rememberUpdatedState(onChange)
    Box(
        modifier = modifier
            .clip(ShapeSmall)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val hh = size.height.toFloat().coerceAtLeast(1f)
                    latest.value((down.position.y / hh).coerceIn(0f, 0.9999f) * 360f)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.pressed } ?: break
                        ch.consume()
                        latest.value((ch.position.y / hh).coerceIn(0f, 0.9999f) * 360f)
                    }
                }
            },
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
            filterQuality = FilterQuality.Low,
        )
        Canvas(Modifier.fillMaxSize()) {
            val py = (h / 360f).coerceIn(0f, 1f) * size.height
            drawRect(
                color = Color.White,
                topLeft = Offset(0f, py - 1.5f),
                size = Size(size.width, 3f),
                style = Stroke(1.2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun HsvSvSquare(
    s: Float,
    v: Float,
    bitmap: ImageBitmap,
    modifier: Modifier,
    onChange: (Float, Float) -> Unit,
) {
    val latest = rememberUpdatedState(onChange)
    Box(
        modifier = modifier
            .clip(ShapeSmall)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val hh = size.height.toFloat().coerceAtLeast(1f)
                    latest.value(
                        (down.position.x / w).coerceIn(0f, 1f),
                        1f - (down.position.y / hh).coerceIn(0f, 1f),
                    )
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.pressed } ?: break
                        ch.consume()
                        latest.value(
                            (ch.position.x / w).coerceIn(0f, 1f),
                            1f - (ch.position.y / hh).coerceIn(0f, 1f),
                        )
                    }
                }
            },
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
            filterQuality = FilterQuality.Low,
        )
        Canvas(Modifier.fillMaxSize()) {
            val px = s.coerceIn(0f, 1f) * size.width
            val py = (1f - v.coerceIn(0f, 1f)) * size.height
            drawCircle(Color.White, 6.dp.toPx(), Offset(px, py), style = Stroke(2.dp.toPx()))
            drawCircle(Color.Black, 7.5.dp.toPx(), Offset(px, py), style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
private fun HsvWheel(
    h: Float,
    s: Float,
    v: Float,
    svBitmap: ImageBitmap,
    modifier: Modifier,
    onChange: (Float, Float, Float) -> Unit,
) {
    val latest = rememberUpdatedState(onChange)
    val hNow = rememberUpdatedState(h)
    val sNow = rememberUpdatedState(s)
    val vNow = rememberUpdatedState(v)
    BoxWithConstraints(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                var zone = -1
                fun apply(p: Offset) {
                    val w = size.width.toFloat()
                    val hh = size.height.toFloat()
                    val cx = w / 2f
                    val cy = hh / 2f
                    val minDim = min(w, hh)
                    val outerR = minDim / 2f
                    val ringPx = 18.dp.toPx()
                    val dx = p.x - cx
                    val dy = p.y - cy
                    val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    if (zone < 0) zone = if (dist > outerR - ringPx) 1 else 2
                    if (zone == 1) {
                        val ang = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                        latest.value((ang + 360f) % 360f, sNow.value, vNow.value)
                    } else {
                        val innerD = (minDim - ringPx * 2f).coerceAtLeast(1f)
                        val half = (innerD * (173f / 264f)) / 2f
                        val nx = dx.coerceIn(-half, half)
                        val ny = dy.coerceIn(-half, half)
                        latest.value(
                            hNow.value,
                            nx / half * 0.5f + 0.5f,
                            1f - (ny / half * 0.5f + 0.5f),
                        )
                    }
                }
                apply(down.position)
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.pressed } ?: break
                    ch.consume()
                    apply(ch.position)
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val minSide = if (maxWidth < maxHeight) maxWidth else maxHeight
        val inner = (minSide - 36.dp).coerceAtLeast(24.dp)
        val square = inner * (173f / 264f)
        Canvas(Modifier.fillMaxSize()) {
            val ringPx = 18.dp.toPx()
            val rad = size.minDimension / 2f - ringPx / 2f
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(
                        Color.Red, Color.Yellow, Color.Green, Color.Cyan,
                        Color.Blue, Color.Magenta, Color.Red,
                    ),
                ),
                radius = rad,
                center = Offset(size.width / 2f, size.height / 2f),
                style = Stroke(ringPx),
            )
            val ang = Math.toRadians(h.toDouble())
            drawCircle(
                color = Color.White,
                radius = 5.dp.toPx(),
                center = Offset(
                    size.width / 2f + (rad * cos(ang)).toFloat(),
                    size.height / 2f + (rad * sin(ang)).toFloat(),
                ),
                style = Stroke(2.dp.toPx()),
            )
        }
        Box(Modifier.size(square).clip(ShapeSmall)) {
            Image(
                bitmap = svBitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.Low,
            )
            Canvas(Modifier.fillMaxSize()) {
                val px = s.coerceIn(0f, 1f) * size.width
                val py = (1f - v.coerceIn(0f, 1f)) * size.height
                drawCircle(Color.White, 6.dp.toPx(), Offset(px, py), style = Stroke(2.dp.toPx()))
                drawCircle(Color.Black, 7.5.dp.toPx(), Offset(px, py), style = Stroke(1.dp.toPx()))
            }
        }
    }
}

@Composable
private fun HsvSlider(
    label: String,
    value: Float,
    valueText: String,
    onChange: (Float) -> Unit,
    track: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
) {
    val latest = rememberUpdatedState(onChange)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(26.dp),
    ) {
        Text(label, color = Palette.TextLow, fontSize = 10.sp, modifier = Modifier.width(20.dp))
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
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(bx, out),
                        size = Size(hw, (size.height - out * 2f).coerceAtLeast(1f)),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx()),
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
