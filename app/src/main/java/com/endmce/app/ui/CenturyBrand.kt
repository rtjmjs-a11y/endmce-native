package com.endmce.app.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 世纪工艺品牌图标(icon_v18.svg, viewBox 512×512, artwork translate(3.25,0)),
// 与 endpix 默认个性签名/水印/导出同一套线稿.
private val brandIconOrbitOval = RectF(40f, 96f, 360f, 416f)
private val brandIconStrokePath: Path = Path().apply {
    moveTo(346.17f, 321.08f); arcTo(brandIconOrbitOval, 24f, 66.37f, false)
    moveTo(61.44f, 336.00f); arcTo(brandIconOrbitOval, 150f, 60f, false)
    moveTo(198.98f, 96.00f); arcTo(brandIconOrbitOval, -90.36f, 23.92f, false)
    moveTo(295.06f, 127.30f); arcTo(brandIconOrbitOval, -53.55f, 29.55f, false)
    addCircle(280.00f, 117.44f, 18f, Path.Direction.CW)
    moveTo(78f, 56f); lineTo(278f, 256f)
    moveTo(78f, 456f); lineTo(278f, 256f)
    moveTo(78f, 56f); lineTo(200.22f, 333.78f)
    moveTo(78f, 456f); lineTo(200.22f, 178.22f)
    moveTo(78f, 56f); lineTo(129.80f, 107.80f); lineTo(107.50f, 123.05f); close()
    moveTo(78f, 456f); lineTo(129.80f, 404.20f); lineTo(107.50f, 388.95f); close()
    moveTo(200.22f, 178.22f); lineTo(434.17f, 256f); lineTo(200.22f, 333.78f)
    moveTo(278f, 256f); lineTo(434.17f, 256f)
}
private val brandIconFillPath: Path = Path().apply {
    addCircle(346.17f, 321.08f, 13f, Path.Direction.CW)
    addCircle(198.98f, 416.00f, 13f, Path.Direction.CW)
    addCircle(61.44f, 336.00f, 13f, Path.Direction.CW)
    addCircle(61.44f, 176.00f, 13f, Path.Direction.CW)
    addCircle(198.98f, 96.00f, 13f, Path.Direction.CW)
    addCircle(346.17f, 190.92f, 13f, Path.Direction.CW)
    moveTo(78f, 56f); lineTo(129.80f, 107.80f); lineTo(107.50f, 123.05f); close()
    moveTo(78f, 456f); lineTo(129.80f, 404.20f); lineTo(107.50f, 388.95f); close()
}

fun drawBrandIconNative(cv: android.graphics.Canvas, left: Float, top: Float, size: Float, alpha: Int) {
    if (size <= 0f) return
    val k = size / 512f
    val save = cv.save()
    cv.translate(left + 3.25f * k, top)
    cv.scale(k, k)
    val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        this.alpha = alpha
        style = Paint.Style.FILL
    }
    val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        this.alpha = alpha
        style = Paint.Style.STROKE
        strokeWidth = 12f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    cv.drawPath(brandIconFillPath, fp)
    cv.drawPath(brandIconStrokePath, sp)
    cv.restoreToCount(save)
}

/** 世纪工艺品牌标识: 图标 + 两行文本 ("Century Craftsmanship" / "世纪工艺"). */
@Composable
fun CenturyBrandLockup(
    modifier: Modifier = Modifier,
    iconSize: Dp = 36.dp,
    alpha: Float = 1f,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(iconSize)) {
            drawBrandIconNative(
                drawContext.canvas.nativeCanvas,
                0f, 0f, size.width, (255 * alpha).toInt().coerceIn(0, 255),
            )
        }
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                "Century Craftsmanship",
                color = Palette.TextHi.copy(alpha = alpha),
                fontSize = 14.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                "世纪工艺",
                color = Palette.TextHi.copy(alpha = alpha * 0.92f),
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
            )
        }
    }
}
