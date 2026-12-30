// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.LocalText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The saved configuration: read back as written, older files read the same, and untrusted ones only as far as they check. */
class ConfigJsonTest {
    private val mask = "i" + "0123456789abcdef".repeat(2) + "01234567"
    private val color = "c" + "f".repeat(40)

    @Test
    fun everythingComesBack() {
        val c = Config(
            chain = listOf(
                StageEntry(Rules.Stage.LIBRARY, true), StageEntry(Rules.Stage.NATIVE, false),
                StageEntry(Rules.Stage.GENERATED, true), StageEntry(Rules.Stage.SYSTEM, false),
            ),
            scale = 0.85f,
            genMode = GenMode.LUMA,
            debug = true,
            rules = linkedMapOf(
                "com.a" to AppRule(Rules.Kind.GENERATED),
                "com.b/com.b.Main" to AppRule(Rules.Kind.FILE, mask, GenMode.SILHOUETTE, 1.1f,
                    Origin(Origin.KIND_PACK, "s" + "1".repeat(40), "com.pack", null, "ic_b")),
                "com.c" to AppRule(Rules.Kind.PKG, "com.d/com.d.Main"),
                "com.e" to AppRule(Rules.Kind.REDRAW, "com.f", origin = Origin(Origin.KIND_LIBRARY, library = "L9", name = "f")),
                "com.g" to AppRule(Rules.Kind.NONE),
            ),
            libraries = listOf(
                LibraryRef("Labc", "Mine", true, 3, 2, saved = true),
                LibraryRef("L0123", "From a pack", false, 10, 4, author = "Mio", description = "Two\nlines", version = "1.2",
                    color = 5, cover = color, shape = ColorShape.SYSTEM, translations = mapOf("ja" to LocalText("パック", null)),
                    license = "Apache-2.0", homepage = "https://example.org/", libId = "moe.shiomi.test",
                    source = LibSource(LibSource.PACK, "com.pack", 7, mono = true, color = true, whole = true), renamed = true),
            ),
            scope = ThemedScope.SYSTEM,
            colorRules = linkedMapOf("com.a" to ColorRule(color, ColorShape.SYSTEM, "pack", "A"), "com.h" to ColorRule(null)),
            systemIcons = true,
            colorShape = PackShape.COOKIE,
            colorScale = 0.9f,
        )
        assertEquals(c, Config.fromJson(JSONObject(c.toJson().toString())))
        assertEquals(Config(), Config.fromJson(JSONObject(Config().toJson().toString())))
    }

    /** A scheme brings its look back whatever changed since, and only the look; its icons' files stay in use meanwhile. */
    @Test
    fun aSchemeBringsItsLookBack() {
        val a = LibraryRef("La", "A", true, 1, 1, shape = ColorShape.SYSTEM)
        val b = LibraryRef("Lb", "B", false, 1, 1)
        val saved = Config(scale = 0.8f, genMode = GenMode.LUMA, rules = mapOf("com.a" to AppRule(Rules.Kind.FILE, mask)),
            colorRules = mapOf("com.b" to ColorRule(color)), libraries = listOf(a, b), systemIcons = true, debug = true)
        val s = Scheme.of("L1", "Mine", saved)
        assertTrue(s.isUsed(saved))
        // Another library since, one gone, another order, other choices.
        val now = Config(libraries = listOf(LibraryRef("Lc", "C", true, 2, 2), b.copy(enabled = true), a.copy(name = "A2", shape = ColorShape.KEEP)), schemes = listOf(s), launcherMenu = true)
        assertFalse(s.isUsed(now))
        val back = s.apply(now)
        assertEquals(listOf("La" to true, "Lb" to false, "Lc" to false), back.libraries.map { it.id to it.enabled })
        assertEquals(listOf("A2", ColorShape.SYSTEM), back.libraries[0].let { listOf(it.name, it.shape) })
        assertEquals(saved.rules, back.rules)
        assertEquals(listOf(0.8f, GenMode.LUMA, false, false, true), listOf(back.scale, back.genMode, back.systemIcons, back.debug, back.launcherMenu))
        assertEquals(listOf(s), back.schemes)
        assertTrue(s.isUsed(back))
        assertEquals(listOf("Lb", "Lc"), s.apply(now.copy(libraries = now.libraries.filter { it.id != "La" })).libraries.map { it.id })
        assertEquals(now, Config.fromJson(JSONObject(now.toJson().toString())))
        assertEquals(setOf(mask), now.looks().flatMap { it.rules.values }.mapNotNull { it.arg }.toSet())
    }

