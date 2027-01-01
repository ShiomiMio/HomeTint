// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.app.Theming

/**
 * The colours of a Monet icon pack's icons, when they don't follow the wallpaper (IconPackExport.Record.tint): black and
 * white ([PLAIN]), or the palette Android makes of a hue (0 to [MAX_HUE], HCT's), in the same tones themed icons have.
 */
internal object PackColors {
    const val PLAIN = -1
    const val MAX_HUE = 359

    /** In a pack with colours of its own: which ([id]). */
    const val RESOURCE = "hometint_colors"

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF1B1B1B.toInt()

    fun clean(tint: Int?): Int? = tint?.takeIf { it in PLAIN..MAX_HUE }

    fun id(tint: Int): String = if (tint == PLAIN) "plain" else tint.toString()

    fun of(id: String): Int? = if (id == "plain") PLAIN else id.toIntOrNull()?.takeIf { it in 0..MAX_HUE }

    /** The palette's own colour for [hue], for a page by day or in [dark] mode. */
    fun accent(hue: Int, dark: Boolean): Int = Theming.accentOfHue(hue, dark)

    /** Background and glyph, by day or in [dark] mode. */
    fun pair(tint: Int, dark: Boolean): Pair<Int, Int> {
        if (tint == PLAIN) return if (dark) BLACK to WHITE else WHITE to BLACK
        val p = Theming.paletteOfHue(tint)
        return if (dark) p.neutral1_800 to p.accent1_100 else p.accent1_100 to p.neutral2_700
    }
}
