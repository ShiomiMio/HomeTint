// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a library converted from an icon pack keeps of the pack beside its icons (fallback, calendars, entry points),
 * and how it reads back: what isn't valid is left out, a calendar only with all its days.
 */
class PackExtrasTest {
    private fun color(n: Int) = "c" + n.toString(16).padStart(40, '0')
    private val days = (1..PackExtras.DAYS).map { color(100 + it) }

    private val extras = PackExtras(
        PackExtras.Fallback(listOf(color(1), color(2)), color(3), color(4), 0.75f),
        mapOf("com.google.android.calendar/com.android.calendar.AllInOneActivity" to days),
        mapOf("com.a" to listOf("com.a.Main", "com.a.Other")),
    )

    @Test
    fun readsBackAsWritten() {
        val back = PackExtras.fromJson(JSONObject(extras.toJson().toString()))
        assertEquals(extras, back)
        assertEquals(listOf(color(1), color(2), color(3), color(4)) + days, back.files)
    }

    @Test
    fun emptyWritesNothing() {
        assertTrue(PackExtras().isEmpty)
        assertEquals(0, PackExtras().toJson().length())
        assertTrue(PackExtras.fromJson(JSONObject()).isEmpty)
    }

    @Test
    fun invalidPartsLeftOut() {
        val o = JSONObject()
            .put("fallback", JSONObject()
                .put("backs", JSONArray(listOf("../x", color(1), color(1), "c12")))
                .put("mask", "/data/x")
                .put("upon", color(4))
                .put("scale", 9.0))
            .put("calendars", JSONObject()
                .put("com.a/com.a.Cal", JSONArray(days.dropLast(1)))
                .put("com.b/com.b.Cal", JSONArray(days.dropLast(1) + "nope"))
                .put("com b/x", JSONArray(days))
                .put("com.c/.Cal", JSONArray(days)))
            .put("components", JSONObject()
                .put("com.a", JSONArray(listOf("com.a.Main", "com.a.Main", "bad name", "", "com.a.Other")))
                .put("not a package", JSONArray(listOf("x.Y")))
                .put("com.e", JSONArray(listOf("bad name"))))
        val x = PackExtras.fromJson(o)
        assertEquals(PackExtras.Fallback(listOf(color(1)), null, color(4), 1f), x.fallback)
        // A calendar missing a day, or with a file that isn't one, goes; a short entry point is made full.
        assertEquals(setOf("com.c/com.c.Cal"), x.calendars.keys)
        assertEquals(mapOf("com.a" to listOf("com.a.Main", "com.a.Other")), x.components)
    }

    @Test
    fun fallbackWithNothingToDrawIsNone() {
        val o = JSONObject().put("fallback", JSONObject().put("backs", JSONArray()).put("scale", 0.8))
        assertNull(PackExtras.fromJson(o).fallback)
    }

    @Test
    fun renamedFilesKeepWhatIsLeft() {
        // A backup restored: files get new ids, and one back plate and one calendar day didn't make it.
        val renamed = extras.mapFiles { if (it == color(2) || it == days[5]) null else "x$it" }!!
        assertEquals(PackExtras.Fallback(listOf("x" + color(1)), "x" + color(3), "x" + color(4), 0.75f), renamed.fallback)
        assertTrue(renamed.calendars.isEmpty())
        assertEquals(extras.components, renamed.components)
        // Nothing left at all: none.
        assertNull(PackExtras(PackExtras.Fallback(listOf(color(1)), null, null, 1f)).mapFiles { null })
    }

    @Test
    fun calendarsAndEntryPointsOfAPack() {
        assertEquals(IconPacks.Item("cal_", listOf("ComponentInfo{com.a/com.a.Cal}")),
            IconPacks.calendarOf(listOf("component" to "ComponentInfo{com.a/com.a.Cal}", "prefix" to " cal_ ")))
        assertNull(IconPacks.calendarOf(listOf("component" to "ComponentInfo{com.a/com.a.Cal}", "prefix" to "../cal_")))
        assertNull(IconPacks.calendarOf(listOf("component" to "ComponentInfo{com.a/com.a.Cal}")))
        assertNull(IconPacks.calendarOf(listOf("prefix" to "cal_")))

        val items = listOf(
            IconPacks.Item("a", listOf("ComponentInfo{com.a/.Main}", "ComponentInfo{com.a}", "ComponentInfo{com.a/com.a.Main}")),
            IconPacks.Item("b", listOf("ComponentInfo{com.b/com.b.Main}", "ComponentInfo{com.b/bad name}", "ComponentInfo{com.a/com.a.Two}")),
        )
        assertEquals(mapOf("com.a" to listOf("com.a.Main", "com.a.Two"), "com.b" to listOf("com.b.Main")), IconPacks.entryPoints(items))
        assertEquals(mapOf("com.a" to listOf("com.a.Main")), IconPacks.entryPoints(items, max = 1))
        assertFalse(IconPacks.entryPoints(listOf(IconPacks.Item("p", listOf("ComponentInfo{com.p}")))).containsKey("com.p"))
    }
}
