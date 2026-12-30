// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import java.io.File
import java.security.MessageDigest
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.app.data.Community
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.format.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a community library can be installed or updated outside the catalog: its page there, and its own page here. */
class LibraryDownloadTest {
    private val ctx = TestContext()
    private val source = "https://icons.example.org/"

    @After
    fun tearDown() {
        UiPrefs.setCommunity(ctx, true)
        ctx.delete()
    }

    private fun catalog(vararg entries: Map<String, Any?>) = Json.write(mapOf("format" to 1, "name" to "Test", "libraries" to entries.map {
        mapOf("id" to "theirs", "name" to "Theirs", "sha256" to "0".repeat(64), "size" to 10, "url" to source + "files/a.zip", "version" to "1.10") + it
    })).toByteArray()

    private fun entry(vararg fields: Pair<String, Any?>) = Community.parse(source, catalog(mapOf(*fields))).entries.single()

    @Test
    fun aLibraryIsInstalledOrUpdatedOnItsPage() {
        assertEquals(R.string.install, getLabel(entry(), emptyList(), mine = false))
        assertEquals(R.string.update_library, getLabel(entry(), listOf("1.9"), mine = false))
        // (As new as there, or newer, in any copy: nothing to get.)
        assertNull(getLabel(entry(), listOf("1.10"), mine = false))
        assertNull(getLabel(entry(), listOf("1.9", "2.0"), mine = false))
        // Versions without numbers: any other one counts as new.
        assertEquals(R.string.update_library, getLabel(entry("version" to "summer"), listOf("spring"), mine = false))
        assertNull(getLabel(entry("version" to ""), listOf(""), mine = false))
    }

    @Test
    fun whatIsNotPublicIsForItsUploaderOnly() {
        for (e in listOf(entry("hidden" to true), entry("private" to true))) {
            assertNull(getLabel(e, emptyList(), mine = false))
            assertEquals(R.string.install, getLabel(e, emptyList(), mine = true))
        }
    }

    @Test
    fun itsOwnPageKnowsTheCommunitysNewerVersion() {
        assertEquals(source, Community.addSource(ctx, source))
        val key = MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        File(ctx.cacheDir, "community/$key").apply { mkdirs() }.resolve("catalog.json").writeBytes(catalog(emptyMap()))
        val lib = LibraryRef("La", "Theirs", true, 2, 2, version = "1.9", community = "theirs", communitySource = source)
        val newer = newerVersion(ctx, lib)
        assertEquals("1.10", newer?.version)
        assertEquals(source to "theirs", newer?.listed?.let { (s, e) -> s to e.id })
        // An ignored version is still found where the library itself is looked at.
        assertEquals("1.10", newerVersion(ctx, lib.copy(ignored = "1.10"))?.version)
        assertNull(newerVersion(ctx, lib.copy(version = "1.10")))
        assertNull(newerVersion(ctx, lib.copy(community = null)))
        // Switched off, the community isn't asked, not even its saved catalog.
        UiPrefs.setCommunity(ctx, false)
        assertNull(newerVersion(ctx, lib))
    }
}
