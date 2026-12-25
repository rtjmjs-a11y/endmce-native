package com.endmce.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint as AndroidPaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One `[turret_*]` image mount used by the unit preview. */
data class RwUnitTurretSpec(
    val name: String,
    val x: Float,
    val y: Float,
    val imageRaw: String,
    val idleDir: Float,
)

/** One `[leg_*]` / `[arm_*]` image set used by the unit preview. */
data class RwUnitLegSpec(
    val name: String,
    val x: Float,
    val y: Float,
    val legRaw: String,
    val middleRaw: String,
    val footRaw: String,
    val endRaw: String,
)

/** Parsed RW unit graphics definition for the floating unit preview. */
data class RwUnitPreviewSpec(
    val fileKey: String,
    val unitName: String,
    val imageRaw: String,
    /** NONE / AUTO / AUTO_ANIMATED / FILE */
    val shadowMode: String,
    val shadowRaw: String,
    val backRaw: String,
    val backAlwaysFull: Boolean,
    val turretImageRaw: String,
    val totalFrames: Int,
    val frameWidthCfg: Int,
    val frameHeightCfg: Int,
    val defaultFrame: Int,
    val imageScaleCfg: Float,
    val scaleImagesTo: Float,
    val globalScale: Float,
    val turretImageScaleCfg: Float,
    val scaleTurretImagesTo: Float,
    val imageOffsetX: Float,
    val imageOffsetY: Float,
    val imageOffsetH: Float,
    val shadowOffsetX: Float,
    val shadowOffsetY: Float,
    val shadowFrames: Boolean,
    val movingStart: Int,
    val movingEnd: Int,
    val movingSpeed: Float,
    val turrets: List<RwUnitTurretSpec>,
    val legs: List<RwUnitLegSpec>,
) {
    val frameCount: Int get() = totalFrames.coerceAtLeast(1)

    /** Frames to cycle for the movement animation, or null when static. */
    fun movingRange(): IntRange? {
        val total = frameCount
        if (movingEnd >= movingStart && movingStart >= 0) {
            val s = movingStart.coerceIn(0, total - 1)
            val e = movingEnd.coerceIn(s, total - 1)
            return if (e > s) s..e else null
        }
        // No explicit movement animation: keep the configured default frame
        // static (a multi-frame spritesheet does not necessarily mean walking).
        return null
    }

    fun frameDelayMs(): Long {
        if (movingEnd >= movingStart && movingStart >= 0) {
            val sp = if (movingSpeed > 0f) movingSpeed else 6f
            return ((sp * 1000f) / 60f).roundToInt().toLong().coerceIn(70L, 400L)
        }
        return 280L
    }
}

data class RwUnitTurretAsset(val spec: RwUnitTurretSpec, val bitmap: Bitmap?)
data class RwUnitLegAsset(
    val spec: RwUnitLegSpec,
    val leg: Bitmap?,
    val middle: Bitmap?,
    val foot: Bitmap?,
    val end: Bitmap?,
)

/** Spec + decoded image assets for the unit preview panel. */
data class RwUnitPreviewData(
    val spec: RwUnitPreviewSpec,
    val main: Bitmap?,
    val shadow: Bitmap?,
    val back: Bitmap?,
    val turrets: List<RwUnitTurretAsset>,
    val legs: List<RwUnitLegAsset>,
    val missingImage: String?,
)

/**
 * Rusted Warfare unit image preview (first version):
 *  - parses `[graphics] image / image_back / image_turret / image_shadow`,
 *    spritesheet frames (`total_frames`, `frame_width/height`, `default_frame`),
 *    movement frames (`animation_moving_start/end/speed` or `[animation_moving]`),
 *    `[turret_*]` mounts and `[leg_*]/[arm_*]` images;
 *  - resolves images relative to the current INI (ROOT:/relative + archive paths)
 *    through [RwPathResolver] / AppState.readPathBytes;
 *  - renders body frame + shadow + back image + legs + turrets on a checkerboard.
 */
