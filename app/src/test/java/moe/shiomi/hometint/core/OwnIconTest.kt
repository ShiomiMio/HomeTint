// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Apps' own icons as icon packs draw them, filling the pack's shape (OwnIcon). */
class OwnIconTest {
    private val side = 100
    private val white = -1
    private val red = 0xFFCC2020.toInt()
    private val opaque = 0xFF000000.toInt()

    /** [inside] in the square from [from] to [to] ([x0], [y0] moved), [outside] around it. */
    private fun square(from: Int, to: Int, inside: Int, outside: Int, x0: Int = 0, y0: Int = 0) = IntArray(side * side) { i ->
        if (i % side - x0 in from until to && i / side - y0 in from until to) inside else outside
    }

    @Test
    fun theHoleIsWhatTheMaskLeavesClear() {
        assertEquals(.9f, OwnIcon.hole(square(5, 95, 0, opaque), side, side), 0f)
        assertEquals(1f, OwnIcon.hole(IntArray(side * side), side, side), 0f)
        // (All cut away, one to the side, one that isn't square.)
        assertEquals(0f, OwnIcon.hole(IntArray(side * side) { opaque }, side, side), 0f)
        assertEquals(0f, OwnIcon.hole(square(5, 80, 0, opaque), side, side), 0f)
        assertEquals(0f, OwnIcon.hole(IntArray(side * side) { if (it / side in 30 until 70) 0 else opaque }, side, side), 0f)
    }

    @Test
    fun aFilledShapeIsDrawnPastItsEdge() {
        for (hole in listOf(1f, .9491f, .9444f, .9259f)) {
            assertTrue(OwnIcon.fills(hole, hole))
            val told = OwnIcon.factor(hole, hole)
            assertEquals(1.06f * hole, told, 1e-6f)
            assertFalse(OwnIcon.covers(hole, hole))
            assertTrue(OwnIcon.covers(hole, told))
            // (Read back from the pack it means the same, and isn't made larger again.)
            assertTrue(OwnIcon.fills(hole, told))
            assertEquals(told, OwnIcon.factor(hole, told), 1e-6f)
            assertEquals(hole, OwnIcon.shown(hole, told), 0f)
        }
    }

    @Test
    fun aFramesOwnScaleStays() {
        assertFalse(OwnIcon.fills(1f, .75f))
        assertEquals(.75f, OwnIcon.factor(1f, .75f), 0f)
        assertEquals(.75f, OwnIcon.shown(1f, .75f), 0f)
        // (No mask, or no plate.)
        assertEquals(1f, OwnIcon.factor(0f, 1f), 0f)
        assertEquals(.8f, OwnIcon.shown(0f, .8f), 0f)
    }

    @Test
    fun aWhiteEdgeRoundAPlateGoes() {
        val peeled = OwnIcon.peeled(square(6, 94, red, white), side)
        assertNotNull(peeled)
        assertEquals(0, peeled!![0])
        assertEquals(red, peeled[50 * side + 50])
        // (With what is mixed with the white beside it.)
        assertEquals(0, peeled[50 * side + 6])
        assertEquals(red, peeled[50 * side + 8])
    }

    @Test
    fun aLogoOnWhiteKeepsIt() {
        assertNull(OwnIcon.peeled(square(25, 75, red, white), side))
        assertNull(OwnIcon.peeled(square(6, 88, red, white, y0 = 8), side))
        assertNull(OwnIcon.peeled(IntArray(side * side) { white }, side))
        assertNull(OwnIcon.peeled(IntArray(side * side) { red }, side))
    }

    @Test
    fun thePlateDoesNotShowAtTheShapesSoftEdge() {
        // One row: cut away, half clear (beside a clear point), clear.
        val size = 3
        val mask = intArrayOf(opaque, 0x80000000.toInt(), 0, opaque, 0x80000000.toInt(), 0, opaque, 0x80000000.toInt(), 0)
        val plate = intArrayOf(0, 0x80FFFFFF.toInt(), white, 0, 0x80FFFFFF.toInt(), white, 0, 0x80FFFFFF.toInt(), white)
        val out = OwnIcon.fill(IntArray(size * size) { red }, plate, mask, size)
        assertArrayEquals(intArrayOf(0, 0x80CC2020.toInt(), red), out.copyOfRange(3, 6))
    }

    @Test
    fun clearArtShowsThePlate() {
        val out = OwnIcon.fill(IntArray(9), IntArray(9) { white }, IntArray(9), 3)
        assertArrayEquals(IntArray(9) { white }, out)
    }

    @Test
    fun howFarALogoReaches() {
        assertEquals(Math.hypot(4.5, 4.5).toFloat(), OwnIcon.reach(square(45, 55, red, 0), side, 50f, 50f), 1e-4f)
        assertEquals(0f, OwnIcon.reach(IntArray(side * side), side, 50f, 50f), 0f)
    }

    @Test
    fun theSamePictureIsToldFromAnIconPacks() {
        val app = square(4, 96, red, 0)
        assertTrue(OwnIcon.alike(app, app, side))
        // (Another resolution: its edges fall a pixel apart.)
        assertTrue(OwnIcon.alike(app, IntArray(side * side) { if (app[it] == red) 0xFFC82424.toInt() else 0 }, side))
        // (Its plate round, another colour, another picture on it, nothing.)
        val round = IntArray(side * side) { if (Math.hypot(it % side - 49.5, it / side - 49.5) < 46) red else 0 }
        assertFalse(OwnIcon.alike(app, round, side))
        assertFalse(OwnIcon.alike(app, square(4, 96, 0xFF2020CC.toInt(), 0), side))
        assertFalse(OwnIcon.alike(app, IntArray(side * side) { if (it % side in 35 until 65 && it / side in 35 until 65) white else app[it] }, side))
        assertFalse(OwnIcon.alike(app, IntArray(side * side), side))
    }

    @Test
    fun whitePlatesAreToldFromColouredOnes() {
        assertTrue(OwnIcon.white(IntArray(side * side) { 0xFFFBFBFB.toInt() }, side))
        assertFalse(OwnIcon.white(IntArray(side * side) { red }, side))
    }
}
