package com.endmce.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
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
    if (a.proceduralLegWalk) tags.add("LegModule步态")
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
    onSave: (UnitPreviewScene) -> String = { "" },
) {
    val spec = data.spec
    val scene = remember(data) { UnitPreviewScene(data) }
    val view = remember(data) { PreviewViewState() }
    val density = LocalDensity.current.density
    var version by remember(data) { mutableIntStateOf(0) }
    var selected by remember(data) { mutableStateOf<String?>(null) }
    var turretWindow by remember(data) { mutableStateOf(false) }
    var turretSel by remember(data) { mutableIntStateOf(spec.mainTurretIndex.coerceAtLeast(0)) }
    var saveNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(saveNotice) {
        if (saveNotice != null) {
            delay(3000)
            saveNotice = null
        }
    }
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
            scene.tick(
                dtTicks,
                anim,
                time,
                moveActive,
                hoverActive,
                turretIdleActive,
                scrubWalk = explicit != null && explicit.proceduralLegWalk,
            )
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
        onDismissRequest = { if (turretWindow) turretWindow = false else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize()) {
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
                FlatChip(
                    text = "保存",
                    mono = false,
                    accent = Palette.Accent,
                ) {
                    val msg = onSave(scene)
                    if (msg.isNotBlank()) saveNotice = msg
                }
                Spacer(Modifier.width(6.dp))
                FlatChip(
                    text = "炮塔窗口",
                    mono = false,
                    accent = Palette.Warning,
                    enabled = spec.turrets.isNotEmpty(),
                ) {
                    val s = selected
                    val rawPick = (UnitPreviewKeys.muzzleIndex(s ?: "") ?: UnitPreviewKeys.turretIndex(s ?: ""))
                        ?: spec.mainTurretIndex
                    val pick = if (rawPick in spec.turrets.indices && data.turrets[rawPick].bitmap != null) {
                        rawPick
                    } else {
                        spec.turrets.indices.firstOrNull { data.turrets[it].bitmap != null && !spec.turrets[it].invisible }
                            ?: spec.turrets.indices.firstOrNull { data.turrets[it].bitmap != null }
                            ?: rawPick
                    }
                    turretSel = pick.coerceIn(0, max(0, spec.turrets.size - 1))
                    turretWindow = true
                }
                Spacer(Modifier.width(6.dp))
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
                        "Δ 预览 · 可保存",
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
                                "在构成中选中图片，或直接在画布上点选/拖动；可调本体/影子/背图/炮塔/腿，以及开火点 barrelX/Y/Height。" +
                                    "炮塔开火点建议点顶部「炮塔窗口」独立调整；调整后点顶部「保存」写回 INI。",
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
                            FlatChip("节点绑定", selected = showBindings, mono = false) {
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
                            "移动：原游戏 moveAnimation 帧 + LegModule.onUpdate 步态（moveAccelerationSpeed 起步、足目标/抬腿/相邻腿限制）；" +
                                "炮塔闲置：idleSpin/idleSweep；悬浮：targetHeight/z（当前单位 targetHeight=${fmt1(spec.targetHeight)}, drift=${fmt1(spec.targetHeightDrift)}, ${spec.movementType.ifBlank { "GROUND" }}）。",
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
                                if (anim.tracks.isEmpty()) {
                                    Text(
                                        if (anim.proceduralLegWalk) "无关键帧轨道：腿部步态由原游戏 LegModule 程序化生成" else "无关键帧轨道",
                                        color = Palette.TextLow,
                                        fontSize = 9.sp,
                                        lineHeight = 12.sp,
                                    )
                                }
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
                                if (anim.proceduralLegWalk) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        "移动步态：取自原游戏 LegModule.onUpdate（当前 ${fmt1(animTime)}t = ${fmt1(animTime / 60f)}s；" +
                                            "起步加速/落脚抬腿/相邻腿限制）；关键帧轨道" +
                                            (if (anim.loopTracksDuration > 0f) "每 ${fmt1(anim.loopTracksDuration)}t 循环" else "无") + "。",
                                        color = Palette.Cyan,
                                        fontSize = 9.sp,
                                        lineHeight = 12.sp,
                                    )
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
        if (turretWindow) {
            TurretAdjustOverlay(
                data = data,
                scene = scene,
                version = version,
                initialIndex = turretSel,
                onChanged = { version++ },
                onSave = {
                    val msg = onSave(scene)
                    if (msg.isNotBlank()) saveNotice = msg
                },
                onClose = { turretWindow = false },
            )
        }
        val notice = saveNotice
        if (notice != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 52.dp, start = 16.dp, end = 16.dp)
                    .softBottomShadow(ShapeLarge, elevation = 12.dp, strong = true)
                    .clip(ShapeLarge)
                    .background(Palette.PanelHi)
                    .border(1.dp, Palette.Line, ShapeLarge)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Cyan))
                Spacer(Modifier.width(8.dp))
                Text(notice, color = Palette.TextHi, fontSize = 11.sp, lineHeight = 15.sp)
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
        val f = if (spec.lockLegRotationWithMainTurret) RwUnitRenderer.mainTurretAngle(scene) else scene.rotation
        val rad = Math.toRadians(f.toDouble())
        val cs = cos(rad).toFloat()
        val sn = sin(rad).toFloat()
        val attX = l.attachY * cs - l.attachX * sn
        val attY = cs * l.attachX + sn * l.attachY
        val restX = cs * l.positionY - sn * l.positionX
        val restY = cs * l.positionX + sn * l.positionY
        val f11 = l.targetHeight - (if (!l.targetHeightRelative) scene.z else 0f)
        val neighbours = if (l.neighbourIndices.isEmpty()) "无" else l.neighbourIndices.joinToString(" ") {
            "#${it + 1} ${spec.legs.getOrNull(it)?.name ?: ""}"
        }
        return buildString {
            append("$kind · ${l.name}  x=${fmt2(l.positionX)} y=${fmt2(l.positionY)}  attach=(${fmt2(l.attachX)}, ${fmt2(l.attachY)})\n")
            append("层级=$layer  height=${fmt2(st.height)}  legDir=${fmt2(st.legDirection)}  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})\n")
            append("节点: 附着A=(${fmt1(attX)},${fmt1(attY)}) → 足F=(${fmt1(st.currentX + adj.x)}, ${fmt1(st.currentY + adj.y - st.height - scene.z)})\n")
            append("静息R=(${fmt1(restX + adj.x)},${fmt1(restY + adj.y - scene.z)})  目标T=(${fmt1(st.targetX + adj.x)},${fmt1(st.targetY + adj.y - f11 - scene.z)})\n")
            append("邻居绑定: $neighbours  stepping=${st.stepping}  速度=${fmt2(scene.currentSpeed)}")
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


@Composable
private fun TurretParamRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    accent: Color,
    onValue: (Float) -> Unit,
    onStep: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$label ${fmt2(value)}",
            color = Palette.TextHi,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            modifier = Modifier.width(112.dp),
        )
        FlatChip("-", mono = true) { onStep(-step) }
        Spacer(Modifier.width(3.dp))
        FlatChip("+", mono = true) { onStep(step) }
        Spacer(Modifier.width(4.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValue,
            valueRange = range,
            modifier = Modifier.weight(1f).height(28.dp),
            colors = SliderDefaults.colors(
                thumbColor = Palette.TextHi,
                activeTrackColor = accent.copy(alpha = 0.78f),
                inactiveTrackColor = Palette.PanelActive,
            ),
        )
    }
}

