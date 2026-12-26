package com.endmce.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Small mutable 2D offset (preview-only engineering adjustments). */
data class RwOffset(var x: Float = 0f, var y: Float = 0f)

object UnitPreviewKeys {
    const val BODY = "body"
    const val SHADOW = "shadow"
    const val BACK = "back"
    const val GLOBAL_TURRET = "global_turret"
    fun turret(i: Int) = "turret:$i"
    fun leg(i: Int) = "leg:$i"
    fun muzzle(i: Int) = "muzzle:$i"
    fun decal(i: Int) = "decal:$i"
    fun turretIndex(key: String): Int? = if (key.startsWith("turret:")) key.substringAfter(':').toIntOrNull() else null
    fun legIndex(key: String): Int? = if (key.startsWith("leg:")) key.substringAfter(':').toIntOrNull() else null
    fun muzzleIndex(key: String): Int? = if (key.startsWith("muzzle:")) key.substringAfter(':').toIntOrNull() else null
    fun decalIndex(key: String): Int? = if (key.startsWith("decal:")) key.substringAfter(':').toIntOrNull() else null
}

/** Mutable per-decal tuning values (start from the parsed INI spec, saved back by RwUnitEngineeringSave). */
data class RwDecalParams(
    var xAbs: Float,
    var yAbs: Float,
    var xRel: Float,
    var yRel: Float,
    var h: Float,
    var dir: Float,
    var pivot: Float,
    var scale: Float,
    var order: Float,
) {
    companion object {
        fun from(spec: RwDecalSpec) = RwDecalParams(
            xAbs = spec.xOffsetAbsolute,
            yAbs = spec.yOffsetAbsolute,
            xRel = spec.xOffsetRelative,
            yRel = spec.yOffsetRelative,
            h = spec.hOffset,
            dir = spec.dirOffset,
            pivot = spec.pivotOffset,
            scale = spec.imageScale,
            order = spec.order,
        )
    }
}

/** Runtime state of one leg/arm (LegRuntimeState + owner-independent fields). */
class UnitLegRenderState {
    var currentX = 0f
    var currentY = 0f
    var targetX = 0f
    var targetY = 0f
    var distanceSq = 0f
    var height = 0.1f
    var rotation = 0f
    var legDirection = 0f
    var legXOffset = 0f
    var legYOffset = 0f
    var groundedTime = 0f
    var stepping = false
    var targetDirty = true
    var needsReset = false
    var randomizeOnReset = false
    var legAlpha = 1f
    var impactHandled = true
}

/**
 * Live preview scene: unit orientation, hover z, turret angles, leg physics and
 * engineering-only offsets. Mirrors the render-time math from RW 1.15 source.
 */
class UnitPreviewScene(val data: RwUnitPreviewData) {
    val spec: RwUnitPreviewSpec get() = data.spec

    var rotation = 0f
    var z = 0f
    var animationFrame = spec.defaultFrame
    var animationScale = 1f
    var activeDirection: RwDirectionSpec? = spec.directionSettings

    val turretAngles = FloatArray(spec.turrets.size) { spec.turrets[it].idleDir }
    val legs = Array(spec.legs.size) { UnitLegRenderState() }

    /** Preview-only pixel offsets per component key (`body`, `shadow`, `turret:0`, `leg:0` …). */
    val adjustments = LinkedHashMap<String, RwOffset>()
    /** Preview-only local barrelX/barrelY offsets for firing positions (`muzzle:i`). */
    val muzzleAdjust = HashMap<Int, RwOffset>()
    private val muzzleHeightAdjust = HashMap<Int, Float>()
    /** Preview/engineering edits for `[decal_*]` offsets (absolute values; null = INI defaults). */
    val decalEdits = LinkedHashMap<Int, RwDecalParams>()
    /** Preview-only body image_offsetH adjustment. */
    var bodyHAdjust = 0f
    /** Preview-only turret image_drawOffsetX/Y adjustments (image offset inside the turret mount). */
    val turretDrawAdjust = HashMap<Int, RwOffset>()

