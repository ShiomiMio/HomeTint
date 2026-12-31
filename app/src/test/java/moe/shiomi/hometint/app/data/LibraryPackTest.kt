// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.core.Rules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An icon pack of one library: what it is made from, and when it is made again. */
class LibraryPackTest {
    private val ctx = TestContext()

    // (A valid id per letter: 40 hex digits.)
    private fun mask(c: Char) = "i" + "%02x".format(c.code).repeat(20)
    private fun color(c: Char) = "c" + "%02x".format(c.code).repeat(20)

    private val mine = LibraryRef("La", "Theirs", false, 2, 2, color = 1, version = "1.0", author = "Mio", license = "CC-BY-4.0")
    private val other = LibraryRef("Lb", "Applied", true, 1, 1)

    @Before
    fun setUp() {
        Store.init(ctx)
        // (See BackupTest: files the store saves are written once per test on Windows.)
        File(ctx.filesDir, "config.json").delete()
        Store.writeLibrary("La", listOf(LibIcon("A", mask('a'), "com.a"), LibIcon("B", mask('b'), "com.b"), LibIcon("A", color('a'), "com.a", color = true)))
        Store.writeLibrary("Lb", listOf(LibIcon("A", mask('x'), "com.a"), LibIcon("C", mask('c'), "com.c")))
    }

    @After
    fun tearDown() {
        // (The store keeps it in memory for the tests after this one.)
        Store.writePackExtras("La", null)
        ctx.delete()
    }

    /** HomeTint's own settings: another library applied first, a per-app setting, a colour icon set by hand. */
    private val config = Config(
        libraries = listOf(other, mine),
        rules = mapOf("com.b" to AppRule(Rules.Kind.GENERATED)),
        colorRules = mapOf("com.a" to ColorRule(color('z'), from = "image")),
        scale = 0.9f,
    )

    @Test
    fun madeOfTheLibraryAlone() {
        val c = IconPackExport.libraryConfig(mine)
        // Switched on in what the pack is made from, whether it is here or not; nothing else.
        assertEquals(listOf(mine.copy(enabled = true)), c.libraries)
        assertTrue(c.rules.isEmpty())
        assertTrue(c.colorRules.isEmpty())
        assertEquals(1f, c.scale)
        assertEquals("library", c.chainText())
        assertEquals(mapOf("com.a" to mask('a'), "com.b" to mask('b')), Store.libraryMap(c, null))
        assertEquals(mapOf("com.a" to color('a') + ":keep"), Store.colorMap(c, null))
        // Its credits: that library only.
        assertEquals(listOf("La"), Store.creditedLibraries(c, null).map { it.id })
        // HomeTint's own icons would give com.a another library's icon.
        assertEquals(mask('x'), Store.libraryMap(config, null)["com.a"])
    }

    @Test
    fun madeAgainWhenTheLibraryChanges() {
        val apps = setOf("com.a", "com.b", "com.c")
        val targets = listOf("com.a/com.a.Main", "com.b/com.b.Main", "com.c/com.c.Main")
        fun stamp(lib: LibraryRef) = IconPackExport.stampOf(IconPackExport.libraryConfig(lib), apps, targets, IconPackExport.Style.MONET, 1, lib)
        val first = stamp(mine)
        assertEquals(first, stamp(mine))
        // Another library, or HomeTint's settings, changing: the pack stays as it is.
        Store.writeLibrary("Lb", listOf(LibIcon("C", mask('d'), "com.c")))
        assertEquals(first, stamp(mine))
        // Its icons changing (an update): made again.
        Store.writeLibrary("La", listOf(LibIcon("A", mask('e'), "com.a"), LibIcon("B", mask('b'), "com.b")))
        val second = stamp(mine)
        assertNotEquals(first, second)
        // What its page and credits say changing too.
        assertNotEquals(second, stamp(mine.copy(version = "1.1")))
        assertNotEquals(second, stamp(mine.copy(license = "CC0-1.0")))
        // (A pack of HomeTint's icons keeps the stamp it had before packs of one library existed.)
        assertEquals(
            IconPackExport.stampOf(config, apps, targets, IconPackExport.Style.MONET, 1),
            java.security.MessageDigest.getInstance("SHA-1").digest(listOf(
                config.rulesText(), Store.libraryMap(config, apps).toString(), config.chainText(), config.scale, config.genMode.id,
                Store.colorMap(config, apps).toString(), targets.sorted(), "monet", 1,
            ).toString().toByteArray()).joinToString("") { "%02x".format(it) },
        )
    }

