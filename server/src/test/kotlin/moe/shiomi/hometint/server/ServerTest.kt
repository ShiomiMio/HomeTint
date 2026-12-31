// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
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
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The server over real HTTP on this machine: mock GitHub sign-in, uploads (good and hostile), reports, deleting. */
class ServerTest {
    private lateinit var dir: File
    private lateinit var server: Server
    private lateinit var base: String
    private var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    /**
     * A port for another server, never the one in use until now, and a new client to talk to it: the old one's pool holds
     * connections the stopped server closed, and a port handed out again would get a request sent down one of them.
     */
    private fun nextPort(): Int {
        val old = URI(base).port
        http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
        while (true) ServerSocket(0).use { if (it.localPort != old) return it.localPort }
    }

    @Before
    fun start() {
        dir = Files.createTempDirectory("hometint-server").toFile()
        val port = ServerSocket(0).use { it.localPort }
        base = "http://127.0.0.1:$port/"
        val config = ServerConfig(port = port, dataDir = dir, publicUrl = base, mockGithub = true, admins = setOf("admin"), hideAfterReports = 2, uploadsPerDay = 50)
        config.check()
        server = Server(config, Store(dir))
        server.start()
    }

    @After
    fun stop() {
        server.stop()
        dir.deleteRecursively()
    }

    private fun send(method: String, path: String, body: ByteArray? = null, session: String? = null, type: String = "application/json", language: String? = null, cookie: String? = null): HttpResponse<ByteArray> {
        val b = HttpRequest.newBuilder(URI(if (path.startsWith("http")) path else base + path.removePrefix("/")))
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(body))
        if (body != null) b.header("Content-Type", type)
        if (session != null) b.header("Authorization", "Bearer $session")
        if (language != null) b.header("Accept-Language", language)
        if (cookie != null) b.header("Cookie", cookie)
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    private fun json(r: HttpResponse<ByteArray>) = Json.obj(r.body()) ?: emptyMap()

