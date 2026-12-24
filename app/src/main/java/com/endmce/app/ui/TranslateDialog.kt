package com.endmce.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.TranslateHub
import kotlinx.coroutines.CancellationException

/**
 * Selected-text translation dialog: auto-detects the source language, lets the
 * user pick a target, calls TranslateHub (free keyless providers with fallback)
 * and offers copy / replace-selection actions.
 */
@Composable
fun TranslateDialog(
    source: String,
    onDismiss: () -> Unit,
    onReplace: (String) -> Unit,
) {
    val context = LocalContext.current
    var target by remember(source) { mutableStateOf(TranslateHub.suggestTarget(source)) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var result by remember { mutableStateOf<TranslateHub.Result?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val detected = remember(source) { TranslateHub.detectLanguage(source) }

    LaunchedEffect(source, target, retry) {
        loading = true
        error = null
        result = null
        try {
            result = TranslateHub.translate(source, target)
        } catch (t: Throwable) {
            if (t !is CancellationException) {
                error = t.message ?: "翻译失败，请稍后重试"
            }
        } finally {
            loading = false
        }
    }

    FlatDialog(onDismiss = onDismiss, wide = true) {
        // Header
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(IconKind.Language, Palette.Accent, size = 34.dp, iconSize = 19.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "翻译选中文字",
                    color = Palette.TextHi,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "检测为 ${TranslateHub.labelOf(detected)} · 免费接口自动回退",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭翻译",
                tint = Palette.TextMid,
                size = 34.dp,
                iconSize = 16.dp,
                onClick = onDismiss,
            )
        }
        Spacer(Modifier.height(12.dp))

        // Target language chips
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "译为",
                color = Palette.TextLow,
                fontSize = 11.5.sp,
            )
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TranslateHub.targets.forEach { t ->
                    FlatChip(
                        text = t.label,
                        selected = t.code == target,
                        mono = false,
                        onClick = { if (t.code != target) target = t.code },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // Source text
        Text(
            text = "原文 · ${source.length} 字符",
            color = Palette.TextLow,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 96.dp)
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 11.dp, vertical = 9.dp),
        ) {
            Text(
                text = source,
                color = Palette.TextMid,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 18.sp,
            )
        }
        Spacer(Modifier.height(12.dp))

        // Result header
        val res = result
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "译文",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
            )
            if (res != null) {
                Spacer(Modifier.width(7.dp))
                Box(
                    modifier = Modifier
                        .clip(ShapeSmall)
                        .background(Palette.Success.copy(alpha = 0.15f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = res.provider,
                        color = Palette.Success,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (loading) {
                Text(
                    text = "翻译中…",
                    color = Palette.Accent,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Spacer(Modifier.height(5.dp))

        // Result body: loading / error / translated text
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 132.dp, max = 300.dp)
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium),
        ) {
            when {
                loading -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(
                        color = Palette.Accent,
                        strokeWidth = 2.2.dp,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "正在请求免费翻译接口…",
                        color = Palette.TextMid,
                        fontSize = 12.sp,
                    )
                }
                error != null -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconBadge(IconKind.FileUnknown, Palette.Danger, size = 40.dp, iconSize = 22.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "翻译失败",
                        color = Palette.TextHi,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = error ?: "",
                        color = Palette.TextMid,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                    FlatTextButton(
                        text = "重试",
                        onClick = { retry += 1 },
                        color = Palette.Accent,
                        filled = true,
                    )
                }
                res != null -> Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = res.text,
                            color = Palette.TextHi,
                            fontSize = 13.5.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        // Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatTextButton(
                text = "复制译文",
                onClick = {
                    val text = res?.text
                    if (!text.isNullOrEmpty()) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("endmce-translation", text))
                        Toast.makeText(context, "已复制译文", Toast.LENGTH_SHORT).show()
                    }
                },
                color = Palette.TextHi,
                enabled = res != null,
                container = Palette.PanelHi,
            )
            Spacer(Modifier.width(8.dp))
            FlatTextButton(
                text = "替换选中",
                onClick = { res?.let { onReplace(it.text) } },
                color = Palette.Accent,
                enabled = res != null,
                filled = true,
            )
        }
    }
}
