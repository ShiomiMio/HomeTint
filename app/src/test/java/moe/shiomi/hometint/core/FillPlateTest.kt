// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** How large a picture gets on the white plate of the Fill setting (IconRender.fitOnPlate). */
class FillPlateTest {
    private val across = 300

    /** Where a point [far] pixels from the middle of a picture [w] wide ends up, as a share of the plate's radius. */
    private fun reach(w: Int, far: Float) = far * IconRender.sideOnPlate(w, across, far) / w / (across / 2f)

    @Test
    fun theFarthestPointIsAtTheSamePlace() {
        for ((w, far) in listOf(216 to 108f, 432 to 60f, 351 to 248f)) assertEquals(0.72f, reach(w, far), 1e-4f)
    }

    /** A calendar's days, or a clock's face and hands, of one size: the same share of the picture for all of them. */
    @Test
    fun picturesOfOneIconKeepTheirSize() {
        val share = 0.4f
        assertEquals(IconRender.sideOnPlate(216, across, share * 216), IconRender.sideOnPlate(432, across, share * 432), 1e-3f)
    }

    @Test
    fun aClearPictureIsAsWideAsThePlate() {
        assertEquals(across.toFloat(), IconRender.sideOnPlate(216, across, 0f), 0f)
    }
}