    private fun rnd(bytes: Int): String =
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(java.security.SecureRandom()::nextBytes))

    private companion object {
        /** The app's link scheme (its package name), as the app sends it. */
        const val APP = "moe.shiomi.hometint"
    }


    /** A sign-in started the way the app starts one: its secret (kept) and the request the server made. */
    private class Started(val verifier: String, val request: String, val url: String)

    private fun startSignIn(): Started {
        val verifier = rnd(48)
        val start = json(send("POST", "api/v1/login", body("challenge" to Server.challengeOf(verifier), "app" to APP)))
        return Started(verifier, start.str("request"), start.str("url"))
    }

    /** Opens the sign-in page as a browser does; the cookie it gets (null when refused). */
    private fun openPage(s: Started, cookie: String? = null): Pair<HttpResponse<ByteArray>, String?> {
        val page = send("GET", s.url, cookie = cookie)
        return page to page.headers().firstValue("Set-Cookie").orElse(null)?.substringBefore(';')
    }

    /** GitHub (mock) confirms [user]; the callback in the browser holding [cookie]: the page and the link back to the app. */
    private fun confirm(s: Started, user: String, cookie: String?): Pair<HttpResponse<ByteArray>, Map<String, String>?> {
        val approve = send("GET", "mock/github/approve?" + Server.form("user" to user, "redirect_uri" to base + "login/callback", "state" to s.request))
        assertEquals(302, approve.statusCode())
        val callback = send("GET", approve.headers().firstValue("Location").get(), cookie = cookie)
        val back = Regex("href=\"(" + Regex.escape(APP) + ":/community-login\\?[^\"]*)\"").find(String(callback.body()))
            ?.groupValues?.get(1)?.replace("&amp;", "&")
        return callback to back?.let { Server.parseForm(it.substringAfter('?')) }
    }

    private fun redeem(request: String, code: String?, verifier: String) =
        send("POST", "api/v1/login/$request/redeem", body("code" to code, "verifier" to verifier))

    /** Signs in as [user] the way a person would: start in the app, open the page, confirm on (mock) GitHub, come back. */
    private fun signIn(user: String): String {
        val s = startSignIn()
        assertEquals(202, send("POST", "api/v1/login/${s.request}", ByteArray(0)).statusCode())
        val (page, cookie) = openPage(s)
        assertEquals(200, page.statusCode())
        val authorize = Regex("href=\"([^\"]*authorize[^\"]*)\"").find(String(page.body()))!!.groupValues[1].replace("&amp;", "&")
        val q = Server.parseForm(authorize.substringAfter('?'))
        assertEquals(s.request, q["state"])
        val (callback, back) = confirm(s, user, cookie)
        assertEquals(200, callback.statusCode())
        assertEquals(s.request, back!!["request"])
        // Waiting is all the poll ever says: the session is never handed out for the request alone.
        val poll = send("POST", "api/v1/login/${s.request}", ByteArray(0))
        assertEquals(202, poll.statusCode())
        assertEquals(null, json(poll)["session"])
        val done = json(redeem(s.request, back["code"], s.verifier))
        assertEquals(user, done.str("login"))
        // Handed over once only.
        assertEquals(410, redeem(s.request, back["code"], s.verifier).statusCode())
        return done.str("session")
    }

    @Test
    fun headIsGetWithoutTheBody() {
        // Pages, the stylesheet, the API and missing pages answer HEAD as GET: the same status and length, no body.
        for ((path, status) in listOf("" to 200, "web.css" to 200, "privacy" to 200, "api/v1/catalog" to 200, "nope" to 404, "api/v1/nope" to 404)) {
            val get = send("GET", path)
            val head = send("HEAD", path)
            assertEquals(path, status, get.statusCode())
            assertEquals(path, status, head.statusCode())
            assertEquals(path, 0, head.body().size)
            assertEquals(path, get.body().size.toString(), head.headers().firstValue("Content-Length").orElse(""))
        }
        // The server keeps answering afterwards.
        assertEquals(200, send("GET", "").statusCode())
    }

    @Test
    fun aSignInLinkPassedOnCantTakeTheAccount() {
        // An app from before the rework (no secret) is told to update.
        assertEquals("update_required", json(send("POST", "api/v1/login", ByteArray(0))).str("error"))
        assertEquals(400, send("POST", "api/v1/login", body("challenge" to "short", "app" to APP)).statusCode())

        // Someone starts a sign-in and sends the link to a victim, who opens it and confirms on GitHub. The code goes
        // back to the victim's own device; the one who started it has the secret but not the code.
        val attacker = startSignIn()
        val (_, victimCookie) = openPage(attacker)
        val (_, back) = confirm(attacker, "victim", victimCookie)
        assertEquals(202, send("POST", "api/v1/login/${attacker.request}", ByteArray(0)).statusCode())
        assertEquals(400, redeem(attacker.request, "guess", attacker.verifier).statusCode())
        // The code without the secret is no use either (an app catching the link back).
        assertEquals(400, redeem(attacker.request, back!!["code"], rnd(48)).statusCode())
        // A few wrong tries end the request.
        repeat(3) { redeem(attacker.request, "guess", attacker.verifier) }
        assertEquals(410, redeem(attacker.request, back["code"], attacker.verifier).statusCode())

        // The page belongs to the first browser that opened it: another one is refused, and so is a callback in it.
        val s = startSignIn()
        val (_, cookie) = openPage(s)
        assertEquals(409, openPage(s).first.statusCode())
        assertEquals(409, openPage(s, "ht_login=" + rnd(24)).first.statusCode())
        assertEquals(200, openPage(s, cookie).first.statusCode())
        val (otherBrowser, none) = confirm(s, "mallory", null)
        assertEquals(409, otherBrowser.statusCode())
        assertEquals(null, none)
        // The right browser still finishes it.
        val (ok, link) = confirm(s, "alice", cookie)
        assertEquals(200, ok.statusCode())
        assertEquals("alice", json(redeem(s.request, link!!["code"], s.verifier)).str("login"))
    }

    private fun png(side: Int): ByteArray {
        val img = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
        for (y in side / 4 until side * 3 / 4) for (x in side / 4 until side * 3 / 4) img.setRGB(x, y, -1)
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    /**
     * A zip of [entries], the same bytes each time for the same entries (a fixed time on each: by default an entry gets
     * the current time, two seconds to a step, so "the same" library made twice could differ, and content compared by
     * hash would pass or fail by the clock).
     */
    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n).apply { time = 1_700_000_000_000L }); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }

    private fun library(name: String, license: String? = "CC BY 4.0", extra: Map<String, ByteArray> = emptyMap()): ByteArray {
        val info = linkedMapOf<String, Any?>("format" to 2, "name" to name).apply { if (license != null) put("license", license) }
        return zip(mapOf("hometint-library.json" to Json.write(info).toByteArray(), "com.a/icon.png" to png(64), "com.b/monochrome.png" to png(64)) + extra)
    }

    @Test
    fun publishBrowseReportDelete() {
        assertEquals(401, send("POST", "api/v1/libraries", library("X"), type = "application/zip").statusCode())
        val alice = signIn("alice")
        val zip = library("Sea Salt")
        val up = send("POST", "api/v1/libraries", zip, alice, "application/zip")
        assertEquals(201, up.statusCode())
        val lib = json(up).obj("library")!!
        assertEquals(1L, lib["color"])
        assertEquals(1L, lib["mono"])

        val catalog = json(send("GET", "api/v1/catalog"))
        val entry = catalog.list("libraries").single() as Map<*, *>
        assertEquals("Sea Salt", entry["name"])
        // Public libraries, the catalog and previews for everyone (signed out: counted per address).
        assertEquals(200, send("GET", entry["url"] as String).statusCode())
        assertEquals(200, send("HEAD", entry["url"] as String).statusCode())
        assertEquals(200, send("GET", (entry["previews"] as List<*>).first() as String).statusCode())
        val file = send("GET", entry["url"] as String, session = alice).body()
        assertEquals(sha(zip), sha(file))
        assertEquals(sha(zip), entry["sha256"])

        // Hostile uploads are refused with a reason.
        assertEquals("unsafe_paths", json(send("POST", "api/v1/libraries", library("Evil", extra = mapOf("../escape.png" to png(64))), alice, "application/zip")).str("error"))
        assertEquals("no_license", json(send("POST", "api/v1/libraries", library("NoLicense", license = null), alice, "application/zip")).str("error"))
        assertEquals("not_a_zip", json(send("POST", "api/v1/libraries", "hello".toByteArray(), alice, "application/zip")).str("error"))
        assertEquals("no_icons", json(send("POST", "api/v1/libraries", zip(mapOf("hometint-library.json" to "{\"format\":2,\"name\":\"E\",\"license\":\"x\"}".toByteArray())), alice, "application/zip")).str("error"))

        // Someone else's copy of the same zip.
        val bob = signIn("bob")
        assertEquals(409, send("POST", "api/v1/libraries", zip, bob, "application/zip").statusCode())
        assertEquals(403, send("DELETE", "api/v1/libraries/${lib.str("id")}", session = bob).statusCode())

        // Two different reporters hide it (hideAfterReports = 2); the same user twice counts once; owners can't.
        val reason = Json.write(mapOf("reason" to "copyright", "note" to "mine‮")).toByteArray()
        assertEquals(403, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, alice).statusCode())
        assertEquals(204, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, bob).statusCode())
        assertEquals(1, json(send("GET", "api/v1/catalog")).list("libraries").size)
        // Accounts made this month report to the admin but don't hide anything by themselves.
        assertEquals(204, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, signIn("newcomer")).statusCode())
        assertEquals(1, json(send("GET", "api/v1/catalog")).list("libraries").size)
        val carol = signIn("carol")
        assertEquals(204, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, carol).statusCode())
        assertTrue(json(send("GET", "api/v1/catalog")).list("libraries").isEmpty())

        // The owner still sees it, marked hidden, and can delete it.
        val mine = json(send("GET", "api/v1/me", session = alice)).list("libraries").single() as Map<*, *>
        assertEquals(true, mine["hidden"])
        assertEquals(204, send("DELETE", "api/v1/libraries/${lib.str("id")}", session = alice).statusCode())
        assertFalse(File(dir, "files/${sha(zip)}.zip").exists())
    }

    @Test
    fun updateKeepsTheId() {
        val alice = signIn("alice")
        val first = json(send("POST", "api/v1/libraries", library("Lib v1"), alice, "application/zip")).obj("library")!!
        val second = json(send("POST", "api/v1/libraries?replace=${first.str("id")}", library("Lib v2"), alice, "application/zip")).obj("library")!!
        assertEquals(first.str("id"), second.str("id"))
        assertEquals("Lib v2", second.str("name"))
        assertEquals(1, json(send("GET", "api/v1/catalog")).list("libraries").size)
        assertFalse(File(dir, "files/${first.str("sha256")}.zip").exists())
    }

    @Test
    fun filesAreOnlyContentNames() {
        assertEquals(404, send("GET", "files/state.json").statusCode())
        assertEquals(404, send("GET", "files/..%2Fstate.json").statusCode())
        assertEquals(404, send("GET", "files/" + "0".repeat(64) + ".zip").statusCode())
        assertEquals(404, send("GET", "files/" + "0".repeat(64) + ".zip", session = signIn("alice")).statusCode())
    }

    /** Signs in on the web pages as [user], as a browser does: the session cookie ("ht_session=..."). */
    private fun webSignIn(user: String, next: String = "/me"): String {
        val start = send("GET", "sign-in?next=$next")
        assertEquals(303, start.statusCode())
        val page = start.headers().firstValue("Location").get()
        val login = start.headers().firstValue("Set-Cookie").get().substringBefore(';')
        // The link in another browser (without this one's cookie) is refused.
        assertEquals(409, send("GET", page).statusCode())
        val request = page.substringAfterLast('/')
        // First what is kept, by whom and where, and the age asked; GitHub only after agreeing (a separate consent).
        val consent = String(send("GET", page, cookie = login).body())
        assertTrue(consent.contains("login/$request/agree") && consent.contains("name=\"age\"") && !consent.contains("oauth/authorize"))
        val early = send("GET", "mock/github/approve?" + Server.form("user" to user, "redirect_uri" to base + "login/callback", "state" to request))
        assertEquals(409, send("GET", early.headers().firstValue("Location").get(), cookie = login).statusCode())
        assertEquals(400, post("login/$request/agree", emptyMap(), login).statusCode())
        assertEquals(409, post("login/$request/agree", mapOf("age" to "1"), null).statusCode())
        assertEquals(303, post("login/$request/agree", mapOf("age" to "1"), login).statusCode())
        assertTrue(String(send("GET", page, cookie = login).body()).contains("oauth/authorize"))
        val approve = send("GET", "mock/github/approve?" + Server.form("user" to user, "redirect_uri" to base + "login/callback", "state" to request))
        assertEquals(409, send("GET", approve.headers().firstValue("Location").get()).statusCode())
        val callback = send("GET", approve.headers().firstValue("Location").get(), cookie = login)
        assertEquals(303, callback.statusCode())
        assertEquals(base + next.removePrefix("/"), callback.headers().firstValue("Location").get())
        return callback.headers().allValues("Set-Cookie").first { it.startsWith("ht_session=") }.substringBefore(';')
    }

    private fun post(path: String, form: Map<String, String>, cookie: String?, origin: String? = null): HttpResponse<ByteArray> {
        val b = HttpRequest.newBuilder(URI(base + path)).POST(HttpRequest.BodyPublishers.ofString(Server.form(*form.toList().toTypedArray())))
            .header("Content-Type", "application/x-www-form-urlencoded")
        if (cookie != null) b.header("Cookie", cookie)
        if (origin != null) b.header("Origin", origin)
        return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    @Test
    fun onTheWebLibrariesShowRatingsAndReviewsAndAuthorsTheirFiguresAndAnswers() {
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Rated"), alice, "application/zip")).obj("library")!!
        val id = lib.str("id")
        val bob = signIn("bob")
        val carol = signIn("carol")
        for (who in listOf(bob, carol)) assertEquals(200, send("GET", lib.str("url"), session = who).statusCode())
        fun review(session: String, up: Boolean, text: String, anonymous: Boolean = false) =
            json(send("PUT", "api/v1/libraries/$id/review", body("up" to up, "text" to text, "anonymous" to anonymous), session)).obj("review")!!.str("id")
        review(bob, true, "Great <icons>")
        val carols = review(carol, false, "Too dark", anonymous = true)
        fun token(page: String) = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(page)!!.groupValues[1]

        // Signed out: the figures, both reviews (words escaped, the anonymous one naming nobody), signing in to rate.
        val out = String(send("GET", "library/$id", language = "en").body())
        assertTrue(out.contains("Ratings and reviews") && out.contains("Great &lt;icons&gt;") && out.contains("Too dark") && out.contains("Sign in to rate"))
        assertFalse(out.contains("Great <icons>") || out.contains("@carol"))
        assertTrue(out.contains("Anonymous"))
        // Signed in without having downloaded it: why they can't rate it yet.
        assertTrue(String(send("GET", "library/$id", language = "en", cookie = webSignIn("dave", "/")).body()).contains("Download this library while signed in to rate it"))

        // One's own review, above the others and not again among them; changed with the page's form.
        val bobWeb = webSignIn("bob", "/")
        val bobs = String(send("GET", "library/$id", language = "en", cookie = bobWeb).body())
        assertTrue(bobs.contains("Your review") && bobs.contains("id=\"review-compose\"") && bobs.contains("value=\"1\" required checked"))
        assertEquals(1, bobs.split("dir=\"auto\">Great &lt;icons&gt;</p>").size - 1)
        assertTrue(bobs.contains(">Great &lt;icons&gt;</textarea>"))
        assertEquals(303, post("web/review/$id", mapOf("token" to token(bobs), "back" to "/library/$id", "up" to "0", "text" to "Changed", "anonymous" to "1"), bobWeb).statusCode())
        val mine = json(send("GET", "api/v1/libraries/$id/reviews", session = bob)).obj("mine")!!
        assertEquals("Changed", mine.str("text"))
        assertEquals(true, mine["anonymous"])
        assertEquals(false, mine["up"])

        // All of them, filtered; the catalog ranked by rating says its ratings.
        assertTrue(String(send("GET", "library/$id/reviews?filter=up", language = "en").body()).contains("No reviews recommending it"))
        val down = String(send("GET", "library/$id/reviews?filter=down", language = "en").body())
        assertTrue(down.contains("Changed") && down.contains("Too dark") && down.contains("aria-current=\"true\">Not recommended"))
        assertTrue(String(send("GET", "?sort=rating", language = "en").body()).contains("2 ratings, 0% recommend"))
        assertEquals(404, send("GET", "library/nothing/reviews").statusCode())
        // Under its description, the way down to them: with two ratings no level yet, the figure itself.
        val head = String(send("GET", "library/$id", language = "en").body())
        assertTrue(head.contains("<a class=\"rating-sum\" href=\"#reviews\"><span class=\"rating-head\"><span>2 ratings, 0% recommend</span>"))
        assertFalse(head.contains("class=\"rating-level\"") || head.contains("class=\"rating-line\""))

        // The author: what's new on their account page, the list of them (read once shown), an answer by the page's form.
        val aliceWeb = webSignIn("alice", "/account")
        val account = String(send("GET", "account", language = "en", cookie = aliceWeb).body())
        assertTrue(account.contains("Reviews of my libraries") && account.contains("2 new") && account.contains("My figures") && account.contains("My reviews"))
        val received = String(send("GET", "me/reviews", language = "en", cookie = aliceWeb).body())
        assertTrue(received.contains("data-seen") && received.contains(">New<") && received.contains("Rated"))
        assertEquals(303, post("web/reviews-seen", mapOf("token" to token(received), "back" to "/me/reviews"), aliceWeb).statusCode())
        assertFalse(String(send("GET", "account", language = "en", cookie = aliceWeb).body()).contains("2 new"))
        assertEquals(303, post("web/review-reply/$carols", mapOf("token" to token(received), "back" to "/me/reviews", "text" to "Try the light one"), aliceWeb).statusCode())
        assertTrue(String(send("GET", "library/$id", language = "en").body()).contains("review-reply-label\">Author’s reply<"))
        assertTrue(String(send("GET", "me/written", language = "en", cookie = webSignIn("carol", "/")).body()).contains("New reply"))
        // Their figures: counts only.
        val stats = send("GET", "me/stats", language = "en", cookie = aliceWeb)
        assertEquals(200, stats.statusCode())
        assertTrue(String(stats.body()).let { it.contains("Last 30 days") && it.contains("By library") && it.contains("Rated") && !it.contains("@bob") })

        // Reported twice: hidden, in the admins' queue with what it says and the buttons to decide.
        val carolWeb = webSignIn("carol", "/")
        val reportPage = String(send("GET", "library/$id", language = "en", cookie = carolWeb).body())
        val bobsId = json(send("GET", "api/v1/libraries/$id/reviews", session = bob)).obj("mine")!!.str("id")
        assertTrue(reportPage.contains("id=\"report-$bobsId\""))
        assertEquals(303, post("web/report-review/$bobsId", mapOf("token" to token(reportPage), "back" to "/library/$id", "reason" to "spam", "note" to ""), carolWeb).statusCode())
        val adminWeb = webSignIn("admin", "/admin")
        val queue = String(send("GET", "admin", language = "en", cookie = adminWeb).body())
        assertTrue(queue.contains("Reported reviews") && queue.contains("Remove review") && queue.contains("Changed") && queue.contains("@bob"))

        // The site owner (known by a library of theirs) asks bob to be an admin; he accepts on his account page; his title
        // shows by his name.
        assertEquals(201, send("POST", "api/v1/libraries", library("Owner's"), signIn("admin"), "application/zip").statusCode())
        assertEquals(404, send("GET", "admin/admins", cookie = bobWeb).statusCode())
        val admins = String(send("GET", "admin/admins", language = "en", cookie = adminWeb).body())
        assertTrue(admins.contains("Invite an administrator") && admins.contains("Site owner"))
        assertEquals(303, post("web/admin-appoint", mapOf("token" to token(admins), "back" to "/admin/admins", "login" to "@bob", "action" to "invite"), adminWeb).statusCode())
        val bobAccount = String(send("GET", "account", language = "en", cookie = bobWeb).body())
        assertTrue(bobAccount.contains("Become an administrator?") && bobAccount.contains("id=\"admin-accept\""))
        assertEquals(303, post("web/appointment", mapOf("token" to token(bobAccount), "back" to "/account", "action" to "accept"), bobWeb).statusCode())
        assertTrue(String(send("GET", "admin/admins", language = "en", cookie = bobWeb).body()).contains("Give up being an administrator"))
        assertTrue(String(send("GET", "admin/admins", language = "en", cookie = adminWeb).body()).contains("Remove as administrator"))
        review(bob, true, "Named now")
        assertTrue(String(send("GET", "library/$id", language = "en").body()).contains("<span class=\"tag\">Administrator</span>"))
    }

    @Test
    fun onTheWebFiveRatingsSayALevelOnTheCardsTheLibraryPageAndItsReviews() {
        val lib = json(send("POST", "api/v1/libraries", library("Leveled"), signIn("alice"), "application/zip")).obj("library")!!
        val id = lib.str("id")
        // Three of five recommend it: 60 %, "Mixed" (RatingLevel); four of them first: no level yet.
        listOf("bob" to true, "carol" to true, "dave" to true, "erin" to false, "frank" to false).forEachIndexed { n, (who, up) ->
            val s = signIn(who)
            assertEquals(200, send("GET", lib.str("url"), session = s).statusCode())
            assertEquals(200, send("PUT", "api/v1/libraries/$id/review", body("up" to up, "text" to ""), s).statusCode())
            if (n == 3) assertFalse(String(send("GET", "library/$id", language = "en").body()).contains("Mixed"))
        }
        val page = String(send("GET", "library/$id", language = "en").body())
        assertTrue(page.contains("<span class=\"rating-head\"><span>Mixed</span>") && page.contains("<span class=\"rating-line\">5 ratings, 60% recommend</span>"))
        assertTrue(page.contains("<p class=\"rating-level\">Mixed</p>"))
        assertTrue(String(send("GET", "library/$id/reviews", language = "en").body()).contains("<p class=\"rating-level\">Mixed</p>"))
        val catalog = String(send("GET", "", language = "zh-CN").body())
        assertTrue(catalog.contains("<span class=\"card-level\">褒贬不一</span>"))
    }

    @Test
    fun onTheWebAPictureIsUploadedWithTheFormTokenAndRemovedByForm() {
        val alice = webSignIn("alice")
        val bob = webSignIn("bob", "/")
        val token = Regex("data-token=\"([0-9a-f]+)\"").find(String(send("GET", "me", cookie = alice).body()))!!.groupValues[1]
        assertEquals(401, send("POST", "web/avatar?token=$token", png(128), type = "image/png").statusCode())
        assertEquals(403, send("POST", "web/avatar?token=$token", png(128), type = "image/png", cookie = bob).statusCode())
        val up = send("POST", "web/avatar?token=$token", png(128), type = "image/png", cookie = alice)
        assertEquals(200, up.statusCode())
        assertEquals("custom", json(up).str("avatarChoice"))
        assertTrue(json(up).str("avatar").contains("files/avatar-"))
        // Not a picture: the page is told why, in JSON.
        val bad = send("POST", "web/avatar?token=$token", "nope".toByteArray(), type = "image/png", cookie = alice)
        assertEquals("bad_image", json(bad).str("error"))
        // Removing it from the account page (a form): back to the GitHub picture.
        assertEquals(303, post("web/avatar-delete", mapOf("token" to token, "back" to "/account"), alice).statusCode())
        val me = String(send("GET", "account", cookie = alice).body())
        assertTrue(me.isNotEmpty())
        // Not an admin: the moderation page is a missing page like any other (the page, not JSON).
        val admin = send("GET", "admin", cookie = alice)
        assertEquals(404, admin.statusCode())
        assertTrue(String(admin.body()).startsWith("<!doctype html", ignoreCase = true))
    }

    @Test
    fun onTheWebSignedOutVisitorsOnlyBrowseAndChangesNeedTheFormToken() {
        val alice = webSignIn("alice")
        val bob = webSignIn("bob", "/")
        // Signed out: "mine" asks to sign in; nothing changes without a session.
        assertEquals(303, send("GET", "me").statusCode())
        val token = Regex("data-token=\"([0-9a-f]+)\"").find(String(send("GET", "me", cookie = alice).body()))!!.groupValues[1]
        fun lib(version: String) = zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Web one", "license" to "CC0 1.0", "version" to version)).toByteArray(),
            "com.a/monochrome.png" to png(64)))
        // Uploading from the page: the session's own token, from this site (or no Origin, as some browsers send).
        assertEquals(401, send("POST", "web/upload?token=$token", lib("1.0"), type = "application/zip").statusCode())
        assertEquals(403, send("POST", "web/upload?token=" + "0".repeat(32), lib("1.0"), type = "application/zip", cookie = alice).statusCode())
        assertEquals(403, send("POST", "web/upload?token=$token", lib("1.0"), type = "application/zip", cookie = bob).statusCode())
        val evil = http.send(HttpRequest.newBuilder(URI(base + "web/upload?token=$token")).POST(HttpRequest.BodyPublishers.ofByteArray(lib("1.0")))
            .header("Content-Type", "application/zip").header("Cookie", alice).header("Origin", "https://evil.example").build(), HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(403, evil.statusCode())
        val up = send("POST", "web/upload?token=$token", lib("1.0"), type = "application/zip", cookie = alice)
        assertEquals(201, up.statusCode())
        val lib = json(up).obj("library")!!
        val id = lib.str("id")
        // Signed out: downloading, and uploading in the bar (signing in first); no liking.
        val outside = String(send("GET", "library/$id").body())
        assertTrue(outside.contains("${lib.str("sha256")}.zip") && outside.contains("sign-in?next=/me") && !outside.contains("web/like/"))
        assertEquals(200, send("GET", "files/${lib.str("sha256")}.zip").statusCode())
        assertEquals(401, post("web/like/$id", mapOf("on" to "1"), null).statusCode())
        // Signed in: download, like (with the form token only).
        assertTrue(String(send("GET", "library/$id", cookie = bob).body()).contains("${lib.str("sha256")}.zip"))
        assertEquals(200, send("GET", "files/${lib.str("sha256")}.zip", cookie = bob).statusCode())
        val bobToken = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(String(send("GET", "library/$id", cookie = bob).body()))!!.groupValues[1]
        assertEquals(403, post("web/like/$id", mapOf("on" to "1"), bob).statusCode())
        assertEquals(403, post("web/like/$id", mapOf("on" to "1", "token" to bobToken), bob, "https://evil.example").statusCode())
        assertEquals(303, post("web/like/$id", mapOf("on" to "1", "token" to bobToken, "back" to "/library/$id"), bob).statusCode())
        assertEquals(1, (json(send("GET", "api/v1/catalog")).list("libraries").map { it as Map<*, *> }.first { it["id"] == id }["likes"] as Number).toInt())
        // Only its uploader changes who sees it or deletes it.
        assertEquals(403, post("web/visibility/$id", mapOf("private" to "1", "token" to bobToken), bob).statusCode())
        assertEquals(303, post("web/visibility/$id", mapOf("private" to "1", "token" to token), alice).statusCode())
        assertEquals(0, json(send("GET", "api/v1/catalog")).list("libraries").size)
        assertEquals(404, send("GET", "files/${lib.str("sha256")}.zip", cookie = bob).statusCode())
        assertEquals(200, send("GET", "files/${lib.str("sha256")}.zip", cookie = alice).statusCode())
        assertEquals(403, post("web/delete/$id", mapOf("token" to bobToken), bob).statusCode())
        assertEquals(303, post("web/delete/$id", mapOf("token" to token), alice).statusCode())
        assertEquals(null, json(send("GET", "api/v1/me", session = signIn("alice"))).list("libraries").firstOrNull())
        // Signing out ends this browser's session.
        assertEquals(303, post("sign-out", mapOf("token" to token), alice).statusCode())
        assertEquals(303, send("GET", "me", cookie = alice).statusCode())
    }

    private fun body(vararg pairs: Pair<String, Any?>) = Json.write(mapOf(*pairs)).toByteArray()

    private fun entryOf(id: String): Map<*, *>? =
        json(send("GET", "api/v1/catalog")).list("libraries").map { it as Map<*, *> }.firstOrNull { it["id"] == id }

    @Test
    fun likesFavouritesAndTipLinks() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val id = json(send("POST", "api/v1/libraries", library("Liked"), alice, "application/zip")).obj("library")!!.str("id")
        assertEquals(0L, entryOf(id)!!["likes"])

        // One like per user, never one's own; only the count is public.
        assertEquals(1L, json(send("PUT", "api/v1/libraries/$id/like", ByteArray(0), bob)).long("likes"))
        assertEquals(1L, json(send("PUT", "api/v1/libraries/$id/like", ByteArray(0), bob)).long("likes"))
        assertEquals(403, send("PUT", "api/v1/libraries/$id/like", ByteArray(0), alice).statusCode())
        assertEquals(401, send("PUT", "api/v1/libraries/$id/like", ByteArray(0)).statusCode())
        assertEquals(1L, entryOf(id)!!["likes"])
        assertEquals(listOf(id), json(send("GET", "api/v1/me", session = bob)).list("liked"))

        // Favourites are only one's own to see.
        assertEquals(200, send("PUT", "api/v1/libraries/$id/favorite", ByteArray(0), bob).statusCode())
        assertEquals(listOf(id), json(send("GET", "api/v1/me", session = bob)).list("favorites"))
        assertTrue(json(send("GET", "api/v1/me", session = alice)).list("favorites").isEmpty())

        // A new version keeps its likes.
        json(send("POST", "api/v1/libraries?replace=$id", library("Liked v2"), alice, "application/zip"))
        assertEquals(1L, entryOf(id)!!["likes"])
        assertEquals(0L, json(send("DELETE", "api/v1/libraries/$id/like", session = bob)).long("likes"))

        // A tip link: https only, shown with the uploader's libraries, removed when emptied.
        assertEquals("bad_link", json(send("PUT", "api/v1/me/profile", body("tip" to "http://example.com/tip"), alice)).str("error"))
        assertEquals("bad_link", json(send("PUT", "api/v1/me/profile", body("tip" to "javascript:alert(1)"), alice)).str("error"))
        assertEquals(200, send("PUT", "api/v1/me/profile", body("tip" to "https://ko-fi.com/alice"), alice).statusCode())
        assertEquals("https://ko-fi.com/alice", entryOf(id)!!["tip"])
        assertEquals(200, send("PUT", "api/v1/me/profile", body("tip" to ""), alice).statusCode())
        assertEquals(null, entryOf(id)!!["tip"])
    }

    @Test
    fun waysToSupportWithPaymentCodesDrawnAgain() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val id = json(send("POST", "api/v1/libraries", library("Supported"), alice, "application/zip")).obj("library")!!.str("id")

        // A code: PNG only, within its sides; stored as the server's own PNG (a chunk of text added to it is gone).
        assertEquals(401, send("POST", "api/v1/me/codes", png(256), type = "image/png").statusCode())
        assertEquals("bad_image", json(send("POST", "api/v1/me/codes", "GIF89a".toByteArray(), alice, "image/png")).str("error"))
        assertEquals("bad_image", json(send("POST", "api/v1/me/codes", png(32), alice, "image/png")).str("error"))
        assertEquals("bad_image", json(send("POST", "api/v1/me/codes", png(1100), alice, "image/png")).str("error"))
        val tagged = png(256).let { p -> p.copyOf(p.size - 12) + textChunk("Comment", "hello") + p.copyOfRange(p.size - 12, p.size) }
        val code = json(send("POST", "api/v1/me/codes", tagged, alice, "image/png"))
        val codeId = code.str("id")
        val stored = send("GET", code.str("url")).body()
        assertEquals(codeId, sha(stored))
        assertFalse(String(stored, Charsets.ISO_8859_1).contains("hello"))

        // Entries: checked one by one, in the given order; a code must be one the server stored.
        val entries = listOf(
            mapOf("kind" to "code", "label" to "WeChat Pay", "value" to codeId),
            mapOf("kind" to "address", "label" to "USDT (TRC20)", "value" to "TXYZ123"),
            mapOf("kind" to "page", "label" to "Ko-fi", "value" to "https://ko-fi.com/alice"),
        )
        assertEquals("bad_image", json(send("PUT", "api/v1/me/profile", body("support" to listOf(mapOf("kind" to "code", "label" to "X", "value" to "0".repeat(64)))), alice)).str("error"))
        assertEquals("bad_address", json(send("PUT", "api/v1/me/profile", body("support" to listOf(mapOf("kind" to "address", "label" to "X", "value" to "a b"))), alice)).str("error"))
        assertEquals("bad_link", json(send("PUT", "api/v1/me/profile", body("support" to listOf(mapOf("kind" to "page", "label" to "X", "value" to "http://a.b"))), alice)).str("error"))
        assertEquals("bad_request", json(send("PUT", "api/v1/me/profile", body("support" to listOf(mapOf("kind" to "page", "label" to " ", "value" to "https://a.b"))), alice)).str("error"))
        assertEquals("too_many", json(send("PUT", "api/v1/me/profile", body("support" to List(9) { entries[2] }), alice)).str("error"))
        assertEquals("too_many", json(send("PUT", "api/v1/me/profile", body("support" to List(5) { entries[0] }), alice)).str("error"))
        assertEquals(200, send("PUT", "api/v1/me/profile", body("support" to entries), alice).statusCode())
        val shown = entryOf(id)!!["support"] as List<*>
        assertEquals(listOf("WeChat Pay", "USDT (TRC20)", "Ko-fi"), shown.map { (it as Map<*, *>)["label"] })
        assertEquals(code.str("url"), (shown[0] as Map<*, *>)["url"])
        // (Apps before support entries see the page as their tip link.)
        assertEquals("https://ko-fi.com/alice", entryOf(id)!!["tip"])
        assertEquals(3, json(send("GET", "api/v1/me", session = alice)).list("support").size)
        // The web names a code's service in the page's language, as the app does (typed "WeChat Pay": 微信支付, 위챗페이).
        assertTrue(String(send("GET", "user/alice", language = "zh-CN").body()).contains("<span class=\"headline\">微信支付</span>"))
        assertTrue(String(send("GET", "user/alice", language = "ko").body()).contains("<span class=\"headline\">위챗페이</span>"))
        assertTrue(json(send("GET", "api/v1/me", session = bob)).list("support").isEmpty())
        // Such an app changing its link keeps the other entries.
        send("PUT", "api/v1/me/profile", body("tip" to "https://example.com/a"), alice)
        assertEquals(listOf("code", "address", "page"), (entryOf(id)!!["support"] as List<*>).map { (it as Map<*, *>)["kind"] })

        // A code no profile shows is deleted once a day old; one shown stays.
        val unused = json(send("POST", "api/v1/me/codes", png(128), bob, "image/png")).str("id")
        server.pruneFiles(System.currentTimeMillis() + 2 * 86_400_000L)
        assertFalse(File(dir, "files/code-$unused.png").exists())
        assertTrue(File(dir, "files/code-$codeId.png").exists())
        send("PUT", "api/v1/me/profile", body("support" to emptyList<Any>()), alice)
        assertEquals(null, entryOf(id)!!["support"])
        server.pruneFiles(System.currentTimeMillis() + 2 * 86_400_000L)
        assertFalse(File(dir, "files/code-$codeId.png").exists())
    }

    @Test
    fun aFullCatalogTakesNoLibraryMadePublicEither() {
        server.stop()
        val port = ServerSocket(0).use { it.localPort }
        base = "http://127.0.0.1:$port/"
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = base, mockGithub = true), Store(dir), catalogFull = 0).also { it.start() }
        val alice = signIn("alice")
        val zip = library("Mine only")
        fun post(query: String, body: ByteArray) = send("POST", "api/v1/libraries?$query", body, alice, "application/zip")
        val id = json(post("private=1", zip)).obj("library")!!.str("id")
        // The same zip, a new version or the switch: each would put it in the catalog.
        val next = library("Mine only, second")
        for (r in listOf(post("private=0", zip), post("replace=$id&private=0", next), send("PUT", "api/v1/libraries/$id/visibility", body("private" to false), alice), post("private=0", next))) {
            assertEquals("server_full", json(r).str("error"))
            assertEquals(507, r.statusCode())
        }
        assertEquals(null, entryOf(id))
        // Still private, a new version is taken.
        assertEquals(true, json(post("replace=$id&private=1", next)).obj("library")!!["private"])
    }

    /** The server started again on another port, with [most] bytes as what an app reads of the catalog. */
    private fun restartWithAtMost(most: Int) {
        server.stop()
        val port = nextPort()
        base = "http://127.0.0.1:$port/"
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = base, mockGithub = true), Store(dir), catalogMost = most).also { it.start() }
    }

    @Test
    fun aNewVersionCantTakeTheCatalogPastWhatAppsRead() {
        val alice = signIn("alice")
        fun version(n: String, description: String) = zip(mapOf("hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Long", "license" to "CC0 1.0",
            "version" to n, "description" to description)).toByteArray(), "com.a/icon.png" to png(64), "com.v${n.replace('.', '_')}/icon.png" to png(64)))
        fun post(query: String, body: ByteArray) = send("POST", "api/v1/libraries?$query", body, alice, "application/zip")
        val id = json(post("", version("1.0", "x".repeat(200)))).obj("library")!!.str("id")
        restartWithAtMost(send("GET", "api/v1/catalog").body().size + 100)
        // (The two versions differ in their icons as well: the catalog has room for that, not for 200 characters more.)
        val refused = post("replace=$id", version("1.1", "x".repeat(400)))
        assertEquals("server_full", json(refused).str("error"))
        assertEquals(507, refused.statusCode())
        assertEquals("1.0", entryOf(id)!!["version"])
        // A version that says as much as before, or less, is taken, also in a catalog past its size; so is a private one.
        assertEquals(201, post("replace=$id", version("1.2", "x".repeat(200))).statusCode())
        restartWithAtMost(0)
        assertEquals(201, post("replace=$id", version("1.3", "x".repeat(100))).statusCode())
        assertEquals("1.3", entryOf(id)!!["version"])
        assertEquals(201, post("replace=$id&private=1", version("1.4", "x".repeat(400))).statusCode())
        assertEquals(201, post("replace=$id", version("1.5", "x".repeat(500))).statusCode())
    }

    @Test
    fun theListOfAppsStaysWithinWhatAppsReadWhateverIsUploaded() {
        val alice = signIn("alice")
        val picture = png(64)
        fun add(name: String, icons: List<String>) = json(send("POST", "api/v1/libraries",
            zip(mapOf("hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0")).toByteArray()) + icons.associate { "$it/icon.png" to picture }),
            alice, "application/zip")).obj("library")!!.str("sha256")
        val huge = add("Huge", (1..300).map { "com." + "a".repeat(200) + it })
        val small = add("Small", (1..150).map { "com.example.app$it" })
        val other = add("Other", (100..220).map { "com.example.app$it" })
        fun shown(): Map<String, Set<String>> = json(send("GET", "api/v1/apps")).let { o ->
            val packages = o.list("packages")
            o.obj("libraries")!!.mapValues { (_, places) -> (places as List<*>).map { packages[(it as Number).toInt()] as String }.toSet() }
        }
        val all = shown()
        assertEquals(setOf(huge, small, other), all.keys)
        val whole = send("GET", "api/v1/apps").body().size
        // Too much with the huge one: it alone is left out, and the others' apps are as before.
        restartWithAtMost(whole - 1)
        assertEquals(all - huge, shown())
        assertTrue(send("GET", "api/v1/apps").body().size < whole)
        // Room for one library, for all, for none: never past the limit.
        for (most in listOf(0, 100, 3_000, 5_000, 6_000, 20_000, whole + 2_000)) {
            restartWithAtMost(most)
            val size = send("GET", "api/v1/apps").body().size
            assertTrue("$most: $size", size <= maxOf(most, 64))
            assertTrue(shown().all { (sha, apps) -> apps == all[sha] })
        }
        assertEquals(all, shown())
    }

    @Test
    fun privateLibrariesAreTheUploadersAloneAndExpire() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val zip = library("Mine only")
        val e = json(send("POST", "api/v1/libraries?private=1", zip, alice, "application/zip")).obj("library")!!
        val id = e.str("id")
        assertEquals(true, e["private"])
        assertTrue(e.long("expires") > System.currentTimeMillis() + 29 * 86_400_000L)
        // Not in the catalog, not to like, keep or report; in the uploader's own list.
        assertEquals(null, entryOf(id))
        assertEquals(404, send("PUT", "api/v1/libraries/$id/like", ByteArray(0), bob).statusCode())
        assertEquals(404, send("PUT", "api/v1/libraries/$id/favorite", ByteArray(0), bob).statusCode())
        assertEquals(404, send("POST", "api/v1/libraries/$id/report", body("reason" to "other", "note" to ""), bob).statusCode())
        assertEquals(listOf(id), json(send("GET", "api/v1/me", session = alice)).list("libraries").map { (it as Map<*, *>)["id"] })
        assertEquals(30L, json(send("GET", "api/v1/me", session = alice)).long("privateDays"))
        // Nothing of theirs public: not among the authors, listed or searched, in the app or on the web.
        assertTrue(json(send("GET", "api/v1/authors")).list("authors").isEmpty())
        assertTrue(json(send("GET", "api/v1/authors?q=alice")).list("authors").isEmpty())
        assertFalse(String(send("GET", "authors?q=alice").body()).contains("user/alice"))
        // Its files: its uploader's alone, even for someone who knows their names.
        assertEquals(200, send("GET", "files/${sha(zip)}.zip", session = alice).statusCode())
        assertEquals(404, send("GET", "files/${sha(zip)}.zip", session = bob).statusCode())
        assertEquals(404, send("GET", "files/${sha(zip)}-0.png").statusCode())

        // Only the uploader changes who sees it.
        assertEquals(403, send("PUT", "api/v1/libraries/$id/visibility", body("private" to false), bob).statusCode())
        assertEquals(false, json(send("PUT", "api/v1/libraries/$id/visibility", body("private" to false), alice)).obj("library")!!["private"])
        assertTrue(entryOf(id) != null)
        // The same zip again, asked private: hidden again (nothing else changes).
        assertEquals(id, json(send("POST", "api/v1/libraries?private=1", zip, alice, "application/zip")).obj("library")!!.str("id"))
        assertEquals(null, entryOf(id))

        // Its days over: deleted with its files.
        server.purgeDue(System.currentTimeMillis() + 31 * 86_400_000L)
        assertTrue(json(send("GET", "api/v1/me", session = alice)).list("libraries").isEmpty())
        assertFalse(File(dir, "files/${sha(zip)}.zip").exists())
        // A public one stays.
        val pub = json(send("POST", "api/v1/libraries", library("Everyone's"), alice, "application/zip")).obj("library")!!.str("id")
        server.purgeDue(System.currentTimeMillis() + 40 * 86_400_000L)
        assertTrue(entryOf(pub) != null)
    }

    @Test
    fun privateTimeAddsUpOverALibrarysLife() {
        val day = 86_400_000L
        val t = 1_000_000_000_000L
        val lib = Library("id", "alice", 1, "N", "", "", emptyMap(), "CC0-1.0", null, "1.0", 1, 0, 1, "s".repeat(64), emptyList(), created = t, updated = t)
        // New and private: all its days.
        val a = withVisibility(lib, null, true, 30, t)
        assertEquals(t + 30 * day, a.expires)
        // Public after 20 days, private again 5 days later: 10 days left, not 30.
        val b = withVisibility(a, a, false, 30, t + 20 * day)
        assertEquals(listOf(false, 0L, 20 * day), listOf(b.private, b.expires, b.privateUsed))
        val c = withVisibility(b, b, true, 30, t + 25 * day)
        assertEquals(t + 35 * day, c.expires)
        // A new version of a private library keeps its time.
        assertEquals(c.expires, withVisibility(lib.copy(version = "2.0"), c, true, 30, t + 30 * day).expires)
        // All of it used: not made private again.
        val d = withVisibility(c, c, false, 30, t + 35 * day)
        assertEquals(30 * day, d.privateUsed)
        val refused = runCatching { withVisibility(d, d, true, 30, t + 40 * day) }.exceptionOrNull()
        assertEquals("private_used_up", (refused as Rejected).code)
        // A library made private before this was kept counts nothing for that time.
        val old = lib.copy(private = true, expires = t + 7 * day)
        assertEquals(0L, withVisibility(old, old, false, 30, t + 3 * day).privateUsed)
    }

    @Test
    fun deletedLibrariesAreKeptForAdminsAMonth() {
        val alice = signIn("alice")
        val admin = signIn("admin")
        val zip = library("Gone soon")
        val id = json(send("POST", "api/v1/libraries", zip, alice, "application/zip")).obj("library")!!.str("id")
        assertEquals(204, send("DELETE", "api/v1/libraries/$id", session = alice).statusCode())
        // Not served any more, to anyone, from the files.
        assertEquals(404, send("GET", "files/${sha(zip)}.zip", session = alice).statusCode())
        assertFalse(File(dir, "files/${sha(zip)}.zip").exists())
        // Admins see it and can fetch it; its uploader and others cannot; nor does it count towards the uploader's space.
        assertEquals(403, send("GET", "api/v1/admin/kept", session = alice).statusCode())
        assertEquals(403, send("GET", "api/v1/admin/kept/${sha(zip)}.zip", session = alice).statusCode())
        val kept = json(send("GET", "api/v1/admin/kept", session = admin)).list("kept").map { it as Map<*, *> }
        assertEquals(listOf(id to "deleted"), kept.map { it["library"] to it["why"] })
        val got = send("GET", "api/v1/admin/kept/${sha(zip)}.zip", session = admin)
        assertEquals(200, got.statusCode())
        assertTrue(got.body().contentEquals(zip))
        assertEquals(0L, json(send("GET", "api/v1/me", session = alice)).long("used"))
        assertEquals(404, send("GET", "api/v1/admin/kept/${"0".repeat(64)}.zip", session = admin).statusCode())
        // A replaced version too.
        val v1 = library("Versions")
        val vid = json(send("POST", "api/v1/libraries", v1, alice, "application/zip")).obj("library")!!.str("id")
        assertEquals(201, send("POST", "api/v1/libraries?replace=$vid", library("Versions", extra = mapOf("com.c/icon.png" to png(64))), alice, "application/zip").statusCode())
        assertTrue(File(dir, "kept/${sha(v1)}.zip").exists())
        // Kept after a restart; gone a month later.
        restart()
        server.purgeDue(System.currentTimeMillis() + 20 * 86_400_000L)
        assertTrue(File(dir, "kept/${sha(zip)}.zip").exists())
        server.purgeDue(System.currentTimeMillis() + 31 * 86_400_000L)
        assertFalse(File(dir, "kept/${sha(zip)}.zip").exists() || File(dir, "kept/${sha(v1)}.zip").exists())
    }

    @Test
    fun webPagesShowTheCatalogAndEachLibrary() {
        val alice = signIn("alice")
        val shown = json(send("POST", "api/v1/libraries", library("Sea <Salt>"), alice, "application/zip")).obj("library")!!
        json(send("POST", "api/v1/libraries?private=1", library("Hidden one"), alice, "application/zip"))
        val code = json(send("POST", "api/v1/me/codes", png(128), alice, "image/png")).str("id")
        send("PUT", "api/v1/me/profile", body("support" to listOf(
            mapOf("kind" to "page", "label" to "Ko-fi", "value" to "https://ko-fi.com/alice"),
            mapOf("kind" to "code", "label" to "WeChat Pay", "value" to code),
        )), alice)

        // The catalog: public libraries only, names escaped, in the browser's language; no script but the site's own.
        val page = send("GET", "", language = "zh-CN,zh;q=0.9")
        assertEquals(200, page.statusCode())
        val html = String(page.body())
        assertTrue(html.contains("Sea &lt;Salt&gt;"))
        assertFalse(html.contains("Sea <Salt>") || html.contains("Hidden one"))
        assertEquals(1, html.split("<script").size - 1)
        assertTrue(Regex("<script src=\"[^\"]*/web\\.js\\?v=[0-9a-f]{12}\" defer></script>").containsMatchIn(html))
        assertTrue(html.contains("lang=\"zh-CN\"") && html.contains("社区图标库"))
        val csp = page.headers().firstValue("Content-Security-Policy").orElse("")
        assertTrue(csp.contains("default-src 'none'") && !csp.contains("unsafe"))
        // Searching, as the app does; nothing found says so.
        assertTrue(String(send("GET", "?q=salt").body()).contains("library/${shown.str("id")}"))
        assertFalse(String(send("GET", "?q=nothing-like-it").body()).contains("library/${shown.str("id")}"))
        assertEquals(200, send("GET", "?sort=likes&q=%3Cscript%3E").statusCode())
        assertFalse(String(send("GET", "?q=%3Cscript%3E").body()).contains("<script>"))

        // A library's page: download, details, the uploader's ways to be supported (the code as its picture).
        val lib = String(send("GET", "library/${shown.str("id")}", language = "en", cookie = webSignIn("bob", "/")).body())
        assertTrue(lib.contains("files/${shown.str("sha256")}.zip"))
        assertTrue(lib.contains("https://ko-fi.com/alice") && lib.contains("files/code-$code.png") && lib.contains("WeChat Pay"))
        assertTrue(lib.contains("CC BY 4.0"))
        // Private, unknown or odd ids: not found.
        val hidden = json(send("GET", "api/v1/me", session = alice)).list("libraries").map { it as Map<*, *> }.first { it["private"] == true }["id"]
        assertEquals(404, send("GET", "library/$hidden").statusCode())
        assertEquals(404, send("GET", "library/nope").statusCode())
        assertEquals(404, send("GET", "library/a/b").statusCode())
        // Its stylesheet.
        val css = send("GET", "web.css")
        assertEquals(200, css.statusCode())
        assertTrue(css.headers().firstValue("Content-Type").orElse("").startsWith("text/css"))
    }

    @Test
    fun behindTheLocalProxyLimitsCountPerClient() {
        // (The tests connect from this machine, as Caddy does: the address it adds is the client.)
        val verifier = rnd(48)
        fun start(client: String) = http.send(HttpRequest.newBuilder(URI(base + "api/v1/login"))
            .POST(HttpRequest.BodyPublishers.ofByteArray(body("challenge" to Server.challengeOf(verifier), "app" to APP)))
            .header("Content-Type", "application/json").header("X-Forwarded-For", client).build(), HttpResponse.BodyHandlers.ofByteArray()).statusCode()
        repeat(30) { assertEquals(200, start("203.0.113.7")) }
        assertEquals(429, start("203.0.113.7"))
        // Another client is not held up by the first one's limit.
        assertEquals(200, start("198.51.100.2"))
        // An IPv6 client is its /64 (one household or server holds a whole one): the next address in it is held up too.
        repeat(30) { assertEquals(200, start("2001:db8:1:2::1")) }
        assertEquals(429, start("2001:db8:1:2::ffff"))
        assertEquals(200, start("2001:db8:1:3::1"))
        // Signing in on the web counts apart from the app's sign-ins: the address held up above still may.
        val web = http.send(HttpRequest.newBuilder(URI(base + "sign-in")).header("X-Forwarded-For", "203.0.113.7").build(), HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(303, web.statusCode())
    }

    @Test
    fun ownershipFollowsTheGitHubUserNumberAndUpdatesKeepModeration() {
        val alice = signIn("alice")
        fun lib(name: String, version: String) = zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0", "version" to version)).toByteArray(),
            "com.a/monochrome.png" to png(64)))
        val id = json(send("POST", "api/v1/libraries", lib("Versioned", "1.0"), alice, "application/zip")).obj("library")!!.str("id")
        // A new version must say so.
        assertEquals("version_not_higher", json(send("POST", "api/v1/libraries?replace=$id", lib("Versioned again", "1.0"), alice, "application/zip")).str("error"))
        assertEquals(201, send("POST", "api/v1/libraries?replace=$id", lib("Versioned", "1.1"), alice, "application/zip").statusCode())
        // Hidden by an admin: a new version stays hidden.
        val admin = signIn("admin")
        send("POST", "api/v1/admin/libraries/$id", body("action" to "hide"), admin)
        assertEquals(201, send("POST", "api/v1/libraries?replace=$id", lib("Versioned", "1.2"), alice, "application/zip").statusCode())
        assertEquals(null, entryOf(id))
        // An account being deleted uploads nothing.
        send("DELETE", "api/v1/me", session = alice)
        assertEquals("account_deleting", json(send("POST", "api/v1/libraries", lib("Late", "1.0"), alice, "application/zip")).str("error"))
    }

    /** A PNG tEXt chunk (CRC included). */
    private fun textChunk(key: String, text: String): ByteArray {
        val data = "tEXt".toByteArray() + key.toByteArray() + byteArrayOf(0) + text.toByteArray()
        val crc = java.util.zip.CRC32().apply { update(data) }.value
        return java.nio.ByteBuffer.allocate(4).putInt(data.size - 4).array() + data + java.nio.ByteBuffer.allocate(4).putInt(crc.toInt()).array()
    }

    @Test
    fun deletingAnAccountCanBeTakenBackThenPurges() {
        val alice = signIn("alice")
        val other = signIn("alice")
        val bob = signIn("bob")
        val zip = library("Alice's")
        val mine = json(send("POST", "api/v1/libraries", zip, alice, "application/zip")).obj("library")!!.str("id")
        val bobs = json(send("POST", "api/v1/libraries", library("Bob's"), bob, "application/zip")).obj("library")!!.str("id")
        send("PUT", "api/v1/libraries/$mine/like", ByteArray(0), bob)
        send("PUT", "api/v1/libraries/$bobs/like", ByteArray(0), alice)
        send("PUT", "api/v1/libraries/$bobs/favorite", ByteArray(0), alice)
        send("POST", "api/v1/libraries/$bobs/report", body("reason" to "broken", "note" to ""), alice)

        // Asked: hidden at once, other sessions end, this one stays to take it back.
        val at = json(send("DELETE", "api/v1/me", session = alice)).long("deleteAt")
        assertTrue(at > System.currentTimeMillis() + 13 * 86_400_000L)
        assertEquals(null, entryOf(mine))
        assertEquals(401, send("GET", "api/v1/me", session = other).statusCode())
        assertEquals(at, json(send("GET", "api/v1/me", session = alice)).long("deleteAt"))
        assertEquals(204, send("POST", "api/v1/me/restore", ByteArray(0), alice).statusCode())
        assertTrue(entryOf(mine) != null)

        // Signing in again also takes it back.
        send("DELETE", "api/v1/me", session = alice)
        val again = signIn("alice")
        assertEquals(0L, json(send("GET", "api/v1/me", session = again)).long("deleteAt"))
        assertTrue(entryOf(mine) != null)

        // Due: everything about the account goes; its report stays, no longer saying who made it.
        send("DELETE", "api/v1/me", session = again)
        server.purgeDue(System.currentTimeMillis() + 15 * 86_400_000L)
        assertEquals(null, entryOf(mine))
        assertFalse(File(dir, "files/${sha(zip)}.zip").exists())
        assertEquals(0L, entryOf(bobs)!!["likes"])
        assertEquals(401, send("GET", "api/v1/me", session = again).statusCode())
        val admin = signIn("admin")
        val reports = json(send("GET", "api/v1/admin/reports", session = admin)).list("reports").map { it as Map<*, *> }
        // (Who reported is never said to admins either.)
        assertEquals(listOf(false), reports.map { it.containsKey("by") })
        val kept = Json.obj(File(dir, "state.json").readBytes())!!.list("reports").map { it as Map<*, *> }
        assertEquals(listOf(""), kept.map { it["by"] })
        // A new sign-in starts a new, empty account.
        val fresh = signIn("alice")
        val me = json(send("GET", "api/v1/me", session = fresh))
        assertTrue(me.list("libraries").isEmpty() && me.list("favorites").isEmpty() && me.list("liked").isEmpty())
    }

    @Test
    fun exportHoldsEverythingAboutTheUserAndNoSecrets() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val bobs = json(send("POST", "api/v1/libraries", library("Bob's"), bob, "application/zip")).obj("library")!!.str("id")
        json(send("POST", "api/v1/libraries", library("Alice's"), alice, "application/zip"))
        send("PUT", "api/v1/libraries/$bobs/like", ByteArray(0), alice)
        send("PUT", "api/v1/libraries/$bobs/favorite", ByteArray(0), alice)
        send("PUT", "api/v1/me/profile", body("tip" to "https://example.com/tip"), alice)
        val r = send("GET", "api/v1/me/export", session = alice)
        assertEquals(200, r.statusCode())
        val e = json(r)
        assertEquals("alice", e.obj("account")!!.str("login"))
        assertEquals("https://example.com/tip", (e.obj("profile")!!.list("support").single() as Map<*, *>)["value"])
        assertEquals(1, e.list("libraries").size)
        assertEquals(listOf(bobs), e.list("liked"))
        assertEquals(listOf(bobs), e.list("favorites"))
        assertFalse(String(r.body()).contains(alice))
        assertFalse(String(r.body()).contains(Store.hash(alice)))
    }

    @Test
    fun privacyPageIsServedWithThisServersDetails() {
        val r = send("GET", "privacy")
        assertEquals(200, r.statusCode())
        val html = String(r.body())
        assertTrue(html.contains("<h1>"))
        assertTrue(html.contains(base))
        assertFalse(html.contains("{operator}") || html.contains("{contact}") || html.contains("{deleteDays}") || html.contains("{privateDays}"))
        // (The repository's language line is left out: its links lead nowhere here.)
        assertFalse(html.contains("PRIVACY.zh-Hans.md") || html.contains("PRIVACY.zh-Hant.md"))
        assertFalse(String(send("GET", "rules?lang=ja").body()).contains("RULES.zh-Hans.md"))
        assertEquals(base + "privacy", json(send("GET", "api/v1/catalog")).str("privacy"))
    }

    @Test
    fun hostileRequestsAreRefusedNotServerErrors() {
        // A malformed %-escape in a query or a form body.
        // (Sent over a plain socket: an HTTP client refuses to send a malformed address.)
        assertEquals(400, rawStatus("GET /login/callback?state=%zz&code=1 HTTP/1.1"))
        assertEquals(400, send("POST", "mock/github/login/oauth/access_token", "code=%".toByteArray(), type = "application/x-www-form-urlencoded").statusCode())
        // Paths that try to leave the files folder, or smuggle a line break.
        assertEquals(404, send("GET", "files/..%2F..%2Fstate.json").statusCode())
        assertEquals(404, send("GET", "files/%0Aabc").statusCode())
        // The development sign-in page goes back to this server's callback only.
        assertEquals(400, send("GET", "mock/github/approve?user=a&state=s&redirect_uri=" +
            java.net.URLEncoder.encode(base + "login/callback\r\nSet-Cookie: x=1", Charsets.UTF_8)).statusCode())
        assertEquals(400, send("GET", "mock/github/approve?user=a&state=s&redirect_uri=" +
            java.net.URLEncoder.encode(base + "evil", Charsets.UTF_8)).statusCode())
        // Markup in a library's text is escaped wherever the server writes HTML; JSON escapes it as text.
        val page = String(send("GET", "login/%3Cscript%3E").body())
        assertFalse(page.contains("<script>"))
    }

    @Test
    fun pagesFollowTheBrowsersLanguage() {
        val m = Messages.load()
        assertEquals("en", m.pick(null))
        assertEquals("ja", m.pick("ja-JP,ja;q=0.9,en;q=0.8"))
        assertEquals("zh-TW", m.pick("zh-Hant-TW"))
        assertEquals("zh-HK", m.pick("zh-HK"))
        assertEquals("zh-CN", m.pick("zh"))
        assertEquals("zh-CN", m.pick("zh-Hans-TW,zh-TW;q=0.9"))
        assertEquals("zh-CN", m.pick("zh-Hans-HK"))
        assertEquals("zh-HK", m.pick("zh-Hant-HK"))
        assertEquals("ja", m.pick("xx;q=1, ja;q=0.5"))
        assertEquals("ja", m.pick("en;q=0.1, ja"))
        assertEquals("en-GB", m.pick("en-GB"))
        assertEquals("en", m.pick("en-AU,en;q=0.9"))
        // Junk, weights of zero or nonsense, and very long headers fall back without trouble.
        assertEquals("en", m.pick("ja;q=0, ;;, <script>, " + "x".repeat(5000)))
        assertEquals("en", m.pick("ja;q=abc"))
        // The pages: the browser's language, marked as such, and escaped like any text.
        val r = send("GET", "login/nope", language = "ja")
        assertEquals(410, r.statusCode())
        val page = String(r.body())
        assertTrue(page.contains(m.text("ja", "srv_expired")))
        assertTrue(page.contains("lang=\"ja\""))
        assertEquals("Accept-Language, Cookie", r.headers().firstValue("Vary").orElse(""))
        // (The language chosen on the site wins over the browser's.)
        assertTrue(String(send("GET", "login/nope", language = "ja", cookie = "ht_lang=de").body()).contains(m.text("de", "srv_expired")))
        assertTrue(String(send("GET", "login/nope", language = "zh-CN").body()).contains(m.text("zh-CN", "srv_expired")))
        assertTrue(String(send("GET", "", language = "zh-TW").body()).contains(m.text("zh-TW", "community_privacy")))
        // The privacy policy in the browser's language (Chinese, Japanese, else English), the others a link away.
        val zh = String(send("GET", "privacy", language = "zh-CN").body())
        val ja = String(send("GET", "privacy", language = "ja").body())
        val en = String(send("GET", "privacy", language = "de").body())
        assertTrue(zh.contains("HomeTint 隐私政策") && !zh.contains("HomeTint Privacy Policy") && zh.contains("privacy?lang=ja"))
        assertTrue(ja.contains("HomeTint プライバシーポリシー") && !ja.contains("{contact}") && ja.contains("privacy?lang=en"))
        assertTrue(en.contains("HomeTint Privacy Policy") && !en.contains("HomeTint 隐私政策"))
        assertTrue(String(send("GET", "privacy?lang=ja", language = "en").body()).contains("HomeTint プライバシーポリシー"))
        for (l in listOf("zh-TW", "zh-HK")) assertTrue(String(send("GET", "privacy", language = l).body()).contains("HomeTint 隱私政策"))
        assertTrue(String(send("GET", "rules", language = "zh-HK").body()).contains("HomeTint 使用政策"))
    }

    /** The status a request line gets, sent as it is. */
    private fun rawStatus(requestLine: String): Int {
        val u = URI(base)
        java.net.Socket(u.host, u.port).use { sock ->
            sock.soTimeout = 5000
            sock.getOutputStream().write("$requestLine\r\nHost: ${u.host}\r\nConnection: close\r\n\r\n".toByteArray())
            val status = sock.getInputStream().bufferedReader().readLine().orEmpty()
            return status.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
        }
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test
    fun takeDownsAppealOnceAndRepeatedViolationsBanTheAccount() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val admin = signIn("admin")
        fun up(name: String, extra: String = "") = json(send("POST", "api/v1/libraries", zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0")).toByteArray(),
            "com.a$extra/monochrome.png" to png(64))), alice, "application/zip")).obj("library")!!.str("id")
        fun mine() = json(send("GET", "api/v1/me", session = alice))
        fun decisions() = mine().list("decisions").map { it as Map<*, *> }
        fun admin(path: String, vararg pairs: Pair<String, Any?>) = send("POST", "api/v1/admin/$path", body(*pairs), admin).statusCode()
        fun listed() = json(send("GET", "api/v1/catalog")).list("libraries").map { (it as Map<*, *>)["id"] }

        // Taken down by an admin (not by reports alone): its uploader sees which rule and may appeal, once.
        val first = up("First", "1")
        assertEquals(403, send("POST", "api/v1/admin/libraries/$first", body("action" to "ban", "rule" to "copyright"), bob).statusCode())
        assertEquals(400, admin("libraries/$first", "action" to "ban", "rule" to "made-up"))
        assertEquals(204, admin("libraries/$first", "action" to "ban", "rule" to "copyright", "note" to "Not yours"))
        assertFalse(first in listed())
        val d = decisions().single()
        assertEquals("library", d["kind"]); assertEquals("Not yours", d["note"]); assertEquals(true, d["canAppeal"])
        // (The page is told that the policy was broken, not which part: that is in the export of one's data.)
        assertFalse(d.containsKey("rule"))
        assertEquals("copyright", (json(send("GET", "api/v1/me/export", session = alice)).list("decisions").single() as Map<*, *>)["rule"])
        assertEquals(true, mine()["warned"]); assertEquals(false, mine()["banned"])
        val id = d["id"] as String
        assertEquals(404, send("POST", "api/v1/decisions/$id/appeal", body("text" to "mine"), bob).statusCode())
        assertEquals(400, send("POST", "api/v1/decisions/$id/appeal", body("text" to " "), alice).statusCode())
        assertEquals(204, send("POST", "api/v1/decisions/$id/appeal", body("text" to "I drew these"), alice).statusCode())
        assertEquals(409, send("POST", "api/v1/decisions/$id/appeal", body("text" to "again"), alice).statusCode())
        val queue = json(send("GET", "api/v1/admin/queue", session = admin))
        assertEquals(id, (queue.list("appeals").single() as Map<*, *>)["id"])
        assertEquals(403, send("GET", "api/v1/admin/queue", session = alice).statusCode())
        // The answer is final; an admin may still put an error right later.
        assertEquals(204, admin("decisions/$id", "action" to "uphold", "answer" to "Checked"))
        assertEquals("upheld", decisions().single()["status"]); assertEquals(false, decisions().single()["canAppeal"])
        assertEquals(409, admin("decisions/$id", "action" to "uphold"))
        assertEquals(409, send("POST", "api/v1/decisions/$id/appeal", body("text" to "please"), alice).statusCode())
        assertEquals(204, admin("decisions/$id", "action" to "overturn", "answer" to "Licence found"))
        assertTrue(first in listed())

        // Several take-downs within a year put the account before an admin (how many is not said to the user).
        listOf("A", "B", "C").forEach { n -> assertEquals(204, admin("libraries/${up(n, n)}", "action" to "ban", "rule" to "inappropriate")) }
        assertEquals(alice.let { "alice" }, (json(send("GET", "api/v1/admin/queue", session = admin)).list("accounts").single() as Map<*, *>)["login"])
        assertFalse(mine().toString().contains("strike"))
        val aliceId = (json(send("GET", "api/v1/admin/queue", session = admin)).list("accounts").single() as Map<*, *>)["user"]
        assertEquals(204, admin("users/$aliceId", "action" to "ban", "rule" to "repeated", "note" to "Three take-downs"))
        assertEquals(true, mine()["banned"])
        // Banned: no uploads, likes or reports; the rest of their libraries leave the catalog; reading, export and appeal stay.
        assertFalse(first in listed())
        assertEquals("banned", json(send("POST", "api/v1/libraries", library("Late"), alice, "application/zip")).str("error"))
        assertEquals(403, send("POST", "api/v1/libraries/x/report", body("reason" to "other"), alice).statusCode())
        assertEquals(200, send("GET", "api/v1/me/export", session = alice).statusCode())
        val ban = decisions().last { it["kind"] == "account" }
        assertFalse(ban.containsKey("rule"))
        assertEquals(204, send("POST", "api/v1/decisions/${ban["id"]}/appeal", body("text" to "Sorry"), alice).statusCode())
        assertEquals(204, admin("decisions/${ban["id"]}", "action" to "uphold", "answer" to "Final"))
        // A banned account deleted and signed into again is still banned (the ban's rule and dates are kept a year).
        assertEquals(200, send("DELETE", "api/v1/me", session = alice).statusCode())
        server.purgeDue(System.currentTimeMillis() + 30 * 86_400_000L)
        val again = signIn("alice")
        val back = json(send("GET", "api/v1/me", session = again))
        assertEquals(true, back["banned"])
        assertEquals(listOf("account"), back.list("decisions").map { (it as Map<*, *>)["kind"] })
        assertEquals("", (back.list("decisions").single() as Map<*, *>)["note"])
    }

    @Test
    fun moderationOnTheWebPages() {
        val alice = webSignIn("alice")
        val admin = webSignIn("admin", "/")
        // The rules, in the reader's language; the admin page only for admins.
        assertTrue(String(send("GET", "rules", language = "zh-CN").body()).contains("HomeTint 使用政策"))
        assertTrue(String(send("GET", "rules?lang=ja").body()).contains("rules?lang=en"))
        assertEquals(404, send("GET", "admin", cookie = alice).statusCode())
        assertEquals(303, send("GET", "admin").statusCode())
        val token = Regex("data-token=\"([0-9a-f]+)\"").find(String(send("GET", "me", cookie = alice).body()))!!.groupValues[1]
        val up = send("POST", "web/upload?token=$token", zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Web mod", "license" to "CC0 1.0")).toByteArray(),
            "com.a/monochrome.png" to png(64))), type = "application/zip", cookie = alice)
        val id = json(up).obj("library")!!.str("id")
        // An admin hides it, then takes it down from the page (the form's token is the admin's own).
        assertEquals(204, send("POST", "api/v1/admin/libraries/$id", body("action" to "hide"), signIn("admin")).statusCode())
        val page = String(send("GET", "admin", cookie = admin).body())
        assertTrue(page.contains("Web mod") && page.contains("web/admin-ban/$id"))
        val adminToken = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(page)!!.groupValues[1]
        assertEquals(403, post("web/admin-ban/$id", mapOf("token" to token, "rule" to "other"), alice).statusCode())
        assertEquals(303, post("web/admin-ban/$id", mapOf("token" to adminToken, "rule" to "broken", "note" to "Empty", "back" to "/admin"), admin).statusCode())
        // Its uploader reads why and appeals once from "mine".
        val mine = String(send("GET", "me", cookie = alice).body())
        assertTrue(mine.contains("Web mod") && mine.contains("Empty") && mine.contains("web/appeal/"))
        val decision = Regex("web/appeal/([0-9a-z]+)").find(mine)!!.groupValues[1]
        assertEquals(303, post("web/appeal/$decision", mapOf("token" to token, "text" to "It works\non my phone", "back" to "/me"), alice).statusCode())
        assertEquals(409, post("web/appeal/$decision", mapOf("token" to token, "text" to "again"), alice).statusCode())
        val after = String(send("GET", "me", cookie = alice).body())
        assertTrue(after.contains("It works<br>on my phone") && !after.contains("web/appeal/"))
        // A signed-in visitor reports from the library's page; an admin sees it listed before it is hidden, and what was decided.
        val bob = webSignIn("bob", "/")
        val other = json(send("POST", "web/upload?token=$token", zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Second one", "license" to "CC0 1.0")).toByteArray(),
            "com.b/monochrome.png" to png(64))), type = "application/zip", cookie = alice)).obj("library")!!.str("id")
        // (Sent while a take-down of hers stands: it waits for an admin, who shows it.)
        assertTrue(String(send("GET", "admin", cookie = admin).body()).contains("web/admin-show/$other"))
        assertEquals(204, send("POST", "api/v1/admin/libraries/$other", body("action" to "show"), signIn("admin")).statusCode())
        val libPage = String(send("GET", "library/$other", cookie = bob).body())
        assertTrue(libPage.contains("web/report/$other"))
        assertFalse(String(send("GET", "library/$other", cookie = alice).body()).contains("web/report/"))
        val bobToken = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(libPage)!!.groupValues[1]
        assertEquals(400, post("web/report/$other", mapOf("token" to bobToken, "reason" to "other"), bob).statusCode())
        assertEquals(303, post("web/report/$other", mapOf("token" to bobToken, "reason" to "broken", "note" to "empty", "back" to "/library/$other"), bob).statusCode())
        val lists = String(send("GET", "admin", cookie = admin).body())
        assertTrue(lists.contains("Second one") && lists.contains("web/admin-ban/$other") && lists.contains("Web mod"))
        // The admin answers; the answer is final.
        assertTrue(String(send("GET", "admin", cookie = admin).body()).contains("web/admin-decide/$decision"))
        assertEquals(303, post("web/admin-decide/$decision", mapOf("token" to adminToken, "action" to "uphold", "answer" to "Still empty", "back" to "/admin"), admin).statusCode())
        assertTrue(String(send("GET", "me", cookie = alice).body()).contains("Still empty"))
    }

    @Test
    fun displayNamesAreReportedAndContentTakenDownStaysDown() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val admin = signIn("admin")
        val bytes = library("Named")
        val lib = json(send("POST", "api/v1/libraries", bytes, alice, "application/zip")).obj("library")!!
        assertEquals(200, send("PUT", "api/v1/me/profile", body("name" to "Bad Name"), alice).statusCode())
        fun shown() = (json(send("GET", "api/v1/catalog")).list("libraries").single() as Map<*, *>)["ownerName"]
        fun mine() = json(send("GET", "api/v1/me", session = alice))
        val reason = body("reason" to "inappropriate", "note" to "rude")
        // A name is reported like a library; enough reports that count hide it until an admin looked.
        assertEquals(403, send("POST", "api/v1/users/alice/report", reason, alice).statusCode())
        assertEquals(400, send("POST", "api/v1/users/alice/report", body("reason" to "broken"), bob).statusCode())
        assertEquals(404, send("POST", "api/v1/users/nobody/report", reason, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/users/alice/report", reason, bob).statusCode())
        assertEquals("Bad Name", shown())
        assertEquals(204, send("POST", "api/v1/users/alice/report", reason, carol).statusCode())
        assertEquals(null, shown())
        assertEquals(true, mine()["nameHidden"])
        val queued = json(send("GET", "api/v1/admin/queue", session = admin)).list("names").single() as Map<*, *>
        assertTrue((queued["text"] as String).contains("Bad Name"))
        // Removed by an admin: a decision its user sees, may appeal once; the name is out of sight but kept for them, and
        // shows again as it was if the decision is reversed.
        assertEquals(204, send("POST", "api/v1/admin/users/${queued["user"]}", body("action" to "remove-name", "rule" to "inappropriate"), admin).statusCode())
        assertEquals(null, shown())
        assertEquals("Bad Name", mine()["name"])
        assertEquals(true, mine()["nameHidden"])
        val d = mine().list("decisions").single() as Map<*, *>
        assertEquals("name", d["kind"]); assertEquals("Bad Name", d["name"])
        assertEquals(204, send("POST", "api/v1/decisions/${d["id"]}/appeal", body("text" to "It is my real name"), alice).statusCode())
        assertEquals(204, send("POST", "api/v1/admin/decisions/${d["id"]}", body("action" to "overturn"), admin).statusCode())
        assertEquals("Bad Name", shown())

        // What an admin took down is not accepted again while the decision stands, from its uploader or anyone.
        assertEquals(204, send("POST", "api/v1/admin/libraries/${lib.str("id")}", body("action" to "ban", "rule" to "copyright"), admin).statusCode())
        assertEquals(204, send("DELETE", "api/v1/libraries/${lib.str("id")}", session = alice).statusCode())
        assertEquals("taken_down", json(send("POST", "api/v1/libraries", bytes, alice, "application/zip")).str("error"))
        assertEquals("taken_down", json(send("POST", "api/v1/libraries", bytes, bob, "application/zip")).str("error"))
        // What speaks against an account is for admins only.
        val text = mine().toString()
        assertFalse(text.contains("risk") || text.contains("incident"))
        assertTrue(json(send("GET", "api/v1/me/export", session = alice)).list("incidents").isNotEmpty())
    }

    @Test
    fun dataCentresGetLessAndTheirReportsDontHide() {
        // (This machine's address as a data centre's: the list is read at the first request.)
        File(dir, "networks.txt").writeText("# test\n127.0.0.0/8\n")
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val export = json(send("GET", "api/v1/me/export", session = bob)).obj("account")!!
        assertEquals(true, export["signedInFromDataCentre"])
        val lib = json(send("POST", "api/v1/libraries", library("Scraped"), alice, "application/zip")).obj("library")!!
        // Two reports would hide it (hideAfterReports = 2): not when they come from data centres.
        assertEquals(400, send("POST", "api/v1/libraries/${lib.str("id")}/report", body("reason" to "other"), bob).statusCode())
        val reason = body("reason" to "broken")
        assertEquals(204, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/libraries/${lib.str("id")}/report", reason, carol).statusCode())
        assertEquals(1, json(send("GET", "api/v1/catalog")).list("libraries").size)
        // Signed out, a data centre's address gets a fifth of the day's downloads.
        val url = "files/${lib.str("sha256")}.zip"
        repeat(20) { assertEquals(200, send("GET", url).statusCode()) }
        assertEquals(401, send("GET", url).statusCode())
        assertEquals(200, send("GET", url, session = bob).statusCode())
    }

    @Test
    fun networkListsAreReadAsRanges() {
        val r = Networks.parse(listOf("10.0.0.0/8", "10.1.0.0/16 # inside", "192.0.2.7", "bad", "300.1.1.1/8", "198.51.100.0/24", "198.51.101.0/24"))
        // (Overlapping and adjacent ranges merged.)
        assertEquals(3, r.size / 2)
        val f = File(dir, "n.txt").apply { writeText("10.0.0.0/8\n192.0.2.7\n198.51.100.0/23\n") }
        val n = Networks(f)
        assertTrue(n.hosting("10.200.3.4") && n.hosting("192.0.2.7") && n.hosting("198.51.101.255"))
        assertFalse(n.hosting("192.0.2.8") || n.hosting("11.0.0.0") || n.hosting("2001:db8::1") || n.hosting("not an address"))
    }

    @Test
    fun takeDownsHoldAgainstSlowReplacesDeletionsAndLeaving() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val admin = signIn("admin")
        fun lib(name: String, version: String, extra: String = "") = zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0", "version" to version)).toByteArray(),
            "com.a$extra/monochrome.png" to png(64)))
        fun listed() = json(send("GET", "api/v1/catalog")).list("libraries").map { (it as Map<*, *>)["id"] }
        fun admin(path: String, vararg pairs: Pair<String, Any?>) = send("POST", "api/v1/admin/$path", body(*pairs), admin).statusCode()

        // A note is needed where the rule alone says nothing; an appeal refused is answered.
        val one = lib("One", "1.0")
        val first = json(send("POST", "api/v1/libraries", one, alice, "application/zip")).obj("library")!!.str("id")
        assertEquals(400, admin("libraries/$first", "action" to "ban", "rule" to "other"))
        assertEquals(204, admin("libraries/$first", "action" to "ban", "rule" to "other", "note" to "Advertising"))
        val d = (json(send("GET", "api/v1/me", session = alice)).list("decisions").single() as Map<*, *>)["id"]
        assertEquals(204, send("POST", "api/v1/decisions/$d/appeal", body("text" to "why"), alice).statusCode())
        assertEquals(400, admin("decisions/$d", "action" to "uphold"))
        assertEquals(204, admin("decisions/$d", "action" to "uphold", "answer" to "It is an advert"))
        // A library taken down gets no new version (its decision stays with the content it was about), and that content
        // is still refused from anyone.
        val newer = send("POST", "api/v1/libraries?replace=$first", lib("One", "1.1", "x"), alice, "application/zip")
        assertEquals(403, newer.statusCode())
        assertEquals("taken_down", json(newer).str("error"))
        assertFalse(first in listed())
        assertEquals("taken_down", json(send("POST", "api/v1/libraries", one, bob, "application/zip")).str("error"))
        // (The refused version left nothing behind.)
        assertEquals(1, File(dir, "files").listFiles()!!.count { it.name.endsWith(".zip") })

        // Hidden by reports, deleted by its uploader and sent again: hidden again, for the admin it never reached.
        val bytes = lib("Two", "1.0", "two")
        val second = json(send("POST", "api/v1/libraries", bytes, alice, "application/zip")).obj("library")!!.str("id")
        val reason = body("reason" to "inappropriate")
        send("POST", "api/v1/libraries/$second/report", reason, bob)
        send("POST", "api/v1/libraries/$second/report", reason, carol)
        assertFalse(second in listed())
        assertEquals(204, send("DELETE", "api/v1/libraries/$second", session = alice).statusCode())
        val again = json(send("POST", "api/v1/libraries", bytes, alice, "application/zip")).obj("library")!!
        assertEquals(true, again["hidden"])
        assertFalse(again.str("id") in listed())

        // Leaving and coming back clears nothing: what was taken down still counts, without its texts.
        assertEquals(200, send("DELETE", "api/v1/me", session = alice).statusCode())
        // (Pictures fetched for the sign-ins above are done first: what follows doesn't depend on when they arrive.)
        server.awaitBackground()
        server.purgeDue(System.currentTimeMillis() + 30 * 86_400_000L)
        assertEquals(null, savedProfile("alice"))
        val back = signIn("alice")
        assertTrue(json(send("GET", "api/v1/me", session = back)).list("decisions").isEmpty())
        assertEquals(true, json(send("GET", "api/v1/me", session = back))["warned"])
        assertEquals("taken_down", json(send("POST", "api/v1/libraries", one, back, "application/zip")).str("error"))
    }

    @Test
    fun aChineseNameIsSentAsATranslationToo() {
        val alice = signIn("alice")
        fun sent(name: String, about: String, translations: Map<String, String>): Map<*, *> {
            val bytes = zip(mapOf(
                "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "description" to about, "license" to "CC0 1.0",
                    "translations" to translations.mapValues { (_, n) -> mapOf("name" to n) })).toByteArray(),
                "com.a/monochrome.png" to png(64)))
            assertEquals(201, send("POST", "api/v1/libraries", bytes, alice, "application/zip").statusCode())
            return json(send("GET", "api/v1/catalog")).list("libraries").map { it as Map<*, *> }.single { it["name"] == name }["translations"] as Map<*, *>
        }
        assertEquals(mapOf("name" to "海盐图标", "description" to "蓝色图标"), sent("海盐图标", "蓝色图标", mapOf("zh-TW" to "海鹽圖示", "en" to "Sea Salt"))["zh-CN"])
        assertEquals(mapOf("name" to "珊瑚圖示"), sent("珊瑚圖示", "", mapOf("zh-CN" to "珊瑚图标"))["zh-TW"])
        // Nothing to add: both are there, neither is, or the main name is in another language.
        assertEquals(setOf("zh-CN", "zh-TW"), sent("Shell", "", mapOf("zh-CN" to "贝壳", "zh-TW" to "貝殼")).keys)
        assertEquals(setOf("en"), sent("海星图标", "", mapOf("en" to "Starfish")).keys)
        assertEquals(setOf("zh-TW"), sent("Kelp", "", mapOf("zh-TW" to "海帶")).keys)
    }

    @Test
    fun theStateSurvivesABrokenFileAndTranslationsStayWithinTheCatalogsReach() {
        val alice = signIn("alice")
        val tags = "en fr de es it pt ru ja ko zh ar tr vi id th pl nl sv da fi nb cs hu el he hi bn uk ro bg hr sr sk sl lt lv et fa ms ta".split(' ')
        val many = tags.associateWith { mapOf("name" to "n".repeat(60), "description" to "d".repeat(400)) }
        val bytes = zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Wordy", "license" to "CC0 1.0", "translations" to many)).toByteArray(),
            "com.a/monochrome.png" to png(64)))
        assertEquals(201, send("POST", "api/v1/libraries", bytes, alice, "application/zip").statusCode())
        // (Forty languages of 460 characters would be 18 KB in every app's catalog: the first that fit are kept.)
        val entry = json(send("GET", "api/v1/catalog")).list("libraries").single() as Map<*, *>
        val kept = (entry["translations"] as Map<*, *>).size
        assertTrue(kept in 1..13)
        // The state before the last change is kept as a spare and read when state.json is broken (never an empty start).
        // (The picture fetched after signing in is saved with a state of its own: done first, not between these steps.)
        server.awaitBackground()
        assertTrue(File(dir, "state.json.bak").isFile)
        File(dir, "state.json").writeText("{ broken")
        assertTrue(Store(dir).all().size <= 1)
        File(dir, "state.json.bak").writeText("also broken")
        assertTrue(runCatching { Store(dir) }.isFailure)
    }

    @Test
    fun moderationNumbersComeFromTheServersOwnFileAndAdminPowersNeedAFreshSignIn() {
        val NL = System.lineSeparator()
        val f = File(dir, "moderation.properties").apply { writeText("reviewAt=2" + NL + "weightTakedowns=7" + NL + "adminFreshHours=0" + NL + "hostingShare=0" + NL + "bad=x" + NL) }
        val m = Moderation.load(f)
        assertEquals(2, m.reviewAt); assertEquals(7, m.weightTakedowns); assertEquals(0, m.adminFreshHours)
        // (Out of range: kept sensible.)
        assertEquals(1, m.hostingShare)
        assertEquals(Moderation(), Moderation.load(File(dir, "missing.properties")))
        // An admin whose sign-in is older than the allowed hours keeps the account but not the powers.
        server.stop()
        val port = nextPort()
        val url = "http://127.0.0.1:$port/"
        val strict = Server(ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, admins = setOf("admin"),
            moderation = Moderation(adminFreshHours = 0)), Store(dir))
        strict.start()
        try {
            base = url
            val admin = signIn("admin")
            Thread.sleep(5)
            val queue = send("GET", "api/v1/admin/queue", session = admin)
            assertEquals(403, queue.statusCode())
            assertEquals("admin_reauth", json(queue).str("error"))
            assertEquals(false, json(send("GET", "api/v1/me", session = admin))["admin"])
        } finally {
            strict.stop()
        }
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, admins = setOf("admin")), Store(dir)).also { it.start() }
    }

    @Test
    fun authorsAreFoundRankedFollowedAndSayWhoTheyAre() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val a = json(send("POST", "api/v1/libraries", library("Alpha"), alice, "application/zip")).obj("library")!!
        json(send("POST", "api/v1/libraries", library("Beta"), bob, "application/zip")).obj("library")!!
        // Downloads count once a day for each person, never the uploader's own; signed out by address.
        val url = "files/${a.str("sha256")}.zip"
        repeat(2) { assertEquals(200, send("GET", url, session = bob).statusCode()) }
        assertEquals(200, send("GET", url, session = carol).statusCode())
        assertEquals(200, send("GET", url, session = alice).statusCode())
        assertEquals(200, send("GET", url).statusCode())
        server.flushDownloads()
        assertEquals(3L, (entryOf(a.str("id"))!!["downloads"] as Number).toLong())
        // The authors, ranked and searched.
        val byDownloads = json(send("GET", "api/v1/authors?sort=downloads")).list("authors").map { (it as Map<*, *>)["login"] }
        assertEquals(listOf("alice", "bob"), byDownloads)
        assertEquals(listOf("alice"), json(send("GET", "api/v1/authors?q=ali")).list("authors").map { (it as Map<*, *>)["login"] })
        assertTrue(json(send("GET", "api/v1/authors?q=nobody")).list("authors").isEmpty())
        // Following: someone else with public libraries; whom one follows is one's own to see.
        assertEquals(1, (json(send("PUT", "api/v1/authors/alice/follow", ByteArray(0), bob))["followers"] as Number).toInt())
        assertEquals(403, send("PUT", "api/v1/authors/alice/follow", ByteArray(0), alice).statusCode())
        assertEquals(404, send("PUT", "api/v1/authors/nobody/follow", ByteArray(0), bob).statusCode())
        assertEquals(listOf("alice"), json(send("GET", "api/v1/me", session = bob)).list("following"))
        assertEquals("alice", (json(send("GET", "api/v1/me/export", session = bob)).list("following").single() as Map<*, *>)["login"])
        val page = json(send("GET", "api/v1/authors/alice", session = bob))
        assertEquals(true, page["following"])
        assertEquals(1, (page["followers"] as Number).toInt())
        assertEquals(1, page.list("entries").size)
        assertEquals(false, json(send("GET", "api/v1/authors/alice"))["following"])
        // A bio and contacts, checked; public on the author's page.
        val badEmail = body("contacts" to listOf(mapOf("kind" to "email", "value" to "not an address")))
        assertEquals("bad_email", json(send("PUT", "api/v1/me/profile", badEmail, alice)).str("error"))
        val badLink = body("contacts" to listOf(mapOf("kind" to "link", "value" to "http://x.example")))
        assertEquals("bad_link", json(send("PUT", "api/v1/me/profile", badLink, alice)).str("error"))
        // (No "%": a mailto: link could carry headers.)
        val percent = body("contacts" to listOf(mapOf("kind" to "email", "value" to "x%3Fbcc%3Dv@example.com")))
        assertEquals("bad_email", json(send("PUT", "api/v1/me/profile", percent, alice)).str("error"))
        val nine = List(9) { mapOf("kind" to "email", "value" to "a" + it + "@example.com") }
        assertEquals("too_many", json(send("PUT", "api/v1/me/profile", body("contacts" to nine), alice)).str("error"))
        // Each kind as the app checks it: a Telegram name from its page, a WeChat ID, a line of text only with its name.
        assertEquals("bad_contact", json(send("PUT", "api/v1/me/profile", body("contacts" to listOf(mapOf("kind" to "qq", "value" to "abc"))), alice)).str("error"))
        assertEquals("bad_contact", json(send("PUT", "api/v1/me/profile", body("contacts" to listOf(mapOf("kind" to "text", "value" to "@a:matrix.org"))), alice)).str("error"))
        assertEquals("bad_contact", json(send("PUT", "api/v1/me/profile", body("contacts" to listOf(mapOf("kind" to "phone", "value" to "123"))), alice)).str("error"))
        val contacts = listOf(mapOf("kind" to "email", "value" to "mailto:alice@example.com"), mapOf("kind" to "link", "label" to "Blog", "value" to "https://alice.example/"),
            mapOf("kind" to "telegram", "label" to "dropped", "value" to "https://t.me/alice_icons"), mapOf("kind" to "wechat", "value" to "alice_wx"),
            mapOf("kind" to "text", "label" to "Matrix", "value" to "@alice:matrix.org"))
        val ok = send("PUT", "api/v1/me/profile", body("bio" to "Icons for people" + "\n".repeat(8) + "more", "contacts" to contacts), alice)
        assertEquals(200, ok.statusCode())
        val shown = json(send("GET", "api/v1/authors/alice"))
        assertTrue(shown.str("bio").startsWith("Icons for people") && shown.str("bio").lines().size <= 6)
        assertEquals(listOf("email" to "alice@example.com", "link" to "https://alice.example/", "telegram" to "alice_icons", "wechat" to "alice_wx", "text" to "@alice:matrix.org"),
            shown.list("contacts").map { it as Map<*, *> }.map { it["kind"] to it["value"] })
        assertEquals(listOf("", "Blog", "", "", "Matrix"), shown.list("contacts").map { (it as Map<*, *>)["label"] })
        // Kept as they are when the server starts again.
        restart()
        assertEquals(5, json(send("GET", "api/v1/authors/alice")).list("contacts").size)
        assertEquals(true, shown["reportable"])
        // Reported by enough people: the profile's text is hidden until an admin looks; changed, it shows again.
        val why = body("reason" to "inappropriate")
        assertEquals(204, send("POST", "api/v1/users/alice/report", why, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/users/alice/report", why, carol).statusCode())
        val hidden = json(send("GET", "api/v1/authors/alice"))
        assertEquals("", hidden.str("bio"))
        assertTrue(hidden.list("contacts").isEmpty())
        assertEquals(false, hidden["reportable"])
        assertEquals(200, send("PUT", "api/v1/me/profile", body("bio" to "Icons"), alice).statusCode())
        assertEquals("Icons", json(send("GET", "api/v1/authors/alice")).str("bio"))
        // The pages too.
        val authorsPage = String(send("GET", "authors?sort=downloads").body())
        assertTrue(authorsPage.contains("/user/alice") && authorsPage.contains("/user/bob"))
        val userPage = String(send("GET", "user/alice").body())
        assertTrue(userPage.contains("Icons") && userPage.contains("mailto:alice@example.com"))
        // A page without a name: named by its host, shown once (not as its title and again under it).
        assertEquals(200, send("PUT", "api/v1/me/profile", body("contacts" to listOf(mapOf("kind" to "link", "value" to "https://alice.example/"))), alice).statusCode())
        assertEquals(1, String(send("GET", "user/alice").body()).split(">alice.example<").size - 1)
        // Stopping works; the counts follow.
        assertEquals(0, (json(send("DELETE", "api/v1/authors/alice/follow", null, bob))["followers"] as Number).toInt())
    }

    @Test
    fun regionsAreToldByTheServersOwnTableAndOnlyThePoliciesStayOpen() {
        val nl = System.lineSeparator()
        val rows = listOf("1.2.3.0,1.2.3.255,XX", "\"5.6.7.0\",\"5.6.7.255\",\"JP\"", "2001:db8::,2001:db8:ffff:ffff:ffff:ffff:ffff:ffff,XX", "bad line", "9.9.9.9,1.1.1.1,ZZ")
        val table = File(dir, "geoip.csv").apply { writeText(rows.joinToString(nl) + nl) }
        val r = Regions(table, setOf("XX")).apply { loadNow() }
        assertTrue(r.blocks("1.2.3.4") && r.blocks("2001:db8::1") && r.blocks("::ffff:1.2.3.9"))
        assertFalse(r.blocks("5.6.7.8") || r.blocks("9.9.9.9") || r.blocks("2001:db9::1") || r.blocks("example.com"))
        assertEquals("JP", r.country("5.6.7.1"))
        assertFalse(Regions(File(dir, "missing.csv"), setOf("XX")).apply { loadNow() }.blocks("1.2.3.4"))
        // The server: a visitor from a blocked region gets the policies only.
        server.stop()
        val port = nextPort()
        val url = "http://127.0.0.1:$port/"
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, blockedCountries = setOf("XX")), Store(dir)).also { it.start() }
        base = url
        Thread.sleep(300)
        fun from(ip: String?, path: String): HttpResponse<ByteArray> {
            val b = HttpRequest.newBuilder(URI(url + path)).GET()
            if (ip != null) b.header("X-Forwarded-For", ip)
            return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
        }
        assertEquals(451, from("1.2.3.4", "api/v1/catalog").statusCode())
        assertEquals("region_unsupported", json(from("1.2.3.4", "api/v1/catalog")).str("error"))
        assertEquals(451, from("1.2.3.4", "").statusCode())
        assertEquals(200, from("1.2.3.4", "privacy").statusCode())
        assertEquals(200, from("1.2.3.4", "rules").statusCode())
        // The gate says why and leads to where the community is offered, a page those it turns away can read too.
        assertTrue(String(from("1.2.3.4", "").body()).contains("href=\"/regions\""))
        val offered = from("1.2.3.4", "regions")
        assertEquals(200, offered.statusCode())
        assertTrue(String(offered.body()).contains("<li>XX</li>"))
        assertEquals(false, json(from("1.2.3.4", "api/v1/info"))["available"])
        assertEquals(200, from("5.6.7.8", "api/v1/catalog").statusCode())
        assertEquals(true, json(from(null, "api/v1/info"))["available"])
        // Rights over what is already here stay open: one's data, its export, signing out.
        val alice = signIn("alice")
        fun withSession(ip: String, method: String, path: String) = http.send(HttpRequest.newBuilder(URI(url + path)).method(method, HttpRequest.BodyPublishers.noBody())
            .header("X-Forwarded-For", ip).header("Authorization", "Bearer $alice").build(), HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200, withSession("1.2.3.4", "GET", "api/v1/me").statusCode())
        assertEquals(200, withSession("1.2.3.4", "GET", "api/v1/me/export").statusCode())
        assertEquals(451, withSession("1.2.3.4", "PUT", "api/v1/authors/bob/follow").statusCode())
        // (What one wrote too: here there is no such review.)
        assertEquals(200, withSession("1.2.3.4", "GET", "api/v1/me/written").statusCode())
        assertEquals(404, withSession("1.2.3.4", "DELETE", "api/v1/libraries/none/review").statusCode())
        assertEquals("2001:db8:1:2::/64", Server.clientOf("2001:db8:1:2:aaaa::1"))
        assertEquals("1.2.3.4", Server.clientOf("1.2.3.4"))
    }

    @Test
    fun anAllowListOffersTheServiceOnlyWhereItNames() {
        val nl = System.lineSeparator()
        val rows = listOf("1.2.3.0,1.2.3.255,XX", "5.6.7.0,5.6.7.255,JP", "8.8.8.0,8.8.8.255,YY")
        val table = File(dir, "geoip.csv").apply { writeText(rows.joinToString(nl) + nl) }
        val r = Regions(table, setOf("YY"), setOf("JP", "YY")).apply { loadNow() }
        assertTrue(r.active)
        // Outside the list, on the blocked list: turned away; on the list: served; unknown: served.
        assertTrue(r.blocks("1.2.3.4") && r.blocks("8.8.8.8"))
        assertFalse(r.blocks("5.6.7.8") || r.blocks("9.9.9.9"))
        assertFalse(Regions(table, emptySet()).apply { loadNow() }.active)
        server.stop()
        val port = nextPort()
        val url = "http://127.0.0.1:$port/"
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, allowedCountries = setOf("JP")), Store(dir)).also { it.start() }
        base = url
        Thread.sleep(300)
        fun from(ip: String, path: String) = http.send(HttpRequest.newBuilder(URI(url + path)).GET().header("X-Forwarded-For", ip).build(),
            HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(451, from("1.2.3.4", "api/v1/catalog").statusCode())
        assertEquals(200, from("5.6.7.8", "api/v1/catalog").statusCode())
        assertEquals(200, from("1.2.3.4", "privacy").statusCode())
        // The regions page names where it is offered.
        val page = String(from("1.2.3.4", "regions?lang=en").body())
        assertTrue(page.contains("available in the countries and regions below") && page.contains("<li>Japan</li>"))
        // The configuration reads it.
        val conf = File(dir, "allow.properties").apply { writeText("allowedCountries=jp, yy ,bad,ZZZ" + nl) }
        assertEquals(setOf("JP", "YY"), ServerConfig.load(conf).allowedCountries)
    }

    @Test
    fun librariesComeFromTheirOwnersPublicGithubRepositories() {
        assertEquals("a/b", GithubReleases.parse("https://github.com/a/b.git"))
        assertEquals("a-1/b.c_d", GithubReleases.parse(" a-1/b.c_d/ "))
        assertTrue(listOf("a/..", "a/../b", "a", "-a/b", "a/b/c", "https://evil.example/a/b").all { GithubReleases.parse(it) == null })
        fun release(owner: String, name: String, version: String, at: Long) {
            val d = File(dir, "mock-releases/$owner/$name").apply { mkdirs() }
            d.listFiles()?.forEach { it.delete() }
            val info = Json.write(mapOf("format" to 2, "name" to "Repo Icons", "license" to "CC0 1.0", "version" to version)).toByteArray()
            val f = File(d, "$name.hometint.zip")
            f.writeBytes(zip(mapOf("hometint-library.json" to info, "com.a/icon.png" to png(64))))
            f.setLastModified(at)
        }
        release("alice", "icons", "1.0", 1_700_000_000_000)
        File(dir, "mock-releases/alice/private-icons").mkdirs()
        val alice = signIn("alice")
        val bob = signIn("bob")
        // Her own public repositories to choose from (not someone else's, not private ones).
        val mineOnGithub = json(send("GET", "api/v1/me/repos", session = alice)).list("repos").map { (it as Map<*, *>)["name"] }
        assertEquals(listOf("alice/icons"), mineOnGithub)
        val made = send("POST", "api/v1/repos", body("repo" to "alice/icons"), alice)
        assertEquals(201, made.statusCode())
        val lib = json(made).obj("library")!!
        assertEquals("alice/icons", lib.obj("repo")!!.str("name"))
        assertEquals("1.0", entryOf(lib.str("id"))!!["version"])
        assertEquals(lib.str("id"), (json(send("GET", "api/v1/me/repos", session = alice)).list("repos").single() as Map<*, *>)["library"])
        // Only one's own public repository, linked to one library.
        assertEquals("repo_not_yours", json(send("POST", "api/v1/repos", body("repo" to "alice/icons"), bob)).str("error"))
        assertEquals("repo_not_found", json(send("POST", "api/v1/repos", body("repo" to "alice/missing"), alice)).str("error"))
        assertEquals("repo_private", json(send("POST", "api/v1/repos", body("repo" to "alice/private-icons"), alice)).str("error"))
        assertEquals("repo_linked", json(send("POST", "api/v1/repos", body("repo" to "alice/icons"), alice)).str("error"))
        // Asked again: nothing new; a new release is taken as a new version.
        val path = "api/v1/libraries/${lib.str("id")}/repo"
        assertEquals(false, json(send("POST", "$path/sync", ByteArray(0), alice))["updated"])
        release("alice", "icons", "1.1", 1_700_000_100_000)
        assertEquals(true, json(send("POST", "$path/sync", ByteArray(0), alice))["updated"])
        assertEquals("1.1", entryOf(lib.str("id"))!!["version"])
        // Not higher: refused, and why is kept for the owner.
        release("alice", "icons", "1.0.5", 1_700_000_200_000)
        assertEquals("version_not_higher", json(send("POST", "$path/sync", ByteArray(0), alice)).str("error"))
        val mine = json(send("GET", "api/v1/me", session = alice)).list("libraries").single() as Map<*, *>
        assertEquals("version_not_higher", (mine["repo"] as Map<*, *>)["error"])
        assertEquals(403, send("POST", "$path/sync", ByteArray(0), bob).statusCode())
        assertEquals(204, send("DELETE", path, null, alice).statusCode())
        assertEquals(null, (json(send("GET", "api/v1/me", session = alice)).list("libraries").single() as Map<*, *>)["repo"])
    }

    @Test
    fun onTheWebOnesProfileDataAndAccountAreManagedToo() {
        val alice = webSignIn("alice")
        val token = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(String(send("GET", "me", cookie = alice).body()))!!.groupValues[1]
        // The profile: a name, about text, contacts one per line (a Telegram, X or Coolapk page as that account, another
        // https page, an email address).
        assertEquals(303, post("web/profile", mapOf("token" to token, "name" to "Alice A", "bio" to "Icons\nmostly",
            "contacts" to "alice@example.com\n https://alice.example/ \nhttps://t.me/alice_icons\n"), alice).statusCode())
        val me = json(send("GET", "api/v1/me", session = signIn("alice")))
        assertEquals("Alice A", me.str("name"))
        assertEquals("Icons\nmostly", me.str("bio"))
        assertEquals(listOf("email" to "alice@example.com", "link" to "https://alice.example/", "telegram" to "alice_icons"),
            me.list("contacts").map { it as Map<*, *> }.map { it["kind"] to it["value"] })
        // A contact made in the app (a WeChat ID, a named line of text) stays as it is when the form sends it back as shown.
        val app = listOf(mapOf("kind" to "wechat", "value" to "alice_wx"), mapOf("kind" to "text", "label" to "Matrix", "value" to "@alice:matrix.org"),
            mapOf("kind" to "telegram", "value" to "alice_icons"))
        assertEquals(200, send("PUT", "api/v1/me/profile", body("contacts" to app), signIn("alice")).statusCode())
        assertEquals(303, post("web/profile", mapOf("token" to token, "contacts" to "alice_wx\n@alice:matrix.org\n@alice_icons"), alice).statusCode())
        assertEquals(app.map { it["kind"] to it["value"] },
            json(send("GET", "api/v1/me", session = signIn("alice"))).list("contacts").map { it as Map<*, *> }.map { it["kind"] to it["value"] })
        // Two that look the same (one name on Telegram and X), sent back as shown: both stay.
        val same = listOf(mapOf("kind" to "telegram", "value" to "alice_a"), mapOf("kind" to "x", "value" to "alice_a"))
        assertEquals(200, send("PUT", "api/v1/me/profile", body("contacts" to same), signIn("alice")).statusCode())
        assertEquals(303, post("web/profile", mapOf("token" to token, "bio" to "Icons", "contacts" to "@alice_a\n@alice_a"), alice).statusCode())
        assertEquals(same.map { it["kind"] to it["value"] },
            json(send("GET", "api/v1/me", session = signIn("alice"))).list("contacts").map { it as Map<*, *> }.map { it["kind"] to it["value"] })
        // Not an address, or too many: refused, nothing changed.
        assertEquals(400, post("web/profile", mapOf("token" to token, "contacts" to "not an address"), alice).statusCode())
        assertEquals(400, post("web/profile", mapOf("token" to token, "contacts" to (1..9).joinToString("\n") { "a$it@example.com" }), alice).statusCode())
        assertEquals("Alice A", json(send("GET", "api/v1/me", session = signIn("alice"))).str("name"))
        assertEquals(403, post("web/profile", mapOf("name" to "Mallory"), alice).statusCode())
        // One's data as a file (signed out: signing in first).
        val export = send("GET", "me/export", cookie = alice)
        assertEquals(200, export.statusCode())
        assertTrue(export.headers().firstValue("Content-Disposition").orElse("").startsWith("attachment"))
        assertEquals("alice", json(export).obj("account")!!.str("login"))
        assertEquals(303, send("GET", "me/export").statusCode())
        // Deleting the account: asked on a page first; then My uploads says when, uploads no more, and it can be taken back.
        assertTrue(String(send("GET", "me/delete-account", cookie = alice).body()).contains("web/delete-account"))
        assertEquals(303, post("web/delete-account", mapOf("token" to token), alice).statusCode())
        val deleting = String(send("GET", "me", cookie = alice).body())
        assertTrue(deleting.contains("web/restore-account") && !deleting.contains("id=\"upload\""))
        assertEquals(303, post("web/restore-account", mapOf("token" to token), alice).statusCode())
        val mine = String(send("GET", "me", cookie = alice).body())
        assertTrue(mine.contains("id=\"upload\""))
        // (The page knows the largest library the server takes, and what to say of a larger one.)
        assertTrue(Regex("id=\"upload\"[^>]* data-max=\"[1-9][0-9]+\" data-large=\"[^\"]+\"").containsMatchIn(mine))
        // Not found: said, with the way to the catalog; the site's icon.
        val missing = send("GET", "library/nope")
        assertEquals(404, missing.statusCode())
        // (Laid out as shiomi.moe's 404: "404" over the statement, here what is gone.)
        assertTrue(String(missing.body()).let { it.contains("class=\"kicker\">404<") && it.contains("class=\"statement\"") })
        assertEquals("image/svg+xml", send("GET", "favicon.svg").headers().firstValue("Content-Type").orElse(""))
    }

    @Test
    fun visitorsAreOfferedLikingKeepingAndFollowingAsSigningIn() {
        val alice = signIn("alice")
        val id = json(send("POST", "api/v1/libraries", library("Shown"), alice, "application/zip")).obj("library")!!.str("id")
        val page = String(send("GET", "library/$id").body())
        assertTrue(page.contains("sign-in?next=/library/$id") && !page.contains("web/like/"))
        // A link shared: its picture and a line about it.
        assertTrue(page.contains("property=\"og:title\""))
        assertTrue(String(send("GET", "user/alice").body()).contains("sign-in?next=/user/alice"))
    }

    @Test
    fun onTheWebUploadsAccountAndKeptLibrariesHavePagesOfTheirOwn() {
        val aliceApi = signIn("alice")
        val first = json(send("POST", "api/v1/libraries", library("First"), aliceApi, "application/zip")).obj("library")!!.str("id")
        val second = json(send("POST", "api/v1/libraries", library("Second"), aliceApi, "application/zip")).obj("library")!!.str("id")
        val bob = webSignIn("bob", "/")
        val me = String(send("GET", "me", cookie = bob).body())
        val token = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(me)!!.groupValues[1]
        // My uploads: uploading and one's libraries; the account lives on its own page (behind the account menu).
        assertTrue(me.contains("id=\"upload\"") && !me.contains("me/export") && !me.contains("data-dialog=\"profile\""))
        assertTrue(me.contains("href=\"/account\"") && me.contains("href=\"/saved\""))
        val account = String(send("GET", "account", cookie = bob).body())
        assertTrue(account.contains("me/export") && account.contains("data-dialog=\"profile\"") && account.contains("me/delete-account"))
        assertEquals(303, send("GET", "account").statusCode())
        // What one keeps: its own page.
        assertEquals(303, post("web/keep/$first", mapOf("on" to "1", "token" to token, "back" to "/library/$first"), bob).statusCode())
        val saved = String(send("GET", "saved", cookie = bob).body())
        assertTrue(saved.contains("library/$first") && !saved.contains("library/$second"))
        // Following: whom one follows comes first on the authors' page.
        assertEquals(303, post("web/follow/alice", mapOf("on" to "1", "token" to token, "back" to "/user/alice"), bob).statusCode())
        assertTrue(String(send("GET", "authors", cookie = bob).body()).contains("class=\"block first\""))
        // A library's page lists the uploader's other libraries.
        assertTrue(String(send("GET", "library/$first").body()).contains("library/$second"))
        // Deleting one's library says so on My uploads.
        val bobApi = signIn("bob")
        val own = json(send("POST", "api/v1/libraries", library("Bob's"), bobApi, "application/zip")).obj("library")!!.str("id")
        val gone = post("web/delete/$own", mapOf("token" to token), bob)
        assertEquals(base + "me?done=deleted", gone.headers().firstValue("Location").get())
        assertTrue(String(send("GET", "me?done=deleted", cookie = bob).body()).contains("class=\"snackbar\""))
        // The switch is a plain toggle (anthropic.com's), no icons on its knob.
        assertTrue(me.contains("class=\"switch\"") && !me.contains("sw-on"))
    }

    @Test
    fun theCatalogFiltersByKindCountsWhatItFoundAndShowsMoreOnAsking() {
        val alice = signIn("alice")
        // (A library of Monet icons only, and one with colour icons.)
        val monoZip = zip(mapOf("hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Only mono", "license" to "CC0 1.0")).toByteArray(),
            "com.b/monochrome.png" to png(64)))
        val mono = json(send("POST", "api/v1/libraries", monoZip, alice, "application/zip")).obj("library")!!.str("id")
        val colourId = json(send("POST", "api/v1/libraries", library("Has colour"), alice, "application/zip")).obj("library")!!.str("id")
        val colourOnly = String(send("GET", "?kind=color").body())
        assertTrue(colourOnly.contains("library/$colourId") && !colourOnly.contains("library/$mono") && colourOnly.contains("class=\"count\""))
        assertTrue(String(send("GET", "?kind=mono").body()).contains("library/$mono"))
        // An unknown kind: everything.
        assertTrue(String(send("GET", "?kind=nope").body()).let { it.contains("library/$mono") && it.contains("library/$colourId") })
        // "n" is kept to steps of a page and a ceiling.
        assertEquals(200, send("GET", "?n=-5").statusCode())
        assertEquals(200, send("GET", "?n=99999999").statusCode())
        // A page the community doesn't have: a page saying so, with the way back; the API still answers in JSON.
        val missing = send("GET", "no/such/page")
        assertEquals(404, missing.statusCode())
        String(missing.body()).let { assertTrue(it.contains("<title>404 · ") && it.contains("class=\"statement\"") && it.contains("class=\"actions\"")) }
        assertTrue(send("GET", "api/v1/nope").headers().firstValue("Content-Type").orElse("").startsWith("application/json"))
        // A library's page can be shared (the button is revealed by the script).
        assertTrue(String(send("GET", "library/$mono").body()).contains("data-share=\"${base}library/$mono\""))
    }

    /** Whether [check] holds within a few seconds (pictures are fetched in the background). */
    private fun eventually(check: () -> Boolean): Boolean {
        // (30 s: GitHub's runners are slow and shared; a check that holds at once locally may need a while there.)
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            if (check()) return true
            Thread.sleep(50)
        }
        return check()
    }

    /** A [w]×[h] picture with some detail, as [format] ("png", "jpeg"). */
    private fun picture(w: Int, h: Int, format: String = "png"): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, ((x * 7) xor (y * 13)) or 0x203040)
        return ByteArrayOutputStream().also { ImageIO.write(img, format, it) }.toByteArray()
    }

    /** User [login]'s profile as state.json keeps it. */
    private fun savedProfile(login: String): Map<*, *>? =
        Json.obj(File(dir, "state.json").readBytes())!!.list("profiles").map { it as Map<*, *> }.firstOrNull { it["login"] == login }

    @Test
    fun picturesComeFromGithubOrAreUploadedAndShownAsChosen() {
        val alice = signIn("alice")
        fun mine() = json(send("GET", "api/v1/me", session = alice))
        // Their GitHub picture, fetched in the background after signing in (the sign-in doesn't wait): a 288 px PNG of our own.
        assertTrue(eventually { mine()["githubAvatar"] != null })
        val me = mine()
        val github = me.str("githubAvatar")
        assertEquals(github, me["avatar"])
        assertEquals("github", me["avatarChoice"])
        assertEquals(null, me["customAvatar"])
        assertEquals(false, me["avatarLocked"])
        val file = send("GET", github)
        assertEquals(200, file.statusCode())
        assertEquals("image/png", file.headers().firstValue("Content-Type").orElse(""))
        // (Kept a day at most: a picture removed is gone from caches within the day.)
        assertEquals("public, max-age=86400", file.headers().firstValue("Cache-Control").orElse(""))
        assertEquals(288, ImageIO.read(file.body().inputStream()).width)
        // Fetched once a day at most: signing in again or using the app within the day asks GitHub nothing.
        val fetchedAt = (savedProfile("alice")!!["githubAvatarAt"] as Number).toLong()
        signIn("alice")
        mine()
        Thread.sleep(300)
        assertEquals(fetchedAt, (savedProfile("alice")!!["githubAvatarAt"] as Number).toLong())
        // Shown with their libraries and as an author.
        val id = json(send("POST", "api/v1/libraries", library("Pictured"), alice, "application/zip")).obj("library")!!.str("id")
        assertEquals(github, entryOf(id)!!["ownerAvatar"])
        assertEquals(github, json(send("GET", "api/v1/authors/alice"))["avatar"])
        assertEquals(github, (json(send("GET", "api/v1/authors")).list("authors").single() as Map<*, *>)["avatar"])

        // One of their own: a square PNG of 64..512 px (signed in), drawn again and scaled to 288 px.
        assertEquals("bad_request", json(send("PUT", "api/v1/me/profile", body("avatar" to "custom"), alice)).str("error"))
        assertEquals(401, send("POST", "api/v1/me/avatar", picture(256, 256), type = "image/png").statusCode())
        assertEquals("bad_image", json(send("POST", "api/v1/me/avatar", picture(256, 200), alice, "image/png")).str("error"))
        assertEquals("bad_image", json(send("POST", "api/v1/me/avatar", picture(256, 256, "jpeg"), alice, "image/jpeg")).str("error"))
        assertEquals("bad_image", json(send("POST", "api/v1/me/avatar", picture(32, 32), alice, "image/png")).str("error"))
        assertEquals("bad_image", json(send("POST", "api/v1/me/avatar", picture(600, 600), alice, "image/png")).str("error"))
        val tagged = picture(256, 256).let { p -> p.copyOf(p.size - 12) + textChunk("Comment", "hello") + p.copyOfRange(p.size - 12, p.size) }
        val up = send("POST", "api/v1/me/avatar", tagged, alice, "image/png")
        assertEquals(200, up.statusCode())
        val custom = json(up).str("customAvatar")
        assertEquals(custom, json(up)["avatar"])
        assertEquals("custom", json(up)["avatarChoice"])
        val stored = send("GET", custom)
        assertEquals("image/png", stored.headers().firstValue("Content-Type").orElse(""))
        assertFalse(String(stored.body(), Charsets.ISO_8859_1).contains("hello"))
        assertEquals(288, ImageIO.read(stored.body().inputStream()).height)
        assertEquals(custom, entryOf(id)!!["ownerAvatar"])
        // Chosen: GitHub's, none (their initial only), or their own.
        assertEquals(github, json(send("PUT", "api/v1/me/profile", body("avatar" to "github"), alice))["avatar"])
        val none = json(send("PUT", "api/v1/me/profile", body("avatar" to "none"), alice))
        assertEquals(null, none["avatar"])
        assertEquals("none", none["avatarChoice"])
        assertEquals(null, json(send("GET", "api/v1/authors/alice"))["avatar"])
        assertEquals(null, entryOf(id)!!["ownerAvatar"])
        assertEquals(400, send("PUT", "api/v1/me/profile", body("avatar" to "pink"), alice).statusCode())
        assertEquals(custom, json(send("PUT", "api/v1/me/profile", body("avatar" to "custom"), alice))["avatar"])
        // Their own deleted: GitHub's again, and "custom" can't be chosen.
        val gone = json(send("DELETE", "api/v1/me/avatar", session = alice))
        assertEquals(github, gone["avatar"])
        assertEquals(null, gone["customAvatar"])
        assertEquals("github", gone["avatarChoice"])
        assertEquals("bad_request", json(send("PUT", "api/v1/me/profile", body("avatar" to "custom"), alice)).str("error"))
        // In the export of their data.
        val exported = json(send("GET", "api/v1/me/export", session = alice)).obj("profile")!!
        assertEquals("github", exported["avatar"])
        assertEquals(github, exported["githubAvatar"])
        assertEquals(null, exported["customAvatar"])

        // Files: the GitHub picture named stays; the one deleted, unnamed, goes once a day old; a fresh one not yet named stays.
        val fresh = File(dir, "files/avatar-" + "a".repeat(64) + ".png").apply { writeBytes(picture(8, 8)) }
        server.pruneFiles()
        assertTrue(fresh.exists())
        assertTrue(File(dir, "files/" + custom.substringAfterLast('/')).exists())
        server.pruneFiles(System.currentTimeMillis() + 2 * 86_400_000L)
        assertFalse(fresh.exists())
        assertEquals(404, send("GET", custom).statusCode())
        assertEquals(200, send("GET", github).statusCode())

        // Someone GitHub has no picture for: tried once (the time kept), nothing shown; leaving shows none either.
        val nopic = signIn("nopicbob")
        assertTrue(eventually { (savedProfile("nopicbob")?.get("githubAvatarAt") as? Number)?.toLong()?.let { it > 0 } == true })
        assertEquals(null, savedProfile("nopicbob")!!["githubAvatar"])
        assertEquals(null, json(send("GET", "api/v1/me", session = nopic))["avatar"])
        assertEquals(200, send("DELETE", "api/v1/me", session = alice).statusCode())
        assertEquals(null, mine()["avatar"])
        assertEquals(github, mine()["githubAvatar"])
    }

    @Test
    fun picturesAreReportedHiddenRemovedAndAllowedAgain() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val admin = signIn("admin")
        fun mine() = json(send("GET", "api/v1/me", session = alice))
        assertTrue(eventually { mine()["githubAvatar"] != null })
        val github = mine().str("githubAvatar")
        json(send("POST", "api/v1/libraries", library("Faces"), alice, "application/zip"))
        val custom = json(send("POST", "api/v1/me/avatar", picture(128, 128), alice, "image/png")).str("customAvatar")
        fun shown() = json(send("GET", "api/v1/authors/alice"))["avatar"]
        assertEquals(custom, shown())
        // Reported as a name is; enough reports that count hide the picture until an admin looked at it.
        val why = body("reason" to "avatar", "note" to "not a face")
        assertEquals(403, send("POST", "api/v1/users/alice/report", why, alice).statusCode())
        assertEquals(204, send("POST", "api/v1/users/alice/report", why, bob).statusCode())
        assertEquals(custom, shown())
        assertEquals(204, send("POST", "api/v1/users/alice/report", why, carol).statusCode())
        assertEquals(null, shown())
        assertEquals(true, mine()["avatarHidden"])
        // (Nothing shown: nothing to report.)
        assertEquals(404, send("POST", "api/v1/users/alice/report", why, signIn("dave")).statusCode())
        // Before the admins, with the picture.
        val case = json(send("GET", "api/v1/admin/queue", session = admin)).list("avatars").single() as Map<*, *>
        assertEquals(custom, case["avatar"])
        assertEquals(true, case["hidden"])
        assertEquals(2, (case["reports"] as List<*>).size)
        assertTrue(json(send("GET", "api/v1/admin/reports", session = admin)).list("reports").any { (it as Map<*, *>)["avatar"] == custom })
        val uid = case["user"]
        // Another picture shows (reports count for each picture apart); going back to the hidden one doesn't show it.
        assertEquals(github, json(send("PUT", "api/v1/me/profile", body("avatar" to "github"), alice))["avatar"])
        assertEquals(null, json(send("PUT", "api/v1/me/profile", body("avatar" to "custom"), alice))["avatar"])
        // An admin finds nothing wrong: shown again, the reports done.
        assertEquals(403, send("POST", "api/v1/admin/users/$uid", body("action" to "show-avatar"), bob).statusCode())
        assertEquals(204, send("POST", "api/v1/admin/users/$uid", body("action" to "show-avatar"), admin).statusCode())
        assertEquals(custom, shown())
        assertTrue(json(send("GET", "api/v1/admin/queue", session = admin)).list("avatars").isEmpty())
        // An admin removes it: nothing is shown and nothing can be uploaded until an admin allows it. Out of sight, not
        // deleted: the upload stays theirs (its file for them and admins only).
        assertEquals(204, send("POST", "api/v1/admin/users/$uid", body("action" to "remove-avatar"), admin).statusCode())
        val locked = mine()
        assertEquals(true, locked["avatarLocked"])
        assertEquals(null, locked["avatar"])
        assertEquals(custom, locked["customAvatar"])
        assertEquals(null, shown())
        assertEquals(404, send("GET", custom).statusCode())
        assertEquals(404, send("GET", custom, session = bob).statusCode())
        assertEquals(200, send("GET", custom, session = alice).statusCode())
        assertEquals(200, send("GET", custom, session = admin).statusCode())
        assertEquals("private, no-store", send("GET", custom, session = alice).headers().firstValue("Cache-Control").orElse(""))
        server.pruneFiles(System.currentTimeMillis() + 2 * 86_400_000L)
        assertEquals(200, send("GET", custom, session = alice).statusCode())
        val refused = send("POST", "api/v1/me/avatar", picture(128, 128), alice, "image/png")
        assertEquals(403, refused.statusCode())
        assertEquals("avatar_locked", json(refused).str("error"))
        assertEquals(true, json(send("GET", "api/v1/me/export", session = alice)).obj("profile")!!["avatarLocked"])
        // Allowed again from the admins' page (its form token), and noted in its log.
        val web = webSignIn("admin", "/")
        assertTrue(String(send("GET", "admin/audit", cookie = web).body()).contains("user:remove-avatar"))
        val page = String(send("GET", "admin", cookie = web).body())
        val token = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(page)!!.groupValues[1]
        assertEquals(303, post("web/admin-avatar-allow/$uid", mapOf("token" to token, "back" to "/admin"), web).statusCode())
        // (The same picture as before, shown again to everyone.)
        assertEquals(custom, shown())
        assertEquals(false, mine()["avatarLocked"])
        assertEquals(200, send("GET", custom).statusCode())
        // Its file goes only once no one names it: here, once they delete it themselves.
        assertEquals(github, json(send("DELETE", "api/v1/me/avatar", session = alice))["avatar"])
        server.pruneFiles(System.currentTimeMillis() + 2 * 86_400_000L)
        assertEquals(404, send("GET", custom).statusCode())
        assertEquals(200, send("GET", github).statusCode())
    }

    @Test
    fun paymentCodesKeptAsTextAreCheckedAndDrawn() {
        val alice = signIn("alice")
        val id = json(send("POST", "api/v1/libraries", library("Supported by text"), alice, "application/zip")).obj("library")!!.str("id")
        val qr = mapOf("kind" to "qr", "label" to "WeChat Pay", "value" to " wxp://f2f0Xyz123 ")
        assertEquals(200, send("PUT", "api/v1/me/profile", body("support" to listOf(qr)), alice).statusCode())
        val shown = (entryOf(id)!!["support"] as List<*>).single() as Map<*, *>
        assertEquals("qr", shown["kind"])
        assertEquals("wxp://f2f0Xyz123", shown["value"])
        assertEquals(null, shown["url"])
        // One line (spaces allowed, no other blank or control character) that a QR Code holds.
        for (bad in listOf("a\tb", "a\nb", "","x".repeat(1025), "码".repeat(1000), "a‮b")) {
            val r = send("PUT", "api/v1/me/profile", body("support" to listOf(qr + ("value" to bad))), alice)
            assertEquals(bad.take(20), "bad_request", json(r).str("error"))
        }
        // Not counted among the pictures (at most four of those).
        assertEquals(200, send("PUT", "api/v1/me/profile", body("support" to List(5) { qr }), alice).statusCode())
        // Drawn for the pages as an inline SVG: the quiet zone in its viewBox, the dark modules one path in the text's colour.
        val code = moe.shiomi.hometint.format.QrCode.encode("wxp://f2f0Xyz123")
        val svg = QrSvg.svg("wxp://f2f0Xyz123", "WeChat Pay")!!
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(svg.byteInputStream()).documentElement
        assertEquals("svg", doc.localName)
        val n = code.size + 2 * QrSvg.QUIET
        assertEquals("0 0 $n $n", doc.getAttribute("viewBox"))
        assertEquals("WeChat Pay", doc.getAttribute("aria-label"))
        val path = doc.getElementsByTagName("path")
        assertEquals(1, path.length)
        // (The first row starts with the finder pattern's seven dark modules.)
        assertTrue(path.item(0).attributes.getNamedItem("d").nodeValue.startsWith("M4 4h7v1h-7z"))
        assertEquals("currentColor", path.item(0).attributes.getNamedItem("fill").nodeValue)
        assertEquals(null, QrSvg.svg("x".repeat(3000)))
    }

    /**
     * Stops the server and starts another on the same data folder (another port), configured by [make] for its address;
     * [offline] runs in between, while no server holds the data (as the operator's commands must).
     */
    private fun restart(make: (port: Int, url: String) -> ServerConfig = { port, url ->
        ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, admins = setOf("admin"), hideAfterReports = 2, uploadsPerDay = 50)
    }, offline: () -> Unit = {}) {
        server.stop()
        offline()
        val port = nextPort()
        base = "http://127.0.0.1:$port/"
        server = Server(make(port, base), Store(dir)).also { it.start() }
    }

    @Test
    fun zipsAreReadByTheEndRecordTheJdkOpensThemBy() {
        val good = library("Ends")
        val f = File(dir, "z.zip")
        fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
        fun u32(b: ByteArray, i: Int) = u16(b, i).toLong() or (u16(b, i + 2).toLong() shl 16)
        fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        fun le32(v: Long) = le16((v and 0xffff).toInt()) + le16((v shr 16).toInt())
        /** An end record: [entries], the directory's [size] and [offset], then a comment [comment] bytes long. */
        fun end(entries: Int, size: Long, offset: Long, comment: Int) =
            byteArrayOf(0x50, 0x4b, 5, 6, 0, 0, 0, 0) + le16(entries) + le16(entries) + le32(size) + le32(offset) + le16(comment)
        fun refused(bytes: ByteArray) = runCatching { Validator.check(f.apply { writeBytes(bytes) }) }.exceptionOrNull()?.let { (it as Rejected).code }
        val eocd = good.size - 22
        val entries = u16(good, eocd + 10)
        val cenSize = u32(good, eocd + 12)
        val cenOffset = u32(good, eocd + 16)
        assertEquals(3, entries)
        assertEquals(entries to cenSize, Validator.endRecord(f.apply { writeBytes(good) }))

        // A record claiming one entry, in the real one's comment and not where the file ends: not the one the JDK opens
        // the zip by, so not the one whose counts are checked.
        val forged = end(1, 1, 0, 0) + "tail".toByteArray()
        f.writeBytes(good.copyOf(eocd) + end(entries, cenSize, cenOffset, forged.size) + forged)
        assertEquals(entries, java.util.zip.ZipFile(f).use { it.size() })
        assertEquals(entries to cenSize, Validator.endRecord(f))
        assertEquals("Ends", Validator.check(f).info.name)
        // A count understated (the JDK counts the directory itself): refused.
        assertEquals("not_a_zip", refused(good.copyOf(eocd) + end(1, cenSize, cenOffset, 0)))
        // Bytes after the zip, with a record the JDK still takes (its directory and first entry are where it says): refused.
        assertEquals("not_a_zip", refused(good + end(1, good.size - cenOffset, cenOffset, 0) + "xyz".toByteArray()))
        // ZIP64 (a locator before the record: its counts would be the ones that count): refused.
        assertEquals("too_large", refused(good.copyOf(eocd) + byteArrayOf(0x50, 0x4b, 6, 7) + ByteArray(16) + good.copyOfRange(eocd, good.size)))
        // The good one still passes.
        assertEquals(null, refused(good))
    }

    /** One answer read off a raw connection: its head (status line and headers) and its body. */
    private fun answerOn(input: java.io.InputStream): Pair<String, ByteArray> {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { check(it >= 0) { "connection ended" } }.toChar())
        val length = Regex("(?im)^Content-Length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
        return head.toString() to ByteArray(length).also { var at = 0; while (at < length) at += input.read(it, at, length - at).also { n -> check(n > 0) } }
    }

    private fun closes(head: String) = head.lines().any { it.trim().equals("Connection: close", ignoreCase = true) }

    @Test
    fun aConnectionTakesTheNextRequestAfterAnEarlyAnswerOrOneWithoutABody() {
        // A request refused before its body is read (here: a sign-in request that doesn't exist), its body sent a moment
        // after its headers as clients do: the whole answer comes first; the body is then read and dropped.
        val body = """{"code":"x","verifier":"y"}"""
        java.net.Socket("127.0.0.1", URI(base).port).use { s ->
            s.soTimeout = 10_000
            val out = s.getOutputStream()
            val input = java.io.BufferedInputStream(s.getInputStream())
            out.write("POST /api/v1/login/${rnd(16)}/redeem HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n".toByteArray())
            out.flush()
            val (head, answer) = answerOn(input)
            assertTrue(head.startsWith("HTTP/1.1 410 "))
            assertEquals("expired", (Json.obj(answer) ?: emptyMap()).str("error"))
            assertFalse(closes(head))
            Thread.sleep(200)
            out.write(body.toByteArray())
            // The same connection takes the next request; an answer without a body (a redirect) keeps it too.
            out.write("GET /account HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            out.flush()
            val (redirect, empty) = answerOn(input)
            assertTrue(redirect.startsWith("HTTP/1.1 303 "))
            assertEquals(0, empty.size)
            assertFalse(closes(redirect))
            out.write("GET /api/v1/info HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
            out.flush()
            assertTrue(answerOn(input).first.startsWith("HTTP/1.1 200 "))
        }
        // A body too large to read and drop (an upload sent signed out): the answer says the connection ends with it.
        java.net.Socket("127.0.0.1", URI(base).port).use { s ->
            s.soTimeout = 10_000
            s.getOutputStream().write(("POST /api/v1/libraries HTTP/1.1\r\nHost: x\r\nContent-Type: application/zip\r\n" +
                "Content-Length: ${Server.DRAIN_BYTES + 1}\r\n\r\nPK").toByteArray())
            s.getOutputStream().flush()
            val (head, _) = answerOn(java.io.BufferedInputStream(s.getInputStream()))
            assertTrue(head.startsWith("HTTP/1.1 401 "))
            assertTrue(closes(head))
        }
    }

    /** A GET with its own user agent and referrer (as a browser, a crawler or the app sends them). */
    private fun visit(path: String, agent: String, referer: String? = null): Int =
        http.send(HttpRequest.newBuilder(URI(base + path)).header("User-Agent", agent).apply { if (referer != null) header("Referer", referer) }.build(),
            HttpResponse.BodyHandlers.discarding()).statusCode()

    @Test
    fun theOverviewCountsWhatHappenedEachDayAndNeverWho() {
        val browser = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
        val alice = signIn("alice")
        signIn("alice")
        val uploaded = json(send("POST", "api/v1/libraries", library("Counted"), alice, "application/zip")).obj("library")!!
        val id = uploaded.str("id")
        // Pages people open, by kind, and the other sites that linked here (this one's own links don't count).
        assertEquals(200, visit("", browser, "https://github.com/someone/repo"))
        assertEquals(200, visit("", browser, base + "authors"))
        assertEquals(200, visit("?q=count", browser))
        assertEquals(200, visit("library/$id", browser, "https://www.example.org/post?x=1"))
        // Programs apart; the app's catalog loads by version; downloads by where.
        assertEquals(200, visit("", "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)"))
        assertEquals(200, visit("api/v1/catalog", "HomeTint/0.6.0"))
        assertEquals(200, http.send(HttpRequest.newBuilder(URI(base + "files/${uploaded.str("sha256")}.zip")).header("User-Agent", "HomeTint/0.6.0").build(), HttpResponse.BodyHandlers.discarding()).statusCode())

        val admin = signIn("admin")
        // Admins only; a stale admin sign-in is told to sign in again, as for their other powers.
        assertEquals(401, send("GET", "api/v1/admin/overview").statusCode())
        assertEquals("not_admin", json(send("GET", "api/v1/admin/overview", session = alice)).str("error"))
        val o = json(send("GET", "api/v1/admin/overview?days=7", session = admin))
        assertEquals(7, o.list("days").size)
        assertEquals(java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString(), o.list("days").last())
        fun today(key: String) = ((o.obj("series")!![key] as List<*>).last() as Number).toLong()
        assertEquals(3L, today("signins"))
        assertEquals(2L, today("newAccounts"))
        assertEquals(1L, today("uploads"))
        assertEquals(4L, today("pages"))
        assertTrue(today("robots") >= 1)
        assertEquals(1L, today("catalog"))
        assertEquals(1L, today("downloadsApp"))
        assertEquals(1L, today("counted"))
        assertTrue(today("bytes") > 0)
        val pages = o.obj("pages")!!
        assertEquals(2L, (pages["home"] as Number).toLong())
        assertEquals(1L, (pages["search"] as Number).toLong())
        assertEquals(1L, (pages["library"] as Number).toLong())
        assertEquals(listOf("example.org", "github.com"), o.list("referrers").map { (it as Map<*, *>)["host"] })
        assertEquals("0.6.0", (o.list("appVersions").single() as Map<*, *>)["version"])
        val totals = o.obj("totals")!!
        assertEquals(1L, totals.long("libraries"))
        assertEquals(1L, totals.long("creators"))
        assertEquals(2L, totals.long("people"))
        assertEquals(1L, totals.long("downloads"))
        assertEquals(id, (o.list("popular").single() as Map<*, *>)["id"])
        assertTrue(o.obj("server")!!.long("diskFree") > 0)

        // Kept over a restart, and nothing about who: no names, numbers, addresses or agents in the file.
        server.stop()
        val kept = File(dir, "stats.json").readText()
        for (who in listOf("alice", "admin", "127.0.0.1", "Mozilla", "Googlebot", "someone")) assertFalse(who, kept.contains(who))
        val again = Stats(File(dir, "stats.json"))
        assertEquals(3L, again.series("signin", 1).single())
        assertEquals(1L, again.sum("ref:", 1)["github.com"])
    }

    @Test
    fun theOverviewShowsTheOperatorsOwnSiteFromItsCountsFile() {
        // Not kept: no site in the overview.
        assertNull(json(send("GET", "api/v1/admin/overview", session = signIn("admin")))["site"])
        // The site's counter (server-setup/shiomi-visits) writes daily totals in Stats' format; the server only reads them.
        val today = System.currentTimeMillis() / 86_400_000
        val counts = File(dir, "visits.json")
        fun write(pages: Int) {
            counts.writeText("""{"format":1,"days":{"${today - 3}":{"pages":1,"page:home":1},"$today":{"pages":$pages,"robot":2,""" +
                """"page:home":3,"page:hometint":${pages - 3},"ref:example.org":1}}}""")
        }
        write(5)
        server.stop()
        val port = nextPort()
        val url = "http://127.0.0.1:$port/"
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, admins = setOf("admin"), siteVisitsFile = counts), Store(dir)).also { it.start() }
        base = url
        val admin = signIn("admin")
        fun site() = json(send("GET", "api/v1/admin/overview?days=7", session = admin)).obj("site")!!
        val s = site()
        fun series(o: Map<String, Any?>, key: String) = (o.obj("series")!![key] as List<*>).map { (it as Number).toLong() }
        assertEquals(listOf(0L, 0L, 0L, 1L, 0L, 0L, 5L), series(s, "pages"))
        assertEquals(2L, series(s, "robots").last())
        assertEquals(listOf("home" to 4L, "hometint" to 2L), s.list("sections").map { (it as Map<*, *>).let { m -> m["section"] to (m["count"] as Number).toLong() } })
        assertEquals("example.org", (s.list("referrers").single() as Map<*, *>)["host"])
        assertEquals(counts.lastModified(), s.long("updatedAt"))
        // Read again when the counter writes the file again; never written by the server.
        val before = counts.lastModified()
        write(6)
        counts.setLastModified(before + 2000)
        assertEquals(6L, series(site(), "pages").last())
        assertTrue(counts.readText().contains("\"pages\":6"))
    }

    @Test
    fun anAdminFindsAnyoneAndBansOrLiftsABanWithoutAReport() {
        val alice = signIn("alice")
        val id = json(send("POST", "api/v1/libraries", library("Alice's"), alice, "application/zip")).obj("library")!!.str("id")
        val admin = signIn("admin")
        fun get(path: String) = json(send("GET", "api/v1/admin/$path", session = admin))
        fun act(path: String, vararg pairs: Pair<String, Any?>) = send("POST", "api/v1/admin/$path", body(*pairs), admin).statusCode()
        // Found by name, display name or number, with their libraries; a library by its name or id.
        val found = get("search?q=ali")
        val uid = ((found.list("people").single() as Map<*, *>)["user"] as Number).toLong()
        assertEquals(id, (found.list("libraries").single() as Map<*, *>)["id"])
        assertEquals("alice", (get("search?q=%23$uid").list("people").single() as Map<*, *>)["login"])
        assertEquals(id, (get("search?q=${id.take(6)}").list("libraries").single() as Map<*, *>)["id"])
        assertEquals(0, get("search?q=").list("people").size)
        // Their file: libraries, no decisions, signed in.
        val file = get("users/$uid")
        assertEquals("alice", file.str("login"))
        assertEquals(id, (file.list("libraries").single() as Map<*, *>)["id"])
        assertEquals(null, file["banned"])
        assertEquals(1L, file.long("sessions"))
        assertEquals(404, send("GET", "api/v1/admin/users/999999999", session = admin).statusCode())
        assertEquals("public", get("libraries/$id").str("state"))
        // Banned with no report at all: out of the catalog, told why; the ban lifted: back.
        assertEquals(400, act("users/$uid", "action" to "ban", "rule" to "made-up"))
        assertEquals(204, act("users/$uid", "action" to "ban", "rule" to "inappropriate", "note" to "Seen by an admin"))
        assertEquals(null, entryOf(id))
        assertEquals("owner-banned", get("libraries/$id").str("state"))
        val banned = get("users/$uid")
        assertEquals((banned.list("decisions").single() as Map<*, *>)["id"], banned["banned"])
        assertEquals("banned", json(send("PUT", "api/v1/libraries/$id/favorite", ByteArray(0), alice)).str("error"))
        assertEquals(204, act("users/$uid", "action" to "unban", "note" to "Our mistake"))
        assertEquals(409, act("users/$uid", "action" to "unban"))
        assertEquals(null, get("users/$uid")["banned"])
        assertTrue(entryOf(id) != null)
        // Signed out everywhere.
        assertEquals(204, act("users/$uid", "action" to "sign-out"))
        assertEquals(401, send("GET", "api/v1/me", session = alice).statusCode())
        // All of it in the audit log, newest first, by action or target, a page at a time.
        val log = get("audit").list("entries").map { (it as Map<*, *>)["action"] }
        assertEquals(listOf("user:sign-out", "user:unban", "user:unban", "user:ban", "user:ban"), log)
        assertEquals(2, get("audit?action=user:unban").list("entries").size)
        val page = get("audit?limit=2")
        assertEquals(2, page.list("entries").size)
        assertEquals(3, get("audit?offset=${page.long("next")}").list("entries").size)
        assertEquals(null, get("audit?offset=4")["next"])
        assertEquals("admin", (get("audit?target=$uid").list("entries").first() as Map<*, *>)["login"])
        // The same by the admins' web forms; an admins' page to come back to after signing in.
        val web = webSignIn("admin", "/admin/user/$uid")
        val token = Regex("data-token=\"([0-9a-f]+)\"").find(String(send("GET", "me", cookie = web).body()))!!.groupValues[1]
        assertEquals(303, post("web/admin-ban-user/$uid", mapOf("token" to token, "rule" to "other", "note" to "Spam", "back" to "/admin"), web).statusCode())
        assertTrue(get("users/$uid")["banned"] != null)
        assertEquals(303, post("web/admin-unban-user/$uid", mapOf("token" to token, "back" to "/admin"), web).statusCode())
        assertEquals(null, get("users/$uid")["banned"])
        assertEquals(303, post("web/admin-hide/$id", mapOf("token" to token, "back" to "/admin"), web).statusCode())
        assertEquals("hidden", get("libraries/$id").str("state"))
        assertEquals(303, post("web/admin-show/$id", mapOf("token" to token, "back" to "/admin"), web).statusCode())
        assertEquals(303, post("web/admin-sign-out/$uid", mapOf("token" to token, "back" to "/admin"), web).statusCode())
        // Not for anyone else.
        assertEquals("not_admin", json(send("GET", "api/v1/admin/search?q=a", session = signIn("bob"))).str("error"))
        assertEquals(403, send("GET", "api/v1/admin/users/$uid", session = signIn("bob")).statusCode())
    }

    @Test
    fun theAdminsWebPagesShowTheOverviewFilesAndLog() {
        val alice = signIn("alice")
        val id = json(send("POST", "api/v1/libraries", library("Alice's"), alice, "application/zip")).obj("library")!!.str("id")
        val uid = ((json(send("GET", "api/v1/admin/search?q=alice", session = signIn("admin"))).list("people").single() as Map<*, *>)["user"] as Number).toLong()
        val pages = listOf("admin/overview", "admin/search?q=a", "admin/user/$uid", "admin/library/$id", "admin/audit")
        // Signed out: sent to sign in, back to the page after; anyone else: a missing page like any other.
        val out = send("GET", "admin/overview")
        assertEquals(303, out.statusCode())
        assertTrue(out.headers().firstValue("Location").get().endsWith("sign-in?next=%2Fadmin%2Foverview"))
        val bob = webSignIn("bob", "/")
        for (p in pages) assertEquals(p, 404, send("GET", p, cookie = bob).statusCode())
        val admin = webSignIn("admin", "/admin/overview")
        fun page(path: String, language: String? = null): String {
            val r = send("GET", path, cookie = admin, language = language)
            assertEquals(path, 200, r.statusCode())
            assertEquals(path, "no-store", r.headers().firstValue("Cache-Control").get())
            // (The pages' CSP allows no style attributes.)
            return String(r.body()).also { assertFalse(path, it.contains(" style=")) }
        }
        // The overview: its periods, the charts (nothing counted yet is drawn as 0), no operator's site without its file.
        val overview = page("admin/overview")
        assertTrue(overview.contains("class=\"chart\"") && overview.contains("admin/overview?days=7") && overview.contains("Last 30 days"))
        assertFalse(overview.contains("Operator’s website"))
        assertTrue(page("admin/overview?days=365").contains("""href="/admin/overview?days=365" aria-current="true""""))
        assertTrue(page("admin/overview?days=12").contains("Last 30 days"))
        assertTrue(page("admin/overview", "zh-CN").contains("数据概览"))
        // Found by name; their file, its library's file, each with what admins can do there.
        val found = page("admin/search?q=ali")
        assertTrue(found.contains("admin/user/$uid") && found.contains("admin/library/$id"))
        assertTrue(page("admin/search?q=nobody-here").contains("Nothing found"))
        val file = page("admin/user/$uid")
        assertTrue(file.contains("@alice") && file.contains("web/admin-ban-user/$uid") && file.contains("web/admin-sign-out/$uid") && file.contains("Alice&#39;s"))
        assertEquals(404, send("GET", "admin/user/999999999", cookie = admin).statusCode())
        assertEquals(404, send("GET", "admin/library/no-such", cookie = admin).statusCode())
        // A report shows on the library's and its uploader's files without who sent it; on the sender's own file, as sent.
        val libPage = String(send("GET", "library/$id", cookie = bob).body())
        assertFalse(libPage.contains("admin/library/$id"))
        val bobToken = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(libPage)!!.groupValues[1]
        assertEquals(303, post("web/report/$id", mapOf("token" to bobToken, "reason" to "broken", "note" to "Nothing in it", "back" to "/library/$id"), bob).statusCode())
        val lib = page("admin/library/$id")
        assertTrue(lib.contains("Nothing in it") && lib.contains("web/admin-hide/$id") && lib.contains("web/admin-ban/$id"))
        assertFalse(lib.contains("bob"))
        assertTrue(page("admin/user/$uid").let { it.contains("Nothing in it") && !it.contains("bob") })
        val bobId = ((json(send("GET", "api/v1/admin/search?q=bob", session = signIn("admin"))).list("people").single() as Map<*, *>)["user"] as Number).toLong()
        assertTrue(page("admin/user/$bobId").contains("Nothing in it"))
        // The way there from the public pages, for admins only.
        assertTrue(String(send("GET", "library/$id", cookie = admin).body()).contains("admin/library/$id"))
        assertTrue(String(send("GET", "user/alice", cookie = admin).body()).contains("admin/user/$uid"))
        // What an admin did, in the log: who, what, and the file of what it was done to; narrowed by action.
        val token = Regex("name=\"token\" value=\"([0-9a-f]+)\"").find(lib)!!.groupValues[1]
        assertEquals(303, post("web/admin-hide/$id", mapOf("token" to token, "back" to "/admin/library/$id"), admin).statusCode())
        // (Failed once on a GitHub runner, never here: the page is printed if it happens again.)
        var log = ""
        if (!eventually { log = page("admin/audit"); log.contains("admin-hide") && log.contains("""href="/admin/library/$id"""") })
            fail("admin/audit: " + log.substringAfter("<main").take(3000))
        assertTrue(page("admin/audit?action=admin-hide").contains("class=\"chip\""))
        assertTrue(page("admin/audit?action=nothing-like-it").contains("Nothing found"))
        // Every admins' page leads to the others.
        assertTrue(page("admin").let { it.contains("admin/overview") && it.contains("admin/audit") })
    }

    @Test
    fun aCrowdIsTurnedAwayBeforeItCostsMemory() {
        val port = URI(base).port
        /** A request whose headers say [length] body bytes and whose body never comes; the socket, held open. */
        fun hold(path: String, length: Int, extra: String = "") = java.net.Socket("127.0.0.1", port).apply {
            soTimeout = 10_000
            getOutputStream().write("POST $path HTTP/1.1\r\nHost: x\r\nContent-Type: application/x-www-form-urlencoded\r\n${extra}Content-Length: $length\r\n\r\nx".toByteArray())
            getOutputStream().flush()
        }
        // A form sent signed out is answered before its body is read (it never comes here); signed in, the body may be
        // no larger than the form.
        hold("/web/like/x", 50_000).use { assertTrue(it.getInputStream().bufferedReader().readLine().orEmpty().contains(" 401 ")) }
        val alice = webSignIn("alice")
        assertEquals(413, send("POST", "web/like/x", ByteArray(10_000) { 'a'.code.toByte() }, type = "application/x-www-form-urlencoded", cookie = alice).statusCode())
        // A client's requests under way at once are few: more are told at once to come back (503, Retry-After); others
        // are not held up. (One client of its own, by the address the local proxy names: the pictures the server fetches
        // from its own stand-in for GitHub come from this machine too.)
        server.awaitBackground()
        val client = "X-Forwarded-For: 192.0.2.50\r\n"
        fun info(from: String?) = http.send(HttpRequest.newBuilder(URI(base + "api/v1/info")).apply { if (from != null) header("X-Forwarded-For", from) }.build(),
            HttpResponse.BodyHandlers.ofByteArray())
        // (A few more than the 8: a question asked below may take one's place for a moment, and that one is then refused.)
        val held = (1..12).map { hold("/api/v1/login", 1000, client) }
        try {
            var last = 0
            if (!eventually { last = info("192.0.2.50").statusCode(); last == 503 }) fail("with 12 requests held, still $last")
            val busy = info("192.0.2.50")
            assertEquals(503, busy.statusCode())
            assertEquals("busy", json(busy).str("error"))
            assertEquals("10", busy.headers().firstValue("Retry-After").orElse(""))
            assertEquals(200, info(null).statusCode())
            assertEquals(200, info("198.51.100.9").statusCode())
        } finally {
            held.forEach { it.close() }
        }
        assertTrue(eventually { info("192.0.2.50").statusCode() == 200 })
    }

    @Test
    fun aPagesPicturesHaveTheirOwnRoom() {
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Pictures", extra = (0 until Server.PICTURES_PER_CLIENT).associate { "com.p$it.x/icon.png" to png(16) }), alice, "application/zip")).obj("library")!!
        server.awaitBackground()
        val port = URI(base).port
        fun get(path: String, from: String) = HttpRequest.newBuilder(URI(base + path)).header("X-Forwarded-For", from).build()
        fun status(path: String, from: String) = http.send(get(path, from), HttpResponse.BodyHandlers.ofByteArray()).statusCode()
        val picture = "files/${lib.str("sha256")}/icon/0"
        /** A request that says a body comes, which never does. */
        fun hold(line: String, from: String) = java.net.Socket("127.0.0.1", port).apply {
            getOutputStream().write("$line HTTP/1.1\r\nHost: x\r\nX-Forwarded-For: $from\r\nContent-Length: 1000\r\n\r\nx".toByteArray())
            getOutputStream().flush()
        }
        // As many other requests as one client may have under way: its pictures still come, as many at once as it may have.
        // Pictures asked for with a body are among the others: it may never come, and holds a thread meanwhile.
        // (Twelve held, not eight: as above.)
        for ((line, from) in listOf("POST /api/v1/login" to "192.0.2.60", "GET /$picture" to "192.0.2.61")) {
            val held = (1..12).map { hold(line, from) }
            try {
                var last = 0
                if (!eventually { last = status("api/v1/info", from); last == 503 }) fail("$line: with 12 requests held, still $last")
                val asked = (0 until Server.PICTURES_PER_CLIENT).map { n ->
                    http.sendAsync(get("files/${lib.str("sha256")}/icon/$n", from), HttpResponse.BodyHandlers.ofByteArray()).thenApply { it.statusCode() }
                }
                assertEquals(line, List(Server.PICTURES_PER_CLIENT) { 200 }, asked.map { it.join() })
                // (A zip is no picture.)
                assertEquals(line, 503, status("files/${lib.str("sha256")}.zip", from))
            } finally {
                held.forEach { it.close() }
            }
            assertTrue(line, eventually { status("api/v1/info", from) == 200 })
        }
    }

    @Test
    fun theDaysCountersStayBounded() {
        // Past maxKeys a new key is refused like one over its allowance; everyone's totals still count; a count given
        // back to nothing frees its key.
        val d = DailyBytes(null, setOf("total"), maxKeys = 2)
        assertTrue(d.take("ip:a", 10, 100))
        assertTrue(d.take("ip:b", 10, 100))
        assertFalse(d.take("ip:c", 10, 100))
        assertTrue(d.take("ip:a", 10, 100))
        d.give("ip:b", 10)
        assertEquals(0L, d.used("ip:b"))
        assertTrue(d.take("ip:c", 10, 100))
        assertTrue(d.take("total", 10, 100))
    }

    @Test
    fun downloadsAreChargedOnlyWhenServedAndTheDaysTotalsSurviveARestart() {
        // The counts: all or none; only everyone's totals reach the disk (never an address's or a person's).
        val file = File(dir, "t.json")
        val d = DailyBytes(file, setOf("total"))
        assertEquals("b", d.takeAll(listOf(Triple("a", 10L, 100L), Triple("b", 200L, 100L))))
        assertEquals(0L, d.used("a"))
        assertEquals(null, d.takeAll(listOf(Triple("ip:x", 10L, 100L), Triple("total", 30L, 100L))))
        d.save()
        assertFalse(file.readText().contains("ip:"))
        assertEquals(30L, DailyBytes(file, setOf("total")).used("total"))
        assertEquals(0L, DailyBytes(file, setOf("total")).used("ip:x"))

        val alice = signIn("alice")
        val carol = signIn("carol")
        val bytes = library("Counted")
        val lib = json(send("POST", "api/v1/libraries", bytes, alice, "application/zip")).obj("library")!!
        val hers = json(send("POST", "api/v1/libraries?private=1", library("Carol's own"), carol, "application/zip")).obj("library")!!
        val size = bytes.size.toLong()
        val capped = { port: Int, url: String ->
            ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, userBytesPerDay = size * 3 / 2, bytesPerDay = size * 5 / 2)
        }
        restart(capped)
        val bob = signIn("bob")
        val url = "files/${lib.str("sha256")}.zip"
        fun anonymous(client: String) = http.send(HttpRequest.newBuilder(URI(base + url)).header("X-Forwarded-For", client).build(), HttpResponse.BodyHandlers.ofByteArray())
        // What isn't served costs nothing: HEAD, someone else's private library.
        repeat(3) { assertEquals(200, send("HEAD", url, session = bob).statusCode()) }
        repeat(3) { assertEquals(404, send("GET", "files/${hers.str("sha256")}.zip", session = bob).statusCode()) }
        // A signed-in user's bytes a day: beyond them, wait (429), not sign in.
        assertEquals(200, send("GET", url, session = bob).statusCode())
        val over = send("GET", url, session = bob)
        assertEquals(429, over.statusCode())
        assertEquals("rate_limited", json(over).str("error"))
        // Everyone's bytes in all count signed-in downloads too, and stay counted through a restart.
        assertEquals(200, anonymous("203.0.113.1").statusCode())
        restart(capped)
        val kept = File(dir, "traffic.json").readText()
        assertFalse(kept.contains("ip:") || kept.contains("user:"))
        val full = anonymous("203.0.113.2")
        assertEquals(429, full.statusCode())
        assertEquals("rate_limited", json(full).str("error"))
        assertEquals(429, send("GET", url, session = carol).statusCode())
    }

    @Test
    fun whatACrashLeftBehindIsCleanedAtStart() {
        val files = File(dir, "files")
        val old = System.currentTimeMillis() - 2 * 3_600_000L
        val stale = listOf("upload123.zip", "repo4.zip", "add5.zip", "preview6.tmp", "code7.tmp", "avatar8.tmp").map { File(files, it).apply { writeText("x"); setLastModified(old) } } +
            File(dir, "state.json.tmp").apply { writeText("x"); setLastModified(old) }
        // (One still being written, and files not of the server's own temporary names, stay.)
        val fresh = File(files, "upload9.zip").apply { writeText("x") }
        val other = File(files, "notes.zip").apply { writeText("x"); setLastModified(old) }
        restart()
        assertTrue(stale.none { it.exists() })
        assertTrue(fresh.exists() && other.exists())
    }

    @Test
    fun likesKeepsAndFollowsAreSavedTogetherAndRemakeOnlyWhatShowsThem() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val bobId = ("bob".hashCode().toLong() and 0x7fffffff) + 1
        val id = json(send("POST", "api/v1/libraries", library("Counted on"), alice, "application/zip")).obj("library")!!.str("id")
        // (The pictures fetched at signing in change the catalog: done first.)
        server.awaitBackground()
        fun etag() = send("GET", "api/v1/catalog").headers().firstValue("ETag").get()
        val before = etag()
        // Keeping and following change nothing the catalog shows: it isn't made again. The authors' list counts follows.
        assertEquals(200, send("PUT", "api/v1/libraries/$id/favorite", ByteArray(0), bob).statusCode())
        assertEquals(1, (json(send("PUT", "api/v1/authors/alice/follow", ByteArray(0), bob))["followers"] as Number).toInt())
        assertEquals(before, etag())
        assertEquals(1, ((json(send("GET", "api/v1/authors")).list("authors").single() as Map<*, *>)["followers"] as Number).toInt())
        // A like does (the catalog shows the count), at once.
        assertEquals(200, send("PUT", "api/v1/libraries/$id/like", ByteArray(0), bob).statusCode())
        assertEquals(1L, entryOf(id)!!["likes"])
        assertTrue(before != etag())
        // All on the disk within moments, and at the latest when the server stops.
        server.stop()
        val saved = Store(dir)
        assertEquals(1, saved.likeCount(id))
        assertEquals(listOf(id), saved.favoritesOf(bobId))
        assertEquals(1, saved.followerCounts().values.single())
    }

    @Test
    fun moderationHidesAndReversingShowsTheSameAgain() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val admin = signIn("admin")
        val id = json(send("POST", "api/v1/libraries", library("Supported"), alice, "application/zip")).obj("library")!!.str("id")
        val code = json(send("POST", "api/v1/me/codes", png(128), alice, "image/png")).str("id")
        val support = listOf(mapOf("kind" to "qr", "label" to "Pay", "value" to "wxp://f2f0Bad"), mapOf("kind" to "code", "label" to "Code", "value" to code))
        assertEquals(200, send("PUT", "api/v1/me/profile", body("name" to "Bad Name", "support" to support), alice).statusCode())
        fun entry() = entryOf(id)!!
        val shownSupport = entry()["support"]
        val codeUrl = "files/code-$code.png"
        assertEquals(2, (shownSupport as List<*>).size)
        assertEquals(200, send("GET", codeUrl).statusCode())
        // Reported by enough people: the name and the ways to support go out of sight together (a payment code can carry
        // the same as a name); the code's picture is theirs alone meanwhile.
        val why = body("reason" to "inappropriate")
        assertEquals(204, send("POST", "api/v1/users/alice/report", why, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/users/alice/report", why, carol).statusCode())
        assertEquals(null, entry()["support"])
        assertEquals(null, entry()["ownerName"])
        assertEquals(null, json(send("GET", "api/v1/authors/alice"))["support"])
        assertFalse(String(send("GET", "library/$id").body()).contains("code-$code"))
        assertEquals(404, send("GET", codeUrl).statusCode())
        assertEquals(200, send("GET", codeUrl, session = alice).statusCode())
        // Removed by an admin: still out of sight; kept for them as they wrote it; its picture not pruned.
        val uid = (json(send("GET", "api/v1/admin/queue", session = admin)).list("names").single() as Map<*, *>)["user"]
        assertEquals(204, send("POST", "api/v1/admin/users/$uid", body("action" to "remove-name", "rule" to "inappropriate"), admin).statusCode())
        val me = json(send("GET", "api/v1/me", session = alice))
        assertEquals("Bad Name", me.str("name"))
        assertEquals(2, me.list("support").size)
        assertEquals(true, me["nameHidden"])
        assertEquals(null, entry()["support"])
        server.pruneFiles(System.currentTimeMillis() + 2 * 86_400_000L)
        assertTrue(File(dir, "files/code-$code.png").exists())
        // Reversed: all of it shows again, unchanged.
        val d = me.list("decisions").single() as Map<*, *>
        assertEquals(204, send("POST", "api/v1/admin/decisions/${d["id"]}", body("action" to "overturn"), admin).statusCode())
        assertEquals(shownSupport, entry()["support"])
        assertEquals("Bad Name", entry()["ownerName"])
        assertEquals(200, send("GET", codeUrl).statusCode())
        // A ban holds them back too (nothing deleted); lifted, they show again as they were.
        assertEquals(204, send("POST", "api/v1/admin/users/$uid", body("action" to "ban", "rule" to "other", "note" to "Spam"), admin).statusCode())
        assertEquals(404, send("GET", codeUrl).statusCode())
        assertEquals(2, json(send("GET", "api/v1/me", session = alice)).list("support").size)
        val ban = json(send("GET", "api/v1/me", session = alice)).list("decisions").map { it as Map<*, *> }.last { it["kind"] == "account" }
        assertEquals(204, send("POST", "api/v1/admin/decisions/${ban["id"]}", body("action" to "overturn"), admin).statusCode())
        assertEquals(shownSupport, entry()["support"])
        assertEquals(200, send("GET", codeUrl).statusCode())
    }

    @Test
    fun anUploadLikeSomeonesPrivateLibraryIsTakenNotRefused() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val bytes = library("Kept close")
        val hers = json(send("POST", "api/v1/libraries?private=1", bytes, alice, "application/zip")).obj("library")!!.str("id")
        // The same file from someone else is taken as theirs: refusing it would tell them someone keeps it privately.
        val up = send("POST", "api/v1/libraries", bytes, bob, "application/zip")
        assertEquals(201, up.statusCode())
        val his = json(up).obj("library")!!.str("id")
        assertTrue(his != hers && entryOf(his) != null && entryOf(hers) == null)
        // One of them public at most: hers can't be made public while his is (in the catalog: nothing new to her).
        val dup = send("PUT", "api/v1/libraries/$hers/visibility", body("private" to false), alice)
        assertEquals(409, dup.statusCode())
        assertEquals("duplicate", json(dup).str("error"))
        assertEquals(409, send("POST", "api/v1/libraries", bytes, alice, "application/zip").statusCode())
        // The file is shared: his deleted, hers keeps it (still hers alone), and may be public now.
        assertEquals(204, send("DELETE", "api/v1/libraries/$his", session = bob).statusCode())
        assertEquals(200, send("GET", "files/${sha(bytes)}.zip", session = alice).statusCode())
        assertEquals(404, send("GET", "files/${sha(bytes)}.zip", session = bob).statusCode())
        assertEquals(false, json(send("PUT", "api/v1/libraries/$hers/visibility", body("private" to false), alice)).obj("library")!!["private"])
        assertTrue(entryOf(hers) != null)
        // Public, someone else's copy is refused as before.
        assertEquals(409, send("POST", "api/v1/libraries", bytes, bob, "application/zip").statusCode())

        // Content an admin took down in one library doesn't come back public through a private copy of it.
        val admin = signIn("admin")
        val other = library("Taken down elsewhere")
        val carols = json(send("POST", "api/v1/libraries?private=1", other, signIn("carol"), "application/zip")).obj("library")!!.str("id")
        val bobs = json(send("POST", "api/v1/libraries", other, bob, "application/zip")).obj("library")!!.str("id")
        assertEquals(204, send("POST", "api/v1/admin/libraries/$bobs", body("action" to "ban", "rule" to "copyright"), admin).statusCode())
        assertEquals(204, send("DELETE", "api/v1/libraries/$bobs", session = bob).statusCode())
        val carol = signIn("carol")
        val refused = send("PUT", "api/v1/libraries/$carols/visibility", body("private" to false), carol)
        assertEquals(403, refused.statusCode())
        assertEquals("taken_down", json(refused).str("error"))
        assertEquals(null, entryOf(carols))
    }

    @Test
    fun moderationTakesALibraryDownAndNeverDeletesIt() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val admin = signIn("admin")
        val adminWeb = webSignIn("admin", "/")
        fun lib(name: String, extra: String) = zip(mapOf(
            "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0", "version" to "1.0")).toByteArray(),
            "com.a$extra/monochrome.png" to png(64)))
        fun up(bytes: ByteArray, who: String = alice) = json(send("POST", "api/v1/libraries", bytes, who, "application/zip")).obj("library")!!.str("id")
        fun mine(who: String = alice) = json(send("GET", "api/v1/me", session = who))
        fun decisions() = mine().list("decisions").map { it as Map<*, *> }
        fun state(id: String) = mine().list("libraries").map { it as Map<*, *> }.firstOrNull { it["id"] == id }
        fun admin(path: String, vararg pairs: Pair<String, Any?>) = send("POST", "api/v1/admin/$path", body(*pairs), admin).statusCode()
        fun audit() = String(send("GET", "admin/audit", cookie = adminWeb).body())

        // The admin action "delete" is a take-down, as "ban" is: a rule (and for "other" a note), a decision, nothing deleted.
        val bytes = lib("Asked to delete", "1")
        val id = up(bytes)
        assertEquals(1L, json(send("PUT", "api/v1/libraries/$id/like", ByteArray(0), bob)).long("likes"))
        val before = entryOf(id)!!
        assertEquals(400, admin("libraries/$id", "action" to "delete"))
        assertEquals(400, admin("libraries/$id", "action" to "delete", "rule" to "other"))
        assertEquals(204, admin("libraries/$id", "action" to "delete", "rule" to "copyright", "note" to "Not theirs"))
        assertEquals(409, admin("libraries/$id", "action" to "delete", "rule" to "copyright"))
        assertEquals(null, entryOf(id))
        assertEquals(true, state(id)!!["hidden"])
        assertTrue(File(dir, "files/${sha(bytes)}.zip").exists())
        assertEquals(200, send("GET", "files/${sha(bytes)}.zip", session = alice).statusCode())
        // Its uploader is told (the app's list and the web page) and may appeal; the admins' log says what was done.
        val d = decisions().single()
        assertEquals("library", d["kind"]); assertEquals(id, d["library"]); assertEquals("Not theirs", d["note"]); assertEquals(true, d["canAppeal"])
        assertTrue(String(send("GET", "me", cookie = webSignIn("alice")).body()).let { it.contains("Not theirs") && it.contains("web/appeal/${d["id"]}") })
        assertTrue(audit().let { it.contains("library:ban") && it.contains("admin/library/$id") })
        assertEquals(204, send("POST", "api/v1/decisions/${d["id"]}/appeal", body("text" to "I drew these"), alice).statusCode())
        assertEquals("pending", decisions().single()["status"])
        // Reversed: back as it was, the same file, its likes kept.
        assertEquals(204, admin("decisions/${d["id"]}", "action" to "overturn", "answer" to "Licence found"))
        val after = entryOf(id)!!
        for (key in listOf("name", "version", "sha256", "size", "url", "previews", "likes", "updated")) assertEquals(key, before[key], after[key])
        assertEquals(sha(bytes), sha(send("GET", after["url"] as String, session = bob).body()))
        assertEquals("overturned", decisions().single()["status"])

        // An admin's DELETE of someone else's library: the same take-down, the rule and note in the body.
        val second = up(lib("Deleted by an admin", "2"))
        assertEquals(400, send("DELETE", "api/v1/libraries/$second", session = admin).statusCode())
        assertTrue(entryOf(second) != null)
        assertEquals(204, send("DELETE", "api/v1/libraries/$second", body("rule" to "inappropriate"), admin).statusCode())
        assertEquals(null, entryOf(second))
        assertEquals(true, state(second)!!["hidden"])
        assertEquals(true, decisions().single { it["library"] == second }["canAppeal"])
        assertTrue(audit().contains("admin/library/$second"))
        // ("show" reverses it.)
        assertEquals(204, admin("libraries/$second", "action" to "show"))
        assertTrue(entryOf(second) != null)
        assertEquals("overturned", decisions().single { it["library"] == second }["status"])
        // From the web form too: someone else's library is taken down, not deleted.
        val third = up(lib("Deleted on the web", "3"))
        val token = Regex("data-token=\"([0-9a-f]+)\"").find(String(send("GET", "me", cookie = adminWeb).body()))!!.groupValues[1]
        assertEquals(400, post("web/delete/$third", mapOf("token" to token), adminWeb).statusCode())
        assertEquals(303, post("web/delete/$third", mapOf("token" to token, "rule" to "broken", "note" to "Empty", "back" to "/admin"), adminWeb).statusCode())
        assertEquals(true, state(third)!!["hidden"])
        assertEquals("Empty", decisions().single { it["library"] == third }["note"])
        // Not an admin: refused, as before.
        assertEquals(403, send("DELETE", "api/v1/libraries/$third", body("rule" to "broken"), bob).statusCode())

        // An admin's own library is theirs to delete: deleted, files and all, no decision.
        val ownBytes = lib("The admin's own", "4")
        val own = up(ownBytes, admin)
        assertEquals(204, send("DELETE", "api/v1/libraries/$own", session = admin).statusCode())
        assertTrue(mine(admin).list("libraries").isEmpty())
        assertTrue(mine(admin).list("decisions").isEmpty())
        assertFalse(File(dir, "files/${sha(ownBytes)}.zip").exists())
    }

    @Test
    fun theOperatorsCommandLineTakesDownWithADecisionToo() {
        val alice = signIn("alice")
        fun mine() = json(send("GET", "api/v1/me", session = alice))
        fun decisions() = mine().list("decisions").map { it as Map<*, *> }
        val bytes = library("Operator's case")
        val id = json(send("POST", "api/v1/libraries", bytes, alice, "application/zip")).obj("library")!!.str("id")
        val before = entryOf(id)!!
        // (Written while the server is stopped, as the command line requires.)
        restart(offline = {
            val store = Store(dir)
            fun refused(vararg args: String) = assertThrows(IllegalArgumentException::class.java) { moderate(store, args.toList()) }
            // There is no deleting; a take-down needs a known rule, and "other" a note.
            refused("delete", id)
            refused("takedown", id)
            refused("takedown", id, "made-up")
            refused("takedown", id, "other")
            refused("takedown", "nope", "copyright")
            assertTrue(store.get(id) != null && store.decisions().isEmpty())
            assertEquals("takedown: $id", moderate(store, listOf("takedown", id, "copyright", "Reported", "by", "its", "author")))
            refused("takedown", id, "copyright")
            assertEquals(listOf(0L to "library:ban"), store.auditLog().map { it.admin to it.action })
            store.flush()
        })
        // Hidden, kept, and its uploader told; they may appeal.
        assertEquals(null, entryOf(id))
        assertTrue(File(dir, "files/${sha(bytes)}.zip").exists())
        val d = decisions().single()
        assertEquals(id, d["library"]); assertEquals("Reported by its author", d["note"]); assertEquals(true, d["canAppeal"])
        assertEquals("copyright", (json(send("GET", "api/v1/me/export", session = alice)).list("decisions").single() as Map<*, *>)["rule"])
        assertEquals(204, send("POST", "api/v1/decisions/${d["id"]}/appeal", body("text" to "It is mine"), alice).statusCode())
        assertEquals("pending", decisions().single()["status"])
        // "show" from the command line reverses it: back as it was, the same file.
        restart(offline = {
            val store = Store(dir)
            assertEquals("show: $id", moderate(store, listOf("show", id)))
            assertEquals(listOf(0L to "library:show", 0L to "library:ban"), store.auditLog().map { it.admin to it.action })
            store.flush()
        })
        val after = entryOf(id)!!
        for (key in listOf("name", "version", "sha256", "size", "updated")) assertEquals(key, before[key], after[key])
        assertEquals(sha(bytes), sha(send("GET", after["url"] as String).body()))
        assertEquals("overturned", decisions().single()["status"])
    }

    @Test
    fun pagesForSomeoneSignedInStayInTheirBrowser() {
        assertEquals("no-cache", send("GET", "").headers().firstValue("Cache-Control").orElse(""))
        val alice = webSignIn("alice")
        for (path in listOf("", "me", "account", "authors", "no/such/page")) {
            assertEquals(path, "private, no-cache", send("GET", path, cookie = alice).headers().firstValue("Cache-Control").orElse(""))
        }
        // (Sign-in steps are never kept.)
        assertEquals("no-store", send("GET", "login/nope").headers().firstValue("Cache-Control").orElse(""))
    }

    @Test
    fun onHttpsTheSessionCookieIsTheSitesAlone() {
        // (The address users reach is https, a proxy in front adding TLS; the tests talk to the plain port behind it.)
        server.stop()
        val port = nextPort()
        base = "http://127.0.0.1:$port/"
        val store = Store(dir)
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = "https://127.0.0.1:$port/", mockGithub = true), store).also { it.start() }
        val (secret, _) = store.newSession("alice", 4242, 90)
        // Read from the __Host- cookie only: one of before, without the prefix, is not (signed out once).
        val me = send("GET", "me", cookie = "__Host-ht_session=$secret")
        assertEquals(200, me.statusCode())
        assertEquals(303, send("GET", "me", cookie = "ht_session=$secret").statusCode())
        // Signing out clears it (Secure, Path=/, no Domain, as the prefix requires) and the one of before.
        val token = Regex("data-token=\"([0-9a-f]+)\"").find(String(me.body()))!!.groupValues[1]
        val out = post("sign-out", mapOf("token" to token), "__Host-ht_session=$secret")
        assertEquals(303, out.statusCode())
        val cookies = out.headers().allValues("Set-Cookie")
        val cleared = cookies.single { it.startsWith("__Host-ht_session=") }
        assertTrue(cleared.contains("; Secure") && cleared.contains("Path=/;") && !cleared.contains("Domain"))
        assertTrue(cookies.any { it.startsWith("ht_session=;") && it.contains("Max-Age=0") })
        assertEquals(303, send("GET", "me", cookie = "__Host-ht_session=$secret").statusCode())
    }

    @Test
    fun workBegunBeforeAnAccountOrLibraryWentDoesntBringItBack() {
        val store = Store(File(dir, "other"))
        store.newSession("dora", 77, 90)
        assertTrue(store.changeProfile(77, "dora") { it.copy(githubAvatarAt = 1) } != null)
        store.deleteAccount(77, "dora")
        // (A picture fetched in the background arriving now, or any change begun before the deletion: no profile made.)
        assertEquals(null, store.changeProfile(77, "dora") { it.copy(githubAvatarAt = 2) })
        assertEquals(null, store.profile(77))
        // Signed in again: a new account, which may have one.
        store.newSession("dora", 77, 90)
        assertTrue(store.changeProfile(77, "dora") { it.copy(githubAvatarAt = 3) } != null)
        // A library deleted meanwhile isn't brought back by a change made on it as it was.
        val l = Library("abc", "dora", 77, "Gone", "", "", emptyMap(), "CC0 1.0", null, "1", 0, 1, 10, "0".repeat(64), emptyList(), created = 1, updated = 1)
        store.put(l)
        store.remove(l.id)
        assertEquals(null, store.update(l.id) { it.copy(private = true) })
        assertEquals(null, store.get(l.id))
    }

    /** [b] with every [from] (ASCII, as long as [to]) written as [to]: two entries given one name, as no zip tool writes. */
    private fun renamedIn(b: ByteArray, from: String, to: String): ByteArray {
        require(from.length == to.length)
        val f = from.toByteArray()
        val out = b.copyOf()
        for (i in 0..out.size - f.size) if (f.indices.all { out[i + it] == f[it] }) to.toByteArray().copyInto(out, i)
        return out
    }

    @Test
    fun aliasBombsAndNamesGivenTwiceAreRefused() {
        val alice = signIn("alice")
        val icon = png(64)
        fun info(name: String, aliases: Map<String, String> = emptyMap()) =
            Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0", "aliases" to aliases)).toByteArray()
        // 20 000 aliases of an app with 3 000 images: a zip of a few hundred KB every app would make 60 million icons of.
        val bomb = zip(mapOf("hometint-library.json" to info("Bomb", (1..20_000).associate { "com.example.a$it" to "com.a" })) +
            (0 until 3000).associate { "d$it/com.a.png" to icon })
        val refused = send("POST", "api/v1/libraries", bomb, alice, "application/zip")
        assertEquals(413, refused.statusCode())
        assertEquals("too_large", json(refused).str("error"))
        // Within reach, aliases count as the app counts them: also images outside their app's folder.
        val few = zip(mapOf("hometint-library.json" to info("Few", mapOf("com.b" to "com.a")), "com.a/monochrome.png" to icon, "d1/com.a.png" to icon))
        assertEquals(4L, json(send("POST", "api/v1/libraries", few, alice, "application/zip")).obj("library")!!["mono"])
        // One name given twice: the small cover checked, a 9000 px one under that name read for the preview. Refused.
        val big = icon.copyOf().also { b -> for (i in 16..23 step 4) { b[i] = 0; b[i + 1] = 0; b[i + 2] = 0x23; b[i + 3] = 0x28 } }
        val twice = renamedIn(zip(mapOf("hometint-library.json" to info("Twice"), "cover.png" to icon, "covex.png" to big, "com.a/icon.png" to icon)),
            "covex.png", "cover.png")
        val f = File(dir, "twice.zip").apply { writeBytes(twice) }
        assertEquals("unsafe_paths", runCatching { Validator.check(f) }.exceptionOrNull()?.let { (it as Rejected).code })
        assertEquals("unsafe_paths", json(send("POST", "api/v1/libraries", twice, alice, "application/zip")).str("error"))
        // ("\" and "/" telling two names apart: the same.)
        val slashes = zip(mapOf("hometint-library.json" to info("Slashes"), "com.a/icon.png" to icon, "com.a\\icon.png" to big))
        assertEquals("unsafe_paths", json(send("POST", "api/v1/libraries", slashes, alice, "application/zip")).str("error"))
    }

    @Test
    fun aLibrarysPageShowsItsIconsAPartAtATime() {
        val alice = signIn("alice")
        val icon = png(16)
        val long = "com." + "a".repeat(200) + "/com." + "B".repeat(200)
        fun lib(mono: Int, color: Int, aliases: Map<String, String> = emptyMap()) = zip(
            mapOf("hometint-library.json" to Json.write(mapOf("format" to 2, "name" to "Many", "license" to "CC0 1.0", "aliases" to aliases)).toByteArray()) +
                (0 until mono).associate { "com.m$it.x/monochrome.png" to icon } + (0 until color).associate { "com.c$it.x/icon.png" to icon })
        val made = json(send("POST", "api/v1/libraries", lib(Web.ICONS_PAGE * 2 + 10, 3, mapOf(long to "com.m0.x")), alice, "application/zip")).obj("library")!!
        val id = made.str("id")
        fun page(query: String = "") = String(send("GET", "library/$id$query").body())
        fun icons(page: String) = Regex("files/${made.str("sha256")}/icon/([0-9]+)\"").findAll(page).map { it.groupValues[1].toInt() }.toList()
        val next = "library/$id?icons="
        // The first of each kind, and the way to the next where the list is cut; the figures count them all.
        val first = page()
        assertEquals((0 until Web.ICONS_PAGE).toList() + (490 until 493), icons(first))
        assertTrue(first.contains("$next${Web.ICONS_PAGE}#icons-mono\"") && !first.contains("#icons-color\""))
        assertTrue(first.contains("<span class=\"stat-value\">491</span>"))
        assertTrue(first.contains("title=\"com.m0.x\""))
        // The next ones only, back to the library by its name, signing in and the shared picture as on the first.
        val second = page("?icons=${Web.ICONS_PAGE}")
        assertEquals((Web.ICONS_PAGE until Web.ICONS_PAGE * 2).toList(), icons(second))
        assertTrue(second.contains("<nav class=\"crumbs\"><a href=\"/library/$id\">") && second.contains("<bdi>Many</bdi></span></a></nav>"))
        fun kept(page: String) = Regex("sign-in\\?next=[^\"]*|og:image\" content=\"[^\"]*").findAll(page).map { it.value }.toList()
        assertEquals(kept(first), kept(second))
        // The last ones, an app sharing another's icon among them: its long name is left out.
        val last = page("?icons=${Web.ICONS_PAGE * 2}")
        assertEquals((Web.ICONS_PAGE * 2 until Web.ICONS_PAGE * 2 + 10).toList() + 0, icons(last))
        assertFalse(last.contains("?icons=") || last.contains(long))
        assertTrue(last.contains("icon/0\" alt=\"\" loading"))
        // Past the end, or no number: the first ones.
        for (q in listOf("?icons=100000", "?icons=-5", "?icons=x", "?icons=")) assertEquals(q, icons(first), icons(page(q)))
        // The admins' page of it: the same parts, on that page.
        val admin = webSignIn("admin")
        fun forAdmins(query: String = "") = String(send("GET", "admin/library/$id$query", cookie = admin).body())
        assertEquals(icons(first), icons(forAdmins()))
        assertTrue(forAdmins().contains("\"/admin/library/$id?icons=${Web.ICONS_PAGE}#icons-mono\""))
        assertEquals(icons(second), icons(forAdmins("?icons=${Web.ICONS_PAGE}")))
    }

    @Test
    fun theListsOfIconsInMemoryAreBoundedByWhatIsInThem() {
        fun make(name: String, icons: Int) = File(dir, "$name.zip").writeBytes(zip(
            mapOf("hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name)).toByteArray()) + (0 until icons).associate { "com.a$it.x/icon.png" to png(16) }))
        // (A list no longer in memory can't be made again once its zip is gone.)
        fun gone(name: String) = File(dir, "$name.zip").delete()
        val icons = LibraryIcons(dir, max = 3, maxListed = 40)
        for (name in listOf("a", "b", "c", "d")) {
            make(name, 5)
            assertEquals(5, icons.index(name)!!.cells.size)
            gone(name)
        }
        // By their number: the least recently used went.
        assertNull(icons.index("a"))
        assertTrue(icons.index("b") != null && icons.index("d") != null)
        // By their icons: one of 30 icons (and images) is over the limit alone, and stays as the newest.
        make("large", 30)
        assertEquals(30, icons.index("large")!!.images.size)
        gone("large")
        assertTrue(icons.index("large") != null)
        assertTrue(listOf("b", "c", "d").all { icons.index(it) == null })
        make("e", 5)
        assertEquals(5, icons.index("e")!!.cells.size)
        assertNull(icons.index("large").takeIf { gone("e") })
    }

    @Test
    fun contentTakenDownIsKnownByItsIconsAndItsUploaderWaitsForAnAdmin() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val dave = signIn("dave")
        val admin = signIn("admin")
        fun lib(name: String, icon: ByteArray = png(64), top: String = "") = zip(mapOf(
            top + "hometint-library.json" to Json.write(mapOf("format" to 2, "name" to name, "license" to "CC0 1.0")).toByteArray(),
            top + "com.a/monochrome.png" to icon, top + "com.b/icon.png" to icon))
        fun up(bytes: ByteArray, who: String) = json(send("POST", "api/v1/libraries", bytes, who, "application/zip"))
        fun listed() = json(send("GET", "api/v1/catalog")).list("libraries").map { (it as Map<*, *>)["id"] }
        fun admin(path: String, vararg pairs: Pair<String, Any?>) = send("POST", "api/v1/admin/$path", body(*pairs), admin).statusCode()
        fun reuploads(who: String) = json(send("GET", "api/v1/me/export", session = who)).list("incidents").count { (it as Map<*, *>)["kind"] == "reupload" }
        val reason = body("reason" to "inappropriate")

        // Taken down: the same icons in another zip (another name, in a top folder: other bytes) are refused from anyone.
        val first = up(lib("Original"), alice).obj("library")!!.str("id")
        assertEquals(204, admin("libraries/$first", "action" to "ban", "rule" to "copyright", "note" to "Not theirs"))
        assertEquals("taken_down", up(lib("Not the same at all"), bob).str("error"))
        assertEquals("taken_down", up(lib("Wrapped", top = "Wrapped/"), carol).str("error"))
        assertEquals(1, reuploads(bob))
        // Its uploader, with a take-down this month: what she sends waits for an admin, even what is changed past recognition.
        val next = up(lib("Something else", png(48)), alice).obj("library")!!
        assertEquals(true, next["hidden"])
        assertFalse(next.str("id") in listed())

        // Hidden by reports, deleted by its uploader before anyone decided, a byte changed and sent again by another
        // account: hidden again, for the admin it never reached.
        val second = up(lib("Second", png(80)), dave).obj("library")!!.str("id")
        assertTrue(second in listed())
        assertEquals(204, send("POST", "api/v1/libraries/$second/report", reason, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/libraries/$second/report", reason, carol).statusCode())
        assertFalse(second in listed())
        assertEquals(204, send("DELETE", "api/v1/libraries/$second", session = dave).statusCode())
        val frank = signIn("frank")
        val again = up(lib("Second, changed", png(80)), frank).obj("library")!!
        assertEquals(true, again["hidden"])
        assertEquals(1, reuploads(frank))
        // Dave, who deleted his while it waited, waits for an admin with what he sends next, for a while.
        assertEquals(true, up(lib("Fresh", png(96)), dave).obj("library")!!["hidden"])
        // As does anyone with a library waiting for an admin (frank's above): until an admin decided.
        val waiting = up(lib("Frank's own", png(112)), frank).obj("library")!!
        assertEquals(true, waiting["hidden"])
        assertEquals(204, admin("libraries/${again.str("id")}", "action" to "show"))
        assertEquals(204, admin("libraries/${waiting.str("id")}", "action" to "show"))
        val later = up(lib("Frank's later", png(120)), frank).obj("library")!!
        assertEquals(false, later["hidden"])
        assertTrue(later.str("id") in listed())
        // Libraries and decisions kept before fingerprints were: worked out from the zips at start.
        restart(offline = {
            val state = File(dir, "state.json")
            state.writeText(state.readText().replace(Regex(",\"print\":\"[0-9a-f]*\""), ""))
            assertFalse(state.readText().contains("\"print\""))
        })
        assertEquals("taken_down", up(lib("After a restart"), signIn("erin")).str("error"))
        assertTrue(File(dir, "state.json").readText().contains("\"print\""))
    }

    @Test
    fun onlyAuthorsAreReportedAndOnlyForWhatTheyShow() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        server.awaitBackground()
        val text = body("reason" to "inappropriate", "note" to "rude")
        val avatar = body("reason" to "avatar")
        fun report(login: String, b: ByteArray, who: String = alice) = send("POST", "api/v1/users/$login/report", b, who).statusCode()
        // Bob signed in (he has a profile: his picture was fetched) and wrote a name, but has no library in the catalog:
        // the same 404 as someone who never came, for his text and his picture.
        assertEquals(200, send("PUT", "api/v1/me/profile", body("name" to "Bob B"), bob).statusCode())
        assertEquals(404, report("bob", text))
        assertEquals(404, report("bob", avatar))
        assertEquals(404, report("nobody", text))
        // A library only he sees: still not an author.
        assertEquals(201, send("POST", "api/v1/libraries?private=1", library("Bob's"), bob, "application/zip").statusCode())
        assertEquals(404, report("bob", text))
        // In the catalog: what he shows may be reported.
        assertEquals(201, send("POST", "api/v1/libraries", library("Bob's public"), bob, "application/zip").statusCode())
        assertEquals(204, report("bob", text))
        assertEquals(204, report("bob", avatar))
        // An author who shows no text: nothing of it to report; their picture, yes.
        assertEquals(201, send("POST", "api/v1/libraries", library("Alice's"), alice, "application/zip").statusCode())
        assertEquals(404, report("alice", text, bob))
        assertEquals(204, report("alice", avatar, bob))
        // A picture they chose not to show: nothing to report.
        assertEquals(200, send("PUT", "api/v1/me/profile", body("avatar" to "none"), alice).statusCode())
        assertEquals(404, report("alice", avatar, signIn("carol")))
    }

    @Test
    fun aZipAnotherLibraryOfTheirsHoldsIsNoNewVersionOfThisOne() {
        val alice = signIn("alice")
        val held = library("Held")
        val kept = json(send("POST", "api/v1/libraries?private=1", held, alice, "application/zip")).obj("library")!!.str("id")
        val other = json(send("POST", "api/v1/libraries", library("Other"), alice, "application/zip")).obj("library")!!.str("id")
        fun state(id: String) = json(send("GET", "api/v1/me", session = alice)).list("libraries").map { it as Map<*, *> }.single { it["id"] == id }
        // As a new version of the other (public) library: refused, and the library holding that zip stays as it was.
        val r = send("POST", "api/v1/libraries?replace=$other", held, alice, "application/zip")
        assertEquals(409, r.statusCode())
        assertEquals("duplicate", json(r).str("error"))
        assertEquals(true, state(kept)["private"])
        assertEquals("Other", state(other)["name"])
        // From a repository linked to it, the same: its release is that zip, and nothing about the one holding it changes.
        File(dir, "mock-releases/alice/held").apply { mkdirs() }.resolve("held.hometint.zip").writeBytes(held)
        val linked = send("PUT", "api/v1/libraries/$other/repo", body("repo" to "alice/held"), alice)
        assertEquals(409, linked.statusCode())
        assertEquals("duplicate", json(linked).str("error"))
        assertEquals(true, state(kept)["private"])
        assertEquals("Other", state(other)["name"])
        // The same zip as a new upload: only who sees it changes, as before.
        assertEquals(200, send("POST", "api/v1/libraries", held, alice, "application/zip").statusCode())
        assertEquals(false, state(kept)["private"])
    }

    @Test
    fun aUserKeepsTheirNewestSessionsAndExpiredOnesGo() {
        val store = Store(File(dir, "sessions"))
        val secrets = (1..12).map { store.newSession("alice", 7, 90).first }
        val other = store.newSession("bob", 8, 90).first
        assertEquals(Store.SESSIONS_PER_USER, store.sessionsOf(7).size)
        // (The oldest went; the newest and another user's stay.)
        assertEquals(null, store.session(secrets[0]))
        assertEquals(null, store.session(secrets[1]))
        assertTrue(store.session(secrets[2]) != null && store.session(secrets[11]) != null && store.session(other) != null)
        // Expired ones are forgotten, not only refused.
        store.newSession("carol", 9, -1)
        assertEquals(1, store.sessionsOf(9).size)
        store.pruneSessions()
        assertEquals(0, store.sessionsOf(9).size)
        assertEquals(Store.SESSIONS_PER_USER, Store(File(dir, "sessions")).sessionsOf(7).size)
    }

    @Test
    fun aFileSharedWithALibraryBeingRemovedStaysWithTheOnePublished() {
        val store = Store(File(dir, "race"))
        val sha = "a".repeat(64)
        fun lib(id: String) = Library(id, "dora", 77, "Shared", "", "", emptyMap(), "CC0 1.0", null, "1", 1, 0, 10, sha, emptyList(), created = 1, updated = 1)
        repeat(40) { i ->
            File(store.files, "$sha.zip").writeBytes(byteArrayOf(1))
            store.put(lib("x$i"))
            val tmp = File.createTempFile("upload", ".zip", store.files).apply { writeBytes(byteArrayOf(1)) }
            // (Published while the only other library holding the file is removed: never left without it.)
            val publish = Thread { store.publish(listOf(tmp to "$sha.zip"), lib("y$i"), null) }
            val remove = Thread { store.remove("x$i") }
            publish.start(); remove.start()
            publish.join(); remove.join()
            assertTrue("round $i", File(store.files, "$sha.zip").isFile)
            store.remove("y$i")
            assertFalse(File(store.files, "$sha.zip").exists())
        }
    }

    @Test
    fun limitsCountEachKeyForItsOwnWindow() {
        val limiter = RateLimiter()
        assertTrue(limiter.allows("minute", 1, 60_000))
        assertTrue(limiter.allows("day", 1, 86_400_000))
        assertFalse(limiter.allows("minute", 1, 60_000))
        // Ten minutes on: the minute's count is gone, the day's stays.
        limiter.prune(System.currentTimeMillis() + 600_000)
        assertEquals(1, limiter.size())
        assertTrue(limiter.allows("minute", 1, 60_000))
        assertFalse(limiter.allows("day", 1, 86_400_000))
    }

    @Test
    fun signInsAreHeldByCookiesOnlyThisSiteSetsAndOtherSitesCantStartThem() {
        fun get(path: String, vararg headers: Pair<String, String>) = http.send(HttpRequest.newBuilder(URI(base + path))
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build(), HttpResponse.BodyHandlers.ofByteArray())
        // Another site's picture, frame or script asking for a sign-in: refused, nothing started.
        val image = get("sign-in", "Sec-Fetch-Dest" to "image", "Sec-Fetch-Site" to "cross-site", "Sec-Fetch-Mode" to "no-cors")
        assertEquals(403, image.statusCode())
        assertTrue(image.headers().allValues("Set-Cookie").isEmpty())
        assertEquals(403, get("sign-in", "Sec-Fetch-Dest" to "iframe", "Sec-Fetch-Site" to "cross-site").statusCode())
        assertEquals(403, get("sign-in", "Sec-Fetch-Dest" to "empty", "Sec-Fetch-Site" to "cross-site").statusCode())
        // A link on another site: a page here asks first (its button, a link of this site's own, starts it).
        val link = get("sign-in?next=/saved", "Sec-Fetch-Dest" to "document", "Sec-Fetch-Site" to "cross-site", "Sec-Fetch-Mode" to "navigate")
        assertEquals(200, link.statusCode())
        assertTrue(link.headers().allValues("Set-Cookie").isEmpty())
        assertTrue(String(link.body()).contains("sign-in?next=%2Fsaved"))
        // From this site's pages, the site next door, or the app opening the browser: started.
        for (site in listOf("same-origin", "same-site", "none")) {
            assertEquals(303, get("sign-in", "Sec-Fetch-Dest" to "document", "Sec-Fetch-Site" to site, "Sec-Fetch-Mode" to "navigate").statusCode())
        }
        // On http (this machine): a plain cookie for the whole site.
        val plain = get("sign-in").headers().allValues("Set-Cookie").single()
        assertTrue(plain.startsWith("ht_login=") && plain.contains("; Path=/;") && !plain.contains("Secure"))

        // On https: __Host-ht_login (Secure, Path=/, no Domain); the cookie of before goes; only the new one holds a sign-in.
        restart(make = { port, _ ->
            ServerConfig(port = port, dataDir = dir, publicUrl = "https://hometint.test/", githubClientId = "id", githubClientSecret = "secret")
        })
        val start = get("sign-in")
        assertEquals(303, start.statusCode())
        val cookies = start.headers().allValues("Set-Cookie")
        val held = cookies.single { it.startsWith("__Host-ht_login=") }
        assertTrue(held.contains("; Path=/;") && held.endsWith("; Secure") && !held.contains("Domain"))
        assertTrue(cookies.any { it.startsWith("ht_login=;") && it.contains("Path=/login") && it.contains("Max-Age=0") })
        val page = start.headers().firstValue("Location").get().removePrefix("https://hometint.test/")
        val nonce = held.substringBefore(';').substringAfter('=')
        assertEquals(200, get(page, "Cookie" to "__Host-ht_login=$nonce").statusCode())
        assertEquals(409, get(page, "Cookie" to "ht_login=$nonce").statusCode())
        // The app's sign-in page takes its browser the same way.
        val app = json(send("POST", "api/v1/login", body("challenge" to Server.challengeOf(rnd(48)), "app" to APP)))
        val opened = get(app.str("url").removePrefix("https://hometint.test/"))
        assertEquals(200, opened.statusCode())
        assertTrue(opened.headers().allValues("Set-Cookie").any { it.startsWith("__Host-ht_login=") && it.endsWith("; Secure") })
    }

    @Test
    fun reportsAnAdminOverruledDontHideTheSameContentAgain() {
        val alice = signIn("alice")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val admin = signIn("admin")
        val reason = body("reason" to "inappropriate")
        fun listed() = json(send("GET", "api/v1/catalog")).list("libraries").map { (it as Map<*, *>)["id"] }
        fun report(id: String, who: String) = assertEquals(204, send("POST", "api/v1/libraries/$id/report", reason, who).statusCode())
        val lib = json(send("POST", "api/v1/libraries", library("Fine"), alice, "application/zip")).obj("library")!!.str("id")
        report(lib, bob)
        report(lib, carol)
        assertFalse(lib in listed())
        assertEquals(204, send("POST", "api/v1/admin/libraries/$lib", body("action" to "show"), admin).statusCode())
        assertTrue(lib in listed())
        // The same accounts at once again: kept for the admin, but the same content stays in the catalog.
        report(lib, bob)
        report(lib, carol)
        assertTrue(lib in listed())
        assertEquals(2, json(send("GET", "api/v1/admin/reports", session = admin)).list("reports").count { (it as Map<*, *>)["library"] == lib })
        // Others still count.
        report(lib, signIn("dave"))
        report(lib, signIn("erin"))
        assertFalse(lib in listed())
        // A new version is new content: what they say of it counts again.
        assertEquals(204, send("POST", "api/v1/admin/libraries/$lib", body("action" to "show"), admin).statusCode())
        assertEquals(201, send("POST", "api/v1/libraries?replace=$lib", library("Fine, changed"), alice, "application/zip").statusCode())
        report(lib, bob)
        report(lib, carol)
        assertFalse(lib in listed())

        // A name the same way.
        assertEquals(200, send("PUT", "api/v1/me/profile", body("name" to "Plain Name"), alice).statusCode())
        fun name() = json(send("GET", "api/v1/authors/alice"))["name"]
        fun reportName(who: String) = assertEquals(204, send("POST", "api/v1/users/alice/report", reason, who).statusCode())
        // (Her library shown again, so she is an author.)
        assertEquals(204, send("POST", "api/v1/admin/libraries/$lib", body("action" to "show"), admin).statusCode())
        reportName(bob)
        reportName(carol)
        assertEquals(null, name())
        val user = (json(send("GET", "api/v1/admin/queue", session = admin)).list("names").single() as Map<*, *>)["user"]
        assertEquals(204, send("POST", "api/v1/admin/users/$user", body("action" to "show-name"), admin).statusCode())
        assertEquals("Plain Name", name())
        reportName(bob)
        reportName(carol)
        assertEquals("Plain Name", name())
        // Written anew, it is new text.
        assertEquals(200, send("PUT", "api/v1/me/profile", body("name" to "Other Name"), alice).statusCode())
        reportName(bob)
        reportName(carol)
        assertEquals(null, name())
    }

    @Test
    fun filesOthersMaySeeAreCachedOnlyAsLongAsTheyMayBeShown() {
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Cached"), alice, "application/zip")).obj("library")!!
        fun cache(url: String, who: String? = null) = send("GET", url, session = who).headers().firstValue("Cache-Control").orElse("")
        val zipUrl = lib.str("url")
        val preview = (lib["previews"] as List<*>).first() as String
        // In the catalog: the zip for a year in the downloader's own browser only, previews for a day anywhere.
        assertEquals("private, max-age=31536000, immutable", cache(zipUrl))
        assertEquals("public, max-age=86400", cache(preview))
        // Taken out of the catalog: for its uploader (and admins) only, kept nowhere.
        assertEquals(200, send("PUT", "api/v1/libraries/${lib.str("id")}/visibility", body("private" to true), alice).statusCode())
        assertEquals("private, no-store", cache(zipUrl, alice))
        assertEquals("private, no-store", cache(preview, alice))
        assertEquals(404, send("GET", preview).statusCode())
    }

    @Test
    fun whatTheClientHasAlreadyIsNotSentAgain() {
        val etag = "\"abc\""
        for (asked in listOf("\"abc\"", "W/\"abc\"", "\"x\", \"abc\"", "\"x\",W/\"abc\"")) assertTrue(asked, Server.matches(asked, etag))
        for (asked in listOf(null, "", "abc", "\"abcd\"", "W/\"x\"", "\"abc-gzip\"")) assertFalse("$asked", Server.matches(asked, etag))

        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Seen"), alice, "application/zip")).obj("library")!!
        server.awaitBackground()
        fun again(path: String, tag: String?, who: String? = null): HttpResponse<ByteArray> =
            http.send(HttpRequest.newBuilder(URI(if (path.startsWith("http")) path else base + path)).apply {
                if (tag != null) header("If-None-Match", tag)
                if (who != null) header("Authorization", "Bearer $who")
            }.build(), HttpResponse.BodyHandlers.ofByteArray())
        fun HttpResponse<ByteArray>.header(name: String) = headers().allValues(name).joinToString(" + ")
        val icon = "files/${lib.str("sha256")}/icon/0"
        val preview = (lib["previews"] as List<*>).first() as String
        for (path in listOf(icon, preview, "api/v1/catalog", "api/v1/apps")) {
            val first = again(path, null)
            assertEquals(path, 200, first.statusCode())
            val tag = first.header("ETag")
            assertTrue(path, tag.length > 2)
            for (asked in listOf(tag, "W/$tag")) {
                val second = again(path, asked)
                assertEquals(path, 304, second.statusCode())
                assertEquals(path, 0, second.body().size)
                assertEquals(path, tag, second.header("ETag"))
                assertEquals(path, first.header("Cache-Control"), second.header("Cache-Control"))
            }
            assertEquals(path, 200, again(path, "\"other\"").statusCode())
        }
        // An icon the zip doesn't have isn't there, whatever tag it is asked with.
        val none = again("files/${lib.str("sha256")}/icon/7", "\"${lib.str("sha256")}-7\"")
        assertEquals(404, none.statusCode())
        assertEquals("no-store", none.header("Cache-Control"))
        // Taken out of the catalog: gone for others though they have it, sent whole and untagged to its uploader.
        val tags = listOf(icon, preview).associateWith { again(it, null).header("ETag") }
        assertEquals(200, send("PUT", "api/v1/libraries/${lib.str("id")}/visibility", body("private" to true), alice).statusCode())
        for ((path, tag) in tags) {
            assertEquals(path, 404, again(path, tag).statusCode())
            val own = again(path, tag, alice)
            assertEquals(path, 200, own.statusCode())
            assertEquals(path, "private, no-store", own.header("Cache-Control"))
            assertEquals(path, "", own.header("ETag"))
        }
        // The stylesheet and the script: for good where the address names them, as the pages do; else for an hour.
        val page = String(again("", null).body())
        for (file in listOf("web.css", "web.js")) {
            val named = Regex(Regex.escape(file) + "\\?v=[0-9a-f]{12}").find(page)!!.value
            assertEquals("public, max-age=31536000, immutable", again(named, null).header("Cache-Control"))
            for (other in listOf(file, "$file?v=000000000000")) assertEquals(other, "public, max-age=3600", again(other, null).header("Cache-Control"))
        }
    }

    @Test
    fun aRequestMayTakeAsLongAsTheLargestUploadAtThirtyTwoKilobytesASecond() {
        assertEquals(920L, Server.requestSeconds(25L shl 20))
        assertEquals(300L, Server.requestSeconds(1L shl 20))
        assertEquals(3320L, Server.requestSeconds(100L shl 20))
        // (Set for the JDK's server when the first one started, unless an operator set it.)
        assertEquals(Server.requestSeconds(ServerConfig().maxZipBytes).toString(), System.getProperty("sun.net.httpserver.maxReqTime"))
    }

    /** [session]'s GitHub user number, from the export of their data. */
    private fun userIdOf(session: String): Long = json(send("GET", "api/v1/me/export", session = session)).obj("account")!!.long("githubUserId")

    @Test
    fun reviewsNeedTheLibraryAndAnonymousOnesNameNobodyButToAdmins() {
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Reviewed"), alice, "application/zip")).obj("library")!!
        val id = lib.str("id")
        val url = lib.str("url")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val admin = signIn("admin")
        fun review(session: String, up: Boolean, text: String = "", anonymous: Boolean = false) =
            send("PUT", "api/v1/libraries/$id/review", body("up" to up, "text" to text, "anonymous" to anonymous), session)

        // Only after downloading it signed in; never one's own library; signed out, nothing.
        assertEquals("not_downloaded", json(review(bob, true)).str("error"))
        assertEquals(401, review("nope", true).statusCode())
        assertEquals("own_library", json(review(alice, true)).str("error"))
        assertEquals(false, json(send("GET", "api/v1/libraries/$id/reviews", session = bob))["canReview"])
        assertEquals(200, send("GET", url, session = bob).statusCode())
        assertEquals(true, json(send("GET", "api/v1/libraries/$id/reviews", session = bob))["canReview"])
        assertEquals(200, review(bob, true, "Lovely ‮icons", anonymous = true).statusCode())
        assertEquals(200, send("GET", url, session = carol).statusCode())
        assertEquals(200, review(carol, false, "Too dark").statusCode())
        // Words: 500 characters and 10 lines at most.
        assertEquals("too_long", json(review(carol, false, (1..11).joinToString("\n") { "line $it" })).str("error"))

        // Signed out: the words, the ratings, nobody named on the anonymous one.
        val public = json(send("GET", "api/v1/libraries/$id/reviews"))
        assertEquals(mapOf("up" to 1L, "down" to 1L), public["ratings"])
        val shown = public.list("reviews").map { it as Map<*, *> }
        assertEquals(2, shown.size)
        val anonymous = shown.single { it["anonymous"] == true }
        assertEquals("Lovely icons", anonymous["text"])
        assertNull(anonymous["login"])
        assertNull(anonymous["user"])
        assertEquals("carol", shown.single { it["anonymous"] == false }["login"])
        assertEquals(mapOf("up" to 1L, "down" to 1L), entryOf(id)!!["ratings"])
        assertEquals(mapOf("up" to 1L, "down" to 1L), json(send("GET", "api/v1/libraries/$id"))["ratings"])
        assertEquals(404, send("GET", "api/v1/libraries/000000000000").statusCode())
        // Its writer sees it as theirs; an admin sees who wrote it.
        val mine = json(send("GET", "api/v1/libraries/$id/reviews", session = bob)).obj("mine")!!
        assertEquals("bob", mine["login"])
        assertEquals(true, mine["mine"])
        val seen = json(send("GET", "api/v1/libraries/$id/reviews", session = admin)).list("reviews").map { it as Map<*, *> }
        assertEquals("bob", seen.single { it["anonymous"] == true }["login"])

        // The author hears of them (anonymous ones stay anonymous), until they've looked.
        assertEquals(2L, json(send("GET", "api/v1/me", session = alice))["newReviews"])
        val inbox = json(send("GET", "api/v1/me/reviews", session = alice))
        assertEquals(2L, inbox["new"])
        assertNull((inbox.list("reviews").map { it as Map<*, *> }.single { it["anonymous"] == true })["login"])
        assertEquals(204, send("POST", "api/v1/me/reviews/seen", ByteArray(0), alice).statusCode())
        assertEquals(0L, json(send("GET", "api/v1/me", session = alice))["newReviews"])

        // Written anew: the same review, marked edited, new to the author again.
        val again = json(review(bob, false, "Changed my mind", anonymous = true))
        assertEquals(mine["id"], again.obj("review")!!["id"])
        assertTrue((again.obj("review")!!["edited"] as Long) > 0)
        assertEquals(mapOf("up" to 0L, "down" to 2L), again["ratings"])
        assertEquals(1L, json(send("GET", "api/v1/me", session = alice))["newReviews"])

        // Reports: not one's own; two that count hide it until an admin looks.
        val bobs = mine.str("id")
        val spam = body("reason" to "spam", "note" to "")
        assertEquals(403, send("POST", "api/v1/reviews/$bobs/report", spam, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/reviews/$bobs/report", spam, alice).statusCode())
        assertEquals(204, send("POST", "api/v1/reviews/$bobs/report", spam, carol).statusCode())
        assertEquals(1, json(send("GET", "api/v1/libraries/$id/reviews")).list("reviews").size)
        assertEquals(mapOf("up" to 0L, "down" to 1L), json(send("GET", "api/v1/libraries/$id/reviews"))["ratings"])
        assertEquals(true, json(send("GET", "api/v1/libraries/$id/reviews", session = bob)).obj("mine")!!["hidden"])
        val queued = json(send("GET", "api/v1/admin/reviews", session = admin)).list("reviews").map { it as Map<*, *> }.single()
        assertEquals("bob", queued["login"])
        assertEquals(2, (queued["reports"] as List<*>).size)

        // Removed by an admin: a decision bob sees and may appeal; reversed, it shows again.
        assertEquals(204, send("POST", "api/v1/admin/reviews/$bobs", body("action" to "remove", "rule" to "spam"), admin).statusCode())
        val decision = json(send("GET", "api/v1/me", session = bob)).list("decisions").map { it as Map<*, *> }.single { it["kind"] == "review" }
        assertEquals("taken_down", json(review(bob, true, "Again")).str("error"))
        assertEquals(204, send("POST", "api/v1/admin/decisions/${decision["id"]}", body("action" to "overturn", "answer" to ""), admin).statusCode())
        assertEquals(2, json(send("GET", "api/v1/libraries/$id/reviews")).list("reviews").size)

        // In their export; deleted, gone.
        assertEquals(1, json(send("GET", "api/v1/me/export", session = carol)).list("reviews").size)
        assertEquals(204, send("DELETE", "api/v1/libraries/$id/review", session = carol).statusCode())
        assertEquals(mapOf("up" to 0L, "down" to 1L), json(send("GET", "api/v1/libraries/$id/reviews"))["ratings"])
        assertEquals(1, json(send("GET", "api/v1/me/written", session = bob)).list("reviews").size)
    }

    @Test
    fun authorsAnswerOnceReviewsFilterByRatingAndDeletedOnesStayForAdmins() {
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Answered"), alice, "application/zip")).obj("library")!!
        val id = lib.str("id")
        val bob = signIn("bob")
        val carol = signIn("carol")
        val dave = signIn("dave")
        val admin = signIn("admin")
        for (who in listOf(bob, carol, dave)) assertEquals(200, send("GET", lib.str("url"), session = who).statusCode())
        fun review(session: String, up: Boolean, text: String) =
            json(send("PUT", "api/v1/libraries/$id/review", body("up" to up, "text" to text), session)).obj("review")!!.str("id")
        val bobs = review(bob, true, "Great")
        val carols = review(carol, false, "Too dark")
        review(dave, true, "Nice")

        // Filtered by rating, with how many there are of each.
        val ups = json(send("GET", "api/v1/libraries/$id/reviews?filter=up"))
        assertEquals(2L, ups["total"])
        assertEquals(mapOf("all" to 3L, "up" to 2L, "down" to 1L), ups["counts"])
        assertEquals(listOf("Too dark"), json(send("GET", "api/v1/libraries/$id/reviews?filter=down")).list("reviews").map { (it as Map<*, *>)["text"] })
        assertEquals(true, json(send("GET", "api/v1/libraries/$id/reviews", session = alice))["author"])

        // Only the library's author answers; the reviewer can't answer back.
        fun reply(session: String, review: String, text: String) = send("PUT", "api/v1/reviews/$review/reply", body("text" to text), session)
        assertEquals("not_owner", json(reply(carol, carols, "But why")).str("error"))
        assertEquals("not_owner", json(reply(bob, carols, "Agreed")).str("error"))
        assertEquals(200, reply(alice, carols, "Try the light variant").statusCode())
        fun carolsShown(session: String? = null) =
            json(send("GET", "api/v1/libraries/$id/reviews", session = session)).list("reviews").map { it as Map<*, *> }.single { it["id"] == carols }
        val answer = carolsShown()["reply"] as Map<*, *>
        assertEquals("Try the light variant", answer["text"])
        assertNull(answer["hidden"])
        assertEquals(true, carolsShown(alice)["canReply"])
        assertEquals(1L, json(send("GET", "api/v1/me", session = carol))["newReplies"])
        assertEquals(true, (json(send("GET", "api/v1/me/written", session = carol)).list("reviews").single() as Map<*, *>)["newReply"])
        assertEquals(204, send("POST", "api/v1/me/replies/seen", ByteArray(0), carol).statusCode())
        assertEquals(0L, json(send("GET", "api/v1/me", session = carol))["newReplies"])
        // Written anew: still one answer, new to the reviewer again.
        assertTrue((json(reply(alice, carols, "Try the light one")).obj("review")!!.obj("reply")!!["edited"] as Long) > 0)
        assertEquals(1L, json(send("GET", "api/v1/me", session = carol))["newReplies"])

        // Reported (not by its writer): hidden until an admin looks; removed, a decision the author may appeal.
        val spam = body("reason" to "inappropriate", "note" to "", "part" to "reply")
        assertEquals(403, send("POST", "api/v1/reviews/$carols/report", spam, alice).statusCode())
        assertEquals(204, send("POST", "api/v1/reviews/$carols/report", spam, bob).statusCode())
        assertEquals(204, send("POST", "api/v1/reviews/$carols/report", spam, carol).statusCode())
        assertNull(carolsShown()["reply"])
        assertEquals(true, (carolsShown(alice)["reply"] as Map<*, *>)["hidden"])
        assertEquals("Too dark", carolsShown()["text"])
        val queued = json(send("GET", "api/v1/admin/reviews", session = admin)).list("reviews").map { it as Map<*, *> }.single { it["id"] == carols }
        assertEquals(2, (queued["replyReports"] as List<*>).size)
        assertEquals(204, send("POST", "api/v1/admin/reviews/$carols", body("action" to "remove-reply", "rule" to "inappropriate"), admin).statusCode())
        val decision = json(send("GET", "api/v1/me", session = alice)).list("decisions").map { it as Map<*, *> }.single { it["kind"] == "reply" }
        assertEquals("taken_down", json(reply(alice, carols, "Sorry")).str("error"))
        assertEquals(false, carolsShown(alice)["canReply"])
        // (Also after the server was started again.)
        restart()
        assertEquals(204, send("POST", "api/v1/admin/decisions/${decision["id"]}", body("action" to "overturn", "answer" to ""), admin).statusCode())
        assertEquals("Try the light one", (carolsShown()["reply"] as Map<*, *>)["text"])
        // Deleted by its author: gone.
        assertEquals(204, send("DELETE", "api/v1/reviews/$carols/reply", session = alice).statusCode())
        assertNull(carolsShown()["reply"])

        // A review its writer deleted: gone for everyone, a copy for admins while reports wait; removable, counted.
        assertEquals(204, send("POST", "api/v1/reviews/$bobs/report", body("reason" to "spam", "note" to ""), carol).statusCode())
        assertEquals(204, send("DELETE", "api/v1/libraries/$id/review", session = bob).statusCode())
        assertEquals(mapOf("all" to 2L, "up" to 1L, "down" to 1L), json(send("GET", "api/v1/libraries/$id/reviews"))["counts"])
        assertEquals(1, json(send("GET", "api/v1/me/export", session = bob)).list("deletedReviews").size)
        val copy = json(send("GET", "api/v1/admin/reviews", session = admin)).list("reviews").map { it as Map<*, *> }.single { it["id"] == bobs }
        assertTrue((copy["deleted"] as Long) > 0)
        assertEquals("Great", copy["text"])
        assertEquals(204, send("POST", "api/v1/admin/reviews/$bobs", body("action" to "remove", "rule" to "spam"), admin).statusCode())
        assertEquals("review", (json(send("GET", "api/v1/me", session = bob)).list("decisions").single() as Map<*, *>)["kind"])
        // Written again after deleting: a new review (the copy doesn't stand in the way).
        assertEquals(200, send("PUT", "api/v1/libraries/$id/review", body("up" to true, "text" to "Back"), bob).statusCode())

        // After 30 days the copy goes, with what was reported of it.
        assertEquals(204, send("POST", "api/v1/reviews/$carols/report", body("reason" to "spam", "note" to ""), dave).statusCode())
        assertEquals(204, send("DELETE", "api/v1/libraries/$id/review", session = carol).statusCode())
        assertTrue(json(send("GET", "api/v1/admin/reviews", session = admin)).list("reviews").any { (it as Map<*, *>)["id"] == carols })
        server.purgeDue(System.currentTimeMillis() + 31 * 86_400_000L)
        val again = signIn("admin")
        assertTrue(json(send("GET", "api/v1/admin/reviews", session = again)).list("reviews").none { (it as Map<*, *>)["id"] == carols })
    }

    @Test
    fun adminsCantModerateThemselvesNorTheOwnerAndTheOwnerAppointsAdmins() {
        val admin = signIn("admin")
        val bob = signIn("bob")
        val alice = signIn("alice")
        val owners = json(send("POST", "api/v1/libraries", library("Owner's"), admin, "application/zip")).obj("library")!!.str("id")
        val alices = json(send("POST", "api/v1/libraries", library("Alice's"), alice, "application/zip")).obj("library")!!.str("id")
        val adminId = userIdOf(admin)
        // Not on themselves, not on their own library.
        assertEquals("own_library", json(send("POST", "api/v1/admin/libraries/$owners", body("action" to "ban", "rule" to "copyright"), admin)).str("error"))
        assertEquals("self", json(send("POST", "api/v1/admin/users/$adminId", body("action" to "ban", "rule" to "repeated"), admin)).str("error"))
        assertEquals(204, send("POST", "api/v1/admin/users/$adminId", body("action" to "sign-out"), admin).statusCode())
        val owner = signIn("admin")
        // Titles: the owner's on their page and their libraries.
        assertEquals("owner", json(send("GET", "api/v1/authors/admin"))["role"])
        assertEquals("owner", entryOf(owners)!!["ownerRole"])
        assertNull(entryOf(alices)!!["ownerRole"])
        assertEquals("owner", json(send("GET", "api/v1/me", session = owner))["role"])

        // The owner asks bob; he is an admin only once he agrees.
        assertEquals(204, send("POST", "api/v1/admin/admins", body("login" to "bob", "action" to "invite"), owner).statusCode())
        assertEquals("already_admin", json(send("POST", "api/v1/admin/admins", body("login" to "bob", "action" to "invite"), owner)).str("error"))
        val asked = json(send("GET", "api/v1/me", session = bob))
        assertTrue(asked["adminInvite"] is Map<*, *>)
        assertEquals(false, asked["admin"])
        assertEquals(403, send("POST", "api/v1/admin/libraries/$alices", body("action" to "hide"), bob).statusCode())
        assertEquals(204, send("POST", "api/v1/me/admin", body("action" to "accept"), bob).statusCode())
        val now = json(send("GET", "api/v1/me", session = bob))
        assertEquals("admin", now["role"])
        assertEquals(true, now["admin"])
        assertNull(now["adminInvite"])
        // An admin, not the owner: can't touch the owner nor appoint anyone; can act on others.
        assertEquals("owner", json(send("POST", "api/v1/admin/libraries/$owners", body("action" to "hide"), bob)).str("error"))
        assertEquals("owner", json(send("POST", "api/v1/admin/users/$adminId", body("action" to "ban", "rule" to "repeated"), bob)).str("error"))
        assertEquals("not_owner", json(send("POST", "api/v1/admin/admins", body("login" to "alice", "action" to "invite"), bob)).str("error"))
        assertEquals(204, send("POST", "api/v1/admin/libraries/$alices", body("action" to "hide"), bob).statusCode())
        val list = json(send("GET", "api/v1/admin/admins", session = owner))
        assertEquals(true, list["canAppoint"])
        assertEquals(listOf("owner", "admin"), list.list("admins").map { (it as Map<*, *>)["role"] })
        // Stepping down, or the owner ending it.
        assertEquals(204, send("POST", "api/v1/me/admin", body("action" to "resign"), bob).statusCode())
        assertEquals(false, json(send("GET", "api/v1/me", session = bob))["admin"])
        assertEquals(204, send("POST", "api/v1/admin/admins", body("login" to "bob", "action" to "invite"), owner).statusCode())
        assertEquals(204, send("POST", "api/v1/admin/admins", body("login" to "bob", "action" to "revoke"), owner).statusCode())
        assertEquals(404, send("POST", "api/v1/me/admin", body("action" to "accept"), bob).statusCode())
    }

    @Test
    fun aBannedAdminHasNoPowers() {
        val owner = signIn("admin")
        val bob = signIn("bob")
        val lib = json(send("POST", "api/v1/libraries", library("Alice's"), signIn("alice"), "application/zip")).obj("library")!!.str("id")
        assertEquals(204, send("POST", "api/v1/admin/admins", body("login" to "bob", "action" to "invite"), owner).statusCode())
        assertEquals(204, send("POST", "api/v1/me/admin", body("action" to "accept"), bob).statusCode())
        fun hide() = send("POST", "api/v1/admin/libraries/$lib", body("action" to "hide"), bob).statusCode()
        assertEquals(204, hide())
        val bobId = userIdOf(bob)
        assertEquals(204, send("POST", "api/v1/admin/users/$bobId", body("action" to "ban", "rule" to "repeated"), owner).statusCode())
        assertEquals(403, hide())
        assertEquals(403, send("GET", "api/v1/admin/queue", session = bob).statusCode())
        assertEquals(204, send("POST", "api/v1/admin/users/$bobId", body("action" to "unban"), owner).statusCode())
        assertEquals(204, hide())
    }

    @Test
    fun aNewVersionIsSeenByWhoeverSeesTheLibrary() {
        val alice = signIn("alice")
        fun put(query: String, name: String) = json(send("POST", "api/v1/libraries?$query", library(name), alice, "application/zip")).obj("library")!!
        val id = put("private=1", "One").str("id")
        // An app that doesn't know says nothing: it stays the uploader's alone. Said, it is as said.
        assertEquals(true, put("replace=$id", "Two")["private"])
        assertNull(entryOf(id))
        assertEquals(false, put("replace=$id&private=0", "Three")["private"])
        assertEquals(false, put("replace=$id", "Four")["private"])
        assertTrue(entryOf(id) != null)

        // Made private while a new version was on its way (a release being fetched).
        val store = Store(File(dir, "race"))
        val config = ServerConfig(port = 1, dataDir = File(dir, "race"), publicUrl = base, mockGithub = true)
        fun place(name: String, replace: Library?): Library {
            val f = File.createTempFile("upload", ".zip", store.files).apply { writeBytes(library(name)) }
            return publish(store, config, f, sha(f.readBytes()), f.length(), "alice", 7, replace, null)
        }
        val first = place("One", null)
        assertFalse(first.private)
        store.publish(emptyList(), first.copy(private = true), null)
        assertTrue(place("Two", first).private)
        assertTrue(store.get(first.id)!!.private)
    }

    @Test
    fun whatWasHiddenStaysHiddenWrittenAgainAndNewTextStartsAnew() {
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Reviewed"), alice, "application/zip")).obj("library")!!
        val id = lib.str("id")
        val (bob, carol, dave) = listOf("bob", "carol", "dave").map { signIn(it) }
        val erin = signIn("erin")
        assertEquals(200, send("GET", lib.str("url"), session = bob).statusCode())
        fun review() = json(send("PUT", "api/v1/libraries/$id/review", body("up" to true, "text" to "Buy this"), bob)).obj("review")!!.str("id")
        fun shown() = json(send("GET", "api/v1/libraries/$id/reviews", session = erin)).list("reviews").map { it as Map<*, *> }
        fun report(path: String, who: String, vararg more: Pair<String, Any?>) =
            assertEquals(204, send("POST", "api/v1/$path/report", body("reason" to "inappropriate", "note" to "", *more), who).statusCode())

        // The author's answer, hidden for reports: deleted and written again, it waits for the admin all the same.
        val first = review()
        fun reply() = assertEquals(200, send("PUT", "api/v1/reviews/$first/reply", body("text" to "Visit my shop"), alice).statusCode())
        reply()
        assertTrue(shown().single()["reply"] is Map<*, *>)
        report("reviews/$first", carol, "part" to "reply")
        report("reviews/$first", dave, "part" to "reply")
        assertNull(shown().single()["reply"])
        assertEquals(204, send("DELETE", "api/v1/reviews/$first/reply", session = alice).statusCode())
        reply()
        assertNull(shown().single()["reply"])

        // The review itself the same way.
        report("reviews/$first", carol)
        report("reviews/$first", dave)
        assertTrue(shown().isEmpty())
        assertEquals(204, send("DELETE", "api/v1/libraries/$id/review", session = bob).statusCode())
        review()
        assertTrue(shown().isEmpty())

        // A name hidden for reports, then another: one report of it doesn't hide it; the first one again is hidden.
        fun name(new: String): Any? {
            assertEquals(200, send("PUT", "api/v1/me/profile", body("name" to new), alice).statusCode())
            return json(send("GET", "api/v1/authors/alice"))["name"]
        }
        assertEquals("Bad Name", name("Bad Name"))
        report("users/alice", bob)
        report("users/alice", carol)
        assertNull(json(send("GET", "api/v1/authors/alice"))["name"])
        assertEquals("Good Name", name("Good Name"))
        report("users/alice", dave)
        assertEquals("Good Name", json(send("GET", "api/v1/authors/alice"))["name"])
        assertNull(name("Bad Name"))
        assertEquals("Good Name", name("Good Name"))
        // (Those who reported the first one can report this one.)
        report("users/alice", bob)
        assertNull(json(send("GET", "api/v1/authors/alice"))["name"])
    }

    @Test
    fun aRenamedUserIsFoundByTheNewName() {
        val store = Store(File(dir, "names"))
        fun lib(id: String, owner: String, uid: Long) = Library(id, owner, uid, "L$id", "", "", emptyMap(), "CC0 1.0", null, "1", 1, 0, 10, id.repeat(64), emptyList(), created = 1, updated = 1)
        store.publish(emptyList(), lib("a", "old", 7), null)
        store.changeProfile(7, "old") { it.copy(name = "Seven") }
        store.renameOwner(7, "new")
        assertEquals("new", store.get("a")!!.owner)
        assertEquals("new", store.profile(7)!!.login)
        assertEquals(7L, store.holder("New"))
        assertNull(store.holder("old"))
        // The old name is someone else's now.
        store.publish(emptyList(), lib("b", "old", 8), null)
        assertEquals(8L, store.holder("old"))
    }

    @Test
    fun aDownloadIsNamedAfterTheLibraryAndKeptCopiesDontFillTheDisk() {
        restart({ port, url -> ServerConfig(port = port, dataDir = dir, publicUrl = url, mockGithub = true, admins = setOf("admin"), uploadsPerDay = 50, quotaBytes = library("Größe 0").size + 50L) })
        val alice = signIn("alice")
        val lib = json(send("POST", "api/v1/libraries", library("Größe 0"), alice, "application/zip")).obj("library")!!
        val file = send("GET", lib.str("url"))
        assertEquals("attachment; filename*=UTF-8''Gr%C3%B6%C3%9Fe%200.zip", file.headers().firstValue("Content-Disposition").get())
        assertFalse(String(send("GET", "library/${lib.str("id")}").body()).contains(" download=\""))
        // Replaced over and over: each copy is kept for a while, up to a few quotas.
        val codes = (1..6).map { send("POST", "api/v1/libraries?replace=${lib.str("id")}", library("Größe $it"), alice, "application/zip").statusCode() }
        assertEquals(201, codes.first())
        assertEquals(413, codes.last())
    }

    @Test
    fun authorsSeeTheirOwnFiguresOnly() {
        val alice = signIn("alice")
        val id = json(send("POST", "api/v1/libraries", library("Counted"), alice, "application/zip")).obj("library")!!.str("id")
        val bob = signIn("bob")
        assertEquals(200, send("GET", entryOf(id)!!["url"] as String, session = bob).statusCode())
        assertEquals(200, send("PUT", "api/v1/libraries/$id/like", ByteArray(0), bob).statusCode())
        assertEquals(200, send("PUT", "api/v1/authors/alice/follow", ByteArray(0), bob).statusCode())
        assertEquals(200, send("PUT", "api/v1/libraries/$id/review", body("up" to true, "text" to "", "anonymous" to false), bob).statusCode())
        val stats = json(send("GET", "api/v1/me/stats", session = alice))
        assertEquals(30, stats.list("days").size)
        assertEquals(1L, stats["followers"])
        assertEquals(1L, stats.list("followersByDay").last())
        assertEquals(1L, stats.list("likesByDay").last())
        assertEquals(1L, stats.list("downloadsByDay").last())
        assertEquals(1L, stats["up"])
        val one = stats.list("libraries").single() as Map<*, *>
        assertEquals(1L, one["likes"])
        assertEquals(1L, one["downloads"])
        // Counts only: nobody named anywhere.
        assertFalse(String(send("GET", "api/v1/me/stats", session = alice).body()).contains("bob"))
        assertTrue(json(send("GET", "api/v1/me/stats", session = bob)).list("libraries").isEmpty())
        assertEquals(401, send("GET", "api/v1/me/stats").statusCode())
    }
}
