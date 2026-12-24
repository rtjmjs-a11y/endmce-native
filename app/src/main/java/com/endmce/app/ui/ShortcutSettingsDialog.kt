package com.endmce.app.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState

/** Which button the edit page is working on (null button = a brand new one). */
private data class ShortcutEditRequest(val button: ShortcutButton?, val isNew: Boolean)

/**
 * 设置 → 快捷功能栏：list page (reorder / delete / add / reset) and an edit page
 * (name + tap binding + long-press binding) with a live preview of the final label.
 * Every change is written back through [AppState.updateShortcuts] immediately, so the
 * editor's bottom bar re-renders without leaving this dialog.
 */
@Composable
fun ShortcutSettingsDialog(state: AppState, onDismiss: () -> Unit) {
    var edit by remember { mutableStateOf<ShortcutEditRequest?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    FlatDialog(onDismiss, wide = true) {
        val request = edit
        if (request == null) {
            ShortcutListPage(
                buttons = state.shortcuts,
                onEdit = { edit = ShortcutEditRequest(it, isNew = false) },
                onAdd = { edit = ShortcutEditRequest(null, isNew = true) },
                onMove = { from, to ->
                    val list = state.shortcuts.toMutableList()
                    if (from in list.indices && to in list.indices) {
                        list.add(to, list.removeAt(from))
                        state.updateShortcuts(list)
                    }
                },
                onDelete = { index ->
                    val list = state.shortcuts.toMutableList()
                    if (index in list.indices) {
                        val removed = list.removeAt(index)
                        state.updateShortcuts(list)
                        state.toast("已删除「${displayLabel(removed)}」")
                    }
                },
                onReset = { confirmReset = true },
                onClose = onDismiss,
            )
        } else {
            val current = request.button
            val deleteAction: (() -> Unit)? = if (current == null) {
                null
            } else {
                val handler: () -> Unit = {
                    state.updateShortcuts(state.shortcuts.filterNot { it.id == current.id })
                    state.toast("已删除「${displayLabel(current)}」")
                    edit = null
                }
                handler
            }
            ShortcutEditPage(
                initial = current,
                onCancel = { edit = null },
                onSave = { button ->
                    val list = state.shortcuts.toMutableList()
                    val idx = list.indexOfFirst { it.id == button.id }
                    if (idx >= 0) list[idx] = button else list.add(button)
                    state.updateShortcuts(list)
                    edit = null
                },
                onDelete = deleteAction,
            )
        }
    }

    if (confirmReset) {
        FlatConfirmDialog(
            title = "恢复默认快捷栏",
            message = "当前自定义的 ${state.shortcuts.size} 个按钮会被默认按钮替换。",
            confirmLabel = "恢复默认",
            danger = true,
            onDismiss = { confirmReset = false },
        ) {
            confirmReset = false
            state.resetShortcuts()
        }
    }
}

// ------------------------------------------------------------------ list page

@Composable
private fun ShortcutListPage(
    buttons: List<ShortcutButton>,
    onEdit: (ShortcutButton) -> Unit,
    onAdd: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onDelete: (Int) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    DialogTitle("快捷功能栏")
    Spacer(Modifier.height(4.dp))
    Text(
        text = "点击按钮编辑短按 / 长按，箭头调整顺序；修改立即生效。",
        color = Palette.TextLow,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(10.dp))

    // Live preview — identical to the editor's bottom bar.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ShapeMedium)
            .background(Palette.Ink)
            .border(1.dp, Palette.Line, ShapeMedium)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (buttons.isEmpty()) {
            Text("（空）", color = Palette.TextLow, fontSize = 12.sp)
        } else {
            buttons.forEach { button ->
                ShortcutKey(label = displayLabel(button), onClick = { onEdit(button) })
            }
        }
    }

    Spacer(Modifier.height(10.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 300.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        if (buttons.isEmpty()) {
            Text(
                text = "还没有按钮，点击下方「添加按钮」开始配置。",
                color = Palette.TextLow,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            )
        }
        buttons.forEachIndexed { index, button ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ShapeSmall)
                    .pressable { onEdit(button) }
                    .padding(start = 8.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${index + 1}",
                    color = Palette.TextLow,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(22.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = displayLabel(button),
                        color = Palette.TextHi,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "短按 ${describeBinding(button.short)} · 长按 ${describeBinding(button.long)}",
                        color = Palette.TextLow,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FlatIconButton(
                    icon = IconKind.ArrowUp,
                    description = "上移",
                    tint = Palette.TextMid,
                    enabled = index > 0,
                    size = 30.dp,
                    iconSize = 14.dp,
                ) { onMove(index, index - 1) }
                FlatIconButton(
                    icon = IconKind.ArrowDown,
                    description = "下移",
                    tint = Palette.TextMid,
                    enabled = index < buttons.lastIndex,
                    size = 30.dp,
                    iconSize = 14.dp,
                ) { onMove(index, index + 1) }
                FlatIconButton(
                    icon = IconKind.Trash,
                    description = "删除",
                    tint = Palette.Danger,
                    size = 30.dp,
                    iconSize = 14.dp,
                ) { onDelete(index) }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatTextButton(text = "添加按钮", onClick = onAdd, color = Palette.Accent, filled = true)
        Spacer(Modifier.width(8.dp))
        FlatTextButton(text = "恢复默认", onClick = onReset, color = Palette.TextMid, container = Palette.PanelHi)
        Spacer(Modifier.weight(1f))
        FlatTextButton(text = "完成", onClick = onClose, color = Palette.TextHi, container = Palette.PanelHi)
    }
}

// ------------------------------------------------------------------ edit page

@Composable
private fun ShortcutEditPage(
    initial: ShortcutButton?,
    onCancel: () -> Unit,
    onSave: (ShortcutButton) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val buttonId = remember { initial?.id ?: newShortcutId() }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var shortKind by remember {
        mutableStateOf(
            if (initial?.short?.kind == ShortcutBinding.KIND_ACTION) {
                ShortcutBinding.KIND_ACTION
            } else {
                ShortcutBinding.KIND_TEXT
            },
        )
    }
    var shortValue by remember { mutableStateOf(initial?.short?.value ?: "") }
    var longKind by remember {
        mutableStateOf(
            initial?.long?.kind?.takeIf { it != ShortcutBinding.KIND_NONE } ?: ShortcutBinding.KIND_NONE,
        )
    }
    var longValue by remember { mutableStateOf(initial?.long?.value ?: "") }

    val shortBinding = ShortcutBinding.of(shortKind, shortValue)
    val longBinding = ShortcutBinding.of(longKind, longValue)
    val draft = ShortcutButton(buttonId, name.trim(), shortBinding, longBinding)
    val canSave = !shortBinding.isNone || !longBinding.isNone

    DialogTitle(if (initial == null) "添加按钮" else "编辑按钮")
    Spacer(Modifier.height(10.dp))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 400.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        // ---- preview (final label as it appears on the bar)
        SectionLabel("预览")
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ShapeMedium)
                .background(Palette.Ink)
                .border(1.dp, Palette.Line, ShapeMedium)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShortcutKey(label = displayLabel(draft), onClick = {})
            Spacer(Modifier.width(10.dp))
            Text(
                text = "短按 ${describeBinding(shortBinding)}\n长按 ${describeBinding(longBinding)}",
                color = Palette.TextLow,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))
        SectionLabel("显示名称")
        Spacer(Modifier.height(6.dp))
        ShortcutTextField(
            value = name,
            hint = "留空则显示按钮输入",
            onValueChange = { name = it },
        )

        Spacer(Modifier.height(12.dp))
        SectionLabel("短按")
        Spacer(Modifier.height(6.dp))
        BindingEditor(
            allowNone = false,
            kind = shortKind,
            value = shortValue,
            onKindChange = { kind ->
                val prev = shortKind
                shortKind = kind
                shortValue = coerceValue(prev, kind, shortValue)
            },
            onValueChange = { shortValue = it },
        )

        Spacer(Modifier.height(12.dp))
        SectionLabel("长按")
        Spacer(Modifier.height(6.dp))
        BindingEditor(
            allowNone = true,
            kind = longKind,
            value = longValue,
            onKindChange = { kind ->
                val prev = longKind
                longKind = kind
                longValue = coerceValue(prev, kind, longValue)
            },
            onValueChange = { longValue = it },
        )

        if (!canSave) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "短按与长按至少需要设置一项",
                color = Palette.Danger,
                fontSize = 10.5.sp,
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onDelete != null) {
            FlatTextButton(text = "删除", onClick = onDelete, color = Palette.Danger, container = Palette.PanelHi)
        }
        Spacer(Modifier.weight(1f))
        FlatTextButton(text = "取消", onClick = onCancel, color = Palette.TextHi, container = Palette.PanelHi)
        Spacer(Modifier.width(8.dp))
        FlatTextButton(
            text = "保存",
            onClick = { onSave(draft) },
            color = Palette.Accent,
            filled = true,
            enabled = canSave,
        )
    }
}

