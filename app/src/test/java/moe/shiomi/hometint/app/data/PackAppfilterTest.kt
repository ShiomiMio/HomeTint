// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The compiled icon map: each item names its drawable for launchers and gives its id for the pack's own page, which
 * reads that instead of looking thousands of names up one by one (a large pack froze opening its page).
 */
class PackAppfilterTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "iconpack").isDirectory }

    private val ids = mapOf("ht_a_com_a" to 0x7f080001, "ht_c_com_b" to 0x7f080002)
    private val names: (Int) -> String? = { id -> ids.entries.firstOrNull { it.value == id }?.let { "drawable/${it.key}" } }

    private fun tree() = IconPackBuild.appfilterTree(
        listOf(Triple("com.a/com.a.Main", "ht_a_com_a", "A & B"), Triple("com.b/com.b.Main", "ht_c_com_b", "B")),
        listOf("com.c/com.c.Cal" to "ht_a_com_c_"),
        ids::getValue,
    )

    @Test
    fun itemsCarryTheirDrawablesId() {
        // (As the Android project export writes it: aapt2 compiles "@drawable/…" back to the same reference.)
        // (Laid out over several lines where long: compared with its spaces squeezed.)
        val text = tree().toText(names).replace(Regex("""\s+"""), " ")
        assertTrue(text, text.contains(
            "<item component=\"ComponentInfo{com.a/com.a.Main}\" drawable=\"ht_a_com_a\" name=\"A &amp; B\" ht_drawable=\"@drawable/ht_a_com_a\" />",
        ))
        assertTrue(text, text.contains("ht_drawable=\"@drawable/ht_c_com_b\""))
        // Calendars name a prefix of 31 drawables: no id.
        assertTrue(text, text.contains("<calendar component=\"ComponentInfo{com.c/com.c.Cal}\" prefix=\"ht_a_com_c_\" />"))
        // Compiled as the pack holds it (binary XML).
        val bytes = tree().toByteArray()
        assertEquals(0x03, bytes[0].toInt())
    }

    /** What the pack draws for apps it has no icon for comes first, as ADW packs write it; its scale never an exponent. */
    @Test
    fun fallbackBeforeItems() {
        val fb = IconPackBuild.PackFallback(listOf("ht_fb_back_1", "ht_fb_back_2"), "ht_fb_mask", null, 0.8f)
        val tree = IconPackBuild.appfilterTree(listOf(Triple("com.a/com.a.Main", "ht_a_com_a", "A")), emptyList(), ids::getValue, fb)
        val text = tree.toText(names).replace(Regex("""\s+"""), " ")
        assertTrue(text, text.contains("<iconback img1=\"ht_fb_back_1\" img2=\"ht_fb_back_2\" />"))
        assertTrue(text, text.contains("<iconmask img1=\"ht_fb_mask\" />"))
        assertTrue(text, !text.contains("iconupon"))
        // (A string, as aapt2 keeps it: "\" so it isn't compiled to a number.)
        assertTrue(text, text.indexOf("<scale factor=\"0.\\8\" />") in 0 until text.indexOf("<item"))
        assertEquals("0.75", IconPackBuild.PackFallback(emptyList(), "m", null, 0.75f).factor)
        assertEquals("1", IconPackBuild.PackFallback(emptyList(), "m", null, 1f).factor)
        assertEquals("0.0001", IconPackBuild.PackFallback(emptyList(), "m", null, 0.0001f).factor)
        assertEquals("0.3333", IconPackBuild.PackFallback(emptyList(), "m", null, 1f / 3).factor)
    }

    /** Launchers' keywords and clocks, after the apps' items, as the text map writes them (clockText). */
    @Test
    fun keywordsAndClocks() {
        val clock = IconPackBuild.PackClock("ht_k_com_k", 1, 2, -1, 10, 10, 0)
        val tree = IconPackBuild.appfilterTree(
            listOf(Triple("com.a/com.a.Main", "ht_a_com_a", "A")), emptyList(), ids::getValue,
            specials = listOf(":BROWSER" to "ht_sp_browser"), clocks = listOf(clock),
        )
        val text = tree.toText(names).replace(Regex("""\s+"""), " ")
        assertTrue(text, text.contains("<item component=\":BROWSER\" drawable=\"ht_sp_browser\" />"))
        assertTrue(text, text.indexOf(":BROWSER") > text.indexOf("com.a/com.a.Main"))
        assertTrue(text, text.contains(IconPackBuild.clockText(clock).trim().replace(Regex("""\s+"""), " ")))
        assertEquals(0x03, tree.toByteArray()[0].toInt())
    }

    /** The attribute's name is the one the template reads (iconpack/…/Pack.java, DRAWABLE_ID). */
    @Test
    fun theTemplateReadsTheSameAttribute() {
        val pack = File(root, "iconpack/src/main/java/moe/shiomi/hometint/iconpack/Pack.java").readText()
        val name = Regex("""DRAWABLE_ID\s*=\s*"([^"]+)"""").find(pack)?.groupValues?.get(1)
        assertEquals(IconPackBuild.DRAWABLE_ID, name)
    }

    @Test
    fun eachPackagesMainEntryComesFirst() {
        // (Launchers that look an icon up by package take the package's first item.)
        val map = mutableListOf("c/Call", "a/One", "c/Contacts", "b/Two", "c/Other", "a/Main")
        IconPackBuild.mainFirst(map, mapOf("c" to "c/Contacts", "a" to "a/Main", "b" to "b/Missing"), { it }, { it.substringBefore('/') })
        assertEquals(listOf("c/Contacts", "c/Call", "a/Main", "a/One", "b/Two", "c/Other"), map)
    }

    @Test
    fun anotherEntryAloneDoesNotStandForItsApp() {
        // ("b" has an item of the pack's; only the main entry of "a" and none of "c"'s has an icon to draw.)
        val drawn = listOf("a/Other", "a/Main", "b/Other", "c/Other", "d/Other")
        val mains = mapOf("a" to "a/Main", "b" to "b/Main", "c" to "c/Main")
        assertEquals(listOf("a/Other", "a/Main", "b/Other"), IconPackBuild.withMain(drawn, mains, setOf("b"), { it }, { it.substringBefore('/') }))
    }

    @Test
    fun shortClassNamesAreWrittenInFull() {
        assertEquals("com.a.Main", IconPackBuild.fullClass("com.a", ".Main"))
        assertEquals("org.b.Main", IconPackBuild.fullClass("com.a", "org.b.Main"))
    }

    @Test
    fun assetsCopyKeepsAppsHereThenOthersUpToTheLimit() {
        val small = listOf("here", "away")
        assertEquals(small, IconPackBuild.assetItems(small, 0) { it == "here" })
        val big = (0 until 5000).map { if (it % 2 == 0) "away$it" else "here$it" }
        val kept = IconPackBuild.assetItems(big, 10) { it.startsWith("here") }
        assertEquals(3990, kept.size)
        assertEquals(2500, kept.count { it.startsWith("here") })
        assertEquals(big.filter { it in kept.toSet() }, kept)
    }
}
