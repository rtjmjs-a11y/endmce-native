package com.endmce.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

@Composable
fun FlatDialog(
    onDismiss: () -> Unit,
    wide: Boolean = false,
    shadowElevation: Dp = 8.dp,
    strongShadow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(closing) {
        if (closing) {
            delay(150)
            onDismiss()
        }
    }
    Dialog(
        onDismissRequest = { if (!closing) closing = true },
        properties = DialogProperties(usePlatformDefaultWidth = !wide),
    ) {
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val open = shown && !closing
        val scale by animateFloatAsState(
            targetValue = if (open) 1f else if (closing) 0.92f else 0.84f,
            animationSpec = if (closing) tween(150, easing = FastOutSlowInEasing)
            else spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
            label = "dialogScale",
        )
        val alpha by animateFloatAsState(
            targetValue = if (open) 1f else 0f,
            animationSpec = tween(if (closing) 150 else 210, easing = FastOutSlowInEasing),
            label = "dialogAlpha",
        )
        val rise by animateFloatAsState(
            targetValue = if (open) 0f else if (closing) 14f else 28f,
            animationSpec = if (closing) tween(150, easing = FastOutSlowInEasing)
            else spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
            label = "dialogRise",
        )
        val columnModifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                translationY = rise * density
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            }
            // 投影必须写在 clip 之前（画在圆角之外）；外面再留出 SoftShadowRoom，
            // 否则 Dialog 窗口会把外扩的投影切掉。
            .softBottomShadow(ShapeLarge, elevation = shadowElevation, strong = strongShadow)
            .clip(ShapeLarge)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line, ShapeLarge)
            .padding(18.dp)
        if (wide) {
            Box(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(modifier = columnModifier.widthIn(max = 560.dp), content = content)
            }
        } else {
            Box(modifier = Modifier.padding(SoftShadowRoom)) {
                Column(modifier = columnModifier, content = content)
            }
        }
    }
}

@Composable
fun FlatTextButton(
    text: String,
    onClick: () -> Unit,
    color: Color = Palette.TextHi,
    enabled: Boolean = true,
    filled: Boolean = false,
    container: Color = Palette.PanelHi,
) {
    Box(
        modifier = Modifier
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .background(if (filled) color else container)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> Palette.TextLow
                filled -> Palette.Ink
                else -> color
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Default,
        )
    }
}

@Composable
fun DialogTitle(text: String) {
    Text(
        text = text,
        color = Palette.TextHi,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = FontFamily.Default,
    )
}

@Composable
fun FlatInputDialog(
    title: String,
    initial: String = "",
    hint: String = "",
    note: String? = null,
    confirmLabel: String = "确定",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(120)
        try {
            focusRequester.requestFocus()
        } catch (e: Exception) {
            // Focus is a nicety, not a requirement.
        }
    }
    FlatDialog(onDismiss) {
        DialogTitle(title)
        if (!note.isNullOrEmpty()) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = note,
                color = Palette.TextLow,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        BasicTextField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            textStyle = TextStyle(
                color = Palette.TextHi,
                fontSize = 14.5.sp,
                fontFamily = FontFamily.Monospace,
            ),
            cursorBrush = SolidColor(Palette.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeMedium)
                        .background(Palette.Ink)
                        .border(1.dp, Palette.Line, ShapeMedium)
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                ) {
                    if (value.isEmpty() && hint.isNotEmpty()) {
                        Text(hint, color = Palette.TextLow, fontSize = 13.5.sp)
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton("取消", onDismiss, Palette.TextHi, container = Palette.PanelHi)
            Spacer(Modifier.width(8.dp))
            FlatTextButton(confirmLabel, { onConfirm(value) }, Palette.Accent, filled = true)
        }
    }
}

@Composable
fun FlatConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "确定",
    danger: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    FlatDialog(onDismiss) {
        DialogTitle(title)
        Spacer(Modifier.height(10.dp))
        Text(
            text = message,
            color = Palette.TextMid,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton("取消", onDismiss, Palette.TextHi, container = Palette.PanelHi)
            Spacer(Modifier.width(8.dp))
            FlatTextButton(
                text = confirmLabel,
                onClick = onConfirm,
                color = if (danger) Palette.Danger else Palette.Accent,
                filled = true,
            )
        }
    }
}

data class MenuItem(
    val label: String,
    val icon: IconKind? = null,
    val trailing: String? = null,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
fun FlatMenuDialog(
    title: String?,
    items: List<MenuItem>,
    onDismiss: () -> Unit,
) {
    // 菜单面板贴近 endpix 子菜单的投影规格：elevation 16dp + strong（maxAlpha 0.70）。
    FlatDialog(onDismiss, shadowElevation = 16.dp, strongShadow = true) {
        if (title != null) {
            Text(
                text = title,
                color = Palette.TextMid,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
        }
        Column(Modifier.fillMaxWidth()) {
            items.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeSmall)
                        .pressable(enabled = item.enabled) {
                            onDismiss()
                            item.onClick()
                        }
                        .padding(vertical = 11.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.icon != null) {
                        FlatIcon(
                            kind = item.icon,
                            tint = when {
                                item.danger -> Palette.Danger
                                item.enabled -> Palette.TextMid
                                else -> Palette.TextLow
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(
                        text = item.label,
                        color = when {
                            !item.enabled -> Palette.TextLow
                            item.danger -> Palette.Danger
                            else -> Palette.TextHi
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Default,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    if (item.trailing != null) {
                        Text(
                            text = item.trailing,
                            color = Palette.TextLow,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
fun LanguageDialog(
    languages: List<Pair<String, String>>,
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    FlatDialog(onDismiss) {
        DialogTitle("选择语言")
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            languages.forEach { (id, name) ->
                val selected = id == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeSmall)
                        .background(if (selected) Palette.PanelHi else Color.Transparent)
                        .pressable { onPick(id) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(languageColor(id)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = name,
                        color = Palette.TextHi,
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = id,
                        color = if (selected) Palette.Accent else Palette.TextLow,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FlatTextButton("关闭", onDismiss, Palette.TextHi, container = Palette.PanelHi)
        }
    }
}

@Composable
fun AboutDialog(coreVersion: String, onDismiss: () -> Unit) {
    FlatDialog(onDismiss) {
        BrandWordmark()
        Spacer(Modifier.height(6.dp))
        Text(
            text = "end Modular code editor",
            color = Palette.TextMid,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = "版本 pn1 · 内核 endmce-core v$coreVersion\n" +
                "文本引擎 rope · 增量语法高亮 · UTF-16 统一偏移\n" +
                "Rust 内核 + JNI 异常边界 + 单元测试\n" +
                "遵循 PolyForm Noncommercial 1.0.0 许可",
            color = Palette.TextMid,
            fontSize = 12.5.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            FlatTextButton("关闭", onDismiss, Palette.Accent, filled = true)
        }
    }
}
