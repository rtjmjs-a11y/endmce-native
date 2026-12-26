package com.endmce.app.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private fun fmt1(v: Float): String = String.format(Locale.ROOT, "%.1f", v)
private fun fmt2(v: Float): String = String.format(Locale.ROOT, "%.2f", v)

private fun wrapAnimTime(t: Float, anim: RwAnimationSpec): Float {
    val dur = anim.duration
    if (dur <= 0f) return 0f
    if (anim.pingPong) {
        val period = dur * 2f
        val p = ((t % period) + period) % period
        return if (p > dur) period - p else p
    }
    return ((t % dur) + dur) % dur
}

private fun resolveAnimationName(data: RwUnitPreviewData, raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val t = raw.trim().lowercase(Locale.ROOT)
    val target = if (t == "move") "moving" else t
    data.animations.firstOrNull { !it.isBuiltin && it.name.equals(target, true) }?.let { return it.name }
    return data.animations.firstOrNull { it.name.equals(target, true) }?.name
}

private fun animationLabel(a: RwAnimationSpec): String {
    val tags = ArrayList<String>()
    if (a.isBuiltin) tags.add("内置")
    if (a.actionTypes.isNotEmpty()) tags.add(a.actionTypes.joinToString("/"))
    if (a.duration > 0f) tags.add("${a.duration.roundToInt()}t")
    return if (tags.isEmpty()) a.name else "${a.name} · ${tags.joinToString(" ")}"
}

private fun trackLabel(t: RwAnimTrack): String {
    val name = when (t.type) {
        RwAnimTrackType.FRAME -> "body.frame"
        RwAnimTrackType.SCALE -> "body.scale"
        RwAnimTrackType.LEG_X -> "${t.targetName}.x"
        RwAnimTrackType.LEG_Y -> "${t.targetName}.y"
        RwAnimTrackType.LEG_DIR -> "${t.targetName}.dir"
        RwAnimTrackType.LEG_HEIGHT -> "${t.targetName}.height"
        RwAnimTrackType.LEG_ALPHA -> "${t.targetName}.alpha"
        RwAnimTrackType.TURRET_X -> "${t.targetName}.x"
        RwAnimTrackType.TURRET_Y -> "${t.targetName}.y"
        RwAnimTrackType.EVENT -> "effect"
    }
    val keys = t.keys
    val kv = if (keys.size <= 3) {
        keys.joinToString(" ") { "${fmt2(it.time)}t→${fmt2(it.value)}" }
    } else {
        "${keys.size} 关键帧 · 0→${fmt2(t.endTime)}t"
    }
    return "$name: $kv"
}

private fun componentPreviewEdges(data: RwUnitPreviewData): String {
    val s = data.spec
    return buildString {
        append("${data.frameWidth}×${data.frameHeight}")
        if (s.frameCount > 1) append(" ×${s.frameCount}帧")
        if (s.scaleImagesTo > 0f) append(" · scaleImagesTo ${fmt1(s.scaleImagesTo)}")
        if (s.imageScaleCfg != 1f) append(" · imageScale ${fmt2(s.imageScaleCfg)}")
        if (s.isBuilding) append(" · 建筑")
        if (s.legs.isNotEmpty()) append(" · 腿/臂 ${s.legs.size}")
    }
}

/**
 * Full-screen engineering mode:
 *  - center lines / component composition list / binding lines / muzzle fire points
 *  - select any component (list or tap canvas) and drag it (preview-only offsets, nudge + reset)
 *  - source-accurate playback: move (frames + leg simulation), turret idle, hover, shadow toggle
 *  - animation editor tab: animations list, timeline scrub, play/pause, speed, tracks inspector
 */
