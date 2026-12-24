package com.endmce.app.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Right-side quick panel opened by swiping from the right edge of the editor.
 * Shows the built-in default-assembled code table (assets/rw_codes.tsv) with a
 * search box matching code, translation, description and type.
 */
@Composable
fun CodeTablePanel(onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val all = remember { RwCompletion.allItems() }
    val filtered = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            all
        } else {
            all.filter {
                it.code.lowercase().contains(q) ||
                    it.trans.lowercase().contains(q) ||
                    it.desc.lowercase().contains(q) ||
                    it.type.lowercase().contains(q)
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(328.dp)
            // 侧栏贴屏幕右边：可见的是朝内（左侧）的柔和投影。
            .softBottomShadow(RectangleShape, elevation = 16.dp, strong = true)
            .background(Palette.Panel)
            .border(1.dp, Palette.Line),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlatIcon(IconKind.Language, Palette.Accent, Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "代码表",
                color = Palette.TextHi,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${filtered.size} 条",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f),
            )
            FlatIconButton(
                icon = IconKind.Close,
                description = "关闭代码表侧栏",
                size = 36.dp,
                iconSize = 15.dp,
                onClick = onClose,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(36.dp),
                factory = { ctx ->
                    EditText(ctx).apply {
                        val d = resources.displayMetrics.density
                        background = GradientDrawable().apply {
                            setColor(Palette.Ink.toArgb())
                            cornerRadius = 8f * d
                            setStroke((1f * d).toInt().coerceAtLeast(1), Palette.Line.toArgb())
                        }
                        setTextColor(Palette.TextHi.toArgb())
                        setHintTextColor(Palette.TextLow.toArgb())
                        hint = "搜索代码 / 翻译 / 描述…"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        typeface = Typeface.MONOSPACE
                        isSingleLine = true
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                        setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0)
                        gravity = Gravity.CENTER_VERTICAL
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                            override fun afterTextChanged(s: Editable?) {
                                val t = s?.toString() ?: ""
                                if (t != query) query = t
                            }
                        })
                    }
                },
                update = { edit ->
                    val current = edit.text?.toString() ?: ""
                    if (current != query) {
                        edit.setText(query)
                        edit.setSelection(query.length)
                    }
                },
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("没有匹配项", color = Palette.TextLow, fontSize = 12.5.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(filtered, key = { it.kind + "|" + it.code }) { item ->
                    CodeTableRow(item)
                }
                item(key = "ct-footer") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun CodeTableRow(item: RwItem) {
    val isSection = item.kind == "s"
    val codeColor = when (item.kind) {
        "s" -> Palette.Accent
        "e" -> Palette.Purple
        "v" -> Palette.Cyan
        else -> Palette.TextHi
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSection) Palette.AccentSoft.copy(alpha = 0.35f) else Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.code,
                color = codeColor,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (isSection) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.type.isNotEmpty() && !isSection) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = item.type,
                    color = Palette.TextLow,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
        }
        if (item.trans.isNotEmpty()) {
            Text(
                text = item.trans,
                color = Palette.TextMid,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.desc.isNotEmpty() && !isSection) {
            Text(
                text = item.desc,
                color = Palette.TextLow,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line.copy(alpha = 0.55f)))
}
