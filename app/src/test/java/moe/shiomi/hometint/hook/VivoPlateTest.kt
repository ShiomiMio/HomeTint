// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import moe.shiomi.hometint.core.Keys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** vivo's launcher: the plate it makes for an enlarged icon, and its setting for the icon pack. */
class VivoPlateTest {
    /** What the launcher makes a plate of when an icon is mostly [hsv] (adjustThemeIconBackgroundColorHsv, OriginOS 7). */
    private fun plate(hsv: FloatArray): FloatArray {
        val (h, s, v) = hsv
        val grey = s <= 0.06f
        val (paler, lighter) = when {
            v == 1f && s == 0f -> 0.1f to -0.06f
            v <= 0.14f -> 0.1f to 0.17f
            h < 45f || h > 195f -> if (s > 0.1f || v <= 0.96f) 0.16f to 0.02f else 0.1f to -0.08f
            v >= 0.96f -> 0.05f to -0.08f
            else -> 0.1f to 0.08f
        }
        return floatArrayOf(h, if (grey) s else max(s - paler, 0.06f), min(1f, max(0f, v + lighter)))
    }

    @Test
    fun `the plate has the colour asked for`() {
        for (h in 0..<360 step 15) for (s in listOf(0f, 0.04f, 0.15f, 0.4f, 0.8f)) for (v in listOf(0.2f, 0.5f, 0.8f, 0.95f, 1f)) {
            val hsv = floatArrayOf(h.toFloat(), s, v)
            PackLaunchers.plateSource(hsv)
            val out = plate(hsv)
            assertTrue("$h $s $v: saturation ${out[1]}", abs(out[1] - s) < 0.02f)
            assertTrue("$h $s $v: value ${out[2]}", abs(out[2] - v) < 0.06f)
        }
    }

    @Test
    fun `a dropped pack is none`() {
        assertEquals("a.pack", Keys.vivoPack("a.pack"))
        for (none in listOf(null, "", " ", "empty")) assertNull(Keys.vivoPack(none))
    }
}