/** Keep the stored value usable when the user switches the binding kind. */
private fun coerceValue(prevKind: String, kind: String, value: String): String = when (kind) {
    ShortcutBinding.KIND_ACTION ->
        if (ShortcutActions.isAction(value)) value else ShortcutActions.all.first().id
    ShortcutBinding.KIND_TEXT ->
        // Leaving the action picker: the action id is not text, drop it.
        if (prevKind == ShortcutBinding.KIND_ACTION) "" else value
    else -> ""
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = Palette.TextLow,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Kind chips + the matching text field / action picker. */
@Composable
private fun BindingEditor(
    allowNone: Boolean,
    kind: String,
    value: String,
    onKindChange: (String) -> Unit,
    onValueChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (allowNone) {
            FlatChip(
                text = "无",
                selected = kind == ShortcutBinding.KIND_NONE,
                mono = false,
                onClick = { onKindChange(ShortcutBinding.KIND_NONE) },
            )
        }
        FlatChip(
            text = "文本",
            selected = kind == ShortcutBinding.KIND_TEXT,
            mono = false,
            onClick = { onKindChange(ShortcutBinding.KIND_TEXT) },
        )
        FlatChip(
            text = "行为",
            selected = kind == ShortcutBinding.KIND_ACTION,
            mono = false,
            onClick = { onKindChange(ShortcutBinding.KIND_ACTION) },
        )
    }
    if (kind == ShortcutBinding.KIND_TEXT) {
        Spacer(Modifier.height(6.dp))
        ShortcutTextField(
            value = value,
            hint = "输入要插入的文本（任意字符）",
            onValueChange = onValueChange,
        )
        Spacer(Modifier.height(6.dp))
        SymbolRow(onPick = { onValueChange(value + it) }, onClear = { onValueChange("") })
    } else if (kind == ShortcutBinding.KIND_ACTION) {
        Spacer(Modifier.height(6.dp))
        ActionPicker(selectedId = value, onPick = onValueChange)
    }
}

