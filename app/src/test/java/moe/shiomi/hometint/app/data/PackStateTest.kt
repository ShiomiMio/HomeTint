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

    /** [state] of a colour pack that also has com.d's icon. */
    private val holding = state.copy(others = mapOf("com.d/D" to PackState.mark(hash, own = false)))

    private fun lacks(s: PackState, here: List<String>, covered: (String) -> Boolean) = s.lacks(here, covered) { PackState.mark(hash, own = false) }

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
        assertFalse(lacks(state, here) { true })
        assertTrue(lacks(state, here + "com.d/D") { it == "com.d/D" })
        assertFalse(lacks(state, here + "com.d/D") { false })
        assertEquals(1, state.missing(here) { true })
        assertEquals(1, state.missing(here + "com.d/D") { true })
        assertEquals(2, state.missing(here + "com.d/D") { false })
    }

    @Test
    fun anAppThePackHasTheIconOfAlreadyLeavesItAsItIs() {
        val here = listOf("com.a/A", "com.d/D")
        assertFalse(lacks(holding, here) { true })
        assertEquals(0, holding.missing(here) { true })
        // Another icon now, or none it is known to have for this entry point of the app.
        assertTrue(holding.lacks(here, { true }) { PackState.mark(hash.reversed(), own = false) })
        assertTrue(lacks(holding, here + "com.d/Other") { true })
        // A state from before HomeTint kept them. (On One UI with Theme Park every state counts as one: IconPackExport.stateOf.)
        assertTrue(lacks(state, here) { true })
    }

    @Test
    fun anAppsOwnIconInThePack() {
        fun own(vararg marks: Pair<String, String>) = state.copy(own = mapOf(*marks))
        val drawn = PackState.mark(hash, own = true)
        // Newly drawn: the home app has to take it. One that follows the app's update, or that launchers draw well: not.
        assertTrue(PackState.iconsChanged(state, own("com.c/C" to drawn)))
        assertTrue(PackState.iconsChanged(own("com.c/C" to ""), own("com.c/C" to drawn)))
        assertFalse(PackState.iconsChanged(own("com.c/C" to drawn), own("com.c/C" to PackState.mark(hash.reversed(), own = true))))
        assertFalse(PackState.iconsChanged(state, own("com.c/C" to "")))
        // It is none of the pack's: the app still counts as one without an icon.
        assertEquals(1, own("com.c/C" to drawn).missing(listOf("com.c/C")) { true })
        val r = record("com.pack", 3)
        PackState.write(ctx, r, own("com.c/C" to drawn, "com.b/B" to ""))
        assertEquals(mapOf("com.c/C" to drawn, "com.b/B" to ""), PackState.read(ctx, r)?.own)
    }

    @Test
    fun whetherANewVersionChangesAnIcon() {
        assertFalse(PackState.iconsChanged(state, state.copy(since = 2000)))
        // An app gone, or a new one the pack has no icon for: nothing on the home screen is another icon.
        assertFalse(PackState.iconsChanged(state, state.copy(icons = state.icons - "com.a/A" + ("com.d/D" to ""))))
        assertTrue(PackState.iconsChanged(state, state.copy(icons = state.icons + ("com.d/D" to PackState.mark(hash, own = false)))))
        assertTrue(PackState.iconsChanged(state, state.copy(icons = state.icons + ("com.b/B" to PackState.mark(hash.reversed(), own = true)))))
        assertTrue(PackState.iconsChanged(state, state.copy(look = "other")))
        // One the version before had already for the app, not here then: the same, or another one.
        assertFalse(PackState.iconsChanged(holding, state.copy(icons = state.icons + holding.others)))
        assertTrue(PackState.iconsChanged(holding, state.copy(icons = state.icons + ("com.d/D" to PackState.mark(hash.reversed(), own = false)))))
        // (What a version has for apps not here is on no home screen.)
        assertFalse(PackState.iconsChanged(state, holding))
        // (Made before HomeTint kept them: not known.)
        assertTrue(PackState.iconsChanged(null, state))
    }

    /** vivo's launcher goes on with the version it read while no icon here changes: an app that one lacks is still new. */
    @Test
    fun aVersionTheHomeAppHasNotReadAddsNoIconsForAppsNotHere() {
        val mark = PackState.mark(hash, own = false)
        val other = PackState.mark(hash.reversed(), own = false)
        val now = holding.copy(icons = state.icons - "com.a/A", others = mapOf("com.a/A" to mark, "com.d/D" to mark, "com.e/E" to mark))
        assertFalse(PackState.iconsChanged(holding, now))
        // (com.a was here for the version before, com.d wasn't; com.e got its icon since.)
        assertEquals(now.copy(others = now.others - "com.e/E"), now.knownFrom(holding))
        assertEquals(mapOf("com.a/A" to mark), now.copy(others = now.others + ("com.d/D" to other)).knownFrom(holding).others)
        assertTrue(lacks(now.knownFrom(holding), listOf("com.e/E")) { true })
        assertTrue(PackState.iconsChanged(now.knownFrom(holding), now.copy(icons = now.icons + ("com.e/E" to mark))))
    }

    @Test
    fun hasAppsOwnIconsOnlyWhereOneIsDrawn() {
        assertFalse(state.hasOwn)
        // (Looked at, and left to the launcher.)
        assertFalse(state.copy(own = mapOf("com.c/C" to "")).hasOwn)
        assertTrue(state.copy(own = mapOf("com.c/C" to "", "com.d/D" to PackState.mark(hash, own = true))).hasOwn)
    }

    @Test
    fun keptForEachVersionARecordNames() {
        val old = record("p.a", 1)
        val new = record("p.a", 2)
        assertNull(PackState.read(ctx, old))
        PackState.write(ctx, old, state)
        PackState.write(ctx, new, state.copy(stale = true))
        assertEquals(state, PackState.read(ctx, old))
        // (As HomeTint wrote it before it kept icons for apps not here.)
        assertFalse(File(ctx.filesDir, "icon_pack_state/p.a-1.json").readText().contains("others"))
        assertEquals(state.copy(stale = true), PackState.read(ctx, new))
        val without = state.copy(withoutOwn = true)
        PackState.write(ctx, old, without)
        assertEquals(without, PackState.read(ctx, old))
        PackState.write(ctx, old, holding)
        assertEquals(holding, PackState.read(ctx, old))
        PackState.prune(ctx, listOf(new))
        assertNull(PackState.read(ctx, old))
        assertEquals(state.copy(stale = true), PackState.read(ctx, new))
        // Not readable: as if it had none.
        File(ctx.filesDir, "icon_pack_state").listFiles()!!.forEach { it.writeText("{") }
        assertNull(PackState.read(ctx, new))
    }
}
