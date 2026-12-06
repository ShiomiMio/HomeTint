// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * [ResText] and [Axml.Document.toText]: an icon pack written as source compiles back, with aapt2, to the same values,
 * whatever its texts hold (an author's name, a description, an app's label): no markup, reference or format string can
 * come out of them, and nothing is trimmed or joined.
 */
class ResTextTest {
    /** Texts with everything aapt2 or XML treats specially. */
    private val tricky = listOf(
        "plain", "It's \"quoted\"", "back\\slash \\n \\u0041", "@string/x", "?attr/x", "@home", "a@b?c",
        "  leading and trailing  ", "two  spaces", "line\nbreak\ttab\r.", "<b>bold</b> &amp; & 100% %s %1\$d",
        "emoji \uD83D\uDE00 中文 ภาษาไทย عربي", "\"whole in quotes\"", "'single'", "", " ", "\\", "\u0000ctrl\u0007", "x\uD800y",
        "{curly} [square] \$dollar #hash", "&#10; not a reference", "\u00A0nbsp\u3000ideographic", "</string><evil/>",
        "]]><!-- -->", "@null", "?", "@",
        // What aapt2 trims before looking for a reference, and what it would read as a typed value.
        " @string/x", "\t@null", "\n?attr/x", "\r\n @x", "true", "False", " true", "007", "1.10", "50%", "12dp", "3 sp", "#abc",
        "#ffaabbcc", "0x1F", "-2", "1e3", "2048", "tnu", "nu",
    )

    @Test
    fun escapes() {
        assertEquals("It\\'s \\\"x\\\" a\\\\b", ResText.string("It's \"x\" a\\b"))
        assertEquals("\\@string/x", ResText.string("@string/x"))
        assertEquals("a@b?c", ResText.string("a@b?c"))
        assertEquals("\"  a \"", ResText.string("  a "))
        assertEquals("&lt;b&gt; &amp;", ResText.string("<b> &"))
        assertEquals("a\\nb\\tc", ResText.string("a\nb\tc"))
        assertEquals("\\@x &quot;q&quot; a\\\\b&#10;", ResText.attribute("@x \"q\" a\\b\n"))
        assertEquals(" \\@x", ResText.attribute(" @x"))
        assertEquals("\\n\\?x", ResText.string("\n?x"))
        assertEquals("00\\7", ResText.attribute("007"))
        assertEquals("tru\\e", ResText.attribute("true"))
        assertEquals("ht_a_com_x", ResText.attribute("ht_a_com_x"))
        assertEquals("ab\uD83D\uDE00", ResText.clean("a\u0000\u0007\uD800b\uDFFF\uD83D\uDE00\uFFFE"))
        assertEquals("-75%", ResText.value(ResValue.fraction(-75f), { null }))
        assertEquals("16dp", ResText.value(ResValue.dimension(16f, ResValue.UNIT_DIP), { null }))
        assertEquals("#80FF0000", ResText.value(ResValue.color(0x80FF0000.toInt()), { null }))
        assertEquals("@android:color/x", ResText.value(ResValue.reference(0x0106003a), { "android:color/x" }))
    }

    @Test
    fun valuesByDirectory() {
        val t = ResTable("t.values")
        t.string("a", "50%")
        t.string("a", "五十", ResConfig(language = "zh", region = "CN"))
        t.bool("b", true, ResConfig(night = true))
        t.file("xml", "f", "res/xml/f.xml")
        val png = t.file("drawable", "p", "res/drawable-nodpi/p.png", ResConfig(density = ResConfig.DENSITY_NONE))
        t.array("days", listOf(ResValue.reference(png), ResValue.reference(png)))
        val v = ResText.values(t.added()) { t.name(it) }
        assertEquals(setOf("values", "values-zh-rCN", "values-night"), v.keys)
        assertTrue(v.getValue("values"), "<string name=\"a\" formatted=\"false\">50%</string>" in v.getValue("values"))
        val array = "    <array name=\"days\">\n        <item>@drawable/p</item>\n        <item>@drawable/p</item>\n    </array>\n"
        assertTrue(v.getValue("values"), array in v.getValue("values"))
        assertFalse("files are files of their own", v.values.any { "\"f\"" in it || "\"p\"" in it })
        // An enum attribute is written by its value's name.
        val list = Axml.tree { element("layer-list") { attr(AndroidAttrs.paddingMode, 1) } }
        val text = list.toText({ null })
        assertTrue(text, "android:paddingMode=\"stack\"" in text)
    }

