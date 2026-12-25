package com.endmce.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * RW 单位代码 / ini 校验错误面板 —— 悬浮在编辑区右下角的扁平小卡片（ZCode zai-dark）。
 *
 *  - 仅在 [issues] 非空且 [visible] 为真时出现（出现 / 消失带 180ms 淡入 + 轻微上滑，克制不抢焦点）；
 *  - 默认展开：标题栏「代码检查」+ 红色错误数徽标 + 收起按钮，下面是错误列表
 *    （最多约 4 行可视、可滚动），点击某条回调 [onIssueClick] 由调用方跳转定位；
 *  - 带 [RwIssue.fix] 的条目（目前只有「缺少基础单位代码」）在行尾多一枚强调色「填充」小芯片：
 *    点它回调 [onIssueFix] 由调用方一键补齐，且**不会**同时触发整行的跳转（芯片与可点区域
 *    是并列的兄弟节点，不嵌套，天然不会双触发）；
 *  - 折叠后只剩一枚小胶囊「代码检查 · N 错误」，不遮挡代码，点一下再展开；
 *  - 展开 / 折叠的宽高变化由 `animateContentSize` 过渡，箭头旋转 200ms。
 *
 * 尺寸走「小一档」的紧凑档（宽 ≤244dp / 列表 ≤108dp / 标题 30dp / 胶囊 28dp / 行字号 11sp），
 * 只占右下角一小块，不与「待填入」面板抢位置。调用方用 [visible] 让位（例如待填入面板
 * 出现时传 false），面板会带 140ms 淡出 / 180ms 淡入，不会闪一下。
 *
 * 放置方式（调用方）：
 * ```
 * Box(Modifier.fillMaxSize()) {
 *     RwDiagnosticsPanel(issues, onIssueClick = { ... }, modifier = Modifier.align(Alignment.BottomEnd))
 * }
 * ```
 * 组件自身已经留出 [SoftShadowRoom] 的外边距（投影会画到圆角之外），调用方不用再垫边距。
 *
 * 注意：[RwIssue.line] 是 0-based，这里显示成与编辑器行号栏一致的 1-based（`L12`）。
 */
