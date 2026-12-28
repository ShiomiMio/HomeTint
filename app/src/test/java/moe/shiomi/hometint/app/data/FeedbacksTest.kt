// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the server says of feedback is checked before it is shown. */
class FeedbacksTest {
    private val source = "https://icons.example/"

    @Test
    fun anAnswerIsCleaned() {
        val good = mapOf("id" to "abc", "text" to " Blurry\u0000\nicon ", "name" to "Some\nApp", "package" to "com.some.app", "day" to 20_000L, "status" to "fixed", "version" to "1.1",
            "libraryVersion" to "1.0", "icons" to listOf(mapOf("url" to "https://elsewhere.example/x.png", "kind" to "color")))
        val box = Feedbacks.inbox(source, mapOf("library" to "lib-1", "libraryName" to "Lib", "on" to true, "open" to -4, "new" to 2,
            "feedback" to listOf(good, good, good + ("id" to "../x"), mapOf("id" to "d", "text" to "  "), good + mapOf("id" to "e", "package" to "nonsense", "status" to "later"))))!!
        assertEquals(listOf("abc", "e"), box.rows.map { it.id })
        assertEquals(0, box.open)
        val r = box.rows[0]
        assertEquals("Blurry\nicon", r.text)
        assertEquals("com.some.app", r.app?.pkg)
        assertEquals(Feedbacks.Status.FIXED, r.status)
        assertEquals(emptyList<Wishes.Icon>(), r.icons)
        assertNull(box.rows[1].app)
        assertEquals(Feedbacks.Status.OPEN, box.rows[1].status)
    }

    @Test
    fun aServerWithoutFeedbackSaysNothing() {
        assertNull(Feedbacks.news(null))
        assertNull(Feedbacks.inbox(source, mapOf("library" to "")))
        assertNull(Feedbacks.mine(mapOf("id" to "a", "library" to "lib-1", "text" to "")))
    }
}
