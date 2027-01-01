// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import java.util.Locale
import moe.shiomi.hometint.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Updates from GitHub: only releases of this repository with this edition's APK at GitHub's own address, stable versions
 * unless test versions are chosen, the changelog (shiomi.moe) in the user's language, else English, and only the versions between the
 * installed one and the update.
 */
class AppUpdatesTest {
    private val repo = Contributors.repoPath(BuildConfig.REPO_URL)!!

    private fun asset(tag: String, name: String, size: Long = 9_000_000, repo: String = this.repo) = JSONObject()
        .put("name", name).put("state", "uploaded").put("size", size)
        .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/$name")

    private fun release(tag: String, vararg assets: JSONObject, prerelease: Boolean = false, draft: Boolean = false) = JSONObject()
        .put("tag_name", tag).put("prerelease", prerelease).put("draft", draft).put("published_at", "2026-12-04T10:00:00Z")
        .put("html_url", "https://github.com/$repo/releases/tag/$tag").put("assets", JSONArray(assets.toList()))

    private fun both(tag: String, version: String = tag.removePrefix("v"), prerelease: Boolean = false) =
        release(tag, asset(tag, "HomeTint-v$version.apk"), asset(tag, "HomeTint-v$version-noroot.apk"), prerelease = prerelease)

    @Test
    fun releasesWithThisEditionsApk() {
        val json = JSONArray(listOf(
            both("v0.8.0-beta.1", prerelease = true),
            both("v0.7.0"),
            both("0.6.5"),
            // GitHub's pre-release mark alone makes a test version, and so does a suffix alone.
            both("v0.6.4", prerelease = true),
            both("v0.6.3-rc.1"),
            both("v0.9.0").put("draft", true),
            both("latest"),
            both("v0.6.2/../x"),
            // Only the module edition's APK, only the no-root one's, a file elsewhere, an empty file.
            release("v0.6.1", asset("v0.6.1", "HomeTint-v0.6.1.apk")),
            release("v0.6.0", asset("v0.6.0", "HomeTint-v0.6.0-noroot.apk")),
            release("v0.5.9", asset("v0.5.9", "HomeTint-v0.5.9.apk", repo = "someone/HomeTint")),
            release("v0.5.8", asset("v0.5.8", "HomeTint-v0.5.8.apk", size = 0)),
        )).toString()
        val module = AppUpdates.parse(json, repo, noroot = false)
        assertEquals(listOf("0.8.0-beta.1", "0.7.0", "0.6.5", "0.6.4", "0.6.3-rc.1", "0.6.1"), module.map { it.version })
        assertEquals(listOf(true, false, false, true, true, false), module.map { it.test })
        val noroot = AppUpdates.parse(json, repo, noroot = true)
        assertEquals(listOf("0.8.0-beta.1", "0.7.0", "0.6.5", "0.6.4", "0.6.3-rc.1", "0.6.0"), noroot.map { it.version })
        val first = module.first()
        assertEquals("v0.8.0-beta.1", first.tag)
        assertEquals("https://github.com/$repo/releases/download/v0.8.0-beta.1/HomeTint-v0.8.0-beta.1.apk", first.apk)
        assertEquals(1_796_378_400_000L, first.published)
        assertEquals("https://github.com/$repo/releases/tag/v0.8.0-beta.1", first.page)
        assertTrue(AppUpdates.parse("not json", repo).isEmpty())
        assertTrue(AppUpdates.parse("{}", repo).isEmpty())
    }

    @Test
    fun newestOfTheChosenKind() {
        val all = AppUpdates.parse(JSONArray(listOf(both("v0.8.0-beta.1", prerelease = true), both("v0.7.0"), both("v0.6.5"))).toString(), repo, false)
        assertEquals("0.7.0", AppUpdates.pick(all, "0.6.0", test = false)?.version)
        assertEquals("0.8.0-beta.1", AppUpdates.pick(all, "0.6.0", test = true)?.version)
        assertEquals("0.8.0-beta.1", AppUpdates.pick(all, "0.7.0", test = true)?.version)
        assertNull(AppUpdates.pick(all, "0.7.0", test = false))
        // The release of a test version is newer than the test version.
        assertEquals("0.7.0", AppUpdates.pick(all, "0.7.0-beta.3", test = false)?.version)
        assertNull(AppUpdates.pick(all, "0.8.0", test = true))
        assertNull(AppUpdates.pick(emptyList(), "0.6.0", test = true))
    }

