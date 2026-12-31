// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.util.Locale

/**
 * Checks for everything that comes from outside the app: icon library zips, backups, and a configuration that may have
 * been edited by hand. Names that end up in the text published to the launcher (one "key = value" per line) or in
 * root's shell (system icon files) must be plain package and class names; text shown to the user loses control and
 * direction-changing characters; links must be https. Plain functions, no Android, so they are unit-tested.
 */
object Safe {
    /** An Android package name: at least two parts, letters, digits and underscores. */
    val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    /** A fully qualified Java class name (activities): parts of letters, digits, underscores and dollar signs. */
    private val CLASS = Regex("^[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+$")

    /** A language tag such as "en", "zh-CN", "zh-Hant-HK". */
    private val LANGUAGE_TAG = Regex("^[a-z]{2,3}(-[A-Z][a-z]{3})?(-([A-Z]{2}|[0-9]{3}))?$")

    fun isPackage(s: String?) = s != null && s.length <= 255 && PACKAGE.matches(s)

    /**
     * An app target, "package" or "package/Activity" (".Short" activity names are expanded), or null when it is anything
     * else: a newline, "=", a space or a path in one would let it say more than one target.
     */
    fun target(s: String?): String? {
        if (s == null || s.length > 512) return null
        val slash = s.indexOf('/')
        if (slash < 0) return s.takeIf(::isPackage)
        val pkg = s.substring(0, slash)
        var act = s.substring(slash + 1)
        if (!isPackage(pkg)) return null
        if (act.startsWith(".")) act = pkg + act
        return if (act.length <= 255 && CLASS.matches(act)) "$pkg/$act" else null
    }

