// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.app.Theming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colours of a Monet icon pack that doesn't follow the wallpaper. */
class PackColorsTest {
    private fun brightness(argb: Int) = (argb shr 16 and 0xFF) * 299 + (argb shr 8 and 0xFF) * 587 + (argb and 0xFF) * 114

    @Test
    fun theIconsReadByDayAndAtNight() {
        for (tint in listOf(PackColors.PLAIN) + (0..PackColors.MAX_HUE step 15)) {
            val (day, dayGlyph) = PackColors.pair(tint, dark = false)
            val (night, nightGlyph) = PackColors.pair(tint, dark = true)
            assertTrue("$tint", brightness(day) - brightness(dayGlyph) > 100_000)
            assertTrue("$tint", brightness(nightGlyph) - brightness(night) > 100_000)
            for (c in listOf(day, dayGlyph, night, nightGlyph)) assertEquals(0xFF, c ushr 24)
        }
    }

    @Test
    fun aHueIsTheOneItsPaletteHas() {
        for (hue in listOf(0, 27, 140, 264, 359)) {
            val off = Math.floorMod(Theming.hueOf(PackColors.pair(hue, dark = false).first) - hue + 180, 360) - 180
            assertTrue("$hue: $off", off in -4..4)
        }
        assertNotEquals(PackColors.pair(20, false), PackColors.pair(200, false))
    }

    @Test
    fun whatAPackSaysIsReadBack() {
        for (tint in PackColors.PLAIN..PackColors.MAX_HUE) assertEquals(tint, PackColors.of(PackColors.id(tint)))
        for (bad in listOf("", "-1", "360", "blue")) assertNull(PackColors.of(bad))
        assertNull(PackColors.clean(null))
        assertNull(PackColors.clean(360))
        assertNull(PackColors.clean(Int.MIN_VALUE))
        assertEquals(PackColors.PLAIN, PackColors.clean(-1))
    }
}
