package com.endmce.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min

internal const val LIGHT_MAX_DIMENSION = 8192
internal const val LIGHT_MAX_PIXELS = 40_000_000L

/**
 * Canvas resize dialog (endpix ResizeCanvasPanel): current size, new width /
 * height with steppers, ratio lock, 3×3 anchor, live preview. Content keeps its
 * position relative to the anchor, everything else becomes transparent.
 */
@Composable
internal fun LightResizeDialog(
    currentW: Int,
    currentH: Int,
    onDismiss: () -> Unit,
    onApply: (Int, Int, Int, Int) -> Unit,
) {
    var wText by remember { mutableStateOf(currentW.toString()) }
    var hText by remember { mutableStateOf(currentH.toString()) }
    var ax by remember { mutableIntStateOf(1) }
    var ay by remember { mutableIntStateOf(1) }
    var ratioLock by remember { mutableStateOf(false) }

    val w = wText.toIntOrNull() ?: 0
    val h = hText.toIntOrNull() ?: 0
    val error = when {
        w <= 0 || h <= 0 -> "请输入宽高"
        w > LIGHT_MAX_DIMENSION || h > LIGHT_MAX_DIMENSION ->
            "单边最大 $LIGHT_MAX_DIMENSION px"
        w.toLong() * h.toLong() > LIGHT_MAX_PIXELS ->
            "总像素不能超过 4000 万"
        else -> null
    }

    fun setW(next: Int) {
        val v = next.coerceIn(1, LIGHT_MAX_DIMENSION)
        wText = v.toString()
        if (ratioLock && currentW > 0) {
            hText = (v.toLong() * currentH / currentW).coerceIn(1, LIGHT_MAX_DIMENSION.toLong()).toString()
        }
    }

    fun setH(next: Int) {
        val v = next.coerceIn(1, LIGHT_MAX_DIMENSION)
        hText = v.toString()
        if (ratioLock && currentH > 0) {
            wText = (v.toLong() * currentW / currentH).coerceIn(1, LIGHT_MAX_DIMENSION.toLong()).toString()
        }
    }

    FlatDialog(onDismiss) {
        DialogTitle("调整大小")
        Spacer(Modifier.height(4.dp))
        Text(
            text = "当前 $currentW×$currentH",
            color = Palette.TextLow,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(10.dp))
        ResizePreview(
            curW = currentW,
            curH = currentH,
            newW = w.coerceAtLeast(1),
            newH = h.coerceAtLeast(1),
            ax = ax,
            ay = ay,
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("宽度", color = Palette.TextLow, fontSize = 10.sp, modifier = Modifier.width(96.dp), textAlign = TextAlign.Center)
            Spacer(Modifier.width(24.dp))
            Text("高度", color = Palette.TextLow, fontSize = 10.sp, modifier = Modifier.width(96.dp), textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ResizeField(wText, { t -> wText = t.filter { it.isDigit() }.take(5) }, "宽度")
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("×", color = Palette.TextLow, fontSize = 14.sp)
            }
            ResizeField(hText, { t -> hText = t.filter { it.isDigit() }.take(5) }, "高度")
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepButton("−", "宽度减一") { setW((w - 1).coerceAtLeast(1)) }
            Spacer(Modifier.width(6.dp))
            StepButton("+", "宽度加一") { setW(w + 1) }
            Spacer(Modifier.width(24.dp))
            StepButton("−", "高度减一") { setH((h - 1).coerceAtLeast(1)) }
            Spacer(Modifier.width(6.dp))
            StepButton("+", "高度加一") { setH(h + 1) }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            LightSquareBtn(
                LightMenuBtn(0, LG_FIT, "比例锁", selected = ratioLock),
            ) { ratioLock = !ratioLock }
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (ratioLock) "已锁定宽高比" else "自由宽高",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text("锚点（内容按锚点保留，其余透明）", color = Palette.TextLow, fontSize = 10.5.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column {
                for (yy in 0..2) {
                    Row {
                        for (xx in 0..2) {
                            val on = ax == xx && ay == yy
                            Box(
                                modifier = Modifier
                                    .padding(2.dp)
                                    .size(26.dp)
                                    .softBottomShadow(ShapeSmall, elevation = 4.dp)
                                    .clip(ShapeSmall)
                                    .background(if (on) Palette.AccentSoft else Palette.PanelHi)
                                    .border(1.dp, if (on) Palette.Accent else Palette.Line, ShapeSmall)
                                    .pressable {
                                        ax = xx
                                        ay = yy
                                    }
                                    .semantics { contentDescription = "锚点 ${xx + 1},${yy + 1}" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .size(if (on) 8.dp else 5.dp)
                                        .clip(ShapeSmall)
                                        .background(if (on) Palette.Accent else Palette.TextLow),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(anchorLabel(ax, ay), color = Palette.Accent, fontSize = 12.sp)
                Spacer(Modifier.height(3.dp))
                Text("超出部分裁切，新增区域透明", color = Palette.TextLow, fontSize = 10.sp)
            }
        }
        val err = error
        if (err != null) {
            Spacer(Modifier.height(8.dp))
            Text(err, color = Palette.Danger, fontSize = 11.sp)
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton("取消", onDismiss, Palette.TextHi, container = Palette.PanelHi)
            Spacer(Modifier.width(8.dp))
            FlatTextButton(
                text = "应用",
                onClick = { if (err == null) onApply(w, h, ax, ay) },
                color = Palette.Accent,
                filled = true,
                enabled = err == null,
            )
        }
    }
}

private fun anchorLabel(ax: Int, ay: Int): String {
    val v = when (ay) {
        0 -> "上"
        1 -> "中"
        else -> "下"
    }
    val h = when (ax) {
        0 -> "左"
        1 -> "中"
        else -> "右"
    }
    return if (ax == 1 && ay == 1) "居中" else "$v$h"
}

@Composable
private fun ResizeField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = TextStyle(
            color = Palette.TextHi,
            fontSize = 18.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        ),
        cursorBrush = SolidColor(Palette.Accent),
        modifier = Modifier
            .width(96.dp)
            .clip(ShapeSmall)
            .background(Palette.Ink)
            .border(1.dp, Palette.Line, ShapeSmall)
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .semantics { contentDescription = "$label 输入" },
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.Center) { inner() }
        },
    )
}

@Composable
private fun StepButton(text: String, description: String, onClick: () -> Unit) {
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
        Text(text, color = Palette.TextHi, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun ResizePreview(
    curW: Int,
    curH: Int,
    newW: Int,
    newH: Int,
    ax: Int,
    ay: Int,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .clip(ShapeSmall)
            .background(Palette.Ink)
            .border(1.dp, Palette.Line, ShapeSmall),
    ) {
        val cell = 8.dp.toPx()
        var yy = 0f
        var row = 0
        while (yy < size.height) {
            var xx = 0f
            var col = 0
            while (xx < size.width) {
                if (((row + col) and 1) == 0) {
                    drawRect(Color(0xFF1B1F24), Offset(xx, yy), Size(cell, cell))
                }
                xx += cell
                col++
            }
            yy += cell
            row++
        }
        val pad = 6.dp.toPx()
        val sc = min(
            (size.width - pad * 2) / max(curW, newW).toFloat(),
            (size.height - pad * 2) / max(curH, newH).toFloat(),
        ).coerceAtLeast(0.0001f)
        val nw = newW * sc
        val nh = newH * sc
        val nx = (size.width - nw) * 0.5f
        val ny = (size.height - nh) * 0.5f
        val ow = curW * sc
        val oh = curH * sc
        val ox = nx + when (ax) {
            0 -> 0f
            1 -> (nw - ow) * 0.5f
            else -> nw - ow
        }
        val oy = ny + when (ay) {
            0 -> 0f
            1 -> (nh - oh) * 0.5f
            else -> nh - oh
        }
        drawRect(Color(0x66888888), Offset(ox, oy), Size(max(2f, ow), max(2f, oh)))
        drawRect(
            color = Color(0xFFF24A4A),
            topLeft = Offset(nx, ny),
            size = Size(nw, nh),
            style = Stroke(1.5.dp.toPx()),
        )
    }
}