    @Test
    fun aapt2ReadsItBackExactly() {
        val aapt2 = Sdk.aapt2
        val jar = Sdk.androidJar
        assumeNotNull(aapt2, jar)
        val table = ResTable("t.roundtrip")
        val zh = ResConfig(language = "zh", region = "CN")
        tricky.forEachIndexed { i, s -> table.string("s$i", s) }
        table.string("s0", "中文 'x'", zh)
        table.bool("b", true)
        table.bool("b", false, ResConfig(night = true))
        table.integer("n", 42)
        val accent = 0x0106003a
        val noDisplay = 0x01030055
        table.colorRef("c", accent)
        table.color("argb", 0x80FF0000.toInt())
        val png = table.file("drawable", "ht_m", "res/drawable-nodpi/ht_m.png", ResConfig(density = ResConfig.DENSITY_NONE))
        val map = Axml.tree {
            element("resources") {
                tricky.forEachIndexed { i, s -> element("item") { attr("name", s); attr("drawable", "ht_$i") } }
                element("icon") { attr("drawable", ResValue.reference(png)); attr("package", "com.a") }
            }
        }
        val inset = Axml.tree {
            element("inset") {
                ref(AndroidAttrs.drawable, png)
                attr(AndroidAttrs.inset, ResValue.fraction(-75f))
            }
        }
        table.file("xml", "ht_map", "res/xml/ht_map.xml")
        val icon = table.file("drawable", "ht_g", "res/drawable/ht_g.xml")
        val framework = mapOf(accent to "android:color/system_accent1_100", noDisplay to "android:style/Theme.NoDisplay")
        val names: (Int) -> String? = { table.name(it) ?: framework[it] }

        val dir = File(testOut, "restext").apply { deleteRecursively(); mkdirs() }
        fun write(path: String, text: String) = File(dir, path).apply { parentFile.mkdirs() }.writeText(text)
        for ((d, text) in ResText.values(table.added(), names)) write("res/$d/values.xml", text)
        write("res/xml/ht_map.xml", map.toText(names))
        write("res/drawable/ht_g.xml", inset.toText(names))
        File(dir, "res/drawable-nodpi/ht_m.png").apply { parentFile.mkdirs() }.writeBytes(TestPng.glyph(24))
        val manifest = Manifests.iconPack(
            packageName = "t.roundtrip", versionCode = 7, versionName = "1.0", minSdk = 31, targetSdk = 37,
            label = table.id("string", "s1"), icon = icon, hasCode = false, queries = listOf("moe.shiomi.hometint"),
            activities = listOf(
                Manifests.Activity("t.roundtrip.A", exported = true, theme = noDisplay, filters = listOf(
                    Manifests.IntentFilter(listOf("android.intent.action.MAIN"), listOf("android.intent.category.LAUNCHER")),
                )),
                Manifests.Activity("t.roundtrip.Launcher", exported = true, enabled = false, targetActivity = "t.roundtrip.A"),
            ),
        )
        val source = Manifests.projectText(manifest, names)
        // What the build sets itself is left to the build (the Android Gradle plugin refuses a manifest that sets it).
        for (gone in listOf("package=", "versionCode", "versionName", "uses-sdk", "minSdkVersion")) assertFalse(source, gone in source)
        assertTrue(source, "android:theme=\"@android:style/Theme.NoDisplay\"" in source)
        // The libraries' additions are removed when the project's build merges the manifests (not by aapt2 alone).
        val removed = source.lines().filter { "tools:node=\"remove\"" in it }
        assertEquals(source, 4, removed.size)
        write("AndroidManifest.xml", source.lines().filterNot { it in removed }.joinToString("\n")
            .replaceFirst("<manifest", "<manifest package=\"t.roundtrip\""))

        val compile = Sdk.run(dir, aapt2!!.path, "compile", "--dir", "res", "-o", "compiled.zip")
        assertEquals(compile.output, 0, compile.exit)
        val link = Sdk.run(dir, aapt2.path, "link", "-I", jar!!.absolutePath, "--manifest", "AndroidManifest.xml",
            "--min-sdk-version", "31", "--target-sdk-version", "37", "-o", "../restext.apk", "compiled.zip")
        assertEquals(link.output, 0, link.exit)
        val apk = File(testOut, "restext.apk")
        fun entry(name: String) = ZipFile(apk).use { z -> z.getInputStream(z.getEntry(name) ?: error("no $name")).use { it.readBytes() } }

        // Strings, per configuration.
        val t = TestParse.table(entry("resources.arsc"))
        fun typeId(name: String) = t.typeNames.strings.indexOf(name) + 1
        fun named(id: Int): String {
            val type = id ushr 16 and 0xFF
            val key = t.specs.getValue(type).types.firstNotNullOf { it.entries[id and 0xFFFF] }.first
            return t.typeNames.strings[type - 1] + "/" + t.keys.strings[key]
        }
        val strings = t.specs.getValue(typeId("string")).types
        fun valuesOf(c: ResConfig): Map<String, String> {
            val type = strings.single { ResConfig.normalize(it.config, 0, it.config.size).contentEquals(c.bytes()) }
            return type.entries.filterNotNull().associate { (key, v) -> t.keys.strings[key] to t.values.strings[v.second] }
        }
        val plain = valuesOf(ResConfig.DEFAULT)
        tricky.forEachIndexed { i, s -> assertEquals("string $i: $s", ResText.clean(s), plain["s$i"]) }
        assertEquals("中文 'x'", valuesOf(zh)["s0"])
        // Typed values.
        val colors = t.specs.getValue(typeId("color")).types.single().entries.filterNotNull().associate { (k, v) -> t.keys.strings[k] to v }
        assertEquals(ResValue.TYPE_REFERENCE to accent, colors["c"])
        assertEquals(ResValue.TYPE_INT_COLOR_ARGB8 to 0x80FF0000.toInt(), colors["argb"])
        val bools = t.specs.getValue(typeId("bool")).types.map { it.entries.single()!!.second.second }
        assertEquals(setOf(0, -1), bools.toSet())

        // The XML files' attributes.
        val items = TestParse.xml(entry("res/xml/ht_map.xml")).root.children
        tricky.forEachIndexed { i, s ->
            val a = items[i].attrs.single { it.name == "name" }
            assertEquals("attribute $i: $s", ResText.clean(s), a.raw)
            assertEquals(ResValue.TYPE_STRING, a.type)
        }
        val ref = items.last().attrs.single { it.name == "drawable" }
        assertEquals(ResValue.TYPE_REFERENCE, ref.type)
        assertEquals("drawable/ht_m", named(ref.data))
        val g = TestParse.xml(entry("res/drawable/ht_g.xml")).root.attrs.associateBy { it.name }
        assertEquals(ResValue.fraction(-75f).data, g.getValue("inset").data)
        assertEquals("drawable/ht_m", named(g.getValue("drawable").data))
        // The manifest's references.
        val m = TestParse.xml(entry("AndroidManifest.xml")).root
        val app = m.children.single { it.name == "application" }
        assertEquals("string/s1", named(app.attrs.single { it.name == "label" }.data))
        val activity = app.children.single { it.name == "activity" }
        assertEquals(noDisplay, activity.attrs.single { it.name == "theme" }.data)
        val alias = app.children.single { it.name == "activity-alias" }.attrs.associateBy { it.name }
        assertEquals(0, alias.getValue("enabled").data)
        assertEquals("t.roundtrip.A", alias.getValue("targetActivity").raw)
    }
}
