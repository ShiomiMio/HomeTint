// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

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
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Feedback on libraries over real HTTP: who may write, see and answer it, the limits, reports, what is kept. */
class FeedbackTest {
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
        dir = Files.createTempDirectory("hometint-feedback").toFile()
        val port = ServerSocket(0).use { it.localPort }
        base = "http://127.0.0.1:$port/"
        store = Store(dir)
        server = Server(ServerConfig(port = port, dataDir = dir, publicUrl = base, mockGithub = true, admins = setOf("admin"), uploadsPerDay = 50), store)
        server.start()
        // (Not a new GitHub account: its reports count.)
        author = store.newSession("author", 101, 30, seasoned = true).first
        alice = signIn("alice", 77001)
        bob = signIn("bob", 77002)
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

    private fun ok(method: String, path: String, session: String?, body: Any? = null, status: Int = 200): Map<String, Any?> {
        val r = send(method, path, session, body)
        assertEquals(String(r.body()), status, r.statusCode())
        return Json.obj(r.body()) ?: emptyMap()
    }

    private fun refused(code: String, status: Int, method: String, path: String, session: String?, body: Any? = null) {
        val r = send(method, path, session, body)
        assertEquals(code, Json.obj(r.body())?.str("error"))
        assertEquals(status, r.statusCode())
    }

