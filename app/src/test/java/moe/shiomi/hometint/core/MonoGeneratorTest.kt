// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import kotlin.math.hypot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pictures that aren't square, as a Monet icon is generated from them. */
class MonoGeneratorTest {
    /** The side pictures are looked at. */
    private val n = MonoGenerator.CANVAS * 2 / 3

    @Test
    fun picturesKeepTheirProportions() {
        assertArrayEquals(intArrayOf(0, 0, n, n), MonoGenerator.fitted(512, 512))
        assertArrayEquals(intArrayOf(0, n / 4, n, n * 3 / 4), MonoGenerator.fitted(400, 200))
        assertArrayEquals(intArrayOf(n / 4, 0, n * 3 / 4, n), MonoGenerator.fitted(200, 400))
        assertArrayEquals(intArrayOf(n / 2 - 1, 0, n / 2, n), MonoGenerator.fitted(1, 4000))
    }

    @Test
    fun aWidePictureHasItsOwnPlate() {
        // A dark circle on white, 2:1, with nothing above and below it.
        val at = MonoGenerator.fitted(400, 200)
        val px = IntArray(n * n) { i ->
            val x = i % n
            val y = i / n
            when {
                y < at[1] || y >= at[3] -> 0
                hypot(x + 0.5 - n / 2, y + 0.5 - n / 2) < 20 -> 0xFF202020.toInt()
                else -> -1
            }
        }
        val out = FloatArray(n * n)
        MonoGenerator.auto(px, at, out)
        // The circle alone: neither the white round it nor the clear part beside the picture.
        assertEquals(1f, out[n / 2 * n + n / 2])
        assertEquals(0f, out[(at[1] + 2) * n + 2])
        assertEquals(0f, out[2 * n + 2])
        val painted = out.indices.filter { out[it] > 0f }
        assertEquals(painted.maxOf { it % n } - painted.minOf { it % n }, painted.maxOf { it / n } - painted.minOf { it / n })
    }
}