    /** Test versions count up: the tenth is newer than the ninth, not older than the second. */
    @Test
    fun testVersionsCountUp() {
        val order = listOf("1.0.7", "1.1.0-alpha.2", "1.1.0-beta", "1.1.0-beta.1", "1.1.0-beta.2", "1.1.0-beta.9", "1.1.0-beta.10",
            "1.1.0-beta.10.1", "1.1.0-beta.11", "1.1.0-rc.1", "1.1.0-rc.12", "1.1.0", "1.1.1-beta.1", "1.1.1", "1.1.1.1", "1.1.2",
            "1.10.0-beta.1")
        for (i in order.indices) for (j in order.indices) {
            assertEquals(order[i] + " / " + order[j], i.compareTo(j), AppUpdates.compare(order[i], order[j]))
        }
        assertEquals(0, AppUpdates.compare("v1.1-beta.2", "1.1.0-beta.2"))
        assertNull(AppUpdates.compare("beta", "1.0"))

        val all = AppUpdates.parse(JSONArray(listOf(both("v1.1.0-beta.9"), both("v1.1.0-beta.10"), both("v1.1.0-beta.2"), both("v1.0.7"))).toString(), repo)
        assertEquals("1.1.0-beta.10", AppUpdates.pick(all, "1.1.0-beta.4", test = true)?.version)
        assertEquals("1.1.0-beta.10", AppUpdates.pick(all, "1.1.0-beta.9", test = true)?.version)
        assertNull(AppUpdates.pick(all, "1.1.0-beta.10", test = true))
        val md = "## 1.1.0-beta.10\n- Ten\n## 1.1.0-beta.9\n- Nine\n## 1.1.0-beta.8\n- Eight\n"
        assertEquals(listOf("1.1.0-beta.10", "1.1.0-beta.9"), AppUpdates.changes(md, "1.1.0-beta.8", "1.1.0-beta.10").map { it.version })
    }

    /** The changelog may come online after the release: nothing in it yet is no changelog, not an empty one. */
    @Test
    fun changelogWithoutTheVersion() {
        val old = listOf(AppUpdates.Changes("1.0", listOf("a")))
        val new = listOf(AppUpdates.Changes("1.1", listOf("b"))) + old
        assertEquals(new, AppUpdates.newestOf(new, "1.1") { error("not asked") })
        assertEquals(new, AppUpdates.newestOf(old, "1.1") { new })
        assertEquals(old, AppUpdates.newestOf(old, "1.1") { emptyList() })
        assertEquals(old, AppUpdates.newestOf(null, "1.1") { old })
        assertNull(AppUpdates.newestOf(emptyList(), "1.1") { emptyList() })
        assertNull(AppUpdates.newestOf(null, "1.1") { null })
    }

    @Test
    fun changelogLanguages() {
        fun lang(tag: String) = AppUpdates.changelogLanguage(Locale.forLanguageTag(tag))
        assertEquals("zh-Hans", lang("zh-CN"))
        assertEquals("zh-Hans", lang("zh"))
        assertEquals("zh-Hans", lang("zh-Hans-HK"))
        assertEquals("zh-Hant", lang("zh-TW"))
        assertEquals("zh-Hant", lang("zh-HK"))
        assertEquals("zh-Hant", lang("zh-Hant"))
        assertEquals("pt-BR", lang("pt-PT"))
        assertEquals("id", AppUpdates.changelogLanguage(Locale.Builder().setLanguage("in").setRegion("ID").build()))
        assertEquals("ja", lang("ja-JP"))
        assertEquals("en", lang("en-GB"))
        assertEquals("en", lang("nl"))
        assertEquals("https://shiomi.moe/hometint/changelog/en.md", AppUpdates.changelogUrl("en"))
        assertEquals("https://shiomi.moe/hometint/changelog/zh-Hans.md", AppUpdates.changelogUrl("zh-Hans"))
    }

