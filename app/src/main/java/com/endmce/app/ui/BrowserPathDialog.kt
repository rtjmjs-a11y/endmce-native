package com.endmce.app.ui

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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import kotlinx.coroutines.delay

/**
 * 「跳转到路径」弹窗：点击顶栏路径时打开。
 *
 * 输入绝对 / 相对路径、`~` 工作区或 `zip!/内部路径` 后回车或点「跳转」；
 * 失败时在输入框下方内联显示红色错误并保持弹窗打开（[AppState.jumpToPath] 不 toast）。
 */
@Composable
fun BrowserPathJumpDialog(state: AppState, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(state.activeDirLabel()) }
    var error by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val ready = value.isNotBlank()

    LaunchedEffect(Unit) {
        delay(120)
        try {
            focusRequester.requestFocus()
            keyboard?.show()
        } catch (e: Exception) {
            // 焦点只是锦上添花，不是必需。
        }
    }

    fun submit() {
        if (!ready) {
            error = "请输入路径"
            return
        }
        val err = state.jumpToPath(value)
        if (err == null) onDismiss() else error = err
    }

    FlatDialog(onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                icon = IconKind.GotoLine,
                color = Palette.Accent,
                size = 34.dp,
                iconSize = 19.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                DialogTitle("跳转到路径")
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "当前  ${state.activeDirLabel()}",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        BasicTextField(
            value = value,
            onValueChange = {
                value = it
                error = null
            },
            singleLine = true,
            textStyle = TextStyle(
                color = Palette.TextHi,
                fontSize = 14.5.sp,
                fontFamily = FontFamily.Monospace,
            ),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ShapeMedium)
                        .background(Palette.Ink)
                        .border(
                            1.dp,
                            when {
                                error != null -> Palette.Danger
                                focused || value.isNotEmpty() -> Palette.Accent
                                else -> Palette.Line
                            },
                            ShapeMedium,
                        )
                        .padding(start = 12.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) {
                            Text(
                                text = "输入绝对路径，如 /storage/emulated/0/Download",
                                color = Palette.TextLow,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                    if (value.isNotEmpty()) {
                        FlatIconButton(
                            icon = IconKind.Close,
                            description = "清除输入",
                            tint = Palette.TextLow,
                            size = 28.dp,
                            iconSize = 13.dp,
                            onClick = {
                                value = ""
                                error = null
                            },
                        )
                    }
                }
            },
        )
        val err = error
        if (err != null) {
            Spacer(Modifier.height(7.dp))
            Text(
                text = err,
                color = Palette.Danger,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = "支持绝对路径、相对路径、~ 工作区与 zip!/内部路径",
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
                text = "跳转",
                onClick = { submit() },
                accent = Palette.Accent,
                filled = true,
                enabled = ready,
                fontSize = 13,
            )
        }
    }
}