@Composable
fun RwUnitEngineeringDialog(
    data: RwUnitPreviewData,
    initialAnimation: String? = null,
    onDismiss: () -> Unit,
    onExit: () -> Unit,
) {
    val spec = data.spec
    val scene = remember(data) { UnitPreviewScene(data) }
    val view = remember(data) { PreviewViewState() }
    val density = LocalDensity.current.density
    var version by remember(data) { mutableIntStateOf(0) }
    var selected by remember(data) { mutableStateOf<String?>(null) }
    val initialAnimName = remember(data, initialAnimation) { resolveAnimationName(data, initialAnimation) }
    var tab by remember(data) { mutableStateOf(if (initialAnimName != null) "anim" else "parts") }

    var moveActive by remember(data) { mutableStateOf(false) }
    var turretIdleActive by remember(data) { mutableStateOf(false) }
    var hoverActive by remember(data) { mutableStateOf(false) }
    var showShadow by remember(data) { mutableStateOf(true) }
    var showFootprint by remember(data) { mutableStateOf(data.hasFootprint) }
    var showCenter by remember(data) { mutableStateOf(true) }
    var showBindings by remember(data) { mutableStateOf(true) }
    var showMuzzle by remember(data) { mutableStateOf(true) }
    var rotationDeg by remember(data) { mutableFloatStateOf(0f) }

    var selectedAnimName by remember(data) { mutableStateOf(initialAnimName) }
    var animPlaying by remember(data) { mutableStateOf(true) }
    var animSpeed by remember(data) { mutableFloatStateOf(1f) }
    var animTime by remember(data) { mutableFloatStateOf(0f) }
    var autoTime by remember(data) { mutableFloatStateOf(0f) }

    val explicitAnim = remember(selectedAnimName, data) {
        selectedAnimName?.let { n -> data.animations.firstOrNull { it.name == n } }
    }

    fun screenToWorld(pos: Offset): Offset {
        val z = view.zoom.coerceAtLeast(0.0001f)
        val wx = (pos.x - view.viewW * 0.5f - view.panX) / z
        val wy = (pos.y - view.viewH * 0.5f - view.panY) / z
        return Offset(wx, wy)
    }

    fun applyDrag(key: String, worldDx: Float, worldDy: Float) {
        val mi = UnitPreviewKeys.muzzleIndex(key)
        if (mi != null && mi in spec.turrets.indices) {
            val ang = if (spec.isFixedFiring) scene.rotation else scene.turretAngles.getOrElse(mi) { 0f }
            val r = Math.toRadians(ang.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            // Inverse of muzzle local→world: x' = cos*bY - sin*bX, y' = sin*bY + cos*bX.
            scene.addMuzzleLocal(mi, -s * worldDx + c * worldDy, c * worldDx + s * worldDy)
        } else {
            scene.addOffset(key, worldDx, worldDy)
        }
        version++
    }

    fun nudgeSelected(worldDx: Float, worldDy: Float) {
        val key = selected ?: return
        val mi = UnitPreviewKeys.muzzleIndex(key)
        if (mi != null) {
            // Arrow nudge for muzzle uses barrel-local axes.
            scene.addMuzzleLocal(mi, worldDx, worldDy)
            version++
        } else {
            scene.addOffset(key, worldDx, worldDy)
            version++
        }
    }

    // ---------------- 60 Hz simulation + animation playback
    LaunchedEffect(data) {
        var curAutoName: String? = null
        while (true) {
            delay(16)
            val dtMs = 16.0
            val dtTicks = (dtMs / 16.6667).toFloat()
            val explicit = selectedAnimName?.let { n -> data.animations.firstOrNull { it.name == n } }
            val auto = if (moveActive) data.moveAnimation else data.idleAnimation
            val anim = explicit ?: auto
            var time = animTime
            if (explicit != null) {
                if (animPlaying && explicit.duration > 0f) {
                    time += dtTicks * animSpeed
                    time = wrapAnimTime(time, explicit)
                    animTime = time
                }
            } else if (anim != null && anim.duration > 0f) {
                if (anim.name != curAutoName) {
                    curAutoName = anim.name
                    autoTime = 0f
                }
                autoTime += dtTicks
                time = wrapAnimTime(autoTime, anim)
            } else {
                time = 0f
            }
            scene.tick(dtTicks, anim, time, moveActive, hoverActive, turretIdleActive)
            version++
        }
    }

    // Component list (composition).
    val components = remember(data) {
        val out = ArrayList<String>()
        out.add(UnitPreviewKeys.BODY)
        if (data.shadow != null) out.add(UnitPreviewKeys.SHADOW)
        if (data.back != null) out.add(UnitPreviewKeys.BACK)
        for (i in spec.turrets.indices) {
            val t = spec.turrets[i]
            if (!t.invisible && data.turrets[i].bitmap != null) out.add(UnitPreviewKeys.turret(i))
        }
        for (i in spec.turrets.indices) out.add(UnitPreviewKeys.muzzle(i))
        for (i in spec.legs.indices) if (!spec.legs[i].hidden) out.add(UnitPreviewKeys.leg(i))
        out
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Palette.Ink)
                .padding(bottom = 88.dp),
        ) {
            // ------------------------------------------------------ top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(Palette.Panel)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBadge(IconKind.Settings, Palette.Accent, size = 24.dp, iconSize = 14.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "单位工程模式",
                        color = Palette.TextHi,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        "${spec.unitName.ifBlank { "未命名单位" }} · ${componentPreviewEdges(data)}",
                        color = Palette.TextLow,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlatChip("收起", mono = false, onClick = onDismiss)
                Spacer(Modifier.width(6.dp))
                FlatChip("退出", mono = false, accent = Palette.Danger, onClick = onExit)
            }

            // ------------------------------------------------------ canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFF1E2228))
                    .onSizeChanged { sz ->
                        val oldW = view.viewW
                        view.viewW = sz.width.toFloat()
                        view.viewH = sz.height.toFloat()
                        if (!view.fitted && view.viewW > 1f) {
                            view.fit(scene, 14f * density)
                        } else if (oldW > 1f && view.fitted) {
                            // keep view stable on rotation
                        }
                    },
            ) {
                ComposeCanvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(data) {
                            var lastTapTime = 0L
                            var lastTapPos = Offset.Zero
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var mode = 0 // 0 undecided, 1 drag/pan, 2 transform
                                var dragKey: String? = null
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
                                            val slop = viewConfiguration.touchSlop
                                            if ((pos - down.position).getDistance() > slop) {
                                                mode = 1
                                                val w = screenToWorld(down.position)
                                                // Prefer dragging the selected component when the drag starts on it,
                                                // even if another image (turret/leg) overlaps it on screen.
                                                var hit: String? = null
                                                val curSel = selected
                                                if (curSel != null) {
                                                    val info = RwUnitRenderer.componentCenter(scene, curSel)
                                                    if (info != null) {
                                                        val d = kotlin.math.hypot(w.x - info[0], w.y - info[1])
                                                        val threshold = if (UnitPreviewKeys.muzzleIndex(curSel) != null) {
                                                            max(10f, 22f / view.zoom.coerceAtLeast(0.01f))
                                                        } else info[2]
                                                        if (d <= threshold) hit = curSel
                                                    }
                                                }
                                                if (hit == null) hit = RwUnitRenderer.hitTest(scene, w.x, w.y, view.zoom)
                                                if (hit != null) {
                                                    selected = hit
                                                    dragKey = hit
                                                }
                                                lastPos = down.position
                                            }
                                        } else if (mode == 1) {
                                            val delta = pos - lastPos
                                            if (delta != Offset.Zero) {
                                                val z = view.zoom.coerceAtLeast(0.0001f)
                                                val key = dragKey
                                                if (key != null) {
                                                    applyDrag(key, delta.x / z, delta.y / z)
                                                } else {
                                                    view.panBy(delta.x, delta.y)
                                                }
                                                ch.consume()
                                            }
                                            lastPos = pos
                                        }
                                    }
                                }
                                if (mode == 0) {
                                    val w = screenToWorld(down.position)
                                    val hit = RwUnitRenderer.hitTest(scene, w.x, w.y, view.zoom)
                                    if (hit != null) {
                                        selected = hit
                                        version++
                                    }
                                    val now = System.currentTimeMillis()
                                    if (now - lastTapTime in 1..300 &&
                                        (down.position - lastTapPos).getDistance() < 44f * density
                                    ) {
                                        view.fit(scene, 14f * density)
                                        lastTapTime = 0L
                                        version++
                                    } else {
                                        lastTapTime = now
                                        lastTapPos = down.position
                                    }
                                }
                            }
                        },
                ) {
                    val v = version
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
                                density = density,
                                showShadow = showShadow,
                                showFootprint = showFootprint,
                                showCenterLines = showCenter,
                                showBindings = showBindings,
                                showMuzzle = showMuzzle,
                                selectedKey = selected,
                            ),
                        )
                    }
                }
                // live readout
                val tick = version
                Text(
                    text = "帧 ${scene.animationFrame + 1}/${spec.frameCount} · z ${fmt1(scene.z)} · 朝向 ${scene.rotation.roundToInt()}°" +
                        if (selected != null) " · 已选 ${componentLabel(data, selected!!)}" else "",
                    color = Palette.TextMid,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 8.dp, top = 6.dp)
                        .clip(ShapeSmall)
                        .background(Palette.Panel.copy(alpha = 0.8f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 8.dp)
                        .clip(ShapeSmall)
                        .background(Palette.PanelHi.copy(alpha = 0.9f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            view.fit(scene, 14f * density)
                            version++
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text("复位视图", color = Palette.TextHi, fontSize = 10.sp)
                }
                Text(
                    text = "双指缩放/平移 · 双击复位 · 点选/拖动图片或开火点",
                    color = Palette.TextLow,
                    fontSize = 8.5.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 5.dp),
                )
            }

            // ------------------------------------------------------ controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Panel)
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlatChip("构成", selected = tab == "parts", mono = false) { tab = "parts" }
                    Spacer(Modifier.width(6.dp))
                    FlatChip("播放", selected = tab == "play", mono = false) { tab = "play" }
                    Spacer(Modifier.width(6.dp))
                    FlatChip("动画 ${data.animations.size}", selected = tab == "anim", mono = false) { tab = "anim" }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Δ 仅预览",
                        color = Palette.TextLow,
                        fontSize = 9.sp,
                    )
                }
                Spacer(Modifier.height(6.dp))

                when (tab) {
                    "parts" -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (key in components) {
                                FlatChip(
                                    text = componentLabel(data, key),
                                    selected = selected == key,
                                    mono = false,
                                    accent = if (UnitPreviewKeys.muzzleIndex(key) != null) Palette.Danger else Palette.Accent,
                                ) {
                                    selected = key
                                    version++
                                }
                                Spacer(Modifier.width(5.dp))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val sel = selected
                        if (sel == null) {
                            Text(
                                "在构成中选中图片，或直接在画布上点选/拖动；可调本体/影子/背图/炮塔/腿，以及开火点 barrelX/Y/Height。",
                                color = Palette.TextMid,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                            )
                        } else {
                            Text(
                                componentDetail(data, scene, sel),
                                color = Palette.TextHi,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val isMuzzle = UnitPreviewKeys.muzzleIndex(sel) != null
                                val step = 1f
                                val tagX = if (isMuzzle) "bX" else "X"
                                val tagY = if (isMuzzle) "bY" else "Y"
                                FlatChip("-$tagX", mono = true) { nudgeSelected(-step, 0f) }
                                Spacer(Modifier.width(4.dp))
                                FlatChip("+$tagX", mono = true) { nudgeSelected(step, 0f) }
                                Spacer(Modifier.width(4.dp))
                                FlatChip("-$tagY", mono = true) { nudgeSelected(0f, -step) }
                                Spacer(Modifier.width(4.dp))
                                FlatChip("+$tagY", mono = true) { nudgeSelected(0f, step) }
                                Spacer(Modifier.weight(1f))
                                FlatChip("重置选中", mono = false) {
                                    scene.resetComponent(sel)
                                    version++
                                }
                                Spacer(Modifier.width(5.dp))
                                FlatChip("全部重置", mono = false, accent = Palette.Warning) {
                                    scene.resetAdjustments()
                                    version++
                                }
                            }
                        }
                    }
                    "play" -> {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FlatChip("移动", selected = moveActive, mono = false) {
                                moveActive = !moveActive
                                autoTime = 0f
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("炮塔闲置", selected = turretIdleActive, mono = false) {
                                turretIdleActive = !turretIdleActive
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("悬浮", selected = hoverActive, mono = false, enabled = data.hasHoverConfig) {
                                hoverActive = !hoverActive
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("阴影", selected = showShadow, mono = false) {
                                showShadow = !showShadow
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("占地", selected = showFootprint, mono = false, enabled = data.hasFootprint) {
                                showFootprint = !showFootprint
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("中心线", selected = showCenter, mono = false) {
                                showCenter = !showCenter
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("绑定", selected = showBindings, mono = false) {
                                showBindings = !showBindings
                            }
                            Spacer(Modifier.width(5.dp))
                            FlatChip("开火点", selected = showMuzzle, mono = false, accent = Palette.Danger) {
                                showMuzzle = !showMuzzle
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("朝向 ${rotationDeg.roundToInt()}°", color = Palette.TextMid, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                value = rotationDeg,
                                onValueChange = {
                                    rotationDeg = it
                                    scene.rotation = it
                                    scene.resetTurrets()
                                    scene.resetLegs()
                                    version++
                                },
                                valueRange = 0f..360f,
                                modifier = Modifier.weight(1f).height(28.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Palette.Accent,
                                    activeTrackColor = Palette.Accent,
                                    inactiveTrackColor = Palette.LineStrong,
                                ),
                            )
                            Spacer(Modifier.width(5.dp))
                            FlatChip("0°", mono = true) {
                                rotationDeg = 0f
                                scene.rotation = 0f
                                scene.resetTurrets()
                                scene.resetLegs()
                                version++
                            }
                            Spacer(Modifier.width(4.dp))
                            FlatChip("90°", mono = true) {
                                rotationDeg = 90f
                                scene.rotation = 90f
                                scene.resetTurrets()
                                scene.resetLegs()
                                version++
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "移动：播放 move 动画 + 腿部步态模拟（LegModule 逻辑）；炮塔闲置：idleSpin/idleSweep；" +
                                "悬浮：targetHeight/z（当前单位 targetHeight=${fmt1(spec.targetHeight)}, drift=${fmt1(spec.targetHeightDrift)}, ${spec.movementType.ifBlank { "GROUND" }}）。",
                            color = Palette.TextLow,
                            fontSize = 9.sp,
                            lineHeight = 12.sp,
                        )
                    }
                    else -> {
                        if (data.animations.isEmpty()) {
                            Text(
                                "当前文件没有 animation_* 动画节或 [graphics] animation_moving/idle/attack 配置。",
                                color = Palette.TextMid,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                            )
                        } else {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for (a in data.animations) {
                                    FlatChip(
                                        text = animationLabel(a),
                                        selected = selectedAnimName == a.name,
                                        mono = false,
                                    ) {
                                        selectedAnimName = a.name
                                        animTime = 0f
                                        animPlaying = true
                                        version++
                                    }
                                    Spacer(Modifier.width(5.dp))
                                }
                                if (selectedAnimName != null) {
                                    FlatChip("取消动画(自动)", mono = false, accent = Palette.Warning) {
                                        selectedAnimName = null
                                        animPlaying = false
                                        version++
                                    }
                                }
                            }
                            val anim = explicitAnim
                            if (anim != null) {
                                Spacer(Modifier.height(6.dp))
                                val dur = anim.duration
                                Text(
                                    "${anim.sectionName} · 时长 ${fmt2(dur)}t · 轨道 ${anim.tracks.size}" +
                                        (if (anim.pingPong) " · pingPong" else "") +
                                        (if (anim.actionTypes.isNotEmpty()) " · onActions ${anim.actionTypes.joinToString(",")}" else "") +
                                        (if (anim.start != 0 || anim.end != -1) " · 帧 ${anim.start}..${anim.end}" else "") +
                                        if (anim.speed != 40f) " · speed ${fmt2(anim.speed)}" else "",
                                    color = Palette.TextMid,
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 13.sp,
                                )
                                Spacer(Modifier.height(5.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FlatChip(
                                        text = if (animPlaying) "暂停" else "播放",
                                        selected = animPlaying,
                                        mono = false,
                                        enabled = dur > 0f,
                                    ) {
                                        animPlaying = !animPlaying
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    FlatChip("0.5×", selected = animSpeed == 0.5f, mono = true) { animSpeed = 0.5f }
                                    Spacer(Modifier.width(4.dp))
                                    FlatChip("1×", selected = animSpeed == 1f, mono = true) { animSpeed = 1f }
                                    Spacer(Modifier.width(4.dp))
                                    FlatChip("2×", selected = animSpeed == 2f, mono = true) { animSpeed = 2f }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "t ${fmt1(animTime)} / ${fmt1(dur)} · 帧 ${scene.animationFrame + 1}/${spec.frameCount}",
                                        color = Palette.TextHi,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                if (dur > 0f) {
                                    Spacer(Modifier.height(2.dp))
                                    Slider(
                                        value = animTime.coerceIn(0f, dur),
                                        onValueChange = {
                                            animTime = it
                                            animPlaying = false
                                            version++
                                        },
                                        valueRange = 0f..dur,
                                        modifier = Modifier.fillMaxWidth().height(26.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = Palette.Cyan,
                                            activeTrackColor = Palette.Cyan,
                                            inactiveTrackColor = Palette.LineStrong,
                                        ),
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text("轨道", color = Palette.TextLow, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                val shown = anim.tracks.take(14)
                                for (t in shown) {
                                    Text(
                                        "· ${trackLabel(t)}",
                                        color = Palette.TextMid,
                                        fontSize = 9.5.sp,
                                        lineHeight = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                if (anim.tracks.size > shown.size) {
                                    Text("… 其余 ${anim.tracks.size - shown.size} 条轨道", color = Palette.TextLow, fontSize = 9.sp)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "拖动时间轴可逐帧检查；在「构成」中选中部件后仍可在画布上拖动调整位置，用于核对动画中的偏移/腿姿/炮塔联动。",
                                    color = Palette.TextLow,
                                    fontSize = 9.sp,
                                    lineHeight = 12.sp,
                                )
                            } else {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "选择上方动画节进入动画工程：播放/暂停、逐帧拖动时间轴、查看轨道关键帧，并在画布上检查与调整部件位置。",
                                    color = Palette.TextMid,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun componentLabel(data: RwUnitPreviewData, key: String): String {
    UnitPreviewKeys.muzzleIndex(key)?.let { i ->
        val t = data.spec.turrets.getOrNull(i)
        return "开火 ${t?.name ?: i + 1}"
    }
    UnitPreviewKeys.turretIndex(key)?.let { i ->
        val t = data.spec.turrets.getOrNull(i)
        return "炮塔 ${t?.name ?: i + 1}"
    }
    UnitPreviewKeys.legIndex(key)?.let { i ->
        val l = data.spec.legs.getOrNull(i)
        return if (l?.isLeg == false) "臂 ${l.name}" else "腿 ${l?.name ?: i + 1}"
    }
    return when (key) {
        UnitPreviewKeys.BODY -> "本体"
        UnitPreviewKeys.SHADOW -> "影子"
        UnitPreviewKeys.BACK -> "背图"
        else -> key
    }
}

private fun componentDetail(data: RwUnitPreviewData, scene: UnitPreviewScene, key: String): String {
    val spec = data.spec
    UnitPreviewKeys.muzzleIndex(key)?.let { i ->
        val t = spec.turrets.getOrNull(i) ?: return "开火点 $i"
        val adj = scene.muzzleOffset(i)
        val bx = t.barrelX + adj.x
        val by = t.barrelY + adj.y
        val m = RwUnitRenderer.computeMuzzle(scene, i)
        return buildString {
            append("开火点 · ${t.name}  barrelX=${fmt2(bx)}  barrelY=${fmt2(by)}  barrelHeight=${fmt2(t.barrelHeight)}\n")
            append("基准 barrelX=${fmt2(t.barrelX)}  barrelY=${fmt2(t.barrelY)}  ΔbX=${fmt2(adj.x)}  ΔbY=${fmt2(adj.y)}")
            append(" · 枪口(${fmt1(m[0])}, ${fmt1(m[1])})")
        }
    }
    UnitPreviewKeys.turretIndex(key)?.let { i ->
        val t = spec.turrets.getOrNull(i) ?: return "炮塔 $i"
        val adj = scene.offset(key)
        val parent = t.attachedToIndex.takeIf { it in spec.turrets.indices }?.let { spec.turrets[it].name } ?: "本体"
        val base = RwUnitRenderer.computeTurretPos(scene, i)
        return buildString {
            append("炮塔 · ${t.name}  x=${fmt2(t.offsetX)} y=${fmt2(t.offsetY)} height=${fmt2(t.height)} yAxisScaling=${fmt2(t.yAxisScaling)}\n")
            append("绑定=$parent  idleDir=${fmt2(t.idleDir)}  drawOffset=(${fmt2(t.imageDrawOffsetX)},${fmt2(t.imageDrawOffsetY)})  ")
            append("安装点(${fmt1(base[0] + adj.x)}, ${fmt1(base[1] - scene.z - base[2] + adj.y)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})")
        }
    }
    UnitPreviewKeys.legIndex(key)?.let { i ->
        val l = spec.legs.getOrNull(i) ?: return "腿 $i"
        val st = scene.legs[i]
        val adj = scene.offset(key)
        val kind = if (l.isLeg) "腿" else "臂"
        val layer = when {
            l.drawUnderAllUnits -> "drawUnderAllUnits"
            l.drawOverBody -> "drawOverBody"
            else -> "常规(本体下)"
        }
        return buildString {
            append("$kind · ${l.name}  x=${fmt2(l.positionX)} y=${fmt2(l.positionY)}  attach=(${fmt2(l.attachX)}, ${fmt2(l.attachY)})\n")
            append("层级=$layer  足=(${fmt1(st.currentX + adj.x)}, ${fmt1(st.currentY + adj.y - st.height - scene.z)})  ")
            append("height=${fmt2(st.height)}  legDir=${fmt2(st.legDirection)}  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})")
        }
    }
    return when (key) {
        UnitPreviewKeys.BODY -> {
            val adj = scene.offset(key)
            "本体 · image=${spec.imageRaw.ifBlank { "未设置" }}\nimage_offsetX=${fmt2(spec.imageOffsetX)} image_offsetY=${fmt2(spec.imageOffsetY)} image_offsetH=${fmt2(spec.imageOffsetH)}  " +
                "scale=${fmt2(data.bodyImageScale)}  中心=(${fmt1(spec.imageOffsetX + adj.x)}, ${fmt1(spec.imageOffsetY - spec.imageOffsetH - scene.z + adj.y)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})"
        }
        UnitPreviewKeys.SHADOW -> {
            val adj = scene.offset(key)
            "影子 · ${spec.shadowMode}${if (spec.shadowAnimated) " +frames" else ""}  shadowOffset=(${fmt2(spec.shadowOffsetX)}, ${fmt2(spec.shadowOffsetY)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})"
        }
        UnitPreviewKeys.BACK -> {
            val adj = scene.offset(key)
            "背图 · ${spec.backRaw.ifBlank { "未设置" }}  alwaysFull=${spec.backAlwaysFull}  中心=(${fmt1(adj.x)}, ${fmt1(-scene.z + adj.y)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})"
        }
        else -> key
    }
}