@Composable
fun RwDiagnosticsPanel(
    issues: List<RwIssue>,
    onIssueClick: (RwIssue) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onIssueFix: (RwIssue) -> Unit = {},
) {
    // 记住最近一次非空列表：issues 变空时面板在淡出动画里仍然显示原内容，避免闪一下「0」。
    val lastNonEmpty = remember { mutableStateOf(issues) }
    SideEffect {
        if (issues.isNotEmpty() && issues !== lastNonEmpty.value) lastNonEmpty.value = issues
    }
    val shown = if (issues.isNotEmpty()) issues else lastNonEmpty.value

    // 展开 / 折叠状态（本地保存；放在 AnimatedVisibility 之外，列表清空再出现时不会被重置）。
    var expanded by remember { mutableStateOf(true) }

    AnimatedVisibility(
        visible = visible && issues.isNotEmpty(),
        enter = fadeIn(animationSpec = tween(180, easing = FastOutSlowInEasing)) +
            slideInVertically(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                initialOffsetY = { it / 5 },
            ),
        exit = fadeOut(animationSpec = tween(140)),
        modifier = modifier.padding(SoftShadowRoom),
    ) {
        BoxWithConstraints {
            // 小屏自适应：不超过可用宽度，常规封顶 244dp。
            val available = if (constraints.hasBoundedWidth) maxWidth else PanelMaxWidth
            val panelWidth = available
                .coerceAtMost(PanelMaxWidth)
                .coerceAtLeast(minOf(PanelMinWidth, available))

            Column(
                modifier = Modifier
                    .then(if (expanded) Modifier.width(panelWidth) else Modifier)
                    .animateContentSize(animationSpec = tween(220, easing = FastOutSlowInEasing))
                    // 投影必须写在 clip 之前（画在圆角之外），与 endpix / 对话框同一套柔和底部阴影。
                    .softBottomShadow(ShapeLarge, elevation = 14.dp, strong = true)
                    .clip(ShapeLarge)
                    .background(Palette.Panel)
                    .border(1.dp, Palette.Line, ShapeLarge),
            ) {
                RwDiagnosticsHeader(
                    count = shown.size,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                )
                if (expanded) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Line))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = ListMaxHeight),
                        contentPadding = PaddingValues(vertical = 3.dp),
                    ) {
                        // 不给 key：相同的行 / 消息会重复出现，按顺序逐条显示即可。
                        itemsIndexed(shown) { _, issue ->
                            RwIssueRow(
                                issue = issue,
                                onClick = { onIssueClick(issue) },
                                onFix = if (issue.fix != null) {
                                    { onIssueFix(issue) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 标题栏（展开时 30dp，折叠时是一枚 28dp 小胶囊）。整条可点，右侧箭头是明确的折叠 / 展开按钮。 */
@Composable
private fun RwDiagnosticsHeader(
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else -90f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "rwDiagnosticsChevron",
    )
    Row(
        modifier = Modifier
            .then(if (expanded) Modifier.fillMaxWidth() else Modifier)
            .height(if (expanded) HeaderHeight else CapsuleHeight)
            .background(Palette.PanelHi)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = Palette.TextHi.copy(alpha = 0.16f)),
                onClick = onToggle,
            )
            .padding(start = 8.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(IconKind.Info, Palette.Danger, size = 16.dp, iconSize = 11.dp)
        Spacer(Modifier.width(6.dp))
        Crossfade(
            targetState = expanded,
            animationSpec = tween(160),
            label = "rwDiagnosticsTitle",
        ) { isExpanded ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "代码检查",
                    color = Palette.TextHi,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(5.dp))
                if (isExpanded) {
                    RwIssueCountBadge(count)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "·", color = Palette.TextLow, fontSize = 11.sp, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = count.toString(),
                            color = Palette.Danger,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(text = "错误", color = Palette.TextMid, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        if (expanded) Spacer(Modifier.weight(1f)) else Spacer(Modifier.width(3.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(ShapeSmall)
                .pressable(onClick = onToggle)
                .semantics {
                    contentDescription = if (expanded) "收起代码检查" else "展开代码检查"
                },
            contentAlignment = Alignment.Center,
        ) {
            FlatIcon(
                kind = IconKind.ChevronRight,
                tint = Palette.TextMid,
                modifier = Modifier
                    .size(11.dp)
                    .graphicsLayer { rotationZ = chevronRotation },
            )
        }
    }
}

/** 红色错误数量徽标：16% 红色底 + 同色等宽数字（ZCode 扁平徽标语言，不用实心块）。 */
@Composable
private fun RwIssueCountBadge(count: Int) {
    Box(
        modifier = Modifier
            .clip(ShapeSmall)
            .background(Palette.DangerSoft)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = count.toString(),
            color = Palette.Danger,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * 单条错误：左侧等宽行号（红色小标），右侧错误描述；按压只有底色变化 + 淡涟漪，不做缩放。
 *
 * [onFix] 非空时（[RwIssue.fix] != null）行尾追加一枚强调色「填充」小芯片。可点区域（跳转）与
 * 芯片是并列的兄弟节点而不是嵌套的 clickable —— 点芯片只会回调 [onFix]，绝不会同时触发
 * 整行的 [onClick]（不依赖嵌套手势的消耗顺序，行为确定）。
 */
@Composable
private fun RwIssueRow(
    issue: RwIssue,
    onClick: () -> Unit,
    onFix: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val rowBackground by animateColorAsState(
        targetValue = if (pressed) Palette.PanelActive else Color.Transparent,
        animationSpec = tween(110),
        label = "rwIssueRowBg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(ShapeSmall)
                .background(rowBackground)
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(color = Palette.TextHi.copy(alpha = 0.18f)),
                    onClick = onClick,
                )
                .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(ShapeSmall)
                    .background(Palette.DangerSoft)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    // RwIssue.line 是 0-based，这里与编辑器行号栏一致显示 1-based。
                    text = "L${issue.line.coerceAtLeast(0) + 1}",
                    color = Palette.Danger,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = issue.message.ifBlank { "未知错误" },
                color = Palette.TextHi,
                fontSize = 11.sp,
                lineHeight = 14.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(3.dp))
            FlatIcon(IconKind.ChevronRight, Palette.TextLow, Modifier.size(10.dp))
        }
        if (onFix != null) {
            Spacer(Modifier.width(3.dp))
            RwIssueFixChip(onClick = onFix)
        }
    }
}

/**
 * 强调色「填充」小芯片（扁平：18% 强调色底 + 中性描边 + 强调色字，按压走 [pressable] 的轻微缩放）。
 * 固定在行尾，不随消息长短移动；消息区用 weight 吃掉剩余宽度并按需省略。
 */
@Composable
private fun RwIssueFixChip(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(ShapeSmall)
            .background(Palette.AccentSoft)
            .border(1.dp, Palette.LineStrong, ShapeSmall)
            .pressable(onClick = onClick)
            .semantics { contentDescription = "填充缺失的基础单位代码" }
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(IconKind.Plus, Palette.Accent, Modifier.size(9.dp))
        Spacer(Modifier.width(3.dp))
        Text(
            text = "填充",
            color = Palette.Accent,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private val PanelMinWidth: Dp = 168.dp
private val PanelMaxWidth: Dp = 244.dp
private val ListMaxHeight: Dp = 108.dp
private val HeaderHeight: Dp = 30.dp
private val CapsuleHeight: Dp = 28.dp
