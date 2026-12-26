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
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Right-side quick panel opened by swiping from the right edge of the editor.
 *
 * The built-in code table (assets/rw_codes.tsv) is shown as collapsible category
 * sections: 21 `[section]` groups in code-table order followed by the three
 * 「通用」 groups (logic expressions / special values / unscoped keys). Everything
 * starts collapsed so one screen can scan every category; tapping a header focuses
 * that category: its header is pinned at the top and only its keys are listed
 * below, hiding the other categories until the header is tapped again / 返回全部分类
 * / system back. Typing in the search box switches to a flat filtered view where
 * every matching group is expanded automatically.
 */

/** One visible row of the panel list (headers and expanded keys are flattened). */
private sealed class CodeTableRow(val key: String) {
    class Header(
        val group: RwCatalogGroup,
        val expanded: Boolean,
        val shownCount: Int,
    ) : CodeTableRow("g:" + group.id)

    class Code(
        val item: RwItem,
        groupId: String,
        index: Int,
    ) : CodeTableRow("i:$groupId:${item.kind}:${item.code}:$index")

    class Empty(groupId: String) : CodeTableRow("n:$groupId")

    class Label(val text: String, id: String) : CodeTableRow("l:$id")
}

/** Header hint, with the parts that only repeat title / subtitle removed. */
private fun usefulHint(group: RwCatalogGroup): String {
    val hint = group.hint.trim()
    if (hint.isEmpty()) return ""
    val stripped = hint
        .replace(group.title, "", ignoreCase = true)
        .replace(group.subtitle, "", ignoreCase = true)
        .trim()
        .trim('/', ' ', '·', ',', '、', '|')
    return if (stripped.length >= 2) stripped else ""
}

