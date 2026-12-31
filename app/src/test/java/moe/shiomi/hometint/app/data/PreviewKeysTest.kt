// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Rules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

/** What an app's previews are cached under: another key for all that changes one of its pictures, the same for all else. */
class PreviewKeysTest {
    private val ctx = TestContext()
    private val a = "i" + "a".repeat(40)
    private val b = "i" + "b".repeat(40)
    private val ca = "c" + "a".repeat(40)
    private val cb = "c" + "b".repeat(40)
    private val app = "com.example"
    private val other = "com.other"
    private val lib = LibraryRef("L1", "One", true, 2, 0, color = 1)

    /** The phone: what is installed where, the system's redraws, and the pictures there are. */
    private val places = hashMapOf(app to "/data/app/1", other to "/data/app/2")
    private val redraws = HashMap<String, String>()
    private val sizes = hashMapOf(a to 100L, b to 100L, ca to 100L, cb to 100L)
    private val phone = object : PreviewKeys.Phone {
        override fun place(pkg: String) = places[pkg]
        override fun redraws(pkg: String, act: String?) = redraws["$pkg/$act"].orEmpty()
        override fun size(id: String) = sizes[id] ?: 0L
    }

    @Before
    fun setUp() {
        Store.init(ctx)
        Store.replaceAll(Config())
    }

    @After
    fun tearDown() {
        val _ = ctx.delete()
    }

    /** [pkg]'s key with settings [c], as ui/previewData makes it. */
    private fun key(c: Config, pkg: String = app, act: String = "$app.Main", around: String = "", now: Config? = null) = PreviewKeys(
        Store.previewRules(c), listOfNotNull(c, now).map { Store.colorMap(it, null) }, PreviewKeys.settings(c) + around, phone,
    ).of(pkg, act, places[pkg])

    private fun rule(r: AppRule, target: String = app) = Config(rules = mapOf(target to r))

    @Test
    fun whatIsAboutOtherThingsKeepsTheKey() {
        Store.writeLibrary("L1", listOf(LibIcon("one", a, app), LibIcon("one", ca, app, color = true)))
        val c = rule(AppRule(Rules.Kind.AUTO, scale = 0.9f)).copy(libraries = listOf(lib))
        val before = key(c)
        for (same in listOf(
            c.copy(debug = true), c.copy(launcherMenu = true),
            c.copy(libraries = listOf(lib.copy(matched = 7, ignored = "2.0", autoUpdate = true, name = "Another", version = "1.1"))),
            c.copy(schemes = listOf(Scheme.of("s1", "Evening", Config()))),
            c.copy(rules = c.rules + (other to AppRule(Rules.Kind.NONE)), colorRules = mapOf(other to ColorRule(cb))),
        )) assertEquals(before, key(same))
        // Another app's icon in the library.
        Store.writeLibrary("L1", Store.libraryIcons("L1") + LibIcon("two", b, other) + LibIcon("two", cb, other, color = true))
        assertEquals(before, key(c))
        assertNotEquals(before, key(c, other, "$other.Main"))
    }