    /** A configuration as HomeTint 0.4.8 (the first in this repository) wrote it. */
    @Test
    fun oldConfigurationsReadTheSame() {
        val old = """
            {"version":1,
             "chain":[{"id":"native","on":true},{"id":"library","on":true},{"id":"system","on":false},{"id":"generated","on":true}],
             "scale":0.9,"gen_mode":"luma","debug":false,
             "rules":{"com.a":{"kind":"generated"},"com.b":{"kind":"file","arg":"$mask","mode":"alpha","scale":1.2,
                      "origin":{"kind":"image","src":"s${"2".repeat(40)}","name":"b.png"}}},
             "libraries":[{"id":"L1","name":"Saved","on":true,"count":4,"matched":3,"saved":true},
                          {"id":"L2","name":"Other","on":false,"count":1,"matched":0}]}
        """.trimIndent()
        val c = Config.fromJson(JSONObject(old))
        assertEquals(listOf("native" to true, "library" to true, "system" to false, "generated" to true), c.chain.map { it.stage.id to it.enabled })
        assertEquals(0.9f, c.scale)
        assertEquals(GenMode.LUMA, c.genMode)
        assertEquals(AppRule(Rules.Kind.GENERATED), c.rules["com.a"])
        assertEquals(AppRule(Rules.Kind.FILE, mask, GenMode.SILHOUETTE, 1.2f, Origin(Origin.KIND_IMAGE, "s" + "2".repeat(40), name = "b.png")), c.rules["com.b"])
        assertEquals(listOf(LibraryRef("L1", "Saved", true, 4, 3, saved = true), LibraryRef("L2", "Other", false, 1, 0)), c.libraries)
        // Added later: their defaults.
        assertEquals(ThemedScope.HOME, c.scope)
        assertTrue(c.colorRules.isEmpty())
        assertFalse(c.systemIcons)
        // And written again in today's form, nothing lost.
        assertEquals(c, Config.fromJson(JSONObject(c.toJson().toString())))
    }

    @Test
    fun stagesALaterVersionAddedGoLastSwitchedOff() {
        val c = Config.fromJson(JSONObject("""{"chain":[{"id":"generated","on":true},{"id":"generated","on":false},{"id":"warp","on":true}]}"""))
        assertEquals(Rules.Stage.GENERATED, c.chain.first().stage)
        assertTrue(c.chain.first().enabled)
        assertEquals(Rules.Stage.entries.toSet(), c.chain.map { it.stage }.toSet())
        assertEquals(Rules.Stage.entries.size, c.chain.size)
        assertTrue(c.chain.drop(1).none { it.enabled })
    }

    @Test
    fun untrustedValuesAreDroppedOrCut() {
        val bad = """
            {"scale":40,"gen_mode":"???","scope":"everywhere",
             "rules":{"com.a\nx = pkg:evil":{"kind":"generated"},"../etc":{"kind":"generated"},
                      "com.b":{"kind":"file","arg":"../../x"},"com.c":{"kind":"pkg","arg":"not a target"},
                      "com.d":{"kind":"redraw","arg":"com.e;rm"},"com.f":{"kind":"teleport"},
                      "com.g":{"kind":"generated","origin":{"kind":"image","src":"../s","pack":"bad pack","name":"n"}}},
             "libraries":[{"id":"../L1","name":"x"},{"id":"L1","name":"","saved":true,"count":-5},{"id":"L2","name":"Two","saved":true,
                           "homepage":"http://plain.example","cover":"c123","lib_version":"${"9".repeat(500)}"}],
             "color_shape":"open","color_scale":-3,
             "color_rules":{"com.h":{"f":"../c","from":"anywhere","s":"round"},"bad target!":{"f":null}}}
        """.trimIndent()
        val c = Config.fromJson(JSONObject(bad))
        assertEquals(Rules.clampScale(40f), c.scale)
        assertEquals(GenMode.AUTO, c.genMode)
        // (Icons as they are: no shape to give all of them.)
        assertEquals(null, c.colorShape)
        assertEquals(Rules.clampScale(-3f), c.colorScale)
        assertEquals(ThemedScope.HOME, c.scope)
        assertEquals(listOf("com.g"), c.rules.keys.toList())
        assertEquals(Origin(Origin.KIND_IMAGE, name = "n"), c.rules.getValue("com.g").origin)
        assertEquals(listOf("L1", "L2"), c.libraries.map { it.id })
        // An empty name shows the id; counts can't be negative; only one library is HomeTint's own.
        assertEquals("L1", c.libraries[0].name)
        assertEquals(0, c.libraries[0].count)
        assertEquals(listOf(true, false), c.libraries.map { it.saved })
        assertEquals(null, c.libraries[1].homepage)
        assertEquals(null, c.libraries[1].cover)
        assertEquals(LibraryRef.VERSION_MAX, c.libraries[1].version.length)
        assertEquals(mapOf("com.h" to ColorRule(null, ColorShape.KEEP, "", "")), c.colorRules)
    }

    @Test
    fun libraryIconListsAreChecked() {
        val icons = listOf(
            LibIcon("a", mask, "com.a"),
            LibIcon("b", color, null, color = true),
            LibIcon("c", mask, "com.c/com.c.Main", source = "redraw:com.d"),
            LibIcon("d", mask, "com.e", source = "pkg:com.f/com.f.Main"),
        )
        assertEquals(icons, Config.libIconsFromJson(JSONObject(Config.libIconsToJson(icons).toString())))
        val bad = """{"icons":[{"n":"x","f":"$color"},{"n":"y","f":"$mask","k":"c"},{"n":"z","f":"../m"},
                     {"n":"t","f":"$mask","t":"no target","s":"exec:rm"}]}"""
        // A mask id marked as a colour icon (or the reverse) and a bad file name are dropped; a bad target or
        // source leaves the icon unmatched.
        assertEquals(listOf(LibIcon("t", mask, null, null)), Config.libIconsFromJson(JSONObject(bad)))
    }
}
