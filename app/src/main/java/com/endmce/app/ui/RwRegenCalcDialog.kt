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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Two-way recovery-speed converter opened from the 「换算」 chip of the 「待输入」 panel.
 *
 * Entering either the per-second amount or the INI per-tick value immediately fills in the
 * other side; 「填入字段」 writes the INI value (每秒 ÷ 60, per RW 1.15 source) into the line.
 */
@Composable
fun RwRegenCalcDialog(
    info: RwFieldInfo,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val field = RwRegenCalc.fieldByKey(info.key)
    if (field == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val initialIni = RwRegenCalc.parseNumber(info.currentValue)
    var iniText by remember(info.key, info.currentValue) {
        mutableStateOf(if (initialIni != null) info.currentValue.trim() else "")
    }
    var perSecText by remember(info.key, info.currentValue) {
        mutableStateOf(initialIni?.let { RwRegenCalc.fmt(RwRegenCalc.iniToPerSecond(it)) } ?: "")
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(140)
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    fun updateFromIni(text: String) {
        iniText = text.take(28)
        val v = RwRegenCalc.parseNumber(iniText)
        perSecText = if (v != null) RwRegenCalc.fmt(RwRegenCalc.iniToPerSecond(v)) else ""
    }

    fun updateFromPerSec(text: String) {
        perSecText = text.take(28)
        val v = RwRegenCalc.parseNumber(perSecText)
        iniText = if (v != null) RwRegenCalc.fmt(RwRegenCalc.perSecondToIni(v)) else ""
    }

    val iniVal = RwRegenCalc.parseNumber(iniText)
    val perSecVal = RwRegenCalc.parseNumber(perSecText)

    FlatDialog(onDismiss) {
        DialogTitle("恢复速度换算")
        Spacer(Modifier.height(4.dp))
        Text(
            text = "${info.key} · ${field.title}",
            color = Palette.TextMid,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(13.dp))
        Text(field.inputLabel, color = Palette.TextMid, fontSize = 11.5.sp)
        Spacer(Modifier.height(5.dp))
        CalcInputBox(
            value = perSecText,
            onValueChange = ::updateFromPerSec,
            placeholder = "例如 15",
            focusRequester = focusRequester,
        )
        Spacer(Modifier.height(10.dp))
        Text("INI 每帧值（游戏每帧累加）", color = Palette.TextMid, fontSize = 11.5.sp)
        Spacer(Modifier.height(5.dp))
        CalcInputBox(
            value = iniText,
            onValueChange = ::updateFromIni,
            placeholder = "例如 0.25",
        )
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text("换算结果", color = Palette.TextLow, fontSize = 10.5.sp)
            Spacer(Modifier.height(4.dp))
            if (iniVal != null && perSecVal != null) {
                Text(
                    text = "每秒恢复 ${RwRegenCalc.fmt(perSecVal)} ${field.unit}",
                    color = Palette.Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "每分钟 ${RwRegenCalc.fmt(perSecVal * 60f)} ${field.unit} · INI 每帧 ${RwRegenCalc.fmt(iniVal)}",
                    color = Palette.TextHi,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            } else {
                Text(
                    text = if (iniText.isBlank() && perSecText.isBlank()) "输入任意一侧数值自动换算" else "请输入有效数字",
                    color = Palette.TextMid,
                    fontSize = 12.sp,
                )
            }
        }
        Spacer(Modifier.height(11.dp))
        Text(
            text = field.sourceNote,
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "源码 60 帧/秒（InGameEngine 每帧 16.666666ms）：每秒恢复 = INI × 60，INI = 每秒恢复 ÷ 60",
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton("取消", onDismiss, Palette.TextHi, container = Palette.PanelHi)
            Spacer(Modifier.width(8.dp))
            FlatTextButton(
                text = "填入字段",
                onClick = {
                    val v = iniVal
                    if (v != null) onApply(RwRegenCalc.fmt(v))
                },
                color = Palette.Accent,
                enabled = iniVal != null,
                filled = true,
            )
        }
    }
}

@Composable
private fun CalcInputBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    focusRequester: FocusRequester? = null,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = TextStyle(
            color = Palette.TextHi,
            fontSize = 14.5.sp,
            fontFamily = FontFamily.Monospace,
        ),
        cursorBrush = SolidColor(Palette.Accent),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeMedium)
                    .background(Palette.Ink)
                    .border(1.dp, Palette.Line, ShapeMedium)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (value.isEmpty()) {
                    Text(placeholder, color = Palette.TextLow, fontSize = 13.sp)
                }
                inner()
            }
        },
    )
}
