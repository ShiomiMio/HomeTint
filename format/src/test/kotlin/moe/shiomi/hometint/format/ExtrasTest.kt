// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun locationsOfWhatPacksAndThemesHaveBeyondIcons() {
        // Monet day icons.
        assertEquals(LibraryZip.Kind.MONO_DAY, LibraryZip.kind("com.a/.monochrome_3.png", true))
        assertEquals("com.a/com.a.Cal" to 31, LibraryZip.dayOf("com.a/.com.a.Cal_monochrome_31.png", mono = true))
        assertNull(LibraryZip.dayOf("com.a/.monochrome_3.png"))
        // Colour icons of no app (§2.6), in a package's folder too.
        for (path in listOf("icons/.star_icon.png", ".star_icon.webp", "com.a/.star_icon.png")) {
            val item = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)
            assertEquals(path, LibraryZip.Kind.COLOR, item.kind)
            assertNull(path, LibraryZip.appOf(item))
        }
        assertNull(LibraryZip.kind("icons/._star_icon.png", true))
        assertNull(LibraryZip.kind("icons/.star_icon.png", false))
        // Layers (§2.7), beside an app's icon and beside one of no app.
        assertEquals("com.a/.icon_foreground.png" to "com.a/.icon_background.png", LibraryZip.layerPaths("com.a/icon.png"))
        assertEquals("com.a/.com.a.Main_icon_foreground.png" to "com.a/.com.a.Main_icon_background.png", LibraryZip.layerPaths("com.a/com.a.Main_icon.png"))
        assertEquals("icons/.star_icon_foreground.png" to "icons/.star_icon_background.png", LibraryZip.layerPaths("icons/.star_icon.png"))
        assertNull(LibraryZip.layerPaths("com.a/monochrome.png"))
        assertEquals(LibraryZip.Kind.LAYER, LibraryZip.kind("com.a/.icon_background.png", true))
        assertTrue(LibraryZip.layerOf("icons/.star_icon_foreground.png")!!.let { it.foreground && "icons/.star_icon.png" in it.icons })
        // (An icon whose extension is in capitals has its layers too.)
        val caps = LibraryZip.Scan("", LibraryInfo.PLAIN, listOf("com.a/icon.PNG", "com.a/.icon_foreground.png").map { LibraryZip.Item(it, it, LibraryZip.kind(it, true)!!) })
        assertEquals(listOf("com.a/icon.PNG" to "com.a/.icon_foreground.png"), LibraryZip.layered(caps).map { it.icon.path to it.foreground?.path })
        // Transparency as readers judge a Monet icon (§3): alpha under 250 on a grid of about 32 × 32 points.
        assertTrue(LibraryZip.hasTransparency(64, 64) { x, y -> if (x == 0 && y == 0) 249 else 255 })
        assertFalse(LibraryZip.hasTransparency(64, 64) { _, _ -> 250 })
        assertFalse(LibraryZip.hasTransparency(64, 64) { x, y -> if (x == 1 && y == 1) 0 else 255 })
        // Clocks (§2.8) and calendars' backgrounds (§2.9).
        assertEquals(LibraryZip.ClockLayer("com.a", false, 1), LibraryZip.clockOf("com.a/.clock_1.png"))
        assertEquals(LibraryZip.ClockLayer("com.a/com.a.Clock", true, 16), LibraryZip.clockOf("com.a/.com.a.Clock_clock_mono_16.png"))
        assertNull(LibraryZip.clockOf("com.a/.clock_17.png"))
        assertNull(LibraryZip.clockOf("com.a/.clock_0.png"))
        assertEquals(LibraryZip.Kind.MONO_CLOCK, LibraryZip.kind("com.a/.clock_mono_2.png", true))
        assertEquals("com.a/.clock_1.png", LibraryZip.appExtraPath("com.a", "clock_1.png"))
        assertEquals("com.a/.com.a.Cal_calendar_background.png", LibraryZip.appExtraPath("com.a/.Cal", "calendar_background.png"))
        assertEquals("com.a/com.a.Cal", LibraryZip.dateBackgroundOf("com.a/.com.a.Cal_calendar_background.png"))
        assertEquals(LibraryZip.Kind.DATE_BACKGROUND, LibraryZip.kind("com.a/.calendar_background.png", true))
        // Dynamic pictures (§2.11): by their names, of a package only, before any other kind a name could look like.
        assertEquals(LibraryZip.DynamicPicture("com.w", "most-cloudy-night"), LibraryZip.dynamicOf("com.w/.dynamic_most-cloudy-night.png"))
        assertEquals(LibraryZip.Kind.DYNAMIC, LibraryZip.kind("com.w/.dynamic_ic_weather_background.png", true))
        // (A colour icon for no app and its layers stay as they were, §2.6 and §2.7.)
        assertEquals(LibraryZip.Kind.COLOR, LibraryZip.kind("com.w/.dynamic_x_icon.png", true))
        for (layer in listOf("com.w/.dynamic_x_icon_foreground.png", "com.w/.dynamic_x_icon_background.png")) {
            assertNull(LibraryZip.dynamicOf(layer))
            assertEquals(LibraryZip.Kind.LAYER, LibraryZip.kind(layer, true))
        }
        assertEquals(LibraryZip.Kind.DYNAMIC, LibraryZip.kind("com.w/.dynamic_x_icons.png", true))
        assertEquals(LibraryZip.Kind.DYNAMIC, LibraryZip.kind("com.w/.dynamic_clock_1.png", true))
        for (bad in listOf("com.w/.dynamic_Sunny.png", "com.w/.dynamic_.png", "com.w/.dynamic_a b.png", "icons/x/.dynamic_sunny.png", "bad pkg/.dynamic_sunny.png")) {
            assertNull(bad, LibraryZip.dynamicOf(bad))
        }
        assertNull(LibraryZip.kind("com.w/.dynamic_sunny.png", false))
        assertEquals("com.w/.dynamic_sunny.png", LibraryZip.appExtraPath("com.w", "dynamic_sunny.png"))
        for (path in listOf("com.a/.clock_1.png", "com.a/.calendar_background.png", "com.a/.icon_foreground.png", "com.a/.monochrome_1.png",
            "com.a/.dynamic_sunny.png")) {
            assertNull(path, LibraryZip.appOf(LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)))
        }
    }

    @Test
    fun packDataIsReadPartByPart() {
        val d = LibraryZip.PackData(
            categories = listOf("" to listOf("icons/a.png"), "System" to listOf("com.a/icon.png", "icons/.b_icon.png")),
            special = mapOf(":BROWSER" to listOf("icons/.b_icon.png", "icons/b.png")),
            clocks = mapOf("com.c" to LibraryZip.Clock(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR), emptyList(), 10, 10, 30)),
        )
        assertEquals(d, LibraryZip.packData(LibraryZip.packDataJson(d).toByteArray()))
        val odd = """{"categories":[{"title":"x","icons":[]},{"icons":["../a.png","icons/b.png","icons/b.png"]}],
            "special":{"browser":["a.png"],":CAMERA":["a.png","b.png","c.png"]},
            "clocks":{"com.c":{"layers":["static"],"default":[1,2,3]},"com.d":{"layers":["what","minute"],"default":[25,-1]},"bad name":{"layers":["hour"]}}}"""
        val r = LibraryZip.packData(odd.toByteArray())!!
        // (An empty category goes; a path leaving the zip and one given twice too; the title "" when missing.)
        assertEquals(listOf("" to listOf("icons/b.png")), r.categories)
        assertEquals(mapOf(":CAMERA" to listOf("a.png", "b.png")), r.special)
        // (A clock with no hand goes; an unknown role is drawn as it is; the time within the clock's.)
        assertEquals(mapOf("com.d" to LibraryZip.Clock(listOf(LibraryZip.ClockRole.STATIC, LibraryZip.ClockRole.MINUTE), emptyList(), 1, 59, 0)), r.clocks)
        assertNull(LibraryZip.packData("[]".toByteArray()))
        assertTrue(LibraryZip.SPECIAL.matches(":LAUNCHER_ACTION_APP_DRAWER"))
        assertTrue(!LibraryZip.SPECIAL.matches(":1A") && !LibraryZip.SPECIAL.matches("BROWSER"))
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

    /** An alias takes its app's calendars, clock and calendar background where it has none of its own (§4.3). */
    @Test
    fun aliasesTakeTheirAppsExtras() {
        fun item(path: String) = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)
        val items = (1..31).map { item("com.a/.icon_$it.png") } + (1..31).map { item("com.a/.monochrome_$it.png") } +
            (1..31).map { item("com.c/.icon_$it.png") } +
            listOf(item("com.a/icon.png"), item("com.a/.calendar_background.png"), item("com.k/icon.png"), item("com.k/.clock_1.png"), item("com.k/.clock_2.png"),
                item("com.a/.icon_foreground.png"), item(".iconmask.png"), item("icons/.star_icon_background.png"),
                item("com.a/.dynamic_sunny.png"), item("com.a/.dynamic_rain.png"), item("com.c/.dynamic_snow.png"))
        val clock = LibraryZip.Clock(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR), emptyList(), 10, 10, 30)
        val aliases = mapOf("com.b" to "com.a", "com.c" to "com.a", "com.k2" to "com.k", "com.chain" to "com.b", "com.e/com.e.Main" to "com.a",
            "com.c/com.c.Main" to "com.a")
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T", aliases = aliases), items, packData = LibraryZip.PackData(clocks = mapOf("com.k" to clock)))
        // Own first, then aliases'; com.c keeps its own colour calendar; aliases don't chain.
        assertEquals(listOf("com.a", "com.c", "com.b", "com.e/com.e.Main", "com.c/com.c.Main"), LibraryZip.calendars(scan).map { it.target })
        assertEquals("com.c/.icon_1.png", LibraryZip.calendars(scan).first { it.target == "com.c" }.days[0].path)
        assertEquals("com.a/.icon_1.png", LibraryZip.calendars(scan).first { it.target == "com.b" }.days[0].path)
        assertEquals(listOf("com.a", "com.b", "com.c", "com.e/com.e.Main", "com.c/com.c.Main"), LibraryZip.calendars(scan, mono = true).map { it.target })
        assertEquals(listOf("com.k", "com.k2"), LibraryZip.clocks(scan).map { it.target })
        assertEquals(listOf("com.k/.clock_1.png", "com.k/.clock_2.png"), LibraryZip.clocks(scan)[1].layers.map { it.second.path })
        assertEquals(setOf("com.a", "com.b", "com.c", "com.e/com.e.Main", "com.c/com.c.Main"), LibraryZip.dateBackgrounds(scan).keys)
        // An app's dynamic pictures go as a whole: com.c keeps its own, com.b takes com.a's.
        val dynamic = LibraryZip.dynamicPictures(scan)
        // An entry point's alias gives its package its app's (not over the package's own).
        assertEquals(listOf("com.a", "com.c", "com.b", "com.e"), dynamic.keys.toList())
        assertEquals(listOf("sunny", "rain"), dynamic.getValue("com.e").keys.toList())
        assertEquals(listOf("sunny", "rain"), dynamic.getValue("com.b").keys.toList())
        assertEquals(listOf("snow"), dynamic.getValue("com.c").keys.toList())
        assertEquals("com.a", LibraryZip.extraAppOf(item("com.a/.dynamic_rain.png")))
        // Whose each extra is.
        assertEquals("com.a", LibraryZip.extraAppOf(item("com.a/.icon_foreground.png")))
        assertEquals("com.k", LibraryZip.extraAppOf(item("com.k/.clock_2.png")))
        assertEquals("com.a", LibraryZip.extraAppOf(item("com.a/.calendar_background.png")))
        assertNull(LibraryZip.extraAppOf(item(".iconmask.png")))
        assertNull(LibraryZip.extraAppOf(item("icons/.star_icon_background.png")))
        assertNull(LibraryZip.extraAppOf(item("com.a/icon.png")))
    }

    /** A package's own alias gives it dynamic pictures before an alias of one of its entry points, whatever the order. */
    @Test
    fun aPackagesOwnAliasComesBeforeItsEntryPointsForDynamicPictures() {
        fun item(path: String) = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)
        val items = listOf(item("com.a/icon.png"), item("com.a/.dynamic_sunny.png"), item("com.g/icon.png"), item("com.g/.dynamic_fog.png"))
        for (aliases in listOf(linkedMapOf("com.f/com.f.Main" to "com.a", "com.f" to "com.g"), linkedMapOf("com.f" to "com.g", "com.f/com.f.Main" to "com.a"))) {
            val dynamic = LibraryZip.dynamicPictures(LibraryZip.Scan("", LibraryInfo(2, "T", aliases = aliases), items))
            assertEquals(listOf("fog"), dynamic.getValue("com.f").keys.toList())
        }
        // Nor when the package's own alias's app has none: the package has its own alias's icon, not the entry point's.
        val bare = listOf(item("com.a/icon.png"), item("com.a/.dynamic_sunny.png"), item("com.g/icon.png"))
        val aliases = linkedMapOf("com.f/com.f.Main" to "com.a", "com.f" to "com.g", "com.e/com.e.Main" to "com.a")
        val dynamic = LibraryZip.dynamicPictures(LibraryZip.Scan("", LibraryInfo(2, "T", aliases = aliases), bare))
        assertEquals(listOf("com.a", "com.e"), dynamic.keys.toList())
    }

    /** Dark pictures of what isn't an app's still icon (§2.12): a calendar's days and background, a clock's colour layers. */
    @Test
    fun darkPicturesOfLiveIcons() {
        for (path in listOf("com.a/.icon_1_dark.png", "com.a/.com.a.Cal_icon_31_dark.webp", "com.a/.clock_2_dark.png", "com.a/.com.a.Clock_clock_16_dark.png",
            "com.a/.calendar_background_dark.png", "com.a/.com.a.Cal_calendar_background_dark.png", "com.a/.icon_dark.png", "icons/.star_icon_dark.png")) {
            assertEquals(path, LibraryZip.Kind.DARK, LibraryZip.kind(path, true))
            assertNull(path, LibraryZip.kind(path, false))
        }
        // (Monet pictures need none; no such day or layer; a dynamic picture keeps its own name.)
        for (path in listOf("com.a/.monochrome_1_dark.png", "com.a/.clock_mono_1_dark.png", "com.a/.icon_32_dark.png", "com.a/.clock_17_dark.png",
            "com.a/.iconmask_dark.png", "x/y/.clock_1_dark.png", "com.a/._dark.png")) assertNull(path, LibraryZip.kind(path, true))
        assertEquals(LibraryZip.Kind.DYNAMIC, LibraryZip.kind("com.a/.dynamic_clock_1_dark.png", true))
        assertEquals("com.a/.clock_2_dark.png", LibraryZip.darkPath("com.a/.clock_2.png"))
        assertEquals("com.a/.com.a.Cal_icon_3_dark.webp", LibraryZip.darkPath("com.a/.com.a.Cal_icon_3.png", "webp"))
        assertEquals("com.a/.calendar_background_dark.png", LibraryZip.darkPath("com.a/.calendar_background.png"))

        fun item(path: String) = LibraryZip.Item(path, path, LibraryZip.kind(path, true)!!)
        val items = (1..31).flatMap { listOf(item("com.a/.icon_$it.png"), item("com.a/.icon_${it}_dark.png")) } +
            (1..31).map { item("com.b/.icon_$it.png") } + (1..30).map { item("com.b/.icon_${it}_dark.png") } +
            listOf("com.a/icon.png", "com.a/.calendar_background.png", "com.a/.calendar_background_dark.png", "com.b/icon.png", "com.b/.icon_dark.png",
                "com.k/icon.png", "com.k/.clock_1.png", "com.k/.clock_1_dark.png", "com.k/.clock_2.png", "com.n/.clock_1_dark.png").map(::item)
        val clock = LibraryZip.Clock(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR), emptyList(), 10, 10, 30)
        val scan = LibraryZip.Scan("", LibraryInfo(2, "T", aliases = mapOf("com.k2" to "com.k")), items, packData = LibraryZip.PackData(clocks = mapOf("com.k" to clock)))
        val darks = LibraryZip.darks(scan).mapKeys { it.key.path }.mapValues { it.value.path }
        assertEquals("com.a/.icon_5_dark.png", darks["com.a/.icon_5.png"])
        assertEquals("com.a/.calendar_background_dark.png", darks["com.a/.calendar_background.png"])
        assertEquals("com.b/.icon_dark.png", darks["com.b/icon.png"])
        // (One beside no picture is not used.)
        assertFalse("com.n/.clock_1_dark.png" in darks.values)
        // A calendar's days all have a dark picture, or none is used.
        val cals = LibraryZip.calendars(scan).associateBy { it.target }
        assertEquals("com.a/.icon_31_dark.png", LibraryZip.darkDays(cals.getValue("com.a"), LibraryZip.darks(scan))!![30].path)
        assertNull(LibraryZip.darkDays(cals.getValue("com.b"), LibraryZip.darks(scan)))
        // A clock's layer without one is the same in dark mode, an alias's clock too.
        for (c in LibraryZip.clocks(scan)) {
            assertEquals(listOf("com.k/.clock_1_dark.png", "com.k/.clock_2.png"), LibraryZip.darkLayers(c, LibraryZip.darks(scan))!!.map { it.second.path })
        }
        assertEquals("com.a", LibraryZip.extraAppOf(item("com.a/.icon_5_dark.png")))
        assertEquals("com.a/com.a.Clock", LibraryZip.extraAppOf(item("com.a/.com.a.Clock_clock_1_dark.png")))
        assertEquals("com.a", LibraryZip.extraAppOf(item("com.a/.calendar_background_dark.png")))
        // Which picture a dark one is for counts where apps are compared: the dark dial isn't the dark hand.
        fun key(path: String) = Dedupe.extrasKeys(listOf(item(path) to "x")).values.single()
        assertFalse(key("com.k/.clock_1_dark.png") == key("com.k/.clock_2_dark.png"))
        assertEquals(key("com.k/.clock_1_dark.png"), key("com.m/.clock_1_dark.png"))
    }

    /** What HomeTint read before 1.1.0's dark clocks (its rules then): none of the new files is anything to it. */
    @Test
    fun olderVersionsIgnoreThem() {
        val dark = Regex("^\\.([^._][^/]{0,199}_icon|icon)_dark$")
        val clock = Regex("^\\.(?:(.+)_)?clock_(mono_)?([1-9]|1[0-6])$")
        val day = Regex("^\\.(?:(.+)_)?(icon|monochrome)_([1-9]|[12][0-9]|3[01])$")
        val background = Regex("^\\.(?:(.+)_)?calendar_background$")
        val pick = Regex("^\\.([^._][^/]{0,199})_icon$")
        val layer = Regex("^\\.([^._][^/]{0,199}_icon|icon)_(foreground|background)$")
        for (stem in listOf(".icon_1_dark", ".com.a.Cal_icon_31_dark", ".clock_2_dark", ".com.a.Clock_clock_16_dark", ".calendar_background_dark")) {
            for (r in listOf(dark, clock, day, background, pick, layer)) assertFalse("$stem $r", r.matches(stem))
        }
    }

    @Test
    fun calendarTextInDarkMode() {
        val t = LibraryZip.CalendarText(1, 2, null, LibraryZip.CalendarText(null, 3, null))
        assertEquals(t, LibraryZip.packData(LibraryZip.packDataJson(LibraryZip.PackData(calendarText = t)).toByteArray())?.calendarText)
        assertEquals(LibraryZip.CalendarText(1, 3, null), t.inDark)
        fun read(json: String) = LibraryZip.packData("{\"calendarText\":$json}".toByteArray())?.calendarText
        assertEquals(LibraryZip.CalendarText(null, null, null, LibraryZip.CalendarText(null, 0xFFFFFFFF.toInt(), null)), read("""{"dark":{"date":"#FFF"}}"""))
        assertEquals(LibraryZip.CalendarText(0xFFFF0000.toInt(), null, null), read("""{"weekday":"#F00","dark":{"date":"white","dark":{"date":"#FFF"}}}"""))
        assertNull(read("""{"dark":"#FFF"}"""))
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
