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
import org.junit.Assert.assertNull
import org.junit.Test

/** System apps across brands: what kind of app a target or a theme's name is, and themes read with them. */
class SystemAppsTest {
    private val dir: File = Files.createTempDirectory("sysapps").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A PNG header of 192 px, told apart from others by [mark]. */
    private fun png(mark: Int) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52,
        0, 0, 0, 192.toByte(), 0, 0, 0, 192.toByte(), 8, 6, 0, 0, 0, 0, 0, 0, mark.toByte())

    private fun zipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun theme(icons: List<Pair<String, ByteArray>>) = File.createTempFile("theme", ".hwt", dir).apply {
        writeBytes(zipBytes(listOf("description.xml" to "<HwTheme><title>T</title></HwTheme>".toByteArray(), "icons" to zipBytes(icons))))
    }

    /** The pictures of the library [f] made into ("<package>/icon.png"… -> its mark), and what toLibrary said. */
    private fun library(f: File, installed: (String) -> String?): Pair<HwtTheme.Converted, Map<String, Int>> {
        val out = File.createTempFile("lib", ".zip", dir)
        val c = ZipFile(f).use { z -> out.outputStream().use { HwtTheme.toLibrary(z, it, 64L shl 20, installed) } }
        val icons = ZipFile(out).use { z ->
            z.entries().asSequence().filter { it.name.endsWith(".png") }.associate { e -> e.name to z.getInputStream(e).use { it.readBytes() }.last().toInt() }
        }
        return c to icons
    }

    @Test
    fun targetsAreToldTheirKind() {
        assertEquals("contacts", SystemApps.roleOf("com.google.android.contacts")?.key)
        assertEquals("contacts", SystemApps.roleOf("com.android.contacts/com.android.contacts.activities.PeopleActivity")?.key)
        assertEquals("dialer", SystemApps.roleOf("com.android.contacts/com.android.contacts.activities.DialtactsActivity")?.key)
        assertEquals("dialer", SystemApps.roleOf("com.google.android.dialer/com.google.android.dialer.extensions.GoogleDialtactsActivity")?.key)
        assertEquals("clock", SystemApps.roleOf("com.google.android.deskclock")?.key)
        assertNull(SystemApps.roleOf("com.tencent.mm"))
        assertEquals("contacts", SystemApps.roleOfThemeName("com.hihonor.contacts")?.key)
        assertEquals("dialer", SystemApps.roleOfThemeName(SystemApps.DIALER_CLASS)?.key)
        // Theme names are apps of their kind too (all but the Phone class name).
        val contacts = SystemApps.ROLES.first { it.key == "contacts" }
        assertEquals(true, "com.hihonor.contacts" in contacts.apps)
        assertEquals(false, SystemApps.ROLES.any { SystemApps.DIALER_CLASS in it.apps })
    }

    @Test
    fun honorsOwnNamesAreKnown() {
        // Names Honor's own MagicOS 11 themes (Crown, Earth, Rebirth) give these apps' icons.
        for ((name, key) in listOf("com.hihonor.mms" to "messages", "com.honor.browser" to "browser", "com.hihonor.baidu.browser" to "browser",
            "com.hihonor.cloudmusic" to "music", "com.hihonor.android.fmradio" to "radio", "com.hihonor.health" to "health",
            "com.hihonor.wallet" to "wallet", "com.hihonor.findmydevice" to "finder", "com.hihonor.android.totemweatherapp" to "weather")) {
            assertEquals(name, key, SystemApps.roleOfThemeName(name)?.key)
        }
        // Names HarmonyOS 4.2's preset themes give.
        for ((name, key) in listOf("com.huawei.filemanager" to "files", "com.huawei.himovie" to "video", "com.huawei.gamebox" to "games",
            "com.huawei.android.findmyphone" to "finder", "com.huawei.ar.measure" to "measure", "com.vmall.client" to "mall",
            "com.huawei.hwread.dz" to "reader", "com.huawei.fans" to "club", "com.huawei.hiskytone" to "roaming")) {
            assertEquals(name, key, SystemApps.roleOfThemeName(name)?.key)
        }
        // Honor's for the same apps: its reader and roaming apps, and its fan club.
        for ((name, key) in listOf("com.hihonor.dz.reader" to "reader", "com.honor.club" to "club", "com.hihonor.redteamobile.roaming" to "roaming")) {
            assertEquals(name, key, SystemApps.roleOfThemeName(name)?.key)
        }
        assertEquals("messages", SystemApps.roleOf("com.google.android.apps.messaging")?.key)
        // No package is two kinds of app.
        val all = SystemApps.ROLES.flatMap { it.apps }
        assertEquals(all.size, all.toSet().size)
    }

    @Test
    fun brandCopiesAreOneIconWhereNoneOfThemIsInstalled() {
        val (c, icons) = library(theme(listOf(
            "com.android.contacts.png" to png(1),
            "com.huawei.contacts.png" to png(1),
            "com.hihonor.contacts.png" to png(1),
            "com.tencent.mm.png" to png(2),
        ))) { null }
        assertEquals(mapOf("com.android.contacts/icon.png" to 1, "com.tencent.mm/icon.png" to 2), icons)
        assertEquals(2, c.icons)
        assertEquals(0, c.skipped)
    }

    @Test
    fun aHuaweiSystemAppsIconGoesToThisPhonesAppOfThatKind() {
        val installed = setOf("com.google.android.contacts", "com.google.android.deskclock")
        val (_, icons) = library(theme(listOf(
            "com.android.contacts.png" to png(1),
            "com.huawei.contacts.png" to png(1),
            "com.huawei.deskclock.png" to png(3),
            // An icon of its own for this phone's app is kept for it.
            "com.google.android.deskclock.png" to png(4),
        ))) { if (it in installed) it else null }
        assertEquals(mapOf("com.google.android.contacts/icon.png" to 1, "com.google.android.deskclock/icon.png" to 4,
            "com.huawei.deskclock/icon.png" to 3), icons)
    }

    @Test
    fun copiesAThemeWriterMadeAreReadAsTheIconTheyCopy() {
        val people = "com.android.contacts.activities.PeopleActivity"
        val installed = mapOf(people to "com.google.android.contacts/$people", "com.google.android.contacts" to "com.google.android.contacts")
        val (c, icons) = library(theme(listOf(
            "$people.png" to png(1),
            "com.google.android.contacts.png" to png(1),
            "com.android.contacts.png" to png(1),
            "com.huawei.contacts.png" to png(1),
            "com.hihonor.contacts.png" to png(1),
        )), installed::get)
        // (The package's own copy stays: an app may have more entry points than the theme names.)
        assertEquals(mapOf("com.google.android.contacts/${people}_icon.png" to 1, "com.google.android.contacts/icon.png" to 1), icons)
        assertEquals(2, c.icons)
        assertEquals(0, c.skipped)
    }

    @Test
    fun anIconForAnotherPhonesAppOfAKindGoesToThisPhonesOne() {
        // Written on a OnePlus (its clock, with copies under Huawei's and Honor's names), read on a Pixel.
        val installed = setOf("com.google.android.deskclock")
        val (c, icons) = library(theme(listOf(
            "com.coloros.alarmclock.png" to png(1),
            "com.android.deskclock.png" to png(1),
            "com.huawei.deskclock.png" to png(1),
            "com.hihonor.deskclock.png" to png(1),
        ))) { if (it in installed) it else null }
        assertEquals(mapOf("com.google.android.deskclock/icon.png" to 1), icons)
        assertEquals(1, c.icons)
        assertEquals(0, c.skipped)
    }

    @Test
    fun thePhoneMakersAppComesBeforeGooglesOfThatKind() {
        val installed = setOf("com.google.android.deskclock", "com.coloros.alarmclock")
        val (_, icons) = library(theme(listOf("com.huawei.deskclock.png" to png(1)))) { if (it in installed) it else null }
        assertEquals(mapOf("com.coloros.alarmclock/icon.png" to 1), icons)
    }

    @Test
    fun anIconForAnEntryPointKeepsTheAppsKindFromAnotherIcon() {
        val people = "com.android.contacts.activities.PeopleActivity"
        val installed = mapOf(people to "com.google.android.contacts/$people", "com.google.android.contacts" to "com.google.android.contacts")
        val (_, icons) = library(theme(listOf("$people.png" to png(1), "com.huawei.contacts.png" to png(2))), installed::get)
        assertEquals(mapOf("com.google.android.contacts/${people}_icon.png" to 1, "com.huawei.contacts/icon.png" to 2), icons)
    }

    @Test
    fun aPackagesOwnIconIsNotACopyOfAnotherPicture() {
        val people = "com.android.contacts.activities.PeopleActivity"
        val installed = mapOf(people to "com.google.android.contacts/$people", "com.google.android.contacts" to "com.google.android.contacts")
        val (_, icons) = library(theme(listOf("$people.png" to png(1), "com.google.android.contacts.png" to png(2))), installed::get)
        assertEquals(mapOf("com.google.android.contacts/${people}_icon.png" to 1, "com.google.android.contacts/icon.png" to 2), icons)
    }

    @Test
    fun dynamicIconsGoToOneAppOfTheirKind() {
        val installed = setOf("com.google.android.deskclock")
        val t = HwtTheme.dynamicTargets(listOf("com.huawei.deskclock", "com.android.deskclock", "com.example.x"), { if (it in installed) it else null })
        assertEquals("com.google.android.deskclock", t["com.huawei.deskclock"])
        assertNull(t["com.android.deskclock"])
        assertEquals("com.example.x", t["com.example.x"])
        // Not when the theme has an icon of its own for this phone's app of that kind (as for icons).
        val own = HwtTheme.dynamicTargets(listOf("com.huawei.deskclock"), { if (it in installed) it else null }, setOf("com.google.android.deskclock"))
        assertEquals("com.huawei.deskclock", own["com.huawei.deskclock"])
        // This phone's app's own beside it: that one only.
        val both = HwtTheme.dynamicTargets(listOf("com.huawei.deskclock", "com.google.android.deskclock"), { if (it in installed) it else null })
        assertNull(both["com.huawei.deskclock"])
        assertEquals("com.google.android.deskclock", both["com.google.android.deskclock"])
        // Nothing of that kind here: the first kept as it is.
        val none = HwtTheme.dynamicTargets(listOf("com.huawei.deskclock", "com.hihonor.deskclock"), { null })
        assertEquals("com.huawei.deskclock", none["com.huawei.deskclock"])
        assertNull(none["com.hihonor.deskclock"])
    }
}
