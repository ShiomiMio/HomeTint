// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * [ResTable.load]: an aapt2-built table (a fixture linked here from XML, and the real MDC template when it has been
 * built) is renamed and extended, and every resource it had keeps its id and value.
 */
class ResTableLoadTest {
    companion object {
        const val TEMPLATE = "moe.shiomi.hometint.iconpack.template"
        const val PACK = "moe.shiomi.hometint.iconpack.merged"
        const val SYSTEM_ACCENT1_100 = 0x0106003a
        const val SYSTEM_NEUTRAL1_800 = 0x01060027
        val NODPI = ResConfig(density = ResConfig.DENSITY_NONE)

        // From minSdk 34 these give sparse type chunks, 16-bit offsets and compact entries (checked below).
        val COMPACT = arrayOf("--enable-sparse-encoding", "--enable-compact-entries")

        private val RES = mapOf(
            "values/attrs.xml" to """
                <resources>
                  <attr name="packAccent" format="color"/>
                  <declare-styleable name="PackView">
                    <attr name="packAccent"/>
                    <attr name="packMode" format="enum"><enum name="plain" value="0"/><enum name="tinted" value="1"/></attr>
                  </declare-styleable>
                </resources>""",
            "values/styles.xml" to """
                <resources>
                  <style name="Theme.Pack" parent="@android:style/Theme.DeviceDefault">
                    <item name="android:colorAccent">@color/accent</item>
                    <item name="packAccent">@color/accent</item>
                  </style>
                  <style name="Theme.Pack.Dialog"><item name="android:windowIsFloating">true</item></style>
                  <style name="Widget.Pack.Text" parent="@android:style/Widget.Material.TextView">
                    <item name="android:textColor">@color/surface</item>
                  </style>
                </resources>""",
            "values/values.xml" to """
                <resources>
                  <string name="title">Template</string>
                  <string name="styled">Made with <b>HomeTint</b> and <i>care</i></string>
                  <plurals name="icons"><item quantity="one">%d icon</item><item quantity="other">%d icons</item></plurals>
                  <string-array name="modes"><item>Plain</item><item>Tinted</item></string-array>
                  <integer name="columns">4</integer>
                  <dimen name="pad">16dp</dimen>
                  <bool name="wide">false</bool>
                  <color name="accent">#ff3366ff</color>
                  <color name="surface">@android:color/system_neutral1_50</color>
                </resources>""",
            // An overlayable declaration: a package chunk ResTable does not model, kept verbatim.
            "values/overlayable.xml" to """
                <resources>
                  <overlayable name="PackLook" actor="overlay://theme">
                    <policy type="public"><item type="color" name="accent"/><item type="string" name="title"/></policy>
                  </overlayable>
                </resources>""",
            "values-night/colors.xml" to """
                <resources><color name="surface">@android:color/system_neutral1_900</color></resources>""",
            "values-zh-rCN/strings.xml" to """
                <resources><string name="title">模板</string><string name="styled">由 <b>HomeTint</b> 制作</string></resources>""",
            "values-ja/strings.xml" to """<resources><string name="title">テンプレート</string></resources>""",
            "values-sw600dp/dimens.xml" to """<resources><dimen name="pad">24dp</dimen><bool name="wide">true</bool></resources>""",
            "layout/main.xml" to """
                <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" android:id="@+id/root"
                    android:layout_width="match_parent" android:layout_height="match_parent" android:orientation="vertical">
                  <TextView android:id="@+id/label" style="@style/Widget.Pack.Text" android:layout_width="wrap_content"
                      android:layout_height="wrap_content" android:text="@string/styled"/>
                </LinearLayout>""",
            "drawable/shape.xml" to """
                <shape xmlns:android="http://schemas.android.com/apk/res/android"><solid android:color="@color/accent"/></shape>""",
        )

        private const val MANIFEST = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$TEMPLATE">
              <application android:label="@string/title" android:theme="@style/Theme.Pack"/>
            </manifest>"""

        /** Links the fixture with aapt2 into build/test-out/fixture/[name].apk, or null without aapt2/android.jar. */
        fun fixture(name: String, minSdk: Int, vararg flags: String): File? {
            val aapt2 = Sdk.aapt2 ?: return null
            val jar = Sdk.androidJar ?: return null
            val dir = File(testOut, "fixture/$name").apply { deleteRecursively(); mkdirs() }
            for ((path, xml) in RES) File(dir, "res/$path").apply { parentFile.mkdirs() }.writeText(xml.trimIndent())
            File(dir, "res/drawable-mdpi").mkdirs()
            File(dir, "res/drawable-xxhdpi").mkdirs()
            File(dir, "res/drawable-mdpi/dot.png").writeBytes(TestPng.glyph(24))
            File(dir, "res/drawable-xxhdpi/dot.png").writeBytes(TestPng.glyph(72))
            File(dir, "AndroidManifest.xml").writeText(MANIFEST.trimIndent())
            val compile = Sdk.run(dir, aapt2.path, "compile", "--dir", "res", "-o", "compiled.zip")
            assertEquals(compile.output, 0, compile.exit)
            val link = Sdk.run(dir, aapt2.path, "link", "-I", jar.absolutePath, "--manifest", "AndroidManifest.xml",
                "--min-sdk-version", "$minSdk", "--target-sdk-version", "37", *flags, "-o", "../$name.apk",
                "compiled.zip")
            assertEquals(link.output, 0, link.exit)
            return File(testOut, "fixture/$name.apk")
        }

        fun entryBytes(apk: File, name: String): ByteArray =
            ZipFile(apk).use { z -> z.getInputStream(z.getEntry(name)).use { it.readBytes() } }

        fun dump(apk: File): String {
            val r = Sdk.run(apk.parentFile, Sdk.aapt2!!.path, "dump", "resources", apk.name)
            assertEquals(r.output.take(2000), 0, r.exit)
            return r.output
        }

        /** Every resource of [before] is in [after] with the same id, name and values; [after] may add values. */
        fun assertKept(before: Map<Int, List<String>>, after: Map<Int, List<String>>, changed: Set<Int> = emptySet()) {
            assertTrue("resources in the loaded table", before.size > 10)
            for ((id, lines) in before) {
                val now = after[id] ?: throw AssertionError("0x%08x %s lost".format(id, lines.first()))
                if (id in changed) {
                    var i = 0
                    for (l in now) if (i < lines.size && l == lines[i]) i++
                    assertEquals("0x%08x keeps its values in order".format(id), lines.size, i)
                } else {
                    assertEquals("0x%08x unchanged".format(id), lines, now)
                }
            }
        }

        fun ids(blocks: Map<Int, List<String>>): Map<String, Int> =
            blocks.entries.associate { (id, lines) -> lines.first().split(' ')[2] to id } // "resource 0x… type/name …"

        /** The pack APK: the loaded APK's files with a new manifest and table, plus [extra] files. */
        fun writeApk(out: File, from: File, manifest: ByteArray, arsc: ByteArray, extra: Map<String, ByteArray>) {
            val keys = TestCert.ecKeyPair()
            ApkWriter.write(out, manifest, keys.private, TestCert.selfSigned(keys)) {
                add(ApkWriter.RESOURCES, arsc)
                ZipFile(from).use { z ->
                    for (e in z.entries()) {
                        if (e.isDirectory || e.name == ApkWriter.MANIFEST || e.name == ApkWriter.RESOURCES) continue
                        z.getInputStream(e).use { add(e.name, it) } // streamed: res/2f.xml and res/2F.xml differ
                    }
                }
                for ((name, bytes) in extra) add(name, bytes)
            }
        }
    }

    @Test
    fun roundTripIsByteIdentical() {
        val plain = fixture("plain", 31)
        assumeNotNull(plain)
        val compact = fixture("compact", 34, *COMPACT)!!
        assertTrue("sparse and 16-bit chunks", typeChunkFlags(entryBytes(compact, ApkWriter.RESOURCES)).containsAll(listOf(1, 2)))
        assertTrue("compact entries", compactEntries(entryBytes(compact, ApkWriter.RESOURCES)) > 0)
        for (apk in listOf(plain!!, compact)) {
            val arsc = entryBytes(apk, ApkWriter.RESOURCES)
            assertArrayEquals(apk.name, arsc, ResTable.load(arsc, TEMPLATE).build())
            val renamed = ResTable.load(arsc, PACK).build()
            assertEquals(arsc.size, renamed.size)
            assertEquals(PACK, String(CharArray(128) { TestParse.le(renamed).getChar(12 + TestParse.le(renamed).getInt(16) + 12 + 2 * it) }).substringBefore('\u0000'))
        }
        // Our own tables load the same way.
        val own = ResTable("com.example.own").apply {
            string("a", "x"); string("a", "y", ResConfig.parse("ja")); colorRef("c", SYSTEM_ACCENT1_100)
        }.build()
        assertArrayEquals(own, ResTable.load(own, "com.example.own").build())
    }

    @Test
    fun mergeKeepsEverythingAndAdds() {
        for ((name, minSdk, flags) in listOf(Triple("plain", 31, arrayOf<String>()), Triple("compact", 34, COMPACT))) {
            val template = fixture(name, minSdk, *flags)
            assumeNotNull(template)
            merge(template!!, "merged-$name", minSdk)
        }
    }

    private fun merge(template: File, outName: String, minSdk: Int) {
        val arsc = entryBytes(template, ApkWriter.RESOURCES)
        val before = TestParse.dumpBlocks(dump(template))
        val old = ids(before)
        val t = ResTable.load(arsc, PACK)
        for ((key, id) in old) assertEquals(key, id, t.id(key.substringBefore('/'), key.substringAfter('/')))
        val theme = t.id("style", "Theme.Pack")
        val accent = t.id("color", "accent")

        val glyph = t.file("drawable", "pack_glyph", "res/drawable-nodpi/pack_glyph.png", NODPI)
        val filter = t.file("xml", "appfilter", "res/xml/appfilter.xml") // a type the template lacks
        val icon = t.file("mipmap", "pack_icon", "res/mipmap-anydpi/pack_icon.xml", ResConfig.parse("anydpi"))
        val label = t.string("pack_label", "Merged Pack")
        t.string("pack_label", "合并图标包", ResConfig.parse("zh-rCN"))
        t.string("pack_label", "合併圖示包", ResConfig.parse("zh-rTW"))
        t.string("pack_label", "マージパック", ResConfig.parse("ja"))
        val bg = t.colorRef("pack_bg", SYSTEM_ACCENT1_100)
        t.colorRef("pack_bg", SYSTEM_NEUTRAL1_800, ResConfig.NIGHT)
        assertEquals(accent, t.color("accent", 0xff99ccff.toInt(), ResConfig.NIGHT)) // night variant of an old entry
        val columns = t.integer("pack_columns", 5)
        val days = t.array("pack_days", listOf(ResValue.reference(glyph), ResValue.reference(icon), ResValue.reference(glyph))) // a type the template lacks
        expectFailure { t.array("pack_none", emptyList()) }
        expectFailure { t.string("title", "again") } // the template already has a default value
        expectFailure { t.string("title", "again", ResConfig.parse("ja")) }
        expectFailure { t.id("style", "not a name") }

        // New entries take the next ids; new types the next type ids.
        val oldDrawables = old.filterKeys { it.startsWith("drawable/") }.values
        assertEquals(oldDrawables.first() and 0xFFFF0000.toInt(), glyph and 0xFFFF0000.toInt())
        assertTrue(oldDrawables.all { it < glyph })
        val oldTypeIds = old.values.map { it ushr 16 and 0xFF }.toSet()
        assertTrue((filter ushr 16 and 0xFF) > oldTypeIds.max())
        assertEquals((filter ushr 16 and 0xFF) + 1, icon ushr 16 and 0xFF)

        val merged = t.build()
        assertArrayEquals("build() is repeatable", merged, t.build())
        assertArrayEquals("overlayable chunk kept verbatim", chunk(arsc, 0x0204), chunk(merged, 0x0204))
        val flags = TestParse.specFlags(merged)
        assertEquals("night added to accent's spec flags", ResConfig.CONFIG_UI_MODE,
            flags.getValue(accent ushr 16 and 0xFF)[accent and 0xFFFF] and ResConfig.CONFIG_UI_MODE)
        assertEquals("old flags kept", TestParse.specFlags(arsc).getValue(theme ushr 16 and 0xFF),
            flags.getValue(theme ushr 16 and 0xFF))

        val adaptive = Axml.document {
            element("adaptive-icon") {
                element("background") { ref(AndroidAttrs.drawable, bg) }
                element("foreground") { ref(AndroidAttrs.drawable, glyph) }
            }
        }
        val appfilter = Axml.document { element("resources") { element("item") { attr("component", "ComponentInfo{a.b/a.b.C}"); attr("drawable", "pack_glyph") } } }
        val manifest = Manifests.iconPack(
            packageName = PACK, versionCode = 1, versionName = "1", minSdk = minSdk, targetSdk = 37, label = label,
            icon = icon, hasCode = false, theme = theme,
        ).toByteArray()
        val apk = File(testOut, "$outName.apk")
        writeApk(apk, template, manifest, merged, mapOf(
            "res/drawable-nodpi/pack_glyph.png" to TestPng.glyph(64),
            "res/xml/appfilter.xml" to appfilter,
            "res/mipmap-anydpi/pack_icon.xml" to adaptive,
        ))

        val out = dump(apk)
        println("aapt2 dump resources $outName.apk (excerpt):\n" + out.lines().filter {
            it.contains("Package name") || it.contains("pack_") || it.contains("color/accent") || it.contains("#ff99ccff") ||
                it.contains("appfilter") || it.contains("(night) @0x01060027") || it.contains("合并")
        }.joinToString("\n"))
        assertTrue(out.contains("Package name=$PACK id=7f"))
        val after = TestParse.dumpBlocks(out)
        assertKept(before, after, changed = setOf(accent))
        assertTrue(after.getValue(accent).any { it.trim() == "(night) #ff99ccff" })
        assertEquals(listOf("() @0x0106003a", "(night) @0x01060027"), after.getValue(bg).drop(1).map { it.trim() })
        assertTrue(after.getValue(label).any { it.trim() == "(zh-rCN) \"合并图标包\"" })
        assertEquals(listOf("(nodpi) (file) res/drawable-nodpi/pack_glyph.png type=PNG"), after.getValue(glyph).drop(1).map { it.trim() })
        assertEquals(listOf("() (file) res/xml/appfilter.xml type=XML"), after.getValue(filter).drop(1).map { it.trim() })
        assertEquals(listOf("() 5"), after.getValue(columns).drop(1).map { it.trim() })
        assertEquals(listOf("() (array) size=3", "[@drawable/pack_glyph, @mipmap/pack_icon, @drawable/pack_glyph]"),
            after.getValue(days).drop(1).map { it.trim() })
        assertEquals(before.size + 7, after.size)

        val overlays = Sdk.run(apk.parentFile, Sdk.aapt2!!.path, "dump", "overlayable", apk.name)
        println("aapt2 dump overlayable $outName.apk:\n${overlays.output}")
        assertEquals(overlays.output, 0, overlays.exit)
        assertTrue(overlays.output.contains("PackLook"))
        assertTrue(overlays.output.contains("color/accent"))
        val badging = Sdk.run(apk.parentFile, Sdk.aapt2!!.path, "dump", "badging", apk.name)
        println("aapt2 dump badging $outName.apk:\n${badging.output}")
        assertEquals(badging.output, 0, badging.exit)
        assertTrue(badging.output.contains("package: name='$PACK' versionCode='1' versionName='1'"))
        assertTrue(badging.output.contains("application-label:'Merged Pack'"))
        assertTrue(badging.output.contains("application-label-zh-CN:'合并图标包'"))
        apksigner(apk)
    }

    /** The real MDC template (iconpack module), when it has been built; it is only read. */
    @Test
    fun realTemplate() {
        val template = System.getProperty("iconpack.template")?.let(::File)
        assumeTrue("no template APK", template != null && template.isFile && template.length() > 200_000)
        assumeNotNull(Sdk.aapt2)
        val arsc = entryBytes(template!!, ApkWriter.RESOURCES)
        assertArrayEquals("round trip", arsc, ResTable.load(arsc, TEMPLATE).build())
        val before = TestParse.dumpBlocks(dump(template))
        val old = ids(before)
        val t = ResTable.load(arsc, PACK)
        for ((key, id) in old) assertEquals(key, id, t.id(key.substringBefore('/'), key.substringAfter('/')))

        // The template's own theme, from its manifest.
        val templateManifest = TestParse.xml(entryBytes(template, ApkWriter.MANIFEST))
        val theme = templateManifest.root.children.first { it.name == "application" }.attrs
            .firstOrNull { it.resId == AndroidAttrs.theme.id }?.data ?: old.entries.first { it.key.startsWith("style/") }.value
        val glyph = t.file("drawable", "pack_glyph", "res/drawable-nodpi/pack_glyph.png", NODPI)
        val filter = t.file("xml", "appfilter", "res/xml/appfilter.xml")
        val icon = t.file("mipmap", "pack_icon", "res/mipmap-anydpi/pack_icon.xml", ResConfig.parse("anydpi"))
        val label = t.string("pack_label", "Merged Pack")
        t.string("pack_label", "合并图标包", ResConfig.parse("zh-rCN"))
        val bg = t.colorRef("pack_bg", SYSTEM_ACCENT1_100)
        t.colorRef("pack_bg", SYSTEM_NEUTRAL1_800, ResConfig.NIGHT)
        t.integer("pack_columns", 5)
        val merged = t.build()

        val adaptive = Axml.document {
            element("adaptive-icon") {
                element("background") { ref(AndroidAttrs.drawable, bg) }
                element("foreground") { ref(AndroidAttrs.drawable, glyph) }
            }
        }
        val manifest = Manifests.iconPack(
            packageName = PACK, versionCode = 1, versionName = "1", minSdk = 31, targetSdk = 37, label = label,
            icon = icon, hasCode = true, theme = theme,
        ).toByteArray()
        val apk = File(testOut, "merged-template.apk")
        writeApk(apk, template, manifest, merged, mapOf(
            "res/drawable-nodpi/pack_glyph.png" to TestPng.glyph(64),
            "res/xml/appfilter.xml" to Axml.document { element("resources") },
            "res/mipmap-anydpi/pack_icon.xml" to adaptive,
        ))
        val after = TestParse.dumpBlocks(dump(apk))
        assertKept(before, after)
        assertEquals(before.size + 6, after.size)
        assertNotNull(after[filter])
        println("real template: ${before.size} resources kept, ids 0x%08x (xml/appfilter) 0x%08x (mipmap/pack_icon)".format(filter, icon))
        val badging = Sdk.run(apk.parentFile, Sdk.aapt2!!.path, "dump", "badging", apk.name)
        println("aapt2 dump badging merged-template.apk:\n${badging.output.lines().take(8).joinToString("\n")}")
        assertEquals(badging.output, 0, badging.exit)
        assertTrue(badging.output.contains("package: name='$PACK'"))
        assertTrue(badging.output.contains("application-label:'Merged Pack'"))
        apksigner(apk)
    }

    /** The flags byte of every type chunk (1 = sparse, 2 = 16-bit offsets). */
    private fun typeChunkFlags(arsc: ByteArray): List<Int> = chunks(arsc).filter { it.first == 0x0201 }
        .map { arsc[it.second + 9].toInt() and 0xFF }

    /** Entries with FLAG_COMPACT in 16-bit-offset type chunks. */
    private fun compactEntries(arsc: ByteArray): Int {
        val b = TestParse.le(arsc)
        var n = 0
        for ((type, at) in chunks(arsc)) {
            if (type != 0x0201 || arsc[at + 9].toInt() and 0xFF != 2) continue
            val count = b.getInt(at + 12)
            val entries = at + b.getInt(at + 16)
            val offsets = at + (b.getShort(at + 2).toInt() and 0xFFFF)
            for (i in 0 until count) {
                val o = b.getShort(offsets + 2 * i).toInt() and 0xFFFF
                if (o != 0xFFFF && b.getShort(entries + 4 * o + 2).toInt() and 0x8 != 0) n++
            }
        }
        return n
    }

    /** The bytes of the one package-level chunk of [type]. */
    private fun chunk(arsc: ByteArray, type: Int): ByteArray {
        val at = chunks(arsc).single { it.first == type }.second
        return arsc.copyOfRange(at, at + TestParse.le(arsc).getInt(at + 4))
    }

    /** (chunk type, offset) of every chunk inside the package. */
    private fun chunks(arsc: ByteArray): List<Pair<Int, Int>> {
        val b = TestParse.le(arsc)
        val pkg = 12 + b.getInt(16)
        val end = pkg + b.getInt(pkg + 4)
        val out = ArrayList<Pair<Int, Int>>()
        var p = pkg + (b.getShort(pkg + 2).toInt() and 0xFFFF)
        while (p < end) {
            out += (b.getShort(p).toInt() and 0xFFFF) to p
            p += b.getInt(p + 4)
        }
        return out
    }

    private fun apksigner(apk: File) {
        val tool = Sdk.apksigner ?: return
        val r = Sdk.run(apk.parentFile, tool.path, "verify", "-v", "--min-sdk-version", "31", apk.name)
        println("apksigner verify ${apk.name}:\n${r.output.lines().filter { !it.startsWith("WARNING") }.take(4).joinToString("\n")}")
        assertEquals(r.output, 0, r.exit)
        assertTrue(r.output.contains("Verifies"))
        assertTrue(r.output.contains("Verified using v3 scheme (APK Signature Scheme v3): true"))
    }

    @Test
    fun refusesWhatItCannotKeep() {
        val own = ResTable("com.example.a").apply { string("s", "x") }.build()
        // Two packages.
        val two = own.copyOf()
        TestParse.le(two).putInt(8, 2)
        expectFailure { ResTable.load(two, "com.example.b") }
        // A shared library (package id 0).
        val lib = own.copyOf()
        val b = TestParse.le(lib)
        b.putInt(12 + b.getInt(16) + 8, 0)
        expectFailure { ResTable.load(lib, "com.example.b") }
        expectFailure { ResTable.load(own.copyOf(own.size - 4), "com.example.b") }
    }

    private fun expectFailure(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        fail("expected IllegalArgumentException")
    }
}
