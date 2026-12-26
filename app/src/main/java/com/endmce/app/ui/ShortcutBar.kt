package com.endmce.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Configurable bottom shortcut bar (editor accessory bar).
 *
 * Every button carries two independent bindings — [ShortcutButton.short] for a
 * tap and [ShortcutButton.long] for a long press. A binding is either nothing,
 * a literal text that gets inserted, or one of the built-in [ShortcutActions].
 *
 * The list is persisted by `AppState` as JSON under the `shortcutBar` pref key
 * (see [ShortcutCodec]); the default list reproduces the historical hard-coded bar.
 */

/** What a tap / long press of a shortcut button does. */
data class ShortcutBinding(val kind: String, val value: String) {

    /** True when the binding has no input at all (kind `none` or an empty value). */
    val isNone: Boolean
        get() = when (kind) {
            KIND_TEXT, KIND_ACTION -> value.isEmpty()
            else -> true
        }

    companion object {
        const val KIND_NONE = "none"
        const val KIND_TEXT = "text"
        const val KIND_ACTION = "action"

        val None = ShortcutBinding(KIND_NONE, "")

        fun text(value: String): ShortcutBinding =
            if (value.isEmpty()) None else ShortcutBinding(KIND_TEXT, value)

        fun action(id: String): ShortcutBinding =
            if (id.isEmpty()) None else ShortcutBinding(KIND_ACTION, id)

        /** Normalising constructor used by the codec and the settings editor. */
        fun of(kind: String, value: String): ShortcutBinding = when (kind) {
            KIND_TEXT -> text(value)
            KIND_ACTION -> action(value)
            else -> None
        }
    }
}

/** One button of the bottom shortcut bar. */
data class ShortcutButton(
    val id: String,
    val name: String = "",
    val short: ShortcutBinding = ShortcutBinding.None,
    val long: ShortcutBinding = ShortcutBinding.None,
)

/** A built-in behaviour a shortcut button can be bound to. */
data class ShortcutAction(val id: String, val name: String, val label: String)

/**
 * Built-in behaviours. Ids are the contract with the dispatcher in `EditorScreen`
 * (`runShortcutAction`) — keep them in sync when adding entries.
 */
object ShortcutActions {
    val all: List<ShortcutAction> = listOf(
        ShortcutAction("tab", "插入 Tab", "Tab"),
        ShortcutAction("newline", "换行", "↵"),
        ShortcutAction("paste", "粘贴", "粘贴"),
        ShortcutAction("copy", "复制", "复制"),
        ShortcutAction("cut", "剪切", "剪切"),
        ShortcutAction("select_all", "全选", "全选"),
        ShortcutAction("undo", "撤销", "撤销"),
        ShortcutAction("redo", "重做", "重做"),
        ShortcutAction("left", "光标左移", "←"),
        ShortcutAction("right", "光标右移", "→"),
        ShortcutAction("up", "光标上移", "↑"),
        ShortcutAction("down", "光标下移", "↓"),
        ShortcutAction("line_start", "行首", "行首"),
        ShortcutAction("line_end", "行尾", "行尾"),
        ShortcutAction("backspace", "退格", "⌫"),
        ShortcutAction("delete_forward", "前删", "⌦"),
        ShortcutAction("save", "保存", "保存"),
        ShortcutAction("find", "查找", "查找"),
        ShortcutAction("goto_line", "跳转到行", "行号"),
        ShortcutAction("code_table", "代码表", "代码表"),
        ShortcutAction("font_size", "字体大小", "字号"),
        ShortcutAction("rw_completion", "模组代码补全开关", "补全"),
        ShortcutAction("rw_assist", "待输入面板开关", "待输入"),
        ShortcutAction("rw_diagnostics", "报错提示开关", "报错"),
    )

    private val index: Map<String, ShortcutAction> = all.associateBy { it.id }

    fun find(id: String): ShortcutAction? = index[id]

    fun isAction(id: String): Boolean = index.containsKey(id)
}

/** The historical bottom bar, now expressed as data. */
object ShortcutBarDefaults {
    /** Symbol pairs inserted with the cursor moved between the two halves. */
    val pairs: List<String> = listOf("{}", "()", "[]", "<>", "\"\"", "''")

    val symbols: List<String> = listOf(
        ";", ":", "=", "+", "-", "/", "*", "#", "_", ".", ",", "!", "?", "@", "$", "&", "|", "%", "~",
    )

    /** The three text-mode on/off toggles (补全 / 待输入 / 报错提示). */
    fun toggles(): List<ShortcutButton> = listOf(
        ShortcutButton("d_rw_completion", short = ShortcutBinding.action("rw_completion")),
        ShortcutButton("d_rw_assist", short = ShortcutBinding.action("rw_assist")),
        ShortcutButton("d_rw_diagnostics", short = ShortcutBinding.action("rw_diagnostics")),
    )

