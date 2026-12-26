// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.app.StatusProvider
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Apps that come after the icons for them were set: which apps count as here, who may tell of them, and the job that looks. */
class NewAppsTest {
    private val library = LibraryRef("L1", "One", true, 1, 0)

    @Test
    fun appsOfOtherProfilesAndArchivedOnesCount() {
        val apps = Libraries.entryPoints(
            own = listOf("com.a" to "com.a.Main", "com.a" to "com.a.Second", "com.b" to "com.b.Main"),
            profiles = listOf("com.b" to "com.b.Main", "com.work" to "com.work.Main", "com.none" to "android.app.AppDetailsActivity"),
            archived = listOf("com.away", "com.a"),
        )
        assertEquals(
            mapOf("com.a" to listOf("com.a.Main", "com.a.Second"), "com.b" to listOf("com.b.Main"), "com.work" to listOf("com.work.Main"),
                "com.away" to emptyList()),
            apps,
        )
    }

    @Test
    fun anAppInstalledLaterIsInTheNextPublish() {
        val icons = listOf(LibIcon("a", "i1", "com.a"), LibIcon("x", "i2", "com.x"))
        val ctx = moe.shiomi.hometint.app.TestContext()
        try {
            Store.init(ctx)
            Store.writeLibrary("L1", icons)
            val c = Config(libraries = listOf(library))
            assertEquals(mapOf("com.a" to "i1"), Store.libraryMap(c, setOf("com.a")))
            assertEquals(mapOf("com.a" to "i1", "com.x" to "i2"), Store.libraryMap(c, setOf("com.a", "com.x")))
        } finally {
            ctx.delete()
        }
    }

    @Test
    fun onlyAHookedLauncherMayAskForAPublish() {
        val p = StatusProvider()
        for (launcher in Keys.LAUNCHERS + Keys.PACK_LAUNCHERS) assertTrue(p.hooked(arrayOf("com.shared", launcher)))
        assertFalse(p.hooked(arrayOf("com.other")))
        assertFalse(p.hooked(emptyArray()))
        assertFalse(p.hooked(null))
    }

    @Test
    fun theJobStaysOnlyWhileSomethingFollowsTheApps() {
        assertFalse(PackRefreshJob.needed(Config(), autoPack = false, module = true))
        assertFalse(PackRefreshJob.needed(Config(libraries = listOf(library.copy(enabled = false))), autoPack = false, module = true))
        assertTrue(PackRefreshJob.needed(Config(), autoPack = true, module = true))
        assertTrue(PackRefreshJob.needed(Config(), autoPack = true, module = false))
        val rule = AppRule(Rules.Kind.GENERATED, mode = GenMode.LUMA)
        for (c in listOf(Config(libraries = listOf(library)), Config(systemIcons = true), Config(rules = mapOf("com.a" to rule)))) {
            assertTrue(PackRefreshJob.needed(c, autoPack = false, module = true))
            assertFalse(PackRefreshJob.needed(c, autoPack = false, module = false))
        }
    }
}
