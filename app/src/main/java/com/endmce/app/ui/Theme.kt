package com.endmce.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * ZCode style ("zai-dark" token set), restored after the gold experiment:
 * neutral zinc surfaces (#161616 background / #202020 panel / #2b2b2b card-input),
 * white-alpha hairlines and hovers, a single white-grey accent (#e6e6e6) plus the
 * terminal semantic colours (green / orange / red / violet / cyan), rounded
 * 6–12dp corners and system sans + monospace typography.
 *
 * The surfaces keep a little alpha (panel 85% / card 90%) so the animated
 * astrolabe background in `AstrolabeTheme.kt` still breathes through panels,
 * bars and dialogs without hurting text contrast.
 */
object Palette {
    val Ink = Color(0xFF161616)          // --color-background
    val Panel = Color(0xD9202020)        // --color-header / --color-panel (85% over the background)
    val PanelHi = Color(0xE62B2B2B)      // --color-card / --color-popover / --color-input (90%)
    val PanelActive = Color(0xFF363636)  // popover hover
    val Line = Color(0x1AFFFFFF)         // --color-border (white 10%)
    val LineStrong = Color(0x26FFFFFF)   // --color-border-hover (white 15%)
    val Hover = Color(0x0DFFFFFF)        // --color-hover (white 5%)
    val Selected = Color(0x1AFFFFFF)     // --color-selected (white 10%)

    val TextHi = Color(0xFFE5E5E5)       // --color-foreground
    val TextMid = Color(0xFFADADAD)      // muted text
    val TextLow = Color(0xFF747474)      // subtlest text

    val Accent = Color(0xFFE6E6E6)       // white-grey accent (focus / links / active)
    val AccentSoft = Color(0x29E6E6E6)   // 16% white-grey tint
    val Danger = Color(0xFFFF5C5C)
    val DangerSoft = Color(0x29FF5C5C)
    val Success = Color(0xFF46BF72)
    val Mint = Success                   // legacy alias used by saved-state dots
    val Warning = Color(0xFFFF8A30)
    val Purple = Color(0xFFA888F2)
    val Cyan = Color(0xFF42C8C8)

    /** Translucent scrim for full-screen roots laid over the animated star field. */
    val Backdrop = Color(0x8C161616)     // 55%
    /** Denser scrim for the code area — the star field only hints through. */
    val BackdropSoft = Color(0xCC161616) // 80%

    // Syntax colours (token kinds 1..13, see endmce-core TokenKind).
    // Mapped from ZCode's terminal / trajectory palette.
    val TokenColors: IntArray = intArrayOf(
        0xFFE5E5E5.toInt(), // 0 plain
        0xFFA888F2.toInt(), // 1 keyword   (bright magenta)
        0xFF80BEFF.toInt(), // 2 type      (bright blue)
        0xFFFFB26B.toInt(), // 3 function  (bright yellow)
        0xFF87D9A4.toInt(), // 4 string    (bright green)
        0xFFFF8A30.toInt(), // 5 number    (orange)
        0xFF6E6E6E.toInt(), // 6 comment   (grey)
        0xFF8EE5E5.toInt(), // 7 operator  (bright cyan)
        0xFFC4C4C4.toInt(), // 8 punctuation
        0xFFF99F9F.toInt(), // 9 constant  (soft red)
        0xFFF78FB3.toInt(), // 10 attribute (pink)
        0xFFFF7B7B.toInt(), // 11 tag      (red)
        0xFF80BEFF.toInt(), // 12 heading  (blue)
        0xFF8EE5E5.toInt(), // 13 property (cyan)
    )

    // Rusted Warfare Shell (`.Rw_Shell.mtsx`) dark-theme colours, exactly as MT Manager.
    val RwText = Color(0xFFA9B7C6)
    val RwTokenColors: IntArray = intArrayOf(
        0xFFA9B7C6.toInt(), // 0 plain / default
        0xFFC17C41.toInt(), // 1 keyword
        0xFFC17C41.toInt(), // 2 type      → funName
        0xFFF6C87B.toInt(), // 3 function  → funDefName
        0xFF6A8759.toInt(), // 4 string
        0xFF6897BB.toInt(), // 5 number
        0xFF808080.toInt(), // 6 comment
        0xFFA9B7C6.toInt(), // 7 operator
        0xFFA9B7C6.toInt(), // 8 punctuation
        0xFFFF4040.toInt(), // 9 constant  → errors (#!, bold italic underline)
        0xFFA9B7C6.toInt(), // 10 attribute
        0xFFFF4040.toInt(), // 11 tag      → error (unmatched paren)
        0xFFA9B7C6.toInt(), // 12 heading  → wai (bold italic)
        0xFF8195B7.toInt(), // 13 property → variable
        0xFFFFFFFF.toInt(), // 14 colour literal (paint overridden per token)
    )
}

/** Rounded-corner scale aligned with ZCode's --radius-sm/md/lg/xl tokens. */
val ShapeSmall = RoundedCornerShape(6.dp)
val ShapeMedium = RoundedCornerShape(8.dp)
val ShapeLarge = RoundedCornerShape(12.dp)

/**
 * Clickable with a subtle white ripple so every press gives immediate visual
 * feedback (pair it with clip(Shape...) to keep the ripple inside rounded corners).
 */
fun Modifier.pressable(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
        label = "pressScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = ripple(color = Palette.TextHi.copy(alpha = 0.24f)),
            enabled = enabled,
            onClick = onClick,
        )
}

/** Flat icon button — colour feedback only, no ripple or elevation. */
@Composable
fun FlatIconButton(
    icon: IconKind,
    description: String,
    tint: Color = Palette.TextHi,
    enabled: Boolean = true,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .softBottomShadow(ShapeMedium, elevation = 6.dp)
            .clip(ShapeMedium)
            .pressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        FlatIcon(
            kind = icon,
            tint = if (enabled) tint else Palette.TextLow.copy(alpha = 0.5f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Rounded chip with optional monospace label (e.g. the "Aa" case toggle). */
@Composable
fun FlatChip(
    text: String,
    selected: Boolean = false,
    mono: Boolean = true,
    enabled: Boolean = true,
    accent: Color = Palette.Accent,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .softBottomShadow(ShapeSmall, elevation = 5.dp)
            .clip(ShapeSmall)
            .background(if (selected) accent.copy(alpha = 0.18f) else Palette.PanelHi)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                !enabled -> Palette.TextLow
                selected -> accent
                else -> Palette.TextMid
            },
            fontSize = 12.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * Rounded tinted badge with a short mono label (file types).
 * ZCode-style: 16% colour fill + saturated text instead of a solid block.
 */
@Composable
fun TypeBadge(label: String, color: Color, size: Dp = 32.dp, textSize: Int = 10) {
    Box(
        modifier = Modifier
            .size(size)
            .softBottomShadow(ShapeMedium, elevation = 4.dp)
            .clip(ShapeMedium)
            .background(color.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = textSize.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** Flat colour-tinted square with a hand-drawn monochrome glyph (file type / status). */
@Composable
fun IconBadge(
    icon: IconKind,
    color: Color,
    size: Dp = 32.dp,
    iconSize: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .softBottomShadow(ShapeMedium, elevation = 4.dp)
            .clip(ShapeMedium)
            .background(color.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        FlatIcon(icon, color, Modifier.size(iconSize))
    }
}

/** File-type badge using the flat category glyph (image / video / audio / apk / unknown …). */
@Composable
fun FileTypeBadge(name: String, size: Dp = 32.dp, iconSize: Dp = 18.dp, modifier: Modifier = Modifier) {
    val info = fileTypeInfo(name)
    IconBadge(info.icon, info.color, size = size, iconSize = iconSize, modifier = modifier)
}

@Composable
fun BrandWordmark(modifier: Modifier = Modifier, small: Boolean = false) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlatIcon(
            kind = IconKind.Logo,
            tint = Palette.Accent,
            modifier = Modifier.size(if (small) 18.dp else 26.dp),
        )
        Spacer(Modifier.size(if (small) 6.dp else 8.dp))
        BasicText(
            text = "endmce",
            style = TextStyle(
                color = Palette.TextHi,
                fontSize = if (small) 15.sp else 20.sp,
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp,
            ),
        )
    }
}