    fun decalParams(i: Int): RwDecalParams {
        val d = spec.decals.getOrNull(i)
            ?: return RwDecalParams(0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        return decalEdits.getOrPut(i) { RwDecalParams.from(d) }
    }

    fun turretDrawOffset(i: Int): RwOffset = turretDrawAdjust.getOrPut(i) { RwOffset(0f, 0f) }

    fun resetTurretDraw(i: Int) {
        turretDrawAdjust.remove(i)
    }

    // Movement/leg simulation state.
    var unitX = 0f
    var unitY = 0f
    var currentSpeed = 0f
    private var prevLegX = 0f
    private var prevLegY = 0f
    private var prevLegZ = 0f
    private var prevLegRotation = 0f
    private var hoverPhase = 0f
    private val sweepTimer = FloatArray(spec.turrets.size)
    private val sweepTarget = FloatArray(spec.turrets.size)
    private val legDirAnimActive = BooleanArray(spec.legs.size)
    private val legHeightAnimActive = BooleanArray(spec.legs.size)
    private val legAlphaAnimActive = BooleanArray(spec.legs.size)

    init {
        resetTurrets()
        resetLegs()
    }

    fun offset(key: String): RwOffset = adjustments[key] ?: RwOffset(0f, 0f)

    fun setOffset(key: String, x: Float, y: Float) {
        val o = adjustments.getOrPut(key) { RwOffset() }
        o.x = x
        o.y = y
    }

    fun addOffset(key: String, dx: Float, dy: Float) {
        val o = adjustments.getOrPut(key) { RwOffset() }
        o.x += dx
        o.y += dy
    }

    fun muzzleOffset(i: Int): RwOffset = muzzleAdjust[i] ?: RwOffset(0f, 0f)

    fun addMuzzleLocal(i: Int, dBarrelX: Float, dBarrelY: Float) {
        val o = muzzleAdjust.getOrPut(i) { RwOffset() }
        o.x += dBarrelX
        o.y += dBarrelY
    }

    fun setMuzzleLocal(i: Int, dBarrelX: Float, dBarrelY: Float) {
        val o = muzzleAdjust.getOrPut(i) { RwOffset() }
        o.x = dBarrelX
        o.y = dBarrelY
    }

    fun muzzleHeightOffset(i: Int): Float = muzzleHeightAdjust[i] ?: 0f

    fun addMuzzleHeight(i: Int, dHeight: Float) {
        muzzleHeightAdjust[i] = muzzleHeightOffset(i) + dHeight
    }

    fun setMuzzleHeight(i: Int, dHeight: Float) {
        muzzleHeightAdjust[i] = dHeight
    }

    fun resetAdjustments() {
        adjustments.clear()
        muzzleAdjust.clear()
        muzzleHeightAdjust.clear()
        decalEdits.clear()
        bodyHAdjust = 0f
        turretDrawAdjust.clear()
    }

    fun resetComponent(key: String) {
        adjustments.remove(key)
        UnitPreviewKeys.muzzleIndex(key)?.let {
            muzzleAdjust.remove(it)
            muzzleHeightAdjust.remove(it)
        }
        UnitPreviewKeys.decalIndex(key)?.let {
            decalEdits.remove(it)
        }
        UnitPreviewKeys.turretIndex(key)?.let {
            turretDrawAdjust.remove(it)
        }
        if (key == UnitPreviewKeys.BODY) bodyHAdjust = 0f
    }

    fun resetTurrets() {
        for (i in spec.turrets.indices) {
            turretAngles[i] = rotation + spec.turrets[i].idleDir
            sweepTimer[i] = 0f
            sweepTarget[i] = 0f
        }
    }

    /** Source `rebuildLegStates` → `resetLegs()` (LegModule.onUpdate with f = 0). */
    fun resetLegs() {
        currentSpeed = 0f
        val f = if (spec.lockLegRotationWithMainTurret) {
            turretAngles.getOrElse(spec.mainTurretIndex) { rotation }
        } else rotation
        prevLegX = unitX
        prevLegY = unitY
        prevLegZ = z
        prevLegRotation = f
        val rad = Math.toRadians(f.toDouble())
        val cosF = cos(rad).toFloat()
        val sinF = sin(rad).toFloat()
        for (i in legs.indices) {
            val cfg = spec.legs[i]
            val s = legs[i]
            val px = cfg.positionX
            val py = cfg.positionY
            val tx = cosF * py - sinF * px
            val ty = cosF * px + sinF * py
            s.currentX = tx
            s.currentY = ty
            s.targetX = tx
            s.targetY = ty
            s.distanceSq = 0f
            s.height = 0.1f
            s.rotation = cfg.endDirOffset + f
            s.legDirection = 0f
            s.legXOffset = 0f
            s.legYOffset = 0f
            s.groundedTime = 0f
            s.stepping = false
            s.targetDirty = true
            s.needsReset = false
            s.randomizeOnReset = false
            s.legAlpha = cfg.alpha
            s.impactHandled = true
        }
    }

    /** Panel/static use: only frame + scale + direction from the active animation. */
    fun applyAnimationLight(anim: RwAnimationSpec?, time: Float) {
        animationFrame = spec.defaultFrame
        animationScale = 1f
        activeDirection = anim?.direction ?: spec.directionSettings
        if (anim == null) return
        val trackTime = trackSampleTime(anim, time)
        for (track in anim.tracks) {
            if (track.keys.isEmpty()) continue
            val v = track.sample(trackTime)
            when (track.type) {
                RwAnimTrackType.FRAME -> animationFrame = v.toInt().coerceIn(0, spec.frameCount - 1)
                RwAnimTrackType.SCALE -> animationScale = if (v > 0f) v else 1f
                else -> {}
            }
        }
    }

    /** Apply all animation tracks (source AnimationState.applyAnimation). */
    fun applyAnimationFull(anim: RwAnimationSpec?, time: Float) {
        val dirTracks = HashSet<Int>()
        val heightTracks = HashSet<Int>()
        val alphaTracks = HashSet<Int>()
        val xTracks = HashSet<Int>()
        val yTracks = HashSet<Int>()
        val dirVals = HashMap<Int, Float>()
        val heightVals = HashMap<Int, Float>()
        val alphaVals = HashMap<Int, Float>()
        val xVals = HashMap<Int, Float>()
        val yVals = HashMap<Int, Float>()
        var frame = spec.defaultFrame
        var scale = 1f
        if (anim != null) {
            val trackTime = trackSampleTime(anim, time)
            for (track in anim.tracks) {
                if (track.keys.isEmpty()) continue
                val v = track.sample(trackTime)
                when (track.type) {
                    RwAnimTrackType.FRAME ->
                        frame = v.toInt().coerceIn(0, spec.frameCount - 1)
                    RwAnimTrackType.SCALE -> scale = if (v > 0f) v else 1f
                    RwAnimTrackType.LEG_X -> if (track.targetIndex in legs.indices) { xTracks.add(track.targetIndex); xVals[track.targetIndex] = v }
                    RwAnimTrackType.LEG_Y -> if (track.targetIndex in legs.indices) { yTracks.add(track.targetIndex); yVals[track.targetIndex] = v }
                    RwAnimTrackType.LEG_DIR -> if (track.targetIndex in legs.indices) { dirTracks.add(track.targetIndex); dirVals[track.targetIndex] = v }
                    RwAnimTrackType.LEG_HEIGHT -> if (track.targetIndex in legs.indices) { heightTracks.add(track.targetIndex); heightVals[track.targetIndex] = v }
                    RwAnimTrackType.LEG_ALPHA -> if (track.targetIndex in legs.indices) { alphaTracks.add(track.targetIndex); alphaVals[track.targetIndex] = v }
                    else -> {}
                }
            }
        }
        animationFrame = frame
        animationScale = scale
        activeDirection = anim?.direction ?: spec.directionSettings
        for (i in legs.indices) {
            val s = legs[i]
            if (legDirAnimActive[i] && i !in dirTracks) s.legDirection = 0f
            if (legAlphaAnimActive[i] && i !in alphaTracks) s.legAlpha = spec.legs[i].alpha
            s.legXOffset = xVals[i] ?: 0f
            s.legYOffset = yVals[i] ?: 0f
            if (i in xTracks || i in yTracks) {
                s.stepping = true
                s.targetDirty = true
            }
            if (i in dirTracks) s.legDirection = dirVals[i] ?: 0f
            if (i in heightTracks) s.height = heightVals[i] ?: 0f
            if (i in alphaTracks) s.legAlpha = (alphaVals[i] ?: spec.legs[i].alpha).coerceIn(0f, 1f)
            legDirAnimActive[i] = i in dirTracks
            legHeightAnimActive[i] = i in heightTracks
            legAlphaAnimActive[i] = i in alphaTracks
        }
    }

    private fun trackSampleTime(anim: RwAnimationSpec, time: Float): Float {
        if (anim.proceduralLegWalk && anim.loopTracksDuration > 0f) {
            val d = anim.loopTracksDuration
            return ((time % d) + d) % d
        }
        return time
    }

    /**
     * One 60 Hz game tick: hover height, turret idle, leg simulation (LegModule.onUpdate)
     * and then animation application (CustomUnit.update calls animationState.update last).
     */
    fun tick(
        dtTicks: Float,
        anim: RwAnimationSpec?,
        animTime: Float,
        moveActive: Boolean,
        hoverActive: Boolean,
        turretIdleActive: Boolean,
        scrubWalk: Boolean = false,
    ) {
        val f = dtTicks.coerceIn(0f, 4f)
        if (f <= 0f) return

        // ---- hover z (CustomUnit.update movement branch)
        if (hoverActive) {
            var target = spec.targetHeight
            if (spec.targetHeightDrift != 0f) {
                hoverPhase += 2f * f
                if (hoverPhase > 360f) hoverPhase -= 360f
                target += sin(Math.toRadians(hoverPhase.toDouble())).toFloat() * spec.targetHeightDrift
            }
            val step = max(0.12f * f, abs(target - z) * 0.085f)
            z = approach(z, target, step)
        } else if (z != 0f) {
            val step = max(0.12f * f, z * 0.085f)
            z = approach(z, 0f, step)
        }

        // ---- turret idle (CustomUnit.updateTurretIdle)
        if (turretIdleActive) {
            for (i in spec.turrets.indices) {
                val t = spec.turrets[i]
                val parentAngle = if (t.attachedToIndex in turretAngles.indices) turretAngles[t.attachedToIndex] else rotation
                val rest = parentAngle + t.idleDir
                if (t.idleSpin != 0f) {
                    var a = turretAngles[i] + t.idleSpin * f
                    while (a > 180f) a -= 360f
                    while (a < -180f) a += 360f
                    turretAngles[i] = a
                } else if (t.idleSweepAngle != 0f) {
                    sweepTimer[i] += f
                    val target = rest + sweepTarget[i]
                    val speed = abs(t.idleSweepSpeed) * f
                    turretAngles[i] += angleDeltaClamped(turretAngles[i], target, speed)
                    if (sweepTimer[i] > t.idleSweepDelay) {
                        sweepTimer[i] = 0f
                        sweepTarget[i] = if (sweepTarget[i] > 0f) -t.idleSweepAngle else t.idleSweepAngle
                    }
                } else {
                    turretAngles[i] += angleDeltaClamped(turretAngles[i], rest, 2f * f)
                }
            }
        }

        // ---- legs (source: CombatUnit movement accel/decel → LegModule.onUpdate)
        if (scrubWalk && anim != null && anim.proceduralLegWalk) {
            simulateLegWalk(animTime)
        } else {
            val step = stepMove(f, moveActive)
            updateLegs(f, step[0], step[1], moveActive)
        }

        applyAnimationFull(anim, animTime)
    }

    /** Source CombatUnit.update movement: currentSpeed approaches 1/0 with moveAcceleration/DecelerationSpeed. */
    private fun stepMove(f: Float, wantMove: Boolean): FloatArray {
        val target = if (wantMove) 1f else 0f
        if (spec.moveSlidingMode) {
            currentSpeed = target
        } else if (currentSpeed < target) {
            currentSpeed = approach(currentSpeed, target, spec.moveAccelerationSpeed * f)
        } else if (currentSpeed > target) {
            currentSpeed = approach(currentSpeed, target, spec.moveDecelerationSpeed * f)
        }
        if (currentSpeed == 0f || spec.moveSpeed == 0f) return floatArrayOf(0f, 0f)
        val ang = Math.toRadians(rotation.toDouble())
        val dist = spec.moveSpeed * currentSpeed * f
        val dx = (cos(ang) * dist).toFloat()
        val dy = (sin(ang) * dist).toFloat()
        unitX += dx
        unitY += dy
        return floatArrayOf(dx, dy)
    }

    /**
     * Deterministic replay of original game LegModule walking from rest over [tTicks] ticks
     * (for animation-editor timeline scrubbing / procedural moving animation).
     */
    fun simulateLegWalk(tTicks: Float) {
        if (legs.isEmpty()) return
        unitX = 0f
        unitY = 0f
        resetLegs()
        currentSpeed = 0f
        var rem = tTicks.coerceIn(0f, 1200f)
        while (rem > 0.0001f) {
            val f = if (rem > 1f) 1f else rem
            val step = stepMove(f, true)
            updateLegs(f, step[0], step[1], true)
            rem -= f
        }
    }

    private fun updateLegs(f: Float, stepDx: Float, stepDy: Float, moveActive: Boolean) {
        if (legs.isEmpty()) return
        val f2 = if (spec.lockLegRotationWithMainTurret) {
            turretAngles.getOrElse(spec.mainTurretIndex) { rotation }
        } else rotation
        val f3 = stepDx
        val f4 = stepDy
        val f5 = z - prevLegZ
        val f6 = f2 - prevLegRotation
        val moved = f3 != 0f || f4 != 0f || f6 != 0f
        prevLegX = unitX
        prevLegY = unitY
        prevLegZ = z
        prevLegRotation = f2

        var vx = 0f
        var vy = 0f
        if (spec.moveSpeed != 0f && currentSpeed != 0f) {
            val ang = Math.toRadians(rotation.toDouble())
            vx = (cos(ang) * spec.moveSpeed * currentSpeed * 15f).toFloat()
            vy = (sin(ang) * spec.moveSpeed * currentSpeed * 15f).toFloat()
            val d2 = vx * vx + vy * vy
            if (d2 > 0f) {
                val mag = min(240f * d2, 15f)
                val a = atan2(vy.toDouble(), vx.toDouble())
                vx = (cos(a) * mag).toFloat()
                vy = (sin(a) * mag).toFloat()
            }
        }

        var steppingCount = 0
        var maxDistSq = 0f
        var furthest = -1
        for (i in legs.indices) {
            val c = spec.legs[i]
            val s = legs[i]
            var z2 = false
            var z3 = false
            if (s.needsReset) {
                z2 = true
                s.needsReset = false
                s.targetDirty = true
                if (s.randomizeOnReset) z3 = true
                s.randomizeOnReset = false
            }
            if (!c.targetHeightRelative) s.height -= f5
            if (!c.lockMovement) {
                if (moved) {
                    s.currentX -= f3
                    s.currentY -= f4
                    s.targetDirty = true
                }
            } else if (moved && f6 != 0f) {
                val r = Math.toRadians(f6.toDouble())
                val cs = cos(r).toFloat()
                val sn = sin(r).toFloat()
                val nx = s.currentX * cs - s.currentY * sn
                val ny = sn * s.currentX + cs * s.currentY
                s.currentX = nx
                s.currentY = ny
                s.rotation += f6
                s.targetDirty = true
            }
            if (!c.hidden) {
                if (c.spinRate != 0f) {
                    s.legDirection = (s.legDirection + c.spinRate * f) % 360f
                }
                if (s.targetDirty) {
                    val r = Math.toRadians(f2.toDouble())
                    val cs = cos(r).toFloat()
                    val sn = sin(r).toFloat()
                    val px = c.positionX + s.legXOffset
                    val py = c.positionY + s.legYOffset
                    s.targetX = cs * py - sn * px
                    s.targetY = cs * px + sn * py
                    if (z2) {
                        s.currentX = s.targetX
                        s.currentY = s.targetY
                        s.rotation = c.endDirOffset + f2
                        s.targetDirty = true
                        if (z3) {
                            s.currentX *= 0.6f
                            s.currentY *= 0.6f
                            s.height = -3f
                        }
                    }
                    if (!c.lockMovement) {
                        s.targetX += c.estimatingPositionMultiplier * vx
                        s.targetY += c.estimatingPositionMultiplier * vy
                    }
                    val ddx = s.currentX - s.targetX
                    val ddy = s.currentY - s.targetY
                    s.distanceSq = ddx * ddx + ddy * ddy
                    if (s.distanceSq > maxDistSq) {
                        maxDistSq = s.distanceSq
                        furthest = i
                    }
                    if (s.stepping && !c.lockMovement) steppingCount++
                }
            }
        }
        for (i in legs.indices) {
            val c = spec.legs[i]
            val s = legs[i]
            if (c.hidden) continue
            var f11 = c.targetHeight
            if (!c.targetHeightRelative) f11 -= z
            val f12 = f11 + c.liftingHeightOffset
            if (s.distanceSq > 90000f) {
                s.currentX = c.positionX
                s.currentY = c.positionY
            } else if (s.distanceSq > c.hardLimit * c.hardLimit) {
                val ang = Math.toDegrees(atan2((s.currentY - s.targetY).toDouble(), (s.currentX - s.targetX).toDouble())).toFloat()
                val rad = Math.toRadians(ang.toDouble())
                s.currentX = s.targetX + (cos(rad) * c.hardLimit).toFloat()
                s.currentY = s.targetY + (sin(rad) * c.hardLimit).toFloat()
                s.stepping = true
            }
            if (!s.stepping && s.height <= 0.1f + f11 && steppingCount < c.holdDisMinMaxMovingLegs &&
                (i == furthest || !c.holdMoveOnlyIfFurthest)
            ) {
                var z4 = false
                if (c.holdDisMinCheckNeighbours) {
                    for (n in c.neighbourIndices) {
                        if (n in legs.indices && legs[n].stepping) {
                            z4 = true
                            break
                        }
                    }
                }
                val f13 = if (z4) c.holdDisMax else c.holdDisMin
                if (s.distanceSq > f13 * f13) {
                    s.stepping = true
                    steppingCount++
                }
            }
            if (c.lockMovement) s.stepping = true
            if (!s.stepping) {
                s.groundedTime = 0f
                if (s.height > f11) {
                    s.height -= c.heightSpeed * f
                    if (s.height <= f11) s.height = f11
                }
            } else if (s.height > f12 || c.lockMovement) {
                val f16 = c.moveSpeed * f
                if (s.distanceSq <= f16 * f16) {
                    s.currentX = s.targetX
                    s.currentY = s.targetY
                    s.targetDirty = true
                    s.stepping = false
                } else {
                    val ang = Math.toDegrees(atan2((s.targetY - s.currentY).toDouble(), (s.targetX - s.currentX).toDouble())).toFloat()
                    val rad = Math.toRadians(ang.toDouble())
                    s.currentX += (cos(rad) * f16).toFloat()
                    s.currentY += (sin(rad) * f16).toFloat()
                    s.targetDirty = true
                }
                if (c.lockMovement && s.height > f11) {
                    s.height -= c.heightSpeed * f
                    if (s.height <= f11) s.height = f11
                }
                s.rotation += angleDeltaClamped(s.rotation, c.endDirOffset + f2, c.rotateSpeed * f)
                s.impactHandled = false
            } else if (s.groundedTime < c.moveWarmUp) {
                s.groundedTime += f
            } else {
                s.height += c.heightSpeed * f
            }
        }
    }

    private fun approach(v: Float, target: Float, step: Float): Float = when {
        v > target + step -> v - step
        v < target - step -> v + step
        else -> target
    }
}

/** Geometry/draw options for one preview frame. */
data class RenderOpts(
    val viewW: Float,
    val viewH: Float,
    val zoom: Float,
    val panX: Float,
    val panY: Float,
    val density: Float,
    val showShadow: Boolean = true,
    val showDecals: Boolean = true,
    val showFootprint: Boolean = true,
    val showCenterLines: Boolean = false,
    val showBindings: Boolean = false,
    val showMuzzle: Boolean = false,
    val selectedKey: String? = null,
)

/**
 * Draws the unit scene with RW 1.15 math and draw order:
 *   footprint grid → back image → under-all legs → normal legs (+foot shadows) → shadow
 *   → body → turrets → over-body legs; engineering overlays afterwards in screen space.
 * Bitmap filtering is disabled everywhere for crisp pixel art.
 */
object RwUnitRenderer {
    private val bmpPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
        isDither = false
    }
    private val decalPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
        isDither = false
    }
    private val shadowPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
        isDither = false
    }
    private val fillPaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = false
    }
    private val strokePaint = Paint().apply {
        style = Paint.Style.STROKE
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }
    private val dashedPaint = Paint().apply {
        style = Paint.Style.STROKE
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(9f, 7f), 0f)
    }
    private val fillPaint2 = Paint().apply { style = Paint.Style.FILL; isAntiAlias = true }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private val tagBgPaint = Paint().apply { style = Paint.Style.FILL }

    private fun drawTag(c: Canvas, text: String, left: Float, top: Float, color: Int, opts: RenderOpts, emphasis: Boolean) {
        val ts = (if (emphasis) 10f else 8.5f) * opts.density
        tagTextPaint.textSize = ts
        tagTextPaint.color = color
        val w = tagTextPaint.measureText(text)
        val padX = 2.4f * opts.density
        val padY = 1.1f * opts.density
        tagBgPaint.color = 0xD9161616.toInt()
        c.drawRect(left, top, left + w + padX * 2f, top + ts + padY * 2f, tagBgPaint)
        c.drawText(text, left + padX, top + padY + ts * 0.86f, tagTextPaint)
    }

    private fun rad(deg: Float): Double = Math.toRadians(deg.toDouble())
    private fun deg(rad: Double): Float = Math.toDegrees(rad).toFloat()

    fun mainTurretAngle(scene: UnitPreviewScene): Float =
        scene.turretAngles.getOrElse(scene.spec.mainTurretIndex) { scene.rotation }

    fun drawingAngle(scene: UnitPreviewScene, isShadow: Boolean): Float {
        val spec = scene.spec
        if (!spec.rotateWithDirection) return 0f
        val main = mainTurretAngle(scene)
        if (isShadow && spec.lockShadowRotationWithMainTurret) return main + 90f
        if (spec.lockBodyRotationWithMainTurret) return main + 90f
        return scene.rotation + 90f
    }

    /** CustomUnit.computeTurretPosition (recoil is zero when not firing). Returns x, y, z. */
    fun computeTurretPos(scene: UnitPreviewScene, index: Int, depth: Int = 0): FloatArray {
        val spec = scene.spec
        if (index !in spec.turrets.indices || depth > 8) return floatArrayOf(0f, 0f, 0f)
        val t = spec.turrets[index]
        var bx: Float
        var by: Float
        var bz: Float
        var rot: Float
        if (t.attachedToIndex < 0 || t.attachedToIndex == index) {
            bx = 0f; by = 0f; bz = 0f; rot = scene.rotation
        } else {
            val p = computeTurretPos(scene, t.attachedToIndex, depth + 1)
            bx = p[0]; by = p[1]; bz = p[2]
            rot = scene.turretAngles.getOrElse(t.attachedToIndex) { 0f }
        }
        if (t.offsetX != 0f || t.offsetY != 0f) {
            val r = rad(rot)
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            bx += c * t.offsetY - s * t.offsetX
            by += (c * t.offsetX + s * t.offsetY) * t.yAxisScaling
        }
        bz += t.height
        return floatArrayOf(bx, by, bz)
    }

    /** CustomUnit.getTurretMuzzle → screen-space world coords [x, y] (z already subtracted). */
    fun computeMuzzle(scene: UnitPreviewScene, index: Int): FloatArray {
        val spec = scene.spec
        if (index !in spec.turrets.indices) return floatArrayOf(0f, 0f)
        val t = spec.turrets[index]
        val base = computeTurretPos(scene, index)
        val adj = scene.muzzleOffset(index)
        val bx = t.barrelX + adj.x
        val by = t.barrelY + adj.y
        val ang = if (spec.isFixedFiring) scene.rotation else scene.turretAngles.getOrElse(index) { 0f }
        val r = rad(ang)
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        val mx = base[0] + c * by - s * bx
        val my = base[1] + s * by + c * bx
        val mz = base[2] + t.barrelHeight + scene.muzzleHeightOffset(index)
        return floatArrayOf(mx, my - mz - scene.z)
    }

    fun frameRect(
        data: RwUnitPreviewData,
        frame: Int,
        rotation: Float,
        mainTurretAngle: Float,
        direction: RwDirectionSpec?,
    ): RwIntRect {
        val spec = data.spec
        var animFrame = frame.coerceIn(0, spec.frameCount - 1)
        var col = animFrame
        var row = 0
        if (direction != null && direction.units != 0f) {
            var u = direction.units
            val f: Float
            if (u < 0f) {
                u = -u
                val base = if (direction.useMainTurret) mainTurretAngle else rotation
                f = -base
            } else {
                f = if (direction.useMainTurret) mainTurretAngle else rotation
            }
            val i4 = (((f - direction.starting) - 0.5f * u) / u).toInt()
            val i5 = max(1, (360f / u).toInt())
            var i6 = i4 % i5
            if (i6 < 0) i6 += i5
            col = if (direction.strideX > 0) direction.strideX * i6 + animFrame else animFrame
            row = if (direction.strideY > 0) i6 * direction.strideY else 0
        }
        if (col >= data.framesPerRow && data.framesPerRow > 0) {
            row += col / data.framesPerRow
            col %= data.framesPerRow
        }
        return RwIntRect(
            col * data.frameWidth,
            row * data.frameHeight,
            col * data.frameWidth + data.frameWidth,
            row * data.frameHeight + data.frameHeight,
        )
    }

    private fun srcRect(r: RwIntRect, bmpW: Int, bmpH: Int): Rect {
        val l = r.left.coerceIn(0, max(0, bmpW - 1))
        val t = r.top.coerceIn(0, max(0, bmpH - 1))
        val rr = r.right.coerceIn(l + 1, max(l + 1, bmpW))
        val b = r.bottom.coerceIn(t + 1, max(t + 1, bmpH))
        return Rect(l, t, rr, b)
    }

    /** Footprint cells in world coords (normalized so the unit origin matches the tile anchor + offset). */
    fun footprintCells(spec: RwUnitPreviewSpec, rect: RwIntRect): List<FloatArray> {
        if (rect.isEmpty) return emptyList()
        val tile = 20f
        val out = ArrayList<FloatArray>()
        val ox = spec.buildingToFootprintOffsetX
        val oy = spec.buildingToFootprintOffsetY
        for (i in rect.left..rect.right) {
            for (j in rect.top..rect.bottom) {
                val left = i * tile - ox
                val top = j * tile - oy
                out.add(floatArrayOf(left, top, left + tile, top + tile))
            }
        }
        return out
    }

    private fun drawFootprintGrid(c: Canvas, data: RwUnitPreviewData, opts: RenderOpts) {
        val spec = data.spec
        if (!opts.showFootprint || !data.hasFootprint) return
        val originX = opts.viewW * 0.5f + opts.panX
        val originY = opts.viewH * 0.5f + opts.panY
        val z = opts.zoom
        fun sx(wx: Float) = originX + wx * z
        fun sy(wy: Float) = originY + wy * z

        val primary = spec.displayFootprint ?: spec.footprint ?: spec.constructionFootprint
        val secondary = spec.constructionFootprint
        val showSecondary = secondary != null && !secondary.isEmpty &&
            (primary == null || secondary.differs(primary)) && spec.constructionFootprint != null
        if (showSecondary && secondary != null) {
            fillPaint.color = 0x1AFF8A30
            strokePaint.color = 0x88FF8A30.toInt()
            strokePaint.strokeWidth = 1f * opts.density
            strokePaint.pathEffect = DashPathEffect(floatArrayOf(5f * opts.density, 4f * opts.density), 0f)
            for (cell in footprintCells(spec, secondary)) {
                val l = sx(cell[0]); val t = sy(cell[1]); val r = sx(cell[2]); val b = sy(cell[3])
                c.drawRect(l, t, r, b, fillPaint)
                c.drawRect(l, t, r, b, strokePaint)
            }
            strokePaint.pathEffect = null
        }
        if (primary != null && !primary.isEmpty) {
            fillPaint.color = 0x2642C8C8
            strokePaint.color = 0xCC42C8C8.toInt()
            strokePaint.strokeWidth = 1f * opts.density
            for (cell in footprintCells(spec, primary)) {
                val l = sx(cell[0]); val t = sy(cell[1]); val r = sx(cell[2]); val b = sy(cell[3])
                c.drawRect(l, t, r, b, fillPaint)
                c.drawRect(l, t, r, b, strokePaint)
            }
        }
    }

    // ------------------------------------------------------------ decals (DecalModule)

    /** Resolved placement of one decal (source renderDecals: base → abs/relative offsets → hOffset). */
    data class DecalPlacement(
        val x: Float,
        val y: Float,
        /** World y before baseZ/hOffset (image_shadow is drawn here, without z/hOffset). */
        val rawY: Float,
        val drawRot: Float,
        val scale: Float,
        val params: RwDecalParams,
        val anchorX: Float,
        val anchorY: Float,
        val baseLabel: String,
    )

    fun decalPlacement(scene: UnitPreviewScene, index: Int): DecalPlacement? {
        val data = scene.data
        val spec = scene.spec
        val asset = data.decals.getOrNull(index) ?: return null
        val d = asset.spec
        val p = scene.decalParams(index)
        var baseX = 0f
        var baseY = 0f
        var baseZ = scene.z
        var baseRot = scene.rotation
        var drawBase = scene.rotation + 90f
        var anchorX = 0f
        var anchorY = -scene.z
        var baseLabel = "本体"
        if (d.baseFromTurretIndex in spec.turrets.indices) {
            val ti = d.baseFromTurretIndex
            val tb = computeTurretPos(scene, ti)
            val tadj = scene.offset(UnitPreviewKeys.turret(ti))
            baseX = tb[0] + tadj.x
            baseY = tb[1] + tadj.y
            baseZ = scene.z + tb[2]
            val ang = scene.turretAngles.getOrElse(ti) { 0f }
            baseRot = ang
            drawBase = ang + 90f
            anchorX = baseX
            anchorY = baseY - baseZ
            baseLabel = "炮塔 ${spec.turrets[ti].name}"
        } else if (d.baseFromLegEndIndex in spec.legs.indices) {
            val li = d.baseFromLegEndIndex
            val st = scene.legs[li]
            val ls = spec.legs[li]
            val ladj = scene.offset(UnitPreviewKeys.leg(li))
            baseX = st.currentX + ladj.x
            baseY = st.currentY + ladj.y
            baseZ = scene.z + st.height
            val r = st.rotation + st.legDirection + ls.drawDirOffset
            baseRot = r
            drawBase = 90f + r
            anchorX = baseX
            anchorY = baseY - baseZ
            baseLabel = if (ls.isLeg) "腿 ${ls.name}" else "臂 ${ls.name}"
        }
        if (d.alwaysStartDirAtZero) drawBase = 0f
        if (d.alwaysStartHeightAtZero) baseZ = 0f
        val pivotRot = baseRot + p.pivot
        val rr = rad(pivotRot)
        val cs = cos(rr).toFloat()
        val sn = sin(rr).toFloat()
        var x = baseX + p.xAbs
        var rawY = baseY + p.yAbs
        // Source: number += cos(f8)*yRel - sin(f8)*xRel; number2 += sin(f8)*yRel + cos(f8)*xRel.
        x += cs * p.yRel - sn * p.xRel
        rawY += sn * p.yRel + cs * p.xRel
        val y = rawY - baseZ - p.h
        return DecalPlacement(x, y, rawY, drawBase + p.dir, p.scale, p, anchorX, anchorY, baseLabel)
    }

    private fun decalFrameSize(d: RwDecalSpec, bmp: Bitmap): Pair<Int, Int> {
        val fw = when {
            d.frameWidthCfg > 0 -> d.frameWidthCfg
            d.totalFrames > 0 -> max(1, bmp.width / d.totalFrames)
            else -> bmp.width
        }
        val fh = if (d.frameHeightCfg > 0) d.frameHeightCfg else bmp.height
        return fw.coerceAtLeast(1) to fh.coerceAtLeast(1)
    }

    private fun drawDecalBitmap(
        c: Canvas,
        bmp: Bitmap,
        d: RwDecalSpec,
        pl: DecalPlacement,
        frameNum: Int,
        cx: Float,
        cy: Float,
    ) {
        c.save()
        c.translate(cx, cy)
        if (pl.drawRot != 0f) c.rotate(pl.drawRot)
        if (pl.scale != 1f) c.scale(pl.scale, pl.scale)
        if (d.hasFrameConfig) {
            val (fw, fh) = decalFrameSize(d, bmp)
            val cols = max(1, bmp.width / fw)
            val rows = max(1, bmp.height / fh)
            var left = 0
            var top = 0
            if (frameNum > 0) {
                if (!d.frameVerticalOrdering) {
                    val col = frameNum % cols
                    val row = frameNum / cols
                    left = col * fw
                    top = row * fh
                } else {
                    val col = frameNum / rows
                    val row = frameNum % rows
                    left = col * fw
                    top = row * fh
                }
            }
            if (left < 0 || top < 0 || left + fw > bmp.width || top + fh > bmp.height) {
                left = 0; top = 0
            }
            c.drawBitmap(
                bmp,
                Rect(left, top, left + fw, top + fh),
                RectF(-fw * 0.5f, -fh * 0.5f, fw * 0.5f, fh * 0.5f),
                decalPaint,
            )
        } else {
            val hw = bmp.width * 0.5f
            val hh = bmp.height * 0.5f
            c.drawBitmap(bmp, null, RectF(-hw, -hh, hw, hh), decalPaint)
        }
        c.restore()
    }

    private fun drawDecalPass(c: Canvas, scene: UnitPreviewScene, layer: RwDecalLayer, opts: RenderOpts) {
        val data = scene.data
        if (data.decals.isEmpty()) return
        val entries = ArrayList<Pair<Int, Float>>()
        for (i in data.decals.indices) {
            val asset = data.decals[i]
            val d = asset.spec
            if (d.staticHidden) continue
            val include = if (layer == RwDecalLayer.SHADOW) {
                d.layer == RwDecalLayer.SHADOW || (d.layer != RwDecalLayer.SHADOW && asset.shadow != null)
            } else {
                d.layer == layer
            }
            if (!include) continue
            entries.add(i to scene.decalParams(i).order)
        }
        if (entries.isEmpty()) return
        entries.sortBy { it.second }
        val animateFrame = scene.animationFrame
        for ((i, _) in entries) {
            val asset = data.decals[i]
            val d = asset.spec
            val pl = decalPlacement(scene, i) ?: continue
            val shadowPass = layer == RwDecalLayer.SHADOW
            if (shadowPass && d.layer != RwDecalLayer.SHADOW && asset.shadow != null) {
                // image_shadow: ground shadow at shadowOffset, no z/hOffset and no imageScale (source renderDecals).
                val sh = asset.shadow
                decalPaint.alpha = 255
                decalPaint.colorFilter = null
                c.save()
                c.translate(pl.x + d.shadowOffsetX, pl.rawY + d.shadowOffsetY)
                if (pl.drawRot != 0f) c.rotate(pl.drawRot)
                c.drawBitmap(
                    sh,
                    null,
                    RectF(-sh.width * 0.5f, -sh.height * 0.5f, sh.width * 0.5f, sh.height * 0.5f),
                    decalPaint,
                )
                c.restore()
                continue
            }
            val alpha = (d.alpha.coerceIn(0f, 1f) * 255f).toInt()
            if (alpha <= 0) continue
            decalPaint.alpha = alpha
            decalPaint.colorFilter = if (d.color != -1) {
                android.graphics.LightingColorFilter(d.color or 0xFF000000.toInt(), 0)
            } else null
            val frameBase = d.frameValue.toInt() + animateFrame * d.addBodyFrameMultipliedBy
            val bmp = asset.image
            if (bmp != null) {
                drawDecalBitmap(c, bmp, d, pl, frameBase, pl.x, pl.y)
            }
            if (asset.stack.isNotEmpty()) {
                val n = asset.stack.size
                val start = d.stackIndexStart.coerceIn(0, n)
                val end = if (d.stackIndexCount >= 0) (start + d.stackIndexCount).coerceIn(0, n) else n
                for (k in start until end) {
                    val idx = if (d.stackDrawInReverseOrder) (n - 1) - k else k
                    val sb = asset.stack.getOrNull(idx) ?: continue
                    val f14 = idx * d.stackHOffset
                    drawDecalBitmap(c, sb, d, pl, idx * d.stackFrameOffset + frameBase, pl.x, pl.y - f14)
                }
            }
            decalPaint.colorFilter = null
        }
        decalPaint.colorFilter = null
        decalPaint.alpha = 255
    }

    private fun drawRotatedCentered(
        c: Canvas,
        bmp: Bitmap,
        src: Rect?,
        cx: Float,
        cy: Float,
        rotation: Float,
        dstW: Float,
        dstH: Float,
        paint: Paint,
    ) {
        c.save()
        c.translate(cx, cy)
        if (rotation != 0f) c.rotate(rotation)
        c.drawBitmap(
            bmp,
            src ?: Rect(0, 0, bmp.width, bmp.height),
            RectF(-dstW * 0.5f, -dstH * 0.5f, dstW * 0.5f, dstH * 0.5f),
            paint,
        )
        c.restore()
    }

    fun draw(c: Canvas, scene: UnitPreviewScene, opts: RenderOpts) {
        val data = scene.data
        val spec = scene.spec
        val originX = opts.viewW * 0.5f + opts.panX
        val originY = opts.viewH * 0.5f + opts.panY
        val zoom = opts.zoom.coerceAtLeast(0.0001f)

        drawFootprintGrid(c, data, opts)

        c.save()
        c.translate(originX, originY)
        c.scale(zoom, zoom)

        val bodyScale = scene.animationScale * data.bodyImageScale

        // ---- drawExtra pass: back image (before unit layers)
        val back = data.back
        if (back != null) {
            val adj = scene.offset(UnitPreviewKeys.BACK)
            val cx = adj.x
            val cy = -scene.z + adj.y
            val full = spec.backAlwaysFull
            val src = if (full) Rect(0, 0, back.width, back.height)
            else Rect(0, 0, min(data.frameWidth, back.width).coerceAtLeast(1), min(data.frameHeight, back.height).coerceAtLeast(1))
            val dstW = if (full) back.width.toFloat() else data.frameWidth.toFloat()
            val dstH = if (full) back.height.toFloat() else data.frameHeight.toFloat()
            c.save()
            c.translate(cx, cy)
            if (bodyScale != 1f) c.scale(bodyScale, bodyScale)
            bmpPaint.alpha = 255
            c.drawBitmap(back, src, RectF(-dstW * 0.5f, -dstH * 0.5f, dstW * 0.5f, dstH * 0.5f), bmpPaint)
            c.restore()
        }

        // ---- legs under all units (drawExtra pass)
        drawLegPass(c, scene, overBody = false, underAll = true, bodyScale = bodyScale)

        // ---- normal legs (before shadow/body)
        drawLegPass(c, scene, overBody = false, underAll = false, bodyScale = bodyScale)

        // ---- shadow
        val shadow = data.shadow
        if (opts.showShadow && shadow != null && scene.z >= -1f) {
            val adj = scene.offset(UnitPreviewKeys.SHADOW)
            val cx = spec.shadowOffsetX + adj.x
            val cy = spec.shadowOffsetY + adj.y
            val rot = drawingAngle(scene, true)
            c.save()
            c.translate(cx, cy)
            if (rot != 0f) c.rotate(rot)
            if (bodyScale != 1f) c.scale(bodyScale, bodyScale)
            shadowPaint.alpha = 255
            if (spec.shadowAnimated) {
                val fr = frameRect(
                    data, scene.animationFrame, scene.rotation,
                    mainTurretAngle(scene), scene.activeDirection,
                )
                c.drawBitmap(
                    shadow,
                    srcRect(fr, shadow.width, shadow.height),
                    RectF(-data.frameWidth * 0.5f, -data.frameHeight * 0.5f, data.frameWidth * 0.5f, data.frameHeight * 0.5f),
                    shadowPaint,
                )
            } else {
                c.drawBitmap(
                    shadow,
                    Rect(0, 0, shadow.width, shadow.height),
                    RectF(-shadow.width * 0.5f, -shadow.height * 0.5f, shadow.width * 0.5f, shadow.height * 0.5f),
                    shadowPaint,
                )
            }
            c.restore()
        }

        // ---- decal shadow + beforeBody layers (DecalModule.onDrawBeforeBody)
        if (opts.showDecals) {
            if (opts.showShadow) drawDecalPass(c, scene, RwDecalLayer.SHADOW, opts)
            drawDecalPass(c, scene, RwDecalLayer.BEFORE_BODY, opts)
        }

        // ---- body
        val main = data.main
        if (main != null) {
            val adj = scene.offset(UnitPreviewKeys.BODY)
            val cx = spec.imageOffsetX + adj.x
            val cy = spec.imageOffsetY - spec.imageOffsetH - scene.bodyHAdjust - scene.z + adj.y
            val rot = drawingAngle(scene, false)
            val fr = frameRect(
                data, scene.animationFrame, scene.rotation,
                mainTurretAngle(scene), scene.activeDirection,
            )
            c.save()
            c.translate(cx, cy)
            if (rot != 0f) c.rotate(rot)
            if (bodyScale != 1f) c.scale(bodyScale, bodyScale)
            bmpPaint.alpha = 255
            c.drawBitmap(
                main,
                srcRect(fr, main.width, main.height),
                RectF(-data.frameWidth * 0.5f, -data.frameHeight * 0.5f, data.frameWidth * 0.5f, data.frameHeight * 0.5f),
                bmpPaint,
            )
            c.restore()
        }

        // ---- decal afterBody layer (DecalModule.onDrawAfterBody)
        if (opts.showDecals) drawDecalPass(c, scene, RwDecalLayer.AFTER_BODY, opts)

        // ---- turrets (MapRenderUtils.drawTurretImages)
        for (i in data.turrets.indices) {
            val asset = data.turrets[i]
            val t = asset.spec
            if (t.invisible) continue
            val bmp = asset.bitmap ?: continue
            val adj = scene.offset(UnitPreviewKeys.turret(i))
            val base = computeTurretPos(scene, i)
            val cx = base[0] + adj.x
            val cy = base[1] - scene.z - base[2] + adj.y
            val ang = scene.turretAngles.getOrElse(i) { 0f } + 90f
            val ts = data.turretImageScale
            val tdraw = scene.turretDrawOffset(i)
            val offX = t.imageDrawOffsetX + tdraw.x
            val offY = t.imageDrawOffsetY + tdraw.y
            c.save()
            c.translate(cx, cy)
            if (ang != 0f) c.rotate(ang)
            if (ts != 1f) c.scale(ts, ts)
            bmpPaint.alpha = 255
            val hw = bmp.width * 0.5f
            val hh = bmp.height * 0.5f
            c.drawBitmap(
                bmp,
                Rect(0, 0, bmp.width, bmp.height),
                RectF(-hw - offX, -hh - offY, hw - offX, hh - offY),
                bmpPaint,
            )
            c.restore()
        }

        // ---- legs over body
        drawLegPass(c, scene, overBody = true, underAll = false, bodyScale = bodyScale)

        // ---- decal onTop + beforeUI layers (DecalModule.onDrawTop / onDrawBeforeUi)
        if (opts.showDecals) {
            drawDecalPass(c, scene, RwDecalLayer.ON_TOP, opts)
            drawDecalPass(c, scene, RwDecalLayer.BEFORE_UI, opts)
        }

        c.restore()

        if (opts.showBindings) drawBindings(c, scene, opts)
        if (opts.showCenterLines) drawCenterLines(c, scene, opts)
        if (opts.showMuzzle) drawMuzzles(c, scene, opts)
        if (opts.selectedKey != null) drawSelection(c, scene, opts, opts.selectedKey)
    }

    private fun drawLegPass(c: Canvas, scene: UnitPreviewScene, overBody: Boolean, underAll: Boolean, bodyScale: Float) {
        val data = scene.data
        val spec = scene.spec
        val unitAngle = if (spec.lockLegRotationWithMainTurret) mainTurretAngle(scene) else scene.rotation
        for (i in data.legs.indices) {
            val asset = data.legs[i]
            val ls = asset.spec
            val st = scene.legs[i]
            if (ls.hidden) continue
            val under = ls.drawUnderAllUnits
            val over = ls.drawOverBody
            if (underAll) {
                if (!under) continue
            } else {
                if (under) continue
                if (overBody && !over) continue
            }
            val allowShadow = !overBody && !over
            val allowBody = if (underAll) !over else over == overBody
            val hasFootShadow = asset.footShadow != null && (st.height + scene.z > 0f)
            if (!allowBody && !(allowShadow && hasFootShadow)) continue

            val adj = scene.offset(UnitPreviewKeys.leg(i))
            val curX = st.currentX + adj.x
            val curY = st.currentY + adj.y
            val pivotX = curX
            val pivotY = curY - st.height - scene.z
            val alpha = ((ls.alpha * st.legAlpha).coerceIn(0f, 1f) * 255f).toInt()
            if (alpha <= 0) continue
            bmpPaint.alpha = alpha

            c.save()
            // Source: gameGraphics.scale(imageScale, imageScale, f3, f4) around the air foot point.
            if (bodyScale != 1f) {
                c.translate(pivotX, pivotY)
                c.scale(bodyScale, bodyScale)
                c.translate(-pivotX, -pivotY)
            }
            if (allowShadow && asset.footShadow != null && (st.height + scene.z > 0f)) {
                val rot = 90f + ls.drawDirOffset + st.rotation + st.legDirection
                val fs = asset.footShadow
                drawRotatedCentered(c, fs, null, curX, curY, rot, fs.width.toFloat(), fs.height.toFloat(), bmpPaint)
            }
            if (allowBody) {
                val footRot = 90f + ls.drawDirOffset + st.rotation + st.legDirection
                val foot = asset.foot
                val leg = asset.leg
                fun drawFoot() {
                    if (foot != null) {
                        drawRotatedCentered(c, foot, null, pivotX, pivotY, footRot, foot.width.toFloat(), foot.height.toFloat(), bmpPaint)
                    }
                }
                fun drawLeg() {
                    if (leg != null) {
                        val r = rad(unitAngle)
                        val cs = cos(r).toFloat()
                        val sn = sin(r).toFloat()
                        val attX = ls.attachY * cs - ls.attachX * sn
                        val attY = cs * ls.attachX + sn * ls.attachY
                        val dx = attX - curX
                        val dy = attY - curY
                        val distSq = dx * dx + dy * dy
                        val halfH = leg.height * 0.5f
                        val seg = if (distSq < (halfH - 2f) * (halfH - 2f)) {
                            sqrt(distSq).toInt().toFloat()
                        } else halfH
                        val s = seg.coerceIn(0f, halfH)
                        if (s > 0.01f) {
                            val ang = deg(atan2(dy.toDouble(), dx.toDouble()))
                            val top = (halfH - s).roundToInt().coerceIn(0, leg.height)
                            val bottom = (halfH + s).roundToInt().coerceIn(0, leg.height)
                            if (bottom > top) {
                                val src = Rect(0, top, leg.width, bottom)
                                val hw = leg.width * 0.5f
                                c.save()
                                c.translate(pivotX, pivotY)
                                c.rotate(ang + 90f)
                                c.drawBitmap(leg, src, RectF(-hw, -s, hw, s), bmpPaint)
                                c.restore()
                            }
                        }
                    }
                }
                if (ls.drawFootOnTop) {
                    drawLeg()
                    drawFoot()
                } else {
                    drawFoot()
                    drawLeg()
                }
            }
            c.restore()
            bmpPaint.alpha = 255
        }
    }

    // ------------------------------------------------------------ overlays

    private fun sx(opts: RenderOpts, wx: Float) = opts.viewW * 0.5f + opts.panX + wx * opts.zoom
    private fun sy(opts: RenderOpts, wy: Float) = opts.viewH * 0.5f + opts.panY + wy * opts.zoom
    private fun px(opts: RenderOpts, dp: Float) = dp * opts.density

    private fun drawCenterLines(c: Canvas, scene: UnitPreviewScene, opts: RenderOpts) {
        val ox = sx(opts, 0f)
        val oy = sy(opts, 0f)
        dashedPaint.color = 0xAA42C8C8.toInt()
        dashedPaint.strokeWidth = max(1f, 1.1f * opts.density)
        dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 6f), px(opts, 5f)), 0f)
        c.drawLine(ox, 0f, ox, opts.viewH, dashedPaint)
        c.drawLine(0f, oy, opts.viewW, oy, dashedPaint)
        dashedPaint.pathEffect = null
        strokePaint.color = 0xFF42C8C8.toInt()
        strokePaint.strokeWidth = 1.4f * opts.density
        c.drawCircle(ox, oy, px(opts, 6f), strokePaint)
        c.drawLine(ox - px(opts, 11f), oy, ox + px(opts, 11f), oy, strokePaint)
        c.drawLine(ox, oy - px(opts, 11f), ox, oy + px(opts, 11f), strokePaint)
    }

    private fun legAttachWorld(scene: UnitPreviewScene, ls: RwLegSpec): FloatArray {
        val spec = scene.spec
        val f = if (spec.lockLegRotationWithMainTurret) mainTurretAngle(scene) else scene.rotation
        val r = rad(f)
        val cs = cos(r).toFloat()
        val sn = sin(r).toFloat()
        return floatArrayOf(ls.attachY * cs - ls.attachX * sn, cs * ls.attachX + sn * ls.attachY)
    }

    private fun drawBindings(c: Canvas, scene: UnitPreviewScene, opts: RenderOpts) {
        val data = scene.data
        val spec = scene.spec
        val ox = sx(opts, 0f)
        val oy = sy(opts, 0f)
        val lw = max(1.2f, 1.2f * opts.density)
        // unit origin → turret mounts, parent → child, turret → muzzle
        for (i in data.turrets.indices) {
            val t = data.turrets[i].spec
            val base = computeTurretPos(scene, i)
            val adj = scene.offset(UnitPreviewKeys.turret(i))
            val bx = sx(opts, base[0] + adj.x)
            val by = sy(opts, base[1] - scene.z - base[2] + adj.y)
            val px0: Float
            val py0: Float
            if (t.attachedToIndex in data.turrets.indices) {
                val pb = computeTurretPos(scene, t.attachedToIndex)
                val padj = scene.offset(UnitPreviewKeys.turret(t.attachedToIndex))
                px0 = sx(opts, pb[0] + padj.x)
                py0 = sy(opts, pb[1] - scene.z - pb[2] + padj.y)
            } else {
                px0 = ox
                py0 = oy
            }
            strokePaint.color = 0xCCFFB26B.toInt()
            strokePaint.strokeWidth = lw
            strokePaint.pathEffect = null
            c.drawLine(px0, py0, bx, by, strokePaint)
            fillPaint2.color = 0xFFFFB26B.toInt()
            c.drawCircle(bx, by, px(opts, 3f), fillPaint2)
            val m = computeMuzzle(scene, i)
            val mx = sx(opts, m[0])
            val my = sy(opts, m[1])
            dashedPaint.color = 0xCCFF7B7B.toInt()
            dashedPaint.strokeWidth = lw
            dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 5f), px(opts, 4f)), 0f)
            c.drawLine(bx, by, mx, my, dashedPaint)
            dashedPaint.pathEffect = null
        }
        // leg node bindings (attach / rest / target / foot / neighbour links; LegModule semantics)
        if (data.legs.isNotEmpty()) {
            val unitAngle = if (spec.lockLegRotationWithMainTurret) mainTurretAngle(scene) else scene.rotation
            val ur = rad(unitAngle)
            val ucos = cos(ur).toFloat()
            val usin = sin(ur).toFloat()
            fun bodyPoint(lx: Float, ly: Float): FloatArray =
                floatArrayOf(ucos * ly - usin * lx, ucos * lx + usin * ly)
            // neighbour bindings between rest nodes (LegArmConfig.neighbourIndices)
            for (i in data.legs.indices) {
                val ls = data.legs[i].spec
                if (ls.hidden) continue
                val adjI = scene.offset(UnitPreviewKeys.leg(i))
                val restI = bodyPoint(ls.positionX, ls.positionY)
                for (j in ls.neighbourIndices) {
                    if (j <= i || j !in data.legs.indices) continue
                    val other = data.legs[j].spec
                    if (other.hidden) continue
                    val adjJ = scene.offset(UnitPreviewKeys.leg(j))
                    val restJ = bodyPoint(other.positionX, other.positionY)
                    val hi = opts.selectedKey == UnitPreviewKeys.leg(i) || opts.selectedKey == UnitPreviewKeys.leg(j)
                    val nx1 = sx(opts, restI[0] + adjI.x)
                    val ny1 = sy(opts, restI[1] + adjI.y - scene.z)
                    val nx2 = sx(opts, restJ[0] + adjJ.x)
                    val ny2 = sy(opts, restJ[1] + adjJ.y - scene.z)
                    dashedPaint.color = if (hi) 0xFFD0A8F2.toInt() else 0x99A888F2.toInt()
                    dashedPaint.strokeWidth = (if (hi) 1.8f else 1.05f) * opts.density
                    dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 4f), px(opts, 3f)), 0f)
                    c.drawLine(nx1, ny1, nx2, ny2, dashedPaint)
                    if (hi) {
                        drawTag(c, "邻 L${j + 1}", (nx1 + nx2) * 0.5f + px(opts, 3f), (ny1 + ny2) * 0.5f - px(opts, 12f), 0xFFD0A8F2.toInt(), opts, false)
                    }
                }
            }
            dashedPaint.pathEffect = null
            val ox0 = sx(opts, 0f)
            val oy0 = sy(opts, 0f)
            for (i in data.legs.indices) {
                val ls = data.legs[i].spec
                if (ls.hidden) continue
                val st = scene.legs[i]
                val key = UnitPreviewKeys.leg(i)
                val sel = opts.selectedKey == key
                val adj = scene.offset(key)
                val rest = bodyPoint(ls.positionX, ls.positionY)
                val attach = bodyPoint(ls.attachX, ls.attachY)
                val restX = sx(opts, rest[0] + adj.x)
                val restY = sy(opts, rest[1] + adj.y - scene.z)
                val ax = sx(opts, attach[0])
                val ay = sy(opts, attach[1])
                val fx = sx(opts, st.currentX + adj.x)
                val fy = sy(opts, st.currentY + adj.y - st.height - scene.z)
                val f11 = ls.targetHeight - (if (!ls.targetHeightRelative) scene.z else 0f)
                val tx = sx(opts, st.targetX + adj.x)
                val ty = sy(opts, st.targetY + adj.y - f11 - scene.z)
                val elw = (if (sel) 2.1f else 1.15f) * opts.density
                val mainCol = if (sel) 0xFFFFE066.toInt() else 0xCC8EE5E5.toInt()
                // origin → attach node (dotted, low alpha)
                dashedPaint.color = if (sel) 0xCC8EE5E5.toInt() else 0x558EE5E5.toInt()
                dashedPaint.strokeWidth = max(1f, 1.0f * opts.density)
                dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 3f), px(opts, 3f)), 0f)
                c.drawLine(ox0, oy0, ax, ay, dashedPaint)
                dashedPaint.pathEffect = null
                // attach → foot binding (leg image stretch endpoints in LegModule.drawLegs)
                strokePaint.color = mainCol
                strokePaint.strokeWidth = elw
                strokePaint.pathEffect = null
                c.drawLine(ax, ay, fx, fy, strokePaint)
                // foot → target step vector
                if (hypot(tx - fx, ty - fy) > px(opts, 2.5f)) {
                    dashedPaint.color = if (st.stepping) 0xCCFF8A30.toInt() else 0x778EE5E5.toInt()
                    dashedPaint.strokeWidth = max(1f, 1.05f * opts.density)
                    dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 4f), px(opts, 3f)), 0f)
                    c.drawLine(fx, fy, tx, ty, dashedPaint)
                    dashedPaint.pathEffect = null
                }
                // rest position node (rotated diamond)
                fillPaint2.color = if (sel) 0xFFFFE066.toInt() else 0xCC42C8C8.toInt()
                val rr = px(opts, if (sel) 3.4f else 2.5f)
                c.save()
                c.translate(restX, restY)
                c.rotate(45f)
                c.drawRect(-rr, -rr, rr, rr, fillPaint2)
                c.restore()
                // attach node
                fillPaint2.color = mainCol
                c.drawCircle(ax, ay, px(opts, if (sel) 4.0f else 2.8f), fillPaint2)
                strokePaint.color = 0xFF101214.toInt()
                strokePaint.strokeWidth = max(1f, 1.1f * opts.density)
                c.drawCircle(ax, ay, px(opts, if (sel) 5.7f else 4.1f), strokePaint)
                // foot node (ring + cross)
                strokePaint.color = mainCol
                strokePaint.strokeWidth = elw
                c.drawCircle(fx, fy, px(opts, if (sel) 4.6f else 3.1f), strokePaint)
                c.drawLine(fx - px(opts, 6f), fy, fx + px(opts, 6f), fy, strokePaint)
                c.drawLine(fx, fy - px(opts, 6f), fx, fy + px(opts, 6f), strokePaint)
                // target node
                strokePaint.color = if (st.stepping) 0xFFFF8A30.toInt() else 0xAA8EE5E5.toInt()
                strokePaint.strokeWidth = max(1f, 1.2f * opts.density)
                c.drawCircle(tx, ty, px(opts, if (sel) 3.3f else 2.2f), strokePaint)
                // node labels
                if (sel) {
                    val tagA = if (ls.isLeg) "附着 A${i + 1}" else "附着 B${i + 1}"
                    drawTag(c, tagA, ax + px(opts, 6f), ay - px(opts, 16f), 0xFFFFE066.toInt(), opts, true)
                    val restTag = "静息 R${i + 1}"
                    tagTextPaint.textSize = 8.5f * opts.density
                    val restTw = tagTextPaint.measureText(restTag) + 4.8f * opts.density
                    drawTag(c, restTag, restX - restTw - px(opts, 4f), restY - px(opts, 5f), 0xFF8EE5E5.toInt(), opts, false)
                    drawTag(c, "目标 T${i + 1}", tx + px(opts, 5f), ty - px(opts, 15f), if (st.stepping) 0xFFFF8A30.toInt() else 0xFF8EE5E5.toInt(), opts, false)
                    drawTag(c, "足 F${i + 1}", fx + px(opts, 6f), fy + px(opts, 3f), 0xFFFFE066.toInt(), opts, false)
                    if (ls.neighbourIndices.isNotEmpty()) {
                        val names = ls.neighbourIndices.joinToString(",") { "L${it + 1}" }
                        drawTag(c, "邻居 $names", ax + px(opts, 6f), ay + px(opts, 6f), 0xFFD0A8F2.toInt(), opts, false)
                    }
                } else {
                    // 多个腿附着点重合时错开标签，避免只看到最后一个
                    val lx = if (i % 2 == 0) ax + px(opts, 5f) else ax - px(opts, 27f)
                    val ly = ay + px(opts, -14f + (i / 2) * 12f)
                    drawTag(c, if (ls.isLeg) "L${i + 1}" else "B${i + 1}", lx, ly, 0xFF8EE5E5.toInt(), opts, false)
                }
            }
        }
        // decal bindings (base anchor → decal position, layer/order in the tag)
        if (data.decals.isNotEmpty()) {
            for (i in data.decals.indices) {
                val d = data.decals[i].spec
                if (d.staticHidden) continue
                val pl = decalPlacement(scene, i) ?: continue
                val key = UnitPreviewKeys.decal(i)
                val sel = opts.selectedKey == key
                val dx = sx(opts, pl.x)
                val dy = sy(opts, pl.y)
                val ax = sx(opts, pl.anchorX)
                val ay = sy(opts, pl.anchorY)
                val col = if (sel) 0xFFFFE066.toInt() else 0xBBA888F2.toInt()
                if (sel || d.baseFromTurretIndex >= 0 || d.baseFromLegEndIndex >= 0) {
                    dashedPaint.color = col
                    dashedPaint.strokeWidth = (if (sel) 1.8f else 1.05f) * opts.density
                    dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 4f), px(opts, 3f)), 0f)
                    c.drawLine(ax, ay, dx, dy, dashedPaint)
                    dashedPaint.pathEffect = null
                    fillPaint2.color = col
                    c.drawCircle(ax, ay, px(opts, if (sel) 3.2f else 2.2f), fillPaint2)
                }
                val label = when {
                    sel -> "贴花 ${d.name} · ${d.layer.iniName}" +
                        if (d.baseFromTurretIndex >= 0 || d.baseFromLegEndIndex >= 0) " · ${pl.baseLabel}" else ""
                    d.baseFromTurretIndex >= 0 || d.baseFromLegEndIndex >= 0 -> "D${i + 1}→${pl.baseLabel}"
                    else -> "D${i + 1}"
                }
                drawTag(c, label, dx + px(opts, 5f), dy - px(opts, 14f), col, opts, sel)
            }
        }
    }

    // ------------------------------------------------------ isolated turret window

    /** Turret muzzle position relative to the turret mount (world orientation, height excluded). */
    fun isolatedTurretMuzzle(scene: UnitPreviewScene, index: Int): FloatArray {
        val spec = scene.spec
        val t = spec.turrets.getOrNull(index) ?: return floatArrayOf(0f, 0f)
        val adj = scene.muzzleOffset(index)
        val bx = t.barrelX + adj.x
        val by = t.barrelY + adj.y
        val ang = isolatedTurretAngle(scene, index)
        val r = rad(ang)
        val cs = cos(r).toFloat()
        val sn = sin(r).toFloat()
        return floatArrayOf(cs * by - sn * bx, sn * by + cs * bx)
    }

    fun isolatedTurretAngle(scene: UnitPreviewScene, index: Int): Float {
        val spec = scene.spec
        return if (spec.isFixedFiring) scene.rotation else scene.turretAngles.getOrElse(index) { 0f }
    }

    /** Draw one turret isolated in its own window (mount at origin) with barrel / fire point overlays. */
    fun drawIsolatedTurret(
        c: Canvas,
        data: RwUnitPreviewData,
        scene: UnitPreviewScene,
        index: Int,
        viewW: Float,
        viewH: Float,
        zoom: Float,
        panX: Float,
        panY: Float,
        density: Float,
    ) {
        val spec = data.spec
        val t = spec.turrets.getOrNull(index) ?: return
        val bmp = data.turrets.getOrNull(index)?.bitmap
        val originX = viewW * 0.5f + panX
        val originY = viewH * 0.5f + panY
        val z = zoom.coerceAtLeast(0.0001f)
        val ang = isolatedTurretAngle(scene, index)
        if (bmp != null) {
            val ts = data.turretImageScale
            c.save()
            c.translate(originX, originY)
            c.scale(z, z)
            c.rotate(ang + 90f)
            if (ts != 1f) c.scale(ts, ts)
            bmpPaint.alpha = if (t.invisible) 110 else 255
            val hw = bmp.width * 0.5f
            val hh = bmp.height * 0.5f
            val offX = t.imageDrawOffsetX
            val offY = t.imageDrawOffsetY
            c.drawBitmap(
                bmp,
                Rect(0, 0, bmp.width, bmp.height),
                RectF(-hw - offX, -hh - offY, hw - offX, hh - offY),
                bmpPaint,
            )
            bmpPaint.alpha = 255
            c.restore()
        }
        val m = isolatedTurretMuzzle(scene, index)
        val ox = originX
        val oy = originY
        val mx = ox + m[0] * z
        val my = oy + m[1] * z
        val dist = hypot(m[0], m[1]) * z
        if (dist > 4f) {
            dashedPaint.color = 0x66FF7B7B.toInt()
            dashedPaint.strokeWidth = max(1f, 1.2f * density)
            dashedPaint.pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
            c.drawCircle(ox, oy, dist, dashedPaint)
            dashedPaint.pathEffect = null
        }
        strokePaint.color = 0xCCFF7B7B.toInt()
        strokePaint.strokeWidth = 2.2f * density
        strokePaint.pathEffect = null
        c.drawLine(ox, oy, mx, my, strokePaint)
        strokePaint.color = 0xFF42C8C8.toInt()
        strokePaint.strokeWidth = 1.6f * density
        c.drawCircle(ox, oy, 5.5f * density, strokePaint)
        c.drawLine(ox - 9f * density, oy, ox + 9f * density, oy, strokePaint)
        c.drawLine(ox, oy - 9f * density, ox, oy + 9f * density, strokePaint)
        val mr = 9f * density
        strokePaint.color = 0xFFFFE066.toInt()
        strokePaint.strokeWidth = 2.2f * density
        c.drawCircle(mx, my, mr, strokePaint)
        c.drawLine(mx - mr * 1.5f, my, mx + mr * 1.5f, my, strokePaint)
        c.drawLine(mx, my - mr * 1.5f, mx, my + mr * 1.5f, strokePaint)
        val tagOpts = RenderOpts(
            viewW = viewW,
            viewH = viewH,
            zoom = z,
            panX = panX,
            panY = panY,
            density = density,
        )
        drawTag(c, "开火点", mx + 12f * density, my - 22f * density, 0xFFFFE066.toInt(), tagOpts, false)
        drawTag(c, "炮塔基点", ox + 10f * density, oy + 4f * density, 0xFF42C8C8.toInt(), tagOpts, false)
    }

    private fun drawMuzzles(c: Canvas, scene: UnitPreviewScene, opts: RenderOpts) {
        val data = scene.data
        for (i in data.turrets.indices) {
            val m = computeMuzzle(scene, i)
            val x = sx(opts, m[0])
            val y = sy(opts, m[1])
            val selected = opts.selectedKey == UnitPreviewKeys.muzzle(i)
            val col = if (selected) 0xFFFFE066.toInt() else 0xFFFF7B7B.toInt()
            val r = px(opts, if (selected) 8f else 6f)
            strokePaint.color = col
            strokePaint.strokeWidth = if (selected) 2f * opts.density else 1.3f * opts.density
            strokePaint.pathEffect = null
            c.drawCircle(x, y, r, strokePaint)
            c.drawLine(x - r * 1.4f, y, x + r * 1.4f, y, strokePaint)
            c.drawLine(x, y - r * 1.4f, x, y + r * 1.4f, strokePaint)
        }
    }

    private fun drawSelection(c: Canvas, scene: UnitPreviewScene, opts: RenderOpts, key: String) {
        val info = componentCenter(scene, key) ?: return
        val cx = sx(opts, info[0])
        val cy = sy(opts, info[1])
        val radiusPx = max(info[2] * opts.zoom, px(opts, 13f))
        dashedPaint.color = 0xFFE6E6E6.toInt()
        dashedPaint.strokeWidth = max(1.5f, 1.4f * opts.density)
        dashedPaint.pathEffect = DashPathEffect(floatArrayOf(px(opts, 5f), px(opts, 4f)), 0f)
        c.drawCircle(cx, cy, radiusPx, dashedPaint)
        dashedPaint.pathEffect = null
        strokePaint.color = 0xFFE6E6E6.toInt()
        strokePaint.strokeWidth = 1.4f * opts.density
        val cr = px(opts, 5f)
        c.drawLine(cx - cr, cy, cx + cr, cy, strokePaint)
        c.drawLine(cx, cy - cr, cx, cy + cr, strokePaint)
    }

    // ------------------------------------------------------------ queries

    /** Center (world) + approximate radius (world) for the selected-component ring / hit testing. */
    fun componentCenter(scene: UnitPreviewScene, key: String): FloatArray? {
        val data = scene.data
        val spec = scene.spec
        val bodyScale = scene.animationScale * data.bodyImageScale
        UnitPreviewKeys.muzzleIndex(key)?.let { i ->
            if (i !in spec.turrets.indices) return null
            val m = computeMuzzle(scene, i)
            return floatArrayOf(m[0], m[1], 4f)
        }
        UnitPreviewKeys.decalIndex(key)?.let { i ->
            val asset = data.decals.getOrNull(i) ?: return null
            val pl = decalPlacement(scene, i) ?: return null
            val bmp = asset.image ?: asset.stack.firstOrNull { it != null }
            val r = if (bmp != null) {
                val (fw, fh) = decalFrameSize(asset.spec, bmp)
                max(7f, hypot(fw.toFloat(), fh.toFloat()) * 0.5f * abs(pl.scale))
            } else 8f
            return floatArrayOf(pl.x, pl.y, r)
        }
        UnitPreviewKeys.turretIndex(key)?.let { i ->
            if (i !in spec.turrets.indices) return null
            val t = spec.turrets[i]
            val base = computeTurretPos(scene, i)
            val adj = scene.offset(key)
            val bmp = data.turrets[i].bitmap
            val r = if (bmp != null) hypot(bmp.width * data.turretImageScale * 0.5f, bmp.height * data.turretImageScale * 0.5f) else 8f
            val tdraw = scene.turretDrawOffset(i)
            val localX = -(t.imageDrawOffsetX + tdraw.x)
            val localY = -(t.imageDrawOffsetY + tdraw.y)
            val rr = rad(scene.turretAngles.getOrElse(i) { 0f } + 90f)
            val cs = cos(rr).toFloat()
            val sn = sin(rr).toFloat()
            return floatArrayOf(
                base[0] + adj.x + localX * cs - localY * sn,
                base[1] - scene.z - base[2] + adj.y + localX * sn + localY * cs,
                max(6f, r),
            )
        }
        UnitPreviewKeys.legIndex(key)?.let { i ->
            if (i !in spec.legs.indices) return null
            val st = scene.legs[i]
            val adj = scene.offset(key)
            val asset = data.legs[i]
            val maxDim = max(
                asset.leg?.let { max(it.width, it.height) } ?: 0,
                asset.foot?.let { max(it.width, it.height) } ?: 0,
            ).toFloat()
            return floatArrayOf(
                st.currentX + adj.x,
                st.currentY + adj.y - st.height - scene.z,
                max(7f, maxDim * bodyScale * 0.55f),
            )
        }
        return when (key) {
            UnitPreviewKeys.BODY -> {
                val adj = scene.offset(key)
                val r = hypot(data.frameWidth.toFloat(), data.frameHeight.toFloat()) * bodyScale * 0.5f
                floatArrayOf(
                    spec.imageOffsetX + adj.x,
                    spec.imageOffsetY - spec.imageOffsetH - scene.bodyHAdjust - scene.z + adj.y,
                    max(8f, r),
                )
            }
            UnitPreviewKeys.SHADOW -> {
                val sh = data.shadow ?: return null
                val adj = scene.offset(key)
                val w = if (spec.shadowAnimated) data.frameWidth.toFloat() else sh.width.toFloat()
                val h = if (spec.shadowAnimated) data.frameHeight.toFloat() else sh.height.toFloat()
                floatArrayOf(spec.shadowOffsetX + adj.x, spec.shadowOffsetY + adj.y, max(8f, hypot(w, h) * bodyScale * 0.5f))
            }
            UnitPreviewKeys.BACK -> {
                val back = data.back ?: return null
                val adj = scene.offset(key)
                val w = if (spec.backAlwaysFull) back.width.toFloat() else data.frameWidth.toFloat()
                val h = if (spec.backAlwaysFull) back.height.toFloat() else data.frameHeight.toFloat()
                floatArrayOf(adj.x, -scene.z + adj.y, max(8f, hypot(w, h) * bodyScale * 0.5f))
            }
            else -> null
        }
    }

    /** Hit-test a world-space point; returns a component key or null. */
    fun hitTest(scene: UnitPreviewScene, wx: Float, wy: Float, zoom: Float): String? {
        val data = scene.data
        val spec = scene.spec
        val muzzleThreshold = max(10f, 22f / zoom.coerceAtLeast(0.01f))
        var bestKey: String? = null
        var bestDist = Float.MAX_VALUE
        for (i in spec.turrets.indices) {
            val m = computeMuzzle(scene, i)
            val d = hypot(wx - m[0], wy - m[1])
            if (d <= muzzleThreshold && d < bestDist) {
                bestDist = d
                bestKey = UnitPreviewKeys.muzzle(i)
            }
        }
        if (bestKey != null) return bestKey
        // Top decal layers (onTop / beforeUI) win over body/turret overlap.
        for (layer in listOf(RwDecalLayer.BEFORE_UI, RwDecalLayer.ON_TOP)) {
            for (i in spec.decals.indices) {
                val d = spec.decals[i]
                if (d.staticHidden || d.layer != layer) continue
                val info = componentCenter(scene, UnitPreviewKeys.decal(i)) ?: continue
                if (hypot(wx - info[0], wy - info[1]) <= info[2]) return UnitPreviewKeys.decal(i)
            }
        }
        var bestScore = Float.MAX_VALUE
        fun check(key: String) {
            val info = componentCenter(scene, key) ?: return
            val d = hypot(wx - info[0], wy - info[1])
            val r = info[2]
            if (d <= r) {
                val score = d / max(r, 0.01f)
                if (score < bestScore) {
                    bestScore = score
                    bestKey = key
                }
            }
        }
        // Front-most first: turrets, legs, body, back, shadow.
        for (i in spec.turrets.indices.reversed()) {
            if (!spec.turrets[i].invisible && data.turrets[i].bitmap != null) check(UnitPreviewKeys.turret(i))
        }
        for (i in spec.legs.indices) {
            if (!spec.legs[i].hidden) check(UnitPreviewKeys.leg(i))
        }
        check(UnitPreviewKeys.BODY)
        if (data.back != null) check(UnitPreviewKeys.BACK)
        if (data.shadow != null) check(UnitPreviewKeys.SHADOW)
        if (bestKey != null) return bestKey
        for (layer in listOf(RwDecalLayer.AFTER_BODY, RwDecalLayer.BEFORE_BODY, RwDecalLayer.SHADOW)) {
            for (i in spec.decals.indices) {
                val d = spec.decals[i]
                if (d.staticHidden || d.layer != layer) continue
                val info = componentCenter(scene, UnitPreviewKeys.decal(i)) ?: continue
                if (hypot(wx - info[0], wy - info[1]) <= info[2]) return UnitPreviewKeys.decal(i)
            }
        }
        return bestKey
    }

    /** World-space bounding box of everything drawn (+ small margin), for auto-fit. */
    fun extents(scene: UnitPreviewScene): RectF {
        val data = scene.data
        val spec = scene.spec
        val bodyScale = scene.animationScale * data.bodyImageScale
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        fun addPoint(x: Float, y: Float) {
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        fun addBox(cx: Float, cy: Float, hw: Float, hh: Float) {
            addPoint(cx - hw, cy - hh)
            addPoint(cx + hw, cy + hh)
        }
        fun addRotBox(cx: Float, cy: Float, hw: Float, hh: Float, rotationDeg: Float) {
            val r = rad(rotationDeg)
            val cs = cos(r).toFloat()
            val sn = sin(r).toFloat()
            for (sx in intArrayOf(-1, 1)) {
                for (sy in intArrayOf(-1, 1)) {
                    val lx = sx * hw
                    val ly = sy * hh
                    addPoint(cx + lx * cs - ly * sn, cy + lx * sn + ly * cs)
                }
            }
        }
        val fw = data.frameWidth.toFloat()
        val fh = data.frameHeight.toFloat()
        if (data.main != null) {
            val adj = scene.offset(UnitPreviewKeys.BODY)
            val cx = spec.imageOffsetX + adj.x
            val cy = spec.imageOffsetY - spec.imageOffsetH - scene.bodyHAdjust - scene.z + adj.y
            addRotBox(cx, cy, fw * bodyScale * 0.5f, fh * bodyScale * 0.5f, drawingAngle(scene, false))
        }
        data.shadow?.let { sh ->
            val adj = scene.offset(UnitPreviewKeys.SHADOW)
            val cx = spec.shadowOffsetX + adj.x
            val cy = spec.shadowOffsetY + adj.y
            val w = if (spec.shadowAnimated) fw else sh.width.toFloat()
            val h = if (spec.shadowAnimated) fh else sh.height.toFloat()
            addRotBox(cx, cy, w * bodyScale * 0.5f, h * bodyScale * 0.5f, drawingAngle(scene, true))
        }
        data.back?.let { bk ->
            val adj = scene.offset(UnitPreviewKeys.BACK)
            val w = if (spec.backAlwaysFull) bk.width.toFloat() else fw
            val h = if (spec.backAlwaysFull) bk.height.toFloat() else fh
            addBox(adj.x, -scene.z + adj.y, w * bodyScale * 0.5f, h * bodyScale * 0.5f)
        }
        for (i in data.turrets.indices) {
            val t = data.turrets[i].spec
            val bmp = data.turrets[i].bitmap
            val base = computeTurretPos(scene, i)
            val adj = scene.offset(UnitPreviewKeys.turret(i))
            val cx = base[0] + adj.x
            val cy = base[1] - scene.z - base[2] + adj.y
            if (bmp != null) {
                val ts = data.turretImageScale
                val hw = bmp.width * ts * 0.5f
                val hh = bmp.height * ts * 0.5f
                val r = rad(scene.turretAngles.getOrElse(i) { 0f } + 90f)
                val cs = cos(r).toFloat()
                val sn = sin(r).toFloat()
                val tdraw = scene.turretDrawOffset(i)
                val offX = t.imageDrawOffsetX + tdraw.x
                val offY = t.imageDrawOffsetY + tdraw.y
                for (sx in intArrayOf(-1, 1)) {
                    for (sy in intArrayOf(-1, 1)) {
                        val lx = sx * hw - offX
                        val ly = sy * hh - offY
                        addPoint(cx + lx * cs - ly * sn, cy + lx * sn + ly * cs)
                    }
                }
            } else addPoint(cx, cy)
            val m = computeMuzzle(scene, i)
            addPoint(m[0], m[1])
        }
        for (i in data.legs.indices) {
            val ls = data.legs[i].spec
            if (ls.hidden) continue
            val st = scene.legs[i]
            val adj = scene.offset(UnitPreviewKeys.leg(i))
            val curX = st.currentX + adj.x
            val curY = st.currentY + adj.y
            val pivotY = curY - st.height - scene.z
            val maxDim = max(
                data.legs[i].leg?.let { max(it.width, it.height) } ?: 0,
                data.legs[i].foot?.let { max(it.width, it.height) } ?: 0,
            ).toFloat() * bodyScale
            val r = max(6f, maxDim * 0.5f)
            addBox(curX, pivotY, r, r)
            addBox(curX, curY, 3f, 3f)
            val att = legAttachWorld(scene, ls)
            addBox(att[0], att[1], 3f, 3f)
        }
        for (i in data.decals.indices) {
            val asset = data.decals[i]
            val d = asset.spec
            if (d.staticHidden) continue
            val pl = decalPlacement(scene, i) ?: continue
            val bmp = asset.image ?: asset.stack.firstOrNull { it != null }
            if (bmp != null) {
                val (dfw, dfh) = decalFrameSize(d, bmp)
                var extra = 0f
                if (asset.stack.isNotEmpty()) {
                    extra = (asset.stack.size - 1) * abs(d.stackHOffset)
                }
                addRotBox(
                    pl.x, pl.y,
                    dfw * abs(pl.scale) * 0.5f,
                    dfh * abs(pl.scale) * 0.5f + extra,
                    pl.drawRot,
                )
            } else addPoint(pl.x, pl.y)
        }
        if (spec.displayFootprint != null && !spec.displayFootprint.isEmpty) {
            for (cell in footprintCells(spec, spec.displayFootprint)) addBox((cell[0] + cell[2]) * 0.5f, (cell[1] + cell[3]) * 0.5f, 10f, 10f)
        }
        if (minX > maxX) {
            minX = -24f; minY = -24f; maxX = 24f; maxY = 24f
        }
        val pad = max(maxX - minX, maxY - minY) * 0.06f + 3f
        return RectF(minX - pad, minY - pad, maxX + pad, maxY + pad)
    }
}

