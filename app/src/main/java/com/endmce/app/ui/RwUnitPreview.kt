package com.endmce.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.endmce.app.AppState
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Integer rect in RW INI terms (`left,top,right,bottom`, inclusive tile cells). */
data class RwIntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val isEmpty: Boolean get() = right < left || bottom < top
    val width: Int get() = if (isEmpty) 0 else right - left + 1
    val height: Int get() = if (isEmpty) 0 else bottom - top + 1
    fun differs(o: RwIntRect?): Boolean =
        o == null || left != o.left || top != o.top || right != o.right || bottom != o.bottom
}

/** `DirectionFrameConfig` — directional spritesheet selection (unit rotation or main turret angle). */
data class RwDirectionSpec(
    val useMainTurret: Boolean,
    val units: Float,
    val strideX: Int,
    val strideY: Int,
    val starting: Float,
)

/** One `[turret_*]` (or the implicit default turret) in source parse order. */
data class RwTurretSpec(
    val name: String,
    val index: Int,
    val offsetX: Float,
    val offsetY: Float,
    val height: Float,
    val yAxisScaling: Float,
    val attachedToIndex: Int,
    val idleDir: Float,
    val idleSpin: Float,
    val idleSweepAngle: Float,
    val idleSweepDelay: Float,
    val idleSweepSpeed: Float,
    val imageDrawOffsetX: Float,
    val imageDrawOffsetY: Float,
    val barrelX: Float,
    val barrelY: Float,
    val barrelHeight: Float,
    val recoilOffset: Float,
    val imageRaw: String,
    val invisible: Boolean,
) {
    val hasMuzzle: Boolean get() = barrelX != 0f || barrelY != 0f || barrelHeight != 0f
}

/** One `[leg_N]` / `[arm_N]` (LegArmConfig) in final legArms order (legs then arms). */
data class RwLegSpec(
    val name: String,
    val index: Int,
    val isLeg: Boolean,
    val positionX: Float,
    val positionY: Float,
    val attachX: Float,
    val attachY: Float,
    val endDirOffset: Float,
    val drawDirOffset: Float,
    val drawOverBody: Boolean,
    val drawUnderAllUnits: Boolean,
    val hidden: Boolean,
    val alpha: Float,
    val legRaw: String,
    val footRaw: String,
    val footShadowRaw: String,
    val drawFootOnTop: Boolean,
    val targetHeight: Float,
    val targetHeightRelative: Boolean,
    val liftingHeightOffset: Float,
    val heightSpeed: Float,
    val moveSpeed: Float,
    val moveWarmUp: Float,
    val rotateSpeed: Float,
    val holdDisMin: Float,
    val holdDisMax: Float,
    val hardLimit: Float,
    val holdDisMinMaxMovingLegs: Int,
    val holdMoveOnlyIfFurthest: Boolean,
    val holdDisMinCheckNeighbours: Boolean,
    val neighbourIndices: List<Int>,
    val spinRate: Float,
    val lockMovement: Boolean,
    val estimatingPositionMultiplier: Float,
    val resetAngle: Float,
)

/** `DecalLayer` — draw pass for a `[decal_*]` section (RW 1.15p9+, DecalModule). */
enum class RwDecalLayer(val iniName: String) {
    SHADOW("shadow"),
    BEFORE_BODY("beforeBody"),
    AFTER_BODY("afterBody"),
    ON_TOP("onTop"),
    BEFORE_UI("beforeUI"),
    INACTIVE("inactive");

    companion object {
        fun parse(raw: String?): RwDecalLayer = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "shadow" -> SHADOW
            "beforebody" -> BEFORE_BODY
            "afterbody" -> AFTER_BODY
            "beforeui" -> BEFORE_UI
            "inactive" -> INACTIVE
            else -> ON_TOP
        }
    }
}

/** One `imageStack` entry: `file*count(teamColors=false)`. */
data class RwDecalStackEntry(
    val raw: String,
    val count: Int,
    val teamColors: Boolean?,
)

/**
 * Parsed `[decal_*]` section (DecalModule.loadFromConfig / renderDecals 1.15p9).
 * Logic expressions are kept as raw strings in [exprKeys]; static parsing falls
 * back to source defaults and the affected keys are skipped when saving.
 */
data class RwDecalSpec(
    val index: Int,
    val name: String,
    val sectionName: String,
    val layer: RwDecalLayer,
    val order: Float,
    val imageRaw: String,
    val imageShadowRaw: String,
    val shadowOffsetX: Float,
    val shadowOffsetY: Float,
    val imageStackRaw: String,
    val imageStack: List<RwDecalStackEntry>,
    val teamColors: Boolean,
    val imageScale: Float,
    val hasFrameConfig: Boolean,
    val totalFrames: Int,
    val frameWidthCfg: Int,
    val frameHeightCfg: Int,
    val frameVerticalOrdering: Boolean,
    val frameValue: Float,
    val addBodyFrameMultipliedBy: Int,
    val stackHOffset: Float,
    val stackFrameOffset: Int,
    val stackDrawInReverseOrder: Boolean,
    val stackIndexStart: Int,
    val stackIndexCount: Int,
    val xOffsetAbsolute: Float,
    val yOffsetAbsolute: Float,
    val xOffsetRelative: Float,
    val yOffsetRelative: Float,
    val hOffset: Float,
    val dirOffset: Float,
    val pivotOffset: Float,
    val alwaysStartDirAtZero: Boolean,
    val alwaysStartHeightAtZero: Boolean,
    val baseFromTurretIndex: Int,
    val baseFromTurretRaw: String,
    val baseFromLegEndIndex: Int,
    val baseFromLegEndRaw: String,
    val basePositionRaw: String,
    val drawLineToRaw: String,
    val color: Int,
    val alpha: Float,
    val lineWidth: Float,
    val isVisibleRaw: String,
    val staticHidden: Boolean,
    val onlyWhenSelected: Boolean,
    val onlyInPreview: Boolean,
    val onlyOnNonPreview: Boolean,
    val onlyWhileActive: Boolean,
    val onlyWhileAlive: Boolean,
    val onlyWithZoomLevelOrMore: Float,
    val onlyOnBodyFrameOf: Int,
    val conditionNote: String,
    /** Lowercase INI keys whose original value is a logic expression (not a plain number). */
    val exprKeys: Set<String>,
) {
    val hasAnyImage: Boolean get() = imageRaw.isNotEmpty() || imageStack.isNotEmpty()
    val stackCount: Int get() = imageStack.sumOf { it.count }
}

data class RwDecalAsset(
    val spec: RwDecalSpec,
    val image: Bitmap?,
    val shadow: Bitmap?,
    val stack: List<Bitmap?>,
)

enum class RwAnimTrackType { FRAME, SCALE, LEG_X, LEG_Y, LEG_DIR, LEG_HEIGHT, LEG_ALPHA, TURRET_X, TURRET_Y, EVENT }

data class RwAnimKey(val time: Float, val value: Float)

data class RwAnimTrack(
    val type: RwAnimTrackType,
    val targetName: String,
    val targetIndex: Int,
    val keys: List<RwAnimKey>,
) {
    val endTime: Float get() = keys.lastOrNull()?.time ?: 0f

    fun sample(t: Float): Float {
        if (keys.isEmpty()) return 0f
        if (keys.size == 1 || t <= keys[0].time) return keys[0].value
        if (t >= keys[keys.size - 1].time) return keys[keys.size - 1].value
        var i = 1
        while (i < keys.size && t > keys[i].time) i++
        if (i >= keys.size) return keys[keys.size - 1].value
        val a = keys[i - 1]
        val b = keys[i]
        val span = b.time - a.time
        if (span <= 0f) return b.value
        return a.value + (b.value - a.value) * ((t - a.time) / span)
    }
}

/** Parsed `AnimationConfig` (built-in `[graphics] animation_moving_*` or `[animation_*]` section). */
data class RwAnimationSpec(
    val name: String,
    val sectionName: String,
    val actionTypes: List<String>,
    val start: Int,
    val end: Int,
    val speed: Float,
    val pingPong: Boolean,
    val scaleStart: Float,
    val scaleEnd: Float,
    val direction: RwDirectionSpec?,
    val tracks: List<RwAnimTrack>,
    val hasKeyFrames: Boolean,
    val duration: Float,
    val isBuiltin: Boolean,
    /** 原游戏 LegModule.onUpdate 程序化腿部步态（移动时驱动腿） */
    val proceduralLegWalk: Boolean = false,
    /** 程序化步态时身体/腿部关键帧轨道的循环时长（0=使用 duration） */
    val loopTracksDuration: Float = 0f,
)

