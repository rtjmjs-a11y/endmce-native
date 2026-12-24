package com.endmce.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 分组菜单（zai-dark 扁平风格）。
 *
 * 与 [FlatMenuDialog] 同一套行样式与投影规格（16dp strong 底部柔和阴影），
 * 区别在于：
 *  - 条目按 [MenuGroup] 分组，组间用 1px 白色 10% 分隔线代替「一长串同级条目」；
 *  - 条目可带 [MenuEntry.submenu]，点开后在本对话框内切到二级页（带返回标题行），
 *    系统返回键先回到一级再关闭对话框，避免顶层菜单堆满低频操作。
 */
data class MenuGroup(val items: List<MenuEntry>)

data class MenuEntry(
    val label: String,
    val icon: IconKind? = null,
    val trailing: String? = null,
    /** 尾部读数用强调蓝（用于「开 / 关」这类状态值）。 */
    val trailingAccent: Boolean = false,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    /** 非空时该行是二级菜单入口（右侧显示 › 箭头），[onClick] 不会被调用。 */
    val submenu: List<MenuGroup>? = null,
    val onClick: () -> Unit = {},
)

@Composable
fun FlatGroupMenuDialog(
    title: String?,
    groups: List<MenuGroup>,
    onDismiss: () -> Unit,
) {
    var opened by remember { mutableStateOf<MenuEntry?>(null) }

    // 菜单面板沿用 FlatMenuDialog 的投影规格：elevation 16dp + strong（maxAlpha 0.70）。
    FlatDialog(
        onDismiss = { if (opened != null) opened = null else onDismiss() },
        shadowElevation = 16.dp,
        strongShadow = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(tween(180, easing = FastOutSlowInEasing)),
        ) {
            AnimatedContent(
                targetState = opened,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(110)) },
                label = "menuPage",
            ) { entry ->
                Column(Modifier.fillMaxWidth()) {
                    val page = entry?.submenu ?: groups
                    if (entry != null) {
                        // 二级页：整行可点的返回标题（‹ 更多）。
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ShapeSmall)
                                .pressable { opened = null }
                                .padding(vertical = 7.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FlatIcon(IconKind.Back, Palette.TextMid, Modifier.size(15.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = entry.label.removeSuffix("…"),
                                color = Palette.TextHi,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Default,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    } else if (title != null) {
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

                    page.forEachIndexed { index, group ->
                        if (index > 0) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp)
                                    .height(1.dp)
                                    .background(Palette.Line),
                            )
                        }
                        group.items.forEach { item ->
                            MenuRow(
                                entry = item,
                                onClick = {
                                    if (item.submenu != null) {
                                        opened = item
                                    } else {
                                        onDismiss()
                                        item.onClick()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun MenuRow(entry: MenuEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ShapeSmall)
            .pressable(enabled = entry.enabled, onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry.icon != null) {
            FlatIcon(
                kind = entry.icon,
                tint = when {
                    entry.danger -> Palette.Danger
                    entry.enabled -> Palette.TextMid
                    else -> Palette.TextLow
                },
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = entry.label,
            color = when {
                !entry.enabled -> Palette.TextLow
                entry.danger -> Palette.Danger
                else -> Palette.TextHi
            },
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Default,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.trailing != null) {
            Text(
                text = entry.trailing,
                color = if (entry.trailingAccent && entry.enabled) Palette.Accent else Palette.TextLow,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
        if (entry.submenu != null) {
            Spacer(Modifier.width(6.dp))
            FlatIcon(IconKind.ChevronRight, Palette.TextLow, Modifier.size(14.dp))
        }
    }
}
