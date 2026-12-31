// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import moe.shiomi.hometint.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the create button of a new library says is missing, and where it goes. */
class CreateLibraryTest {
    private fun missing(
        name: String = "Icons", homepageOk: Boolean = true, fromPack: Boolean = false, pack: Boolean = false, gone: Boolean = false,
        whole: Boolean = false, offered: Int = 30, chosen: Int = 3,
    ) = missingForLibrary(name, homepageOk, fromPack, pack, gone, whole, offered, chosen)

    @Test
    fun aLibraryWithANameAndAnAppCanBeMade() {
        assertNull(missing())
        assertNull(missing(fromPack = true, pack = true))
    }

    @Test
    fun theFirstThingMissingIsSaid() {
        assertEquals(R.string.name_required to "name", missing(name = "", homepageOk = false, chosen = 0))
        assertEquals(R.string.homepage_invalid to "advanced:group", missing(homepageOk = false, chosen = 0))
        assertEquals(R.string.pick_app to "g:all:0", missing(chosen = 0))
    }

    @Test
    fun aPackIsNeededOnlyWhereTheIconsAreItsOwn() {
        assertEquals(R.string.choose_pack to "g:source:1", missing(fromPack = true, offered = 0, chosen = 0))
        assertEquals(R.string.choose_pack to "g:source:1", missing(fromPack = true, whole = true))
        assertEquals(R.string.pack_missing to "g:source:1", missing(fromPack = true, pack = true, gone = true, whole = true))
        // (What was chosen of a pack doesn't matter for the icons of this phone.)
        assertNull(missing(pack = true, gone = true))
        assertEquals(R.string.pick_app to "g:all:0", missing(whole = true, chosen = 0))
    }

    @Test
    fun everyIconOfAPackNeedsNoApp() = assertNull(missing(fromPack = true, pack = true, whole = true, offered = 0, chosen = 0))

    @Test
    fun withoutAnAppToChooseNoneIsAskedFor() {
        assertEquals(R.string.no_pack_apps to "g:source:0", missing(fromPack = true, pack = true, offered = 0, chosen = 0))
        assertEquals(R.string.no_glyph_apps to "g:source:0", missing(offered = 0, chosen = 0))
    }
}