    /**
     * Text to show: control characters and the invisible ones that reorder or hide text (bidirectional overrides and
     * isolates, zero-width spaces, BOM, and every other format character: soft hyphens, tag characters, the Mongolian
     * vowel separator…) removed, line breaks only when [multiline] (at most two in a row), spaces squeezed, trimmed,
     * cut to [max] characters (whole code points). The zero-width joiner and non-joiner stay: emoji sequences and
     * scripts such as Persian and the Indic ones need them (paths and links refuse them, see [hidden]); so do tag
     * characters in a flag's tag sequence (U+1F3F4 and its tags, as in the flag of Scotland). Text with nothing visible
     * in it (only joiners, marks or blank-looking letters such as the Hangul filler) is "".
     */
    fun text(s: String?, max: Int, multiline: Boolean = false): String {
        if (s.isNullOrEmpty()) return ""
        val out = StringBuilder(minOf(s.length, max * 2))
        var newlines = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == '\n'.code || cp == '\r'.code -> {
                    if (cp == '\r'.code && i < s.length && s[i] == '\n') continue
                    if (multiline && newlines < 2) {
                        while (out.endsWith(" ")) out.setLength(out.length - 1)
                        out.append('\n')
                        newlines++
                    } else if (!multiline && out.isNotEmpty() && !out.endsWith(" ")) {
                        out.append(' ')
                    }
                }
                cp == '\t'.code || Character.isSpaceChar(cp) -> if (out.isNotEmpty() && !out.endsWith(" ") && !out.endsWith("\n")) out.append(' ')
                Character.isISOControl(cp) || (hidden(cp) && cp != ZWNJ && cp != ZWJ) -> Unit
                cp == BLACK_FLAG -> {
                    out.appendCodePoint(cp)
                    newlines = 0
                    // (Its tags and their end, when they make a whole sequence: a subdivision's flag. Else the flag alone.)
                    val end = tagSequenceEnd(s, i)
                    if (end > i) {
                        out.append(s, i, end)
                        i = end
                    }
                }
                cp != ZWNJ && cp != ZWJ && Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                else -> {
                    out.appendCodePoint(cp)
                    newlines = 0
                }
            }
        }
        var trimmed = out.toString().trim()
        if (trimmed.codePointCount(0, trimmed.length) > max) {
            trimmed = trimmed.substring(0, trimmed.offsetByCodePoints(0, max))
            // (A flag's tag sequence cut short: its tags go, the flag stays.)
            var cut = trimmed.length
            while (cut > 0 && Character.codePointBefore(trimmed, cut).let { it in TAG_FIRST..TAG_LAST }) cut -= 2
            trimmed = trimmed.substring(0, cut).trimEnd()
        }
        return if (trimmed.codePoints().anyMatch { visible(it) }) trimmed else ""
    }

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D
    /** U+1F3F4 WAVING BLACK FLAG, which tag characters follow in a subdivision's flag (U+E0020–E007E, then U+E007F). */
    private const val BLACK_FLAG = 0x1F3F4
    private const val TAG_FIRST = 0xE0020
    private const val TAG_LAST = 0xE007E
    private const val CANCEL_TAG = 0xE007F

    /** Where a flag's tag sequence starting at [from] in [s] ends (after its U+E007F); [from] when there is none. */
    private fun tagSequenceEnd(s: String, from: Int): Int {
        var j = from
        var tags = 0
        while (j < s.length) {
            val cp = s.codePointAt(j)
            when {
                cp in TAG_FIRST..TAG_LAST && tags < 32 -> tags++
                cp == CANCEL_TAG && tags > 0 -> return j + Character.charCount(cp)
                else -> return from
            }
            j += Character.charCount(cp)
        }
        return from
    }

    /** Letters and symbols that show as blank space: Hangul fillers, the blank Braille pattern. */
    private val BLANK = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)

    /** Whether [cp] shows something by itself (not a space, joiner, mark, format or blank-looking character). */
    private fun visible(cp: Int): Boolean {
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp in BLANK) return false
        return when (Character.getType(cp)) {
            Character.FORMAT.toInt(), Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.CONTROL.toInt() -> false
            else -> true
        }
    }

    /**
     * Characters that change or hide what text looks like: direction marks, embeddings, isolates, zero-width
     * characters, invisible operators. Never in a path or link; in shown text all but [ZWNJ] and [ZWJ] are removed.
     */
    internal fun hidden(cp: Int) = cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2066..0x2069 ||
        cp == 0x061C || cp == 0xFEFF || cp in 0x2060..0x2064 || cp in 0xFFF9..0xFFFB

    /**
     * A web link to show and open: https only (its scheme written "https://", however it was given), a host, no user
     * name or password, no spaces, control or format characters, at most 300 characters; null otherwise.
     */
    fun https(s: String?): String? {
        val url = s?.trim() ?: return null
        if (url.length > 300 || !url.startsWith("https://", ignoreCase = true)) return null
        if (url.any { it.isWhitespace() || it.isISOControl() || hidden(it.code) || it == '\\' }) return null
        if (url.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }) return null
        val host = url.substring(8).substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isEmpty() || '@' in host) return null
        val name = host.substringBefore(':')
        if (!Regex("^[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+$").matches(name)) return null
        return "https://" + url.substring(8)
    }

    private val COMMUNITY_ID = Regex("^[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?$")

    /** A community library id (docs/COMMUNITY.md): lower-case letters, digits and hyphens, at most 64; else null. */
    fun communityId(s: String?): String? = s?.takeIf { COMMUNITY_ID.matches(it) }

    private val LIBRARY_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*[A-Za-z0-9]$")

    /**
     * A library's own id ("id" in its info, docs/LIBRARY_FORMAT.md §4.4): letters, digits, '.', '_' and '-', 3 to 100
     * characters, starting and ending with a letter or digit; else null.
     */
    fun libraryId(s: String?): String? = s?.trim()?.takeIf { it.length in 3..100 && LIBRARY_ID.matches(it) }

    /** A language tag in its usual spelling ("zh_cn" -> "zh-CN"), or null when it isn't one. */
    fun languageTag(s: String?): String? {
        if (s == null || s.length > 20) return null
        val parts = s.trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val tag = parts.mapIndexed { i, p ->
            when {
                i == 0 -> p.lowercase()
                p.length == 4 -> p.lowercase().replaceFirstChar { it.uppercase() }
                else -> p.uppercase()
            }
        }.joinToString("-")
        return tag.takeIf { LANGUAGE_TAG.matches(it) }
    }

    /**
     * Which of [tags] (language tags of translations) suits [locale] best: the same language, region and script, then
     * the same language and region or script, then (for Chinese) the other traditional or simplified regions, then the
     * same language alone; null when none speaks the language. [main]: the text shown when none is picked. When that is
     * Chinese itself, Chinese in the other characters is not picked over it: the author wrote the main text in the
     * characters they gave no translation for.
     */
    fun pickLanguage(tags: Collection<String>, locale: Locale, main: String = ""): String? {
        if (tags.isEmpty()) return null
        val lang = locale.language.lowercase()
        val region = locale.country.uppercase()
        val script = locale.script.ifEmpty {
            // Chinese without a script: the region says which.
            if (lang == "zh") (if (region in setOf("TW", "HK", "MO")) "Hant" else if (region.isNotEmpty()) "Hans" else "") else ""
        }
        val wanted = buildList {
            if (script.isNotEmpty() && region.isNotEmpty()) add("$lang-$script-$region")
            if (region.isNotEmpty()) add("$lang-$region")
            if (script.isNotEmpty()) add("$lang-$script")
            if (lang == "zh") {
                if (script == "Hant") addAll(listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant")) else addAll(listOf("zh-CN", "zh-SG", "zh-Hans"))
            }
            add(lang)
        }
        for (w in wanted) tags.firstOrNull { it.equals(w, ignoreCase = true) }?.let { return it }
        val spoken = tags.filter { it.substringBefore('-').equals(lang, ignoreCase = true) }
        if (lang != "zh") return spoken.firstOrNull()
        return spoken.firstOrNull { traditional(it) == (script == "Hant") } ?: spoken.firstOrNull().takeUnless { chinese(main) }
    }

    /** Whether Chinese tag [tag] is in traditional characters (its script, else its region). */
    fun traditional(tag: String): Boolean {
        val l = Locale.forLanguageTag(tag)
        return l.script.equals("Hant", ignoreCase = true) || (l.script.isEmpty() && l.country in setOf("TW", "HK", "MO"))
    }

    /**
     * Whether [text] reads as Chinese: Chinese characters, hardly any Japanese or Korean letters ("の" in a name), and no
     * more Latin ones than product names bring ("Material Symbols 圆角"), unlike an English text with a Chinese word in it.
     */
    fun chinese(text: String): Boolean {
        var han = 0
        var other = 0
        var latin = 0
        text.codePoints().forEach {
            when (Character.UnicodeScript.of(it)) {
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> other++
                Character.UnicodeScript.LATIN -> latin++
                else -> {}
            }
        }
        return han > 0 && other * 4 <= han && latin <= han * 12
    }

    /**
     * A zip entry name pointing outside the archive ("/x", "../x", also written with "\"). Android 14 and later refuse
     * the whole archive for such a name, so HomeTint refuses it on every version: one zip behaves the same everywhere.
     */
    fun escapes(name: String): Boolean {
        val n = name.replace('\\', '/')
        return n.startsWith("/") || n.split('/').any { it == ".." }
    }

    /**
     * Thrown for an archive with an entry that [escapes]; [zipError] turns the platform's own refusal into it. Also the
     * kind of every other refusal of a whole archive for its names ([LibraryZip.DuplicateEntryException]).
     */
    open class UnsafeZipException(message: String = "zip entry outside the archive") : java.io.IOException(message)

    /** [t], or [UnsafeZipException] when it is Android's refusal of an entry that [escapes] (java.util.zip, API 34+). */
    fun zipError(t: java.util.zip.ZipException): java.io.IOException =
        if (t.message?.startsWith("Invalid zip entry path") == true) UnsafeZipException() else t

    /** The longest path inside a zip [zipPath] takes. */
    const val MAX_ZIP_PATH = 240

    /**
     * A file inside a zip, written as the zip names it: relative, "/" between parts, no empty, "." or ".." part, no
     * backslash or control character, at most [MAX_ZIP_PATH] characters. Null otherwise.
     */
    fun zipPath(s: String?): String? {
        if (s == null || s.isEmpty() || s.length > MAX_ZIP_PATH) return null
        if (s.startsWith("/") || '\\' in s || s.any { it.isISOControl() || hidden(it.code) }) return null
        val parts = s.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return s
    }
}
