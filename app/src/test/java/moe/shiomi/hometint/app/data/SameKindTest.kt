// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A library's icon for a kind of system app under another phone's package, for this phone's app of that kind (Config.sameKind). */
class SameKindTest {
    private val ctx = TestContext()
    private val a = "i" + "a".repeat(40)
    private val b = "i" + "b".repeat(40)
    private val ca = "c" + "a".repeat(40)

    @Before
    fun setUp() {
        Store.init(ctx)
        Store.replaceAll(Config())
        File(ctx.filesDir, "config.json").delete()
    }

    @After
    fun tearDown() {
        Store.phoneEntries = null
        ctx.delete()
    }

    private fun config(sameKind: Boolean = true) = Config(
        libraries = listOf(LibraryRef("L1", "One", true, 2, 0, color = 1), LibraryRef("L2", "Two", true, 1, 0)),
        sameKind = sameKind,
    )

    private fun libraries() {
        // L1: Google's Contacts (Monet + colour) and Google's Clock; L2: this phone's Clock.
        Store.writeLibrary("L1", listOf(
            LibIcon("contacts", a, "com.google.android.contacts"),
            LibIcon("contacts", ca, "com.google.android.contacts", color = true),
            LibIcon("clock", a, "com.google.android.deskclock"),
        ))
        Store.writeLibrary("L2", listOf(LibIcon("clock", b, "com.coloros.alarmclock")))
    }

    @Test
    fun aKindsIconGoesToThisPhonesAppOfThatKindNoLibraryHasOneFor() {
        libraries()
        val installed = setOf("com.samsung.android.app.contacts", "com.android.contacts", "com.coloros.alarmclock", "com.example")
        val c = config()
        val mono = Store.libraryOwners(c, installed)
        assertEquals("L1" to a, mono["com.samsung.android.app.contacts"])
        // An app's own icon in any library comes before another one's of its kind, whichever library is first.
        assertEquals("L2" to b, mono["com.coloros.alarmclock"])
        // Android's Contacts package is Phone too on many phones: no stand-in.
        assertNull(mono["com.android.contacts"])
        assertNull(mono["com.example"])
        assertEquals("$ca:${c.libraries[0].shape.id}", Store.colorMap(c, installed)["com.samsung.android.app.contacts"])
        assertEquals(listOf("L1", "L2"), Store.creditedLibraries(c, installed).map { it.id })
    }

    @Test
    fun theSwitchOffGivesOnlyAppsTheirOwnIcons() {
        libraries()
        val installed = setOf("com.samsung.android.app.contacts", "com.coloros.alarmclock")
        val c = config(sameKind = false)
        assertFalse("com.samsung.android.app.contacts" in Store.libraryOwners(c, installed))
        assertFalse("com.samsung.android.app.contacts" in Store.colorMap(c, installed))
        assertTrue(Store.standIns(c, installed, false, emptySet()).isEmpty())
    }

    @Test
    fun phoneInTheContactsPackageShowsPhoneNotContacts() {
        val contacts = "com.android.contacts"
        val phone = "$contacts/$contacts.activities.TwelveKeyDialer"
        val cb = "c" + "b".repeat(40)
        val cd = "c" + "d".repeat(40)
        Store.phoneEntries = listOf(phone)
        val c = config()
        val shape = c.libraries[0].shape.id
        fun library(vararg icons: LibIcon) = Store.writeLibrary("L1", listOf(LibIcon("contacts", a, contacts), LibIcon("contacts", ca, contacts, color = true)) + icons)
        // No Phone in the library: the package's icon is left to both.
        library()
        assertFalse(phone in Store.colorMap(c, null))
        // Another phone's Phone, an entry point there too.
        val other = LibIcon("dialer", cb, "$contacts/$contacts.activities.DialtactsActivity", color = true)
        library(other)
        assertEquals("$cb:$shape", Store.colorMap(c, setOf(contacts))[phone])
        assertEquals("$ca:$shape", Store.colorMap(c, setOf(contacts))[contacts])
        assertFalse(phone in Store.colorMap(c, setOf("com.example")))
        assertFalse(phone in Store.colorMap(c.copy(sameKind = false), null))
        // A Phone app's comes before it, for Monet icons too.
        library(other, LibIcon("phone", cd, "com.android.dialer", color = true), LibIcon("phone", b, "com.android.dialer"))
        assertEquals("$cd:$shape", Store.colorMap(c, null)[phone])
        assertEquals("L1" to b, Store.libraryOwners(c, null)[phone])
        assertEquals("L1", IconPackBuild.colorOwners(c)[phone])
        // The library's own icon for this phone's Phone, and one chosen for the whole package, stay.
        library(other, LibIcon("phone", cd, phone, color = true))
        assertEquals("$cd:$shape", Store.colorMap(c, null)[phone])
        val chosen = c.copy(colorRules = mapOf(contacts to ColorRule(cb, ColorShape.SYSTEM)))
        library(LibIcon("phone", cd, "com.android.dialer", color = true))
        assertFalse(phone in Store.colorMap(chosen, null))
        assertFalse(phone in IconPackBuild.colorOwners(chosen))
    }

    @Test
    fun theSwitchIsSavedOnlyWhenOff() {
        assertFalse(Config().toJson().has("same_kind"))
        assertEquals(false, Config(sameKind = false).toJson().getBoolean("same_kind"))
        assertTrue(Config.fromJson(Config().toJson()).sameKind)
        assertFalse(Config.fromJson(Config(sameKind = false).toJson()).sameKind)
    }
}
