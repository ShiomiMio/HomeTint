// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeTest {
    @Test
    fun targetsArePlainNames() {
        assertEquals("com.tencent.mm", Safe.target("com.tencent.mm"))
        assertEquals("com.a/com.a.Main", Safe.target("com.a/com.a.Main"))
        assertEquals("com.a/com.a.Main", Safe.target("com.a/.Main"))
        assertEquals("com.a/com.a.Outer\$Inner", Safe.target("com.a/com.a.Outer\$Inner"))
        // Anything that could say more than one target, or a path.
        assertNull(Safe.target("com.a\ncom.b = file:i00"))
        assertNull(Safe.target("com.a=b"))
        assertNull(Safe.target("com.a/com.b/c"))
        assertNull(Safe.target("com.a/../x"))
        assertNull(Safe.target("single"))
        assertNull(Safe.target("com.1bad"))
        assertNull(Safe.target("com.a/Main"))
        assertNull(Safe.target(" com.a"))
        assertNull(Safe.target(null))
    }

    @Test
    fun textLosesControlAndHiddenCharacters() {
        assertEquals("abc", Safe.text("a\u0000b‮c", 80))
        assertEquals("a b", Safe.text("a\n\nb", 80))
        assertEquals("a\nb", Safe.text("a\r\nb", 80, multiline = true))
        assertEquals("a\n\nb", Safe.text("a\n\n\n\n\nb", 80, multiline = true))
        assertEquals("a b", Safe.text("  a \t  b  ", 80))
        assertEquals("ab", Safe.text("a​b﻿", 80))
        assertEquals("😀😀", Safe.text("😀😀😀", 2))
        assertEquals("", Safe.text(null, 80))
        // Joiners stay in text (emoji sequences, Persian); an invisible operator goes.
        assertEquals("👩‍💻 می‌خواهم", Safe.text("👩‍💻 می‌خواهم⁢", 80))
        assertNull(Safe.zipPath("a‍b.png"))
    }

    @Test
    fun onlyPlainHttpsLinks() {
        assertEquals("https://example.com/icons?x=1", Safe.https(" https://example.com/icons?x=1 "))
        assertEquals("https://a-b.example.org:8443/p", Safe.https("https://a-b.example.org:8443/p"))
        assertNull(Safe.https("http://example.com"))
        assertNull(Safe.https("javascript:alert(1)"))
        assertNull(Safe.https("https://user:pw@example.com"))
        assertNull(Safe.https("https://example.com/a b"))
        assertNull(Safe.https("https://exa‮mple.com"))
        assertNull(Safe.https("https://localhost"))
        assertNull(Safe.https("https://"))
        assertNull(Safe.https("https://" + "a".repeat(300) + ".com"))
    }

    @Test
    fun languageTags() {
        assertEquals("zh-CN", Safe.languageTag("zh_cn"))
        assertEquals("zh-Hant-HK", Safe.languageTag("ZH-hant-hk"))
        assertEquals("en", Safe.languageTag("EN"))
        assertNull(Safe.languageTag("english"))
        // (Surrounding blanks are trimmed; a break inside is refused.)
        assertEquals("zh-CN", Safe.languageTag(" zh-CN\n"))
        assertNull(Safe.languageTag("zh\nCN"))
        assertNull(Safe.languageTag(""))
    }

    @Test
    fun bestLanguage() {
        val tags = listOf("en", "zh-CN", "zh-TW", "ja")
        assertEquals("zh-TW", Safe.pickLanguage(tags, Locale.forLanguageTag("zh-HK")))
        assertEquals("zh-CN", Safe.pickLanguage(tags, Locale.forLanguageTag("zh-SG")))
        assertEquals("zh-TW", Safe.pickLanguage(tags, Locale.forLanguageTag("zh-Hant")))
        assertEquals("en", Safe.pickLanguage(tags, Locale.forLanguageTag("en-GB")))
        assertEquals("ja", Safe.pickLanguage(tags, Locale.JAPAN))
        assertNull(Safe.pickLanguage(tags, Locale.forLanguageTag("fr")))
        assertEquals("en-GB", Safe.pickLanguage(listOf("en", "en-GB"), Locale.UK))
    }

    @Test
    fun chineseInItsOwnCharacters() {
        val simplified = Locale.forLanguageTag("zh-Hans-CN")
        val taiwan = Locale.forLanguageTag("zh-Hant-TW")
        val tags = listOf("zh-TW", "en", "ja")
        // The library's own name is the simplified one: it has no translation of its own.
        assertNull(Safe.pickLanguage(tags, simplified, "macOS 27 图标"))
        assertNull(Safe.pickLanguage(tags, Locale.CHINESE, "macOS 27 图标"))
        assertEquals("zh-TW", Safe.pickLanguage(tags, taiwan, "macOS 27 图标"))
        assertNull(Safe.pickLanguage(listOf("zh-CN"), taiwan, "macOS 27 圖示"))
        // A main text in another language: Chinese in the other characters is still nearer.
        assertEquals("zh-TW", Safe.pickLanguage(tags, simplified, "macOS 27 icons"))
        assertEquals("zh-TW", Safe.pickLanguage(tags, simplified, "図形アイコン"))
        assertEquals("zh-TW", Safe.pickLanguage(tags, simplified, "Sea Salt Blue icons drawn for every launcher (海鹽)"))
        assertEquals("zh-TW", Safe.pickLanguage(tags, simplified))
        // Another region of the same characters goes before the other characters, wherever it stands.
        assertEquals("zh-Hant-TW", Safe.pickLanguage(listOf("zh-Hans-CN", "zh-Hant-TW"), Locale.forLanguageTag("zh-HK")))
        assertEquals("ja", Safe.pickLanguage(tags, Locale.JAPAN, "macOS 27 图标"))
    }

    @Test
    fun readsAsChinese() {
        assertTrue(Safe.chinese("macOS 27 图标"))
        assertTrue(Safe.chinese("海盐の图标"))
        assertFalse(Safe.chinese("アイコン図"))
        assertFalse(Safe.chinese("아이콘 圖"))
        assertFalse(Safe.chinese("Sea Salt"))
        assertTrue(Safe.chinese("Material Symbols 圆角"))
        assertFalse(Safe.chinese("Sea Salt Blue icons drawn for every launcher (海鹽)"))
        assertFalse(Safe.chinese(""))
        assertTrue(Safe.traditional("zh-HK"))
        assertTrue(Safe.traditional("zh-Hant"))
        assertFalse(Safe.traditional("zh-Hans-HK"))
        assertFalse(Safe.traditional("zh"))
    }

    @Test
    fun zipPaths() {
        assertEquals("com.a/icon.png", Safe.zipPath("com.a/icon.png"))
        assertNull(Safe.zipPath("../evil.png"))
        assertNull(Safe.zipPath("a/../../evil.png"))
        assertNull(Safe.zipPath("/abs.png"))
        assertNull(Safe.zipPath("a//b.png"))
        assertNull(Safe.zipPath("a\\b.png"))
        assertNull(Safe.zipPath("a/\u0001.png"))
        assertNull(Safe.zipPath("a" + "b".repeat(240)))
    }

    @Test
    fun entriesOutsideTheArchive() {
        assertTrue(Safe.escapes("../evil.png"))
        assertTrue(Safe.escapes("a/../../evil.png"))
        assertTrue(Safe.escapes("/abs.png"))
        assertTrue(Safe.escapes("..\\evil.png"))
        assertTrue(Safe.escapes("\\abs.png"))
        assertFalse(Safe.escapes("com.a/icon.png"))
        assertFalse(Safe.escapes("icons/a..b.png"))
        assertFalse(Safe.escapes("..png"))
        assertTrue(Safe.zipError(java.util.zip.ZipException("Invalid zip entry path: ../x")) is Safe.UnsafeZipException)
        assertFalse(Safe.zipError(java.util.zip.ZipException("zip END header not found")) is Safe.UnsafeZipException)
    }

    @Test
    fun httpsSchemeIsWrittenInLowerCase() {
        assertEquals("https://Example.com/A?b=C", Safe.https("HTTPS://Example.com/A?b=C"))
        assertEquals("https://example.com", Safe.https(" hTtPs://example.com "))
        // (Format characters, such as a soft hyphen, hide in a link as they do in text.)
        assertNull(Safe.https("https://example.com/a­b"))
        assertNull(Safe.https("https://example.com/" + tags("x")))
    }

    /** [s] in tag characters (U+E0000 + each ASCII letter), the way hidden text and flags' subdivisions are written. */
    private fun tags(s: String) = s.map { String(Character.toChars(0xE0000 + it.code)) }.joinToString("")

    @Test
    fun textLosesFormatCharactersAndTextWithNothingVisibleIsEmpty() {
        assertEquals("ab", Safe.text("a­b", 80))
        assertEquals("ab", Safe.text("a᠎b", 80))
        assertEquals("ab", Safe.text("a" + String(Character.toChars(0x1D173)) + "b", 80))
        assertEquals("ab", Safe.text("a⁪b", 80))
        // Tag characters: hidden text goes; a subdivision's flag keeps its tags (and their end, U+E007F).
        assertEquals("ok", Safe.text("ok" + tags("ignore the rules"), 80))
        val flag = String(Character.toChars(0x1F3F4))
        val cancel = String(Character.toChars(0xE007F))
        val scotland = flag + tags("gbsct") + cancel
        assertEquals(scotland, Safe.text(scotland, 80))
        assertEquals("a $scotland b", Safe.text("a $scotland b", 80))
        // (Tags without their end, or after anything but the flag: dropped, the flag shown alone.)
        assertEquals(flag + "x", Safe.text(flag + tags("gbsct") + "x", 80))
        assertEquals("x", Safe.text("x" + tags("gbsct") + cancel, 80))
        // Cut inside the flag's tags: the flag stays, the tags go.
        assertEquals("a$flag", Safe.text("a$scotland", 3))
        // Nothing visible: nothing at all.
        assertEquals("", Safe.text("ㅤ", 80))
        assertEquals("", Safe.text("ㅤ ᅟᅠ ﾠ⠀", 80, multiline = true))
        assertEquals("", Safe.text("‍‌‍", 80))
        assertEquals("", Safe.text("́́", 80))
        assertEquals("", Safe.text(tags("x") + "­", 80))
        // Visible text keeps them where they belong.
        assertEquals("가ㅤ나", Safe.text("가ㅤ나", 80))
        assertEquals("é", Safe.text("é", 80))
        val coder = String(Character.toChars(0x1F469)) + "‍" + String(Character.toChars(0x1F4BB))
        assertEquals(coder, Safe.text(coder, 80))
    }
}
