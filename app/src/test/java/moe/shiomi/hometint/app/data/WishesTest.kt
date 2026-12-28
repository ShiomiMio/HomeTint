// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.util.Locale
import moe.shiomi.hometint.format.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wishing well: what a server says is checked and cleaned, and what is typed is matched with the apps here. */
class WishesTest {
    private val source = "https://icons.example.org/"

    @Test
    fun aServerWithoutWishesSaysNothingOfThem() {
        fun entry(id: String, wishes: Any?) = mapOf("id" to id, "name" to "L", "sha256" to "f".repeat(64), "size" to 1000, "url" to source + "files/${"f".repeat(64)}.zip") +
            if (wishes == null) emptyMap() else mapOf("wishes" to wishes)
        val c = Community.parse(source, Json.write(mapOf("format" to 1, "name" to "T", "libraries" to listOf(entry("a", null), entry("b", true), entry("c", false), entry("d", "yes")))).toByteArray())
        assertEquals(listOf(null, true, false, null), c.entries.map { it.wishes })
        assertNull(Wishes.news(null))
        assertEquals(0, Wishes.news(mapOf("granted" to -3))!!.granted)
    }

    @Test
    fun wishes() {
        val good = mapOf("id" to "w1", "library" to "lib1", "libraryName" to "Lib", "translations" to mapOf("ja" to mapOf("name" to "ライブラリ")), "listed" to true,
            "name" to "Tele\u202egram", "package" to "org.telegram.messenger", "at" to 5, "status" to "granted", "version" to "1.1", "new" to true)
        val w = Wishes.wish(good)!!
        assertEquals("Telegram", w.name)
        assertEquals("org.telegram.messenger", w.app)
        assertEquals(Wishes.Status.GRANTED, w.status)
        assertEquals("ライブラリ", w.libraryTitle(Locale.JAPAN))
        assertEquals("Lib", w.libraryTitle(Locale.GERMANY))
        assertFalse(w.status.open)
        // A state of a later server: still waiting, as far as this version can tell.
        assertEquals(Wishes.Status.WAITING, Wishes.wish(good + ("status" to "sparkling"))!!.status)
        assertEquals("", Wishes.wish(good + ("package" to "rm -rf /"))!!.app)
        for (bad in listOf("id" to "../x", "id" to "", "library" to "a/b", "name" to " \u200b")) assertNull(bad.toString(), Wishes.wish(good + bad))
    }

    @Test
    fun theCheckBeforeAWish() {
        val sha = "a".repeat(64)
        val c = Wishes.check(source, mapOf(
            "has" to mapOf("package" to "com.foo", "exact" to true, "icons" to listOf(
                mapOf("url" to source + "files/$sha/icon/0", "kind" to "mono"), mapOf("url" to "http://evil.example/x", "kind" to "color"))),
            "mine" to null, "declined" to true, "others" to listOf(mapOf("id" to "ok", "name" to "Other"), mapOf("id" to "no/pe", "name" to "x"), mapOf("id" to "b", "name" to "")),
        ))
        assertEquals("com.foo", c.has)
        assertTrue(c.exact && c.declined)
        assertEquals(listOf(Wishes.Icon(source + "files/$sha/icon/0", true)), c.icons)
        assertEquals(listOf("ok" to "Other"), c.others)
        val none = Wishes.check(source, emptyMap())
        assertNull(none.has)
        assertNull(none.mine)
        assertFalse(none.declined)
    }

    @Test
    fun aLibrarysPool() {
        fun row(id: String, vararg more: Pair<String, Any?>) = mapOf("app" to id, "name" to "Foo", "package" to "com.foo", "status" to "waiting", "count" to 3) + more
        val p = Wishes.pool(source, mapOf("library" to "lib1", "libraryName" to "Lib", "on" to true, "open" to 4, "undo" to "u_1", "changed" to 2, "wishes" to listOf(
            row("r1", "maybe" to mapOf("version" to "2.0", "package" to "com.foo", "exact" to true)), row("r1"), row("r 2"), row("r3", "count" to -1))))!!
        assertEquals(listOf("r1", "r3"), p.rows.map { it.id })
        assertEquals(Wishes.Maybe("2.0", "com.foo", true), p.rows[0].maybe)
        assertEquals(0, p.rows[1].count)
        assertEquals("u_1", p.undo)
        assertNull(Wishes.pool(source, mapOf("library" to "../x")))
        // Named in the user's language where it can be, as in the catalog.
        val named = mapOf("library" to "lib1", "libraryName" to "Lib", "translations" to mapOf("zh-CN" to mapOf("name" to "图标库")))
        assertEquals(listOf("Lib", "图标库"), listOf(Locale.FRENCH, Locale.SIMPLIFIED_CHINESE).map { Wishes.pool(source, named)!!.title(it) })
        assertEquals(listOf("Lib", "图标库"), listOf(Locale.FRENCH, Locale.SIMPLIFIED_CHINESE).map { Feedbacks.inbox(source, named)!!.title(it) })
    }

    @Test
    fun appsHereAreSuggested() {
        val apps = listOf(Wishes.App("微信", "com.tencent.mm"), Wishes.App("Telegram X", "org.thunderdog.challegram"), Wishes.App("Telegram", "org.telegram.messenger"),
            Wishes.App("My Telegram", "com.my"), Wishes.App("Camera", "com.a.camera"), Wishes.App("Camera", "com.b.camera"))
        fun names(q: String) = Wishes.suggest(q, apps).map { it.label }
        assertEquals(listOf("Telegram", "Telegram X", "My Telegram"), names("telegram"))
        assertEquals(listOf("微信"), names("微"))
        assertEquals(listOf("微信"), names("tencent"))
        assertTrue(names(" ?!").isEmpty())
        // Typed in full, it is that app; not when two are called so.
        assertEquals("org.telegram.messenger", Wishes.packageOf(" TELEGRAM ", apps))
        assertEquals("", Wishes.packageOf("camera", apps))
        assertEquals("", Wishes.packageOf("Tele", apps))
    }
}
