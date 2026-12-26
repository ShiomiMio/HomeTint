// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** HyperOS (.mtz), OriginOS (.itz) and ColorOS (.ctd) themes, rewritten as Huawei themes and read from there as libraries. */
class ForeignThemeTest {
    private val dir: File = Files.createTempDirectory("foreign").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun png(side: Int = 192) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, (side shr 8).toByte(), side.toByte(), 0, 0, (side shr 8).toByte(), side.toByte(), 8, 6, 0, 0, 0, 0, 0, 0)

    private fun zipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun file(entries: List<Pair<String, ByteArray>>) = File.createTempFile("theme", ".zip", dir).apply { writeBytes(zipBytes(entries)) }

    /** Hands placed as HwtPictures places them, told by size: the canvas's side, and what was asked. */
    private val placing = object : HwtTheme.Pictures {
        val asked = ArrayList<String>()
        override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray? = null
        override fun square(hand: ByteArray): ByteArray = hand
        override fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): HwtTheme.Fallback? = null
        override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray? = null
        override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray =
            png(width).also { asked += layers.joinToString(" + ") { "${ImageHeader.size(it.picture)} at ${it.left},${it.top} turned ${it.degrees}" } + " on ${width}x$height" }
    }

    /** [f] as a Huawei theme, then as a library: the icons module's names and the library's icons. */
    private fun convert(f: File, pictures: HwtTheme.Pictures? = null, hwtNames: MutableList<String>? = null): Pair<List<String>, LibraryZip.Scan> {
        val hwt = File.createTempFile("hwt", ".hwt", dir)
        ZipFile(f).use { z ->
            val kind = ForeignTheme.kindOf(z)!!
            hwt.outputStream().use { ForeignTheme.toHwt(z, kind, it, 64L shl 20, File(dir, "tmp"), pictures) }
        }
        if (hwtNames != null) ZipFile(hwt).use { z ->
            val module = z.getInputStream(z.getEntry(HwtTheme.ICONS)).readBytes()
            java.util.zip.ZipInputStream(module.inputStream()).use { zin -> generateSequence { zin.nextEntry }.forEach { hwtNames += it.name } }
        }
        val names = ZipFile(hwt).use { z -> HwtTheme.icons(z, 64L shl 20) }
        val lib = File.createTempFile("lib", ".zip", dir)
        ZipFile(hwt).use { z -> lib.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, { null }, pictures) } }
        return names to ZipFile(lib).use { z -> LibraryZip.scan(z) { e -> z.getInputStream(e).use(ImageHeader::usable) } }
    }

    private val miui = """<?xml version="1.0" encoding="UTF-8"?>
        <theme><title>Pure</title><designer>D</designer><author>A</author><version>1.0.2</version><description>Clean</description></theme>""".toByteArray()

    @Test
    fun hyperOsIconsTakeTheLargestDensityAndNames() {
        val f = file(listOf(
            "description.xml" to miui,
            "icons" to zipBytes(listOf(
                "transform_config.xml" to "<IconTransform/>".toByteArray(),
                "res/drawable-xhdpi/com.a.png" to png(96),
                "res/drawable-xxhdpi/com.a.png" to png(144),
                "res/drawable-sw720dp-xxhdpi/com.a.png" to png(100),
                "res/drawable-xxhdpi/com.b#com.b.Main.png" to png(),
                "res/drawable-xxhdpi/com.c#.Start.png" to png(),
                "res/drawable-xxhdpi/com.android.gallery.png" to png(),
                "res/drawable-xxhdpi/icon_mask.png" to png(),
                "nightmode/res/drawable-xxhdpi/com.d.png" to png(),
                "res/drawable-xxhdpi/not a name.png" to png(),
            )),
            "dynamicicons" to zipBytes(listOf(
                "layer_animating_icons/com.android.calendar/0/fancy/bg.png" to png(),
                "layer_animating_icons/com.android.deskclock/0/quiet/quietImage.png" to png(),
            )),
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.HYPEROS, ForeignTheme.kindOf(it)) }
        val (names, lib) = convert(f)
        assertEquals(setOf("com.a", "com.b.Main", "com.c.Start", "com.android.gallery", "com.miui.gallery", "com.android.deskclock"), names.toSet())
        assertEquals("Pure", lib.info.name)
        assertEquals("1.0.2", lib.info.version)
    }

    private fun hand(w: Int, h: Int) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, (w shr 8).toByte(), w.toByte(), 0, 0, (h shr 8).toByte(), h.toByte(), 8, 6, 0, 0, 0, 0, 0, 0)

    private val clockManifest = """<?xml version="1.0" encoding="utf-8"?>
        <Icon version="1" width="351" height="351" frameRate="0" useVariableUpdater="DateTime.Minute" screenWidth="1080">
            <ExternalCommands><!-- resume --><Trigger action="resume"><FrameRateCommand rate="5" /></Trigger></ExternalCommands>
            <Image x="351 / 2" y="351 / 2" align="center" alignV="center" src="bg.png" />
            <Image name="m" x="351 / 2" y="351 / 2" align="center" alignV="center" pivotX="17 / 2" pivotY="197 / 2" rotation="#minute * 6" src="m.png" />
            <Image name="h" x="351 / 2" y="351 / 2" align="center" alignV="center" pivotX="17 / 2" pivotY="197 / 2" rotation="#hour12 * 30 + #minute / 2" src="h.png" />
        </Icon>""".toByteArray()

    @Test
    fun hyperOsNightIconsMaskAndClock() {
        val square = "M 0 0 L 100 0 L 100 100 L 0 100 Z"
        val f = file(listOf(
            "description.xml" to miui,
            "icons" to zipBytes(listOf(
                "transform_config.xml" to """<IconTransform><Config name="ConfigIconMask" value="M 0 42.7 C 0 27.7 0 20.3 2.9 14.6 C 5.5 9.5 9.5 5.5 14.6 2.9 C 20.3 0 27.7 0 42.7 0 L 57.3 0 C 72.3 0 79.7 0 85.4 2.9 C 90.5 5.5 94.5 9.5 97.1 14.6 C 100 20.3 100 27.7 100 42.7 V 57.3 C 100 72.3 100 79.7 97.1 85.4 C 94.5 90.5 90.5 94.5 85.4 97.1 C 79.7 100 72.3 100 57.3 100 H 42.7 C 27.7 100 20.3 100 14.6 97.1 C 9.5 94.5 5.5 90.5 2.9 85.4 C 0 79.7 0 72.3 0 57.3 L 0 42.7 Z" /></IconTransform>""".toByteArray(),
                "res/drawable-xxhdpi/com.a.png" to png(144),
                "nightmode/res/drawable-xxhdpi/com.a.png" to png(145),
                "nightmode/res/drawable-xxhdpi/com.gone.png" to png(146),
            )),
            "dynamicicons" to zipBytes(listOf(
                "layer_animating_icons/com.android.deskclock/config.xml" to
                    """<Config><Variables><Variable name="layer0" value="0" type="string" /><Variable name="layer1" value="1" type="string" />
                    <Variable name="layer_only_quiet0" value="true" type="string" /><Variable name="layer_only_fancy1" value="true" type="string" /></Variables></Config>""".toByteArray(),
                "layer_animating_icons/com.android.deskclock/0/fancy/bg.png" to png(351),
                "layer_animating_icons/com.android.deskclock/0/quiet/quietImage.png" to png(351),
                "layer_animating_icons/com.android.deskclock/0/fancy/manifest.xml" to clockManifest,
                "layer_animating_icons/com.android.deskclock/1/fancy/bg.png" to png(351),
                "layer_animating_icons/com.android.deskclock/1/fancy/h.png" to hand(17, 197),
                "layer_animating_icons/com.android.deskclock/1/fancy/m.png" to hand(17, 197),
                "layer_animating_icons/com.android.deskclock/1/fancy/manifest.xml" to clockManifest,
                "layer_animating_icons/com.android.deskclock/1/quiet/quietImage.png" to png(),
            )),
        ))
        val module = ArrayList<String>()
        val (_, lib) = convert(f, placing, module)
        assertTrue("com.a/dark.png" in module)
        assertTrue("com.gone/dark.png" !in module)
        assertTrue("icon_mask.png" in module)
        // (A layer's middle two thirds show.) The dial: the still layer and the clock's face; each hand pointing at 12 as it is drawn.
        assertTrue("(351, 351) at -58.5,-58.5 turned 0.0 + (351, 351) at -58.5,-58.5 turned 0.0 on 234x234" in placing.asked)
        assertTrue("(17, 197) at 108.5,18.5 turned -0.0 on 234x234" in placing.asked)
        assertTrue("dynamic_icons/com.android.deskclock/ic_deskclock_dial.png" in module)
        assertTrue("hometint/com.android.deskclock/clock_4.png" in module)
        val paths = lib.items.map { it.path }
        assertTrue("com.a/.icon_dark.png" in paths)
        assertEquals(mapOf(lib.items.first { it.path == "com.a/icon.png" } to lib.items.first { it.path == "com.a/.icon_dark.png" }), LibraryZip.darks(lib))
        val clock = LibraryZip.clocks(lib).single()
        assertEquals("com.android.deskclock", clock.target)
        // (As HyperOS draws it: the still layer, the face, then the hands in the manifest's order.)
        assertEquals(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.STATIC, LibraryZip.ClockRole.MINUTE, LibraryZip.ClockRole.HOUR),
            clock.layers.map { it.first })
        // (Without the pictures' work, no clock.)
        assertTrue(LibraryZip.clocks(convert(f).second).isEmpty())
        // The shape: the corners clear, the middle covered.
        val mask = HyperOsParts.maskPng(square)!!.let { javax.imageio.ImageIO.read(it.inputStream()) }
        assertEquals(255, mask.getRGB(128, 128) ushr 24)
        val rounded = HyperOsParts.iconMaskPath("""<Config name="ConfigIconMask" value="M 0 42.7 C 0 27.7 0 20.3 2.9 14.6 L 14.6 2.9 C 20.3 0 27.7 0 42.7 0 L 100 0 L 100 100 L 0 100 Z" />""".toByteArray())!!
        val r = javax.imageio.ImageIO.read(HyperOsParts.maskPng(rounded)!!.inputStream())
        assertEquals(0, r.getRGB(0, 0) ushr 24)
        assertEquals(255, r.getRGB(128, 128) ushr 24)
        assertEquals(255, r.getRGB(255, 255) ushr 24)
    }

    @Test
    fun hyperOsLayeredIconsBecomeIconsInLayers() {
        // (Sizes tell the pictures apart: the layers of each app are a hundred apart.)
        val d = "res/drawable-xxhdpi/"
        val f = file(listOf(
            "description.xml" to miui,
            "icons" to zipBytes(listOf(
                d + "com.two/0.png" to png(300), d + "com.two/1.png" to png(303),
                "res/drawable-xhdpi/com.two/1.png" to png(200),
                "nightmode/" + d + "com.two/1.png" to png(306),
                d + "com.three/0.png" to png(330), d + "com.three/1.png" to png(333), d + "com.three/2.png" to png(336),
                // One layer, a gap in the layers, an icon that has a picture of its own too: as before.
                d + "com.one/0.png" to png(), d + "com.gap/0.png" to png(), d + "com.gap/2.png" to png(),
                d + "com.flat.png" to png(150), d + "com.flat/0.png" to png(), d + "com.flat/1.png" to png(),
                // The calculator, which HyperOS looks up under another name; a foreground that is no picture; a live icon.
                d + "com.android.calculator2/0.png" to png(), d + "com.android.calculator2/1.png" to png(),
                d + "com.bad/0.png" to png(), d + "com.bad/1.png" to ByteArray(40),
                d + "com.live/0.png" to png(), d + "com.live/1.png" to png(),
                "fancy_icons/com.live/quiet/quietImage.png" to png(180),
                d + "com.android.calendar/0.png" to png(), d + "com.android.calendar/1.png" to png(),
                "fancy_icons/com.android.calendar/quiet/quietImage.png" to png(180),
            )),
        ))
        val drawn = ArrayList<String>()
        val pictures = object : HwtTheme.Pictures by placing {
            private fun side(b: ByteArray?) = b?.let(ImageHeader::size)?.first
            override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray = png(200).also { drawn += "flat ${side(foreground)} on ${side(background)}" }
            override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray = png(339).also { drawn += "${side(upon)} over ${side(plate)}" }
        }
        val module = ArrayList<String>()
        val (names, lib) = convert(f, pictures, module)
        assertEquals(setOf("com.flat", "com.live"), names.toSet())
        assertTrue(module.containsAll(listOf("com.two/background.png", "com.two/foreground.png", "com.two/dark.png")))
        for (name in listOf("com.bad", "com.flat", "com.live")) assertTrue(module.none { it.startsWith("$name/") })
        // The dark picture of the dark layer on the light one; layers over the first two put together.
        assertTrue(drawn.containsAll(listOf("flat 306 on 300", "flat 303 on 300", "336 over 333", "flat 339 on 330")))
        val paths = lib.items.map { it.path }
        // (Of the two calculators with one picture, the library keeps one.)
        assertEquals(setOf("com.two", "com.three", "com.flat", "com.miui.calculator", "com.live"),
            paths.filter { it.endsWith("/icon.png") }.map { it.substringBefore('/') }.toSet())
        assertTrue(paths.containsAll(listOf("com.two/icon.png", "com.two/.icon_foreground.png", "com.two/.icon_background.png", "com.two/.icon_dark.png")))
        // (An icon each, not one a layer.)
        ZipFile(f).use { z ->
            assertEquals(7, ByteArrayOutputStream().use { ForeignTheme.toHwt(z, ForeignTheme.Kind.HYPEROS, it, 64L shl 20, File(dir, "tmp"), pictures) })
        }
    }

    @Test
    fun damagedIconIsLeftOut() {
        val noise = png() + ByteArray(4000) { (it * 31 % 251).toByte() }
        val icons = zipBytes(listOf("res/drawable-xxhdpi/com.a.png" to png(), "res/drawable-xxhdpi/com.b.png" to noise, "res/drawable-xxhdpi/com.c.png" to png(),
            // (A name that would use up the stack.)
            "fancy_icons/a" + ".b".repeat(30_000) + "/quiet/quietImage.png" to png()))
        // (The middle of the second one's data.)
        val at = String(icons, Charsets.ISO_8859_1).indexOf("com.b.png") + 9
        for (i in at until at + 60) icons[i] = 0xff.toByte()
        val (names, _) = convert(file(listOf("description.xml" to miui, "icons" to icons)))
        assertEquals(setOf("com.a", "com.c"), names.toSet())
    }

    /** Texts made to keep a pattern busy for minutes: read, or not, in a moment. */
    @Test(timeout = 20_000)
    fun textsMadeToTakeForeverDoNot() {
        fun oneUi(json: String) = ForeignTheme.identify(listOf("AndroidManifest.xml", "assets/themes.json")) { n, _ ->
            json.toByteArray().takeIf { n == "assets/themes.json" }
        }?.description?.title
        assertEquals("Night \"1\"", oneUi("{\"header\":{\"id\":1,\"title\":\"Night \\\"1\\\"\"}}"))
        assertEquals("", oneUi("\"header\":{".repeat(26_000)))
        assertEquals("", oneUi("\"header\":{\"title\":\"" + "a".repeat(200_000)))
        val titles = "<theme><titles>" + "<title ".repeat(9_000) + "</titles></theme>"
        assertEquals("", ForeignTheme.description(titles.toByteArray()).title)
        assertFalse(Safe.isPackage("a" + ".b".repeat(30_000)))
    }

    @Test
    fun hyperOsClockManifestsReadOnlyAsTheyDraw() {
        val sizes = mapOf("bg.png" to (351 to 351), "h.png" to (17 to 197), "m.png" to (17 to 197), "s.png" to (9 to 300))
        fun live(m: String) = HyperOsParts.live("", HyperOsParts.Form.FANCY, "c", { p -> if (p == "fancy_icons/c/manifest.xml") m.toByteArray() else null }) {
            sizes[it.removePrefix("fancy_icons/c/")]
        }
        val ok = String(clockManifest)
        val clock = live(ok)!!
        assertEquals(listOf("fancy_icons/c/bg.png", "fancy_icons/c/m.png", "fancy_icons/c/h.png"), clock.parts.map { it.src })
        assertTrue(clock.isClock)
        assertEquals(listOf(0, 0, 0), listOf(clock.hour, clock.minute, clock.second))
        // Text, a hand turned from another point or at another pace, a sized picture, one out of the folder: not read.
        assertNull(live(ok.replace("</Icon>", "<DateTime format=\"HH\"/></Icon>")))
        assertNull(live(ok.replace("pivotY=\"197 / 2\" rotation=\"#minute", "pivotY=\"10\" rotation=\"#minute")))
        assertNull(live(ok.replace("#minute * 6\"", "#minute * 5\"")))
        assertNull(live(ok.replace("src=\"bg.png\"", "src=\"bg.png\" w=\"100\"")))
        assertNull(live(ok.replace("src=\"m.png\"", "src=\"../m.png\"")))
        // Hands drawn at another time (10:10, as HomeTint writes them), a second hand and a picture over the hands: read.
        val other = live(ok.replace("#minute * 6\"", "#minute * 6 + 300\"").replace("#hour12 * 30 + #minute / 2\"", "#hour12 * 30 + #minute / 2 - 305\"")
            .replace("</Icon>", "<Image x=\"171\" y=\"25.5\" pivotX=\"4.5\" pivotY=\"150\" rotation=\"#second * 6\" src=\"s.png\"/><Image src=\"bg.png\"/></Icon>"))!!
        assertEquals(listOf(10, 10, 0), listOf(other.hour, other.minute, other.second))
        assertEquals(HyperOsParts.Role.SECOND, other.parts[3].role)
        assertEquals(HyperOsParts.Role.STILL, other.parts[4].role)
        assertEquals(60.0, other.angles.getValue(HyperOsParts.Role.MINUTE), 1e-9)
        // A hidden second hand and what would show it (HyperOS 4's clock): as if it weren't there; one half shown: not read.
        val hidden = ok.replace("</Icon>", "<Image name=\"s\" src=\"s.png\" rotation=\"#second * 6\" alpha=\"0\"/><Function name=\"show\"><FolmeCommand target=\"s\" command=\"to\"/></Function></Icon>")
        assertEquals(3, live(hidden)!!.parts.size)
        assertNull(live(hidden.replace("alpha=\"0\"", "alpha=\"120\"")))
        assertNull(live(hidden.replace("target=\"s\"", "target=\"m\"")))
        assertNull(live(ok.replace("</Icon>", "<Image src=\"bg.png\"/>".repeat(1000) + "</Icon>")))
        // (Many comments that never end: read in no time.)
        assertEquals(3, live(ok.replace("</Icon>", "</Icon>" + "<!--".repeat(15_000)))!!.parts.size)
        // (An attribute's name of a hundred thousand letters: in no time too.)
        assertNull(live(ok.replace("<Icon ", "<Icon " + "a".repeat(100_000) + " ").replace("src=\"bg.png\"", "a".repeat(400_000))))
        // Hands that disagree on the time: not read.
        assertNull(live(ok.replace("#minute * 6\"", "#minute * 6 + 90\"")))
        assertEquals(175.5, HyperOsParts.eval("351 / 2"))
        assertEquals(-4.0, HyperOsParts.eval("-(1 + 3) * 2 / 2"))
        assertNull(HyperOsParts.eval("int(3)"))
        assertNull(HyperOsParts.eval("1 / 0"))
        assertNull(HyperOsParts.eval("#minute * 6"))
        assertNull(HyperOsParts.flatten("M 0 0 A 10 10 0 0 1 20 20 Z"))
    }

    private val calendarConfig = """<Config><Variables><Variable name="layer0" value="0" type="string" /><Variable name="layer1" value="1" type="string" />
        <Variable name="layer2" value="2" type="string" /><Variable name="layer_only_quiet0" value="true" type="string" />
        <Variable name="layer_only_fancy1" value="true" type="string" /><Variable name="layer_only_fancy2" value="true" type="string" /></Variables></Config>""".toByteArray()

    @Test
    fun hyperOsCalendarsKeepTheirDaysAndTextColours() {
        val day = """<Icon version="1" frameRate="0" width="351" height="351" screenWidth="1080" useVariableUpdater="DateTime.Day">
            <Image x="351/2" y="351/2+18" align="center" alignV="center" src="num.png" srcid="#date" cornerRadius="0" /></Icon>""".toByteArray()
        val week = """<Icon version="1" frameRate="0" width="351" height="351" screenWidth="1080">
            <Text name="w" x="351/2" y="351/2-72" align="center" alignV="center" size="44" color="#3482FF" textExp="formatDate('E',#time_sys)" /></Icon>""".toByteArray()
        val f = file(listOf(
            "description.xml" to miui,
            "icons" to zipBytes(listOf("res/drawable-xxhdpi/com.a.png" to png(144))),
            "dynamicicons" to zipBytes(listOf(
                "layer_animating_icons/com.android.calendar/config.xml" to calendarConfig,
                "layer_animating_icons/com.android.calendar/0/quiet/quietImage.png" to png(351),
                "layer_animating_icons/com.android.calendar/1/fancy/manifest.xml" to day,
                "layer_animating_icons/com.android.calendar/2/fancy/manifest.xml" to week,
                "layer_animating_icons/com.android.calendar/quiet/quietImage.png" to png(351),
            ) + (1..31).map { "layer_animating_icons/com.android.calendar/1/fancy/num_$it.png" to hand(if (it < 10) 57 else 114, 172) }),
        ))
        val module = ArrayList<String>()
        placing.asked.clear()
        val (names, lib) = convert(f, placing, module)
        // (Its still picture shows one day: not the calendar's icon.)
        assertFalse("com.android.calendar" in names)
        assertTrue("dynamic_icons/com.android.calendar/calendar_background.png" in module)
        assertEquals(31, module.count { it.startsWith("hometint/com.android.calendar/icon_") })
        // Each day centred where the manifest centres it, by its own width.
        assertTrue("(351, 351) at -58.5,-58.5 turned 0.0 + (57, 172) at 88.5,49.0 turned 0.0 on 234x234" in placing.asked)
        assertTrue("(351, 351) at -58.5,-58.5 turned 0.0 + (114, 172) at 60.0,49.0 turned 0.0 on 234x234" in placing.asked)
        val paths = lib.items.map { it.path }.toSet()
        assertTrue((1..31).all { "com.android.calendar/.icon_$it.png" in paths })
        assertTrue("com.android.calendar/.calendar_background.png" in paths)
        assertEquals(0xFF3482FF.toInt(), lib.packData.calendarText?.weekday)
        assertNull(lib.packData.calendarText?.date)
    }

    @Test
    fun hyperOsLiveIconsOfTheIconsModuleComeFirst() {
        // (As HomeTint writes them: a face, then hands drawn at 10:10 on the whole canvas.)
        val face = """<Icon version="1" width="351" height="351" frameRate="0" screenWidth="1080"><Image x="0" y="0" src="bg.png"/></Icon>""".toByteArray()
        val hands = """<Icon version="1" width="351" height="351" frameRate="0" screenWidth="1080" useVariableUpdater="DateTime.Minute">
            <Image x="0" y="0" pivotX="175.50" pivotY="175.50" rotation="#hour12 * 30 + #minute / 2 - 305" src="hand0.png"/>
            <Image x="0" y="0" pivotX="175.50" pivotY="175.50" rotation="#minute * 6 - 60" src="hand1.png"/></Icon>""".toByteArray()
        val config = """<Config><Variables><Variable name="layer0" value="0" type="string" /><Variable name="layer1" value="1" type="string" />
            <Variable name="layer_only_fancy0" value="false" type="string" /><Variable name="layer_only_fancy1" value="true" type="string" />
            <Variable name="layer_only_quiet0" value="true" type="string" /><Variable name="layer_only_quiet1" value="false" type="string" /></Variables></Config>""".toByteArray()
        val root = "layer_animating_icons/com.android.deskclock/"
        val f = file(listOf(
            "description.xml" to miui,
            "icons" to zipBytes(listOf(
                "res/drawable-xxhdpi/com.android.deskclock.png" to png(144),
                root + "config.xml" to config,
                root + "0/fancy/manifest.xml" to face,
                root + "0/fancy/bg.png" to png(351),
                root + "0/quiet/quietImage.png" to png(351),
                root + "1/fancy/manifest.xml" to hands,
                root + "1/fancy/hand0.png" to png(351),
                root + "1/fancy/hand1.png" to png(351),
            )),
            // (The dynamicicons module's own clock gives way.)
            "dynamicicons" to zipBytes(listOf(root + "config.xml" to config)),
        ))
        placing.asked.clear()
        val (_, lib) = convert(f, placing)
        val clock = LibraryZip.clocks(lib).single()
        assertEquals(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR, LibraryZip.ClockRole.MINUTE), clock.layers.map { it.first })
        assertEquals(listOf(10, 10, 0), with(lib.packData.clocks.getValue("com.android.deskclock")) { listOf(hour, minute, second) })
        // Huawei's hands turned back to 12.
        assertTrue("(351, 351) at -58.5,-58.5 turned -305.0 on 234x234" in placing.asked)
        assertTrue("(351, 351) at -58.5,-58.5 turned -60.0 on 234x234" in placing.asked)
    }

    @Test
    fun originOsIconsAndDescription() {
        val vivo = """<?xml version="1.0" encoding="utf-8"?>
            <theme><version><![CDATA[3.0.0]]></version>
            <titles><title locale="zh_CN"><![CDATA[默认版]]></title><title locale="en_US"><![CDATA[Default]]></title></titles>
            <authors><author locale="zh_CN"><![CDATA[vivo]]></author></authors></theme>""".toByteArray()
        val f = file(listOf(
            "description.xml" to vivo,
            "icons/com.a.png" to png(),
            "icons/com.a_1x1.png" to png(),
            "icons/com.b.ui.Main.png" to png(),
            "launcher/icon_mask.png" to png(),
            "launcher/icon_bg.png" to png(),
            "themeicon/icons.zip" to zipBytes(listOf("com.c.png" to png(), "com.a.png" to png(10))),
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.ORIGINOS, ForeignTheme.kindOf(it)) }
        val d = ForeignTheme.description(vivo)
        assertEquals("Default", d.title)
        assertEquals("默认版", d.titleCn)
        assertEquals("vivo", d.author)
        assertEquals("3.0.0", d.version)
        val (names, _) = convert(f)
        assertEquals(setOf("com.a", "com.b.ui.Main", "com.c"), names.toSet())
    }

    @Test
    fun originOsLiveIconsBecomeClocksAndCalendars() {
        val vivo = "<theme><titles><title locale=\"en_US\"><![CDATA[Live]]></title></titles></theme>".toByteArray()
        val clock = "icons/dynamic_icon/com.android.BBKClock/"
        val cal = "icons/dynamic_icon/com.bbk.calendar/"
        val f = file(listOf(
            "description.xml" to vivo,
            "icons/com.a.png" to png(),
            clock + "manifest.xml" to "<clock><enableClock>true</enableClock><hourleftoffset>-3</hourleftoffset><hourtopoffset>-24</hourtopoffset><minleftoffset>-4</minleftoffset><mintopoffset>-10</mintopoffset></clock>".toByteArray(),
            clock + "res/drawable-sw360dp-xxhdpi/clock_dial.png" to png(240),
            clock + "res/drawable-sw360dp-xxhdpi/clock_hour.png" to hand(17, 80),
            clock + "clock_minute.png" to hand(17, 110),
            cal + "manifest.xml" to "<c><calendar>false</calendar><dateimage>true</dateimage></c>".toByteArray(),
        ) + (1..31).map { cal + "$it.png" to png(240) } + listOf(
            "icons/dynamic_icon/com.vivo.weather/manifest.xml" to "<w/>".toByteArray(),
            "icons/dynamic_icon/com.vivo.weather/dynamic_weather_sun.png" to png(),
        ))
        val module = ArrayList<String>()
        placing.asked.clear()
        val (_, lib) = convert(f, placing, module)
        // Each hand placed by its offsets from the dial's middle, turned half round.
        assertTrue("(17, 80) at 117.0,96.0 turned 180.0 on 240x240" in placing.asked)
        assertTrue("(17, 110) at 116.0,110.0 turned 180.0 on 240x240" in placing.asked)
        assertTrue("dynamic_icons/com.vivo.weather/dynamic_weather_sun.png" in module)
        val paths = lib.items.map { it.path }.toSet()
        assertTrue((1..31).all { "com.bbk.calendar/.icon_$it.png" in paths })
        assertEquals(listOf(LibraryZip.ClockRole.BACKGROUND, LibraryZip.ClockRole.HOUR, LibraryZip.ClockRole.MINUTE),
            LibraryZip.clocks(lib).single().layers.map { it.first })
    }

    @Test
    fun originOsClockKeepsWhatCanBeDrawn() {
        val clock = "icons/dynamic_icon/com.android.BBKClock/"
        fun roles(hour: ByteArray, second: ByteArray): List<LibraryZip.ClockRole>? {
            val f = file(listOf(
                "description.xml" to "<theme><titles><title locale=\"en_US\">Live</title></titles></theme>".toByteArray(),
                "icons/com.a.png" to png(),
                clock + "manifest.xml" to "<clock><enableClock>true</enableClock><enableSecond>true</enableSecond></clock>".toByteArray(),
                clock + "clock_dial.png" to png(240), clock + "clock_hour.png" to hour, clock + "clock_minute.png" to hand(17, 110), clock + "clock_dial_center.png" to second,
            ))
            // (A picture 13 wide can't be drawn.)
            val pictures = object : HwtTheme.Pictures by placing {
                override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray? =
                    if (layers.any { ImageHeader.size(it.picture)!!.first == 13 }) null else placing.drawn(width, height, layers)
            }
            return LibraryZip.clocks(convert(f, pictures).second).singleOrNull()?.layers?.map { it.first }
        }
        val (background, hour, minute, second) = LibraryZip.ClockRole.entries.associateBy { it.name }.let { r -> listOf("BACKGROUND", "HOUR", "MINUTE", "SECOND").map(r::getValue) }
        assertEquals(listOf(background, hour, minute, second), roles(hand(17, 80), hand(9, 120)))
        assertEquals(listOf(background, hour, minute), roles(hand(17, 80), hand(13, 120)))
        assertNull(roles(hand(13, 80), hand(9, 120)))
    }

    @Test
    fun colorOsIconFilesMayHaveAnyName() {
        val icons = zipBytes(listOf(
            "allApps.xml" to """<iconinfo><icon name="日历 1.png" package="com.a"/><icon name="a&amp;b.png" package="com.b"/>
                <icon name="../x.png" package="com.c"/></iconinfo>""".toByteArray(),
            "res/drawable-xxhdpi/日历 1.png" to png(), "res/drawable-xxhdpi/a&b.png" to png(),
            // (In no list: ColorOS looks for it all the same.)
            "res/drawable-xxhdpi/ic_launcher_wallet.png" to png(),
        ))
        val info = "<OppoSmartPhoneThemeInfo><Summary>S</Summary></OppoSmartPhoneThemeInfo>".toByteArray()
        // In a downloaded theme, and in one in use (its modules beside its description).
        for (module in listOf("resources/icons", "icons"))
            assertEquals(setOf("com.a", "com.b", "com.finshell.wallet"), convert(file(listOf("themeInfo.xml" to info, module to icons))).first.toSet())
    }

    @Test
    fun colorOsStoreThemeReadsItsIconsModule() {
        val allApps = """<?xml version="1.0" encoding="UTF-8"?>
            <iconinfo>
                <icon name="ic_launcher_calc.png"  package="com.android.calculator2"/>
                <icon name="ic_launcher_calc.png" package="com.coloros.calculator"/>
                <icon package="com.a" name="a.png"/>
                <icon name="../x.png" package="com.b"/>
                <icon name="missing.png" package="com.c"/>
            </iconinfo>""".toByteArray()
        val info = "<OppoSmartPhoneThemeInfo><Author>OPPO</Author><Summary>默认版</Summary><VersionName>6.0.0</VersionName></OppoSmartPhoneThemeInfo>".toByteArray()
        val f = file(listOf(
            "resources/wallpaper" to ByteArray(64) { it.toByte() },
            "resources/icons" to zipBytes(listOf(
                "allApps.xml" to allApps,
                "res/drawable-xxhdpi/ic_launcher_calc.png" to png(),
                "res/drawable-xhdpi/a.png" to png(),
            )),
            "descriptions/icons.json" to "{}".toByteArray(),
            "themeInfo.xml" to info,
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.COLOROS, ForeignTheme.kindOf(it)) }
        val (names, lib) = convert(f)
        assertEquals(setOf("com.android.calculator2", "com.coloros.calculator", "com.a"), names.toSet())
        assertEquals("默认版", lib.info.name)
        assertEquals("6.0.0", lib.info.version)
    }

    /** Layers as HwtPictures makes them, told by size and by what was asked. */
    private val layering = object : HwtTheme.Pictures {
        val asked = ArrayList<String>()
        override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray =
            png(ImageHeader.size(foreground!!)!!.first * 2 / 3).also { asked += "flat ${ImageHeader.size(foreground)} ${background?.let(ImageHeader::size)}" }
        override fun square(hand: ByteArray): ByteArray = hand
        override fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): HwtTheme.Fallback? = null
        override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray? = null
        override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray =
            png(width).also { asked += layers.joinToString(" + ") { "${ImageHeader.size(it.picture)} at ${it.left},${it.top}" } + " on ${width}x$height" }
    }

    @Test
    fun colorOsBuiltInThemeReadsItsUxIcons() {
        val info = "<OppoSmartPhoneThemeInfo><Author>OPPO</Author><Summary>默认版</Summary></OppoSmartPhoneThemeInfo>".toByteArray()
        val allApps = """<iconinfo><icon name="ic_launcher_settings.png" package="com.android.settings"/></iconinfo>""".toByteArray()
        val f = file(listOf(
            "themeInfo.xml" to info,
            "allApps.xml" to allApps,
            // Settings: both layers and a foreground for dark mode; a denser folder wins over hdpi.
            "uxicons/hdpi/com.android.settings/recbg.png" to png(120),
            "uxicons/hdpi/com.android.settings/recfg.png" to png(120),
            "uxicons/xhdpi/com.android.settings/recbg.png" to png(240),
            "uxicons/xhdpi/com.android.settings/recfg.png" to png(240),
            "uxicons/xhdpi/com.android.settings/rec_night.png" to png(240),
            "uxicons/xhdpi/com.android.settings/recfg_1x2.png" to png(240),
            "uxicons/xhdpi/com.android.settings/monochrome.png" to png(240),
            // Contacts' dialer, an entry point of the store's, and one without a foreground.
            "uxicons/xhdpi/com.android.contacts/recfg.png" to png(240),
            "uxicons/xhdpi/com.android.contacts/dialer_recfg.png" to png(240),
            "uxicons/xhdpi/com.oppo.store/com.oppo.store.Festival_recfg.png" to png(240),
            "uxicons/xhdpi/com.oppo.store/recbg.png" to png(240),
            // Clock: the densest folder has no foreground, so hdpi's is taken.
            "uxicons/hdpi/com.coloros.alarmclock/recfg.png" to png(120),
            "uxicons/xhdpi/com.coloros.alarmclock/rec_night.png" to png(240),
        ))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.COLOROS, ForeignTheme.kindOf(it)) }
        val hwtNames = ArrayList<String>()
        val lib = convert(f, layering, hwtNames).second
        // (Layers kept as the library's too. An entry point's class alone is taken for a package where no app has it.)
        assertEquals(setOf("com.android.settings/icon.png", "com.android.settings/.icon_foreground.png", "com.android.settings/.icon_background.png",
            "com.android.settings/.icon_dark.png", "com.android.contacts/icon.png", "com.android.contacts/.icon_foreground.png",
            "com.android.contacts/com.android.contacts.activities.DialtactsActivity_icon.png",
            "com.android.contacts/.com.android.contacts.activities.DialtactsActivity_icon_foreground.png",
            "com.oppo.store.Festival/icon.png", "com.oppo.store.Festival/.icon_foreground.png",
            "com.coloros.alarmclock/icon.png", "com.coloros.alarmclock/.icon_foreground.png"), lib.items.map { it.path }.toSet())
        assertTrue("com.android.settings/foreground.png" in hwtNames)
        assertTrue("com.android.settings/background.png" in hwtNames)
        assertTrue("com.android.settings/dark.png" in hwtNames)
        assertFalse("com.android.contacts/dark.png" in hwtNames)
        // Each layer given the adaptive margin: 240 px as the middle of 360.
        assertTrue("(240, 240) at 60.0,60.0 on 360x360" in layering.asked)
        assertEquals("默认版", lib.info.name)
        assertEquals(1, LibraryZip.darks(lib).size)
    }

    @Test
    fun colorOsBuiltInThemeIsFoundInAFolder() {
        val f = file(listOf("theme/uxicons/xhdpi/com.android.settings/recfg.png" to png(240)))
        ZipFile(f).use { assertEquals(ForeignTheme.Kind.COLOROS, ForeignTheme.kindOf(it)) }
    }

    @Test
    fun colorOsBuiltInThemeWithoutPicturesIsEmpty() {
        val f = file(listOf("uxicons/xhdpi/com.android.settings/recfg.png" to png(240)))
        ZipFile(f).use { z ->
            assertThrows(ForeignTheme.EmptyException::class.java) {
                ByteArrayOutputStream().use { ForeignTheme.toHwt(z, ForeignTheme.Kind.COLOROS, it, 64L shl 20, File(dir, "tmp")) }
            }
        }
    }

    @Test
    fun paidColorOsThemeHasNoIcons() {
        val f = file(listOf("resources/icons" to ByteArray(512) { (it * 7).toByte() }, "descriptions/icons.json" to "{}".toByteArray()))
        ZipFile(f).use { z ->
            assertEquals(ForeignTheme.Kind.COLOROS, ForeignTheme.kindOf(z))
            val e = assertThrows(ForeignTheme.EmptyException::class.java) {
                ByteArrayOutputStream().use { ForeignTheme.toHwt(z, ForeignTheme.Kind.COLOROS, it, 64L shl 20, File(dir, "tmp")) }
            }
            assertTrue(e.locked)
        }
    }

    @Test
    fun huaweiThemesAndLibrariesAreNotForeign() {
        val hw = file(listOf("description.xml" to "<HwTheme><title>T</title></HwTheme>".toByteArray(), "icons" to zipBytes(listOf("com.a.png" to png()))))
        ZipFile(hw).use { assertNull(ForeignTheme.kindOf(it)) }
        val lib = file(listOf(LibraryZip.INFO to "{}".toByteArray(), "description.xml" to miui, "icons" to ByteArray(4)))
        ZipFile(lib).use { assertNull(ForeignTheme.kindOf(it)) }
    }

    @Test
    fun themeWithoutIconsIsRefused() {
        val f = file(listOf("description.xml" to miui, "icons" to zipBytes(listOf("transform_config.xml" to ByteArray(3)))))
        ZipFile(f).use { z ->
            assertThrows(ForeignTheme.EmptyException::class.java) {
                ByteArrayOutputStream().use { ForeignTheme.toHwt(z, ForeignTheme.Kind.HYPEROS, it, 64L shl 20, File(dir, "tmp")) }
            }
        }
        assertTrue(File(dir, "tmp").listFiles().orEmpty().isEmpty())
    }

    /** [f]'s index and what it is, read as the themes page reads a document (its directory and small entries only). */
    private fun identify(f: File): ForeignTheme.Identity? = Files.newByteChannel(f.toPath()).use { c ->
        val index = ZipIndex.read(c) ?: return null
        ForeignTheme.identify(index.names) { n, max -> index.read(n, max) }
    }

    @Test
    fun identifiesEachSystemFromItsIndex() {
        val mtz = file(listOf("description.xml" to miui, "icons" to zipBytes(listOf("res/drawable-xxhdpi/com.a.png" to png())),
            "preview/preview_launcher_0.jpg" to png(), "preview/preview_cover_0.jpg" to png()))
        identify(mtz)!!.let {
            assertEquals(ForeignTheme.System.HYPEROS, it.system)
            assertEquals("Pure", it.description.title)
            assertEquals("preview/preview_cover_0.jpg", it.cover)
        }
        val ctd = file(listOf("themeInfo.xml" to "<OppoSmartPhoneThemeInfo><Summary>Sea</Summary><Author>B</Author></OppoSmartPhoneThemeInfo>".toByteArray(),
            "resources/icons" to zipBytes(listOf("allApps.xml" to "<x/>".toByteArray())), "previews/a.jpg" to png()))
        identify(ctd)!!.let {
            assertEquals(ForeignTheme.System.COLOROS, it.system)
            assertEquals("Sea", it.description.title)
            assertEquals("previews/a.jpg", it.cover)
        }
        val itz = file(listOf("description.xml" to "<theme><titles><title locale=\"en_US\"><![CDATA[Leaf]]></title></titles></theme>".toByteArray(),
            "icons/com.a.png" to png()))
        assertEquals(ForeignTheme.System.ORIGINOS, identify(itz)!!.system)
        val hwt = file(listOf("description.xml" to "<HwTheme><title>H</title></HwTheme>".toByteArray(), "icons" to zipBytes(listOf("com.a.png" to png()))))
        identify(hwt)!!.let {
            assertEquals(ForeignTheme.System.HUAWEI, it.system)
            assertEquals("H", it.description.title)
        }
        val apk = file(listOf("AndroidManifest.xml" to byteArrayOf(0), "assets/themes.json" to "{\"header\":{\"title\":\"Night \\\"Sky\\\"\",\"x\":1}}".toByteArray()))
        identify(apk)!!.let {
            assertEquals(ForeignTheme.System.ONEUI, it.system)
            assertEquals("Night \"Sky\"", it.description.title)
        }
        // A library, or a zip that is no theme: nothing.
        assertNull(identify(file(listOf(LibraryZip.INFO to "{}".toByteArray()))))
        assertNull(identify(file(listOf("a.txt" to "x".toByteArray()))))
        // Not a zip at all.
        assertNull(identify(File.createTempFile("not-zip", ".bin", dir).apply { writeBytes(ByteArray(100) { 1 }) }))
    }
}
