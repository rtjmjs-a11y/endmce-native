package com.endmce.app.ui

import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.endmce.app.AppState
import com.endmce.app.core.PrivilegedFs
import kotlin.math.roundToInt

private val MockPanelSolid = Color(0xFF262626)

private fun tok(i: Int): Color = Color(Palette.TokenColors[i])

private val mockCodeLines: List<List<Pair<String, Color>>> = listOf(
    listOf("fn " to tok(1), "main" to tok(3), "() {" to Palette.TextHi),
    listOf("    let " to tok(1), "theme" to Palette.TextHi, " = " to tok(7), "\"endmce\"" to tok(4), ";" to Palette.TextHi),
    listOf("    let " to tok(1), "bg" to Palette.TextHi, " = " to tok(7), "Background" to tok(2), "::custom();" to Palette.TextHi),
    listOf("    // " to tok(6), "HTML / image / astrolabe" to tok(6)),
    listOf("    if " to tok(1), "let " to tok(1), "Some" to tok(2), "(" to Palette.TextHi, "layer" to Palette.TextHi, ") = " to tok(7), "bg" to Palette.TextHi, " {" to Palette.TextHi),
    listOf("        layer" to Palette.TextHi, ".render(" to tok(3), "theme" to Palette.TextHi, ");" to Palette.TextHi),
    listOf("    }" to Palette.TextHi),
    listOf("    let " to tok(1), "lines" to Palette.TextHi, " = " to tok(7), "editor" to Palette.TextHi, ".visible_lines();" to tok(3)),
    listOf("    for " to tok(1), "line" to Palette.TextHi, " in " to tok(1), "lines" to Palette.TextHi, " {" to Palette.TextHi),
    listOf("        draw" to tok(3), "(line, " to Palette.TextHi, "0xFF0A0C10" to tok(5), ");" to Palette.TextHi),
    listOf("    }" to Palette.TextHi),
    listOf("    println!" to tok(3), "(" to Palette.TextHi, "\"背景已启用\"" to tok(4), ");" to Palette.TextHi),
    listOf("}" to Palette.TextHi),
)