/** Parsed graphics/core definition of the current RW unit INI. */
data class RwUnitPreviewSpec(
    val fileKey: String,
    val unitName: String,
    val imageRaw: String,
    /** NONE / AUTO / AUTO_ANIMATED / FILE */
    val shadowMode: String,
    val shadowRaw: String,
    val shadowAnimated: Boolean,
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
    val rotateWithDirection: Boolean,
    val lockBodyRotationWithMainTurret: Boolean,
    val lockShadowRotationWithMainTurret: Boolean,
    val lockLegRotationWithMainTurret: Boolean,
    val directionSettings: RwDirectionSpec?,
    val mainTurretIndex: Int,
    val isFixedFiring: Boolean,
    val isBuilding: Boolean,
    val footprint: RwIntRect?,
    val constructionFootprint: RwIntRect?,
    val displayFootprint: RwIntRect?,
    val buildingToFootprintOffsetX: Float,
    val buildingToFootprintOffsetY: Float,
    val movementType: String,
    val targetHeight: Float,
    val targetHeightDrift: Float,
    val heightChangeRate: Float,
    val moveSpeed: Float,
    val moveAccelerationSpeed: Float,
    val moveDecelerationSpeed: Float,
    val moveSlidingMode: Boolean,
    val turrets: List<RwTurretSpec>,
    val legs: List<RwLegSpec>,
    val decals: List<RwDecalSpec>,
    val animations: List<RwAnimationSpec>,
) {
    val frameCount: Int get() = totalFrames.coerceAtLeast(1)
}

data class RwUnitTurretAsset(val spec: RwTurretSpec, val bitmap: Bitmap?)
data class RwUnitLegAsset(
    val spec: RwLegSpec,
    val leg: Bitmap?,
    val foot: Bitmap?,
    val footShadow: Bitmap?,
)

/** Spec + decoded bitmaps + computed sheet metrics used by the renderer. */
data class RwUnitPreviewData(
    val spec: RwUnitPreviewSpec,
    val main: Bitmap?,
    val shadow: Bitmap?,
    val back: Bitmap?,
    val globalTurret: Bitmap?,
    val turrets: List<RwUnitTurretAsset>,
    val legs: List<RwUnitLegAsset>,
    val decals: List<RwDecalAsset>,
    val frameWidth: Int,
    val frameHeight: Int,
    val framesPerRow: Int,
    val bodyImageScale: Float,
    val turretImageScale: Float,
    val animations: List<RwAnimationSpec>,
    val missingImage: String?,
) {
    val hasShadow: Boolean get() = shadow != null
    val hasFootprint: Boolean
        get() = spec.displayFootprint?.let { !it.isEmpty } == true ||
            spec.footprint?.let { !it.isEmpty } == true ||
            spec.constructionFootprint?.let { !it.isEmpty } == true
    val hasHoverConfig: Boolean
        get() = spec.movementType.equals("AIR", true) || spec.targetHeight != 0f || spec.targetHeightDrift != 0f

    fun animationForAction(action: String): RwAnimationSpec? {
        animations.firstOrNull { !it.isBuiltin && it.actionTypes.contains(action) }?.let { return it }
        val builtinName = if (action == "move") "moving" else action
        return animations.firstOrNull { it.isBuiltin && it.name == builtinName && it.hasKeyFrames }
    }

    val moveAnimation: RwAnimationSpec? get() = animationForAction("move")
    val idleAnimation: RwAnimationSpec? get() = animationForAction("idle")
    val attackAnimation: RwAnimationSpec? get() = animationForAction("attack")
}

/**
 * Parses the current RW unit INI (source-accurate subset of CustomUnitLoader /
 * CustomTurret / LegArmConfig / AnimationConfig 1.15) and loads referenced images.
 */
object RwUnitPreview {
    private data class TurretRaw(
        var offsetX: Float = 0f,
        var offsetY: Float = 0f,
        var height: Float = 0f,
        var yAxisScaling: Float = 1f,
        var attachedTo: String = "",
        var idleDir: Float = 0f,
        var idleSpin: Float = 0f,
        var idleSweepAngle: Float = 0f,
        var idleSweepDelay: Float = 10f,
        var idleSweepSpeed: Float = 0f,
        var imageDrawOffsetX: Float = 0f,
        var imageDrawOffsetY: Float = 0f,
        var barrelX: Float = 0f,
        var barrelY: Float = 1f,
        var barrelHeight: Float = 0f,
        var recoilOffset: Float = 0f,
        var imageRaw: String = "",
        var invisible: Boolean = false,
    )

    private data class LegRaw(
        var positionX: Float = 0f,
        var positionY: Float = 0f,
        var attachX: Float = 0f,
        var attachY: Float = 0f,
        var endDirOffset: Float = 0f,
        var drawDirOffset: Float = 0f,
        var drawOverBody: Boolean = false,
        var drawUnderAllUnits: Boolean = false,
        var hidden: Boolean = false,
        var alpha: Float = 1f,
        var legRaw: String = "",
        var footRaw: String = "",
        var footShadowRaw: String = "",
        var drawFootOnTop: Boolean = false,
        var targetHeight: Float = 0f,
        var targetHeightRelative: Boolean = true,
        var liftingHeightOffset: Float = 2f,
        var heightSpeed: Float = 0.3f,
        var moveSpeed: Float = 1f,
        var moveWarmUp: Float = 0f,
        var rotateSpeed: Float = 3f,
        var holdDisMin: Float = 7f,
        var holdDisMax: Float = 16f,
        var hardLimit: Float = 50f,
        var holdDisMinMaxMovingLegs: Int = 3,
        var holdMoveOnlyIfFurthest: Boolean = true,
        var holdDisMinCheckNeighbours: Boolean = true,
        var favourOppositeSideNeighbours: Boolean = false,
        var spinRate: Float = 0f,
        var lockMovement: Boolean = false,
        var estimatingPositionMultiplier: Float = 1f,
        var resetAngle: Float = 0f,
        var name: String = "",
        var isLeg: Boolean = true,
        var index: Int = -1,
        var neighbourIndices: List<Int> = emptyList(),
    )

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

    /** Static numeric parse: plain literal → (value, false), logic expression → (default, true). */
    private fun staticNum(raw: String?, def: Float): Pair<Float, Boolean> {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return def to false
        val num = t.toFloatOrNull()
        if (num != null) return num to false
        // Allow simple quoted numeric literal
        val q = cleanRaw(t)
        q.toFloatOrNull()?.let { return it to false }
        return def to true
    }

