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
 * characters' initials ("wx", "qqyy"). [units]: each character's syllable, and the words between them as they are.
 */
internal class PinyinKey(units: List<String>, chinese: List<Boolean>) {
    private val full = Spelling(units)
    private val initials = Spelling(units.mapIndexed { i, u -> if (chinese[i]) u.take(1) else u })

    /** Whether [query] is this name from one of its characters or words on (case and spaces don't matter). */
    fun has(query: String): Boolean {
        val q = Search.fold(query).replace(" ", "")
        if (q.isEmpty()) return false
        // (A keyboard's "lv" and "nv" are lü and nü, which the syllables have as "lu" and "nu".)
        val typed = q.replace("lv", "lu").replace("nv", "nu")
        return full.has(q) || initials.has(q) || (typed != q && full.has(typed))
    }

    /** [units] written as one, which a query may start at any of. */
    private class Spelling(units: List<String>) {
        private val text = units.joinToString("")
        private val starts = units.runningFold(0) { at, u -> at + u.length }.dropLast(1)

        fun has(q: String) = starts.any { text.startsWith(q, it) }
    }
}

/** [label] in pinyin, read by [read] (Chinese characters to syllables with spaces between them); null when it has no Chinese characters. */
internal fun pinyinKey(label: String, read: (String) -> String): PinyinKey? {
    val text = Search.fold(label)
    val units = ArrayList<String>()
    val chinese = ArrayList<Boolean>()
    fun add(words: List<String>, han: Boolean) = words.filter { it.isNotEmpty() }.forEach {
        units += it
        chinese += han
    }
    // The characters or the word since the last unit.
    val pending = StringBuilder()
    fun flush(han: Boolean) {
        if (pending.isEmpty()) return
        val s = pending.toString()
        pending.setLength(0)
        add(if (han) read(s).lowercase().split(' ').map { w -> w.filter { it in 'a'..'z' } } else listOf(s), han)
    }
    var han = false
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val now = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN
        if (now != han || !Character.isLetterOrDigit(cp)) flush(han)
        han = now
        val word = if (now) (WORD downTo 1).firstNotNullOfOrNull { n -> text.substring(i, minOf(i + n, text.length)).takeIf { it in READINGS } } else null
        if (word != null) {
            flush(true)
            add(READINGS.getValue(word).split(' '), true)
            i += word.length
            continue
        }
        if (Character.isLetterOrDigit(cp)) pending.appendCodePoint(cp)
        i += Character.charCount(cp)
    }
    flush(han)
    return if (chinese.any { it }) PinyinKey(units, chinese) else null
}

/** The longest entry of [READINGS]. */
private const val WORD = 2

/**
 * Characters Android reads the less usual way in apps' names (it has one reading for each: 地图 is "de tu", 音乐 "yin le"),
 * and words where they have another one. Both scripts.
 */
private val READINGS: Map<String, String> = mapOf(
    "地" to "di", "都" to "du", "长" to "chang", "長" to "chang", "调" to "tiao", "調" to "tiao", "还" to "huan", "還" to "huan",
    "厦" to "xia", "廈" to "xia", "茄" to "qie", "曝" to "bao",
    "音乐" to "yin yue", "音樂" to "yin yue", "乐器" to "yue qi", "樂器" to "yue qi", "乐队" to "yue dui", "樂隊" to "yue dui",
    "乐谱" to "yue pu", "樂譜" to "yue pu", "乐曲" to "yue qu", "樂曲" to "yue qu",
    "银行" to "yin hang", "銀行" to "yin hang", "行情" to "hang qing", "行业" to "hang ye", "行業" to "hang ye",
    "家长" to "jia zhang", "家長" to "jia zhang", "校长" to "xiao zhang", "校長" to "xiao zhang", "成长" to "cheng zhang", "成長" to "cheng zhang",
    "增长" to "zeng zhang", "增長" to "zeng zhang", "生长" to "sheng zhang", "生長" to "sheng zhang",
    "重启" to "chong qi", "重啟" to "chong qi", "重置" to "chong zhi", "重复" to "chong fu", "重複" to "chong fu", "重命" to "chong ming",
    "重装" to "chong zhuang", "重裝" to "chong zhuang", "重新" to "chong xin",
    "弹窗" to "tan chuang", "彈窗" to "tan chuang", "调度" to "diao du", "調度" to "diao du", "调查" to "diao cha", "調查" to "diao cha",
    "会计" to "kuai ji", "會計" to "kuai ji", "便宜" to "pian yi", "校准" to "jiao zhun", "校準" to "jiao zhun", "校对" to "jiao dui", "校對" to "jiao dui",
    "睡觉" to "shui jiao", "睡覺" to "shui jiao", "西藏" to "xi zang", "薄荷" to "bo he",
)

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