    fun defaults(): List<ShortcutButton> {
        val out = ArrayList<ShortcutButton>(11 + pairs.size + symbols.size)
        out.addAll(toggles())
        out.add(ShortcutButton("d_tab", short = ShortcutBinding.action("tab")))
        out.add(ShortcutButton("d_paste", short = ShortcutBinding.action("paste")))
        out.add(ShortcutButton("d_left", short = ShortcutBinding.action("left")))
        out.add(ShortcutButton("d_right", short = ShortcutBinding.action("right")))
        out.add(ShortcutButton("d_up", short = ShortcutBinding.action("up")))
        out.add(ShortcutButton("d_down", short = ShortcutBinding.action("down")))
        pairs.forEachIndexed { i, s -> out.add(ShortcutButton("d_pair_$i", short = ShortcutBinding.text(s))) }
        symbols.forEachIndexed { i, s -> out.add(ShortcutButton("d_sym_$i", short = ShortcutBinding.text(s))) }
        return out
    }
}

/** Unique id for a button created in the settings editor. */
fun newShortcutId(): String = "s_" + UUID.randomUUID().toString().replace("-", "").take(8)

/** Control characters shown as glyphs so a label never breaks the bar layout. */
fun visibleText(value: String): String = value
    .replace("\r\n", "↵")
    .replace('\n', '↵')
    .replace('\r', '↵')
    .replace('\t', '⇥')

/** Label of a single binding, or null when the binding has no input. */
fun bindingLabel(binding: ShortcutBinding): String? = when {
    binding.isNone -> null
    binding.kind == ShortcutBinding.KIND_TEXT -> visibleText(binding.value)
    else -> ShortcutActions.find(binding.value)?.label
}

/**
 * Text shown on the button: the custom name when set, otherwise the input of
 * the tap binding, then the long-press binding, and finally a neutral fallback.
 */
fun displayLabel(button: ShortcutButton): String {
    if (button.name.isNotBlank()) return button.name
    bindingLabel(button.short)?.let { return it }
    bindingLabel(button.long)?.let { return it }
    return "按键"
}

/** One-line human readable summary used by the settings list. */
fun describeBinding(binding: ShortcutBinding): String = when {
    binding.isNone -> "无"
    binding.kind == ShortcutBinding.KIND_TEXT -> {
        val shown = visibleText(binding.value).let { if (it.length > 14) it.take(14) + "…" else it }
        "文本「$shown」"
    }
    else -> ShortcutActions.find(binding.value)?.let { "行为 · ${it.name}" } ?: "未知行为"
}

/** Text that must be inserted with the caret moved back between the two halves. */
fun isPairToken(text: String): Boolean {
    if (text.length != 2) return false
    val a = text[0]
    val b = text[1]
    return (a == '(' && b == ')') ||
        (a == '[' && b == ']') ||
        (a == '{' && b == '}') ||
        (a == '<' && b == '>') ||
        (a == '"' && b == '"') ||
        (a == '\'' && b == '\'')
}

/** JSON persistence (org.json, no extra dependencies). */
object ShortcutCodec {
    const val PREF_KEY = "shortcutBar"

    fun encode(list: List<ShortcutButton>): String {
        val arr = JSONArray()
        for (b in list) {
            val o = JSONObject()
            o.put("id", b.id)
            o.put("name", b.name)
            o.put("short", bindingJson(b.short))
            o.put("long", bindingJson(b.long))
            arr.put(o)
        }
        return arr.toString()
    }

    /**
     * Returns null when there is no stored data or the stored data is damaged
     * (the caller then falls back to the default bar). An empty array is a valid
     * user choice and decodes to an empty list.
     */
    fun decode(text: String?): List<ShortcutButton>? {
        if (text.isNullOrBlank()) return null
        return try {
            val arr = JSONArray(text)
            val out = ArrayList<ShortcutButton>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    ShortcutButton(
                        id = o.optString("id").ifEmpty { newShortcutId() },
                        name = o.optString("name"),
                        short = binding(o.optJSONObject("short")),
                        long = binding(o.optJSONObject("long")),
                    ),
                )
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    private fun bindingJson(b: ShortcutBinding): JSONObject {
        val o = JSONObject()
        o.put("kind", if (b.isNone) ShortcutBinding.KIND_NONE else b.kind)
        o.put("value", if (b.isNone) "" else b.value)
        return o
    }

    private fun binding(o: JSONObject?): ShortcutBinding {
        if (o == null) return ShortcutBinding.None
        return ShortcutBinding.of(o.optString("kind"), o.optString("value"))
    }
}

/**
 * One key of the bottom shortcut bar: 32dp high, flat [Palette.PanelHi] chip with
 * a monospace label. A long press gives haptic feedback and never fires [onClick].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShortcutKey(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
        label = "shortcutKeyScale",
    )
    val view = LocalView.current
    val longClick = onLongClick
    val longHandler: (() -> Unit)? = if (longClick == null) {
        null
    } else {
        val handler: () -> Unit = {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            longClick()
        }
        handler
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(32.dp)
            .widthIn(max = 132.dp)
            .softBottomShadow(ShapeSmall, elevation = 5.dp)
            .clip(ShapeSmall)
            .background(
                when (active) {
                    true -> Palette.Accent.copy(alpha = 0.18f)
                    false -> Palette.Ink
                    else -> Palette.PanelHi
                },
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(color = Palette.TextHi.copy(alpha = 0.24f)),
                onClick = onClick,
                onLongClick = longHandler,
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active == false) Palette.TextLow else Palette.TextHi,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