/** Settings → 编辑器背景：图片 / 动态 HTML / 遮罩 / 各种界面预览 / 恢复默认。 */
@Composable
fun BackgroundSettingsSection(state: AppState) {
    val ctx = LocalContext.current
    BackgroundStore.init(ctx)
    val mode = BackgroundStore.mode
    val custom = mode != BackgroundStore.MODE_DEFAULT
    val importing = BackgroundStore.importing
    val scale = BackgroundStore.scaleMode
    val dim = BackgroundStore.dimPercent
    val displayName = BackgroundStore.displayName

    var previewScreen by remember { mutableIntStateOf(0) }
    var fullscreen by remember { mutableStateOf(false) }

    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            BackgroundStore.importAsync(ctx, BackgroundStore.MODE_IMAGE, uri) { msg -> state.toast(msg) }
        }
    }
    val htmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            BackgroundStore.importAsync(ctx, BackgroundStore.MODE_HTML, uri) { msg -> state.toast(msg) }
        }
    }

    fun pick(kind: String) {
        if (BackgroundStore.importing) return
        val act = BackgroundStore.findActivity(ctx) ?: PrivilegedFs.hostActivity
        if (act != null && BackgroundStore.launchPicker(act, kind)) return
        try {
            if (kind == BackgroundStore.MODE_IMAGE) imageLauncher.launch(arrayOf("image/*"))
            else htmlLauncher.launch(arrayOf("*/*"))
        } catch (_: Throwable) {
            state.toast("无法打开文件选择器")
        }
    }

    Text(
        text = "编辑器背景",
        color = Palette.TextLow,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(6.dp))

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(
            icon = when (mode) {
                BackgroundStore.MODE_IMAGE -> IconKind.FileImage
                BackgroundStore.MODE_HTML -> IconKind.FileCode
                else -> IconKind.Logo
            },
            color = when (mode) {
                BackgroundStore.MODE_IMAGE -> Palette.Cyan
                BackgroundStore.MODE_HTML -> Palette.Purple
                else -> Palette.Accent
            },
            size = 30.dp,
            iconSize = 16.dp,
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = when (mode) {
                    BackgroundStore.MODE_IMAGE -> "静态图片 · $displayName"
                    BackgroundStore.MODE_HTML -> "动态 HTML · $displayName"
                    else -> "默认星盘背景"
                },
                color = Palette.TextHi,
                fontSize = 12.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (importing) "正在导入背景…" else "替换编辑器 / 文件管理 / 媒体 / 查看器背景",
                color = if (importing) Palette.Warning else Palette.TextLow,
                fontSize = 10.sp,
                lineHeight = 13.sp,
            )
        }
        Spacer(Modifier.width(8.dp))
        FlatTextButton(
            text = "恢复默认",
            onClick = {
                BackgroundStore.restoreDefault(ctx)
                state.toast("已恢复默认背景")
            },
            color = Palette.Danger,
            enabled = custom && !importing,
            container = Palette.PanelHi,
        )
    }

    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatTextButton(
            text = "选择图片",
            onClick = { pick(BackgroundStore.MODE_IMAGE) },
            color = Palette.Accent,
            enabled = !importing,
            filled = false,
            container = Palette.PanelHi,
        )
        FlatTextButton(
            text = "选择 HTML",
            onClick = { pick(BackgroundStore.MODE_HTML) },
            color = Palette.Accent,
            enabled = !importing,
            filled = false,
            container = Palette.PanelHi,
        )
    }

    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "图片显示",
            color = Palette.TextLow,
            fontSize = 10.sp,
            modifier = Modifier.width(46.dp),
        )
        FlatChip("填充裁剪", selected = scale == BackgroundStore.SCALE_CROP, mono = false) {
            BackgroundStore.updateScaleMode(BackgroundStore.SCALE_CROP)
        }
        Spacer(Modifier.width(5.dp))
        FlatChip("完整适应", selected = scale == BackgroundStore.SCALE_FIT, mono = false) {
            BackgroundStore.updateScaleMode(BackgroundStore.SCALE_FIT)
        }
        Spacer(Modifier.width(5.dp))
        FlatChip("拉伸铺满", selected = scale == BackgroundStore.SCALE_STRETCH, mono = false) {
            BackgroundStore.updateScaleMode(BackgroundStore.SCALE_STRETCH)
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "编辑器遮罩",
            color = Palette.TextLow,
            fontSize = 10.sp,
            modifier = Modifier.width(56.dp),
        )
        FlatSeekBar(
            positionMs = dim.toFloat(),
            durationMs = 90f,
            enabled = true,
            modifier = Modifier.weight(1f),
            onSeek = { v -> BackgroundStore.updateDimPercent(v.roundToInt()) },
            onSeekFinished = { v -> BackgroundStore.updateDimPercent(v.roundToInt()) },
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "${dim}%",
            color = Palette.TextMid,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.End,
            modifier = Modifier.width(30.dp),
        )
    }

    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "各种界面预览",
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.weight(1f))
        FlatTextButton(
            text = "全屏预览",
            onClick = { fullscreen = true },
            color = Palette.Accent,
            container = Palette.PanelHi,
        )
    }
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("编辑器", "文件管理", "媒体").forEachIndexed { i, label ->
            FlatChip(label, selected = previewScreen == i, mono = false) { previewScreen = i }
        }
    }
    Spacer(Modifier.height(8.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .height(156.dp)
            .clip(ShapeMedium)
            .border(1.dp, Palette.Line, ShapeMedium),
    ) {
        PreviewBackground(Modifier.fillMaxSize())
        PreviewScreenMock(
            screen = previewScreen,
            dimPercent = dim,
            compact = true,
            modifier = Modifier.fillMaxSize(),
        )
    }
    Spacer(Modifier.height(6.dp))
    Text(
        text = "提示：HTML 建议单文件内联 CSS / JS / 媒体（或使用网络地址），支持动态动画；图片选「完整适应」可显示整张不裁剪。",
        color = Palette.TextLow,
        fontSize = 9.5.sp,
        lineHeight = 13.sp,
    )

    if (fullscreen) {
        BackgroundFullscreenPreview(
            screen = previewScreen,
            onScreenChange = { previewScreen = it },
            onDismiss = { fullscreen = false },
        )
    }
}

