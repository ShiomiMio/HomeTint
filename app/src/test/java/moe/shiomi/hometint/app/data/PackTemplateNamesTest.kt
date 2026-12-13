// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The values a pack is made with (IconPackBuild.build) are added to the template's own resources: a name the template
 * already has fails the build ("already has a value"), and one it has while the pack leaves the value out would show
 * the template's text in its place.
 */
class PackTemplateNamesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "iconpack").isDirectory }

    @Test
    fun packValuesAreNotTemplateNames() {
        val source = File(root, "app/src/main/java/moe/shiomi/hometint/app/data/IconPackBuild.kt").readText()
        val written = Regex("""table\.(?:string|bool|integer|colorRef)\("([A-Za-z0-9_]+)"""").findAll(source).map { it.groupValues[1] }.toSet()
        assertTrue(written.containsAll(listOf("hometint_author", "hometint_description", "hometint_made_with")))
        val template = File(root, "iconpack/src/main/res").listFiles().orEmpty().filter { it.name.startsWith("values") }
            .flatMap { it.listFiles().orEmpty().toList() }.filter { it.extension == "xml" }
            .flatMap { f -> Regex("""name="([A-Za-z0-9_.]+)"""").findAll(f.readText()).map { it.groupValues[1] }.toList() }
            .toSet()
        assertTrue(template.isNotEmpty())
        val both = written intersect template
        assertTrue("in the template and written by the export: $both", both.isEmpty())
    }

    /** Every language a pack's name can be given in is a locale its resources can be written for. */
    @Test
    fun translationLanguagesAreResourceLocales() {
        val configs = IconPackExport.LANGUAGES.map { IconPackExport.configOf(it) }
        assertEquals(IconPackExport.LANGUAGES.size, configs.toSet().size)
        assertEquals("in", IconPackExport.configOf("id").language)
        assertEquals("zh-rTW", IconPackExport.configOf("zh-TW").qualifiers)
        assertEquals("pt-rBR", IconPackExport.configOf("pt-BR").qualifiers)
        assertEquals("ja", IconPackExport.configOf("ja").qualifiers)
    }

    /** Icons are named by their app (stable across versions, readable in launchers' pickers), never twice. */
    @Test
    fun iconNamesFollowTheApp() {
        val used = HashSet<String>()
        assertEquals("a_com_android_chrome", IconPackExport.drawableName("a_", "com.android.chrome", used))
        assertEquals("a_com_android_chrome_2", IconPackExport.drawableName("a_", "com.android.chrome", used))
        // (Package names keep their underscores: "com.a_b" and "com_a.b" both read com_a_b, and must not clash.)
        assertEquals("a_com_a_b", IconPackExport.drawableName("a_", "com.a_b", used))
        assertEquals("a_com_a_b_2", IconPackExport.drawableName("a_", "com_a.b", used))
        assertEquals("c_com_android_chrome", IconPackExport.drawableName("c_", "com.android.chrome", used))
        assertEquals("a_com_example_app", IconPackExport.drawableName("a_", "Com.Example.App", used))
        // An activity of a package with several: its own name, the same in every version.
        val act = "com.x/com.x.Second"
        assertEquals("a_com_x_" + Integer.toHexString("com.x.Second".hashCode()), IconPackExport.drawableName("a_", act, used))
        assertEquals("a_com_x_" + Integer.toHexString("com.x.Second".hashCode()), IconPackExport.drawableName("a_", act, HashSet()))
    }

    @Test
    fun namesOfLongPackagesStayWithinWhatAPackMayName() {
        // (PackGuard takes "ht_" and at most 160 more; a Monet icon's mask adds "m".)
        val long = "com." + "a".repeat(250)
        val used = HashSet<String>()
        val n = IconPackExport.drawableName("a_", "$long/$long.Main", used)
        assertTrue(("ht_m$n").length <= 3 + 160)
        assertTrue(IconPackExport.drawableName("a_", "$long/$long.Main", used) != n)
    }
}