    /** Which apps are here doesn't count in the stamp packs get now: an app without an icon in it leaves the pack as it is. */
    @Test
    fun appsCountOnlyWhereThePackHasAnIconForThem() {
        fun stamp(c: Config = IconPackExport.libraryConfig(mine), shape: PackShape = PackShape.SYSTEM) =
            IconPackExport.settingsOf(c, IconPackExport.Style.MONET, shape, 1, mine)
        val first = stamp()
        assertTrue(first.startsWith("2:"))
        assertEquals(first, stamp())
        assertNotEquals(first, stamp(shape = PackShape.CIRCLE))
        Store.writePackExtras("La", PackExtras(components = mapOf("com.notHere" to listOf("com.notHere.Main"))))
        assertNotEquals(first, stamp())
        Store.writePackExtras("La", null)
        assertEquals(first, stamp())
        // A pack of one library: the apps that library has an icon for.
        val monet = IconPackExport.covers(IconPackExport.libraryConfig(mine), IconPackExport.Style.MONET)
        assertEquals(listOf(true, true, false), listOf("com.a/com.a.Main", "com.b/com.b.Main", "com.c/com.c.Main").map(monet))
        val colour = IconPackExport.covers(IconPackExport.libraryConfig(mine), IconPackExport.Style.COLOR)
        assertEquals(listOf(true, false), listOf("com.a/com.a.Main", "com.b/com.b.Main").map(colour))
        // HomeTint's Monet icons: every app has one, the last source makes it.
        assertTrue(IconPackExport.covers(config, IconPackExport.Style.MONET)("com.z/com.z.Main"))
        // An app set to its original icon by hand is none of a colour pack's.
        val none = Config(libraries = listOf(mine.copy(enabled = true)), colorRules = mapOf("com.a" to ColorRule(null)))
        assertEquals(false, IconPackExport.covers(none, IconPackExport.Style.COLOR)("com.a/com.a.Main"))
    }

    /**
     * A colour pack's state as made of [c] with only com.a here ([values]: what it holds for apps not here; [listed]: the
     * assets copy's entry points of them; [more]: packages with more than an icon).
     */
    private fun made(values: Map<String, String>, listed: List<String> = values.keys.toList(), more: Set<String> = emptySet()) =
        PackState(mapOf("com.a/com.a.Main" to "x"), "look", 0, others = IconPackBuild.outsideMarks(values, listed, more))

    /** Whether a colour pack of [state] is made again with app entries [here], as IconPackExport.match looks at it. */
    private fun madeAgain(c: Config, state: PackState, vararg here: String): Boolean {
        val colors = Store.colorMap(c, null)
        return state.lacks(here.toList() + "com.a/com.a.Main", IconPackExport.covers(c, IconPackExport.Style.COLOR, colors)) { IconPackExport.markOf(colors, it) }
    }

    /** An app is installed whose icon a colour pack has already: the pack is made again only where it would come out otherwise. */
    @Test
    fun notMadeAgainForAnAppItHasTheIconOf() {
        Store.writeLibrary("La", listOf(
            LibIcon("A", color('a'), "com.a", color = true), LibIcon("N", color('n'), "com.new", color = true),
            LibIcon("T", color('t'), "com.two", color = true), LibIcon("T", color('u'), "com.two/com.two.Second", color = true),
        ))
        val c = IconPackExport.libraryConfig(mine)
        val new = "com.new/com.new.Main"
        val holds = mapOf(new to IconPackBuild.colorValue(color('n'), false, null))
        assertEquals(false, madeAgain(c, made(holds), new))
        assertEquals(false, madeAgain(c, made(holds)))
        // An entry point the library doesn't know, so the pack has nothing under it.
        assertTrue(madeAgain(c, made(holds), "com.new/com.new.Other"))
        assertTrue(madeAgain(c, made(emptyMap()), new))
        // Not in the copy of the icon map that ColorOS and vivo read.
        assertTrue(madeAgain(c, made(holds, listed = emptyList()), new))
        // A clock or a calendar, or a setting of its own.
        assertTrue(madeAgain(c, made(holds, more = setOf("com.new")), new))
        // Another file, or the same one cut to the icon shape or with a picture for dark mode.
        for (v in listOf(IconPackBuild.colorValue(color('o'), false, null), IconPackBuild.colorValue(color('n'), true, null), IconPackBuild.colorValue(color('n'), false, color('d'))))
            assertTrue(v, madeAgain(c, made(mapOf(new to v)), new))
        // An app with two icons: which one is the app's own depends on its entry points here.
        val two = mapOf("com.two/com.two.Second" to IconPackBuild.colorValue(color('u'), false, null), "com.two/com.two.Main" to IconPackBuild.colorValue(color('t'), false, null))
        assertTrue(madeAgain(c, made(two), "com.two/com.two.Main"))
        assertEquals(false, madeAgain(c, made(two - "com.two/com.two.Second"), "com.two/com.two.Main"))
        // An icon set for it by hand since, and an app of the same kind as one of the library's.
        assertTrue(madeAgain(c.copy(colorRules = mapOf("com.new" to ColorRule(color('z')))), made(holds), new))
        Store.writeLibrary("La", listOf(LibIcon("C", color('c'), "com.android.calculator2", color = true)))
        val standIn = "com.google.android.calculator/com.android.calculator2.Calculator"
        assertTrue(IconPackExport.covers(c.copy(sameKind = true), IconPackExport.Style.COLOR)(standIn))
        assertTrue(madeAgain(c.copy(sameKind = true), made(emptyMap()), standIn))
    }

