// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Wishes over real HTTP: who may make, see and answer them, what a new version grants, the limits, old data. */
class WishesTest {
    private lateinit var dir: File
    private lateinit var store: Store
    private lateinit var server: Server
    private lateinit var base: String
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
    private lateinit var author: String
    private lateinit var alice: String
    private lateinit var bob: String

    @Before
    fun start() {
        dir = Files.createTempDirectory("hometint-wishes").toFile()
        val port = ServerSocket(0).use { it.localPort }
        base = "http://127.0.0.1:$port/"
        store = Store(dir)
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = base, mockGithub = true, admins = setOf("admin"), uploadsPerDay = 50), store)
        server.start()
        author = signIn("author", AUTHOR)
        alice = signIn("alice", ALICE)
        bob = signIn("bob", BOB)
    }

    @After
    fun stop() {
        server.stop()
        dir.deleteRecursively()
    }

    private fun signIn(login: String, id: Long) = store.newSession(login, id, 30).first

    private fun send(method: String, path: String, session: String?, body: Any? = null): HttpResponse<ByteArray> {
        val bytes = when (body) {
            null -> null
            is ByteArray -> body
            else -> Json.write(body).toByteArray()
        }
        val b = HttpRequest.newBuilder(URI(base + "api/v1/" + path))
            .method(method, if (bytes == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(bytes))
        if (session != null) b.header("Authorization", "Bearer $session")
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    private fun json(r: HttpResponse<ByteArray>): Map<String, Any?> = Json.obj(r.body()) ?: emptyMap()

    private fun ok(method: String, path: String, session: String?, body: Any? = null, status: Int = 200): Map<String, Any?> {
        val r = send(method, path, session, body)
        assertEquals(String(r.body()), status, r.statusCode())
        return json(r)
    }

    private fun refused(code: String, status: Int, method: String, path: String, session: String?, body: Any? = null) {
        val r = send(method, path, session, body)
        assertEquals(code, json(r).str("error"))
        assertEquals(status, r.statusCode())
    }

    /** A library with a colour icon for each of [apps] (package to colour), as a zip. */
    private fun zip(name: String, version: String, apps: Map<String, Int>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("hometint-library.json"))
            z.write(Json.write(mapOf("format" to 1, "name" to name, "author" to "x", "license" to "CC0-1.0", "version" to version)).toByteArray())
            for ((app, color) in apps) {
                z.putNextEntry(ZipEntry("$app/icon.png"))
                val image = BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB)
                for (x in 0 until 48) for (y in 0 until 48) image.setRGB(x, y, 0xff000000.toInt() or color)
                ImageIO.write(image, "png", z)
            }
        }
        return out.toByteArray()
    }

    private fun publish(version: String, vararg apps: Pair<String, Int>, replace: String? = null, session: String = author, name: String = "Lib"): Map<String, Any?> =
        ok("POST", "libraries" + if (replace == null) "" else "?replace=$replace", session, zip(name, version, apps.toMap()), 201)

    private fun library(vararg apps: Pair<String, Int> = arrayOf("com.some.app" to 1)): String = publish("1.0", *apps).obj("library")!!.str("id")

    private fun wish(id: String, session: String, name: String, app: String? = null) =
        ok("POST", "libraries/$id/wishes", session, mapOf("name" to name) + if (app == null) emptyMap() else mapOf("package" to app), 201).obj("wish")!!

    private fun mine(session: String) = ok("GET", "me/wishes", session).list("wishes").map { it.asObject()!! }

    private fun pool(id: String) = ok("GET", "libraries/$id/wishes", author)

    private fun rows(pool: Map<String, Any?>) = pool.list("wishes").map { it.asObject()!! }

    private fun answer(id: String, vararg changes: Pair<String, String>) =
        ok("POST", "libraries/$id/wishes/answer", author, mapOf("changes" to changes.map { (app, action) -> mapOf("app" to app, "action" to action) }))

    @Test
    fun aWishIsItsWishersAloneAndTheAuthorSeesCounts() {
        val id = library()
        wish(id, alice, "  Tele\u200bgram \n", "org.telegram.messenger")
        wish(id, bob, "telegram")
        wish(id, bob, "微信", "com.tencent.mm")
        // Everyone sees their own, cleaned.
        assertEquals(listOf("Telegram"), mine(alice).map { it.str("name") })
        assertEquals(listOf("waiting"), mine(alice).map { it.str("status") })
        assertEquals("Lib", mine(alice)[0].str("libraryName"))
        assertEquals(listOf("微信", "telegram"), mine(bob).map { it.str("name") })
        assertTrue(mine(author).isEmpty())
        // The author: apps, most wished for first, a name typed counted with the app others chose.
        val p = pool(id)
        assertEquals(listOf("Telegram" to 2, "微信" to 1), rows(p).map { it.str("name") to it.int("count") })
        assertEquals(3, p.int("open"))
        assertEquals(2, p.int("apps"))
        // Nothing in it says who: no login, number, wish id or exact time.
        val text = String(send("GET", "libraries/$id/wishes", author).body())
        for (secret in listOf("alice", "bob", "$ALICE", "$BOB") + store.wishesFor(id).flatMap { listOf(it.id, it.at.toString()) }) assertFalse(secret, secret in text)
        // Nobody else sees them, admins neither.
        refused("not_owner", 403, "GET", "libraries/$id/wishes", alice)
        refused("not_owner", 403, "GET", "libraries/$id/wishes", signIn("admin", ADMIN))
        refused("signed_out", 401, "GET", "libraries/$id/wishes", null)
        refused("not_owner", 403, "POST", "libraries/$id/wishes/answer", alice, mapOf("changes" to listOf(mapOf("app" to rows(p)[0].str("app"), "action" to "grant"))))
        refused("signed_out", 401, "POST", "libraries/$id/wishes", null, mapOf("name" to "x"))
        // Someone else's wish can't be taken back.
        refused("not_found", 404, "DELETE", "me/wishes/" + mine(alice)[0].str("id"), bob)
        ok("DELETE", "me/wishes/" + mine(alice)[0].str("id"), alice, status = 204)
        assertTrue(mine(alice).isEmpty())
        assertEquals(1, rows(pool(id)).first { it.str("name") == "telegram" }.int("count"))
    }

    @Test
    fun aRowsIdSaysNothingOfTheWishes() {
        val now = 1_800_000_000_000
        fun rows(vararg w: Wish) = WishPool.rows("lib", w.toList())
        val a = rows(Wish("1", "lib", 5, "Foo", "com.foo.app", now), Wish("2", "lib", 6, "foo", "", now + 5))
        val b = rows(Wish("9", "lib", 77, "FOO", "com.foo.app", now - 86_400_000L * 3))
        assertEquals(1, a.size)
        assertEquals(a[0].id, b[0].id)
        // The name most spelled so, or else the first by letters, never by who was first.
        assertEquals("Foo", a[0].name)
        // A name two different apps go by stays by itself.
        assertEquals(3, rows(Wish("1", "lib", 5, "Mail", "com.a.mail", now), Wish("2", "lib", 6, "Mail", "com.b.mail", now), Wish("3", "lib", 7, "mail", "", now)).size)
    }

    @Test
    fun whatIsThereAlreadyIsSaidBeforeWishing() {
        val id = library("org.telegram.messenger" to 1, "com.tencent.mm" to 2)
        fun check(name: String, app: String = "", session: String = alice) = ok("POST", "libraries/$id/wishes/check", session, mapOf("name" to name, "package" to app))
        val has = check("Telegram", "org.telegram.messenger").obj("has")!!
        assertTrue(has.bool("exact"))
        val icon = has.list("icons")[0].asObject()!!
        assertEquals("color", icon.str("kind"))
        assertEquals(200, http.send(HttpRequest.newBuilder(URI(icon.str("url"))).build(), HttpResponse.BodyHandlers.ofByteArray()).statusCode())
        // By name: a guess, said to be one.
        assertFalse(check("telegram").obj("has")!!.bool("exact"))
        assertEquals("com.tencent.mm", check("微信").obj("has")!!.str("package"))
        assertNull(check("某某笔记").obj("has"))
        assertNull(check("Signal", "org.thoughtcrime.securesms").obj("has"))
        // It can be wished for all the same; then one's own is pointed out, whichever way it is written.
        wish(id, alice, "Telegram", "org.telegram.messenger")
        assertEquals("Telegram", check("TELEGRAM").obj("mine")!!.str("name"))
        assertNull(check("Telegram", session = bob).obj("mine"))
        refused("already_wished", 409, "POST", "libraries/$id/wishes", alice, mapOf("name" to "telegram"))
        // Another public library that has it is named; a private one isn't.
        val other = publish("1.0", "org.thoughtcrime.securesms" to 3, session = signIn("carol", CAROL), name = "Other").obj("library")!!.str("id")
        assertEquals(listOf(other), check("Signal", "org.thoughtcrime.securesms").list("others").map { it.asObject()!!.str("id") })
        ok("PUT", "libraries/$other/visibility", signIn("carol", CAROL), mapOf("private" to true))
        assertTrue(check("Signal", "org.thoughtcrime.securesms").list("others").isEmpty())
    }

    @Test
    fun namesAreMatchedWithCare() {
        val apps = setOf("com.google.android.apps.maps", "com.android.chrome", "org.telegram.messenger", "org.telegram.messenger.web", "com.tencent.mm", "com.google.android.calendar")
        fun find(name: String, app: String = "", known: Map<String, Set<String>> = emptyMap()) = WishMatch.find(name, app, apps, known)?.app
        assertEquals("com.google.android.apps.maps", find("Google Maps"))
        assertEquals("org.telegram.messenger", find("Telegram"))
        assertEquals("com.android.chrome", find("chrome"))
        assertEquals("com.android.gallery3d", WishMatch.find("Gallery", "", setOf("com.android.gallery3d", "com.other.app"), emptyMap())?.app)
        assertNull(find("Google"))
        assertNull(find("Android"))
        assertNull(find("mm"))
        assertNull(find("微信 messenger"))
        // Widely used apps are known by their names, in several languages.
        for (name in listOf("微信", "WeChat", "wechat ", "위챗")) assertEquals("com.tencent.mm", find(name))
        assertNull(find("支付宝"))
        assertEquals("tv.danmaku.bili", WishMatch.find("B站", "", setOf("com.bilibili.app.in", "tv.danmaku.bili"), emptyMap())?.app)
        assertEquals("com.twitter.android", WishMatch.find("X", "", setOf("com.twitter.android", "com.x.other"), emptyMap())?.app)
        // What other wishes say of a name comes first.
        assertEquals("com.google.android.calendar", find("微信", known = mapOf("微信" to setOf("com.google.android.calendar"))))
        assertEquals("com.tencent.mm", find("微 信", known = mapOf("微信" to setOf("com.tencent.mm"))))
        // A package given and not there isn't looked for by its name.
        assertNull(find("Telegram", "org.other.telegram"))
        assertEquals("com.foo.bar", WishMatch.packageIn(" com.foo.bar "))
        assertEquals("", WishMatch.packageIn("Foo.Bar"))
        assertEquals("", WishMatch.packageIn("Dr. Mario"))
    }

    @Test
    fun knownNamesAreWrittenRight() {
        assertTrue(KnownApps.names.size > 200)
        for ((name, packages) in KnownApps.names) {
            assertTrue(name, name.isNotEmpty() && packages.isNotEmpty())
            for (p in packages) assertTrue(p, moe.shiomi.hometint.format.Safe.isPackage(p))
        }
    }

    @Test
    fun anAppNamedInTwoLanguagesIsOneRow() {
        val id = library()
        wish(id, alice, "WeChat")
        wish(id, bob, "微信")
        val row = rows(pool(id)).single()
        assertEquals(2, row.int("count"))
    }

    @Test
    fun aNewVersionAsksTheAuthorAndOnlyTheirYesGrants() {
        val id = library()
        wish(id, alice, "Telegram", "org.telegram.messenger")
        wish(id, bob, "微信", "com.tencent.mm")
        wish(id, bob, "Signal", "org.thoughtcrime.securesms")
        val done = publish("1.1", "com.some.app" to 1, "org.telegram.messenger" to 1, "com.tencent.mm" to 2, replace = id)
        assertEquals(2, done.int("wishes"))
        // Nothing is granted, and the wishers aren't told yet.
        assertEquals("waiting", mine(alice)[0].str("status"))
        assertEquals(2, ok("GET", "me", author).obj("wishes")!!.int("confirm"))
        assertEquals(0, ok("GET", "me", alice).obj("wishes")!!.int("granted"))
        val asked = rows(pool(id)).filter { it.obj("maybe") != null }
        assertEquals(setOf("Telegram", "微信"), asked.map { it.str("name") }.toSet())
        assertTrue(asked.all { it.obj("maybe")!!.str("version") == "1.1" && it.obj("maybe")!!.bool("exact") && it.list("icons").isNotEmpty() })
        // Yes to one, no to the other.
        val telegram = asked.first { it.str("name") == "Telegram" }.str("app")
        val wechat = asked.first { it.str("name") == "微信" }.str("app")
        val after = answer(id, telegram to "grant", wechat to "keep")
        assertEquals(2, after.int("changed"))
        assertEquals(0, after.int("confirm"))
        assertEquals("granted" to "1.1", mine(alice)[0].let { it.str("status") to it.str("version") })
        assertTrue(mine(bob).all { it.str("status") == "waiting" })
        // Told once.
        assertEquals("Telegram", ok("GET", "me", alice).obj("wishes")!!.str("name"))
        assertTrue(mine(alice)[0].bool("new"))
        ok("POST", "me/wishes/seen", alice, status = 204)
        assertEquals(0, ok("GET", "me", alice).obj("wishes")!!.int("granted"))
        // The same version isn't asked about again, nor is a later one with the same icon; another icon is.
        assertEquals(0, publish("1.2", "org.telegram.messenger" to 1, "com.tencent.mm" to 2, "com.new.app" to 3, replace = id).int("wishes"))
        assertEquals(1, publish("1.3", "org.telegram.messenger" to 1, "com.tencent.mm" to 9, replace = id).int("wishes"))
        // Its icon gone again before the author answered: nothing to ask.
        assertEquals(0, publish("1.4", "org.telegram.messenger" to 1, replace = id).int("wishes"))
    }

    @Test
    fun aWishByNameIsOnlyGuessedAt() {
        val id = library()
        wish(id, alice, "Telegram")
        assertEquals(1, publish("1.1", "org.telegram.messenger" to 1, replace = id).int("wishes"))
        val row = rows(pool(id)).single()
        assertFalse(row.obj("maybe")!!.bool("exact"))
        assertEquals("org.telegram.messenger", row.obj("maybe")!!.str("package"))
        assertEquals("waiting", mine(alice)[0].str("status"))
    }

    @Test
    fun answersAndUndo() {
        val id = library()
        wish(id, alice, "Foo", "com.foo.app")
        wish(id, bob, "Foo", "com.foo.app")
        wish(id, bob, "Bar", "com.bar.app")
        fun row(name: String) = rows(pool(id)).first { it.str("name") == name }
        // Planned, for both; a later wish for it is planned too.
        assertEquals(2, answer(id, row("Foo").str("app") to "plan").int("changed"))
        assertEquals("planned", mine(alice)[0].str("status"))
        wish(id, signIn("carol", CAROL), "foo", "com.foo.app")
        assertEquals(3, row("Foo").int("count"))
        assertEquals("planned", row("Foo").str("status"))
        // Not planned: said before the next wish; undone, as it was.
        val undo = answer(id, row("Foo").str("app") to "decline").str("undo")
        assertEquals("declined", mine(alice)[0].str("status"))
        assertTrue(ok("POST", "libraries/$id/wishes/check", signIn("dave", DAVE), mapOf("name" to "Foo", "package" to "com.foo.app")).bool("declined"))
        assertEquals(3, ok("POST", "libraries/$id/wishes/answer", author, mapOf("undo" to undo)).int("changed"))
        assertEquals("planned", mine(alice)[0].str("status"))
        assertEquals(0, ok("POST", "libraries/$id/wishes/answer", author, mapOf("undo" to undo)).int("changed"))
        // Granted by hand: with the library's version. Several at once.
        assertEquals(4, answer(id, row("Foo").str("app") to "grant", row("Bar").str("app") to "grant").int("changed"))
        assertEquals("1.0", mine(alice)[0].str("version"))
        assertEquals(4, pool(id).int("granted"))
        // Deleted by the author: gone for them, shown as removed to the wisher; wished again, that one goes.
        answer(id, row("Bar").str("app") to "delete")
        assertTrue(rows(pool(id)).none { it.str("name") == "Bar" })
        assertEquals("removed", mine(bob).first { it.str("name") == "Bar" }.str("status"))
        wish(id, bob, "Bar", "com.bar.app")
        assertEquals(listOf("waiting"), mine(bob).filter { it.str("name") == "Bar" }.map { it.str("status") })
        // Only what there is can be answered.
        assertEquals(0, answer(id, "nope" to "grant").int("changed"))
        refused("bad_request", 400, "POST", "libraries/$id/wishes/answer", author, mapOf("changes" to listOf(mapOf("app" to "x", "action" to "explode"))))
    }

    @Test
    fun aReasonReachesEveryWisherAndCanBeReported() {
        val id = library()
        wish(id, alice, "Foo", "com.foo.app")
        wish(id, bob, "Foo", "com.foo.app")
        val row = rows(pool(id)).single().str("app")
        val body = mapOf("changes" to listOf(mapOf("app" to row, "action" to "decline")), "reason" to "Only games here")
        val undo = ok("POST", "libraries/$id/wishes/answer", author, body).str("undo")
        assertEquals(listOf("Only games here", "Only games here"), listOf(alice, bob).map { mine(it)[0].str("reason") })
        assertEquals("Only games here", rows(pool(id)).single().str("reason"))
        ok("POST", "me/wishes/${mine(alice)[0].str("id")}/report", alice, mapOf("reason" to "inappropriate"), 204)
        assertFalse(store.get(id)!!.hidden)
        ok("POST", "libraries/$id/wishes/answer", author, mapOf("undo" to undo))
        assertEquals("", mine(alice)[0].str("reason"))
        refused("too_long", 400, "POST", "libraries/$id/wishes/answer", author, body + ("reason" to "字".repeat(WishState.REASON_MAX + 1)))
    }

    @Test
    fun theAppsOfEveryLibraryInOneList() {
        val first = library("com.foo.app" to 1, "com.bar.app" to 2)
        publish("1.0", "com.foo.app" to 3, name = "Other")
        val r = send("GET", "apps", null)
        val list = json(r)
        val packages = list.list("packages").map { it.toString() }
        assertEquals(setOf("com.foo.app", "com.bar.app"), packages.toSet())
        val libraries = list.obj("libraries")!!
        assertEquals(2, libraries.size)
        val of = libraries[store.get(first)!!.sha256] as List<*>
        assertEquals(setOf("com.foo.app", "com.bar.app"), of.map { packages[(it as Number).toInt()] }.toSet())
        assertTrue(r.headers().firstValue("ETag").isPresent)
    }

    @Test
    fun takenBackAndRestored() {
        val id = library()
        val w = wish(id, alice, "Foo", "com.foo.app").str("id")
        answer(id, rows(pool(id))[0].str("app") to "plan")
        ok("DELETE", "me/wishes/$w", alice, status = 204)
        refused("not_found", 404, "PUT", "me/wishes/$w", bob)
        assertEquals("planned", ok("PUT", "me/wishes/$w", alice).obj("wish")!!.str("status"))
        refused("not_found", 404, "PUT", "me/wishes/$w", alice)
        ok("DELETE", "me/wishes/$w", alice, status = 204)
        wish(id, alice, "Foo", "com.foo.app")
        refused("already_wished", 409, "PUT", "me/wishes/$w", alice)
    }

    @Test
    fun limitsAndWhoMayWish() {
        val id = library()
        refused("own_library", 403, "POST", "libraries/$id/wishes", author, mapOf("name" to "Foo"))
        refused("not_found", 404, "POST", "libraries/nope/wishes", alice, mapOf("name" to "Foo"))
        for (bad in listOf("", "   ", "!?…", "\u200b")) refused("bad_request", 400, "POST", "libraries/$id/wishes", alice, mapOf("name" to bad))
        assertTrue(wish(id, bob, "x".repeat(500)).str("name").length <= WishMatch.NAME_MAX)
        assertEquals("", wish(id, bob, "Foo", "not a package").str("package"))
        assertEquals("com.typed.pkg", wish(id, bob, "com.typed.pkg").str("package"))
        // Switched off by its author: none taken, the ones made stay; on again.
        assertEquals(true, ok("GET", "libraries/$id", null)["wishes"])
        ok("PUT", "libraries/$id/wishes", author, mapOf("on" to false))
        refused("not_owner", 403, "PUT", "libraries/$id/wishes", alice, mapOf("on" to true))
        assertEquals(false, ok("GET", "libraries/$id", null)["wishes"])
        refused("wishes_off", 403, "POST", "libraries/$id/wishes", alice, mapOf("name" to "Foo"))
        assertEquals(3, mine(bob).size)
        // (A new version keeps the switch.)
        publish("2.0", "com.some.app" to 2, replace = id)
        assertEquals(false, ok("GET", "libraries/$id", null)["wishes"])
        ok("PUT", "libraries/$id/wishes", author, mapOf("on" to true))
        // So many open ones in a library, so many a day.
        repeat(Server.WISHES_OPEN) { wish(id, alice, "App $it") }
        refused("too_many_wishes", 409, "POST", "libraries/$id/wishes", alice, mapOf("name" to "One more"))
        ok("DELETE", "me/wishes/" + mine(alice)[0].str("id"), alice, status = 204)
        refused("rate_limited", 429, "POST", "libraries/$id/wishes", alice, mapOf("name" to "One more"))
        // Banned: their wishes stop counting and they make none, but may take theirs back.
        store.addDecision(Decision("d1", "account", BOB, "bob", "", "", "other", "", 1))
        refused("banned", 403, "POST", "libraries/$id/wishes", bob, mapOf("name" to "Bar"))
        assertTrue(rows(pool(id)).none { it.str("name") == "Foo" })
        ok("DELETE", "me/wishes/" + mine(bob)[0].str("id"), bob, status = 204)
    }

    @Test
    fun reportedWishesReachTheAdmins() {
        val id = library()
        val admin = signIn("admin", ADMIN)
        val w = wish(id, alice, "rude words").str("id")
        val row = rows(pool(id))[0].str("app")
        refused("not_owner", 403, "POST", "libraries/$id/wishes/report", bob, mapOf("app" to row, "reason" to "inappropriate"))
        assertTrue(rows(ok("POST", "libraries/$id/wishes/report", author, mapOf("app" to row, "reason" to "inappropriate"))).isEmpty())
        // Taken back by its wisher, it still waits for the admin, who alone sees whose it is.
        ok("DELETE", "me/wishes/$w", alice, status = 204)
        assertTrue(mine(alice).isEmpty())
        val q = ok("GET", "admin/queue", admin).list("wishes").single().asObject()!!
        assertEquals(listOf("rude words", "alice", id), listOf(q.str("name"), q.str("login"), q.str("library")))
        assertFalse(w in String(send("GET", "me/export", author).body()))
        refused("not_admin", 403, "POST", "admin/wishes/$w", author, mapOf("action" to "done"))
        ok("POST", "admin/wishes/$w", admin, mapOf("action" to "done"), 204)
        assertTrue(ok("GET", "admin/queue", admin).list("wishes").isEmpty())
        assertNull(store.wish(w))
    }

    @Test
    fun whatWasTakenBackLeavesMemoryOnceItCannotBeUndone() {
        val w = wish(library(), alice, "Foo").str("id")
        ok("DELETE", "me/wishes/$w", alice, status = 204)
        server.purgeDue(System.currentTimeMillis() + 11 * 60_000)
        refused("not_found", 404, "PUT", "me/wishes/$w", alice)
    }

    @Test
    fun anAdminIsNotToldWhoWishedToTheirOwnLibrary() {
        val admin = signIn("admin", ADMIN)
        val id = publish("1.0", "com.some.app" to 1, session = admin).obj("library")!!.str("id")
        val w = wish(id, alice, "rude words").str("id")
        val row = ok("GET", "libraries/$id/wishes", admin).list("wishes").single().asObject()!!.str("app")
        ok("POST", "libraries/$id/wishes/report", admin, mapOf("app" to row, "reason" to "spam"))
        val q = ok("GET", "admin/queue", admin).list("wishes").single().asObject()!!
        assertEquals(listOf("rude words", "", 0), listOf(q.str("name"), q.str("login"), q.int("user")))
        refused("own_library", 403, "POST", "admin/wishes/$w", admin, mapOf("action" to "done"))
    }

    @Test
    fun wishesGoWithTheirLibraryTheirWisherAndTime() {
        val id = library()
        wish(id, alice, "Foo", "com.foo.app")
        wish(id, bob, "Foo", "com.foo.app")
        assertEquals("Foo", ok("GET", "me/export", alice).list("wishes").single().asObject()!!.str("name"))
        store.deleteAccount(ALICE, "alice")
        assertEquals(1, rows(pool(id)).single().int("count"))
        // (Sent just before the account was deleted, and only stored now: it would stay under the user's id.)
        assertEquals("not_found", assertThrows(Rejected::class.java) { store.addWish(id, ALICE) { _, _ -> error("not asked") } }.code)
        // An answered wish stays a year, an open one until it is answered or taken back.
        val now = System.currentTimeMillis()
        val year = 366L * 86_400_000
        server.purgeDue(now + year)
        assertEquals(1, mine(signIn("bob", BOB)).size)
        val later = signIn("author", AUTHOR)
        val row = ok("GET", "libraries/$id/wishes", later).list("wishes").single().asObject()!!.str("app")
        ok("POST", "libraries/$id/wishes/answer", later, mapOf("changes" to listOf(mapOf("app" to row, "action" to "grant"))))
        server.purgeDue(now + year)
        assertTrue(store.wishesFor(id).isEmpty())
        wish(id, signIn("bob", BOB), "Foo")
        ok("DELETE", "libraries/$id", signIn("author", AUTHOR), status = 204)
        assertTrue(mine(signIn("bob", BOB)).isEmpty())
    }

    @Test
    fun authorsHearOfTheirPools() {
        val id = library()
        assertEquals(id, ok("GET", "me/pools", author).list("pools").single().asObject()!!.str("library"))
        assertTrue(ok("GET", "me/pools", alice).list("pools").isEmpty())
        wish(id, alice, "Foo")
        assertEquals(1, ok("GET", "me", author).obj("wishes")!!.int("new"))
        ok("POST", "me/pools/seen", author, status = 204)
        assertEquals(0, ok("GET", "me", author).obj("wishes")!!.int("new"))
    }

    @Test
    fun keptOverARestartAndOldDataLoads() {
        val id = library()
        wish(id, alice, "Foo", "com.foo.app")
        wish(id, bob, "Telegram")
        publish("1.1", "org.telegram.messenger" to 1, replace = id)
        val undo = answer(id, rows(pool(id)).first { it.str("name") == "Foo" }.str("app") to "decline").str("undo")
        store.setWishesSeen(ALICE, 42)
        store.flush()
        val again = Store(dir)
        assertEquals(store.wishesFor(id), again.wishesFor(id))
        assertEquals(42, again.wishesSeen(ALICE))
        assertEquals(1, again.undoWishes(id, undo))
        // A state file from before wishes: everything as it was, and the library takes them.
        val file = File(dir, "state.json")
        val o = Json.obj(file.readBytes())!!.toMutableMap()
        listOf("wishes", "wishesSeen", "poolSeen").forEach(o::remove)
        o["libraries"] = o.list("libraries").map { it.asObject()!! - "wishesOff" }
        val old = Files.createTempDirectory("hometint-old").toFile()
        try {
            File(old, "state.json").writeText(Json.write(o))
            val s = Store(old)
            assertEquals(store.all(), s.all())
            assertTrue(s.wishesFor(id).isEmpty())
            assertFalse(s.get(id)!!.wishesOff)
            assertNotEquals(0, s.sessionsOf(ALICE).size)
        } finally {
            old.deleteRecursively()
        }
    }

    private companion object {
        const val AUTHOR = 700_001L
        const val ALICE = 700_002L
        const val BOB = 700_003L
        const val CAROL = 700_004L
        const val DAVE = 700_005L
        const val ADMIN = 700_006L
    }
}