    private fun parseRwColorInt(raw: String?): Int {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return -1
        var h = t
        if (h.startsWith("#")) h = h.substring(1)
        else if (h.startsWith("0x", true)) h = h.substring(2)
        return try {
            when (h.length) {
                6 -> (0xFF000000L or h.toLong(16)).toInt()
                8 -> h.toLong(16).toInt()
                else -> -1
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun parseDecalStack(raw: String): List<RwDecalStackEntry> {
        if (raw.isBlank()) return emptyList()
        val parts = ArrayList<String>()
        var depth = 0
        val sb = StringBuilder()
        for (ch in raw) {
            when (ch) {
                '(' -> { depth++; sb.append(ch) }
                ')' -> { if (depth > 0) depth--; sb.append(ch) }
                ',' -> if (depth == 0) { parts.add(sb.toString()); sb.setLength(0) } else sb.append(ch)
                else -> sb.append(ch)
            }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        val out = ArrayList<RwDecalStackEntry>()
        for (p in parts) {
            var t = p.trim()
            if (t.isEmpty()) continue
            var params: String? = null
            val lp = t.indexOf('(')
            val rp = t.lastIndexOf(')')
            if (lp >= 0 && rp > lp) {
                params = t.substring(lp + 1, rp).trim()
                t = t.substring(0, lp).trim()
            }
            var count = 1
            val star = t.lastIndexOf('*')
            if (star >= 0) {
                t.substring(star + 1).trim().toIntOrNull()?.let { if (it > 0) count = it.coerceAtMost(64) }
                t = t.substring(0, star).trim()
            }
            var tc: Boolean? = null
            if (params != null) {
                for (kv in params.split(',')) {
                    val eq = kv.indexOf('=')
                    if (eq > 0) {
                        val k = kv.substring(0, eq).trim().lowercase(Locale.ROOT)
                        val vv = kv.substring(eq + 1).trim()
                        if (k == "teamcolors" || k == "teamcolor") tc = boolVal(vv, false)
                    }
                }
            }
            val ref = cleanRaw(t)
            if (ref.isNotEmpty()) out.add(RwDecalStackEntry(ref, count, tc))
        }
        return out
    }

    private fun parseTime(s: String): Float? {
        val t = s.trim().lowercase(Locale.ROOT)
        if (t.isEmpty()) return null
        return when {
            t.endsWith("ms") -> t.dropLast(2).toFloatOrNull()?.let { it * 60f / 1000f }
            t.endsWith("s") -> t.dropLast(1).toFloatOrNull()?.let { it * 60f }
            else -> t.toFloatOrNull()
        }
    }

    private fun parseRect(s: String?): RwIntRect? {
        val parts = s?.split(',') ?: return null
        if (parts.size != 4) return null
        val v = parts.map { it.trim().toIntOrNull() ?: return null }
        return RwIntRect(v[0], v[1], v[2], v[3])
    }

    private fun parseDirection(sec: RwSectionInfo?, prefix: String): RwDirectionSpec? {
        if (sec == null) return null
        fun v(k: String) = sec.keys[(prefix + k).lowercase(Locale.ROOT)]?.value?.trim()
        val units = floatVal(v("direction_units"), 0f)
        if (units == 0f) return null
        return RwDirectionSpec(
            useMainTurret = boolVal(v("direction_useMainTurret"), false),
            units = units,
            strideX = intVal(v("direction_strideX"), -1),
            strideY = intVal(v("direction_strideY"), -1),
            starting = floatVal(v("direction_starting"), 0f),
        )
    }

    /** Parse a full unit definition from [doc]. Returns null when the file has no [graphics] section. */
    fun parse(currentFile: String, doc: RwDocIndex): RwUnitPreviewSpec? {
        val sections = doc.sections
        fun section(name: String) = sections[name.lowercase(Locale.ROOT)]
        fun value(sec: RwSectionInfo?, key: String): String? =
            sec?.keys?.get(key.lowercase(Locale.ROOT))?.value?.trim()

        val graphics = section("graphics") ?: return null
        val core = section("core")
        if (graphics.keys.isEmpty() && core == null) return null

        val g = { key: String -> value(graphics, key) }
        val c = { key: String -> value(core, key) }

        val globalScale = floatVal(c("globalScale"), 1f).let { if (it == 0f) 1f else it }
        val attackSec = section("attack")
        val turretSize = floatVal(value(attackSec, "turretSize"), 1f) * globalScale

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
        val shadowFrames = boolVal(g("image_shadow_frames"), false)
        val shadowAnimated = shadowMode == "AUTO_ANIMATED" || shadowFrames
        val backRaw = cleanRaw(g("image_back"))
        val turretImageRaw = cleanRaw(g("image_turret"))
        val totalFrames = intVal(g("total_frames"), 1).coerceIn(1, 256)
        val frameWidthCfg = intVal(g("frame_width"), -1)
        val frameHeightCfg = intVal(g("frame_height"), -1)
        val defaultFrame = intVal(g("default_frame"), 0).coerceIn(0, totalFrames - 1)
        val imageScaleCfg = floatVal(g("imageScale"), 1f)
        val scaleImagesTo = floatVal(g("scaleImagesTo"), -1f)
        val turretImageScaleCfg = floatVal(g("turretImageScale"), 1f)
        val scaleTurretImagesTo = floatVal(g("scaleTurretImagesTo"), -1f)
        val imageOffsetX = floatVal(g("image_offsetX"), 0f)
        val imageOffsetY = floatVal(g("image_offsetY"), 0f)
        val imageOffsetH = floatVal(g("image_offsetH"), 0f)
        val shadowOffsetX = floatVal(g("shadowOffsetX"), 0f)
        val shadowOffsetY = floatVal(g("shadowOffsetY"), 0f)
        val backFull = boolVal(g("image_back_always_use_full_image"), false)
        val rotateWithDirection = boolVal(g("rotate_with_direction"), true)
        val lockBody = boolVal(g("lock_body_rotation_with_main_turret"), false)
        val lockShadow = boolVal(g("lock_shadow_rotation_with_main_turret"), lockBody)
        val lockLeg = boolVal(g("lock_leg_rotation_with_main_turret"), false)
        val directionSettings = parseDirection(graphics, "animation_")

        val isBuilding = boolVal(c("isBuilding"), false)
        var footprint = parseRect(c("footprint"))
        val constructionFootprint = parseRect(c("constructionFootprint"))
        val displayRaw = parseRect(c("displayFootprint"))
        var displayFootprint = displayRaw ?: footprint
        if (boolVal(c("disableAllUnitCollisions"), false)) {
            footprint = null
            displayFootprint = null
        }
        val buildingOffsetX = floatVal(c("buildingToFootprintOffsetX"), 10f)
        val buildingOffsetY = floatVal(c("buildingToFootprintOffsetY"), 10f)

        val movement = section("movement")
        val movementType = value(movement, "movementType")?.trim().orEmpty()
        val isAir = movementType.equals("AIR", true)
        val targetHeight = floatVal(value(movement, "targetHeight"), if (isAir) 35f else 0f)
        val targetHeightDrift = floatVal(value(movement, "targetHeightDrift"), if (isAir) 1.5f else 0f)
        val heightChangeRate = floatVal(value(movement, "heightChangeRate"), -1f)
        val moveSpeed = floatVal(value(movement, "moveSpeed"), 1f) * globalScale
        val moveAccelerationSpeed = floatVal(value(movement, "moveAccelerationSpeed"), 1f) * globalScale
        val moveDecelerationSpeed = floatVal(value(movement, "moveDecelerationSpeed"), 1f) * globalScale
        val moveSlidingMode = boolVal(value(movement, "moveSlidingMode"), false)
        val isFixedFiring = boolVal(value(attackSec, "isFixedFiring"), false)

        // ---------------------------------------------------------------- turrets
        val turretSections = sections.values.filter { it.name.lowercase(Locale.ROOT).startsWith("turret_") }
        val turretNames = turretSections.map { it.name.substring(7) }
        val turretRawMap = LinkedHashMap<String, TurretRaw>()
        fun parseTurretRaw(name: String, depth: Int = 0): TurretRaw {
            turretRawMap[name.lowercase(Locale.ROOT)]?.let { return it.copy() }
            val sec = section("turret_$name") ?: return TurretRaw(barrelY = turretSize * globalScale)
            var base = TurretRaw(barrelY = turretSize * globalScale)
            if (depth < 8) {
                val copyFrom = value(sec, "copyFrom")
                if (!copyFrom.isNullOrEmpty()) {
                    val target = turretNames.firstOrNull { it.equals(copyFrom, true) }
                    if (target != null) base = parseTurretRaw(target, depth + 1)
                }
            }
            fun v(k: String) = value(sec, k)
            base.offsetX = floatVal(v("x"), base.offsetX)
            base.offsetY = floatVal(v("y"), base.offsetY)
            base.height = floatVal(v("height"), base.height)
            base.yAxisScaling = floatVal(v("yAxisScaling"), base.yAxisScaling)
            v("attachedTo")?.let { if (it.isNotEmpty()) base.attachedTo = it }
            base.idleDir = floatVal(v("idleDir"), base.idleDir)
            base.idleSpin = floatVal(v("idleSpin"), base.idleSpin)
            base.idleSweepAngle = floatVal(v("idleSweepAngle"), base.idleSweepAngle)
            base.idleSweepDelay = floatVal(v("idleSweepDelay"), base.idleSweepDelay)
            base.idleSweepSpeed = floatVal(v("idleSweepSpeed"), base.idleSweepSpeed)
            base.imageDrawOffsetX = floatVal(v("image_drawOffsetX"), base.imageDrawOffsetX)
            base.imageDrawOffsetY = floatVal(v("image_drawOffsetY"), base.imageDrawOffsetY)
            base.barrelX = floatVal(v("barrelX"), base.barrelX)
            val barrelYKey = v("barrelY")
            val sizeKey = v("size")
            if (barrelYKey != null) base.barrelY = floatVal(barrelYKey, base.barrelY)
            else if (sizeKey != null) base.barrelY = floatVal(sizeKey, base.barrelY)
            base.barrelHeight = floatVal(v("barrelHeight"), base.barrelHeight)
            base.recoilOffset = floatVal(v("recoilOffset"), base.recoilOffset)
            val ownImage = cleanRaw(v("image"))
            if (ownImage.isNotEmpty()) base.imageRaw = ownImage
            base.invisible = boolVal(v("invisible"), base.invisible)
            val copy = base.copy()
            turretRawMap[name.lowercase(Locale.ROOT)] = copy
            return copy
        }

        val turretSpecs = ArrayList<RwTurretSpec>()
        if (turretSections.isEmpty()) {
            val raw = TurretRaw(barrelY = turretSize * globalScale)
            turretSpecs.add(
                RwTurretSpec(
                    name = "1", index = 0,
                    offsetX = 0f, offsetY = 0f, height = 0f, yAxisScaling = 1f,
                    attachedToIndex = -1, idleDir = 0f, idleSpin = 0f,
                    idleSweepAngle = 0f, idleSweepDelay = 10f, idleSweepSpeed = 0f,
                    imageDrawOffsetX = 0f, imageDrawOffsetY = 0f,
                    barrelX = 0f, barrelY = raw.barrelY * globalScale, barrelHeight = 0f,
                    recoilOffset = 0f, imageRaw = "", invisible = false,
                ),
            )
        } else {
            for ((idx, sec) in turretSections.withIndex()) {
                val name = sec.name.substring(7)
                val raw = parseTurretRaw(name)
                val attachIdx = if (raw.attachedTo.isNotEmpty()) {
                    turretNames.indexOfFirst { it.equals(raw.attachedTo, true) }
                } else -1
                turretSpecs.add(
                    RwTurretSpec(
                        name = name,
                        index = idx,
                        offsetX = raw.offsetX * globalScale,
                        offsetY = raw.offsetY * globalScale,
                        height = raw.height,
                        yAxisScaling = raw.yAxisScaling,
                        attachedToIndex = attachIdx,
                        idleDir = raw.idleDir,
                        idleSpin = raw.idleSpin,
                        idleSweepAngle = raw.idleSweepAngle,
                        idleSweepDelay = raw.idleSweepDelay,
                        idleSweepSpeed = raw.idleSweepSpeed,
                        imageDrawOffsetX = raw.imageDrawOffsetX,
                        imageDrawOffsetY = raw.imageDrawOffsetY,
                        barrelX = raw.barrelX * globalScale,
                        barrelY = raw.barrelY * globalScale,
                        barrelHeight = raw.barrelHeight,
                        recoilOffset = raw.recoilOffset,
                        imageRaw = raw.imageRaw,
                        invisible = raw.invisible,
                    ),
                )
            }
        }
        val mainTurretName = value(attackSec, "setMainTurretAs")
        val mainTurretIndex = when {
            !mainTurretName.isNullOrEmpty() ->
                turretSpecs.indexOfFirst { it.name.equals(mainTurretName, true) }.coerceAtLeast(0)
            else -> turretSpecs.indexOfFirst { it.name == "1" }.let { if (it >= 0) it else 0 }
        }.coerceIn(0, max(0, turretSpecs.size - 1))

        // ------------------------------------------------------------------- legs
        fun legSectionRaw(sec: RwSectionInfo, isLeg: Boolean, slots: Array<LegRaw?>): LegRaw {
            fun v(k: String) = value(sec, k)
            var base = LegRaw(isLeg = isLeg)
            if (!isLeg) base.lockMovement = true
            val copyFrom = intVal(v("copyFrom"), 0)
            if (copyFrom in 1..slots.size) {
                slots[copyFrom - 1]?.let { target ->
                    base = target.copy(
                        positionX = base.positionX, positionY = base.positionY,
                        isLeg = isLeg, name = "", index = -1, neighbourIndices = emptyList(),
                    )
                }
            }
            base.positionX = floatVal(v("x"), base.positionX)
            base.positionY = floatVal(v("y"), base.positionY)
            base.attachX = floatVal(v("attach_x"), base.attachX)
            base.attachY = floatVal(v("attach_y"), base.attachY)
            base.liftingHeightOffset = floatVal(v("liftingHeightOffset"), base.liftingHeightOffset)
            base.targetHeight = floatVal(v("targetHeight"), base.targetHeight)
            base.targetHeightRelative = boolVal(v("targetHeightRelative"), base.targetHeightRelative)
            base.endDirOffset = floatVal(v("endDirOffset"), base.endDirOffset)
            base.lockMovement = boolVal(v("lockMovement"), base.lockMovement)
            base.estimatingPositionMultiplier = floatVal(v("estimatingPositionMultiplier"), base.estimatingPositionMultiplier)
            val hiddenVal = v("hidden")
            if (hiddenVal != null) {
                val hv = hiddenVal.trim().lowercase(Locale.ROOT)
                base.hidden = hv == "true" || hv == "1"
            }
            base.alpha = floatVal(v("alpha"), base.alpha)
            base.moveSpeed = floatVal(v("moveSpeed"), base.moveSpeed)
            v("moveWarmUp")?.let { parseTime(it) }?.let { base.moveWarmUp = it }
            base.rotateSpeed = floatVal(v("rotateSpeed"), base.rotateSpeed)
            base.resetAngle = floatVal(v("resetAngle"), base.resetAngle)
            cleanRaw(v("image_foot")).takeIf { it.isNotEmpty() }?.let { base.footRaw = it }
            cleanRaw(v("image_end")).takeIf { it.isNotEmpty() }?.let { base.footRaw = it }
            cleanRaw(v("image_foot_shadow")).takeIf { it.isNotEmpty() }?.let { base.footShadowRaw = it }
            cleanRaw(v("image_end_shadow")).takeIf { it.isNotEmpty() }?.let { base.footShadowRaw = it }
            cleanRaw(v("image_leg")).takeIf { it.isNotEmpty() }?.let { base.legRaw = it }
            cleanRaw(v("image_middle")).takeIf { it.isNotEmpty() }?.let { base.legRaw = it }
            base.heightSpeed = floatVal(v("heightSpeed"), base.heightSpeed)
            base.drawFootOnTop = boolVal(v("draw_foot_on_top"), base.drawFootOnTop)
            base.holdDisMin = floatVal(v("holdDisMin"), base.holdDisMin)
            base.holdDisMinMaxMovingLegs = intVal(v("holdDisMin_maxMovingLegs"), base.holdDisMinMaxMovingLegs)
            base.holdMoveOnlyIfFurthest = boolVal(v("hold_moveOnlyIfFurthest"), base.holdMoveOnlyIfFurthest)
            base.holdDisMinCheckNeighbours = boolVal(v("holdDisMin_checkNeighbours"), base.holdDisMinCheckNeighbours)
            base.favourOppositeSideNeighbours = boolVal(v("favourOppositeSideNeighbours"), base.favourOppositeSideNeighbours)
            base.holdDisMax = floatVal(v("holdDisMax"), base.holdDisMax)
            base.hardLimit = floatVal(v("hardLimit"), base.hardLimit)
            base.drawOverBody = boolVal(v("drawOverBody"), base.drawOverBody)
            base.drawUnderAllUnits = boolVal(v("drawUnderAllUnits"), base.drawUnderAllUnits)
            base.drawDirOffset = floatVal(v("drawDirOffset"), base.drawDirOffset)
            base.spinRate = floatVal(v("spinRate"), base.spinRate)
            base.name = sec.name.replace("_", "")
            return base
        }

        val legSlots = arrayOfNulls<LegRaw>(20)
        val armSlots = arrayOfNulls<LegRaw>(20)
        for (n in 1..20) {
            section("leg_$n")?.let { sec ->
                legSlots[n - 1] = legSectionRaw(sec, true, legSlots)
            }
        }
        for (n in 1..20) {
            section("arm_$n")?.let { sec ->
                armSlots[n - 1] = legSectionRaw(sec, false, armSlots)
            }
        }
        val legRawOrdered = ArrayList<LegRaw>()
        legSlots.forEach { if (it != null) legRawOrdered.add(it) }
        armSlots.forEach { if (it != null) legRawOrdered.add(it) }
        for ((i, r) in legRawOrdered.withIndex()) r.index = i

        // Neighbour indices (computeTurretNeighbors in source).
        for (cfg in legRawOrdered) {
            val f3 = if (cfg.favourOppositeSideNeighbours) 0.1f else 1f
            var nearestSq = -1f
            var hasNearest = false
            for (other in legRawOrdered) {
                if (other === cfg || other.lockMovement) continue
                val dx = cfg.positionX * f3 - other.positionX * f3
                val dy = cfg.positionY - other.positionY
                val d = dx * dx + dy * dy
                if (!hasNearest || d < nearestSq) {
                    hasNearest = true
                    nearestSq = d
                }
            }
            val neighbours = ArrayList<Int>()
            if (hasNearest && nearestSq >= 0f) {
                val lim = kotlin.math.sqrt(nearestSq) + 2f
                val limSq = lim * lim
                for (other in legRawOrdered) {
                    if (other === cfg || other.lockMovement) continue
                    val dx = cfg.positionX * f3 - other.positionX * f3
                    val dy = cfg.positionY - other.positionY
                    if (dx * dx + dy * dy <= limSq) neighbours.add(other.index)
                }
            }
            cfg.neighbourIndices = neighbours
        }

        val legSpecs = legRawOrdered.map { r ->
            RwLegSpec(
                name = r.name, index = r.index, isLeg = r.isLeg,
                positionX = r.positionX, positionY = r.positionY,
                attachX = r.attachX, attachY = r.attachY,
                endDirOffset = r.endDirOffset, drawDirOffset = r.drawDirOffset,
                drawOverBody = r.drawOverBody, drawUnderAllUnits = r.drawUnderAllUnits,
                hidden = r.hidden, alpha = r.alpha,
                legRaw = r.legRaw, footRaw = r.footRaw, footShadowRaw = r.footShadowRaw,
                drawFootOnTop = r.drawFootOnTop,
                targetHeight = r.targetHeight, targetHeightRelative = r.targetHeightRelative,
                liftingHeightOffset = r.liftingHeightOffset,
                heightSpeed = r.heightSpeed, moveSpeed = r.moveSpeed, moveWarmUp = r.moveWarmUp,
                rotateSpeed = r.rotateSpeed, holdDisMin = r.holdDisMin, holdDisMax = r.holdDisMax,
                hardLimit = r.hardLimit, holdDisMinMaxMovingLegs = r.holdDisMinMaxMovingLegs,
                holdMoveOnlyIfFurthest = r.holdMoveOnlyIfFurthest,
                holdDisMinCheckNeighbours = r.holdDisMinCheckNeighbours,
                neighbourIndices = r.neighbourIndices,
                spinRate = r.spinRate, lockMovement = r.lockMovement,
                estimatingPositionMultiplier = r.estimatingPositionMultiplier,
                resetAngle = r.resetAngle,
            )
        }

        // ------------------------------------------------------------- decals
        // DecalModule.loadFromConfig: every [decal_*] section (RW 1.15p9+).
        val decalSpecs = ArrayList<RwDecalSpec>()
        val decalSections = sections.values.filter { it.name.lowercase(Locale.ROOT).startsWith("decal_") }
        for ((di, sec) in decalSections.withIndex()) {
            fun dv(k: String) = value(sec, k)
            val exprKeys = HashSet<String>()
            fun num(key: String, def: Float): Float {
                val (v, expr) = staticNum(dv(key), def)
                if (expr) exprKeys.add(key.lowercase(Locale.ROOT))
                return v
            }
            val decalName = sec.name.substring("decal_".length)
            val layer = RwDecalLayer.parse(dv("layer"))
            val order = floatVal(dv("order"), 0f)
            val imageRaw = cleanRaw(dv("image"))
            val imageShadowRaw = cleanRaw(dv("image_shadow"))
            val shadowOffsetX = floatVal(dv("shadowOffsetX"), 1f)
            val shadowOffsetY = floatVal(dv("shadowOffsetY"), 1f)
            val imageStackRaw = dv("imageStack")?.trim().orEmpty()
            val imageStack = parseDecalStack(imageStackRaw)
            val teamColors = boolVal(dv("teamColors"), false)
            val imageScale = num("imageScale", 1f)
            val totalFrames = intVal(dv("total_frames"), -1)
            val frameWidthCfg = intVal(dv("frame_width"), -1)
            val frameHeightCfg = intVal(dv("frame_height"), -1)
            val hasFrameConfig = totalFrames > 0 || frameWidthCfg > 0 || frameHeightCfg > 0
            val frameVerticalOrdering = boolVal(dv("frame_verticalOrdering"), false)
            val frameValue = num("frame", 0f)
            val addBodyFrameMultipliedBy = intVal(dv("addBodyFrameMultipliedBy"), 0)
            val stackHOffset = floatVal(dv("stack_hOffset"), 1f)
            val stackFrameOffset = intVal(dv("stack_frameOffset"), 0)
            val stackDrawInReverseOrder = boolVal(dv("stack_drawInReverseOrder"), stackHOffset < 0f)
            val stackIndexStart = num("stack_indexStart", 0f).toInt()
            val rawCount = dv("stack_indexCount")?.trim().orEmpty()
            val stackIndexCount = if (rawCount.isEmpty()) -1 else num("stack_indexCount", -1f).toInt()
            val xOffsetAbsolute = num("xOffsetAbsolute", 0f)
            val yOffsetAbsolute = num("yOffsetAbsolute", 0f)
            val xOffsetRelative = floatVal(dv("xOffsetRelative"), 0f)
            val yOffsetRelative = floatVal(dv("yOffsetRelative"), 0f)
            val hOffset = floatVal(dv("hOffset"), 0f)
            val dirOffset = floatVal(dv("dirOffset"), 0f)
            val pivotOffset = floatVal(dv("pivotOffset"), 0f)
            val alwaysStartDirAtZero = boolVal(dv("alwaysStartDirAtZero"), boolVal(dv("alwayStartDirAtZero"), false))
            val alwaysStartHeightAtZero = boolVal(dv("alwaysStartHeightAtZero"), false)
            val baseTurretRaw = cleanRaw(dv("basePositionFromTurret"))
            val baseTurretNorm = baseTurretRaw.removePrefix("turret_").removePrefix("TURRET_")
            val baseTurretIndex = if (baseTurretRaw.isNotEmpty()) {
                turretSpecs.indexOfFirst { it.name.equals(baseTurretRaw, true) || it.name.equals(baseTurretNorm, true) }
            } else -1
            val baseLegRaw = cleanRaw(dv("basePositionFromLegEnd"))
            val baseLegNorm = baseLegRaw.lowercase(Locale.ROOT).trim().let {
                when {
                    it.startsWith("leg_") -> "leg" + it.substring(4)
                    it.startsWith("arm_") -> "arm" + it.substring(4)
                    else -> it
                }
            }
            val baseLegIndex = if (baseLegRaw.isNotEmpty()) {
                legSpecs.indexOfFirst { it.name.equals(baseLegNorm, true) }
            } else -1
            val basePositionRaw = dv("basePosition")?.trim().orEmpty()
            val drawLineToRaw = dv("drawLineTo")?.trim().orEmpty()
            val color = parseRwColorInt(dv("color"))
            val alpha = num("alpha", 1f).coerceIn(0f, 1f)
            val lineWidth = floatVal(dv("lineWidth"), 1f)
            val isVisibleRaw = dv("isVisible")?.trim().orEmpty()
            val visLower = isVisibleRaw.lowercase(Locale.ROOT)
            val staticHidden = layer == RwDecalLayer.INACTIVE || visLower == "false" || visLower == "0"
            val visExpr = isVisibleRaw.isNotEmpty() && !staticHidden && visLower != "true" && visLower != "1"
            val onlyWhenSelected = boolVal(dv("onlyWhenSelectedByOwnPlayer"), false) ||
                boolVal(dv("onlyWhenSelectedByEnemyPlayer"), false) ||
                boolVal(dv("onlyWhenSelectedByAllyNotOwnPlayer"), false) ||
                boolVal(dv("onlyWhenSelectedByAnyPlayer"), false)
            val onlyInPreview = boolVal(dv("onlyInPreview"), false)
            val onlyOnNonPreview = boolVal(dv("onlyOnNonPreview"), false)
            val onlyWhileActive = boolVal(dv("onlyWhileActive"), false)
            val onlyWhileAlive = boolVal(dv("onlyWhileAlive"), layer == RwDecalLayer.BEFORE_UI)
            val onlyWithZoomLevelOrMore = floatVal(dv("onlyWithZoomLevelOrMore"), 0f)
            val onlyOnBodyFrameOf = intVal(dv("onlyOnBodyFrameOf"), -1)
            val notes = ArrayList<String>()
            if (onlyWhenSelected) notes.add("选中时")
            if (visExpr) notes.add("条件可见")
            if (onlyInPreview) notes.add("仅预览")
            if (onlyOnNonPreview) notes.add("非预览")
            if (onlyWhileActive) notes.add("激活时")
            if (onlyWhileAlive) notes.add("存活时")
            if (onlyWithZoomLevelOrMore > 0f) notes.add("缩放≥${String.format(Locale.ROOT, "%.1f", onlyWithZoomLevelOrMore)}")
            if (onlyOnBodyFrameOf >= 0) notes.add("仅本体帧$onlyOnBodyFrameOf")
            if (teamColors) notes.add("阵营染色")
            if (basePositionRaw.isNotEmpty()) notes.add("basePosition:$basePositionRaw")
            if (drawLineToRaw.isNotEmpty()) notes.add("drawLineTo")
            decalSpecs.add(
                RwDecalSpec(
                    index = di,
                    name = decalName,
                    sectionName = sec.name,
                    layer = layer,
                    order = order,
                    imageRaw = imageRaw,
                    imageShadowRaw = imageShadowRaw,
                    shadowOffsetX = shadowOffsetX,
                    shadowOffsetY = shadowOffsetY,
                    imageStackRaw = imageStackRaw,
                    imageStack = imageStack,
                    teamColors = teamColors,
                    imageScale = imageScale,
                    hasFrameConfig = hasFrameConfig,
                    totalFrames = totalFrames,
                    frameWidthCfg = frameWidthCfg,
                    frameHeightCfg = frameHeightCfg,
                    frameVerticalOrdering = frameVerticalOrdering,
                    frameValue = frameValue,
                    addBodyFrameMultipliedBy = addBodyFrameMultipliedBy,
                    stackHOffset = stackHOffset,
                    stackFrameOffset = stackFrameOffset,
                    stackDrawInReverseOrder = stackDrawInReverseOrder,
                    stackIndexStart = stackIndexStart,
                    stackIndexCount = stackIndexCount,
                    xOffsetAbsolute = xOffsetAbsolute,
                    yOffsetAbsolute = yOffsetAbsolute,
                    xOffsetRelative = xOffsetRelative,
                    yOffsetRelative = yOffsetRelative,
                    hOffset = hOffset,
                    dirOffset = dirOffset,
                    pivotOffset = pivotOffset,
                    alwaysStartDirAtZero = alwaysStartDirAtZero,
                    alwaysStartHeightAtZero = alwaysStartHeightAtZero,
                    baseFromTurretIndex = baseTurretIndex,
                    baseFromTurretRaw = baseTurretRaw,
                    baseFromLegEndIndex = baseLegIndex,
                    baseFromLegEndRaw = baseLegRaw,
                    basePositionRaw = basePositionRaw,
                    drawLineToRaw = drawLineToRaw,
                    color = color,
                    alpha = alpha,
                    lineWidth = lineWidth,
                    isVisibleRaw = isVisibleRaw,
                    staticHidden = staticHidden,
                    onlyWhenSelected = onlyWhenSelected,
                    onlyInPreview = onlyInPreview,
                    onlyOnNonPreview = onlyOnNonPreview,
                    onlyWhileActive = onlyWhileActive,
                    onlyWhileAlive = onlyWhileAlive,
                    onlyWithZoomLevelOrMore = onlyWithZoomLevelOrMore,
                    onlyOnBodyFrameOf = onlyOnBodyFrameOf,
                    conditionNote = notes.joinToString(" · "),
                    exprKeys = exprKeys,
                ),
            )
        }

        // ------------------------------------------------------------- animations
        val animations = ArrayList<RwAnimationSpec>()
        for ((builtinName, prefix) in listOf(
            "moving" to "animation_moving_",
            "idle" to "animation_idle_",
            "attack" to "animation_attack_",
        )) {
            val a = parseAnimation(
                name = builtinName,
                sec = graphics,
                prefix = prefix,
                actionTypes = emptyList(),
                isBuiltin = true,
                sectionLabel = "[graphics]",
                legSpecs = legSpecs,
            )
            if (a != null && a.hasKeyFrames) animations.add(a)
        }
        for (s in sections.values) {
            val lname = s.name.lowercase(Locale.ROOT)
            if (!lname.startsWith("animation_") || lname.length <= 10) continue
            val animName = s.name.substring(10)
            val a = parseAnimation(
                name = animName,
                sec = s,
                prefix = "",
                actionTypes = null,
                isBuiltin = false,
                sectionLabel = "[${s.name}]",
                legSpecs = legSpecs,
            )
            if (a != null) animations.add(a)
        }

        // 原游戏 LegModule：腿部单位移动时由程序化步态驱动（而非 INI 关键帧）。
        // 给 moving 动画打上 proceduralLegWalk；没有 moving 帧的腿单位补一个虚拟 moving 步态动画。
        if (legSpecs.isNotEmpty()) {
            var hasMoveWalk = false
            for (i in animations.indices) {
                val a = animations[i]
                val isMove = a.name.equals("moving", true) ||
                    a.actionTypes.any { it == "move" || it == "moving" }
                if (isMove) {
                    hasMoveWalk = true
                    val loopDur = if (a.hasKeyFrames && a.duration > 0f) a.duration else 0f
                    animations[i] = a.copy(
                        proceduralLegWalk = true,
                        loopTracksDuration = loopDur,
                        duration = max(240f, a.duration),
                        hasKeyFrames = true,
                    )
                }
            }
            if (!hasMoveWalk) {
                animations.add(
                    0,
                    RwAnimationSpec(
                        name = "moving",
                        sectionName = "[graphics] · LegModule 步态",
                        actionTypes = emptyList(),
                        start = 0,
                        end = -1,
                        speed = 40f,
                        pingPong = false,
                        scaleStart = 1f,
                        scaleEnd = 1f,
                        direction = null,
                        tracks = emptyList(),
                        hasKeyFrames = true,
                        duration = 240f,
                        isBuiltin = true,
                        proceduralLegWalk = true,
                        loopTracksDuration = 0f,
                    ),
                )
            }
        }

        val unitName = c("name")?.trim().orEmpty()
        return RwUnitPreviewSpec(
            fileKey = currentFile,
            unitName = unitName,
            imageRaw = imageRaw,
            shadowMode = shadowMode,
            shadowRaw = shadowRaw,
            shadowAnimated = shadowAnimated,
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
            rotateWithDirection = rotateWithDirection,
            lockBodyRotationWithMainTurret = lockBody,
            lockShadowRotationWithMainTurret = lockShadow,
            lockLegRotationWithMainTurret = lockLeg,
            directionSettings = directionSettings,
            mainTurretIndex = mainTurretIndex,
            isFixedFiring = isFixedFiring,
            isBuilding = isBuilding,
            footprint = footprint,
            constructionFootprint = constructionFootprint,
            displayFootprint = displayFootprint,
            buildingToFootprintOffsetX = buildingOffsetX,
            buildingToFootprintOffsetY = buildingOffsetY,
            movementType = movementType,
            targetHeight = targetHeight,
            targetHeightDrift = targetHeightDrift,
            heightChangeRate = heightChangeRate,
            moveSpeed = moveSpeed,
            moveAccelerationSpeed = moveAccelerationSpeed,
            moveDecelerationSpeed = moveDecelerationSpeed,
            moveSlidingMode = moveSlidingMode,
            turrets = turretSpecs,
            legs = legSpecs,
            decals = decalSpecs,
            animations = animations,
        )
    }

    private fun parseAnimation(
        name: String,
        sec: RwSectionInfo,
        prefix: String,
        actionTypes: List<String>?,
        isBuiltin: Boolean,
        sectionLabel: String,
        legSpecs: List<RwLegSpec>,
    ): RwAnimationSpec? {
        fun v(k: String): String? = sec.keys[(prefix + k).lowercase(Locale.ROOT)]?.value?.trim()
        val actions = actionTypes ?: (v("onActions")?.split(',')?.map { it.trim().lowercase(Locale.ROOT) }
            ?.filter { it.isNotEmpty() } ?: emptyList())
        val start = intVal(v("start"), 0)
        val end = intVal(v("end"), -1)
        val speed = floatVal(v("speed"), 40f).let { if (it <= 0f) 40f else it }
        val pingPong = boolVal(v("pingPong"), false)
        val scaleStart = floatVal(v("scale_start"), 1f)
        val scaleEnd = floatVal(v("scale_end"), 1f)
        val timeScale = floatVal(v("KeyframeTimeScale"), 1f).let { if (it <= 0f) 1f else it }
        val direction = parseDirection(sec, "")
        val trackMap = LinkedHashMap<String, MutableList<RwAnimKey>>()
        val trackTypes = LinkedHashMap<String, RwAnimTrackType>()
        val trackTargets = LinkedHashMap<String, String>()

        fun trackKey(type: RwAnimTrackType, targetName: String) = "$type@${targetName.lowercase(Locale.ROOT)}"
        fun addKey(type: RwAnimTrackType, targetName: String, time: Float, value: Float) {
            val k = trackKey(type, targetName)
            trackTypes[k] = type
            trackTargets[k] = targetName
            val list = trackMap.getOrPut(k) { ArrayList() }
            val existing = list.indexOfFirst { kotlin.math.abs(it.time - time) < 0.0001f }
            if (existing >= 0) list[existing] = RwAnimKey(time, value)
            else list.add(RwAnimKey(time, value))
        }

        var baseTime = speed
        if (end != -1) {
            val dur = (end - start + 1) * speed
            addKey(RwAnimTrackType.FRAME, "body", 0f, start.toFloat())
            addKey(RwAnimTrackType.FRAME, "body", dur, end + 0.99f)
            baseTime = dur
        }
        if (scaleStart != 1f || scaleEnd != 1f) {
            addKey(RwAnimTrackType.SCALE, "body", 0f, scaleStart)
            addKey(RwAnimTrackType.SCALE, "body", baseTime, scaleEnd)
        }

        // Legacy part tracks: <target>_<time> = {prop:value, ...}
        val prefLower = prefix.lowercase(Locale.ROOT)
        for ((key, sk) in sec.keys) {
            val lower = key.lowercase(Locale.ROOT)
            if (!lower.startsWith(prefLower)) continue
            val rest0 = lower.substring(prefLower.length)
            val underscore = rest0.indexOf('_')
            if (underscore <= 0) continue
            val tgt = rest0.substring(0, underscore)
            val timeStr = rest0.substring(underscore + 1)
            val grp = when {
                tgt.startsWith("leg") || tgt.startsWith("arm") -> "legarm"
                tgt.startsWith("turret") -> "turret"
                tgt == "body" -> "body"
                tgt == "effect" -> "effect"
                else -> continue
            }
            val time = parseTime(timeStr) ?: continue
            val value = sk.value.trim()
            if (!value.startsWith("{") || !value.endsWith("}")) continue
            val inner = value.substring(1, value.length - 1)
            for (part in inner.split(',')) {
                val ci = part.indexOf(':')
                if (ci < 0) continue
                val prop = part.substring(0, ci).trim().lowercase(Locale.ROOT)
                val pv = part.substring(ci + 1).trim()
                when (grp) {
                    "legarm" -> {
                        val type = when (prop) {
                            "x" -> RwAnimTrackType.LEG_X
                            "y" -> RwAnimTrackType.LEG_Y
                            "dir" -> RwAnimTrackType.LEG_DIR
                            "height" -> RwAnimTrackType.LEG_HEIGHT
                            "alpha" -> RwAnimTrackType.LEG_ALPHA
                            else -> null
                        } ?: continue
                        val num = pv.toFloatOrNull() ?: continue
                        addKey(type, tgt, time, num)
                    }
                    "turret" -> {
                        val type = when (prop) {
                            "x" -> RwAnimTrackType.TURRET_X
                            "y" -> RwAnimTrackType.TURRET_Y
                            else -> null
                        } ?: continue
                        val num = pv.toFloatOrNull() ?: continue
                        addKey(type, tgt, time, num)
                    }
                    "body" -> {
                        val type = when (prop) {
                            "frame" -> RwAnimTrackType.FRAME
                            "scale" -> RwAnimTrackType.SCALE
                            else -> null
                        } ?: continue
                        val num = pv.toFloatOrNull() ?: continue
                        addKey(type, "body", time, num)
                    }
                    "effect" -> {
                        if (prop == "name" || prop == "x" || prop == "y") {
                            addKey(RwAnimTrackType.EVENT, "effect", time, 0f)
                        }
                    }
                }
            }
        }

        val tracks = ArrayList<RwAnimTrack>()
        var duration = if (end != -1 || scaleStart != 1f || scaleEnd != 1f) baseTime * timeScale else 0f
        for ((k, list) in trackMap) {
            val type = trackTypes[k] ?: continue
            val targetName = trackTargets[k] ?: ""
            val keys = list.sortedBy { it.time }.map { RwAnimKey(it.time * timeScale, it.value) }
            if (keys.isEmpty()) continue
            var targetIndex = 0
            when (type) {
                RwAnimTrackType.LEG_X, RwAnimTrackType.LEG_Y, RwAnimTrackType.LEG_DIR,
                RwAnimTrackType.LEG_HEIGHT, RwAnimTrackType.LEG_ALPHA -> {
                    targetIndex = legSpecs.indexOfFirst { it.name.equals(targetName, true) }
                    if (targetIndex < 0) continue
                }
                RwAnimTrackType.TURRET_X, RwAnimTrackType.TURRET_Y -> {
                    val n = targetName.removePrefix("turret").toIntOrNull() ?: continue
                    targetIndex = n - 1
                }
                else -> targetIndex = 0
            }
            val track = RwAnimTrack(type, targetName, targetIndex, keys)
            tracks.add(track)
            if (track.endTime > duration) duration = track.endTime
        }
        val hasKeyFrames = tracks.any { it.keys.isNotEmpty() }
        return RwAnimationSpec(
            name = name,
            sectionName = sectionLabel,
            actionTypes = actions,
            start = start,
            end = end,
            speed = speed,
            pingPong = pingPong,
            scaleStart = scaleStart,
            scaleEnd = scaleEnd,
            direction = direction,
            tracks = tracks,
            hasKeyFrames = hasKeyFrames,
            duration = duration,
            isBuiltin = isBuiltin,
        )
    }

    // ------------------------------------------------------------------ images

    private val bitmapCache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 96
    }

    private fun lock() = bitmapCache

    private fun cachedBitmap(key: String): Bitmap? = synchronized(lock()) { bitmapCache[key] }

    private fun putBitmap(key: String, bmp: Bitmap) {
        synchronized(lock()) { bitmapCache[key] = bmp }
    }

    fun clearCache() {
        synchronized(lock()) { bitmapCache.clear() }
    }

    private data class RawRef(val raw: String, val shadowSilhouette: Boolean)

    private fun parseRawRef(rawIn: String?): RawRef? {
        var t = cleanRaw(rawIn)
        if (t.isEmpty()) return null
        var shadow = false
        if (t.startsWith("SHADOW:")) {
            shadow = true
            t = t.substring(7)
        }
        if (t.isEmpty()) return null
        return RawRef(t, shadow)
    }

    private fun silhouette(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val a = (px[i] ushr 24) and 0xFF
            px[i] = (a shl 24)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun shadowOf(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        val sw = min(w, src.width)
        val sh = min(h, src.height)
        val srcPx = IntArray(sw * sh)
        src.getPixels(srcPx, 0, sw, 0, 0, sw, sh)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val a = (srcPx[y * sw + x] ushr 24) and 0xFF
                px[y * w + x] = a shl 24
            }
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun loadRefBitmap(
        state: AppState,
        currentFile: String,
        ref: RawRef?,
    ): Bitmap? {
        if (ref == null) return null
        val resolved = state.resolveCodePath(currentFile, ref.raw) ?: return null
        val cacheKey = (if (ref.shadowSilhouette) "shadow:" else "img:") + resolved
        cachedBitmap(cacheKey)?.let { return it }
        val bytes = state.readPathBytes(resolved) ?: return null
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inDither = false
        }
        val decoded = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        } ?: return null
        val bmp = if (ref.shadowSilhouette) silhouette(decoded) else decoded
        putBitmap(cacheKey, bmp)
        return bmp
    }

    // ------------------------------------------------------------ copyFrom / @copyFromSection

    private fun cloneSection(info: RwSectionInfo): RwSectionInfo {
        val copy = RwSectionInfo(info.name, info.line)
        copy.keys.putAll(info.keys)
        return copy
    }

    /**
     * CustomUnitLoader + IniReader.copyFrom: target sections/keys fill only the
     * gaps of the current document (current file wins), except when the current
     * section sets `@copyFrom_skipThisSection: true`.
     */
    private fun mergeMissingSections(dst: LinkedHashMap<String, RwSectionInfo>, src: RwDocIndex) {
        for ((secLower, srcSec) in src.sections) {
            val cur = dst[secLower]
            if (cur == null) {
                dst[secLower] = cloneSection(srcSec)
                continue
            }
            val skip = cur.keys["@copyfrom_skipthissection"]?.value?.trim()?.lowercase(Locale.ROOT)
            if (skip == "true" || skip == "1") continue
            for ((k, v) in srcSec.keys) {
                if (!cur.keys.containsKey(k)) cur.keys[k] = v
            }
        }
    }

    private fun resolveCopyTarget(state: AppState, fromPath: String, token: String): String? {
        val t = token.trim().trim('"', '\'')
        if (t.isEmpty() || t.contains("..")) return null
        return try {
            state.resolveCodePath(fromPath, t)
        } catch (_: Throwable) {
            null
        }
    }

    /** Source applyCopyFrom: splits [core] copyFrom by comma, reverses the list, fills missing keys recursively (depth 10). */
    private fun applyCopyFromChain(
        state: AppState,
        dst: LinkedHashMap<String, RwSectionInfo>,
        sourceDoc: RwDocIndex,
        sourcePath: String,
        depth: Int,
        visited: MutableSet<String>,
    ) {
        if (depth > 10) return
        val raw = sourceDoc.section("core")?.keys?.get("copyfrom")?.value?.trim().orEmpty()
        if (raw.isEmpty()) return
        val tokens = raw.split(',')
            .map { it.trim().trim('"', '\'') }
            .filter {
                it.isNotEmpty() &&
                    !it.equals("null", true) &&
                    !it.equals("NONE", true) &&
                    !it.equals("IGNORE", true)
            }
        for (token in tokens.reversed()) {
            if (token.contains("..")) continue
            val resolved = resolveCopyTarget(state, sourcePath, token) ?: continue
            val visitKey = resolved.lowercase(Locale.ROOT)
            if (!visited.add(visitKey)) continue
            val text = try {
                state.readPathBytes(resolved)?.toString(Charsets.UTF_8)
            } catch (_: Throwable) {
                null
            }
            if (text != null) {
                val targetDoc = RwDocIndex.parse(text)
                mergeMissingSections(dst, targetDoc)
                applyCopyFromChain(state, dst, targetDoc, resolved, depth + 1, visited)
            }
            visited.remove(visitKey)
        }
    }

    /**
     * Source applyCopyFromSection: after file copyFrom, every section carrying
     * `@copyFromSection: A, B` copies missing keys from the listed sections
     * (nested references also land in the original destination section).
     */
    private fun applyCopyFromSections(dst: LinkedHashMap<String, RwSectionInfo>) {
        for (secLower in dst.keys.toList()) {
            val sec = dst[secLower] ?: continue
            if (!sec.keys.containsKey("@copyfromsection")) continue
            applySectionCopy(dst, secLower, secLower, 0, HashSet())
        }
    }

    private fun applySectionCopy(
        dst: LinkedHashMap<String, RwSectionInfo>,
        destLower: String,
        srcLower: String,
        depth: Int,
        visited: MutableSet<String>,
    ) {
        if (depth > 10) return
        val src = dst[srcLower] ?: return
        val raw = src.keys["@copyfromsection"]?.value?.trim().orEmpty()
        if (raw.isEmpty()) return
        val tokens = raw.trim('"', '\'').split(',')
            .map { it.trim().trim('"', '\'') }
            .filter {
                it.isNotEmpty() &&
                    !it.equals("null", true) &&
                    !it.equals("NONE", true) &&
                    !it.equals("IGNORE", true)
            }
        for (token in tokens.reversed()) {
            val tLower = token.lowercase(Locale.ROOT)
            val target = dst[tLower] ?: continue
            val dest = dst[destLower] ?: continue
            for ((k, v) in target.keys) {
                if (v.value.trim().equals("IGNORE", true)) continue
                if (!dest.keys.containsKey(k)) dest.keys[k] = v
            }
            val visitKey = "$destLower|$tLower"
            if (visited.add(visitKey)) {
                applySectionCopy(dst, destLower, tLower, depth + 1, visited)
                visited.remove(visitKey)
            }
        }
    }

    /** Build the game-effective INI index: [core] copyFrom chain + all-units.template + @copyFromSection. */
    private fun resolveEffectiveDoc(state: AppState, currentFile: String, doc: RwDocIndex): RwDocIndex {
        val secs = LinkedHashMap<String, RwSectionInfo>()
        for ((k, info) in doc.sections) secs[k] = cloneSection(info)
        val visited = HashSet<String>()
        visited.add(currentFile.lowercase(Locale.ROOT))
        // 1) current file's [core] copyFrom chain (current keys win; targets fill gaps)
        applyCopyFromChain(state, secs, doc, currentFile, 0, visited)
        // 2) mod-root all-units.template is copied afterwards by CustomUnitLoader
        val baseName = currentFile.substringAfterLast('/').substringAfterLast('\\')
        if (!baseName.equals("all-units.template", true)) {
            val tpl = try {
                state.resolveCodePath(currentFile, "ROOT:all-units.template")
            } catch (_: Throwable) {
                null
            }
            if (!tpl.isNullOrBlank()) {
                val visitKey = tpl.lowercase(Locale.ROOT)
                if (visited.add(visitKey)) {
                    val text = try {
                        state.readPathBytes(tpl)?.toString(Charsets.UTF_8)
                    } catch (_: Throwable) {
                        null
                    }
                    if (text != null) {
                        val tplDoc = RwDocIndex.parse(text)
                        mergeMissingSections(secs, tplDoc)
                        applyCopyFromChain(state, secs, tplDoc, tpl, 1, visited)
                    }
                    visited.remove(visitKey)
                }
            }
        }
        // 3) @copyFromSection inside the merged document
        applyCopyFromSections(secs)
        return RwDocIndex(secs, doc.memories, doc.unitName, emptyList())
    }

    /** Decode all referenced images and compute derived sheet metrics. */
    fun load(state: AppState, currentFile: String, doc: RwDocIndex): RwUnitPreviewData? {
        val effectiveDoc = resolveEffectiveDoc(state, currentFile, doc)
        val spec = parse(currentFile, effectiveDoc) ?: return null
        val main = loadRefBitmap(state, currentFile, parseRawRef(spec.imageRaw))
        val globalTurret = loadRefBitmap(state, currentFile, parseRawRef(spec.turretImageRaw))
        val back = loadRefBitmap(state, currentFile, parseRawRef(spec.backRaw))

        val total = spec.frameCount
        val mainW = main?.width ?: 0
        val mainH = main?.height ?: 0
        val fw: Int
        val fh: Int
        val framesPerRow: Int
        if (main != null) {
            fw = if (spec.frameWidthCfg > 0) spec.frameWidthCfg else max(1, mainW / total)
            if (spec.frameHeightCfg > 0) {
                fh = spec.frameHeightCfg
                framesPerRow = if (spec.frameHeightCfg < mainH) max(1, mainW / max(1, fw)) else Int.MAX_VALUE
            } else {
                fh = max(1, mainH)
                framesPerRow = Int.MAX_VALUE
            }
        } else {
            fw = if (spec.frameWidthCfg > 0) spec.frameWidthCfg else 1
            fh = if (spec.frameHeightCfg > 0) spec.frameHeightCfg else 1
            framesPerRow = Int.MAX_VALUE
        }

        var bodyScale = 1f
        if (spec.scaleImagesTo > 0f) bodyScale = spec.scaleImagesTo * spec.globalScale / fw
        if (spec.imageScaleCfg != 1f) bodyScale *= spec.imageScaleCfg
        if (bodyScale <= 0f || bodyScale.isNaN()) bodyScale = 1f

        var turretScale = 1f
        if (spec.scaleTurretImagesTo > 0f && globalTurret != null && globalTurret.width > 0) {
            turretScale = spec.scaleTurretImagesTo * spec.globalScale / globalTurret.width
        }
        if (spec.turretImageScaleCfg != 1f) turretScale *= spec.turretImageScaleCfg
        if (turretScale <= 0f || turretScale.isNaN()) turretScale = 1f

        val shadow: Bitmap? = when (spec.shadowMode) {
            "AUTO" -> if (main != null) {
                shadowOf(
                    main,
                    fw.coerceAtMost(main.width).coerceAtLeast(1),
                    fh.coerceAtMost(main.height).coerceAtLeast(1),
                )
            } else null
            "AUTO_ANIMATED" -> if (main != null) shadowOf(main, main.width, main.height) else null
            "FILE" -> loadRefBitmap(state, currentFile, parseRawRef(spec.shadowRaw))
            else -> null
        }

        val turrets = spec.turrets.map { t ->
            val own = if (t.imageRaw.isNotEmpty()) loadRefBitmap(state, currentFile, parseRawRef(t.imageRaw)) else null
            RwUnitTurretAsset(t, own ?: globalTurret)
        }
        val legs = spec.legs.map { l ->
            RwUnitLegAsset(
                l,
                loadRefBitmap(state, currentFile, parseRawRef(l.legRaw)),
                loadRefBitmap(state, currentFile, parseRawRef(l.footRaw)),
                loadRefBitmap(state, currentFile, parseRawRef(l.footShadowRaw)),
            )
        }
        val decals = spec.decals.map { d ->
            val img = if (d.imageRaw.isNotEmpty()) loadRefBitmap(state, currentFile, RawRef(d.imageRaw, false)) else null
            val sh = if (d.imageShadowRaw.isNotEmpty()) loadRefBitmap(state, currentFile, RawRef(d.imageShadowRaw, false)) else null
            val stack = ArrayList<Bitmap?>()
            for (e in d.imageStack) {
                val b = loadRefBitmap(state, currentFile, RawRef(e.raw, false))
                repeat(e.count) { stack.add(b) }
            }
            RwDecalAsset(d, img, sh, stack)
        }

        val missing = when {
            spec.imageRaw.isEmpty() -> "未填写 image"
            main == null -> "缺少 image：${spec.imageRaw.take(24)}"
            else -> null
        }
        return RwUnitPreviewData(
            spec = spec,
            main = main,
            shadow = shadow,
            back = back,
            globalTurret = globalTurret,
            turrets = turrets,
            legs = legs,
            decals = decals,
            frameWidth = fw,
            frameHeight = fh,
            framesPerRow = framesPerRow,
            bodyImageScale = bodyScale,
            turretImageScale = turretScale,
            animations = spec.animations,
            missingImage = missing,
        )
    }
}
