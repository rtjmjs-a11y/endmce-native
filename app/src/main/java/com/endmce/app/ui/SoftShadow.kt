package com.endmce.app.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 悬浮 UI（对话框 / 子菜单 / 侧栏面板 / 提示条）统一使用的外部柔和投影 —— 与 endpix
 * `EpEffects.epSoftShadow` 完全同一套算法与数值：
 *
 *  - 12 层外扩轮廓叠加，用「望远镜式」alpha 逼近 `maxAlpha * (1 - t)^2` 的高斯衰减；
 *  - 外扩半径 4.5dp，整体向下偏移 2.16dp（只画在元素**外部下方**，没有内阴影 / 渐变）；
 *  - `strong = true` 时 maxAlpha = 0.70（子菜单），否则 0.58（普通对话框）。
 *
 * 画在 `drawBehind` 里且**必须写在 `clip` 之前**，这样投影才会落在圆角之外；
 * 投影会画出元素自身边界约 6.7dp（半径 + 偏移），所以调用方要保证周围留有
 * [SoftShadowRoom] 的空隙，否则会被 Dialog 窗口 / 父布局裁掉。
 */
private val SOFT_SHADOW_RADIUS = 4.5.dp
private val SOFT_SHADOW_DY = 2.16.dp
private const val SOFT_SHADOW_LAYERS = 12
private const val SOFT_SHADOW_MAX_ALPHA = 0.58f
private const val SOFT_SHADOW_MAX_ALPHA_STRONG = 0.70f

/** 投影需要的外围空隙（4.5dp 半径 + 2.16dp 下偏移 ≈ 6.7dp，取整留余量）。 */
val SoftShadowRoom: Dp = 8.dp

/**
 * 每一层的 alpha（index 0 = 最外层 k = 12 … index 11 = 最内层 k = 1），
 * 与 endpix 的 `a = 1 - (1 - cPrev) / (1 - cCur)` 一致；预先算好，绘制时零分配。
 */
private fun softShadowLayerAlphas(maxAlpha: Float): FloatArray =
    FloatArray(SOFT_SHADOW_LAYERS) { i ->
        val k = SOFT_SHADOW_LAYERS - i
        val tPrev = (k - 1).toFloat() / SOFT_SHADOW_LAYERS
        val tCur = k.toFloat() / SOFT_SHADOW_LAYERS
        val cPrev = maxAlpha * (1f - tPrev) * (1f - tPrev)
        val cCur = maxAlpha * (1f - tCur) * (1f - tCur)
        (1f - (1f - cPrev) / (1f - cCur)).coerceIn(0f, 1f)
    }

internal val SoftShadowAlphas = softShadowLayerAlphas(SOFT_SHADOW_MAX_ALPHA)
internal val SoftShadowAlphasStrong = softShadowLayerAlphas(SOFT_SHADOW_MAX_ALPHA_STRONG)

/**
 * 外部柔和黑色投影（只画在元素外部下方，不做内部渐变 / 内阴影）。
 *
 * @param shape      元素自身的轮廓（圆角 / 矩形），投影按它逐层外扩。
 * @param elevation  开关语义：`<= 0dp` 时完全不画（面板内部条目用它避免出现阴影）。
 * @param strong     子菜单 / 侧栏用 `true`（maxAlpha 0.70），普通对话框用默认 0.58。
 */
