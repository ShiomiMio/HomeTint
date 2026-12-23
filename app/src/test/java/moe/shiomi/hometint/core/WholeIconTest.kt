// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which icons drawn from layers have an outline of their own (WholeIcon). */
class WholeIconTest {
    private val side = 100
    private val red = 0xFFCC2020.toInt()
    private val black = 0xFF000000.toInt()

    /** [inside] in the middle circle of [radius], [outside] around it. */
    private fun disc(radius: Int, inside: Int, outside: Int) = IntArray(side * side) { i ->
        val x = i % side - side / 2
        val y = i / side - side / 2
        if (x * x + y * y <= radius * radius) inside else outside
    }

    @Test
    fun iconsThatCoverTheirSquareAreCut() {
        assertFalse(WholeIcon.seeThrough(IntArray(side * side) { red }))
        // (A dark icon is no see-through one, nor one with a soft pixel here and there.)
        assertFalse(WholeIcon.seeThrough(IntArray(side * side) { black }))
        assertFalse(WholeIcon.seeThrough(IntArray(side * side) { if (it < 50) 0 else red }))
    }

    @Test
    fun iconsWithClearPartsAreWhole() {
        assertTrue(WholeIcon.seeThrough(disc(40, red, 0)))
        // (A glassy plate covers its square: launchers cut it as any plate.)
        assertFalse(WholeIcon.seeThrough(IntArray(side * side) { 0x80CC2020.toInt() }))
    }

    @Test
    fun onlyBlackWhereTheLayersAreClearIsAndroids() {
        val layers = disc(40, red, 0)
        assertTrue(WholeIcon.blackBehind(disc(40, red, black), layers))
        assertFalse(WholeIcon.blackBehind(layers, layers))
        // (A black icon on clear layers, and a white plate drawn by the pack's author.)
        assertFalse(WholeIcon.blackBehind(disc(40, black, 0), disc(40, black, 0)))
        assertFalse(WholeIcon.blackBehind(disc(40, red, -1), layers))
    }

    @Test
    fun handsWithoutADialStandOut() {
        assertTrue(WholeIcon.onDark(disc(10, -1, 0)))
        assertFalse(WholeIcon.onDark(disc(10, black, 0)))
        assertFalse(WholeIcon.onDark(IntArray(4)))
    }
}
