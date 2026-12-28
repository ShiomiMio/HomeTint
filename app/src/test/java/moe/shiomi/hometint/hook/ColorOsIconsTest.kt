// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorOsIconsTest {
    private val a = Any()
    private val b = Any()

    private fun shown(icon: Any, live: Boolean = false) = AppListIcons.Shown(Any(), icon, live)

    @Test
    fun theAppListHearsOfOtherPicturesOnly() {
        assertTrue(shown(a).replacedBy(shown(b)))
        // The same bitmap in another BitmapInfo (the launcher copies those for each flag).
        assertFalse(shown(a).replacedBy(shown(a)))
        // A live clock has a new picture each time; one a library replaces, or gives back, is a change.
        assertFalse(shown(a, live = true).replacedBy(shown(b, live = true)))
        assertTrue(shown(a, live = true).replacedBy(shown(b)))
        assertTrue(shown(a).replacedBy(shown(b, live = true)))
    }

    @Test
    fun theOtherModesPictureStaysWhenOnlyTheModeDiffers() {
        val dark = Hooks.ownState("17,zh-CN,1,hometint:v439-1f-2aN")
        assertEquals(dark, Hooks.ownState("17,zh-CN,1,hometint:v439-1f-2aL"))
        // The launcher's own part isn't HomeTint's to judge.
        assertEquals(dark, Hooks.ownState("18,en-US,1,hometint:v439-1f-2aL"))
        assertNotEquals(dark, Hooks.ownState("17,zh-CN,1,hometint:v439-1f-2bN"))
        assertNotEquals(dark, Hooks.ownState("17,zh-CN,1,hometint:v438-1f-2aN"))
        assertEquals("", Hooks.ownState("17,zh-CN,1"))
        assertEquals("", Hooks.ownState(null))
    }
}