    @Test
    fun itsRuleChangesIt() {
        val keys = listOf(
            Config(), rule(AppRule(Rules.Kind.AUTO, scale = 0.9f)), rule(AppRule(Rules.Kind.NATIVE)), rule(AppRule(Rules.Kind.SYSTEM)),
            rule(AppRule(Rules.Kind.GENERATED)), rule(AppRule(Rules.Kind.GENERATED, mode = GenMode.entries.last())), rule(AppRule(Rules.Kind.NONE)),
            rule(AppRule(Rules.Kind.FILE, a)), rule(AppRule(Rules.Kind.FILE, b)), rule(AppRule(Rules.Kind.PKG, other)), rule(AppRule(Rules.Kind.REDRAW, other)),
        ).map { key(it) }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun aRuleForOneEntryPointLeavesTheOther() {
        val c = rule(AppRule(Rules.Kind.NONE), "$app/$app.Second")
        assertEquals(key(Config()), key(c))
        assertNotEquals(key(Config(), act = "$app.Second"), key(c, act = "$app.Second"))
        assertNotEquals(key(Config()), key(Config(), act = "$app.Second"))
    }

    @Test
    fun aLibrarysIconsChangeIt() {
        val c = Config(libraries = listOf(lib))
        fun with(vararg icons: LibIcon): String {
            Store.writeLibrary("L1", icons.toList())
            return key(c)
        }
        val none = with()
        val mono = with(LibIcon("one", a, app))
        val color = with(LibIcon("one", a, app), LibIcon("one", ca, app, color = true))
        Store.writePackExtras("L1", PackExtras(darks = mapOf(ca to cb)))
        val dark = key(c)
        val cut = key(c.copy(libraries = listOf(lib.copy(shape = ColorShape.SYSTEM))))
        val off = key(c.copy(libraries = listOf(lib.copy(enabled = false))))
        assertEquals(5, setOf(none, mono, color, dark, cut).size)
        assertEquals(none, off)
        // (Undone: the picture from before is right again.)
        Store.writePackExtras("L1", null)
        assertEquals(mono, with(LibIcon("one", a, app)))
    }

    /** An app without a glyph shows the launcher's picture as its Monet icon, which is its colour icon there. */
    @Test
    fun aChangeOfOnlyItsColourIconChangesTheOneKey() {
        val none = key(Config())
        val own = key(Config(colorRules = mapOf(app to ColorRule(ca))))
        val shaped = key(Config(colorRules = mapOf(app to ColorRule(ca, ColorShape.SYSTEM))))
        val system = key(Config(colorRules = mapOf(app to ColorRule(null))))
        assertEquals(4, setOf(none, own, shaped, system).size)
        // A pack's picture of an app it has no icon for: by the icon the app has now.
        assertNotEquals(key(Config(), now = Config()), key(Config(), now = Config(colorRules = mapOf(app to ColorRule(ca)))))
    }

    @Test
    fun anUpdateOrARedrawChangesIt() {
        val c = Config()
        val before = key(c)
        redraws["$app/$app.Main"] = "monochrome.png:10:1"
        val redrawn = key(c)
        places[app] = "/data/app/3"
        assertEquals(3, setOf(before, redrawn, key(c)).size)
    }

    @Test
    fun aBorrowedIconGoesWithTheAppItIsFrom() {
        val app = rule(AppRule(Rules.Kind.PKG, "$other/$other.Main"))
        val redraw = rule(AppRule(Rules.Kind.REDRAW, other))
        val before = listOf(key(app), key(redraw), key(Config()))
        redraws["$other/null"] = "monochrome.png:10:1"
        assertNotEquals(before[1], key(redraw))
        places[other] = "/data/app/3"
        assertNotEquals(before[0], key(app))
        assertEquals(before[2], key(Config()))
        places -= other
        assertNotEquals(before[0], key(app))
    }

    @Test
    fun aPictureThatIsMissingOrComesBackChangesIt() {
        val c = rule(AppRule(Rules.Kind.FILE, a)).copy(colorRules = mapOf(app to ColorRule(ca)))
        val before = key(c)
        sizes -= a
        val mono = key(c)
        sizes -= ca
        assertEquals(3, setOf(before, mono, key(c)).size)
        sizes += mapOf(a to 100L, ca to 100L)
        assertEquals(before, key(c))
    }

    @Test
    fun whatCountsForEveryAppChangesIt() {
        val c = Config()
        val keys = listOf(
            c, c.copy(chain = c.chain.reversed()), c.copy(chain = c.chain.map { it.copy(enabled = false) }), c.copy(scale = 0.9f),
            c.copy(genMode = GenMode.entries.last()), c.copy(scope = ThemedScope.SYSTEM), c.copy(systemIcons = true), c.copy(sameKind = false),
            c.copy(launcherPack = other), c.copy(monetPictures = true), c.copy(fillShape = true), c.copy(colorShape = PackShape.CIRCLE),
            c.copy(colorShape = PackShape.ARCH), c.copy(colorScale = 0.9f),
        ).map { key(it) } + key(c, around = "another day")
        assertEquals(keys.size, keys.toSet().size)
    }

    /** By what is left out: every other setting counts, one added later too. */
    @Test
    fun onlyTheseSettingsAreLeftOut() {
        val out = setOf("rules", "colorRules", "libraries", "schemes", "debug", "launcherMenu")
        val full = Config(
            debug = true, launcherMenu = true, rules = mapOf(app to AppRule(Rules.Kind.NONE)), colorRules = mapOf(app to ColorRule(ca)),
            libraries = listOf(lib), schemes = listOf(Scheme.of("s1", "Evening", Config())),
        )
        assertEquals(PreviewKeys.settings(Config()), PreviewKeys.settings(full))
        val fields = Config::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(out, out intersect fields)
        val said = PreviewKeys.settings(Config())
        assertEquals(emptyList<String>(), (fields - out).filter { "$it=" !in said })
    }
}