@Composable
private fun ShortcutTextField(
    value: String,
    hint: String,
    onValueChange: (String) -> Unit,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(
            color = Palette.TextHi,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
        ),
        cursorBrush = SolidColor(Palette.Accent),
        modifier = Modifier.fillMaxWidth(),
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
                    Text(hint, color = Palette.TextLow, fontSize = 13.sp)
                }
                inner()
            }
        },
    )
}

/** Quick symbol keys so brackets / operators do not need the IME symbol page. */
@Composable
private fun SymbolRow(onPick: (String) -> Unit, onClear: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        FlatChip(text = "清空", mono = false, onClick = onClear)
        (ShortcutBarDefaults.pairs + ShortcutBarDefaults.symbols).forEach { symbol ->
            FlatChip(text = visibleText(symbol), onClick = { onPick(symbol) })
        }
    }
}

@Composable
private fun ActionPicker(selectedId: String, onPick: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 168.dp)
            .clip(ShapeMedium)
            .background(Palette.Ink)
            .border(1.dp, Palette.Line, ShapeMedium)
            .verticalScroll(rememberScrollState()),
    ) {
        ShortcutActions.all.forEach { action ->
            val selected = action.id == selectedId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (selected) Palette.AccentSoft else Color.Transparent)
                    .pressable { onPick(action.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = action.name,
                    color = if (selected) Palette.Accent else Palette.TextHi,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = action.label,
                    color = if (selected) Palette.Accent else Palette.TextLow,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}
