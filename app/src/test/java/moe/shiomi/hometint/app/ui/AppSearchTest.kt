// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a search on the app icons page finds: also what is listed while several of its results are chosen. */
class AppSearchTest {
    /** What Android reads these characters as (its Han-Latin transliteration, one reading for each), with spaces between them. */
    private val latin = mapOf(
        '微' to "wei", '信' to "xin", '支' to "zhi", '付' to "fu", '宝' to "bao", '音' to "yin", '乐' to "le", '高' to "gao", '地' to "de", '图' to "tu",
        '网' to "wang", '易' to "yi", '云' to "yun", '银' to "yin", '行' to "xing", '招' to "zhao", '商' to "shang", '程' to "cheng", '旅' to "lu",
        '江' to "jiang", '长' to "zhang", '家' to "jia", '站' to "zhan", '建' to "jian", '生' to "sheng", '活' to "huo", '重' to "zhong", '庆' to "qing",
        '农' to "nong", '返' to "fan", '未' to "wei", '来' to "lai",
    )

    private fun read(s: String) = s.map { latin.getValue(it) }.joinToString(" ")

    private fun finds(label: String, query: String) = found(label, "com.example", query, pinyinKey(label, ::read))

    @Test
    fun appsAreFoundByNameOrPackage() {
        assertTrue(found("Google Maps", "com.google.android.apps.maps", "maps"))
        assertTrue(found("微信", "com.tencent.mm", "TENCENT"))
        assertTrue(found("微信", "com.tencent.mm", "微信"))
        assertFalse(found("微信", "com.tencent.mm", "google"))
    }

    @Test
    fun chineseNamesAreFoundByPinyinOrInitials() {
        for (q in listOf("wx", "weixin", "WeiXin", "wei xin", "weix", "xin", "x")) assertTrue(q, finds("微信", q))
        for (q in listOf("zfb", "zhifubao", "zhif", "fubao", "fb")) assertTrue(q, finds("支付宝", q))
        // (Plain matches as before.)
        assertTrue(finds("微信", "信"))
        assertTrue(finds("微信", "example"))
    }

    @Test
    fun aMatchStartsAtACharacter() {
        for (q in listOf("eixin", "ixin", "wb", "xw", "weixinx", "")) assertFalse(q, pinyinKey("微信", ::read)!!.has(q))
        assertFalse(finds("支付宝", "ifubao"))
    }

    @Test
    fun namesWithLatinWordsAreFoundAsTheyAreTyped() {
        for (q in listOf("qqyy", "qqyinyue", "QQ yinyue", "yy", "yinyue")) assertTrue(q, finds("QQ音乐", q))
        for (q in listOf("googledt", "googleditu", "ditu", "dt")) assertTrue(q, finds("Google 地图", q))
        for (q in listOf("bz", "bzhan")) assertTrue(q, finds("B站", q))
        // (Full-width letters are the same letters.)
        assertTrue(finds("ＱＱ音乐", "qqyy"))
        assertFalse(finds("QQ音乐", "qyy"))
    }

    @Test
    fun charactersWithSeveralReadingsAreFoundByEach() {
        assertTrue(finds("网易云音乐", "wyyyy"))
        assertTrue(finds("网易云音乐", "yunyinyue"))
        assertTrue(finds("乐高", "legao"))
        assertTrue(finds("招商银行", "zsyh"))
        assertTrue(finds("招商银行", "yinhang"))
        assertTrue(finds("行程", "xingcheng"))
        assertTrue(finds("长江", "changjiang"))
        assertTrue(finds("家长", "jiazhang"))
        for (q in listOf("jianhang", "jianhangshenghuo", "jhsh", "hangsh")) assertTrue(q, finds("建行生活", q))
        for (q in listOf("chongqing", "cqnsh", "nongshanghang")) assertTrue(q, finds("重庆农商行", q))
        for (q in listOf("chongfan", "cfwl", "fanwei")) assertTrue(q, finds("重返未来：1999", q))
        // (A query still has to go on with what follows.)
        assertFalse(finds("建行生活", "jianhangx"))
    }

    @Test
    fun theKeyboardsVIsU() {
        for (q in listOf("lvxing", "luxing", "lx")) assertTrue(q, finds("旅行", q))
    }

    @Test
    fun onlyNamesWithChineseCharactersAreRead() {
        val asked = ArrayList<String>()
        val keep = { s: String ->
            asked += s
            read(s)
        }
        assertNull(pinyinKey("Google Maps 2", keep))
        assertNull(pinyinKey("カメラ", keep))
        assertNull(pinyinKey("", keep))
        assertEquals(emptyList<String>(), asked)
        assertTrue(pinyinKey("QQ 微信", keep)!!.has("qqwx"))
        assertEquals(listOf("微信"), asked)
    }
}
