// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a pack held for the apps here: when a new or updated app makes it out of date, and what it has no icon for. */
class PackStateTest {
    private val ctx = TestContext()

    @After
    fun tearDown() {
        ctx.delete()
    }

    private val hash = "0123456789abcdef0123456789abcdef01234567"
    private val state = PackState(
        mapOf("com.a/A" to PackState.mark(hash, own = false), "com.b/B" to PackState.mark(hash, own = true), "com.c/C" to ""), "look", 1000,
    )

    private fun record(pkg: String, versionCode: Long) =
        IconPackExport.Record(pkg, pkg, versionCode, IconPackExport.Style.MONET, hidden = false, icons = 1, stamp = "s", at = 0)

    @Test
    fun anUpdateChangesOnlyAnAppsOwnIcon() {
        // (A library's icon, or one picked by hand, stays whatever the app's own becomes.)
        assertFalse(state.mayChange("com.a/A"))
        assertTrue(state.mayChange("com.b/B"))
        assertTrue(state.mayChange("com.c/C"))
        assertFalse(state.mayChange("com.d/D"))
    }

    @Test
    fun onlyANewAppItWouldHaveAnIconForMakesItOutOfDate() {
        val here = listOf("com.a/A", "com.c/C")
        // (com.b is gone; com.c never had an icon.)
        assertFalse(state.lacks(here) { true })
        assertTrue(state.lacks(here + "com.d/D") { it == "com.d/D" })
        assertFalse(state.lacks(here + "com.d/D") { false })
        assertEquals(1, state.missing(here) { true })
        assertEquals(1, state.missing(here + "com.d/D") { true })
        assertEquals(2, state.missing(here + "com.d/D") { false })
    }

    @Test
    fun whetherANewVersionChangesAnIcon() {
        assertFalse(PackState.iconsChanged(state, state.copy(since = 2000)))
        // An app gone, or a new one the pack has no icon for: nothing on the home screen is another icon.
        assertFalse(PackState.iconsChanged(state, state.copy(icons = state.icons - "com.a/A" + ("com.d/D" to ""))))
        assertTrue(PackState.iconsChanged(state, state.copy(icons = state.icons + ("com.d/D" to PackState.mark(hash, own = false)))))
        assertTrue(PackState.iconsChanged(state, state.copy(icons = state.icons + ("com.b/B" to PackState.mark(hash.reversed(), own = true)))))
        assertTrue(PackState.iconsChanged(state, state.copy(look = "other")))
        // (Made before HomeTint kept them: not known.)
        assertTrue(PackState.iconsChanged(null, state))
    }

    @Test
    fun keptForEachVersionARecordNames() {
        val old = record("p.a", 1)
        val new = record("p.a", 2)
        assertNull(PackState.read(ctx, old))
        PackState.write(ctx, old, state)
        PackState.write(ctx, new, state.copy(stale = true))
        assertEquals(state, PackState.read(ctx, old))
        assertEquals(state.copy(stale = true), PackState.read(ctx, new))
        PackState.prune(ctx, listOf(new))
        assertNull(PackState.read(ctx, old))
        assertEquals(state.copy(stale = true), PackState.read(ctx, new))
        // Not readable: as if it had none.
        File(ctx.filesDir, "icon_pack_state").listFiles()!!.forEach { it.writeText("{") }
        assertNull(PackState.read(ctx, new))
    }
}
