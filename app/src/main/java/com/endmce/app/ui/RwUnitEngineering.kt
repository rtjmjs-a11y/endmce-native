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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private fun fmt1(v: Float): String = String.format(Locale.ROOT, "%.1f", v)
private fun fmt2(v: Float): String = String.format(Locale.ROOT, "%.2f", v)

private fun fmtEdit(v: Float, precise: Boolean): String {
    if (!v.isFinite()) return "0"
    if (!precise) {
        val r = Math.round(v.toDouble()).toFloat()
        if (abs(v - r) < 0.0005f) return r.roundToInt().toString()
        return String.format(Locale.ROOT, "%.2f", v)
    }
    val r = Math.round(v.toDouble() * 10000.0) / 10000.0
    if (abs(r - Math.round(r).toDouble()) < 1e-6) return Math.round(r).toString()
    return try {
        BigDecimal.valueOf(r).stripTrailingZeros().toPlainString()
    } catch (_: Throwable) {
        r.toString()
    }
}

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
        if (s.decals.isNotEmpty()) append(" · 贴花 ${s.decals.size}")
    }
}

// ---------------------------------------------------------------- binding structure nodes

private data class BindingNode(
    val key: String,
    val group: String,
    val title: String,
    val badge: String?,
    val bind: String,
    val accent: Color,
)

private fun bindingNodes(data: RwUnitPreviewData): List<BindingNode> {
    val spec = data.spec
    val out = ArrayList<BindingNode>()
    out.add(
        BindingNode(
            UnitPreviewKeys.BODY, "本体", "本体图",
            "${data.frameWidth}×${data.frameHeight}" + if (spec.frameCount > 1) " ×${spec.frameCount}帧" else "",
            "§graphics.image = ${spec.imageRaw.ifBlank { "未设置" }} · offset(${fmt2(spec.imageOffsetX)}, ${fmt2(spec.imageOffsetY)}, h${fmt2(spec.imageOffsetH)}) · scale ${fmt2(data.bodyImageScale)}",
            Palette.Accent,
        )
    )
    if (data.shadow != null) {
        out.add(
            BindingNode(
                UnitPreviewKeys.SHADOW, "本体", "本体影子", spec.shadowMode,
                "shadowOffset(${fmt2(spec.shadowOffsetX)}, ${fmt2(spec.shadowOffsetY)})" + if (spec.shadowAnimated) " · +frames" else "",
                Palette.Cyan,
            )
        )
    }
    if (data.back != null) {
        out.add(
            BindingNode(
                UnitPreviewKeys.BACK, "本体", "背图", if (spec.backAlwaysFull) "full" else null,
                "§graphics.image_back = ${spec.backRaw}",
                Palette.Purple,
            )
        )
    }
    if (data.globalTurret != null) {
        out.add(
            BindingNode(
                UnitPreviewKeys.GLOBAL_TURRET, "本体", "公共炮塔图", "image_turret",
                "image_turret = ${spec.turretImageRaw} · 供未单独写 image 的炮塔共用",
                Palette.Warning,
            )
        )
    }
    for (i in spec.turrets.indices) {
        val t = spec.turrets[i]
        val parent = if (t.attachedToIndex in spec.turrets.indices) "炮塔 ${spec.turrets[t.attachedToIndex].name}" else "本体"
        val badges = ArrayList<String>()
        if (i == spec.mainTurretIndex) badges.add("主")
        if (t.invisible) badges.add("隐")
        if (t.attachedToIndex in spec.turrets.indices) badges.add("子")
        out.add(
            BindingNode(
                UnitPreviewKeys.turret(i), "炮塔", "炮塔 ${t.name}", badges.joinToString("·").ifEmpty { null },
                "挂载→$parent · x/y/h=${fmt2(t.offsetX)}/${fmt2(t.offsetY)}/${fmt2(t.height)} · 图=${t.imageRaw.ifBlank { "公共图" }}",
                Palette.Warning,
            )
        )
    }
    for (i in spec.turrets.indices) {
        val t = spec.turrets[i]
        out.add(
            BindingNode(
                UnitPreviewKeys.muzzle(i), "开火点", "开火 ${t.name}", "barrel",
                "→ 炮塔 ${t.name} · barrelX/Y/H=${fmt2(t.barrelX)}/${fmt2(t.barrelY)}/${fmt2(t.barrelHeight)}",
                Palette.Danger,
            )
        )
    }
    for (i in spec.legs.indices) {
        val l = spec.legs[i]
        val kind = if (l.isLeg) "腿" else "臂"
        val layer = when {
            l.drawUnderAllUnits -> "underAll"
            l.drawOverBody -> "overBody"
            else -> "常规"
        }
        val nb = if (l.neighbourIndices.isEmpty()) "" else " · 邻居${l.neighbourIndices.joinToString(",") { "#${it + 1}" }}"
        out.add(
            BindingNode(
                UnitPreviewKeys.leg(i), "腿 / 臂", "$kind ${l.name}", layer,
                "静息(${fmt2(l.positionX)},${fmt2(l.positionY)}) 附着(${fmt2(l.attachX)},${fmt2(l.attachY)}) · 腿图=${l.legRaw.ifBlank { "—" }} 足=${l.footRaw.ifBlank { "—" }}$nb",
                Palette.Cyan,
            )
        )
    }
    for (d in spec.decals) {
        val baseDesc = when {
            d.baseFromTurretIndex in spec.turrets.indices -> "绑定 炮塔 ${spec.turrets[d.baseFromTurretIndex].name}"
            d.baseFromLegEndIndex in spec.legs.indices ->
                "绑定 ${if (spec.legs[d.baseFromLegEndIndex].isLeg) "腿" else "臂"} ${spec.legs[d.baseFromLegEndIndex].name}"
            d.baseFromTurretRaw.isNotEmpty() -> "绑定? 炮塔 ${d.baseFromTurretRaw}"
            d.baseFromLegEndRaw.isNotEmpty() -> "绑定? 腿 ${d.baseFromLegEndRaw}"
            else -> "绑定 本体"
        }
        val imgDesc = buildString {
            if (d.imageRaw.isNotEmpty()) append("image=${d.imageRaw} ")
            if (d.imageStack.isNotEmpty()) append("stack×${d.stackCount} ")
            if (d.imageShadowRaw.isNotEmpty()) append("shadow ")
            if (isEmpty()) append("无图")
        }.trim()
        val offDesc = "abs(${fmt2(d.xOffsetAbsolute)},${fmt2(d.yOffsetAbsolute)}) rel(${fmt2(d.xOffsetRelative)},${fmt2(d.yOffsetRelative)}) h${fmt2(d.hOffset)} dir${fmt2(d.dirOffset)}"
        val extra = if (d.conditionNote.isNotEmpty()) " · ${d.conditionNote}" else ""
        val badge = d.layer.iniName + (if (d.staticHidden) "·隐" else "") + (if (abs(d.order) > 0.0001f) " #${fmt2(d.order)}" else "")
        out.add(
            BindingNode(
                UnitPreviewKeys.decal(d.index), "贴花", "贴花 ${d.name}", badge,
                "$baseDesc · $imgDesc · $offDesc$extra",
                Palette.Purple,
            )
        )
    }
    return out
}

