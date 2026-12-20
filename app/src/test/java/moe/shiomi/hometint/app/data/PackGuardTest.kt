// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ServiceInfo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PackGuard: a pack is HomeTint's template, unchanged, plus HomeTint's own data, whatever the input tried. Each case
 * below is a way someone could try to slip something into an APK that HomeTint signs and installs.
 */
class PackGuardTest {
    private val dir: File = Files.createTempDirectory("packguard").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val dex = "dex\n035\u0000".toByteArray() + ByteArray(200) { it.toByte() }
    private val axml = byteArrayOf(0x03, 0x00, 0x08, 0x00) + ByteArray(60) { 1 }
    private val table = byteArrayOf(0x02, 0x00, 0x0C, 0x00) + ByteArray(60) { 2 }
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(40) { 3 }
    private val appfilter = (
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n" +
            "    <item component=\"ComponentInfo{com.a/com.a.Main}\" drawable=\"a_com_a\" name=\"A &amp; B &quot;x&quot;\" />\n" +
            "    <calendar component=\"ComponentInfo{com.c/com.c.Cal}\" prefix=\"c_com_c_\" />\n" +
            "</resources>\n"
        ).toByteArray()

    private val templateFiles = linkedMapOf(
        "AndroidManifest.xml" to axml,
        "classes.dex" to dex,
        "res/zq.xml" to axml,
        "res/zE.png" to png,
        "resources.arsc" to table,
    )
    private val template = PackGuard.entries(ByteArrayInputStream(zipBytes(templateFiles)))

