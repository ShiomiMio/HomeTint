// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The library a pack of one library holds as it is (PackAsset): read back, it is the same library, with what icon maps
 * can't say (loose icons, Monet icons beside colour ones, keywords' icons, calendars' backgrounds); what the pack has no
 * picture for is left out.
 */
class PackAssetTest {
    private fun color(n: Int) = "c" + n.toString(16).padStart(40, '0')
    private fun mask(n: Int) = "i" + n.toString(16).padStart(40, '0')

    private val lib = LibraryRef(
        "x", "Lib", true, 4, 4, author = "A", description = "d", version = "1.2", cover = color(1), license = "CC-BY-4.0",
        libId = "lib-x", designer = "D",
    )
    private val icons = listOf(
        LibIcon("A", color(1), "com.a/com.a.Main", color = true),
        LibIcon("A", mask(1), "com.a/com.a.Main"),
        LibIcon("Loose", color(2), null, color = true),
        LibIcon("Gone", color(3), "com.g/com.g.Main", color = true),
    )
    private val extras = PackExtras(
        special = mapOf(":BROWSER" to listOf(color(2), mask(9))),
        dateBackgrounds = mapOf("com.cal/com.cal.Main" to color(4)),
        calendarText = moe.shiomi.hometint.format.LibraryZip.CalendarText(0xFFFF0000.toInt(), null, 0),
    )
    /** The pack's drawables: color(3) and mask(9) didn't make it in. */
    private val drawables = mapOf(color(1) to "ht_c1", mask(1) to "ht_m1", color(2) to "ht_c2", color(4) to "ht_c4")

    /** Stored again here: a new id for each drawable. */
    private fun stored(d: String, color: Boolean) =
        (if (color) "c" else "i") + d.removePrefix("ht_").map { it.code.toString(16) }.joinToString("").padStart(40, '0')

    @Test
    fun readsBackTheSameLibrary() {
        val o = PackAsset.json(lib, icons, extras, drawables::get)
        assertEquals(drawables.keys, o.getJSONObject("files").keys().asSequence().toSet())
        val seen = ArrayList<Pair<String, Boolean>>()
        val back = PackAsset.read(JSONObject(o.toString())) { d, color -> seen += d to color; stored(d, color) }!!
        assertEquals(setOf("ht_c1" to true, "ht_m1" to false, "ht_c2" to true, "ht_c4" to true), seen.toSet())
        assertEquals("Lib", back.info.name)
        assertEquals("lib-x", back.info.id)
        assertEquals("A", back.info.author)
        assertEquals("D", back.info.designer)
        assertEquals("1.2", back.info.version)
        assertEquals("CC-BY-4.0", back.info.license)
        assertEquals(
            listOf(
                LibIcon("A", stored("ht_c1", true), "com.a/com.a.Main", color = true),
                LibIcon("A", stored("ht_m1", false), "com.a/com.a.Main"),
                LibIcon("Loose", stored("ht_c2", true), null, color = true),
            ),
            back.icons,
        )
        assertEquals(mapOf(":BROWSER" to listOf(stored("ht_c2", true))), back.extras!!.special)
        assertEquals(mapOf("com.cal/com.cal.Main" to stored("ht_c4", true)), back.extras!!.dateBackgrounds)
        assertEquals(extras.calendarText, back.extras!!.calendarText)
        assertEquals(stored("ht_c1", true), back.cover)
    }

    @Test
    fun notHometintsIsNothing() {
        val o = PackAsset.json(lib, icons, extras, drawables::get)
        assertNull(PackAsset.read(JSONObject(o.toString()).put("format", 2)) { d, c -> stored(d, c) })
        assertNull(PackAsset.read(JSONObject(o.toString()).apply { remove("library") }) { d, c -> stored(d, c) })
        // A drawable name that isn't one is never looked up; with no picture left there is no library.
        val bad = JSONObject(o.toString()).put("files", JSONObject().put(color(1), "../x").put(mask(1), "ht m1"))
        assertNull(PackAsset.read(bad) { d, c -> error("looked up $d $c") })
        // Nothing stored: nothing read.
        assertNull(PackAsset.read(JSONObject(o.toString())) { _, _ -> null })
    }
}