object RwUnitPreview {
    private val bitmapCache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 24
    }

    private fun lock() = bitmapCache

    private fun cachedBitmap(key: String): Bitmap? = synchronized(lock()) { bitmapCache[key] }

    private fun putBitmap(key: String, bmp: Bitmap) {
        synchronized(lock()) { bitmapCache[key] = bmp }
    }

    fun clearCache() {
        synchronized(lock()) { bitmapCache.clear() }
    }

    private fun cleanRaw(s: String?): String {
        val t = s?.trim()?.trim('"', '\'') ?: return ""
        return if (t.isEmpty() || t.equals("NONE", true) || t.equals("IGNORE", true)) "" else t
    }

    private fun floatVal(s: String?, def: Float): Float =
        s?.trim()?.let { it.toFloatOrNull() } ?: def

    private fun intVal(s: String?, def: Int): Int =
        s?.trim()?.let { it.toIntOrNull() } ?: def

    private fun boolVal(s: String?, def: Boolean = false): Boolean = when (s?.trim()?.lowercase(Locale.ROOT)) {
        "true", "1" -> true
        "false", "0" -> false
        else -> def
    }

    /** Parse a unit preview spec from the current document index; null when not a unit INI. */
    fun parse(currentFile: String, doc: RwDocIndex): RwUnitPreviewSpec? {
        val sections = doc.sections
        fun section(name: String) = sections[name.lowercase(Locale.ROOT)]
        fun value(sec: String, key: String): String? =
            section(sec)?.keys?.get(key.lowercase(Locale.ROOT))?.value?.trim()

        val graphics = section("graphics") ?: return null
        val core = section("core")
        // Only treat files with [graphics] (unit INI) as previewable.
        if (graphics.keys.isEmpty() && core == null) return null

        val g = { key: String -> value("graphics", key) }
        val imageRaw = cleanRaw(g("image"))
        val shadowRawIni = g("image_shadow")?.trim().orEmpty()
        val shadowUpper = shadowRawIni.uppercase(Locale.ROOT)
        val shadowMode = when {
            shadowRawIni.isEmpty() || shadowUpper == "NONE" || shadowUpper == "IGNORE" -> "NONE"
            shadowUpper == "AUTO" -> "AUTO"
            shadowUpper == "AUTO_ANIMATED" -> "AUTO_ANIMATED"
            else -> "FILE"
        }
        val shadowRaw = if (shadowMode == "FILE") cleanRaw(shadowRawIni) else ""
        val backRaw = cleanRaw(g("image_back"))
        val turretImageRaw = cleanRaw(g("image_turret"))
        val totalFrames = intVal(g("total_frames"), 1).coerceIn(1, 64)
        val frameWidthCfg = intVal(g("frame_width"), -1)
        val frameHeightCfg = intVal(g("frame_height"), -1)
        val defaultFrame = intVal(g("default_frame"), 0).coerceIn(0, totalFrames - 1)
        val imageScaleCfg = floatVal(g("imageScale"), 1f)
        val scaleImagesTo = floatVal(g("scaleImagesTo"), -1f)
        val globalScale = floatVal(value("core", "globalScale"), 1f)
        val turretImageScaleCfg = floatVal(g("turretImageScale"), 1f)
        val scaleTurretImagesTo = floatVal(g("scaleTurretImagesTo"), -1f)
        val imageOffsetX = floatVal(g("image_offsetX"), 0f)
        val imageOffsetY = floatVal(g("image_offsetY"), 0f)
        val imageOffsetH = floatVal(g("image_offsetH"), 0f)
        val shadowOffsetX = floatVal(g("shadowOffsetX"), 0f)
        val shadowOffsetY = floatVal(g("shadowOffsetY"), 0f)
        val shadowFrames = boolVal(g("image_shadow_frames"), false)
        val backFull = boolVal(g("image_back_always_use_full_image"), false)

        // Movement frame animation: legacy [graphics] animation_moving_* or [animation_moving].
        val moveSec = section("animation_moving") ?: section("animation_move")
        fun moveVal(key: String): String? =
            g("animation_moving_$key") ?: g("animation_move_$key")
                ?: moveSec?.keys?.get(key.lowercase(Locale.ROOT))?.value?.trim()
        val movingStart = intVal(moveVal("start"), -1)
        val movingEnd = intVal(moveVal("end"), -1)
        val movingSpeed = floatVal(moveVal("speed"), 6f)

        // Turrets in document order.
        val turrets = ArrayList<RwUnitTurretSpec>()
        for (s in sections.values) {
            val lname = s.name.lowercase(Locale.ROOT)
            if (!lname.startsWith("turret_")) continue
            fun tv(key: String) = s.keys[key.lowercase(Locale.ROOT)]?.value?.trim()
            val rawImage = cleanRaw(tv("image"))
            turrets.add(
                RwUnitTurretSpec(
                    name = s.name,
                    x = floatVal(tv("x"), 0f),
                    y = floatVal(tv("y"), 0f),
                    imageRaw = rawImage,
                    idleDir = floatVal(tv("idleDir"), 0f),
                ),
            )
        }

        // Legs / arms in document order, resolving copyFrom indices.
        class LegRaw(
            val name: String,
            val x: Float,
            val y: Float,
            val copyFrom: Int,
            val leg: String,
            val middle: String,
            val foot: String,
            val end: String,
        )
        val legRaws = ArrayList<LegRaw>()
        val byName = HashMap<String, LegRaw>()
        for (s in sections.values) {
            val lname = s.name.lowercase(Locale.ROOT)
            if (!lname.startsWith("leg_") && !lname.startsWith("arm_")) continue
            fun lv(key: String) = s.keys[key.lowercase(Locale.ROOT)]?.value?.trim()
            val raw = LegRaw(
                name = s.name,
                x = floatVal(lv("x"), 0f),
                y = floatVal(lv("y"), 0f),
                copyFrom = intVal(lv("copyFrom"), 0),
                leg = cleanRaw(lv("image_leg")),
                middle = cleanRaw(lv("image_middle")),
                foot = cleanRaw(lv("image_foot")),
                end = cleanRaw(lv("image_end")),
            )
            legRaws.add(raw)
            byName[lname] = raw
        }
        val legs = ArrayList<RwUnitLegSpec>()
        for (raw in legRaws) {
            val prefix = if (raw.name.startsWith("leg_", true)) "leg_" else "arm_"
            val src = if (raw.copyFrom > 0) byName["$prefix${raw.copyFrom}"] else null
            legs.add(
                RwUnitLegSpec(
                    name = raw.name,
                    x = raw.x,
                    y = raw.y,
                    legRaw = raw.leg.ifEmpty { src?.leg.orEmpty() },
                    middleRaw = raw.middle.ifEmpty { src?.middle.orEmpty() },
                    footRaw = raw.foot.ifEmpty { src?.foot.orEmpty() },
                    endRaw = raw.end.ifEmpty { src?.end.orEmpty() },
                ),
            )
        }

        val unitName = cleanRaw(core?.keys?.get("name")?.value) // name may contain spaces; cleanRaw only trims
            .ifEmpty { value("core", "name").orEmpty().trim() }
        return RwUnitPreviewSpec(
            fileKey = currentFile,
            unitName = unitName,
            imageRaw = imageRaw,
            shadowMode = shadowMode,
            shadowRaw = shadowRaw,
            backRaw = backRaw,
            backAlwaysFull = backFull,
            turretImageRaw = turretImageRaw,
            totalFrames = totalFrames,
            frameWidthCfg = frameWidthCfg,
            frameHeightCfg = frameHeightCfg,
            defaultFrame = defaultFrame,
            imageScaleCfg = imageScaleCfg,
            scaleImagesTo = scaleImagesTo,
            globalScale = globalScale,
            turretImageScaleCfg = turretImageScaleCfg,
            scaleTurretImagesTo = scaleTurretImagesTo,
            imageOffsetX = imageOffsetX,
            imageOffsetY = imageOffsetY,
            imageOffsetH = imageOffsetH,
            shadowOffsetX = shadowOffsetX,
            shadowOffsetY = shadowOffsetY,
            shadowFrames = shadowFrames,
            movingStart = movingStart,
            movingEnd = movingEnd,
            movingSpeed = movingSpeed,
            turrets = turrets,
            legs = legs,
        )
    }

    private fun loadRawBitmap(
        state: AppState,
        currentFile: String,
        raw: String,
        exists: (String) -> Boolean,
    ): Bitmap? {
        val t = cleanRaw(raw)
        if (t.isEmpty()) return null
        val resolved = RwPathResolver.resolve(currentFile, t, exists) ?: return null
        cachedBitmap(resolved)?.let { return it }
        val bytes = state.readPathBytes(resolved) ?: return null
        val bmp = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        } ?: return null
        putBitmap(resolved, bmp)
        return bmp
    }

    /** Decode all referenced images (cached) into a ready-to-draw preview model. */
    fun load(state: AppState, currentFile: String, doc: RwDocIndex): RwUnitPreviewData? {
        val spec = parse(currentFile, doc) ?: return null
        val exists: (String) -> Boolean = { state.existsPath(it) }
        val main = loadRawBitmap(state, currentFile, spec.imageRaw, exists)
        val shadow = if (spec.shadowMode == "FILE") loadRawBitmap(state, currentFile, spec.shadowRaw, exists) else null
        val back = loadRawBitmap(state, currentFile, spec.backRaw, exists)
        val globalTurret = loadRawBitmap(state, currentFile, spec.turretImageRaw, exists)
        val turrets = spec.turrets.map { t ->
            val bmp = if (t.imageRaw.isNotEmpty()) loadRawBitmap(state, currentFile, t.imageRaw, exists) else globalTurret
            RwUnitTurretAsset(t, bmp)
        }
        val legs = spec.legs.map { l ->
            RwUnitLegAsset(
                l,
                loadRawBitmap(state, currentFile, l.legRaw, exists),
                loadRawBitmap(state, currentFile, l.middleRaw, exists),
                loadRawBitmap(state, currentFile, l.footRaw, exists),
                loadRawBitmap(state, currentFile, l.endRaw, exists),
            )
        }
        val missing = when {
            spec.imageRaw.isEmpty() -> "未填写 image"
            main == null -> "缺少 image：${spec.imageRaw.take(24)}"
            else -> null
        }
        return RwUnitPreviewData(spec, main, shadow, back, turrets, legs, missing)
    }
}

