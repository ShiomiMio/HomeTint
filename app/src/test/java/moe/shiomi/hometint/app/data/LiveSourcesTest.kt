// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.core.Rules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Which library's live clock or calendar an app gets when its icon was picked by hand from a library. */
class LiveSourcesTest {
    private val ctx = TestContext()
    private val calendar = "com.android.calendar"
    private fun mono(c: Char) = "i" + "$c".repeat(40)
    private fun color(c: Char) = "c" + "$c".repeat(40)
    private fun days(c: Char, color: Boolean) = (0 until PackExtras.DAYS).map { (if (color) "c" else "i") + "$c".repeat(38) + "%02d".format(java.util.Locale.ROOT, it) }

    @Before
    fun setUp() {
        Store.init(ctx)
        Store.replaceAll(Config())
        File(ctx.filesDir, "config.json").delete()
        // Both libraries have a calendar for the app, Monet and colour, with a picture for each day.
        for ((id, k) in listOf("L1" to 'a', "L2" to 'b')) {
            Store.writeLibrary(id, listOf(LibIcon("calendar", mono(k), calendar), LibIcon("calendar", color(k), calendar, color = true)))
            Store.writePackExtras(id, PackExtras(calendars = mapOf(calendar to days(k, true)), monoCalendars = mapOf(calendar to days(k, false))))
        }
    }

    @After
    fun tearDown() {
        // (Kept in memory beyond the test.)
        for (id in listOf("L1", "L2")) Store.writePackExtras(id, null)
        ctx.delete()
    }

    // (Not for other phones' calendars as well: only this app's lines are looked at.)
    private val config = Config(sameKind = false, libraries = listOf(LibraryRef("L1", "One", true, 1, 0, color = 1), LibraryRef("L2", "Two", true, 1, 0, color = 1)))

    private fun lines(c: Config) = Store.liveIcons(c, null).text.lines().filter { it.isNotEmpty() }.toSet()
    private fun line(kind: Char, k: Char) = "$calendar=$kind|" + days(k, kind == 'D').joinToString(";")
    private fun picked(file: String, library: String?, kind: String = Origin.KIND_LIBRARY) =
        config.copy(rules = mapOf(calendar to AppRule(Rules.Kind.FILE, file, origin = Origin(kind, library = library))))

    @Test
    fun theFirstLibrarysUnlessPickedByHand() = assertEquals(setOf(line('d', 'a'), line('D', 'a')), lines(config))

    @Test
    fun aMonetIconPickedByHandHasItsOwnLibrarysDays() {
        assertEquals(setOf(line('d', 'b'), line('D', 'a')), lines(picked(mono('b'), "L2")))
        // For an entry point of the app too, whose rule is its package's.
        Store.writeLibrary("L1", listOf(LibIcon("calendar", mono('a'), "$calendar/.Main")))
        assertEquals(setOf(line('d', 'b')), lines(picked(mono('b'), "L2").copy(libraries = config.libraries.map { it.copy(color = 0) })))
    }

    @Test
    fun aColourIconPickedByHandHasItsOwnLibrarysDays() {
        // The same as the library on Auto gives, and the other library's.
        assertEquals(setOf(line('d', 'a'), line('D', 'a')), lines(config.copy(colorRules = mapOf(calendar to ColorRule(color('a'), from = "library", label = "One")))))
        assertEquals(setOf(line('d', 'a'), line('D', 'b')), lines(config.copy(colorRules = mapOf(calendar to ColorRule(color('b'), from = "library", label = "Two")))))
    }

    @Test
    fun aPictureTwoLibrariesShareIsTheOneItWasPickedFrom() {
        Store.writeLibrary("L2", listOf(LibIcon("calendar", mono('a'), calendar), LibIcon("calendar", color('a'), calendar, color = true)))
        assertEquals("L2", IconPackBuild.liveSources(picked(mono('a'), "L2"), false).getValue(calendar).lib)
        val c = config.copy(colorRules = mapOf(calendar to ColorRule(color('a'), from = "library", label = "Two")))
        assertEquals("L2", IconPackBuild.liveSources(c, true).getValue(calendar).lib)
    }

    @Test
    fun aReplacedIconIsShownInPlaceOfTheLibrarysDays() {
        val icons = Store.libraryIcons("L1")
        val extras = Store.packExtras("L1")
        // The colour icon: the Monet one keeps its days.
        val before = Store.replaceIcon("L1", icons[1], color('e'))!!
        assertEquals(listOf(icons[0], icons[1].copy(file = color('e'), edited = true)), Store.libraryIcons("L1"))
        assertEquals(setOf(line('d', 'a')), lines(config))
        // Then the Monet one, undone again: as it was after the first.
        val second = Store.replaceIcon("L1", icons[0], mono('e'))!!
        assertTrue(lines(config).isEmpty())
        Store.putBack("L1", second)
        assertEquals(setOf(line('d', 'a')), lines(config))
        Store.putBack("L1", before)
        assertEquals(icons, Store.libraryIcons("L1"))
        assertEquals(extras, Store.packExtras("L1"))
        // An icon it doesn't have (any more) changes nothing.
        assertNull(Store.replaceIcon("L1", LibIcon("calendar", mono('f'), calendar), mono('e')))
        assertEquals(extras, Store.packExtras("L1"))
    }

    @Test
    fun anotherIconHasNone() {
        // An image, and an icon no library has any more: neither is the first library's calendar.
        val withoutColor = config.libraries.map { it.copy(color = 0) }
        assertTrue(lines(picked(mono('c'), null, Origin.KIND_IMAGE).copy(libraries = withoutColor)).isEmpty())
        assertTrue(lines(picked(mono('c'), "L3").copy(libraries = withoutColor)).isEmpty())
    }
}
