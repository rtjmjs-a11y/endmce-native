package com.endmce.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import kotlinx.coroutines.delay

/**
 * Bottom action bar of the file manager: 后退 / 前进 / 上一级 on the left,
 * 新建文件 / 新建文件夹 on the right.
 *
 * Navigation buttons mirror the folder history exposed by [AppState] and fade to
 * a clearly disabled look when there is nothing to go to; the two creation
 * buttons are always available and act on the current target directory.
 */
@Composable
fun FileBrowserBottomBar(
    state: AppState,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Palette.Panel)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomAction(
                icon = IconKind.ArrowLeft,
                label = "后退",
                description = "后退到上一个目录",
                enabled = state.canGoBack,
                onClick = { state.goBackDir() },
                modifier = Modifier.weight(1f),
            )
            BottomAction(
                icon = IconKind.ArrowRight,
                label = "前进",
                description = "前进到下一个目录",
                enabled = state.canGoForward,
                onClick = { state.goForwardDir() },
                modifier = Modifier.weight(1f),
            )
            BottomAction(
                icon = IconKind.Up,
                label = "上一级",
                description = "打开上一级目录",
                enabled = state.canGoUp,
                onClick = { state.goUpDir() },
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(30.dp)
                    .background(Palette.Line),
            )
            BottomAction(
                icon = IconKind.NewFile,
                label = "新建文件",
                description = "在当前位置新建文件",
                enabled = true,
                primary = true,
                onClick = onNewFile,
                modifier = Modifier.weight(1f),
            )
            BottomAction(
                icon = IconKind.NewFolder,
                label = "新建文件夹",
                description = "在当前位置新建文件夹",
                enabled = true,
                primary = true,
                onClick = onNewFolder,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** One bottom-bar key: flat icon tile + small label, spring press, dimmed when disabled. */
@Composable
private fun BottomAction(
    icon: IconKind,
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val alpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.34f,
        animationSpec = tween(180),
        label = "bottomActionAlpha",
    )
    Column(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .clip(ShapeMedium)
            .pressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .softBottomShadow(ShapeMedium, elevation = 5.dp)
                .clip(ShapeMedium)
                .background(if (primary) Palette.AccentSoft else Palette.PanelHi),
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(
                kind = icon,
                tint = if (primary) Palette.Accent else Palette.TextHi,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = if (primary) Palette.TextHi else Palette.TextMid,
            fontSize = 10.5.sp,
            fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Create-file / create-folder dialog. The name is passed through untouched
 * (any extension, several suffixes or none at all — no automatic `.txt`), the
 * confirm key stays disabled until something is typed.
 */
@Composable
fun NewEntryDialog(
    isFolder: Boolean,
    location: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val ready = value.isNotBlank()
    LaunchedEffect(Unit) {
        delay(120)
        try {
            focusRequester.requestFocus()
        } catch (e: Exception) {
            // Focus is a nicety, not a requirement.
        }
    }

    FlatDialog(onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                icon = if (isFolder) IconKind.NewFolder else IconKind.NewFile,
                color = Palette.Accent,
                size = 34.dp,
                iconSize = 19.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                DialogTitle(if (isFolder) "新建文件夹" else "新建文件")
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "位置  $location",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ready) onConfirm(value) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeMedium)
                        .background(Palette.Ink)
                        .border(1.dp, if (ready) Palette.LineStrong else Palette.Line, ShapeMedium)
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = if (isFolder) {
                                "文件夹名，如 assets"
                            } else {
                                "任意文件名，如 main.rs / tank.ini / mod.rwmod"
                            },
                            color = Palette.TextLow,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = if (isFolder) {
                "在当前位置创建文件夹"
            } else {
                "支持任意扩展名：可多后缀（data.tar.gz）或无后缀（README）"
            },
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton("取消", onDismiss, Palette.TextHi, container = Palette.PanelHi)
            Spacer(Modifier.width(8.dp))
            FlatPillButton(
                text = "创建",
                onClick = { if (ready) onConfirm(value) },
                accent = Palette.Accent,
                filled = true,
                enabled = ready,
                fontSize = 13,
            )
        }
    }
}