/** 右上角菜单 / 编辑器菜单打开的独立背景设置对话框。 */
@Composable
fun BackgroundSettingsDialog(state: AppState, onDismiss: () -> Unit) {
    FlatDialog(onDismiss) {
        DialogTitle("背景设置")
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            BackgroundSettingsSection(state)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FlatTextButton(text = "关闭", onClick = onDismiss, color = Palette.TextHi, container = Palette.PanelHi)
        }
    }
}

@Composable
private fun PreviewBackground(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    BackgroundStore.init(ctx)
    AppBackgroundLayer(modifier) { m ->
        Box(m.background(Palette.Ink)) {
            AstrolabeBackground(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun BackgroundFullscreenPreview(
    screen: Int,
    onScreenChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        val dialogView = LocalView.current
        SideEffect {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                window.setDimAmount(0f)
                window.decorView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                val attrs = window.attributes
                if (Build.VERSION.SDK_INT >= 28) {
                    attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    attrs.fitInsetsTypes = 0
                } else {
                    attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                }
                window.attributes = attrs
                WindowCompat.setDecorFitsSystemWindows(window, false)
            }
        }
        Box(Modifier.fillMaxSize().background(Palette.Ink)) {
            PreviewBackground(Modifier.fillMaxSize())
            PreviewScreenMock(
                screen = screen,
                dimPercent = BackgroundStore.dimPercent,
                compact = false,
                modifier = Modifier.fillMaxSize().systemBarsPadding().padding(bottom = 64.dp),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, end = 14.dp, bottom = 16.dp)
                    .softBottomShadow(ShapeLarge, elevation = 14.dp, strong = true)
                    .clip(ShapeLarge)
                    .background(MockPanelSolid)
                    .border(1.dp, Palette.LineStrong, ShapeLarge)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "全屏预览",
                    color = Palette.TextLow,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Spacer(Modifier.width(2.dp))
                FlatChip("编辑器", selected = screen == 0, mono = false) { onScreenChange(0) }
                FlatChip("文件管理", selected = screen == 1, mono = false) { onScreenChange(1) }
                FlatChip("媒体", selected = screen == 2, mono = false) { onScreenChange(2) }
                Spacer(Modifier.width(2.dp))
                FlatTextButton("关闭", onDismiss, color = Palette.TextHi, container = Palette.PanelHi)
            }
        }
    }
}

@Composable
private fun PreviewScreenMock(
    screen: Int,
    dimPercent: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    when (screen) {
        1 -> FileManagerMock(compact, modifier)
        2 -> MediaMock(compact, modifier)
        else -> EditorMock(compact, dimPercent, modifier)
    }
}

@Composable
private fun MockBar(
    width: Dp? = null,
    height: Dp,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val base = if (width != null) modifier.width(width).height(height) else modifier.fillMaxWidth().height(height)
    Box(base.clip(RoundedCornerShape(2.dp)).background(color))
}

@Composable
private fun EditorMock(compact: Boolean, dimPercent: Int, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0C10).copy(alpha = dimPercent.coerceIn(0, 90) / 100f)),
        )
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 22.dp else 46.dp)
                    .background(Palette.Panel)
                    .padding(horizontal = if (compact) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compact) {
                    MockBar(width = 12.dp, height = 10.dp, color = Palette.PanelActive)
                    Spacer(Modifier.width(6.dp))
                    MockBar(width = 64.dp, height = 5.dp, color = Palette.TextMid.copy(alpha = 0.7f))
                    Spacer(Modifier.weight(1f))
                    repeat(3) { i ->
                        MockBar(width = 12.dp, height = 10.dp, color = Palette.PanelActive)
                        if (i < 2) Spacer(Modifier.width(4.dp))
                    }
                } else {
                    Box(
                        Modifier.size(30.dp).clip(ShapeSmall).background(Palette.PanelHi),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlatIcon(IconKind.Back, Palette.TextHi, Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("demo.rs", color = Palette.TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("● 已保存", color = Palette.Success, fontSize = 9.5.sp)
                    }
                    repeat(3) { i ->
                        FlatIcon(
                            kind = when (i) {
                                0 -> IconKind.Undo
                                1 -> IconKind.Redo
                                else -> IconKind.Save
                            },
                            tint = Palette.TextHi,
                            modifier = Modifier.size(16.dp),
                        )
                        if (i < 2) Spacer(Modifier.width(10.dp))
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 14.dp else 32.dp)
                    .background(Palette.Backdrop)
                    .padding(horizontal = if (compact) 6.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compact) {
                    MockBar(width = 70.dp, height = 8.dp, color = Palette.PanelActive)
                } else {
                    Row(
                        Modifier
                            .clip(ShapeSmall)
                            .background(Palette.PanelHi)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.Success))
                        Spacer(Modifier.width(5.dp))
                        Text("demo.rs", color = Palette.TextHi, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            if (compact) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val colors = listOf(
                        Palette.Purple, tok(3), tok(4),
                        tok(2), Palette.TextMid, tok(2), tok(5),
                    )
                    for (i in 0 until 7) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.width(10.dp).height(4.dp).clip(RoundedCornerShape(1.dp))
                                    .background(Palette.TextLow.copy(alpha = 0.45f)),
                            )
                            Spacer(Modifier.width(7.dp))
                            Box(
                                Modifier.width((28 + ((i * 37) % 56)).dp).height(5.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(colors[i % colors.size].copy(alpha = 0.82f)),
                            )
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.width((18 + ((i * 23) % 40)).dp).height(5.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(Palette.TextMid.copy(alpha = 0.35f)),
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    mockCodeLines.forEachIndexed { idx, tokens ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${idx + 1}",
                                color = Palette.TextLow,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(24.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = buildAnnotatedString {
                                    tokens.forEach { (t, c) ->
                                        val start = length
                                        append(t)
                                        addStyle(SpanStyle(color = c), start, length)
                                    }
                                },
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 17.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 14.dp else 24.dp)
                    .background(Palette.Backdrop)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compact) {
                    MockBar(width = 90.dp, height = 4.dp, color = Palette.TextLow.copy(alpha = 0.5f))
                    Spacer(Modifier.weight(1f))
                    MockBar(width = 40.dp, height = 4.dp, color = Palette.TextLow.copy(alpha = 0.35f))
                } else {
                    Text("Rust · UTF-8 · 行 1，列 1", color = Palette.TextMid, fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    Text("25 行 · 666 字符", color = Palette.TextLow, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun FileManagerMock(compact: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color(0x33070605)))
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 22.dp else 48.dp)
                    .background(Palette.Panel)
                    .padding(horizontal = if (compact) 6.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compact) {
                    MockBar(width = 12.dp, height = 10.dp, color = Palette.PanelActive)
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.weight(1f).height(12.dp).clip(ShapeSmall)
                            .background(Palette.PanelHi).border(1.dp, Palette.Line, ShapeSmall),
                    )
                    Spacer(Modifier.width(6.dp))
                    MockBar(width = 12.dp, height = 10.dp, color = Palette.PanelActive)
                } else {
                    Box(
                        Modifier.size(30.dp).clip(ShapeSmall).background(Palette.PanelHi),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlatIcon(IconKind.Menu, Palette.TextHi, Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(ShapeSmall)
                            .background(Palette.PanelHi)
                            .border(1.dp, Palette.Line, ShapeSmall)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FlatIcon(IconKind.Folder, Palette.TextMid, Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "/storage/emulated/0",
                            color = Palette.TextHi,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(30.dp).clip(ShapeSmall).background(Palette.PanelHi),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlatIcon(IconKind.More, Palette.TextHi, Modifier.size(15.dp))
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
            if (compact) {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    repeat(5) { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(11.dp).clip(ShapeSmall)
                                    .background(if (i < 3) Palette.Warning.copy(alpha = 0.25f) else Palette.Cyan.copy(alpha = 0.2f)),
                            )
                            Spacer(Modifier.width(6.dp))
                            MockBar(width = (58 + ((i * 29) % 62)).dp, height = 5.dp, color = Palette.TextMid.copy(alpha = 0.55f))
                            Spacer(Modifier.weight(1f))
                            MockBar(width = 26.dp, height = 4.dp, color = Palette.TextLow.copy(alpha = 0.35f))
                        }
                    }
                }
            } else {
                val rows = listOf(
                    Triple(IconKind.Folder, "Android", "文件夹 · 6 项"),
                    Triple(IconKind.Folder, "DCIM", "文件夹 · 24 项"),
                    Triple(IconKind.Folder, "Download", "文件夹 · 18 项"),
                    Triple(IconKind.Folder, "Documents", "文件夹 · 9 项"),
                    Triple(IconKind.Folder, "Music", "文件夹 · 12 项"),
                    Triple(IconKind.FileText, "notes.md", "Markdown · 4.2 KB"),
                    Triple(IconKind.FileImage, "endmce.png", "图像 · 512 KB"),
                    Triple(IconKind.FileArchive, "mod.zip", "压缩包 · 8.4 MB"),
                    Triple(IconKind.FileConfig, "config.ini", "Rusted Warfare Shell · 3.1 KB"),
                )
                Column(Modifier.fillMaxWidth().weight(1f)) {
                    rows.forEach { (icon, name, meta) ->
                        Row(
                            Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconBadge(
                                icon = icon,
                                color = if (icon == IconKind.Folder) Palette.Accent else Palette.Cyan,
                                size = 26.dp,
                                iconSize = 14.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, color = Palette.TextHi, fontSize = 12.5.sp)
                                Text(meta, color = Palette.TextLow, fontSize = 9.5.sp)
                            }
                            FlatIcon(IconKind.ChevronRight, Palette.TextLow.copy(alpha = 0.5f), Modifier.size(12.dp))
                        }
                        Box(
                            Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Palette.Line),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaMock(compact: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Palette.Backdrop))
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (compact) 22.dp else 46.dp)
                    .background(Palette.Panel)
                    .padding(horizontal = if (compact) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (compact) {
                    MockBar(width = 12.dp, height = 10.dp, color = Palette.PanelActive)
                    Spacer(Modifier.width(6.dp))
                    MockBar(width = 54.dp, height = 5.dp, color = Palette.TextMid.copy(alpha = 0.7f))
                    Spacer(Modifier.weight(1f))
                    MockBar(width = 28.dp, height = 4.dp, color = Palette.TextLow.copy(alpha = 0.4f))
                } else {
                    Box(
                        Modifier.size(30.dp).clip(ShapeSmall).background(Palette.PanelHi),
                        contentAlignment = Alignment.Center,
                    ) {
                        FlatIcon(IconKind.Back, Palette.TextHi, Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("音频播放器", color = Palette.TextHi, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text("demo.mp3", color = Palette.TextLow, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(if (compact) 54.dp else 148.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF15171B))
                        .border(1.dp, Palette.LineStrong, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!compact) {
                        Box(Modifier.size(118.dp).clip(CircleShape).border(1.dp, Palette.Line, CircleShape))
                        Box(Modifier.size(96.dp).clip(CircleShape).border(1.dp, Palette.Line.copy(alpha = 0.6f), CircleShape))
                    }
                    Box(
                        Modifier
                            .size(if (compact) 20.dp else 52.dp)
                            .clip(CircleShape)
                            .background(Palette.AccentSoft)
                            .border(1.dp, Palette.Accent.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(if (compact) 5.dp else 12.dp)
                                .clip(CircleShape)
                                .background(Palette.Ink),
                        )
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.Panel)
                    .padding(
                        horizontal = if (compact) 8.dp else 14.dp,
                        vertical = if (compact) 5.dp else 12.dp,
                    ),
            ) {
                if (compact) {
                    MockBar(width = 70.dp, height = 5.dp, color = Palette.TextMid.copy(alpha = 0.65f))
                    Spacer(Modifier.height(4.dp))
                    MockBar(width = 110.dp, height = 4.dp, color = Palette.TextLow.copy(alpha = 0.45f))
                    Spacer(Modifier.height(6.dp))
                    MockBar(height = 3.dp, color = Palette.PanelActive)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "endmce_demo.mp3",
                                color = Palette.TextHi,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text("音频 · 3.2 MB · 03:12", color = Palette.TextLow, fontSize = 10.sp)
                        }
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(Palette.Accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            FlatIcon(IconKind.Play, Palette.Ink, Modifier.size(16.dp))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Palette.PanelActive),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(0.36f).height(4.dp)
                                .clip(RoundedCornerShape(2.dp)).background(Palette.Accent),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Text("01:09", color = Palette.TextLow, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.weight(1f))
                        Text("03:12", color = Palette.TextLow, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}
