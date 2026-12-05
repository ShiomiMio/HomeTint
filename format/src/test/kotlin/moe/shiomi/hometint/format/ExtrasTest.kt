// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An icon pack's extras in a library zip (docs/LIBRARY_FORMAT.md §2.4, §2.5): calendars' day icons and the fallback's
 * pictures are dot files older versions ignore, read only with an info file; the entry points file beside them.
 */
class ExtrasTest {
    @Test
    fun locations() {
        val day = LibraryZip.Kind.DAY
        assertEquals(day, LibraryZip.kind("com.a/.icon_1.png", true))
        assertEquals(day, LibraryZip.kind("com.a/.icon_31.webp", true))
        assertEquals(day, LibraryZip.kind("com.a/.com.a.Cal_icon_7.png", true))
        assertNull(LibraryZip.kind("com.a/.icon_32.png", true))
        assertNull(LibraryZip.kind("com.a/.icon_0.png", true))
        assertNull(LibraryZip.kind("com.a/.bad name_icon_3.png", true))
        assertNull(LibraryZip.kind("com.a/.icon_1.png", false))
        assertNull(LibraryZip.kind("x/y/.icon_1.png", true))
        assertEquals("com.a/com.a.Cal" to 7, LibraryZip.dayOf("com.a/.com.a.Cal_icon_7.png"))
        assertEquals("com.a" to 12, LibraryZip.dayOf("com.a/.icon_12.png"))

        val fallback = LibraryZip.Kind.FALLBACK
        assertEquals(fallback, LibraryZip.kind(".iconback_1.png", true))
        assertEquals(fallback, LibraryZip.kind(".iconback_32.png", true))
        assertEquals(fallback, LibraryZip.kind(".iconmask.png", true))
        assertEquals(fallback, LibraryZip.kind(".iconupon.webp", true))
        assertNull(LibraryZip.kind(".iconback_33.png", true))
        assertNull(LibraryZip.kind("com.a/.iconmask.png", true))
        assertNull(LibraryZip.kind(".iconmask.png", false))
        assertNull(LibraryZip.kind(".DS_Store", true))
        assertNull(LibraryZip.kind(".thumb.png", true))

        // Not icons: no app, so no alias adds them either.
        assertNull(LibraryZip.appOf(LibraryZip.Item("com.a/.icon_1.png", "com.a/.icon_1.png", day)))
    }

    @Test
    fun scaleWithinItsRangeOnly() {
        fun scale(json: String) = LibraryInfo.parse(json.toByteArray())!!.fallbackScale
        assertEquals(0.75f, scale("{\"format\":2,\"fallback\":{\"scale\":0.75}}"))
        assertEquals(2f, scale("{\"format\":2,\"fallback\":{\"scale\":2}}"))
        assertEquals(1f, scale("{\"format\":2,\"fallback\":{\"scale\":0.001}}"))
        assertEquals(1f, scale("{\"format\":2,\"fallback\":{\"scale\":\"0.5\"}}"))
        assertEquals(1f, scale("{\"format\":2}"))
    }

    @Test
    fun calendarsAndFallbackOfAScan() {
        fun item(path: String) = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)
        val items = (1..31).map { item("com.a/.icon_$it.png") } + (1..30).map { item("com.b/.icon_$it.png") } +
            listOf(item(".iconback_2.png"), item(".iconback_1.png"), item(".iconmask.png"), item("com.a/icon.png"))
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T"), items)
        val cals = LibraryZip.calendars(scan)
        // All 31 days or none.
        assertEquals(listOf("com.a"), cals.map { it.target })
        assertEquals((1..31).map { "com.a/.icon_$it.png" }, cals[0].days.map { it.path })
        val fb = LibraryZip.fallback(scan)!!
        assertEquals(listOf(".iconback_1.png", ".iconback_2.png"), fb.backs.map { it.path })
        assertEquals(".iconmask.png", fb.mask?.path)
        assertNull(fb.upon)
        assertNull(LibraryZip.fallback(LibraryZip.Scan("", LibraryInfo(2, "T"), emptyList())))
    }

    @Test
    fun entryPoints() {
        val ep = LibraryZip.entryPoints(
            ("{\"com.a\":[\"com.a.Main\",\"com.a.Main\",\".Short\",\"bad name\"],\"bad pkg\":[\"x.Y\"]," +
                "\"com.b\":\"com.b.Main\",\"com.c\":[\"com.c.Home\"]}").toByteArray(),
        )
        assertEquals(mapOf("com.a" to listOf("com.a.Main"), "com.c" to listOf("com.c.Home")), ep)
        assertEquals(ep, LibraryZip.entryPoints(LibraryZip.entryPointsJson(ep).toByteArray()))
        assertTrue(LibraryZip.entryPoints("[1]".toByteArray()).isEmpty())
    }
}
