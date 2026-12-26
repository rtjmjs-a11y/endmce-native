package com.endmce.app.ui

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Helpers for Rusted Warfare INI color literals (`#RRGGBB` / `#AARRGGBB`).
 *
 * Rendering rules in the RW Shell editor:
 *  - the literal is drawn in its own colour with a matching underline;
 *  - when the colour is too close to the dark editor background (e.g. mid-grey
 *    or near-black, contrast < 5:1), a light grey-white chip (#E6E6E6) is drawn
 *    behind the hex code and the glyph colour is composited over that chip so
 *    the text stays readable.
 */
object RwColorCode {
    const val EDITOR_BG_RGB = 0x161616
    const val LIGHT_CHIP_RGB = 0xE6E6E6
    /** Contrast ratio against the editor background below which a light chip is required. */
    private const val INK_CONTRAST_MIN = 5.0

    /** Parse `#RRGGBB` (opaque) or `#AARRGGBB` to an ARGB int. */
    fun parseLiteral(text: String): Int? {
        val t = text.trim()
        if (!t.startsWith("#")) return null
        val h = t.substring(1)
        if (h.length != 6 && h.length != 8) return null
        if (!h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        val v = h.toLongOrNull(16) ?: return null
        return if (h.length == 6) (0xFF000000L or v).toInt() else v.toInt()
    }

    /**
     * Format an ARGB colour as `#RRGGBB` or `#AARRGGBB`.
     * Any non-opaque colour always gets the 8-digit form (otherwise transparency
     * adjusted in the HSV palette would be silently dropped); 8-digit literals keep
     * their shape even at full alpha.
     */
    fun formatLiteral(argb: Int, keepAlpha: Boolean): String {
        val alpha = (argb ushr 24) and 0xFF
        return if (keepAlpha || alpha != 0xFF) String.format(Locale.ROOT, "#%08X", argb)
        else String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)
    }

    private fun linearChannel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminance(r: Int, g: Int, b: Int): Double =
        0.2126 * linearChannel(r) + 0.7152 * linearChannel(g) + 0.0722 * linearChannel(b)

    fun contrastRatio(
        r1: Int, g1: Int, b1: Int,
        r2: Int, g2: Int, b2: Int,
    ): Double {
        val l1 = relativeLuminance(r1, g1, b1)
        val l2 = relativeLuminance(r2, g2, b2)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun compositeOver(argb: Int, bgRgb: Int): IntArray {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val br = (bgRgb ushr 16) and 0xFF
        val bg = (bgRgb ushr 8) and 0xFF
        val bb = bgRgb and 0xFF
        return intArrayOf(
            ((r * a + br * (255 - a)) / 255).coerceIn(0, 255),
            ((g * a + bg * (255 - a)) / 255).coerceIn(0, 255),
            ((b * a + bb * (255 - a)) / 255).coerceIn(0, 255),
        )
    }

    /** True when the colour is too close to the dark editor background and needs the light-grey chip. */
    fun needsLightChip(argb: Int): Boolean {
        val c = compositeOver(argb, EDITOR_BG_RGB)
        return contrastRatio(c[0], c[1], c[2], 0x16, 0x16, 0x16) < INK_CONTRAST_MIN
    }

    /**
     * Paint colour for the glyphs and underline. Bright colours are returned
     * as-is (alpha paint blends over the editor background); colours on the
     * light chip are composited over #E6E6E6 and returned opaque.
     */
    fun displayColor(argb: Int, chip: Boolean): Int {
        if (!chip) return argb
        val c = compositeOver(argb, LIGHT_CHIP_RGB)
        return (0xFF shl 24) or (c[0] shl 16) or (c[1] shl 8) or c[2]
    }
}