/**
 * 炮塔独立调整窗口（工程模式内覆盖层）：
 *  - 单独显示当前炮塔图像（炮塔基点居中）+ 炮塔朝向/炮口线/可拖动开火点；
 *  - 调整 barrelX / barrelY / barrelHeight、炮塔朝向与炮塔 ΔX/ΔY；
 *  - 支持炮塔切换、双指缩放/平移/双击复位、重置开火点/炮塔。
 */
@Composable
private fun TurretAdjustOverlay(
    data: RwUnitPreviewData,
    scene: UnitPreviewScene,
    version: Int,
    initialIndex: Int,
    onChanged: () -> Unit,
    onSave: () -> Unit = {},
    onClose: () -> Unit,
) {
    val spec = data.spec
    val density = LocalDensity.current.density
    if (spec.turrets.isEmpty()) return
    var idx by remember(data) { mutableIntStateOf(initialIndex.coerceIn(0, spec.turrets.size - 1)) }
    val view = remember(data) { PreviewViewState() }
    val t = spec.turrets.getOrElse(idx) { spec.turrets[0] }
    BackHandler { onClose() }

    fun fitView() {
        val bmp = data.turrets.getOrNull(idx)?.bitmap
        val ts = data.turretImageScale
        val half = max(
            max(
                if (bmp != null) max(bmp.width, bmp.height).toFloat() * ts * 0.55f else 18f,
                max(abs(t.barrelX), abs(t.barrelY)) + 12f,
            ),
            30f,
        )
        val w = view.viewW
        val h = view.viewH
        if (w > 1f && h > 1f) {
            view.zoom = (minOf(w, h) * 0.42f / half).coerceIn(0.2f, 40f)
            view.panX = 0f
            view.panY = 0f
            view.fitted = true
        }
    }

    LaunchedEffect(idx, view.viewW, view.viewH) {
        if (view.viewW > 1f && view.viewH > 1f) fitView()
    }

    fun screenToWorld(pos: Offset): Offset {
        val z = view.zoom.coerceAtLeast(0.0001f)
        return Offset(
            (pos.x - view.viewW * 0.5f - view.panX) / z,
            (pos.y - view.viewH * 0.5f - view.panY) / z,
        )
    }

    val adj = scene.muzzleOffset(idx)
    val bx = t.barrelX + adj.x
    val by = t.barrelY + adj.y
    val bh = t.barrelHeight + scene.muzzleHeightOffset(idx)
    val tAdj = scene.offset(UnitPreviewKeys.turret(idx))
    val angleNow = RwUnitRenderer.isolatedTurretAngle(scene, idx)
    val angleNorm = ((angleNow % 360f) + 360f) % 360f
    val angleLocked = spec.isFixedFiring
    val parentName = spec.turrets.getOrNull(t.attachedToIndex)?.name ?: "本体"
    val muzzleWorld = RwUnitRenderer.computeMuzzle(scene, idx)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Palette.Ink)
            .padding(bottom = 88.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .background(Palette.Panel)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(IconKind.Desktop, Palette.Warning, size = 24.dp, iconSize = 14.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "炮塔调整窗口",
                    color = Palette.TextHi,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    "${spec.unitName.ifBlank { "未命名单位" }} · 独立窗口 · 炮塔 ${idx + 1}/${spec.turrets.size} · 开火点 barrelX/Y/Height",
                    color = Palette.TextLow,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlatChip("保存", mono = false, accent = Palette.Accent, onClick = onSave)
            Spacer(Modifier.width(6.dp))
            FlatChip("关闭", mono = false, accent = Palette.Warning, onClick = onClose)
        }

        val selectorState = rememberLazyListState()
        LaunchedEffect(idx) {
            selectorState.animateScrollToItem(idx.coerceIn(0, max(0, spec.turrets.size - 1)))
        }
        LazyRow(
            state = selectorState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(spec.turrets) { i, tt ->
                val tags = buildString {
                    if (i == spec.mainTurretIndex) append(" · 主")
                    if (tt.invisible) append(" · 隐")
                    if (tt.attachedToIndex in spec.turrets.indices) append(" · 子")
                }
                FlatChip(
                    text = "炮塔 ${tt.name}$tags",
                    selected = idx == i,
                    mono = false,
                    accent = Palette.Warning,
                ) {
                    idx = i
                    view.fitted = false
                    onChanged()
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF1E2228))
                .onSizeChanged { sz ->
                    view.viewW = sz.width.toFloat()
                    view.viewH = sz.height.toFloat()
                    if (!view.fitted && view.viewW > 1f) fitView()
                }
                .pointerInput(data, idx) {
                    var lastTapTime = 0L
                    var lastTapPos = Offset.Zero
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var mode = 0
                        var dragMuzzle = false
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
                                view.transform(centroid, pan, zoomChange, 0.2f, 40f)
                                event.changes.forEach { it.consume() }
                            } else {
                                val ch = pressed[0]
                                val pos = ch.position
                                if (mode == 0) {
                                    if ((pos - down.position).getDistance() > viewConfiguration.touchSlop) {
                                        mode = 1
                                        val w = screenToWorld(down.position)
                                        val m = RwUnitRenderer.isolatedTurretMuzzle(scene, idx)
                                        val threshold = max(12f, 28f / view.zoom.coerceAtLeast(0.01f))
                                        dragMuzzle = hypot(w.x - m[0], w.y - m[1]) <= threshold
                                        lastPos = down.position
                                    }
                                } else if (mode == 1) {
                                    val delta = pos - lastPos
                                    if (delta != Offset.Zero) {
                                        if (dragMuzzle) {
                                            val z = view.zoom.coerceAtLeast(0.0001f)
                                            val wdx = delta.x / z
                                            val wdy = delta.y / z
                                            val ang = RwUnitRenderer.isolatedTurretAngle(scene, idx)
                                            val rr = Math.toRadians(ang.toDouble())
                                            val cc = cos(rr).toFloat()
                                            val ss = sin(rr).toFloat()
                                            scene.addMuzzleLocal(idx, -ss * wdx + cc * wdy, cc * wdx + ss * wdy)
                                            onChanged()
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
                            val now = System.currentTimeMillis()
                            if (now - lastTapTime in 1..340 &&
                                (down.position - lastTapPos).getDistance() < 48f * density
                            ) {
                                fitView()
                                lastTapTime = 0L
                                onChanged()
                            } else {
                                lastTapTime = now
                                lastTapPos = down.position
                            }
                        }
                    }
                },
        ) {
            ComposeCanvas(Modifier.fillMaxSize()) {
                val v = version
                drawPreviewCheckerboard()
                if (view.viewW > 1f && view.zoom > 0f) {
                    RwUnitRenderer.drawIsolatedTurret(
                        drawContext.canvas.nativeCanvas,
                        data,
                        scene,
                        idx,
                        size.width,
                        size.height,
                        view.zoom,
                        view.panX,
                        view.panY,
                        density,
                    )
                }
            }
            val bmp = data.turrets.getOrNull(idx)?.bitmap
            if (bmp == null) {
                Text(
                    "此炮塔没有独立图像" + if (t.invisible) "（invisible）" else "",
                    color = Palette.TextLow,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 24.dp),
                )
            }
            Text(
                text = "炮塔 ${t.name} · 角度 ${angleNow.roundToInt()}° · 挂载 $parentName" +
                    (if (t.invisible) " · 隐藏" else "") + " · Δ预览",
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
                        fitView()
                        onChanged()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("复位视图", color = Palette.TextHi, fontSize = 10.sp)
            }
            Text(
                text = "双指缩放/平移 · 拖动黄色开火点调整 · 双击复位",
                color = Palette.TextLow,
                fontSize = 8.5.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 5.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Panel)
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = buildString {
                    append("开火点  barrelX=${fmt2(bx)} (Δ${fmt2(adj.x)})  barrelY=${fmt2(by)} (Δ${fmt2(adj.y)})  barrelHeight=${fmt2(bh)} (Δ${fmt2(scene.muzzleHeightOffset(idx))})\n")
                    append("原点 barrelX=${fmt2(t.barrelX)} barrelY=${fmt2(t.barrelY)} barrelHeight=${fmt2(t.barrelHeight)}  枪口世界=(${fmt1(muzzleWorld[0])}, ${fmt1(muzzleWorld[1])})")
                },
                color = Palette.TextHi,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "炮塔朝向 ${angleNow.roundToInt()}°",
                    color = Palette.TextMid,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.width(8.dp))
                Slider(
                    value = angleNorm,
                    enabled = !angleLocked,
                    onValueChange = {
                        scene.turretAngles[idx] = it
                        onChanged()
                    },
                    valueRange = 0f..360f,
                    modifier = Modifier.weight(1f).height(28.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Palette.Warning,
                        activeTrackColor = Palette.Warning,
                        inactiveTrackColor = Palette.LineStrong,
                    ),
                )
                Spacer(Modifier.width(5.dp))
                FlatChip("0°", mono = true) {
                    scene.turretAngles[idx] = 0f
                    onChanged()
                }
                Spacer(Modifier.width(4.dp))
                FlatChip("90°", mono = true) {
                    scene.turretAngles[idx] = 90f
                    onChanged()
                }
            }
            if (angleLocked) {
                Text("isFixedFiring：炮塔朝向跟随单位朝向", color = Palette.TextLow, fontSize = 9.sp)
            }
            val bXRange = (t.barrelX - 80f).coerceAtMost(-80f)..(t.barrelX + 80f).coerceAtLeast(80f)
            val bYRange = (t.barrelY - 80f).coerceAtMost(-80f)..(t.barrelY + 80f).coerceAtLeast(80f)
            val bHRange = (t.barrelHeight - 60f).coerceAtMost(-60f)..(t.barrelHeight + 80f).coerceAtLeast(80f)
            TurretParamRow(
                label = "开火点 bX",
                value = bx,
                range = bXRange,
                step = 1f,
                accent = Palette.Danger,
                onValue = { v ->
                    scene.setMuzzleLocal(idx, v - t.barrelX, scene.muzzleOffset(idx).y)
                    onChanged()
                },
                onStep = { d ->
                    scene.addMuzzleLocal(idx, d, 0f)
                    onChanged()
                },
            )
            TurretParamRow(
                label = "开火点 bY",
                value = by,
                range = bYRange,
                step = 1f,
                accent = Palette.Danger,
                onValue = { v ->
                    scene.setMuzzleLocal(idx, scene.muzzleOffset(idx).x, v - t.barrelY)
                    onChanged()
                },
                onStep = { d ->
                    scene.addMuzzleLocal(idx, 0f, d)
                    onChanged()
                },
            )
            TurretParamRow(
                label = "开火点 bH",
                value = bh,
                range = bHRange,
                step = 1f,
                accent = Palette.Danger,
                onValue = { v ->
                    scene.setMuzzleHeight(idx, v - t.barrelHeight)
                    onChanged()
                },
                onStep = { d ->
                    scene.addMuzzleHeight(idx, d)
                    onChanged()
                },
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "炮塔 ΔX=${fmt2(tAdj.x)} ΔY=${fmt2(tAdj.y)}",
                    color = Palette.TextMid,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.width(6.dp))
                FlatChip("-X", mono = true) {
                    scene.addOffset(UnitPreviewKeys.turret(idx), -1f, 0f)
                    onChanged()
                }
                Spacer(Modifier.width(4.dp))
                FlatChip("+X", mono = true) {
                    scene.addOffset(UnitPreviewKeys.turret(idx), 1f, 0f)
                    onChanged()
                }
                Spacer(Modifier.width(4.dp))
                FlatChip("-Y", mono = true) {
                    scene.addOffset(UnitPreviewKeys.turret(idx), 0f, -1f)
                    onChanged()
                }
                Spacer(Modifier.width(4.dp))
                FlatChip("+Y", mono = true) {
                    scene.addOffset(UnitPreviewKeys.turret(idx), 0f, 1f)
                    onChanged()
                }
                Spacer(Modifier.width(6.dp))
                FlatChip("重置开火点", mono = false, accent = Palette.Danger) {
                    scene.resetComponent(UnitPreviewKeys.muzzle(idx))
                    onChanged()
                }
                Spacer(Modifier.width(4.dp))
                FlatChip("重置炮塔", mono = false, accent = Palette.Warning) {
                    scene.resetComponent(UnitPreviewKeys.turret(idx))
                    onChanged()
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "说明：开火点在炮塔局部坐标（barrelX/barrelY/barrelHeight）按炮塔朝向旋转；拖动黄色准星或滑条/± 调整（Δ 预览，点「保存」写入 INI；炮塔朝向滑条仅预览不保存）。",
                color = Palette.TextLow,
                fontSize = 9.sp,
                lineHeight = 12.sp,
            )
        }
    }
}
