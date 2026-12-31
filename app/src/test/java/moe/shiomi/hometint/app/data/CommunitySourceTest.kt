// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.IOException
import moe.shiomi.hometint.app.TestContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Which source a community library belongs to, and what counts as an answer of the server's. */
class CommunitySourceTest {
    private val ctx = TestContext()
    private val other = "https://icons.example.org/"
    private val lib = LibraryRef("La", "Theirs", true, 2, 2, version = "1.0", community = "theirs")

    @After
    fun tearDown() {
        ctx.delete()
    }

    @Test
    fun aLibraryIsAskedForAtItsOwnSourceOnly() {
        assertEquals(other, Community.addSource(ctx, other))
        val own = Community.sources(ctx).first()
        // (Installed before the source was kept, or from the build's own.)
        assertEquals(own, Community.cameFrom(ctx, lib))
        assertEquals(listOf(own), Community.sourcesFor(ctx, listOf(lib)))
        val theirs = lib.copy(communitySource = other)
        assertEquals(other, Community.cameFrom(ctx, theirs))
        assertEquals(listOf(other), Community.sourcesFor(ctx, listOf(theirs)))
        // A source taken away again: nobody else is asked for its libraries.
        Community.removeSource(ctx, other)
        assertEquals(if (own == other) null else own, Community.sources(ctx).firstOrNull())
        assertEquals(emptyList<String>(), Community.sourcesFor(ctx, listOf(theirs)))
    }

    @Test
    fun theSourceIsKeptWithTheLibrary() {
        val c = Config(libraries = listOf(lib.copy(communitySource = other), lib.copy(id = "Lb")))
        val back = Config.fromJson(JSONObject(c.toJson().toString())).libraries
        assertEquals(listOf(other, null), back.map { it.communitySource })
    }

    @Test
    fun aLibraryAsLargeAsAnImportTakesIsListed() {
        fun listed(size: Long) = Community.parse(other, JSONObject().put("format", 1).put("libraries", org.json.JSONArray().put(
            JSONObject().put("id", "abcdefgh").put("name", "Large").put("sha256", "a".repeat(64)).put("size", size).put("url", other + "files/a.zip"),
        )).toString().toByteArray()).entries.size
        assertEquals(1, listed(170L shl 20))
        assertEquals(1, listed(Libraries.MAX_TOTAL_BYTES))
        assertEquals(0, listed(Libraries.MAX_TOTAL_BYTES + 1))
    }

    @Test
    fun aRemovedReplyIsADecisionToo() {
        val d = mapOf("id" to "abcdefgh", "kind" to "reply", "rule" to "spam", "canAppeal" to true)
        assertEquals("reply", Community.decision(d)?.kind)
        assertNotNull(Community.decision(d + ("kind" to "review")))
        assertNull(Community.decision(d + ("kind" to "something later")))
    }

    @Test
    fun onlyALostConnectionIsTriedAgain() {
        var n = 0
        assertEquals("in", Community.retrying(listOf(0L, 0L)) { if (++n < 3) throw IOException("cut off") else "in" })
        assertEquals(3, n)
        n = 0
        assertThrows(IOException::class.java) { Community.retrying(listOf(0L)) { n++; throw IOException("cut off") } }
        assertEquals(2, n)
        n = 0
        assertThrows(Community.ApiException::class.java) { Community.retrying(listOf(0L)) { n++; throw Community.ApiException("expired", 410) } }
        assertEquals(1, n)
    }
}