// ---------------------------------------------------------------- position editor field spec

private data class EditFieldSpec(
    val id: String,
    val label: String,
    val value: Float,
    val integer: Boolean = false,
    val onChange: (Float) -> Unit,
)

private data class ValueInput(
    val label: String,
    val value: Float,
    val integer: Boolean,
    val apply: (Float) -> Unit,
)

private data class DragSnap(
    val key: String,
    val startWorld: Offset,
    val offX: Float,
    val offY: Float,
    val muzzleX: Float,
    val muzzleY: Float,
    val muzzleAngle: Float,
    val decalXAbs: Float,
    val decalYAbs: Float,
)

/**
 * Full-screen engineering mode (redesigned):
 *  - canvas keeps source-accurate rendering incl. all `[decal_*]` layers;
 *  - right side panel lists every binding structure (body / shadow / back / turrets /
 *    muzzles / legs / decals) and hosts the per-image position editor;
 *  - position edits support a 1px / float precision switch (drag, ±step and direct
 *    numeric input for arbitrary decimals);
 *  - bottom tabs: playback + display toggles and the animation editor.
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
    val panelW = 256.dp
    val panelWPx = with(LocalDensity.current) { panelW.toPx() }
    var version by remember(data) { mutableIntStateOf(0) }
    var selected by remember(data) { mutableStateOf<String?>(null) }
    var sideOpen by remember(data) { mutableStateOf(true) }
    var sizeReady by remember(data) { mutableStateOf(false) }
    var turretWindow by remember(data) { mutableStateOf(false) }
    var turretSel by remember(data) { mutableIntStateOf(spec.mainTurretIndex.coerceAtLeast(0)) }
    var saveNotice by remember { mutableStateOf<String?>(null) }
    var floatPrecision by remember(data) { mutableStateOf(false) }
    var floatStep by remember(data) { mutableFloatStateOf(0.1f) }
    var inputTarget by remember(data) { mutableStateOf<ValueInput?>(null) }
    LaunchedEffect(saveNotice) {
        if (saveNotice != null) {
            delay(3000)
            saveNotice = null
        }
    }
    val initialAnimName = remember(data, initialAnimation) { resolveAnimationName(data, initialAnimation) }
    var tab by remember(data) { mutableStateOf(if (initialAnimName != null) "anim" else "play") }

    var moveActive by remember(data) { mutableStateOf(false) }
    var turretIdleActive by remember(data) { mutableStateOf(false) }
    var hoverActive by remember(data) { mutableStateOf(false) }
    var showShadow by remember(data) { mutableStateOf(true) }
    var showDecals by remember(data) { mutableStateOf(true) }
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

    fun fitView() {
        val w = view.viewW
        val h = view.viewH
        if (w <= 1f || h <= 1f) return
        val rect = RwUnitRenderer.extents(scene)
        val pad = 12f * density
        val availW = if (sideOpen) max(56f * density, w - panelWPx - pad) else w
        val zw = (availW - pad * 2f) / max(1f, rect.width())
        val zh = (h - pad * 2f) / max(1f, rect.height())
        val z = min(zw, zh).coerceIn(0.05f, 40f)
        view.zoom = z
        val cx = (rect.left + rect.right) * 0.5f
        val cy = (rect.top + rect.bottom) * 0.5f
        view.panX = availW * 0.5f - w * 0.5f - cx * z
        view.panY = -cy * z
        view.fitted = true
    }

    LaunchedEffect(sideOpen, sizeReady) {
        if (sizeReady) {
            fitView()
            version++
        }
    }

    fun isDraggableKey(key: String): Boolean = key != UnitPreviewKeys.GLOBAL_TURRET

    fun snapDrag(key: String, startWorld: Offset): DragSnap {
        val off = scene.offset(key)
        val mi = UnitPreviewKeys.muzzleIndex(key)
        val mu = if (mi != null) scene.muzzleOffset(mi) else RwOffset()
        val ang = if (mi != null) {
            RwUnitRenderer.isolatedTurretAngle(scene, mi)
        } else 0f
        val di = UnitPreviewKeys.decalIndex(key)
        val dp = if (di != null) scene.decalParams(di) else null
        return DragSnap(
            key = key,
            startWorld = startWorld,
            offX = off.x, offY = off.y,
            muzzleX = mu.x, muzzleY = mu.y, muzzleAngle = ang,
            decalXAbs = dp?.xAbs ?: 0f, decalYAbs = dp?.yAbs ?: 0f,
        )
    }

    fun applyDragSnap(snap: DragSnap, world: Offset) {
        val dx = world.x - snap.startWorld.x
        val dy = world.y - snap.startWorld.y
        val sdx = if (floatPrecision) dx else dx.roundToInt().toFloat()
        val sdy = if (floatPrecision) dy else dy.roundToInt().toFloat()
        val mi = UnitPreviewKeys.muzzleIndex(snap.key)
        if (mi != null) {
            val r = Math.toRadians(snap.muzzleAngle.toDouble())
            val c = cos(r).toFloat()
            val s = sin(r).toFloat()
            val lx = -s * sdx + c * sdy
            val ly = c * sdx + s * sdy
            scene.setMuzzleLocal(mi, snap.muzzleX + lx, snap.muzzleY + ly)
        } else {
            val di = UnitPreviewKeys.decalIndex(snap.key)
            if (di != null) {
                val p = scene.decalParams(di)
                p.xAbs = snap.decalXAbs + sdx
                p.yAbs = snap.decalYAbs + sdy
            } else {
                scene.setOffset(snap.key, snap.offX + sdx, snap.offY + sdy)
            }
        }
        version++
    }

    // ---------------- 60 Hz simulation + animation playback
    LaunchedEffect(data) {
        var curAutoName: String? = null
        while (true) {
            delay(16)
            val dtTicks = (16.0 / 16.6667).toFloat()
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
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlatIconButton(
                    icon = IconKind.Back,
                    description = "收起工程窗口",
                    tint = Palette.TextHi,
                    size = 30.dp,
                    iconSize = 15.dp,
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(4.dp))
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
                    text = "侧栏",
                    selected = sideOpen,
                    mono = false,
                    accent = Palette.Purple,
                ) { sideOpen = !sideOpen }
                Spacer(Modifier.width(5.dp))
                FlatChip(
                    text = "保存",
                    mono = false,
                    accent = Palette.Accent,
                ) {
                    val msg = onSave(scene)
                    if (msg.isNotBlank()) saveNotice = msg
                }
                Spacer(Modifier.width(5.dp))
                FlatChip("退出", mono = false, accent = Palette.Danger, onClick = onExit)
            }

            // ------------------------------------------------------ canvas + side panel
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color(0xFF1E2228))
                    .onSizeChanged { sz ->
                        view.viewW = sz.width.toFloat()
                        view.viewH = sz.height.toFloat()
                        if (!sizeReady && view.viewW > 1f) sizeReady = true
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
                                var dragSnap: DragSnap? = null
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
                                                var hit: String? = null
                                                val curSel = selected
                                                if (curSel != null) {
                                                    val info = RwUnitRenderer.componentCenter(scene, curSel)
                                                    if (info != null) {
                                                        val d = hypot(w.x - info[0], w.y - info[1])
                                                        val threshold = if (UnitPreviewKeys.muzzleIndex(curSel) != null) {
                                                            max(10f, 22f / view.zoom.coerceAtLeast(0.01f))
                                                        } else info[2]
                                                        if (d <= threshold) hit = curSel
                                                    }
                                                }
                                                if (hit == null) hit = RwUnitRenderer.hitTest(scene, w.x, w.y, view.zoom)
                                                if (hit != null && isDraggableKey(hit)) {
                                                    selected = hit
                                                    dragKey = hit
                                                    dragSnap = snapDrag(hit, w)
                                                }
                                                lastPos = down.position
                                            }
                                        } else if (mode == 1) {
                                            val delta = pos - lastPos
                                            if (delta != Offset.Zero) {
                                                val snap = dragSnap
                                                if (snap != null) {
                                                    applyDragSnap(snap, screenToWorld(pos))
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
                                        fitView()
                                        lastTapTime = 0L
                                        version++
                                    } else {
                                        lastTapTime = now
                                        lastTapPos = down.position
                                    }
                                }
                                dragKey = null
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
                                showDecals = showDecals,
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
                        .padding(start = 8.dp, top = 6.dp, end = 8.dp)
                        .clip(ShapeSmall)
                        .background(Palette.Panel.copy(alpha = 0.8f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 5.dp),
                ) {
                    MiniChip("复位视图") {
                        fitView()
                        version++
                    }
                    Spacer(Modifier.height(3.dp))
                    if (!sideOpen) {
                        Text(
                            text = "双指缩放/平移 · 双击复位 · 点选/拖动图片或开火点",
                            color = Palette.TextLow,
                            fontSize = 8.5.sp,
                            maxLines = 1,
                        )
                    }
                }
                if (sideOpen) {
                    EngineeringSidePanel(
                        data = data,
                        scene = scene,
                        version = version,
                        selected = selected,
                        onSelect = { k ->
                            selected = k
                            version++
                        },
                        floatPrecision = floatPrecision,
                        onFloatPrecision = { floatPrecision = it },
                        floatStep = floatStep,
                        onFloatStep = { floatStep = it },
                        onChanged = { version++ },
                        onOpenTurretWindow = { k ->
                            val rawPick = (UnitPreviewKeys.muzzleIndex(k) ?: UnitPreviewKeys.turretIndex(k)) ?: spec.mainTurretIndex
                            val pick = if (rawPick in spec.turrets.indices && data.turrets[rawPick].bitmap != null) {
                                rawPick
                            } else {
                                spec.turrets.indices.firstOrNull { data.turrets[it].bitmap != null && !spec.turrets[it].invisible }
                                    ?: spec.turrets.indices.firstOrNull { data.turrets[it].bitmap != null }
                                    ?: rawPick
                            }
                            turretSel = pick.coerceIn(0, max(0, spec.turrets.size - 1))
                            turretWindow = true
                        },
                        onRequestInput = { inputTarget = it },
                        onResetSelected = {
                            val sel = selected
                            if (sel != null) {
                                scene.resetComponent(sel)
                                version++
                            }
                        },
                        onResetAll = {
                            scene.resetAdjustments()
                            version++
                        },
                        onClose = { sideOpen = false },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = 4.dp, bottom = 4.dp, end = 4.dp)
                            .fillMaxHeight()
                            .width(panelW),
                    )
                } else {
                    // Collapsed side-panel handle docked at the right edge.
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .clip(ShapeMedium)
                            .background(Palette.PanelHi.copy(alpha = 0.94f))
                            .border(1.dp, Palette.Line, ShapeMedium)
                            .pressable { sideOpen = true }
                            .padding(horizontal = 5.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("结", color = Palette.Purple, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, lineHeight = 13.sp)
                        Text("构", color = Palette.Purple, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, lineHeight = 13.sp)
                        Spacer(Modifier.height(3.dp))
                        Text("侧", color = Palette.TextLow, fontSize = 8.5.sp, lineHeight = 11.sp)
                        Text("栏", color = Palette.TextLow, fontSize = 8.5.sp, lineHeight = 11.sp)
                    }
                }
            }

            // ------------------------------------------------------ bottom controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Panel)
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlatChip("播放", selected = tab == "play", mono = false) { tab = "play" }
                    Spacer(Modifier.width(6.dp))
                    FlatChip("动画 ${data.animations.size}", selected = tab == "anim", mono = false) { tab = "anim" }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (floatPrecision) "浮点精度 · 可保存" else "1px 精度 · 可保存",
                        color = Palette.TextLow,
                        fontSize = 9.sp,
                    )
                }
                Spacer(Modifier.height(6.dp))

                if (tab == "play") {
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
                        FlatChip("贴花", selected = showDecals, mono = false, accent = Palette.Purple) {
                            showDecals = !showDecals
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
                        FlatSlider(
                            value = rotationDeg,
                            onValueChange = {
                                rotationDeg = it
                                scene.rotation = it
                                scene.resetTurrets()
                                scene.resetLegs()
                                version++
                            },
                            valueRange = 0f..360f,
                            modifier = Modifier.weight(1f),
                            accent = Palette.Accent,
                            tickCount = 12,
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
                        "点选画布或右侧绑定结构；在「图像位置编辑器」中独立调整每张图，精度可在 1px / 浮点间切换（浮点支持任意小数，点数值直接输入）。" +
                            "右侧列表也包含 [decal_*] 贴花及其图层/基准绑定。",
                        color = Palette.TextLow,
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                    )
                } else {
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
                                FlatSlider(
                                    value = animTime.coerceIn(0f, dur),
                                    onValueChange = {
                                        animTime = it
                                        animPlaying = false
                                        version++
                                    },
                                    valueRange = 0f..dur,
                                    modifier = Modifier.fillMaxWidth(),
                                    accent = Palette.Cyan,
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
                                "拖动时间轴可逐帧检查；在右侧绑定结构/画布选图后仍可独立调整位置（贴花同样可调）。",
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
        inputTarget?.let { t ->
            FlatInputDialog(
                title = "设置 ${t.label}",
                initial = fmtEdit(t.value, if (t.integer) false else floatPrecision),
                hint = if (t.integer) "整数" else if (floatPrecision) "数值（支持任意小数）" else "数值（1px 模式取整）",
                confirmLabel = "确定",
                onDismiss = { inputTarget = null },
                onConfirm = { raw ->
                    val parsed = raw.trim().toFloatOrNull()
                    if (parsed != null) {
                        val v = if (t.integer || !floatPrecision) parsed.roundToInt().toFloat() else parsed
                        t.apply(v)
                        version++
                    } else {
                        saveNotice = "无效数值：$raw"
                    }
                    inputTarget = null
                },
            )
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

// ---------------------------------------------------------------- side panel + position editor

@Composable
private fun MiniChip(
    text: String,
    selected: Boolean = false,
    accent: Color = Palette.Accent,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(ShapeSmall)
            .background(if (selected) accent.copy(alpha = 0.2f) else Palette.PanelHi)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> Palette.TextLow
                selected -> accent
                else -> Palette.TextMid
            },
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun BindingRow(
    node: BindingNode,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
            .clip(ShapeSmall)
            .background(if (selected) Palette.Selected else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(node.accent))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = node.title,
                    color = if (selected) Palette.TextHi else Palette.TextMid,
                    fontSize = 10.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!node.badge.isNullOrEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = node.badge,
                        color = node.accent,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = node.bind,
                color = Palette.TextLow,
                fontSize = 8.sp,
                lineHeight = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PosFieldRow(
    f: EditFieldSpec,
    floatPrecision: Boolean,
    floatStep: Float,
    onTapValue: () -> Unit,
    onChanged: () -> Unit,
) {
    val precise = floatPrecision && !f.integer
    val stepVal = if (f.integer) 1f else if (floatPrecision) floatStep else 1f
    Row(
        modifier = Modifier.fillMaxWidth().height(29.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = f.label,
            color = Palette.TextMid,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(104.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(23.dp)
                .clip(ShapeSmall)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeSmall)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onTapValue,
                )
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = fmtEdit(f.value, precise),
                color = Palette.TextHi,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        MiniChip("-") {
            val nv = f.value - stepVal
            f.onChange(if (f.integer) nv.roundToInt().toFloat() else nv)
            onChanged()
        }
        Spacer(Modifier.width(3.dp))
        MiniChip("+") {
            val nv = f.value + stepVal
            f.onChange(if (f.integer) nv.roundToInt().toFloat() else nv)
            onChanged()
        }
    }
}

@Composable
private fun EngineeringSidePanel(
    data: RwUnitPreviewData,
    scene: UnitPreviewScene,
    version: Int,
    selected: String?,
    onSelect: (String) -> Unit,
    floatPrecision: Boolean,
    onFloatPrecision: (Boolean) -> Unit,
    floatStep: Float,
    onFloatStep: (Float) -> Unit,
    onChanged: () -> Unit,
    onOpenTurretWindow: (String) -> Unit,
    onRequestInput: (ValueInput) -> Unit,
    onResetSelected: () -> Unit,
    onResetAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spec = data.spec
    val nodes = remember(data) { bindingNodes(data) }
    val listScroll = rememberScrollState()
    val editScroll = rememberScrollState()
    val tick = version // subscribe to scene mutations

    Column(
        modifier = modifier
            .softBottomShadow(ShapeLarge, elevation = 12.dp, strong = true)
            .clip(ShapeLarge)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeLarge),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(IconKind.Tabs, Palette.Purple, size = 18.dp, iconSize = 10.dp)
            Spacer(Modifier.width(6.dp))
            Text("绑定结构", color = Palette.TextHi, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                "${nodes.size} 项",
                color = Palette.TextLow,
                fontSize = 8.5.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(6.dp))
            MiniChip("收起", onClick = onClose)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(224.dp)
                .verticalScroll(listScroll)
                .padding(horizontal = 5.dp),
        ) {
            var lastGroup = ""
            for (n in nodes) {
                if (n.group != lastGroup) {
                    lastGroup = n.group
                    Text(
                        text = n.group,
                        color = Palette.TextLow,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp, top = 5.dp, bottom = 1.dp),
                    )
                }
                BindingRow(n, selected == n.key) { onSelect(n.key) }
            }
            Spacer(Modifier.height(4.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(editScroll)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("图像位置编辑器", color = Palette.TextHi, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                FlatChip("1px", selected = !floatPrecision, mono = true, accent = Palette.Accent) { onFloatPrecision(false) }
                Spacer(Modifier.width(4.dp))
                FlatChip("浮点", selected = floatPrecision, mono = false, accent = Palette.Accent) { onFloatPrecision(true) }
            }
            if (floatPrecision) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("步进", color = Palette.TextLow, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.width(6.dp))
                    MiniChip("0.1", selected = floatStep == 0.1f) { onFloatStep(0.1f) }
                    Spacer(Modifier.width(4.dp))
                    MiniChip("0.01", selected = floatStep == 0.01f) { onFloatStep(0.01f) }
                    Spacer(Modifier.width(4.dp))
                    MiniChip("0.001", selected = floatStep == 0.001f) { onFloatStep(0.001f) }
                }
            }
            Spacer(Modifier.height(5.dp))
            val sel = selected
            if (sel == null) {
                Text(
                    "点选上方绑定结构或画布上的图片，在此独立调整位置。1px 模式按整数像素步进/拖动吸附；浮点模式支持任意小数精度（点数值直接输入）。",
                    color = Palette.TextMid,
                    fontSize = 9.5.sp,
                    lineHeight = 13.sp,
                )
            } else {
                Text(
                    componentDetail(data, scene, sel),
                    color = Palette.TextMid,
                    fontSize = 9.sp,
                    lineHeight = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(5.dp))
                val fields = ArrayList<EditFieldSpec>()
                val gs = spec.globalScale.takeIf { it.isFinite() && it != 0f } ?: 1f
                when {
                    sel == UnitPreviewKeys.BODY -> {
                        val adj = scene.offset(UnitPreviewKeys.BODY)
                        fields.add(EditFieldSpec("body_x", "image_offsetX", spec.imageOffsetX + adj.x, integer = true) { v ->
                            val cur = scene.offset(UnitPreviewKeys.BODY)
                            scene.setOffset(UnitPreviewKeys.BODY, v - spec.imageOffsetX, cur.y)
                            onChanged()
                        })
                        fields.add(EditFieldSpec("body_y", "image_offsetY", spec.imageOffsetY + adj.y, integer = true) { v ->
                            val cur = scene.offset(UnitPreviewKeys.BODY)
                            scene.setOffset(UnitPreviewKeys.BODY, cur.x, v - spec.imageOffsetY)
                            onChanged()
                        })
                        fields.add(EditFieldSpec("body_h", "image_offsetH", spec.imageOffsetH + scene.bodyHAdjust) { v ->
                            scene.bodyHAdjust = v - spec.imageOffsetH
                            onChanged()
                        })
                    }
                    sel == UnitPreviewKeys.SHADOW -> {
                        val adj = scene.offset(UnitPreviewKeys.SHADOW)
                        fields.add(EditFieldSpec("sh_x", "shadowOffsetX", spec.shadowOffsetX + adj.x) { v ->
                            val cur = scene.offset(UnitPreviewKeys.SHADOW)
                            scene.setOffset(UnitPreviewKeys.SHADOW, v - spec.shadowOffsetX, cur.y)
                            onChanged()
                        })
                        fields.add(EditFieldSpec("sh_y", "shadowOffsetY", spec.shadowOffsetY + adj.y) { v ->
                            val cur = scene.offset(UnitPreviewKeys.SHADOW)
                            scene.setOffset(UnitPreviewKeys.SHADOW, cur.x, v - spec.shadowOffsetY)
                            onChanged()
                        })
                    }
                    sel == UnitPreviewKeys.BACK -> {
                        val adj = scene.offset(UnitPreviewKeys.BACK)
                        fields.add(EditFieldSpec("bk_x", "ΔX (预览)", adj.x) { v ->
                            val cur = scene.offset(UnitPreviewKeys.BACK)
                            scene.setOffset(UnitPreviewKeys.BACK, v, cur.y)
                            onChanged()
                        })
                        fields.add(EditFieldSpec("bk_y", "ΔY (预览)", adj.y) { v ->
                            val cur = scene.offset(UnitPreviewKeys.BACK)
                            scene.setOffset(UnitPreviewKeys.BACK, cur.x, v)
                            onChanged()
                        })
                    }
                    sel == UnitPreviewKeys.GLOBAL_TURRET -> {
                        // read-only shared image; details above
                    }
                    else -> UnitPreviewKeys.decalIndex(sel)?.let { di ->
                        if (di in spec.decals.indices) {
                            val p = scene.decalParams(di)
                            fields.add(EditFieldSpec("dc_xa", "xOffsetAbsolute", p.xAbs) { v -> p.xAbs = v; onChanged() })
                            fields.add(EditFieldSpec("dc_ya", "yOffsetAbsolute", p.yAbs) { v -> p.yAbs = v; onChanged() })
                            fields.add(EditFieldSpec("dc_xr", "xOffsetRelative", p.xRel) { v -> p.xRel = v; onChanged() })
                            fields.add(EditFieldSpec("dc_yr", "yOffsetRelative", p.yRel) { v -> p.yRel = v; onChanged() })
                            fields.add(EditFieldSpec("dc_h", "hOffset", p.h) { v -> p.h = v; onChanged() })
                            fields.add(EditFieldSpec("dc_dir", "dirOffset", p.dir) { v -> p.dir = v; onChanged() })
                            fields.add(EditFieldSpec("dc_piv", "pivotOffset", p.pivot) { v -> p.pivot = v; onChanged() })
                            fields.add(EditFieldSpec("dc_sc", "imageScale", p.scale) { v -> p.scale = v; onChanged() })
                            fields.add(EditFieldSpec("dc_ord", "order", p.order) { v -> p.order = v; onChanged() })
                        }
                    } ?: UnitPreviewKeys.turretIndex(sel)?.let { ti ->
                        if (ti in spec.turrets.indices) {
                            val t = spec.turrets[ti]
                            val adj = scene.offset(sel)
                            val dr = scene.turretDrawOffset(ti)
                            fields.add(EditFieldSpec("tu_x", "x", t.offsetX + adj.x / gs) { v ->
                                val cur = scene.offset(sel)
                                scene.setOffset(sel, (v - t.offsetX) * gs, cur.y)
                                onChanged()
                            })
                            fields.add(EditFieldSpec("tu_y", "y", t.offsetY + adj.y / gs) { v ->
                                val cur = scene.offset(sel)
                                scene.setOffset(sel, cur.x, (v - t.offsetY) * gs)
                                onChanged()
                            })
                            fields.add(EditFieldSpec("tu_dx", "image_drawOffsetX", t.imageDrawOffsetX + dr.x) { v ->
                                val d = scene.turretDrawOffset(ti)
                                d.x = v - t.imageDrawOffsetX
                                onChanged()
                            })
                            fields.add(EditFieldSpec("tu_dy", "image_drawOffsetY", t.imageDrawOffsetY + dr.y) { v ->
                                val d = scene.turretDrawOffset(ti)
                                d.y = v - t.imageDrawOffsetY
                                onChanged()
                            })
                        }
                    } ?: UnitPreviewKeys.muzzleIndex(sel)?.let { mi ->
                        if (mi in spec.turrets.indices) {
                            val t = spec.turrets[mi]
                            val mu = scene.muzzleOffset(mi)
                            val mh = scene.muzzleHeightOffset(mi)
                            fields.add(EditFieldSpec("mu_x", "barrelX", t.barrelX + mu.x) { v ->
                                scene.setMuzzleLocal(mi, v - t.barrelX, scene.muzzleOffset(mi).y)
                                onChanged()
                            })
                            fields.add(EditFieldSpec("mu_y", "barrelY", t.barrelY + mu.y) { v ->
                                scene.setMuzzleLocal(mi, scene.muzzleOffset(mi).x, v - t.barrelY)
                                onChanged()
                            })
                            fields.add(EditFieldSpec("mu_h", "barrelHeight", t.barrelHeight + mh) { v ->
                                scene.setMuzzleHeight(mi, v - t.barrelHeight)
                                onChanged()
                            })
                        }
                    } ?: UnitPreviewKeys.legIndex(sel)?.let { li ->
                        if (li in spec.legs.indices) {
                            val l = spec.legs[li]
                            val unitAngle = if (spec.lockLegRotationWithMainTurret) {
                                RwUnitRenderer.mainTurretAngle(scene)
                            } else {
                                scene.rotation
                            }
                            val rr = Math.toRadians(unitAngle.toDouble())
                            val cs = cos(rr).toFloat()
                            val sn = sin(rr).toFloat()
                            fun curLocal(): Pair<Float, Float> {
                                val adj = scene.offset(sel)
                                val px = cs * adj.y - sn * adj.x
                                val py = cs * adj.x + sn * adj.y
                                return px to py
                            }
                            val (dlx, dly) = curLocal()
                            fields.add(EditFieldSpec("lg_x", "x", l.positionX + dlx) { v ->
                                val (_, curPy) = curLocal()
                                val npx = v - l.positionX
                                val npy = curPy
                                val wx = cs * npy - sn * npx
                                val wy = cs * npx + sn * npy
                                scene.setOffset(sel, wx, wy)
                                onChanged()
                            })
                            fields.add(EditFieldSpec("lg_y", "y", l.positionY + dly) { v ->
                                val (curPx, _) = curLocal()
                                val npx = curPx
                                val npy = v - l.positionY
                                val wx = cs * npy - sn * npx
                                val wy = cs * npx + sn * npy
                                scene.setOffset(sel, wx, wy)
                                onChanged()
                            })
                        }
                    }
                }
                for (f in fields) {
                    PosFieldRow(
                        f = f,
                        floatPrecision = floatPrecision,
                        floatStep = floatStep,
                        onTapValue = {
                            onRequestInput(ValueInput(f.label, f.value, f.integer) { v ->
                                f.onChange(v)
                                onChanged()
                            })
                        },
                        onChanged = onChanged,
                    )
                }
                if (fields.isEmpty() && sel == UnitPreviewKeys.GLOBAL_TURRET) {
                    Text(
                        "image_turret 为公共炮塔图，无独立 INI 位置字段；具体位置由各 [turret_*] 的 x / y 与 image_drawOffsetX / image_drawOffsetY 决定。",
                        color = Palette.TextLow,
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (UnitPreviewKeys.turretIndex(sel) != null || UnitPreviewKeys.muzzleIndex(sel) != null) {
                        MiniChip("炮塔独立窗口", accent = Palette.Warning) { onOpenTurretWindow(sel) }
                        Spacer(Modifier.width(5.dp))
                    }
                    MiniChip("重置选中", accent = Palette.Warning) { onResetSelected() }
                    Spacer(Modifier.width(5.dp))
                    MiniChip("全部重置", accent = Palette.Danger) { onResetAll() }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "画布拖动同样遵循当前精度（1px 吸附整数 / 浮点任意）；点数值可输入任意小数；「保存」写回 INI（贴花位置/角度/缩放/层级、炮塔贴图偏移、本体高度均可保存）。背图偏移仅预览。",
                    color = Palette.TextLow,
                    fontSize = 8.5.sp,
                    lineHeight = 11.5.sp,
                )
            }
        }
    }
}

private fun componentLabel(data: RwUnitPreviewData, key: String): String {
    UnitPreviewKeys.decalIndex(key)?.let { i ->
        val d = data.spec.decals.getOrNull(i)
        return "贴花 ${d?.name ?: i + 1}"
    }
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
        UnitPreviewKeys.GLOBAL_TURRET -> "公共炮塔图"
        else -> key
    }
}

private fun componentDetail(data: RwUnitPreviewData, scene: UnitPreviewScene, key: String): String {
    val spec = data.spec
    UnitPreviewKeys.decalIndex(key)?.let { i ->
        val d = spec.decals.getOrNull(i) ?: return "贴花 $i"
        val pl = RwUnitRenderer.decalPlacement(scene, i)
        val p = scene.decalParams(i)
        return buildString {
            append("贴花 · ${d.sectionName} · layer=${d.layer.iniName} · order=${fmt2(p.order)}\n")
            append("基准=${pl?.baseLabel ?: "本体"} · 图=${d.imageRaw.ifBlank { "—" }}")
            if (d.imageStack.isNotEmpty()) append(" + stack×${d.stackCount}")
            if (d.imageShadowRaw.isNotEmpty()) append(" + shadow(${d.shadowOffsetX},${d.shadowOffsetY})")
            append("\n绝对(${fmt2(p.xAbs)}, ${fmt2(p.yAbs)}) 相对(${fmt2(p.xRel)}, ${fmt2(p.yRel)}) h=${fmt2(p.h)} dir=${fmt2(p.dir)} pivot=${fmt2(p.pivot)} scale=${fmt2(p.scale)}")
            if (pl != null) append("\n落点(${fmt1(pl.x)}, ${fmt1(pl.y)}) 角度 ${fmt1(pl.drawRot)}°")
            if (d.hasFrameConfig) append(" · 帧配置 ${d.totalFrames}/${d.frameWidthCfg}×${d.frameHeightCfg}")
            if (d.conditionNote.isNotEmpty()) append("\n条件: ${d.conditionNote}")
            if (d.staticHidden) append("\n（inactive / 静态隐藏：画布不绘制）")
        }
    }
    UnitPreviewKeys.muzzleIndex(key)?.let { i ->
        val t = spec.turrets.getOrNull(i) ?: return "开火点 $i"
        val adj = scene.muzzleOffset(i)
        val bx = t.barrelX + adj.x
        val by = t.barrelY + adj.y
        val m = RwUnitRenderer.computeMuzzle(scene, i)
        return buildString {
            append("开火点 · ${t.name}  barrelX=${fmt2(bx)}  barrelY=${fmt2(by)}  barrelHeight=${fmt2(t.barrelHeight + scene.muzzleHeightOffset(i))}\n")
            append("绑定炮塔 ${t.name} · 基准 barrelX=${fmt2(t.barrelX)}  barrelY=${fmt2(t.barrelY)}  ΔbX=${fmt2(adj.x)}  ΔbY=${fmt2(adj.y)}")
            append(" · 枪口(${fmt1(m[0])}, ${fmt1(m[1])})")
        }
    }
    UnitPreviewKeys.turretIndex(key)?.let { i ->
        val t = spec.turrets.getOrNull(i) ?: return "炮塔 $i"
        val adj = scene.offset(key)
        val dr = scene.turretDrawOffset(i)
        val parent = t.attachedToIndex.takeIf { it in spec.turrets.indices }?.let { spec.turrets[it].name } ?: "本体"
        val base = RwUnitRenderer.computeTurretPos(scene, i)
        return buildString {
            append("炮塔 · ${t.name}  x=${fmt2(t.offsetX)} y=${fmt2(t.offsetY)} height=${fmt2(t.height)} yAxisScaling=${fmt2(t.yAxisScaling)}\n")
            append("绑定=$parent  idleDir=${fmt2(t.idleDir)}  image_drawOffset=(${fmt2(t.imageDrawOffsetX)},${fmt2(t.imageDrawOffsetY)})\n")
            append("安装点(${fmt1(base[0] + adj.x)}, ${fmt1(base[1] - scene.z - base[2] + adj.y)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})  Δ图(${fmt1(dr.x)}, ${fmt1(dr.y)})")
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
            "本体 · image=${spec.imageRaw.ifBlank { "未设置" }}\nimage_offsetX=${fmt2(spec.imageOffsetX)} image_offsetY=${fmt2(spec.imageOffsetY)} image_offsetH=${fmt2(spec.imageOffsetH)} scale=${fmt2(data.bodyImageScale)}  " +
                "中心=(${fmt1(spec.imageOffsetX + adj.x)}, ${fmt1(spec.imageOffsetY - spec.imageOffsetH - scene.bodyHAdjust - scene.z + adj.y)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)}) ΔH=${fmt1(scene.bodyHAdjust)}"
        }
        UnitPreviewKeys.SHADOW -> {
            val adj = scene.offset(key)
            "影子 · ${spec.shadowMode}${if (spec.shadowAnimated) " +frames" else ""}  shadowOffset=(${fmt2(spec.shadowOffsetX)}, ${fmt2(spec.shadowOffsetY)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})"
        }
        UnitPreviewKeys.BACK -> {
            val adj = scene.offset(key)
            "背图 · ${spec.backRaw.ifBlank { "未设置" }}  alwaysFull=${spec.backAlwaysFull}  中心=(${fmt1(adj.x)}, ${fmt1(-scene.z + adj.y)})  Δ(${fmt1(adj.x)}, ${fmt1(adj.y)})\n（源码中背图无 INI 偏移字段，仅预览）"
        }
        UnitPreviewKeys.GLOBAL_TURRET -> {
            "公共炮塔图 · image_turret=${spec.turretImageRaw.ifBlank { "未设置" }}  ${data.globalTurret?.width ?: 0}×${data.globalTurret?.height ?: 0}"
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
        FlatSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValue,
            valueRange = range,
            modifier = Modifier.weight(1f),
            accent = accent,
            tickCount = 8,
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
                FlatSlider(
                    value = angleNorm,
                    enabled = !angleLocked,
                    onValueChange = {
                        scene.turretAngles[idx] = it
                        onChanged()
                    },
                    valueRange = 0f..360f,
                    modifier = Modifier.weight(1f),
                    accent = Palette.Warning,
                    tickCount = 12,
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