// ---------------------------------------------------------------------------
// View transform + floating preview panel
// ---------------------------------------------------------------------------

class PreviewViewState {
    var zoom by mutableFloatStateOf(0f)
    var panX by mutableFloatStateOf(0f)
    var panY by mutableFloatStateOf(0f)
    var viewW by mutableFloatStateOf(0f)
    var viewH by mutableFloatStateOf(0f)
    var fitted = false

    fun fit(scene: UnitPreviewScene, paddingPx: Float) {
        val w = viewW
        val h = viewH
        if (w <= 1f || h <= 1f) return
        val b = RwUnitRenderer.extents(scene)
        val bw = max(1f, b.width())
        val bh = max(1f, b.height())
        val availW = max(1f, w - paddingPx * 2f)
        val availH = max(1f, h - paddingPx * 2f)
        val z = min(availW / bw, availH / bh).coerceIn(0.05f, 64f)
        zoom = z
        panX = -b.centerX() * z
        panY = -b.centerY() * z
        fitted = true
    }

    fun transform(centroid: Offset, pan: Offset, zoomChange: Float, minZoom: Float = 0.1f, maxZoom: Float = 80f) {
        if (zoom <= 0f) return
        val cx = viewW * 0.5f
        val cy = viewH * 0.5f
        val wx = (centroid.x - cx - panX) / zoom
        val wy = (centroid.y - cy - panY) / zoom
        val nz = (zoom * zoomChange).coerceIn(minZoom, maxZoom)
        zoom = nz
        panX = centroid.x - cx - wx * nz + pan.x
        panY = centroid.y - cy - wy * nz + pan.y
    }

