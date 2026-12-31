// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import androidx.core.content.edit
import java.io.File
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.app.data.IconPackExport.Style
import moe.shiomi.hometint.app.data.PackSupport.Entry
import moe.shiomi.hometint.app.data.PackSupport.Kind
import moe.shiomi.hometint.format.Contacts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What was typed in the forms for icon packs and libraries: kept when they are left, there again, gone once it is of no use. */
class DraftsTest {
    private val ctx = TestContext()
    private val prefs get() = ctx.getSharedPreferences("form_drafts", Context.MODE_PRIVATE)
    private val pkg = IconPackExport.PACKAGE_PREFIX + "p0000000a"
    private val key = Drafts.packKey(pkg)
    private val new = Drafts.packKey(null)
    private val start = Record(pkg, "Icons", 0, Style.MONET, false, 0, "", 0, author = "Mio")

    @Before
    fun setUp() {
        Store.init(ctx)
    }

    @After
    fun tearDown() {
        ctx.delete()
    }

    /** [now] kept as the draft of form [key] for [start], as when it is left. */
    private fun leave(key: String, start: Record, now: Record, state: String = "") = Drafts.keep(ctx, key, state, Drafts.changed(start, now))

    private fun leave(key: String, start: List<String>, now: List<String>, state: String = "") = Drafts.keep(ctx, key, state, Drafts.changed(start, now))

    /** The pack's record saved as [r], as when it was installed. */
    private fun install(r: Record) {
        IconPackExport.savePending(ctx, r)
        assertTrue(IconPackExport.commitPending(ctx, r.pkg))
    }

    private fun record() = IconPackExport.records(ctx).single()

    /** A payment code's picture, two days old. */
    private fun code(id: String): File = PackSupport.codeFile(ctx, id).apply {
        parentFile!!.mkdirs()
        writeBytes(byteArrayOf(1))
        assertTrue(setLastModified(System.currentTimeMillis() - 48 * 3600_000L))
    }

    // ---- icon packs --------------------------------------------------------------------------------------------------

