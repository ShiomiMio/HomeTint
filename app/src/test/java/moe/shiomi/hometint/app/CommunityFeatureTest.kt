// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import java.io.File
import moe.shiomi.hometint.app.data.LibraryRef
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The community switch: while it is off nothing reaches the community, not even its saved catalogs. */
class CommunityFeatureTest {
    private val ctx = TestContext()
    private val libraries = listOf(LibraryRef("L1", "From the community", true, 1, 1, version = "1.0", community = "abc"))

    @After
    fun tearDown() {
        UiPrefs.setCommunity(ctx, true)
        ctx.delete()
    }

    @Test
    fun switchedOffReachesNothing() {
        UiPrefs.setCommunity(ctx, false)
        val before = ctx.touched
        assertEquals(emptyMap<String, String>(), CommunityFeature.updates(ctx, libraries))
        assertNull(CommunityFeature.downloadUpdate(ctx, "L1"))
        assertNull(CommunityFeature.me(ctx))
        assertEquals(false, CommunityFeature.takesWishes(ctx))
        assertEquals(before, ctx.touched)
        // (The same calls with the switch on do read the community's files: the count above means something.)
        UiPrefs.setCommunity(ctx, true)
        CommunityFeature.updates(ctx, libraries)
        assertTrue(ctx.touched > before)
    }

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "iconpack").isDirectory }
    private val sources = File(root, "app/src/main/java/moe/shiomi/hometint")

    /** Code that reaches the community goes through the switch: CommunityFeature, or a page that closes when it's off. */
    @Test
    fun everyWayInIsBehindTheSwitch() {
        val pages = setOf("app/ui/CommunityActivity.kt", "app/ui/UploadActivity.kt", "app/ui/CommunitySupportActivity.kt",
            "app/ui/CommunityProfileActivity.kt", "app/ui/Reviews.kt", "app/ui/CreatorPages.kt", "app/ui/Wishes.kt", "app/ui/Feedback.kt")
        // (CommunityUi.kt: the sign-in both pages use.)
        val allowed = pages + setOf("app/data/Community.kt", "app/data/Wishes.kt", "app/data/Feedbacks.kt", "app/CommunityFeature.kt", "app/ui/CommunityUi.kt")
        val files = sources.walk().filter { it.extension == "kt" || it.extension == "java" }.toList()
        fun using(pattern: String) = files.filter { f -> Regex(pattern).containsMatchIn(f.readText()) }
            .map { it.relativeTo(sources).invariantSeparatorsPath }.toSet()
        val uses = using("""\b(Community|Wishes|Feedbacks)\.[a-z]""")
        assertTrue("calls into Community outside its pages: ${uses - allowed}", (uses - allowed).isEmpty())
        val signIn = using("""\brememberSignIn\(""") - "app/ui/CommunityUi.kt"
        assertTrue("community sign-in outside its pages: ${signIn - pages}", (signIn - pages).isEmpty())
        for (page in listOf("CommunityActivity", "UploadActivity", "CommunitySupportActivity", "CommunityProfileActivity", "Reviews", "CreatorPages", "Wishes", "Feedback")) {
            val text = File(sources, "app/ui/$page.kt").readText()
            assertTrue("$page must close when the switch is off", Regex("""override fun Content\(\) = CommunityFeature\.Page\(this\)""").containsMatchIn(text))
        }
        val feature = File(sources, "app/CommunityFeature.kt").readText()
        for (fn in listOf("updates", "downloadUpdate", "finishSignIn", "signedInAt", "me", "takesWishes")) {
            assertTrue("$fn must check the switch first", Regex("""fun $fn\([^)]*\)[^=]*= if \(!enabled\)""").containsMatchIn(feature))
        }
    }
}