    /** What a pack notes of an icon as it draws it reads as Store.colorMap says it. */
    @Test
    fun iconsAreNotedAsTheMapSaysThem() {
        Store.writePackExtras("La", PackExtras(darks = mapOf(color('b') to color('d'))))
        Store.writeLibrary("La", listOf(LibIcon("A", color('a'), "com.a", color = true), LibIcon("B", color('b'), "com.b", color = true)))
        for (shape in ColorShape.entries) {
            val colors = Store.colorMap(IconPackExport.libraryConfig(mine.copy(shape = shape)), null)
            val cut = shape == ColorShape.SYSTEM
            assertEquals(colors["com.a"], IconPackBuild.colorValue(color('a'), cut, null))
            assertEquals(colors["com.b"], IconPackBuild.colorValue(color('b'), cut, color('d')))
        }
    }

    /** A library that isn't applied says nothing about the icons of those that are, but for an icon picked by hand from it. */
    @Test
    fun layersAndDarkPicturesOfWhatIsInUse() {
        val on = mine.copy(enabled = true)
        val off = other.copy(enabled = false)
        val kept = mapOf(
            "La" to PackExtras(layers = mapOf(color('q') to PackExtras.Layers(null, color('u')))),
            "Lb" to PackExtras(
                layers = mapOf(color('a') to PackExtras.Layers(color('l'), color('m')), color('z') to PackExtras.Layers(color('n'), color('o')),
                    color('y') to PackExtras.Layers(null, color('p'))),
                darks = mapOf(color('a') to color('x'), color('z') to color('y')),
            ),
        )
        fun beside(vararg libraries: LibraryRef, rules: Map<String, ColorRule> = emptyMap()) =
            IconPackBuild.BesideIcons(Config(libraries = libraries.toList(), colorRules = rules), kept::get)
        // (Library La has com.a's picture, color a; Lb, switched off, says more about the same picture.)
        val plain = beside(off, on)
        assertEquals(null, plain.dark(color('a')))
        assertEquals(null, plain.layers(color('a')))
        assertEquals(PackExtras.Layers(null, color('u')), plain.layers(color('q')))
        // Applied, it counts.
        assertEquals(color('x'), beside(other, on).dark(color('a')))
        // An icon only it has, picked by hand: with its picture for dark mode, and that one's layers.
        val picked = beside(off, on, rules = mapOf("com.b" to ColorRule(color('z'), from = "library"), "com.c" to ColorRule(color('a')), "com.d" to ColorRule(null)))
        assertEquals(color('y'), picked.dark(color('z')))
        assertEquals(PackExtras.Layers(color('n'), color('o')), picked.layers(color('z')))
        assertEquals(PackExtras.Layers(null, color('p')), picked.layers(color('y')))
        // (One the applied library has is that library's, picked by hand or not.)
        assertEquals(null, picked.dark(color('a')))
    }

    @Test
    fun iconsCutToTheShape() {
        assertTrue(IconPackBuild.cutValue(color('a') + ":system"))
        assertTrue(IconPackBuild.cutValue(color('a') + ":system:" + color('b')))
        assertEquals(false, IconPackBuild.cutValue(color('a') + ":keep:" + color('b')))
        assertEquals(false, IconPackBuild.cutValue("-"))
    }

    /** A pack also holds the library's icons for apps not here and what it kept of an icon pack: those changing, made again. */
    @Test
    fun madeAgainWhenWhatGoesBeyondThisPhoneChanges() {
        val apps = setOf("com.a", "com.b")
        val targets = listOf("com.a/com.a.Main", "com.b/com.b.Main")
        fun stamp() = IconPackExport.stampOf(IconPackExport.libraryConfig(mine), apps, targets, IconPackExport.Style.COLOR, 1, mine)
        val first = stamp()
        Store.writeLibrary("La", Store.libraryIcons("La") + LibIcon("Z", color('q'), "com.notHere", color = true))
        val second = stamp()
        assertNotEquals(first, second)
        Store.writePackExtras("La", PackExtras(components = mapOf("com.notHere" to listOf("com.notHere.Main"))))
        assertNotEquals(second, stamp())
    }

    @Test
    fun aNewPackRecord() {
        val r = LibraryPacks.record(mine, "moe.shiomi.hometint.iconpack.p01020304", "ab".repeat(32))
        assertEquals("La", r.library)
        assertEquals("Theirs", r.name)
        assertEquals(IconPackExport.Style.MONET, r.style)
        assertTrue(r.auto)
        // Author, description and the like come from the library each time it is made.
        assertEquals("", r.author)
        assertEquals(IconPackExport.Style.COLOR, LibraryPacks.record(mine.copy(count = 0), "moe.shiomi.hometint.iconpack.p01020305", null).style)
    }
}