    @Test
    fun aFormLeftAsItWasOpenedHasNone() {
        assertNull(Drafts.changed(start, start.copy()))
        leave(new, start, start.copy())
        assertNull(Drafts.pack(ctx, new, start, ""))
        // Put back as it was by hand: the draft from before goes.
        leave(new, start, start.copy(description = "x"))
        leave(new, start, start.copy())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun everythingInAPacksFormComesBack() {
        code("q" + "a".repeat(40))
        val typed = start.copy(
            pkg = "moe.example.icons", name = "Mine", style = Style.COLOR, hidden = true, auto = false, author = "Someone", description = "Two\nlines",
            homepage = "https://example.org/a", page = false, preview = false, about = false, guide = false,
            translations = mapOf("zh-CN" to IconPackExport.Text("图标", ""), "ja" to IconPackExport.Text("アイコン", "説明")),
            request = "a@example.org",
            support = listOf(Entry(Kind.PAGE, "Ko-fi", "https://ko-fi.com/x"), Entry(Kind.CODE, "Alipay", "q" + "a".repeat(40))),
            versionName = "1.2", contacts = listOf(Contacts.Entry(Contacts.Kind.TELEGRAM, "", "someone")),
            shape = PackShape.CIRCLE, cut = true, size = 0.8f,
        )
        leave(new, start, typed)
        assertEquals(typed, Drafts.pack(ctx, new, start, ""))
        // (Read as often as the form is opened, until something is made of it.)
        assertEquals(typed, Drafts.pack(ctx, new, start, ""))
    }

    @Test
    fun onlyWhatWasTypedIsKept() {
        leave(new, start, start.copy(description = "About them"))
        // The next new pack starts with another package, name and author: those it has.
        val next = start.copy(pkg = IconPackExport.PACKAGE_PREFIX + "p0000000b", name = "Icons 2", author = "Mio 2")
        assertEquals(next.copy(description = "About them"), Drafts.pack(ctx, new, next, ""))
        // It starts with what was typed by now: nothing to bring back.
        assertNull(Drafts.pack(ctx, new, next.copy(description = "About them"), ""))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun whatWasTakenOutStaysOut() {
        val full = start.copy(homepage = "https://example.org", request = "a@example.org", versionName = "2", size = 0.8f, cut = true,
            translations = mapOf("ja" to IconPackExport.Text("アイコン", "")), support = listOf(Entry(Kind.ADDRESS, "USDT", "T1")),
            contacts = listOf(Contacts.Entry(Contacts.Kind.QQ, "", "12345")))
        val bare = start.copy(name = "")
        leave(key, full, bare)
        assertEquals(bare, Drafts.pack(ctx, key, full, ""))
    }

    @Test
    fun aPacksDraftIsCheckedAsARecordIs() {
        val typed = JSONObject().put("name", "\u202EIcons\u0000 2").put("home", "http://example.org").put("req", "a@b.c\r\nBcc: z@z.z")
            .put("vn", "../1").put("size", 99).put("style", "none").put("desc", "x".repeat(LibraryRef.DESCRIPTION_MAX + 5))
            .put("tr", JSONObject().put("ja", JSONObject().put("name", "\u202Eア")).put("xx", JSONObject().put("name", "x")))
            .put("sup", JSONArray().put(JSONObject().put("k", "page").put("l", "Bad").put("v", "javascript:alert(1)"))
                .put(JSONObject().put("k", "code").put("l", "Gone").put("v", "q" + "b".repeat(40)))
                .put(JSONObject().put("k", "address").put("l", "USDT").put("v", "T1")))
            .put("con", JSONArray().put(JSONObject().put("k", "telegram").put("v", "a b")))
        Drafts.keep(ctx, new, "", typed.toString())
        val r = Drafts.pack(ctx, new, start, "")!!
        assertEquals("Icons 2", r.name)
        assertEquals(listOf(null, null, null), listOf(r.homepage, r.request, r.versionName))
        assertEquals(moe.shiomi.hometint.core.Rules.clampScale(99f), r.size)
        assertEquals(Style.MONET, r.style)
        assertEquals(LibraryRef.DESCRIPTION_MAX, r.description.length)
        assertEquals(mapOf("ja" to IconPackExport.Text("ア", "")), r.translations)
        assertEquals(listOf(Entry(Kind.ADDRESS, "USDT", "T1")), r.support)
        assertTrue(r.contacts.isEmpty())
        // A package that can't be a pack's, or nothing that passes: none, and it goes.
        for (bad in listOf(JSONObject().put("pkg", "com.android.settings"), JSONObject().put("home", "x"))) {
            Drafts.keep(ctx, new, "", bad.toString())
            assertNull(Drafts.pack(ctx, new, start, ""))
            assertTrue(prefs.all.isEmpty())
        }
    }

    @Test
    fun aDamagedDraftIsNone() {
        for (bad in listOf("", "{", "[]", "{\"of\":\"\"}", "{\"of\":\"\",\"typed\":\"{\"}")) {
            prefs.edit { putString(new, bad) }
            assertTrue(Drafts.codes(ctx).isEmpty())
            assertNull(Drafts.pack(ctx, new, start, ""))
            assertTrue(prefs.all.isEmpty())
        }
    }

    @Test
    fun aRecordChangedSinceTakesItsDraftAlong() {
        install(start.copy(versionCode = 1, icons = 5, stamp = "a", at = 1))
        val before = record()
        leave(key, before, before.copy(description = "Typed"), Drafts.stateOf(before))
        // The pack followed HomeTint's icons by itself: a new version, saying the same.
        install(before.copy(versionCode = 2, icons = 6, stamp = "b", at = 2, missing = 1))
        assertEquals("Typed", Drafts.pack(ctx, key, record(), Drafts.stateOf(record()))?.description)
        // Made with other words meanwhile: those are what the form shows.
        install(record().copy(versionCode = 3, author = "Another"))
        assertTrue(prefs.all.isEmpty())
        assertNull(Drafts.pack(ctx, key, record(), Drafts.stateOf(record())))
        // (A form opened before that and left after it.)
        leave(key, before, before.copy(description = "Typed"), Drafts.stateOf(before))
        assertNull(Drafts.pack(ctx, key, record(), Drafts.stateOf(record())))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun aPacksDraftGoesOnceItIsMadeOrForgotten() {
        install(start.copy(versionCode = 1))
        val r = record()
        val typed = r.copy(description = "Typed", versionCode = 2)
        leave(key, r, typed, Drafts.stateOf(r))
        leave(new, start, start.copy(name = "Another"))
        // Being installed, and given up: what was typed is still there.
        IconPackExport.savePending(ctx, typed)
        assertTrue(IconPackExport.dropPending(ctx, pkg))
        assertEquals("Typed", Drafts.pack(ctx, key, record(), Drafts.stateOf(record()))?.description)
        install(typed)
        assertEquals(setOf(new), prefs.all.keys)

        leave(key, record(), record().copy(description = "More"), Drafts.stateOf(record()))
        assertTrue(IconPackExport.forget(ctx, pkg))
        assertEquals(setOf(new), prefs.all.keys)
    }

    @Test
    fun aNewPacksDraftIsThereUntilItsRecordHasWhatWasTyped() {
        val typed = start.copy(description = "Typed")
        fun make() = Drafts.making(ctx, new, "", Drafts.changed(start, typed))
        leave(new, start, typed)
        val givenUp = make()
        // (Another new pack begun meanwhile starts empty.)
        assertNull(Drafts.pack(ctx, new, start, ""))
        givenUp(false)
        assertEquals(typed, Drafts.pack(ctx, new, start, ""))
        make()(true)
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun aDraftsPaymentCodeIsKept() {
        val ids = listOf("q" + "a".repeat(40), "q" + "b".repeat(40), "q" + "c".repeat(40))
        val files = ids.map(::code)
        install(start.copy(versionCode = 1))
        assertTrue(files.none { it.exists() })
        ids.forEach(::code)
        val r = record()
        leave(key, r, r.copy(support = listOf(Entry(Kind.CODE, "Alipay", ids[0]))), Drafts.stateOf(r))
        leave(new, start, start.copy(support = listOf(Entry(Kind.CODE, "WeChat Pay", ids[1]))))
        assertTrue(IconPackExport.noteSaved(ctx, pkg, 4))
        assertEquals(listOf(true, true, false), files.map { it.exists() })
        assertEquals(ids[0], Drafts.pack(ctx, key, record(), Drafts.stateOf(record()))?.support?.single()?.value)
        // With the drafts gone nothing needs them.
        Drafts.keep(ctx, new, "", null)
        assertTrue(IconPackExport.forget(ctx, pkg))
        assertTrue(files.none { it.exists() })
    }

    @Test
    fun theLastFormsLeftAreKept() {
        repeat(30) { i ->
            val p = IconPackExport.PACKAGE_PREFIX + "p%08x".format(i)
            leave(Drafts.packKey(p), start, start.copy(name = "Icons $i"))
        }
        assertEquals(20, prefs.all.size)
        assertTrue(Drafts.packKey(IconPackExport.PACKAGE_PREFIX + "p%08x".format(29)) in prefs.all)
    }

    // ---- libraries ---------------------------------------------------------------------------------------------------

    private val info = listOf("My icons", "Mio", "", "1.0", "CC-BY-4.0", "", "keep")
    private val lib = LibraryRef("l1", "Library", enabled = false, count = 1, matched = 1, author = "Mio", version = "1.0")

    @Test
    fun aLibrarysInfoComesBack() {
        val library = Drafts.libraryKey(null)
        leave(library, info, info)
        assertTrue(prefs.all.isEmpty())
        val typed = listOf("Mine", "Someone", "Two\nlines", "2.0-beta", "MIT", "https://example.org", "system")
        leave(library, info, typed)
        assertEquals(typed, Drafts.library(ctx, library, info, ""))
        // Only what was typed: the rest is what the form starts with now.
        leave(library, info, info.toMutableList().also { it[2] = "About them" })
        val next = listOf("Icons", "Mio 2", "", "1.0", "MIT", "", "keep")
        assertEquals(next.toMutableList().also { it[2] = "About them" }, Drafts.library(ctx, library, next, ""))
        // (Not a pack's: PackSupport.prune and the packs' records have nothing to do with it.)
        Drafts.prune(ctx, emptyList())
        assertEquals(setOf(library), prefs.all.keys)
    }

    @Test
    fun aLibrarysDraftIsCheckedAsARecordIs() {
        val library = Drafts.libraryKey(null)
        Drafts.keep(ctx, library, "", JSONObject().put("name", "x".repeat(LibraryRef.NAME_MAX + 5)).put("author", "\u202Ea\nb").put("home", "javascript:x")
            .put("shape", "round").put("version", "1\u0000.1").toString())
        assertEquals(listOf("x".repeat(LibraryRef.NAME_MAX), "a b", "", "1.1", "CC-BY-4.0", "", "keep"), Drafts.library(ctx, library, info, ""))
    }

    @Test
    fun aLibraryChangedSinceTakesItsDraftAlong() {
        val library = Drafts.libraryKey(lib.id)
        leave(library, info, info.toMutableList().also { it[0] = "Typed" }, Drafts.stateOf(lib))
        // (Its icons and its place are nothing the form's info shows.)
        assertEquals("Typed", Drafts.library(ctx, library, info, Drafts.stateOf(lib.copy(enabled = true, count = 9)))?.first())
        for (changed in listOf(lib.copy(name = "Renamed"), lib.copy(version = "1.1"), lib.copy(shape = ColorShape.SYSTEM))) {
            assertNotEquals(Drafts.stateOf(lib), Drafts.stateOf(changed))
        }
        assertNull(Drafts.library(ctx, library, info, Drafts.stateOf(lib.copy(version = "1.1"))))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun aLibrarysDraftGoesOnceItIsMade() {
        val library = Drafts.libraryKey(null)
        fun type(name: String) = Drafts.changed(info, info.toMutableList().also { it[0] = name })
        // It couldn't be made: there again.
        Drafts.making(ctx, library, "", type("Mine"))(false)
        assertEquals("Mine", Drafts.library(ctx, library, info, "")?.first())
        Drafts.making(ctx, library, "", type("Mine"))(true)
        assertTrue(prefs.all.isEmpty())
        // Another one typed while it was made stays, and so does one the form that made it had nothing to do with.
        val first = Drafts.making(ctx, library, "", type("Mine"))
        Drafts.keep(ctx, library, "", type("The next"))
        first(true)
        Drafts.making(ctx, library, "", null)(true)
        assertEquals("The next", Drafts.library(ctx, library, info, "")?.first())
    }

    @Test
    fun aDraftGoesAlsoWhenTheFormNowStartsWithPartOfIt() {
        val library = Drafts.libraryKey(null)
        val typed = info.toMutableList().also { it[0] = "Mine"; it[1] = "Someone" }
        leave(library, info, typed)
        // (An icon pack made by the same author since: the form starts with that name now.)
        val next = info.toMutableList().also { it[1] = "Someone" }
        assertEquals(typed, Drafts.library(ctx, library, next, ""))
        Drafts.making(ctx, library, "", Drafts.changed(next, typed))(true)
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun aLibrarysDraftGoesWithItAndComesBackWithItsUndo() {
        val library = Drafts.libraryKey(lib.id)
        Store.replaceAll(Config(libraries = listOf(lib)))
        leave(library, info, info.toMutableList().also { it[0] = "Typed" }, Drafts.stateOf(lib))
        val removed = Store.deleteLibrary(lib.id)!!
        assertTrue(prefs.all.isEmpty())
        Store.restoreLibrary(removed)
        assertEquals("Typed", Drafts.library(ctx, library, info, Drafts.stateOf(lib))?.first())
        // (Without one, nothing comes back.)
        Drafts.drop(ctx, library)
        Store.restoreLibrary(Store.deleteLibrary(lib.id)!!)
        assertFalse(library in prefs.all)
    }

    // ---- where they are not ------------------------------------------------------------------------------------------

    @Test
    fun noBackupHoldsThem() {
        leave(new, start, start.copy(description = "Typed text"))
        val out = java.io.ByteArrayOutputStream()
        Backup.export(out)
        java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { z ->
            generateSequence { z.nextEntry }.forEach { e -> assertFalse(e.name, "Typed text" in String(z.readBytes(), Charsets.UTF_8)) }
        }
    }
}
