// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A pack's Android project (IconPackProject): the template project filled in with the pack's checked package and
 * version only, the pack's files added, and the project's build the same as the template's own.
 */
class IconPackProjectTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "iconpack").isDirectory }

    private fun record(pkg: String = "com.mio.icons", versionName: String? = "1.2.0") = IconPackExport.Record(
        pkg = pkg, name = "Icons \"x\" \${evil}", versionCode = 9, style = IconPackExport.Style.MONET, hidden = false,
        icons = 3, stamp = "", at = 0, versionName = versionName,
    )

    private fun zip(files: Map<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun unzip(bytes: ByteArray): Map<String, String> = LinkedHashMap<String, String>().also { m ->
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                m[e.name] = String(z.readBytes())
            }
        }
    }

    @Test
    fun fieldsAreThePackageAndVersionOnly() {
        val f = IconPackProject.fields(record(), 37)
        assertEquals("com.mio.icons", f["@PACKAGE@"])
        assertEquals("9", f["@VERSION_CODE@"])
        assertEquals("1.2.0", f["@VERSION_NAME@"])
        assertEquals("37", f["@TARGET_SDK@"])
        assertEquals("", f["@PACK_LOCALES@"])
        // The pack's own languages are kept by the build too (Italian isn't among the template's).
        val tr = record().copy(translations = mapOf("it" to IconPackExport.Text("Icone", ""), "zh-TW" to IconPackExport.Text("圖示", ""), "xx" to IconPackExport.Text("x", "")))
        assertEquals("\"it\", \"zh-rTW\"", IconPackProject.fields(tr, 37)["@PACK_LOCALES@"])
        // Without a version name, the code (as the pack's own manifest has it).
        assertEquals("9", IconPackProject.fields(record(versionName = null), 37)["@VERSION_NAME@"])
        // Nothing unchecked reaches a build script: a version name that isn't one is left out, as in the APK.
        assertEquals("9", IconPackProject.fields(record(versionName = "1\"; evil()"), 37)["@VERSION_NAME@"])
        assertThrows(IllegalStateException::class.java) { IconPackProject.fields(record(pkg = "com.mio.icons\"; x"), 37) }
    }

    @Test
    fun templateFilledInAndPackFilesAdded() {
        val template = zip(mapOf(
            "app/build.gradle.kts.in" to "applicationId = \"@PACKAGE@\"\nversionCode = @VERSION_CODE@\n",
            "app/src/main/res/values/strings.xml" to "<resources>@PACKAGE@ stays as it is</resources>",
        ))
        val out = ByteArrayOutputStream()
        IconPackProject.write(ByteArrayInputStream(template), mapOf("app/src/main/AndroidManifest.xml" to "<manifest/>".toByteArray()),
            IconPackProject.fields(record(), 37), "com.mio.icons/", out)
        val files = unzip(out.toByteArray())
        assertEquals(setOf("com.mio.icons/app/build.gradle.kts", "com.mio.icons/app/src/main/res/values/strings.xml",
            "com.mio.icons/app/src/main/AndroidManifest.xml"), files.keys)
        assertEquals("applicationId = \"com.mio.icons\"\nversionCode = 9\n", files["com.mio.icons/app/build.gradle.kts"])
        assertTrue(files.getValue("com.mio.icons/app/src/main/res/values/strings.xml").contains("@PACKAGE@"))
    }

    @Test
    fun refusedPathsAndLeftovers() {
        val template = zip(mapOf("a.kts.in" to "x = @UNKNOWN@"))
        assertThrows(IllegalStateException::class.java) {
            IconPackProject.write(ByteArrayInputStream(template), emptyMap(), IconPackProject.fields(record(), 37), "p/", ByteArrayOutputStream())
        }
        val plain = zip(mapOf("a.txt" to "x"))
        for (bad in listOf("../x", "/x", "a\\b", "a.txt")) assertThrows(bad, Exception::class.java) {
            IconPackProject.write(ByteArrayInputStream(plain), mapOf(bad to ByteArray(1)), IconPackProject.fields(record(), 37), "p/", ByteArrayOutputStream())
        }
    }

    /** The project builds the pack as the template is built: the same SDK levels, library, shrinking and rules. */
    @Test
    fun projectBuildMatchesTheTemplates() {
        val template = File(root, "iconpack/build.gradle.kts").readText()
        val project = File(root, "iconpack/project/app/build.gradle.kts.in").readText()
        fun pick(text: String, re: String) = Regex(re).findAll(text).map { it.value.trim() }.toList()
        for (re in listOf(
            "version = release\\(\\d+\\)", "minorApiLevel = \\d+", "targetSdk = \\d+",
            "namespace = \"[^\"]+\"", "isMinifyEnabled = \\w+", "isShrinkResources = \\w+", "proguardFiles\\([^)]*\\)",
            "JavaVersion\\.\\w+", "exclude\\([^)]*\\)",
        )) {
            val t = pick(template, re)
            val p = pick(project.replace("@TARGET_SDK@", Regex("targetSdk = (\\d+)").find(template)!!.groupValues[1]), re)
            assertTrue(re, t.isNotEmpty())
            assertEquals(re, t, p)
        }
        assertEquals("minSdk = ${IconPackExport.MIN_SDK}", pick(template, "minSdk = \\d+").single())
        // The library the template takes from the version catalog, written out in the project.
        val catalog = File(root, "gradle/libs.versions.toml").readText()
        val material = Regex("""(?m)^material = \{ module = "([^"]+)", version = "([^"]+)" }""").find(catalog)!!.groupValues
        assertTrue("implementation(libs.material)" in template)
        assertEquals(listOf("implementation(\"${material[1]}:${material[2]}\")"), pick(project, "implementation\\(\"[^\"]+\"\\)"))
    }
}
