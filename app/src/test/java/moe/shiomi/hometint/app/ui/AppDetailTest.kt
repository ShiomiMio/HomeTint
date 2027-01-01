// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import moe.shiomi.hometint.app.data.AppRule
import moe.shiomi.hometint.app.data.Origin
import moe.shiomi.hometint.app.data.withOwn
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An app's own settings: under which name they are kept, and which of them its page offers. */
class AppDetailTest {
    private val pkg = "com.example"
    private val main = "$pkg/.Main"
    private val other = "$pkg/.Other"
    private val others = mapOf("com.other" to "kept")

    /** What decides for entry point [activity] (Apps.ruleFor). */
    private fun Map<String, String>.decides(activity: String) = this[activity] ?: this[pkg]

    @Test
    fun anAppDownToOneEntryPointIsChangedAndReset() {
        val before = others + (main to "old")
        val set = withOwn(before, pkg, main, target = pkg, value = "new")
        assertEquals(others + (pkg to "new"), set)
        assertEquals("new", set.decides(main))
        assertEquals(others, withOwn(before, pkg, main, target = pkg, value = null))
    }

    @Test
    fun anAppWithASecondEntryPointIsChangedAndReset() {
        val before = others + (pkg to "old")
        val set = withOwn(before, pkg, main, target = main, value = "new")
        assertEquals("new", set.decides(main))
        // (The other entry point keeps the icon it has.)
        assertEquals("old", set.decides(other))
        assertNull(withOwn(before, pkg, main, target = main, value = null).decides(main))
        assertEquals(others, withOwn(set, pkg, main, target = main, value = null))
        // Reset: this entry point only; the other one keeps what it had from the package, or its own.
        val reset = withOwn(before, pkg, main, target = main, value = null, entries = listOf(main, other))
        assertEquals(others + (other to "old"), reset)
        assertEquals(others + (other to "two"), withOwn(before + (other to "two"), pkg, main, target = main, value = null, entries = listOf(main, other)))
    }

    @Test
    fun anotherEntryPointsOwnSettingsStay() {
        val before = mapOf(main to "one", other to "two")
        assertEquals(mapOf(other to "two"), withOwn(before, pkg, main, target = main, value = null))
        assertEquals(mapOf(main to "new", other to "two"), withOwn(before, pkg, main, target = main, value = "new"))
    }

    @Test
    fun theGenerationIsOfferedOnlyWithSomethingToGenerateFrom() {
        fun file(kind: String, src: String?) = AppRule(Rules.Kind.FILE, "m1", if (src != null) GenMode.entries.first() else null, origin = Origin(kind, src = src))
        assertTrue(hasGenMode(AppRule(Rules.Kind.GENERATED)))
        assertTrue(hasGenMode(file(Origin.KIND_IMAGE, "s1")))
        assertTrue(hasGenMode(file(Origin.KIND_PACK, "s1")))
        // Cropped with its frame, or filling the icon: the picture isn't kept.
        assertFalse(hasGenMode(file(Origin.KIND_IMAGE, null)))
        assertFalse(hasGenMode(file(Origin.KIND_MONO, null)))
        assertFalse(hasGenMode(file(Origin.KIND_LIBRARY, null)))
        assertFalse(hasGenMode(AppRule(Rules.Kind.AUTO)))
        assertFalse(hasGenMode(null))
    }
}