    private fun publish(version: String, replace: String? = null): String {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("hometint-library.json"))
            z.write(Json.write(mapOf("format" to 1, "name" to "Lib", "author" to "x", "license" to "CC0-1.0", "version" to version)).toByteArray())
            z.putNextEntry(ZipEntry("com.some.app/icon.png"))
            val image = BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB)
            for (x in 0 until 48) for (y in 0 until 48) image.setRGB(x, y, 0xff112233.toInt())
            ImageIO.write(image, "png", z)
        }
        return ok("POST", "libraries" + if (replace == null) "" else "?replace=$replace", author, out.toByteArray(), 201).obj("library")!!.str("id")
    }

    private fun write(id: String, session: String, text: String, app: String? = null, name: String? = null) =
        ok("POST", "libraries/$id/feedback", session, mapOf("text" to text) + (if (app == null) emptyMap() else mapOf("package" to app)) + if (name == null) emptyMap() else mapOf("name" to name), 201)
            .obj("feedback")!!

    private fun mine(session: String) = ok("GET", "me/feedback", session).list("feedback").map { it.asObject()!! }

    private fun inbox(id: String) = ok("GET", "libraries/$id/feedback", author)

    private fun rows(inbox: Map<String, Any?>) = inbox.list("feedback").map { it.asObject()!! }

    private fun answer(id: String, feedback: String, action: String) = ok("POST", "libraries/$id/feedback/answer", author, mapOf("id" to feedback, "action" to action))

    @Test
    fun theAuthorReadsItButNeverWhoWroteIt() {
        val id = publish("1.0")
        write(id, alice, "  The icon is\nblurry  ", "com.some.app", "Some App")
        write(id, bob, "图标太大")
        val box = inbox(id)
        assertEquals(2, box.int("open"))
        assertEquals(listOf("图标太大", "The icon is\nblurry"), rows(box).map { it.str("text") })
        val r = rows(box)[1]
        assertEquals(listOf("com.some.app", "Some App", "1.0", "open"), listOf(r.str("package"), r.str("name"), r.str("libraryVersion"), r.str("status")))
        assertEquals(1, r.list("icons").size)
        assertEquals("", rows(box)[0].str("package"))
        val text = String(send("GET", "libraries/$id/feedback", author).body())
        for (secret in listOf("alice", "bob", "77001", "77002") + store.feedbackFor(id).map { it.at.toString() }) assertFalse(secret, secret in text)
        refused("not_owner", 403, "GET", "libraries/$id/feedback", alice)
        refused("not_owner", 403, "GET", "libraries/$id/feedback", signIn("admin", 9))
        refused("signed_out", 401, "GET", "libraries/$id/feedback", null)
        refused("not_owner", 403, "POST", "libraries/$id/feedback/answer", alice, mapOf("id" to r.str("id"), "action" to "fix"))
        refused("not_found", 404, "DELETE", "me/feedback/" + mine(alice)[0].str("id"), bob)
        assertEquals(1, mine(alice).size)
        // Taken back, and that undone.
        val a = mine(alice)[0].str("id")
        ok("DELETE", "me/feedback/$a", alice, status = 204)
        assertEquals(1, rows(inbox(id)).size)
        refused("not_found", 404, "PUT", "me/feedback/$a", bob)
        ok("PUT", "me/feedback/$a", alice)
        assertEquals(2, rows(inbox(id)).size)
    }

    @Test
    fun answersAreSeenOnceAndUndone() {
        val id = publish("1.0")
        write(id, alice, "Blurry", "com.some.app", "Some App")
        assertEquals(1, ok("GET", "me", author).obj("feedback")!!.int("new"))
        ok("POST", "me/inboxes/seen", author, status = 204)
        assertEquals(0, ok("GET", "me", author).obj("feedback")!!.int("new"))
        publish("1.1", id)
        val f = rows(inbox(id))[0].str("id")
        assertEquals("fixed", rows(answer(id, f, "fix"))[0].str("status"))
        assertEquals(1, ok("GET", "me", alice).obj("feedback")!!.int("fixed"))
        assertEquals(listOf("fixed", "1.1", true), mine(alice)[0].let { listOf(it.str("status"), it.str("version"), it.bool("new")) })
        ok("POST", "me/feedback/seen", alice, status = 204)
        assertEquals(0, ok("GET", "me", alice).obj("feedback")!!.int("fixed"))
        assertEquals("open", rows(answer(id, f, "undo"))[0].str("status"))
        refused("not_found", 404, "POST", "libraries/$id/feedback/answer", author, mapOf("id" to f, "action" to "undo"))
        refused("bad_request", 400, "POST", "libraries/$id/feedback/answer", author, mapOf("id" to f, "action" to "burn"))
        // Deleted: gone for the author, "removed" for its writer; that can be undone too.
        assertTrue(rows(answer(id, f, "delete")).isEmpty())
        assertEquals("removed", mine(alice)[0].str("status"))
        assertEquals("open", rows(answer(id, f, "undo"))[0].str("status"))
        // Another library's author can't answer it.
        val other = publish("1.0")
        refused("not_found", 404, "POST", "libraries/$other/feedback/answer", author, mapOf("id" to f, "action" to "fix"))
    }

    @Test
    fun whatIsRefused() {
        val id = publish("1.0")
        refused("signed_out", 401, "POST", "libraries/$id/feedback", null, mapOf("text" to "x"))
        refused("own_library", 403, "POST", "libraries/$id/feedback", author, mapOf("text" to "x"))
        refused("not_found", 404, "POST", "libraries/nope/feedback", alice, mapOf("text" to "x"))
        for (text in listOf("", "  \n ", "...")) refused("bad_request", 400, "POST", "libraries/$id/feedback", alice, mapOf("text" to text))
        refused("bad_request", 400, "POST", "libraries/$id/feedback", alice, mapOf("text" to "x", "package" to "not a package"))
        refused("too_long", 400, "POST", "libraries/$id/feedback", alice, mapOf("text" to "字".repeat(Feedback.TEXT_MAX + 1)))
        write(id, alice, "字".repeat(Feedback.TEXT_MAX))
        // Sent twice: one.
        assertEquals(write(id, bob, "same").str("id"), write(id, bob, "same").str("id"))
        repeat(Server.FEEDBACK_OPEN - 1) { write(id, bob, "problem $it") }
        refused("too_much_feedback", 409, "POST", "libraries/$id/feedback", bob, mapOf("text" to "one more"))
        ok("PUT", "libraries/$id/feedback", author, mapOf("on" to false))
        refused("feedback_off", 403, "POST", "libraries/$id/feedback", alice, mapOf("text" to "x"))
        // A new version keeps the choice; what was written stays.
        publish("1.1", id)
        assertFalse(store.get(id)!!.let { !it.feedbackOff })
        assertEquals(Server.FEEDBACK_OPEN + 1, inbox(id).int("open"))
    }

    @Test
    fun aReportGoesToTheAdminsAlone() {
        val id = publish("1.0")
        write(id, alice, "rude words", "com.some.app", "Some App")
        val f = rows(inbox(id))[0].str("id")
        refused("note_required", 400, "POST", "libraries/$id/feedback/report", author, mapOf("id" to f, "reason" to "other"))
        assertTrue(rows(ok("POST", "libraries/$id/feedback/report", author, mapOf("id" to f, "reason" to "spam"))).isEmpty())
        refused("not_found", 404, "POST", "libraries/$id/feedback/answer", author, mapOf("id" to f, "action" to "undo"))
        assertFalse("nothing in the author's export names it", f in String(send("GET", "me/export", author).body()))
        // Withdrawn meanwhile: gone for its writer, kept for the admins until they have looked.
        ok("DELETE", "me/feedback/$f", alice, status = 204)
        assertTrue(mine(alice).isEmpty())
        assertEquals("the report still speaks against its writer", listOf("srv_risk_reports" to 1), server.risk(77001, "alice").reasons)
        val admin = signIn("admin", 9)
        val q = ok("GET", "admin/queue", admin).list("feedback").map { it.asObject()!! }
        assertEquals(listOf("rude words", "alice"), q.single().let { listOf(it.str("text"), it.str("login")) })
        refused("not_admin", 403, "POST", "admin/feedback/$f", alice, mapOf("action" to "done"))
        ok("POST", "admin/feedback/$f", admin, mapOf("action" to "done"), 204)
        assertTrue(ok("GET", "admin/queue", admin).list("feedback").isEmpty())
        assertEquals(null, store.feedback(f))
    }

    @Test
    fun theAdminsPagesHaveAllTheirTexts() {
        // (Messages.text gives the key itself for a text that is missing: tools/strings_gen.py, SERVER.)
        val keys = File("src/main/kotlin/moe/shiomi/hometint/server").listFiles()!!.flatMap { f -> Regex("\"(srv_[a-z0-9_]+)\"").findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertTrue("srv_admin_feedback" in keys)
        val texts = Messages.load()
        assertEquals(emptyList<String>(), keys.filter { texts.text("en", it) == it && texts.plural("en", it, 2) == it })
    }

    @Test
    fun itIsSavedExportedAndGoesWithTheAccountOrLibrary() {
        val id = publish("1.0")
        write(id, alice, "one", "com.some.app", "Some App")
        write(id, bob, "two")
        answer(id, rows(inbox(id)).first { it.str("text") == "one" }.str("id"), "decline")
        assertEquals("declined", ok("GET", "me/export", alice).list("feedback").single().asObject()!!.str("status"))
        assertEquals(store.feedbackFor(id), Store(dir).feedbackFor(id))
        assertTrue(store.feedbackFor(id).any { it.before != null })
        // Answered long ago: forgotten; still open: kept.
        val later = System.currentTimeMillis() + 1000
        store.pruneFeedback(later, later)
        assertEquals(listOf("two"), store.feedbackFor(id).map { it.text })
        store.deleteAccount(77002, "bob")
        assertTrue(store.feedbackFor(id).isEmpty())
        write(id, alice, "three")
        store.remove(id, "test")
        assertTrue(store.feedbackBy(77001).isEmpty())
    }
}
