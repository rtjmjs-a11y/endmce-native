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
 * "Astrolabe gold" token set (black + antique gold, monochrome and flat):
 * near-black warm surfaces, gold hairlines, cream/gold text and a single gold
 * accent, plus the warm semantic colours. Surfaces other than [Ink] carry a
 * little alpha so the animated star field in `AstrolabeTheme.kt` can breathe
 * through panels, bars and dialogs without hurting text contrast.
 */
object Palette {
    val Ink = Color(0xFF070605)          // page background / dark-on-gold text
    val Panel = Color(0xD90E0C0A)        // warm black panel, 85%
    val PanelHi = Color(0xE61A1611)      // card / input, 90%
    val PanelActive = Color(0xFF261F15)  // pressed / hover surface
    val Line = Color(0x24E7CF9B)         // gold hairline 14%
    val LineStrong = Color(0x38E7CF9B)   // gold hairline 22%
    val Hover = Color(0x14E7CF9B)        // gold 8%
    val Selected = Color(0x1FE7CF9B)     // gold 12%

    val TextHi = Color(0xFFF2E4C4)       // cream
    val TextMid = Color(0xFFC7B183)      // muted gold
    val TextLow = Color(0xFF8A7752)      // dim bronze

    val Accent = Color(0xFFD9B56A)       // main gold
    val AccentSoft = Color(0x2ED9B56A)   // gold 18%
    val Danger = Color(0xFFD97A66)       // soft coral
    val DangerSoft = Color(0x29D97A66)
    val Success = Color(0xFFB9A85E)      // olive gold
    val Mint = Success                   // legacy alias used by saved-state dots
    val Warning = Color(0xFFE0A050)      // amber
    val Purple = Color(0xFFC4A77A)       // sand
    val Cyan = Color(0xFF9DAE8C)         // sage

    /** Translucent scrim for full-screen roots laid over the animated star field. */
    val Backdrop = Color(0x8C070605)     // 55%
    /** Denser scrim for the code area — the star field only hints through. */
    val BackdropSoft = Color(0xCC070605) // 80%

    // Syntax colours (token kinds 1..13, see endmce-core TokenKind).
    // Monochrome gold / cream layers, like an engraved astrolabe manuscript.
    val TokenColors: IntArray = intArrayOf(
        0xFFF2E4C4.toInt(), // 0 plain      cream
        0xFFE3C27C.toInt(), // 1 keyword    bright gold
        0xFFD9B56A.toInt(), // 2 type       gold
        0xFFC9A45C.toInt(), // 3 function   deep gold
        0xFFF4E6C0.toInt(), // 4 string     pale gold
        0xFFE0A050.toInt(), // 5 number     amber
        0xFF6E5F45.toInt(), // 6 comment    dim bronze
        0xFFD9B56A.toInt(), // 7 operator   gold
        0xFFB8A47C.toInt(), // 8 punctuation warm grey-gold
        0xFFE8B98A.toInt(), // 9 constant   copper
        0xFFD8B8A0.toInt(), // 10 attribute rose sand
        0xFFE07A60.toInt(), // 11 tag       coral
        0xFFE7CF9B.toInt(), // 12 heading   light gold
        0xFFC4B48A.toInt(), // 13 property  sand
    )
}

/** Rounded-corner scale aligned with ZCode's --radius-sm/md/lg/xl tokens. */
val ShapeSmall = RoundedCornerShape(6.dp)
val ShapeMedium = RoundedCornerShape(8.dp)
val ShapeLarge = RoundedCornerShape(12.dp)

/**
 * Clickable with a subtle gold ripple so every press gives immediate visual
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