    @Test
    fun versionsBetweenInstalledAndUpdate() {
        val md = """
            # Changelog

            Versions below 1.0.0 are pre-releases.

            ## 0.8.0

            - Not yet.

            ## 0.7.0 (unreleased)

            0.6.9 was not released.

            - A first entry that is
              wrapped over two lines, with a [link](https://example.org) and **bold** `code`.
            * Second.

            ### Fixes
            - Third.

            ## 0.6.5
            - Older.

            # Other
            - Not a version's.
        """.trimIndent()
        val c = AppUpdates.changes(md, after = "0.6.5", upTo = "0.7.0")
        assertEquals(listOf("0.7.0"), c.map { it.version })
        assertEquals(listOf(
            "0.6.9 was not released.",
            "A first entry that is wrapped over two lines, with a link and bold code.",
            "Second.",
            "Third.",
        ), c.single().items)
        assertEquals(listOf("0.8.0", "0.7.0"), AppUpdates.changes(md, "0.6.5", "0.8.0").map { it.version })
        assertEquals(listOf("0.7.0", "0.6.5"), AppUpdates.changes(md, "0.6.0", "0.7.0").map { it.version })
        assertTrue(AppUpdates.changes(md, "0.8.0", "0.8.0").isEmpty())
        // Chinese wrapped over lines is joined without a space.
        val zh = AppUpdates.changes("## 0.7.0 (未发布)\n- 第一行\n  第二行\n- English\n  words", "0.6.0", "0.7.0").single()
        assertEquals(listOf("第一行第二行", "English words"), zh.items)
    }

    @Test
    fun savedReleaseCheckedAgain() {
        val r = AppUpdates.parse(JSONArray(listOf(both("v0.7.0"))).toString(), repo).single()
        assertEquals(r, AppUpdates.decode(AppUpdates.encode(r)))
        fun tampered(key: String, value: Any) = AppUpdates.decode(JSONObject(AppUpdates.encode(r)).put(key, value).toString())
        assertNull(tampered("apk", "https://example.org/HomeTint-v0.7.0.apk"))
        assertNull(tampered("version", "0.7.1"))
        assertNull(tampered("tag", "v0.7.0/../../x"))
        assertNull(tampered("size", 0))
        assertEquals("", tampered("page", "https://example.org/")?.page)
        assertNull(AppUpdates.decode("{"))
        assertFalse(AppUpdates.assetName("0.7.0", noroot = true) == AppUpdates.assetName("0.7.0", noroot = false))
    }

    @Test
    fun shortNotesAsToolsReleaseNotesWritesThem() {
        // (tools/release_notes.py app: a title, then each release's notes; a first line that isn't an item is one too.)
        val md = "# HomeTint\n\n## 1.0.5 (2026-12-13)\n\n- Themes, all grown up\n- A pile of fixes ✨\n\n" +
            "## 1.0.0 (2026-12-05)\n\nHello world! 🎉\n- Icon libraries\n"
        val c = AppUpdates.changes(md, "0.9", "1.0.5")
        assertEquals(listOf("1.0.5", "1.0.0"), c.map { it.version })
        assertEquals(listOf("Themes, all grown up", "A pile of fixes ✨"), c[0].items)
        assertEquals(listOf("Hello world! 🎉", "Icon libraries"), c[1].items)
        assertEquals(listOf("1.0.5"), AppUpdates.changes(md, "1.0.4", "1.0.5").map { it.version })
    }

    @Test
    fun fullChangelogInTheReadersLanguage() {
        val zh = AppUpdates.fullChangelogUrl(Locale.forLanguageTag("zh-TW"))
        if (zh == null) return
        assertTrue(zh.endsWith("/blob/main/CHANGELOG.zh-Hans.md"))
        assertTrue(AppUpdates.fullChangelogUrl(Locale.JAPANESE)!!.endsWith("/blob/main/CHANGELOG.md"))
    }
}