    private fun zipBytes(files: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    /** What HomeTint makes: the template's files, its own manifest and table, generated pictures and maps. */
    private fun pack(): LinkedHashMap<String, ByteArray> = linkedMapOf(
        "AndroidManifest.xml" to (axml + byteArrayOf(9)),
        "classes.dex" to dex,
        "res/zq.xml" to axml,
        "res/zE.png" to png,
        "resources.arsc" to (table + byteArrayOf(9)),
        "res/drawable-nodpi/ht_a_com_a.png" to png,
        "res/drawable/ht_icon.xml" to axml,
        "res/drawable-night-nodpi/ht_a_com_a.png" to png,
        "res/drawable-night/ht_icon.xml" to axml,
        "res/xml/ht_appfilter.xml" to axml,
        "assets/appfilter.xml" to appfilter,
    )

    private fun check(files: Map<String, ByteArray>) {
        val f = File(dir, "p${files.hashCode()}.apk")
        f.writeBytes(zipBytes(files))
        PackGuard.checkZip(f, template)
    }

    private fun refused(files: Map<String, ByteArray>) {
        assertThrows(PackGuard.Refused::class.java) { check(files) }
    }

    @Test
    fun hometintsOwnPackPasses() = check(pack())

    @Test
    fun codeIsTheTemplatesOnly() {
        refused(pack().apply { put("classes.dex", dex + byteArrayOf(0)) })
        refused(pack().apply { put("classes2.dex", dex) })
        refused(pack().apply { remove("classes.dex") })
        refused(pack().apply { put("lib/arm64-v8a/libx.so", byteArrayOf(0x7F, 0x45, 0x4C, 0x46)) })
        refused(pack().apply { put("assets/x.dex", dex) })
        refused(pack().apply { put("res/zq.xml", axml + byteArrayOf(1)) })
        // For the user's check: a changed template file may be another HomeTint version's; an added file never is.
        val changed = assertThrows(PackGuard.Refused::class.java) { check(pack().apply { put("classes.dex", dex + byteArrayOf(0)) }) }
        assertTrue(changed.template)
        val added = assertThrows(PackGuard.Refused::class.java) { check(pack().apply { put("classes2.dex", dex) }) }
        assertFalse(added.template)
    }

    @Test
    fun onlyGeneratedNamesAndKinds() {
        for (name in listOf(
            "res/drawable/ht_A.png", "res/drawable/x.png", "res/raw/ht_a.png", "res/drawable/ht_a.png.dex",
            "res/drawable/../classes.dex", "/res/drawable/ht_a.png", "res\\drawable\\ht_a.png", "META-INF/MANIFEST.MF",
            "META-INF/services/x", "assets/other.xml", "kotlin/x.kotlin_builtins", "res/drawable/ht_a.webp", "dir/",
            "res/drawable-night-xxhdpi/ht_a.png", "res/raw-night/ht_a.png", "res/xml-night/ht_a.xml",
        )) refused(pack().apply { put(name, png) })
        // The right name with the wrong content: a zip, a dex or a script where a picture or binary XML should be.
        refused(pack().apply { put("res/drawable-nodpi/ht_b.png", zipBytes(mapOf("classes.dex" to dex))) })
        refused(pack().apply { put("res/drawable-nodpi/ht_b.png", dex) })
        refused(pack().apply { put("res/drawable-night-nodpi/ht_b.png", dex) })
        refused(pack().apply { put("res/xml/ht_b.xml", "<script/>".toByteArray()) })
        refused(pack().apply { put("AndroidManifest.xml", "<manifest/>".toByteArray()) })
        refused(pack().apply { put("resources.arsc", png) })
    }

    @Test
    fun textMapIsLineByLineHometints() {
        PackGuard.checkAppfilter(appfilter)
        for (bad in listOf(
            // a name breaking out of its attribute, an extra element, an entity, a doctype, a raw ampersand, a control
            "    <item component=\"ComponentInfo{com.a/com.a.Main}\" drawable=\"a\" name=\"x\" /><evil/>\n",
            "    <evil/>\n",
            "    <item component=\"ComponentInfo{com.a/a}\" drawable=\"a\" name=\"&xxe;\" />\n",
            "<!DOCTYPE r [<!ENTITY x SYSTEM \"file:///\">]>\n",
            "    <item component=\"ComponentInfo{com.a/a}\" drawable=\"a\" name=\"a & b\" />\n",
            "    <item component=\"ComponentInfo{com.a/a}\" drawable=\"a\" name=\"a\u0007\" />\n",
            "    <item component=\"ComponentInfo{com.a/a}\" drawable=\"../a\" name=\"a\" />\n",
        )) {
            val text = String(appfilter).replace("</resources>\n", bad + "</resources>\n")
            assertThrows(bad, PackGuard.Refused::class.java) { PackGuard.checkAppfilter(text.toByteArray()) }
        }
        assertThrows(PackGuard.Refused::class.java) { PackGuard.checkAppfilter(byteArrayOf(0xC3.toByte(), 0x28)) }
    }

    /** The pack's fallback (back plates, mask, picture on top, scale) as the builder writes it, and nothing else like it. */
    @Test
    fun fallbackLinesAsWritten() {
        val lines = IconPackBuild.fallbackText(IconPackBuild.PackFallback(listOf("ht_fb_back_1", "ht_fb_back_2"), "ht_fb_mask", "ht_fb_upon", 0.75f))
        PackGuard.checkAppfilter(String(appfilter).replace("<resources>\n", "<resources>\n" + lines).toByteArray())
        // With the shape chosen for vivo first (its own mask, then the pack's).
        val vivo = IconPackBuild.fallbackText(IconPackBuild.PackFallback(
            listOf("ht_fb_back_1"), "ht_fb_mask", null, 0.75f, vivoBack = "ht_vivo_back", vivoMask = "ht_vivo_mask",
        ))
        assertTrue(vivo, vivo.contains("<iconback img1=\"ht_vivo_back\" img2=\"ht_fb_back_1\" />"))
        assertTrue(vivo, vivo.contains("<iconmask img1=\"ht_vivo_mask\" img2=\"ht_fb_mask\" />"))
        PackGuard.checkAppfilter(String(appfilter).replace("<resources>\n", "<resources>\n" + vivo).toByteArray())
        for (bad in listOf(
            "    <iconback img1=\"back\" />\n",
            "    <iconback img1=\"ht_a\" img33=\"ht_b\" />\n",
            "    <iconmask img1=\"ht_a\" img2=\"ht_b\" img3=\"ht_c\" />\n",
            "    <iconupon img1=\"ht_a\" img2=\"ht_b\" />\n",
            "    <iconupon img1=\"ht_a\" x=\"1\" />\n",
            "    <scale factor=\"1e-4\" />\n",
            "    <scale factor=\"0.123456789\" />\n",
            "    <iconback img1=\"ht_a\"/><evil/>\n",
        )) {
            val text = String(appfilter).replace("</resources>\n", bad + "</resources>\n")
            assertThrows(bad, PackGuard.Refused::class.java) { PackGuard.checkAppfilter(text.toByteArray()) }
        }
    }

    /** The icon map's copy in res/raw and the library of a pack of one library, as HomeTint writes them. */
    @Test
    fun rawMapAndLibraryAsset() {
        val asset = "{\"format\":${PackAsset.FORMAT},\"library\":{\"name\":\"L\"},\"files\":{},\"icons\":[]}".toByteArray()
        check(pack().apply { put("res/raw/ht_appfilter.xml", appfilter); put("assets/hometint-icons.json", asset) })
        refused(pack().apply { put("res/raw/ht_appfilter.xml", "<resources><evil/></resources>".toByteArray()) })
        refused(pack().apply { put("res/raw/other.xml", appfilter) })
        refused(pack().apply { put("assets/hometint-icons.json", "{\"format\":99}".toByteArray()) })
        refused(pack().apply { put("assets/hometint-icons.json", "[1]".toByteArray()) })
        refused(pack().apply { put("assets/hometint-icons.json", byteArrayOf(0xC3.toByte(), 0x28)) })
        refused(pack().apply { put("assets/hometint-icons.json", dex) })
    }

    /** Launchers' keywords and clocks as the builder writes them (IconPackBuild.clockText), and nothing else like them. */
    @Test
    fun keywordAndClockLinesAsWritten() {
        val clock = IconPackBuild.clockText(IconPackBuild.PackClock("ht_k_com_k", 1, 2, -1, 10, 10, 0))
        val keyword = "    <item component=\":BROWSER\" drawable=\"ht_sp_browser\" />\n"
        PackGuard.checkAppfilter(String(appfilter).replace("</resources>\n", keyword + clock + "</resources>\n").toByteArray())
        for (bad in listOf(
            "    <item component=\":browser\" drawable=\"ht_sp_browser\" />\n",
            "    <item component=\":BROWSER\" drawable=\"other\" />\n",
            "    <item component=\":BROWSER\" drawable=\"ht_sp_browser\" name=\"x\" />\n",
            clock.replace("hourLayerIndex=\"1\"", "hourLayerIndex=\"-2\""),
            clock.replace("defaultHour=\"10\"", "defaultHour=\"100\""),
            clock.replace("ht_k_com_k", "../k"),
            clock.replace(" />", " evil=\"1\" />"),
        )) {
            val text = String(appfilter).replace("</resources>\n", bad + "</resources>\n")
            assertThrows(bad, PackGuard.Refused::class.java) { PackGuard.checkAppfilter(text.toByteArray()) }
        }
    }

    private fun info(): PackageInfo = PackageInfo().apply {
        packageName = "moe.shiomi.hometint.iconpack.p01"
        applicationInfo = ApplicationInfo().apply { flags = ApplicationInfo.FLAG_HAS_CODE }
        activities = arrayOf(
            ActivityInfo().apply { name = IconPackExport.ACTIVITY },
            ActivityInfo().apply { name = "moe.shiomi.hometint.iconpack.p01.Launcher" },
        )
    }

    @Test
    fun manifestIsTheTemplatesPagesOnly() {
        PackGuard.checkInfo(info(), "moe.shiomi.hometint.iconpack.p01")
        val pkg = "moe.shiomi.hometint.iconpack.p01"
        // (Added to every app by Samsung's system on some One UI phones: not the pack's own.)
        PackGuard.checkInfo(info().apply { requestedPermissions = arrayOf("com.samsung.android.permission.GET_APP_LIST") }, pkg)
        val bad = listOf<PackageInfo.() -> Unit>(
            { packageName = "com.android.settings" },
            { requestedPermissions = arrayOf("android.permission.INTERNET") },
            { requestedPermissions = arrayOf("com.samsung.android.permission.GET_APP_LIST", "android.permission.INTERNET") },
            { services = arrayOf(ServiceInfo().apply { name = "x.S" }) },
            { activities = activities!! + ActivityInfo().apply { name = "com.evil.Phish" } },
            { applicationInfo!!.flags = applicationInfo!!.flags or ApplicationInfo.FLAG_DEBUGGABLE },
            { applicationInfo!!.flags = applicationInfo!!.flags or ApplicationInfo.FLAG_ALLOW_BACKUP },
            { applicationInfo!!.flags = applicationInfo!!.flags or ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC },
            { applicationInfo!!.className = "com.evil.App" },
            { @Suppress("DEPRECATION") run { sharedUserId = "android.uid.system" } },
        )
        for (b in bad) assertThrows(PackGuard.Refused::class.java) { PackGuard.checkInfo(info().apply(b), pkg) }
    }

    /** An installed pack is one APK: split APKs (code nobody checked) refuse it, whatever base.apk holds. */
    @Test
    fun installedPackWithSplitsIsRefused() {
        PackGuard.checkSplits(info())
        val splits = listOf<PackageInfo.() -> Unit>(
            { splitNames = arrayOf("config.arm64_v8a") },
            { applicationInfo!!.splitSourceDirs = arrayOf("/data/app/x/split_evil.apk") },
            { applicationInfo!!.splitNames = arrayOf("evil") },
        )
        for (s in splits) assertThrows(PackGuard.Refused::class.java) { PackGuard.checkSplits(info().apply(s)) }
    }

    /** The package as installed is checked as its file is; only where it is stored (adopted storage) may differ. */
    @Test
    fun installedPackageIsCheckedToo() {
        val pkg = "moe.shiomi.hometint.iconpack.p01"
        val adopted: PackageInfo.() -> Unit = { applicationInfo!!.flags = applicationInfo!!.flags or ApplicationInfo.FLAG_EXTERNAL_STORAGE }
        PackGuard.checkInfo(info().apply(adopted), pkg, installed = true)
        assertThrows(PackGuard.Refused::class.java) { PackGuard.checkInfo(info().apply(adopted), pkg) }
        assertThrows(PackGuard.Refused::class.java) {
            PackGuard.checkInfo(info().apply { receivers = arrayOf(ActivityInfo().apply { name = "x.R" }) }, pkg, installed = true)
        }
    }
}
