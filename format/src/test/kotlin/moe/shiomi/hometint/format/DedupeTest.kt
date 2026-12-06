// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DedupeTest {
    private val same = (0 until 10).map { Dedupe.Picture("com.app$it/monochrome.png", false, "same") }

    @Test
    fun theFirstAppKeepsTheFilesTheOthersBecomeAliases() {
        val aliases = Dedupe.aliases(same)
        assertEquals(9, aliases.size)
        assertEquals(setOf("com.app0"), aliases.values.toSet())
        assertEquals(listOf("com.app0/monochrome.png"), Dedupe.kept(same, aliases).map { it.path })
    }

    @Test
    fun onlyAppsAlikeInEveryIcon() {
        val pics = listOf(
            Dedupe.Picture("com.a/monochrome.png", false, "m"), Dedupe.Picture("com.a/icon.png", true, "c"),
            Dedupe.Picture("com.b/monochrome.png", false, "m"),
            Dedupe.Picture("com.c/monochrome.png", false, "m"), Dedupe.Picture("com.c/icon.png", true, "c"),
            // Named after its package elsewhere: the same app to readers, so the same rule.
            Dedupe.Picture("icons/com.d.png", false, "m"), Dedupe.Picture("com.d/icon.png", true, "c"),
            // An icon of no app: never an alias.
            Dedupe.Picture("icons/star.png", false, "m"),
        )
        assertEquals(mapOf("com.c" to "com.a", "com.d" to "com.a"), Dedupe.aliases(pics))
    }

    @Test
    fun fixedAppsKeepTheirFiles() {
        assertFalse("com.app1" in Dedupe.aliases(same, fixed = setOf("com.app1")))
    }

    @Test
    fun aliasesStopAtTheBudget() {
        val one = "com.app1".length + "com.app0".length + 6
        assertEquals(2, Dedupe.aliases(same, budget = 2 * one).size)
        assertEquals(0, Dedupe.aliases(same, budget = one - 1).size)
    }

    /** An app with two icons of one kind is known by the first, as readers take it; aliases stop at [room] too. */
    @Test
    fun theFirstOfTwoIconsCountsAndRoomIsKept() {
        val pics = listOf(
            Dedupe.Picture("com.a/monochrome.png", false, "x"), Dedupe.Picture("com.a/monochrome.webp", false, "y"),
            Dedupe.Picture("com.b/monochrome.webp", false, "y"),
        )
        assertEquals(emptyMap<String, String>(), Dedupe.aliases(pics))
        assertEquals(3, Dedupe.aliases(same, room = 3).size)
    }

    /** Apps alike in every icon but not in their calendars, clock or calendar background keep their own files. */
    @Test
    fun extrasMustMatchToo() {
        val pics = listOf("com.a", "com.b", "com.c").map { Dedupe.Picture("$it/icon.png", true, "c") }
        fun day(app: String, key: String) = LibraryZip.Item("$app/.icon_1.png", "$app/.icon_1.png", LibraryZip.Kind.DAY) to key
        val extras = Dedupe.extrasKeys(listOf(day("com.a", "d"), day("com.b", "d")))
        // com.c has no calendar: as an alias it would take com.a's.
        assertEquals(mapOf("com.b" to "com.a"), Dedupe.aliases(pics, extras = extras))
        assertEquals(mapOf("com.b" to "com.a", "com.c" to "com.a"), Dedupe.aliases(pics))
        val clock = LibraryZip.PackData(clocks = mapOf("com.b" to LibraryZip.Clock(listOf(LibraryZip.ClockRole.HOUR), emptyList(), 0, 0, 0)))
        // (A clock of its own: not alike either.)
        assertEquals(emptyMap<String, String>(), Dedupe.aliases(pics, extras = Dedupe.extrasKeys(listOf(day("com.a", "d"), day("com.b", "d")), clock)))
    }
}
