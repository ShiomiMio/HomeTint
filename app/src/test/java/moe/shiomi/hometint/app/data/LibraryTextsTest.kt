// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.util.Locale
import moe.shiomi.hometint.app.TestContext
import moe.shiomi.hometint.format.LibraryInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** What a library converted from an icon pack is called in each language: always what the create page showed. */
class LibraryTextsTest {
    private val ctx = TestContext()

    @Before
    fun setUp() {
        Store.init(ctx)
    }

    @After
    fun tearDown() {
        ctx.delete()
    }

    private fun meta(name: String, description: String, translations: Map<String, LocalText>) =
        IconPacks.Meta(name, "1.0", 1, "", description, null, "", mono = false, translations = translations)

    private fun ref(name: String, description: String, translations: Map<String, LocalText>) =
        LibraryRef("L1", name, false, 1, 1, description = description, translations = translations)

    @Test
    fun theNameReadInSimplifiedChineseIsShownInIt() {
        // (The pack's own text for the phone's language is its main one, so its translations have only the others.)
        val m = meta("图标包", "说明", mapOf("zh-TW" to LocalText("圖示包", "說明"), "en" to LocalText("Icon pack", "About")))
        val t = LibraryMaker.packTexts(m, m.name, m.description, Locale.SIMPLIFIED_CHINESE)
        val lib = ref(m.name, m.description, t)
        assertEquals("图标包", lib.title(Locale.SIMPLIFIED_CHINESE))
        assertEquals("说明", lib.about(Locale.SIMPLIFIED_CHINESE))
        assertEquals("圖示包", lib.title(Locale.TRADITIONAL_CHINESE))
        assertEquals("Icon pack", lib.title(Locale.UK))
        // Nothing is added where the language has no other form.
        assertEquals(m.translations, LibraryMaker.packTexts(m, m.name, m.description, Locale.JAPAN))
    }

    @Test
    fun anEditedTextStandsForEveryLanguage() {
        val m = meta("Icons", "About", mapOf("zh-TW" to LocalText("圖示", "說明"), "ja" to LocalText("アイコン", null)))
        assertEquals(mapOf("zh-TW" to LocalText("圖示"), "ja" to LocalText("アイコン")), LibraryMaker.packTexts(m, "Icons", "Mine", Locale.US))
        assertEquals(mapOf("zh-TW" to LocalText(description = "說明")), LibraryMaker.packTexts(m, "Mine", "About", Locale.US))
        assertEquals(emptyMap<String, LocalText>(), LibraryMaker.packTexts(m, "Mine", "Mine", Locale.US))
    }

    @Test
    fun aLibraryOutOfItsPackHasItsNamesInEveryLanguageAgain() {
        val info = LibraryInfo(1, "Icons", description = "About", translations = mapOf("zh-CN" to LocalText("图标", "说明"), "ja" to LocalText("アイコン")))
        // (Read on a phone in Simplified Chinese: the pack's own name is that one, Japanese the only other.)
        val given = LibraryMaker.NewLibrary("图标", "", "说明", translations = mapOf("ja" to LocalText("アイコン")))
        val lib = LibraryMaker.withInfo(ref(given.name, given.description, given.translations), info, given)
        assertEquals("Icons", lib.name)
        assertEquals("图标", lib.title(Locale.SIMPLIFIED_CHINESE))
        assertEquals("说明", lib.about(Locale.SIMPLIFIED_CHINESE))
        assertEquals(info.translations, lib.translations)
    }

    @Test
    fun aNewNameForALibraryOutOfItsPackIsShown() {
        val info = LibraryInfo(1, "Icons", description = "About", translations = mapOf("zh-CN" to LocalText("图标", "说明")))
        val given = LibraryMaker.NewLibrary("我的图标", "", "说明")
        val lib = LibraryMaker.withInfo(ref(given.name, given.description, given.translations), info, given)
        assertEquals("我的图标", lib.title(Locale.SIMPLIFIED_CHINESE))
        assertEquals("说明", lib.about(Locale.SIMPLIFIED_CHINESE))
    }
}