fun Modifier.softBottomShadow(
    shape: Shape = RoundedCornerShape(4.dp),
    elevation: Dp = 6.dp,
    strong: Boolean = false,
): Modifier {
    if (elevation <= 0.dp) return this
    val alphas = if (strong) SoftShadowAlphasStrong else SoftShadowAlphas
    return this.drawBehind {
        val radius = SOFT_SHADOW_RADIUS.toPx()
        val dy = SOFT_SHADOW_DY.toPx()
        val outline = shape.createOutline(size, layoutDirection, this)
        // 元素自身的轮廓路径：把阴影裁剪到「形状外部」，避免半透明按钮/徽章/
        // 圆弧卡片透过背景看到背后的黑色阴影（内部发黑/渐变）。
        val base = Path()
        when (outline) {
            is Outline.Rounded -> base.addRoundRect(outline.roundRect)
            is Outline.Rectangle -> base.addRect(outline.rect)
            is Outline.Generic -> base.addPath(outline.path)
            else -> return@drawBehind
        }
        val nc = drawContext.canvas
        nc.save()
        nc.clipPath(base, ClipOp.Difference)
        if (outline is Outline.Generic) {
            // 任意轮廓（圆弧 / 自定义形状）：沿真实路径用圆角描边逐层外扩，
            // 保证阴影形状严格跟随曲线，而不是矩形近似或直接缺失。
            val gpath = outline.path
            for (i in alphas.indices) {
                val a = alphas[i]
                if (a <= 0.0005f) continue
                val spread = radius * ((SOFT_SHADOW_LAYERS - i).toFloat() / SOFT_SHADOW_LAYERS)
                if (spread <= 0f) continue
                translate(0f, dy) {
                    drawPath(
                        gpath, Color.Black, alpha = a,
                        style = Stroke(width = spread * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
            nc.restore()
            return@drawBehind
        }
        val path = Path()
        for (i in alphas.indices) {
            val a = alphas[i]
            if (a <= 0.0005f) continue
            val spread = radius * ((SOFT_SHADOW_LAYERS - i).toFloat() / SOFT_SHADOW_LAYERS)
            path.reset()
            when (outline) {
                is Outline.Rounded -> {
                    val r = outline.roundRect
                    path.addRoundRect(
                        RoundRect(
                            left = r.left - spread,
                            top = r.top - spread + dy,
                            right = r.right + spread,
                            bottom = r.bottom + spread + dy,
                            topLeftCornerRadius = CornerRadius(
                                (r.topLeftCornerRadius.x + spread).coerceAtLeast(0f),
                                (r.topLeftCornerRadius.y + spread).coerceAtLeast(0f),
                            ),
                            topRightCornerRadius = CornerRadius(
                                (r.topRightCornerRadius.x + spread).coerceAtLeast(0f),
                                (r.topRightCornerRadius.y + spread).coerceAtLeast(0f),
                            ),
                            bottomRightCornerRadius = CornerRadius(
                                (r.bottomRightCornerRadius.x + spread).coerceAtLeast(0f),
                                (r.bottomRightCornerRadius.y + spread).coerceAtLeast(0f),
                            ),
                            bottomLeftCornerRadius = CornerRadius(
                                (r.bottomLeftCornerRadius.x + spread).coerceAtLeast(0f),
                                (r.bottomLeftCornerRadius.y + spread).coerceAtLeast(0f),
                            ),
                        )
                    )
                }
                is Outline.Rectangle -> {
                    val r = outline.rect
                    path.addRect(
                        Rect(
                            left = r.left - spread,
                            top = r.top - spread + dy,
                            right = r.right + spread,
                            bottom = r.bottom + spread + dy,
                        )
                    )
                }
                else -> continue
            }
            drawPath(path, Color.Black, alpha = a)
        }
        nc.restore()
    }
}

/**
 * 任意路径（曲线 / 圆弧 / 自定义形状）的外部柔和阴影，使用「填充 + 圆角描边」逐层
 * 沿真实轮廓外扩（Minkowski 圆角扩张），alpha 与 [Modifier.softBottomShadow] 完全一致。
 * 供 `android.graphics.Canvas` 手绘 UI（如编辑器选区手柄的曲线笔尖）使用。
 */
fun Canvas.drawSoftBottomShadowPath(
    path: AndroidPath,
    density: Float,
    paint: Paint,
    strong: Boolean = false,
) {
    val alphas = if (strong) SoftShadowAlphasStrong else SoftShadowAlphas
    val radius = SOFT_SHADOW_RADIUS.value * density
    val dy = SOFT_SHADOW_DY.value * density
    val oldStyle = paint.style
    val oldJoin = paint.strokeJoin
    val oldCap = paint.strokeCap
    val oldWidth = paint.strokeWidth
    val oldAlpha = paint.alpha
    save()
    clipOutPath(path)
    paint.style = Paint.Style.STROKE
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeCap = Paint.Cap.ROUND
    for (i in alphas.indices) {
        val a = alphas[i]
        if (a <= 0.0005f) continue
        val spread = radius * ((SOFT_SHADOW_LAYERS - i).toFloat() / SOFT_SHADOW_LAYERS)
        if (spread <= 0f) continue
        translate(0f, dy)
        paint.alpha = (a * 255f + 0.5f).toInt().coerceIn(0, 255)
        paint.strokeWidth = spread * 2f
        drawPath(path, paint)
        translate(0f, -dy)
    }
    restore()
    paint.style = oldStyle
    paint.strokeJoin = oldJoin
    paint.strokeCap = oldCap
    paint.strokeWidth = oldWidth
    paint.alpha = oldAlpha
}

/**
 * [Modifier.softBottomShadow] 的 `android.graphics.Canvas` 版本（代码补全弹窗用），
 * 数值与图层完全一致：12 层外扩圆角矩形，maxAlpha 0.58 / strong 0.70。
 *
 * @param rect         弹窗自身的矩形。
 * @param cornerRadius 弹窗自身的圆角半径（px）。
 * @param density      `resources.displayMetrics.density`，用来把 4.5dp / 2.16dp 换成 px。
 * @param paint        纯黑填充画笔（会被逐层改写 alpha，调用后请自行复位）。
 */
fun Canvas.drawSoftBottomShadow(
    rect: RectF,
    cornerRadius: Float,
    density: Float,
    paint: Paint,
    strong: Boolean = true,
) {
    val alphas = if (strong) SoftShadowAlphasStrong else SoftShadowAlphas
    val radius = SOFT_SHADOW_RADIUS.value * density
    val dy = SOFT_SHADOW_DY.value * density
    val out = RectF()
    val base = AndroidPath().apply {
        addRoundRect(rect, cornerRadius, cornerRadius, AndroidPath.Direction.CW)
    }
    val oldAlpha = paint.alpha
    val oldStyle = paint.style
    save()
    clipOutPath(base)
    paint.style = Paint.Style.FILL
    for (i in alphas.indices) {
        val a = alphas[i]
        if (a <= 0.0005f) continue
        val spread = radius * ((SOFT_SHADOW_LAYERS - i).toFloat() / SOFT_SHADOW_LAYERS)
        out.set(
            rect.left - spread,
            rect.top - spread + dy,
            rect.right + spread,
            rect.bottom + spread + dy,
        )
        paint.alpha = (a * 255f + 0.5f).toInt().coerceIn(0, 255)
        drawRoundRect(out, cornerRadius + spread, cornerRadius + spread, paint)
    }
    restore()
    paint.alpha = oldAlpha
    paint.style = oldStyle
}