private fun itemMatches(item: RwItem, q: String): Boolean =
    item.code.lowercase().contains(q) ||
        item.trans.lowercase().contains(q) ||
        item.desc.lowercase().contains(q) ||
        item.type.lowercase().contains(q) ||
        item.scope.lowercase().contains(q)

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun CodeTablePanel(onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val groups = remember { RwCompletion.catalogGroups() }
    val totalCount = remember { groups.sumOf { it.items.size } }
    // Manual search-mode collapse state per group id; empty = all expanded.
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    // Non-search focus: the expanded category pinned at the top, other categories hidden.
    var focusedGroup by remember { mutableStateOf<String?>(null) }

    val q = query.trim().lowercase()
    val searching = q.isNotEmpty()

    // 查询变化（输入 / 清空）都回到自动状态：搜索态全部展开，清空后回到分类总览。
    LaunchedEffect(q) {
        expanded.clear()
        focusedGroup = null
    }
    BackHandler(enabled = !searching && focusedGroup != null) { focusedGroup = null }

    // 搜索：分类标题命中 → 保留整组；否则只保留命中的代码行。
    val matched = remember(groups, q) {
        if (q.isEmpty()) {
            groups.map { it to it.items }
        } else {
            groups.mapNotNull { group ->
                val titleHit = group.title.lowercase().contains(q) ||
                    group.subtitle.lowercase().contains(q) ||
                    group.hint.lowercase().contains(q)
                if (titleHit) {
                    group to group.items
                } else {
                    val hits = group.items.filter { itemMatches(it, q) }
                    if (hits.isEmpty()) null else group to hits
                }
            }
        }
    }
    val matchedCount = matched.sumOf { it.second.size }

    // 扁平化可见行（不嵌套 LazyColumn）；搜索态默认全部展开，仍可手动收起。
    // 非搜索态展开某个分类时只显示该分类（分类头置顶）+ 其代码行。
    val focusId = if (searching) null else focusedGroup
    val rows = ArrayList<CodeTableRow>(matched.size + matchedCount)
    var globalLabelAdded = false
    for ((group, items) in matched) {
        if (focusId != null && group.id != focusId) continue
        if (group.isGlobal && !globalLabelAdded && focusId == null) {
            globalLabelAdded = true
            rows.add(CodeTableRow.Label("通用 · 所有节均可使用", "global"))
        }
        val isOpen = if (searching) (expanded[group.id] ?: true) else focusId == group.id
        rows.add(CodeTableRow.Header(group, isOpen, items.size))
        if (isOpen) {
            if (items.isEmpty()) {
                rows.add(CodeTableRow.Empty(group.id))
            } else {
                items.forEachIndexed { index, item ->
                    rows.add(CodeTableRow.Code(item, group.id, index))
                }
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
            if (!searching && focusedGroup != null) {
                Text(
                    text = "← 返回全部分类",
                    color = Palette.Accent,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(color = Palette.TextHi.copy(alpha = 0.20f)),
                        ) { focusedGroup = null }
                        .padding(vertical = 6.dp),
                )
            } else {
                Text(
                    text = if (searching) "$matchedCount 条" else "${groups.size} 分类 · $totalCount 条",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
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
                        hint = "搜索分类 / 代码 / 翻译 / 描述…"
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
        if (matched.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("没有匹配项", color = Palette.TextLow, fontSize = 12.5.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(rows, key = { it.key }) { row ->
                    Box(
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(160, easing = FastOutSlowInEasing),
                            placementSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            fadeOutSpec = tween(110),
                        ),
                    ) {
                        when (row) {
                            is CodeTableRow.Header -> CodeTableGroupHeader(
                                group = row.group,
                                expanded = row.expanded,
                                shownCount = row.shownCount,
                                onToggle = {
                                    if (searching) {
                                        expanded[row.group.id] = !row.expanded
                                    } else {
                                        focusedGroup = if (focusedGroup == row.group.id) null else row.group.id
                                    }
                                },
                            )
                            is CodeTableRow.Code -> CodeTableItemRow(row.item)
                            is CodeTableRow.Empty -> CodeTableEmptyNote()
                            is CodeTableRow.Label -> CodeTableSectionLabel(row.text)
                        }
                    }
                }
                item(key = "ct-footer") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

/** 分类头：展开箭头 + `[section]` + 中文名 + 条数（第二行仅在有额外说明时出现）。 */
@Composable
private fun CodeTableGroupHeader(
    group: RwCatalogGroup,
    expanded: Boolean,
    shownCount: Int,
    onToggle: () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = tween(160),
        label = "codeTableChevron",
    )
    val hint = remember(group) { usefulHint(group) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (expanded) Palette.PanelHi.copy(alpha = 0.55f) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = Palette.TextHi.copy(alpha = 0.20f)),
                onClick = onToggle,
            )
            .padding(start = 6.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlatIcon(
                kind = IconKind.ChevronRight,
                tint = if (expanded) Palette.Accent else Palette.TextLow,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = rotation },
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = group.title,
                color = if (group.isGlobal) Palette.TextHi else Palette.Accent,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = group.subtitle,
                color = Palette.TextMid,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "$shownCount",
                color = if (shownCount == 0) Palette.TextLow.copy(alpha = 0.6f) else Palette.TextLow,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
        if (hint.isNotEmpty()) {
            Text(
                text = hint,
                color = Palette.TextLow,
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 19.dp, top = 2.dp),
            )
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line.copy(alpha = 0.7f)))
}

/** 展开后的代码行（缩进在分类头之下）。 */
@Composable
private fun CodeTableItemRow(item: RwItem, indent: Dp = 16.dp) {
    val codeColor = when (item.kind) {
        "s" -> Palette.Accent
        "e" -> Palette.Purple
        "v" -> Palette.Cyan
        else -> Palette.TextHi
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent, end = 12.dp, top = 5.dp, bottom = 5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.code,
                color = codeColor,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.type.isNotEmpty()) {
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
        if (item.desc.isNotEmpty()) {
            Text(
                text = item.desc,
                color = Palette.TextLow,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line.copy(alpha = 0.35f)))
}

/** 空分类（如 template_NAME / comment_NAME）展开后的提示行。 */
@Composable
private fun CodeTableEmptyNote() {
    Text(
        text = "（本节没有独立代码键）",
        color = Palette.TextLow,
        fontSize = 11.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 26.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    )
    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line.copy(alpha = 0.35f)))
}

/** 通用分类前的细分隔标题。 */
@Composable
private fun CodeTableSectionLabel(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 9.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = Palette.TextLow,
            fontSize = 10.sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(Palette.Line),
        )
    }
}