// ---------------------------------------------------------------------------
// Floating preview panel (top-right of the INI editor)
// ---------------------------------------------------------------------------

@Composable
fun RwUnitPreviewPanel(
    data: RwUnitPreviewData,
    modifier: Modifier = Modifier,
) {
    val spec = data.spec
    var expanded by rememberSaveable(spec.fileKey) { mutableStateOf(true) }
    val range = remember(spec) { spec.movingRange() }
    val delayMs = remember(spec) { spec.frameDelayMs() }
    val startFrame = remember(spec) {
        ((range?.first ?: spec.defaultFrame)).coerceIn(0, spec.frameCount - 1)
    }
    var frame by remember(spec) { mutableIntStateOf(startFrame) }
    LaunchedEffect(spec, range, delayMs) {
        frame = startFrame
        if (range != null && range.last > range.first) {
            var cur = range.first
            while (true) {
                delay(delayMs)
                cur = if (cur >= range.last) range.first else cur + 1
                frame = cur
            }
        }
    }
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "unitPreviewChevron",
    )
    val summary = remember(data) {
        buildString {
            append("本体")
            if (spec.shadowMode != "NONE" && (spec.shadowMode != "FILE" || data.shadow != null)) append(" · 影子")
            if (data.back != null) append(" · 背图")
            val nTurret = data.turrets.count { it.bitmap != null }
            if (nTurret > 0) append(" · 炮塔 $nTurret")
            val nLeg = data.legs.count { it.leg != null || it.middle != null || it.foot != null || it.end != null }
            if (nLeg > 0) append(" · 腿 $nLeg")
        }
    }
    val frameLabel = if (spec.frameCount > 1) "${frame + 1}/${spec.frameCount}" else "1 帧"

    Column(
        modifier = modifier
            .animateContentSize(tween(200, easing = FastOutSlowInEasing))
            .softBottomShadow(ShapeLarge, elevation = 14.dp, strong = true)
            .clip(ShapeLarge)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeLarge),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { expanded = !expanded }
                .padding(start = 7.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(IconKind.FileImage, Palette.Accent, size = 16.dp, iconSize = 10.dp)
            Spacer(Modifier.width(5.dp))
            Text(
                text = "单位预览",
                color = Palette.TextHi,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = frameLabel,
                color = Palette.TextLow,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                FlatIcon(
                    kind = IconKind.ChevronRight,
                    tint = Palette.TextMid,
                    modifier = Modifier
                        .size(10.dp)
                        .graphicsLayer { rotationZ = chevron },
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(100)),
        ) {
            Column(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(ShapeMedium)
                        .border(1.dp, Palette.Line, ShapeMedium),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawPreviewCheckerboard()
                        drawUnitPreview(data, frame)
                    }
                    val missing = data.missingImage
                    if (missing != null) {
                        Text(
                            text = missing,
                            color = Palette.TextMid,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 8.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = spec.unitName.ifBlank { "未命名单位" },
                    color = Palette.TextHi,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = summary,
                    color = Palette.TextLow,
                    fontSize = 8.5.sp,
                    lineHeight = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Drawing
// ---------------------------------------------------------------------------

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPreviewCheckerboard() {
    val cell = 7.dp.toPx()
    drawRect(Color(0xFF2A2E35))
    var row = 0
    var y = 0f
    while (y < size.height) {
        var col = 0
        var x = 0f
        while (x < size.width) {
            if (((row + col) and 1) == 0) {
                drawRect(
                    color = Color(0xFF3A3F48),
                    topLeft = Offset(x, y),
                    size = Size(min(cell, size.width - x), min(cell, size.height - y)),
                )
            }
            x += cell
            col++
        }
        y += cell
        row++
    }
}

private class PreviewLayer(
    val bitmap: Bitmap,
    val src: Rect,
    val worldX: Float,
    val worldY: Float,
    val worldW: Float,
    val worldH: Float,
    val rotation: Float,
    val paint: AndroidPaint,
    val rect: RectF,
)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawUnitPreview(
    data: RwUnitPreviewData,
    frameIndex: Int,
) {
    val main = data.main ?: return
    val spec = data.spec
    val total = spec.frameCount

    // Reference dimensions from the current spritesheet.
    var fw = if (spec.frameWidthCfg > 0) spec.frameWidthCfg else max(1, main.width / total)
    var fh = if (spec.frameHeightCfg > 0) spec.frameHeightCfg else main.height
    fw = fw.coerceIn(1, max(1, main.width))
    fh = fh.coerceIn(1, max(1, main.height))
    val framesPerRow = max(1, main.width / fw)
    val idx = frameIndex.coerceIn(0, total - 1)
    val frameX = ((idx % framesPerRow) * fw).coerceIn(0, max(0, main.width - fw))
    val frameY = ((idx / framesPerRow) * fh).coerceIn(0, max(0, main.height - fh))
    val mainSrc = Rect(frameX, frameY, min(frameX + fw, main.width), min(frameY + fh, main.height))

    // Game image scale: scaleImagesTo / frameWidth, then multiplied by imageScale when != 1.
    var imageScale = 1f
    if (spec.scaleImagesTo > 0f) imageScale = spec.scaleImagesTo * spec.globalScale / fw
    if (spec.imageScaleCfg != 1f) imageScale *= spec.imageScaleCfg
    if (imageScale <= 0f || imageScale.isNaN()) imageScale = 1f

    val turretRef = data.turrets.firstOrNull { it.bitmap != null }?.bitmap
    var turretScale = 1f
    if (spec.scaleTurretImagesTo > 0f && turretRef != null && turretRef.width > 0) {
        turretScale = spec.scaleTurretImagesTo * spec.globalScale / turretRef.width
    }
    if (spec.turretImageScaleCfg != 1f && spec.turretImageScaleCfg > 0f) turretScale *= spec.turretImageScaleCfg
    if (turretScale <= 0f || turretScale.isNaN()) turretScale = 1f

    val layers = ArrayList<PreviewLayer>()
    val normalPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
    val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        colorFilter = PorterDuffColorFilter(0x99000000.toInt(), PorterDuff.Mode.SRC_IN)
    }
    fun add(
        bmp: Bitmap,
        src: Rect,
        wx: Float,
        wy: Float,
        ww: Float,
        wh: Float,
        rot: Float = 0f,
        paint: AndroidPaint = normalPaint,
    ) {
        if (src.width() <= 0 || src.height() <= 0 || ww <= 0f || wh <= 0f) return
        val rect = RectF(wx - ww / 2f, wy - wh / 2f, wx + ww / 2f, wy + wh / 2f)
        layers.add(PreviewLayer(bmp, src, wx, wy, ww, wh, rot, paint, rect))
    }

    val bodyX = spec.imageOffsetX
    val bodyY = spec.imageOffsetY - spec.imageOffsetH

    // 1) shadow (auto silhouette of the current frame or explicit shadow image).
    if (spec.shadowMode == "AUTO" || spec.shadowMode == "AUTO_ANIMATED") {
        add(main, mainSrc, spec.shadowOffsetX, spec.shadowOffsetY, fw * imageScale, fh * imageScale, paint = shadowPaint)
    } else if (spec.shadowMode == "FILE") {
        val sb = data.shadow
        if (sb != null) {
            val useFrames = spec.shadowFrames && total > 1 && sb.width >= fw * total
            val sSrc: Rect
            var sw = sb.width.toFloat()
            var sh = sb.height.toFloat()
            if (useFrames) {
                val sfw = max(1, sb.width / total)
                val sx = ((idx % total) * sfw).coerceIn(0, max(0, sb.width - sfw))
                sSrc = Rect(sx, 0, min(sx + sfw, sb.width), sb.height)
                sw = sfw.toFloat()
                sh = sb.height.toFloat()
            } else {
                sSrc = Rect(0, 0, sb.width, sb.height)
            }
            add(sb, sSrc, spec.shadowOffsetX, spec.shadowOffsetY, sw * imageScale, sh * imageScale)
        }
    }

    // 2) back image (behind the body).
    val back = data.back
    if (back != null) {
        if (spec.backAlwaysFull) {
            add(back, Rect(0, 0, back.width, back.height), bodyX, bodyY, back.width * imageScale, back.height * imageScale)
        } else {
            add(back, Rect(0, 0, back.width, back.height), bodyX, bodyY, fw * imageScale, fh * imageScale)
        }
    }

    // 3) legs / arms (under the body).
    for (leg in data.legs) {
        fun legBmp(bmp: Bitmap?) {
            if (bmp != null) {
                add(bmp, Rect(0, 0, bmp.width, bmp.height), leg.spec.x, leg.spec.y,
                    bmp.width * imageScale, bmp.height * imageScale)
            }
        }
        legBmp(leg.leg)
        legBmp(leg.middle)
        legBmp(leg.end)
        legBmp(leg.foot)
    }

    // 4) main body frame.
    add(main, mainSrc, bodyX, bodyY, fw * imageScale, fh * imageScale)

    // 5) turret images on top.
    for (t in data.turrets) {
        val bmp = t.bitmap ?: continue
        add(bmp, Rect(0, 0, bmp.width, bmp.height), t.spec.x, t.spec.y,
            bmp.width * turretScale, bmp.height * turretScale)
    }

    if (layers.isEmpty()) return
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (l in layers) {
        minX = min(minX, l.rect.left)
        minY = min(minY, l.rect.top)
        maxX = max(maxX, l.rect.right)
        maxY = max(maxY, l.rect.bottom)
    }
    val bw = (maxX - minX).coerceAtLeast(0.001f)
    val bh = (maxY - minY).coerceAtLeast(0.001f)
    val pad = 10.dp.toPx()
    val avail = (size.minDimension - pad * 2f).coerceAtLeast(1f)
    val fit = min(avail / bw, avail / bh).coerceIn(0.01f, 80f)
    val centerX = (minX + maxX) * 0.5f
    val centerY = (minY + maxY) * 0.5f
    val originX = size.width * 0.5f - centerX * fit
    val originY = size.height * 0.5f - centerY * fit

    val nc = drawContext.canvas.nativeCanvas
    val dst = RectF()
    for (l in layers) {
        nc.save()
        nc.translate(originX + l.worldX * fit, originY + l.worldY * fit)
        if (l.rotation != 0f) nc.rotate(l.rotation)
        val hw = l.worldW * fit * 0.5f
        val hh = l.worldH * fit * 0.5f
        dst.set(-hw, -hh, hw, hh)
        nc.drawBitmap(l.bitmap, l.src, dst, l.paint)
        nc.restore()
    }
}
