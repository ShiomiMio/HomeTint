// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.icu.text.Transliterator
import androidx.annotation.WorkerThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.format.Search

/**
 * A name with Chinese characters as it is typed in pinyin: in full ("weixin" for 微信, "qqyinyue" for QQ音乐) or by the
 * characters' initials ("wx", "qqyy"). [units]: each character's syllables (a character read in several ways has all of
 * them), and the words between them as they are.
 */
internal class PinyinKey(units: List<List<String>>, chinese: List<Boolean>) {
    private val full = Spelling(units)
    private val initials = Spelling(units.mapIndexed { i, u -> if (chinese[i]) u.map { it.take(1) }.distinct() else u })

    /** Whether [query] is this name from one of its characters or words on (case and spaces don't matter). */
    fun has(query: String): Boolean {
        val q = Search.fold(query).replace(" ", "")
        if (q.isEmpty()) return false
        // (A keyboard's "lv" and "nv" are lü and nü, which the syllables have as "lu" and "nu".)
        val typed = q.replace("lv", "lu").replace("nv", "nu")
        return full.has(q) || initials.has(q) || (typed != q && full.has(typed))
    }

    /** [units] written one after the other, which a query may start at any of. */
    private class Spelling(private val units: List<List<String>>) {
        fun has(q: String) = units.indices.any { from(it, q, 0) }

        /** Whether [q] from character [at] on is what unit [i] and those after it start with. */
        private fun from(i: Int, q: String, at: Int): Boolean = at >= q.length || (i < units.size && units[i].any { u ->
            if (q.length - at <= u.length) u.startsWith(q.substring(at)) else q.startsWith(u, at) && from(i + 1, q, at + u.length)
        })
    }
}

/** [label] in pinyin, read by [read] (Chinese characters to syllables with spaces between them); null when it has no Chinese characters. */
internal fun pinyinKey(label: String, read: (String) -> String): PinyinKey? {
    val text = Search.fold(label)
    val units = ArrayList<List<String>>()
    val chinese = ArrayList<Boolean>()
    // The characters or the word since the last unit.
    val pending = StringBuilder()
    fun flush(han: Boolean) {
        if (pending.isEmpty()) return
        val s = pending.toString()
        pending.setLength(0)
        val words = if (han) read(s).lowercase().split(' ').map { w -> w.filter { it in 'a'..'z' } } else listOf(s)
        for (w in words) if (w.isNotEmpty()) {
            units += listOf(w)
            chinese += han
        }
    }
    var han = false
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val now = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN
        if (now != han || !Character.isLetterOrDigit(cp)) flush(han)
        han = now
        val readings = if (now) READINGS[cp] else null
        if (readings != null) {
            flush(true)
            units += readings
            chinese += true
        } else if (Character.isLetterOrDigit(cp)) pending.appendCodePoint(cp)
        i += Character.charCount(cp)
    }
    flush(han)
    return if (chinese.any { it }) PinyinKey(units, chinese) else null
}

/**
 * Characters read in several ways, in both scripts, with each reading: Android has one for each, and not always the one
 * in an app's name (地图 is "de tu", 银行 "yin xing").
 */
private val READINGS: Map<Int, List<String>> = listOf(
    "地 di de", "都 du dou", "长長 chang zhang", "调調 tiao diao", "还還 huan hai", "厦廈 xia sha", "茄 qie jia", "曝 bao pu",
    "乐樂 le yue", "行 xing hang", "重 zhong chong", "弹彈 dan tan", "会會 hui kuai", "便 bian pian", "校 xiao jiao", "觉覺 jue jiao",
    "藏 cang zang", "薄 bao bo", "单單 dan shan", "朴樸 pu piao", "传傳 chuan zhuan", "奇 qi ji", "车車 che ju", "参參 can shen",
    "差 cha chai", "什 shen shi", "率 lu shuai", "角 jiao jue", "系 xi ji", "卡 ka qia", "折 zhe she", "盛 sheng cheng", "石 shi dan",
    "宿 su xiu", "血 xue xie", "给給 gei ji", "着著 zhe zhao zhu", "得 de dei", "了 le liao", "没沒 mei mo", "咖 ka ga", "大 da dai",
    "仔 zi zai", "解 jie xie", "曾 zeng ceng", "贾賈 jia gu", "模 mo mu", "露 lu lou", "降 jiang xiang", "秘 mi bi", "剥剝 bo bao",
    "番 fan pan", "圈 quan juan", "扒 ba pa", "拓 tuo ta", "泊 bo po", "落 luo la", "种種 zhong chong", "划劃 hua", "色 se shai",
    "熟 shu shou", "伽 jia qie ga", "尽盡 jin", "绿綠 lu", "女 nu", "旅 lu", "吧 ba", "和 he huo", "约約 yue yao", "削 xiao xue",
).flatMap { line ->
    val words = line.split(' ')
    words[0].map { it.code to words.drop(1) }
}.toMap()

/** The [PinyinKey]s of names, kept: reading the characters takes a while the first time. */
internal object SearchKeys {
    private val kept = ConcurrentHashMap<String, PinyinKey>()

    /** More than the names of all apps and a few large libraries: what is kept starts anew then. */
    private const val MOST = 20_000

    /** The keys of those of [names] with Chinese characters, by name. */
    @WorkerThread
    fun of(names: Collection<String>): Map<String, PinyinKey> {
        // (One for this call: a Transliterator isn't safe to use from several threads, and is only needed for new names.)
        val latin by lazy(LazyThreadSafetyMode.NONE) { Transliterator.getInstance("Han-Latin; Latin-ASCII") }
        if (kept.size > MOST) kept.clear()
        val out = HashMap<String, PinyinKey>()
        for (name in names) {
            val key = kept[name] ?: pinyinKey(name) { latin.transliterate(it) }?.also { kept[name] = it } ?: continue
            out[name] = key
        }
        return out
    }
}

/** The pinyin of [names] (remembered by the page), read off the main thread; null until it is known. Without it when it can't be read. */
@Composable
internal fun rememberSearchKeys(names: List<String>?): Map<String, PinyinKey>? {
    val keys by produceState<Map<String, PinyinKey>?>(null, names) {
        if (names != null) value = withContext(Dispatchers.IO) { runCatching { SearchKeys.of(names) }.getOrDefault(emptyMap()) }
    }
    return keys
}
