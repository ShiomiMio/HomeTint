// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import org.junit.Assert.assertEquals
import org.junit.Test

/** A legacy icon takes the room on a plate that Launcher3 gives it (BaseIconFactory.wrapIntoSquareDrawable), in its own proportions. */
class LegacyIconTest {
    private fun free(w: Int, h: Int) = Launcher3Hooks.plateInsets(w, h).toList()

    private fun assertFree(across: Float, down: Float, free: List<Float>) {
        assertEquals(across, free[0], 0.0005f)
        assertEquals(down, free[1], 0.0005f)
    }

    @Test
    fun aSquareOne() {
        // 40.7 of the layer's 108 dp.
        assertFree(0.3118f, 0.3118f, free(100, 100))
        assertEquals(40.66f, 108 * (1 - 2 * free(100, 100)[0]), 0.05f)
    }

    @Test
    fun oneThatIsNotSquareIsNotStretched() {
        assertFree(0.3118f, 0.4059f, free(100, 50))
        assertFree(0.4059f, 0.3118f, free(50, 100))
        val (across, down) = free(192, 48).map { 1 - 2 * it }
        assertEquals(4f, across / down, 0.001f)
    }

    @Test
    fun oneThatHasNoSize() {
        assertFree(0.3118f, 0.3118f, free(-1, -1))
        assertFree(0.3118f, 0.3118f, free(0, 100))
    }
}
