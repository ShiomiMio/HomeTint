// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.format.LibraryZip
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

    private fun mask(n: Int) = "i" + n.toString(16).padStart(40, '0')
    private val masks = (1..PackExtras.DAYS).map { mask(200 + it) }
    private val role = moe.shiomi.hometint.format.LibraryZip.ClockRole.entries.associateBy { it.id }

    /** Everything a pack, a theme or a library has beside its icons. */
    private val full = PackExtras(
        PackExtras.Fallback(listOf(color(1)), null, null, 1f),
        mapOf("com.cal/com.cal.Main" to days),
        mapOf("com.a" to listOf("com.a.Main")),
        mapOf("com.cal/com.cal.Main" to masks),
        listOf(PackExtras.Category("", listOf(color(5), mask(5))), PackExtras.Category("System", listOf(color(6)))),
        mapOf(color(7) to PackExtras.Layers(color(8), color(9))),
        mapOf("com.clock/com.clock.Main" to PackExtras.Clock(
            listOf(PackExtras.ClockLayer(role.getValue("background"), color(12)), PackExtras.ClockLayer(role.getValue("hour"), color(13))),
            listOf(PackExtras.ClockLayer(role.getValue("minute"), mask(14))), 10, 10, 30)),
        mapOf(":BROWSER" to listOf(color(15), mask(15))),
        mapOf("com.cal/com.cal.Main" to color(16)),
        moe.shiomi.hometint.format.LibraryZip.CalendarText(0xFF0A59F7.toInt(), 0xFF525458.toInt(), null),
        mapOf("com.w" to mapOf("sunny" to color(17), "ic_weather_background" to color(18))),
        mapOf(color(7) to color(19)),
    )

    @Test
    fun everythingBesidesIconsReadsBack() {
        val back = PackExtras.fromJson(JSONObject(full.toJson().toString()))
        assertEquals(full, back)
        assertEquals(full.files.toSet(), back.files.toSet())
        assertFalse(back.isEmpty)
    }

    @Test
    fun invalidNewPartsLeftOut() {
        val o = JSONObject()
            .put("monoCalendars", JSONObject().put("com.cal/com.cal.Main", JSONArray(days)))
            .put("layers", JSONObject().put(color(7), JSONObject().put("foreground", "../x")).put("x", JSONObject().put("foreground", color(8))))
            .put("clocks", JSONObject()
                // (Nothing that turns: just an icon.)
                .put("com.c/com.c.A", JSONObject().put("layers", JSONArray().put(JSONObject().put("role", "background").put("file", color(1)))))
                .put("com.c/com.c.B", JSONObject().put("layers", JSONArray().put(JSONObject().put("role", "spin").put("file", color(1)))))
                .put("com.c/com.c.C", JSONObject().put("layers", JSONArray().put(JSONObject().put("role", "hour").put("file", color(1))))
                    .put("default", JSONArray(listOf(13, 61, -1)))))
            .put("special", JSONObject().put("BROWSER", JSONArray(listOf(color(1)))).put(":CAMERA", JSONArray(listOf(color(1), mask(1), color(2)))))
            .put("dateBackgrounds", JSONObject().put("com.cal/com.cal.Main", mask(1)).put("com.d/com.d.Main", color(3)))
            .put("darks", JSONObject().put(color(1), mask(2)).put("../x", color(2)).put(color(3), color(4)))
        val x = PackExtras.fromJson(o)
        // A dark picture is a colour file, of a colour file.
        assertEquals(mapOf(color(3) to color(4)), x.darks)
        // Monet calendar days are masks, not colour files.
        assertTrue(x.monoCalendars.isEmpty())
        assertTrue(x.layers.isEmpty())
        assertEquals(setOf("com.c/com.c.C"), x.clocks.keys)
        x.clocks.getValue("com.c/com.c.C").let { assertEquals(listOf(1, 1, 59), listOf(it.hour, it.minute, it.second)) }
        // Two pictures at most for a keyword (colour and Monet).
        assertEquals(mapOf(":CAMERA" to listOf(color(1), mask(1))), x.special)
        assertEquals(mapOf("com.d/com.d.Main" to color(3)), x.dateBackgrounds)
    }

    @Test
    fun colourLibraryKeepsColourParts() {
        val c = full.only(mono = false, color = true)!!
        assertEquals(full.fallback, c.fallback)
        assertEquals(full.calendars, c.calendars)
        assertTrue(c.monoCalendars.isEmpty())
        assertEquals(listOf(PackExtras.Category("", listOf(color(5))), PackExtras.Category("System", listOf(color(6)))), c.categories)
        assertEquals(full.layers, c.layers)
        // The clock keeps its colour layers only.
        assertEquals(full.clocks.getValue("com.clock/com.clock.Main").layers, c.clocks.getValue("com.clock/com.clock.Main").layers)
        assertTrue(c.clocks.getValue("com.clock/com.clock.Main").monoLayers.isEmpty())
        assertEquals(mapOf(":BROWSER" to listOf(color(15))), c.special)
        assertEquals(full.dateBackgrounds, c.dateBackgrounds)
        assertEquals(full.calendarText, c.calendarText)
        assertEquals(full.dynamic, c.dynamic)
        assertEquals(full.darks, c.darks)
    }

    @Test
    fun monetLibraryKeepsMonetParts() {
        val m = full.only(mono = true, color = false)!!
        assertNull(m.fallback)
        assertTrue(m.calendars.isEmpty())
        assertEquals(full.monoCalendars, m.monoCalendars)
        assertEquals(listOf(PackExtras.Category("", listOf(mask(5)))), m.categories)
        assertTrue(m.layers.isEmpty())
        assertTrue(m.clocks.getValue("com.clock/com.clock.Main").layers.isEmpty())
        assertEquals(mapOf(":BROWSER" to listOf(mask(15))), m.special)
        assertTrue(m.dateBackgrounds.isEmpty())
        assertNull(m.calendarText)
        assertTrue(m.dynamic.isEmpty())
        assertTrue(m.darks.isEmpty())
        // A clock whose only turning hand is a colour one is no clock in a Monet library.
        val noMonoHand = full.copy(clocks = mapOf("com.clock/com.clock.Main" to full.clocks.getValue("com.clock/com.clock.Main").copy(monoLayers = emptyList())))
        assertTrue(noMonoHand.only(mono = true, color = false)!!.clocks.isEmpty())
    }

    @Test
    fun someAppsKeepTheirPartsOnly() {
        val s = full.only(mono = true, color = true, targets = setOf("com.cal/com.cal.Main"), files = emptySet())!!
        assertEquals(full.calendars, s.calendars)
        assertEquals(full.monoCalendars, s.monoCalendars)
        assertEquals(full.dateBackgrounds, s.dateBackgrounds)
        assertTrue(s.clocks.isEmpty())
        assertTrue(s.components.isEmpty())
        // What isn't for an app goes with a part of a library.
        assertTrue(s.categories.isEmpty())
        assertTrue(s.special.isEmpty())
        assertTrue(s.layers.isEmpty())
        assertTrue(s.dynamic.isEmpty())
        assertTrue(s.darks.isEmpty())
        assertEquals(full.darks, full.only(mono = false, color = true, files = setOf(color(7)))!!.darks)
        assertEquals(full.dynamic, full.only(mono = false, color = true, targets = setOf("com.w/com.w.Main"), files = emptySet())!!.dynamic)
        assertEquals(full.layers, full.only(mono = false, color = true, files = setOf(color(7)))!!.layers)
        assertNull(full.copy(fallback = null).only(mono = false, color = true, targets = setOf("com.none/com.none.Main"), files = emptySet()))
    }

    @Test
    fun aPictureOfTheUsersOwnHasNoLiveIcon() {
        fun icon(target: String, colour: Boolean, edited: Boolean) = LibIcon("x", if (colour) color(90) else mask(90), target, color = colour, edited = edited)
        val cal = "com.cal/com.cal.Main"
        val clock = "com.clock/com.clock.Main"
        // Only for the icon's own kind and app.
        assertEquals(full, full.withoutLive(listOf(icon(cal, colour = true, edited = false), icon("com.other", colour = true, edited = true))))
        assertEquals(full.copy(calendars = emptyMap(), dateBackgrounds = emptyMap()), full.withoutLive(listOf(icon(cal, colour = true, edited = true))))
        assertEquals(full.copy(monoCalendars = emptyMap()), full.withoutLive(listOf(icon(cal, colour = false, edited = true), icon(cal, colour = true, edited = false))))
        assertEquals(full.copy(dynamic = emptyMap()), full.withoutLive(listOf(icon("com.w", colour = true, edited = true))))
        // A clock keeps its layers of the other kind, and goes once none of them turns.
        val monet = full.withoutLive(listOf(icon(clock, colour = true, edited = true)))
        assertEquals(full.clocks.getValue(clock).copy(layers = emptyList()), monet.clocks.getValue(clock))
        assertTrue(monet.withoutLive(listOf(icon(clock, colour = false, edited = true))).clocks.isEmpty())
    }

    @Test
    fun aPictureOfTheUsersOwnCountsForItsPackageToo() {
        fun icon(target: String, edited: Boolean) = LibIcon("x", color(90), target, color = true, edited = edited)
        val x = PackExtras(calendars = mapOf("com.cal" to days, "com.cal/com.cal.Main" to days, "com.cal/com.cal.Other" to days))
        // An entry point without days of its own would take its package's.
        assertEquals(setOf("com.cal/com.cal.Other"), x.withoutLive(listOf(icon("com.cal/com.cal.Main", true), icon("com.cal/com.cal.Other", false))).calendars.keys)
        // The package's icon is that of the entry points without one of their own.
        assertEquals(setOf("com.cal/com.cal.Main"), x.withoutLive(listOf(icon("com.cal", true), icon("com.cal/com.cal.Main", false))).calendars.keys)
    }

    @Test
    fun darkPicturesOfClocksAndCalendars() {
        val clock = full.clocks.getValue("com.clock/com.clock.Main")
        val hour = clock.layers.first { it.role == LibraryZip.ClockRole.HOUR }.file
        val days = full.calendars.getValue("com.cal/com.cal.Main")
        val text = LibraryZip.CalendarText(1, 2, null, LibraryZip.CalendarText(3, null, null))
        val x = full.copy(darks = mapOf(hour to color(70), color(19) to color(20)) + days.associateWith { color(71) }, calendarText = text)
        assertEquals(x, PackExtras.fromJson(x.toJson()))
        // A layer without a dark picture is the same in dark mode; a calendar needs all of its days.
        assertEquals(clock.layers.map { if (it.file == hour) color(70) else it.file }, x.darkLayers(clock.layers)!!.map { it.file })
        assertNull(full.darkLayers(clock.layers))
        assertEquals(PackExtras.DAYS, x.darkDays(days)!!.size)
        assertNull(x.copy(darks = x.darks - days[4]).darkDays(days))
        // With one app of a library, its calendar's go; the clock's of another app don't.
        assertEquals(days.toSet(), x.only(mono = true, color = true, targets = setOf("com.cal/com.cal.Main"), files = emptySet())!!.darks.keys)
    }

    @Test
    fun renamedFilesDropBrokenClocksAndKeepTheRest() {
        val lost = setOf(color(13), mask(15), color(9))
        val r = full.mapFiles { if (it in lost) null else it }!!
        // The clock's colour layers lost their hour hand: they go; its Monet layers stay.
        val clock = r.clocks.getValue("com.clock/com.clock.Main")
        assertTrue(clock.layers.isEmpty())
        assertEquals(full.clocks.getValue("com.clock/com.clock.Main").monoLayers, clock.monoLayers)
        assertEquals(mapOf(":BROWSER" to listOf(color(15))), r.special)
        assertEquals(mapOf(color(7) to PackExtras.Layers(color(8), null)), r.layers)
        assertEquals(full.categories, r.categories)
        assertEquals(full.dateBackgrounds, r.dateBackgrounds)
        assertEquals(full.darks, r.darks)
        // A dark picture goes with its icon or alone.
        assertTrue(full.mapFiles { if (it == color(19)) null else it }!!.darks.isEmpty())
        // Without the Monet minute hand too, nothing of the clock turns.
        assertTrue(full.mapFiles { if (it in lost + mask(14)) null else it }!!.clocks.isEmpty())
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