    fun panBy(dx: Float, dy: Float) {
        panX += dx
        panY += dy
    }
}

@Composable
private fun PreviewStatBadge(text: String, accent: Color) {
    Box(
        modifier = Modifier
            .clip(ShapeSmall)
            .background(Palette.PanelHi)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = accent,
            fontSize = 8.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
fun RwUnitPreviewPanel(
    data: RwUnitPreviewData,
    modifier: Modifier = Modifier,
    engineeringActive: Boolean = false,
    onOpenEngineering: () -> Unit = {},
    onExitEngineering: () -> Unit = {},
) {
    val spec = data.spec
    var expanded by rememberSaveable(spec.fileKey) { mutableStateOf(true) }
    val scene = remember(data) {
        UnitPreviewScene(data).also { it.resetTurrets(); it.resetLegs() }
    }
    val view = remember(data) { PreviewViewState() }
    val panelAnim = remember(data) { data.moveAnimation ?: data.idleAnimation }
    var sceneVersion by remember(data) { mutableIntStateOf(0) }
    var panelFrame by remember(data) { mutableIntStateOf(spec.defaultFrame) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val decalVisibleCount = remember(data) { data.decals.count { !it.spec.staticHidden } }

    LaunchedEffect(data, expanded) {
        if (!expanded) return@LaunchedEffect
        if (panelAnim == null || panelAnim.duration <= 0f) {
            scene.applyAnimationLight(null, 0f)
            panelFrame = scene.animationFrame
            sceneVersion++
            return@LaunchedEffect
        }
        var ticks = 0f
        while (true) {
            kotlinx.coroutines.delay(16)
            ticks += 0.96f
            val dur = panelAnim.duration
            val tt = if (panelAnim.pingPong) {
                val p = ticks % (dur * 2f)
                if (p > dur) dur * 2f - p else p
            } else ticks % dur
            if (panelAnim.proceduralLegWalk) {
                // 腿部单位预演：原游戏 LegModule 步态 + moving 帧（腿部单位需要移动动画）
                scene.tick(
                    0.96f,
                    panelAnim,
                    tt,
                    moveActive = true,
                    hoverActive = false,
                    turretIdleActive = false,
                    scrubWalk = false,
                )
            } else {
                scene.applyAnimationLight(panelAnim, tt)
            }
            panelFrame = scene.animationFrame
            sceneVersion++
        }
    }

    val chevron by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "unitPreviewChevron",
    )
    val stats = remember(data) {
        val out = ArrayList<String>()
        out.add("本体")
        if (data.shadow != null) out.add("影子")
        if (data.back != null) out.add("背图")
        val nTurret = data.turrets.count { it.bitmap != null && !it.spec.invisible }
        if (nTurret > 0) out.add("炮塔 $nTurret")
        val nLeg = data.legs.count { it.leg != null || it.foot != null }
        if (nLeg > 0) out.add("腿 $nLeg")
        val nDecal = data.decals.count { !it.spec.staticHidden }
        if (data.decals.isNotEmpty()) {
            out.add("贴花 $nDecal" + if (nDecal != data.decals.size) "/${data.decals.size}" else "")
        }
        if (data.hasFootprint) out.add("占地")
        if (data.animations.isNotEmpty()) out.add("动画 ${data.animations.size}")
        out
    }
    val frameLabel = if (spec.frameCount > 1 || panelAnim != null) "${panelFrame + 1}/${spec.frameCount}" else ""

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
                .padding(start = 7.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(ShapeMedium)
                    .background(Palette.Accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                FlatIcon(IconKind.FileImage, Palette.Accent, Modifier.size(11.dp))
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "单位预览",
                        color = Palette.TextHi,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (frameLabel.isNotEmpty()) {
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = frameLabel,
                            color = Palette.TextLow,
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = spec.unitName.ifBlank { "未命名单位" },
                    color = Palette.TextLow,
                    fontSize = 8.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .height(20.dp)
                    .clip(ShapeSmall)
                    .background(if (engineeringActive) Palette.Accent.copy(alpha = 0.24f) else Palette.AccentSoft)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onOpenEngineering() }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "工程",
                    color = if (engineeringActive) Palette.Accent else Palette.TextHi,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(2.dp))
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
                        .border(1.dp, Palette.Line, ShapeMedium)
                        .onSizeChanged { sz ->
                            view.viewW = sz.width.toFloat()
                            view.viewH = sz.height.toFloat()
                            if (!view.fitted && view.viewW > 1f) {
                                view.fit(scene, 9.dp.value * density.density)
                            }
                        },
                ) {
                    ComposeCanvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(data) {
                                var lastTapTime = 0L
                                var lastTapPos = Offset.Zero
                                val padPx = 9f * density.density
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var mode = 0 // 0 undecided, 1 pan, 2 pinch
                                    var lastPos = down.position
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break
                                        if (pressed.size >= 2) {
                                            mode = 2
                                            val zoomChange = event.calculateZoom()
                                            val pan = event.calculatePan()
                                            val centroid = event.calculateCentroid(useCurrent = true)
                                            view.transform(centroid, pan, zoomChange)
                                            event.changes.forEach { it.consume() }
                                        } else {
                                            val ch = pressed[0]
                                            val pos = ch.position
                                            if (mode == 0) {
                                                if ((pos - down.position).getDistance() > viewConfiguration.touchSlop) {
                                                    mode = 1
                                                    lastPos = down.position
                                                }
                                            } else if (mode == 1) {
                                                val delta = pos - lastPos
                                                if (delta != Offset.Zero) {
                                                    view.panBy(delta.x, delta.y)
                                                    ch.consume()
                                                }
                                                lastPos = pos
                                            }
                                        }
                                    }
                                    if (mode == 0) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastTapTime in 1..340 &&
                                            (down.position - lastTapPos).getDistance() < 48f * density.density
                                        ) {
                                            view.fit(scene, padPx)
                                            lastTapTime = 0L
                                        } else {
                                            lastTapTime = now
                                            lastTapPos = down.position
                                        }
                                    }
                                }
                            },
                    ) {
                        val v = sceneVersion
                        drawPreviewCheckerboard()
                        if (view.viewW > 1f && view.zoom > 0f) {
                            RwUnitRenderer.draw(
                                drawContext.canvas.nativeCanvas,
                                scene,
                                RenderOpts(
                                    viewW = size.width,
                                    viewH = size.height,
                                    zoom = view.zoom,
                                    panX = view.panX,
                                    panY = view.panY,
                                    density = density.density,
                                    showShadow = data.hasShadow,
                                    showDecals = true,
                                    showFootprint = data.hasFootprint,
                                    showCenterLines = false,
                                    showBindings = false,
                                    showMuzzle = false,
                                    selectedKey = null,
                                ),
                            )
                        }
                    }
                    if (decalVisibleCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(4.dp)
                                .clip(ShapeSmall)
                                .background(Palette.Ink.copy(alpha = 0.72f))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "贴花 $decalVisibleCount",
                                color = Palette.Purple,
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                        }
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
                    if (engineeringActive) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(4.dp)
                                .height(20.dp)
                                .clip(ShapeSmall)
                                .background(Palette.PanelHi.copy(alpha = 0.92f))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { onExitEngineering() }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("退出工程", color = Palette.Danger, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (s in stats) {
                        PreviewStatBadge(
                            text = s,
                            accent = when {
                                s.startsWith("贴花") -> Palette.Purple
                                s.startsWith("动画") -> Palette.Cyan
                                s.startsWith("炮塔") -> Palette.Warning
                                s.startsWith("腿") -> Palette.Cyan
                                else -> Palette.TextMid
                            },
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "双指缩放/平移 · 双击复位",
                    color = Palette.TextLow.copy(alpha = 0.75f),
                    fontSize = 8.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPreviewCheckerboard() {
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

private fun angleDeltaClamped(current: Float, target: Float, maxStep: Float): Float {
    var d = (target % 360f) - (current % 360f)
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return when {
        d > maxStep -> maxStep
        d < -maxStep -> -maxStep
        else -> d
    }
}
