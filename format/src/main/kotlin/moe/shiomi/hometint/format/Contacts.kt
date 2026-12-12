// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

/**
 * Ways to reach an author (on an icon pack's page, on a community author's page): what each kind holds, how it is
 * shown and where a tap goes, the same where it is typed in, where the community server takes it and wherever it is
 * shown. A value is kept as [clean] gives it back (a user name without "@" or the site's address, an e-mail address,
 * an https link, a line of text).
 */
object Contacts {
    /** Contacts one author may give. */
    const val MAX_ENTRIES = 8
    const val LABEL_MAX = 40
    private const val TEXT_MAX = 100
    const val LINK_MAX = 300
    private const val EMAIL_MAX = 254

    enum class Kind(val id: String) {
        TELEGRAM("telegram"),
        X("x"),
        WECHAT("wechat"),
        QQ("qq"),
        /** A Coolapk account, by its user number (UID). */
        COOLAPK("coolapk"),
        EMAIL("email"),
        /** Anything else that is a page (https), named by its label (or the page's host). */
        LINK("link"),
        /** Anything else as a line of text (copied when tapped), named by its label. */
        TEXT("text");

        /** The kinds that the author names themselves ([LINK], [TEXT]); the others are named by the kind. */
        val custom: Boolean get() = this == LINK || this == TEXT

        companion object {
            fun of(id: String?) = entries.firstOrNull { it.id == id }
        }
    }

    private val TELEGRAM = Regex("[A-Za-z][A-Za-z0-9_]{4,31}")
    private val X_NAME = Regex("[A-Za-z0-9_]{1,15}")
    private val WECHAT = Regex("[A-Za-z0-9_-]{5,20}")
    private val QQ = Regex("[1-9][0-9]{4,10}")
    private val COOLAPK = Regex("[1-9][0-9]{0,11}")
    // (Plain ASCII and no "%": a mailto: link made of it can't carry headers or other addresses.)
    private val EMAIL = Regex("[A-Za-z0-9._+-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+")

    /** An e-mail address as HomeTint takes one everywhere (a `mailto:` in front taken off), or null. */
    fun email(s: String?): String? = clean(Kind.EMAIL, s)

    /** One contact as kept: [label] is the author's name for it, for the custom kinds only (needed for [Kind.TEXT]). */
    data class Entry(val kind: Kind, val label: String, val value: String) {
        val shown: String get() = shown(kind, value)
        val link: String? get() = link(kind, value)
    }

    /** A contact from its kind's id, name and value as sent or typed in, each checked and cleaned; null if it isn't one. */
    fun entry(kind: String?, name: String?, value: String?): Entry? {
        val k = Kind.of(kind) ?: return null
        val l = if (k.custom) label(name) else ""
        if (k == Kind.TEXT && l.isEmpty()) return null
        return clean(k, value)?.let { Entry(k, l, it) }
    }

    /** [s] as a contact's name ("Matrix", "Blog"), or "" if nothing is left once cleaned. */
    fun label(s: String?): String = Safe.text(s, LABEL_MAX)

    /**
     * What is typed in (or sent) for [kind] as it is kept, or null if it isn't one: for Telegram and X a user name, with
     * "@" or the site's address taken off (`@name`, `t.me/name`, `https://x.com/name`); for WeChat an ID, for QQ a
     * number; for Coolapk a UID (or its page `coolapk.com/u/123`); an e-mail address (a `mailto:` taken off); an https
     * link; a line of text.
     */
    fun clean(kind: Kind, s: String?): String? {
        val v = s?.trim().orEmpty()
        if (v.isEmpty()) return null
        return when (kind) {
            Kind.TELEGRAM -> name(v, TELEGRAM_SITES)?.takeIf { TELEGRAM.matches(it) }
            Kind.X -> name(v, X_SITES)?.takeIf { X_NAME.matches(it) }
            Kind.WECHAT -> v.takeIf { WECHAT.matches(it) }
            Kind.QQ -> v.takeIf { QQ.matches(it) }
            Kind.COOLAPK -> name(v, COOLAPK_SITES)?.takeIf { COOLAPK.matches(it) }
            Kind.EMAIL -> v.removePrefix("mailto:").takeIf { e ->
                e.length <= EMAIL_MAX && EMAIL.matches(e) && ".." !in e
            }
            Kind.LINK -> Safe.https(v)?.takeIf { it.length <= LINK_MAX }
            Kind.TEXT -> Safe.text(v, TEXT_MAX).takeIf { it.isNotEmpty() }
        }
    }

    private val TELEGRAM_SITES = listOf("t.me/", "telegram.me/", "telegram.dog/")
    private val X_SITES = listOf("x.com/", "twitter.com/", "mobile.twitter.com/")
    private val COOLAPK_SITES = listOf("coolapk.com/u/")

    /**
     * What one typed line is, as far as a line can say: a Telegram, X or Coolapk page (as that kind), another https page,
     * an e-mail address; null for anything else (a WeChat ID or a line of text needs its kind said).
     */
    fun guess(line: String?): Entry? {
        val v = line?.trim().orEmpty()
        val bare = v.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        for ((kind, sites) in listOf(Kind.TELEGRAM to TELEGRAM_SITES, Kind.X to X_SITES, Kind.COOLAPK to COOLAPK_SITES)) {
            if (sites.any { bare.startsWith(it, ignoreCase = true) }) return clean(kind, v)?.let { Entry(kind, "", it) }
        }
        val kind = if (v.startsWith("https://", ignoreCase = true)) Kind.LINK else Kind.EMAIL
        return clean(kind, v)?.let { Entry(kind, "", it) }
    }

    /** [v] without an "@" in front, or the path after one of [sites] (with or without https:// and www.); null if blank. */
    private fun name(v: String, sites: List<String>): String? {
        var s = v.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        sites.firstOrNull { s.startsWith(it, ignoreCase = true) }?.let { site ->
            s = s.substring(site.length).substringBefore('?').substringBefore('#').trimEnd('/')
        }
        return s.removePrefix("@").takeIf { it.isNotEmpty() }
    }

    /** What is shown for a kept [value]: "@name" for Telegram and X, the value as it is otherwise (a link without https://). */
    fun shown(kind: Kind, value: String): String = when (kind) {
        Kind.TELEGRAM, Kind.X -> "@$value"
        Kind.LINK -> value.removePrefix("https://").removeSuffix("/")
        else -> value
    }

    /** Where a tap on a kept [value] goes, or null when it is copied instead (WeChat, QQ, text). */
    fun link(kind: Kind, value: String): String? = when (kind) {
        Kind.TELEGRAM -> "https://t.me/$value"
        Kind.X -> "https://x.com/$value"
        Kind.COOLAPK -> "https://www.coolapk.com/u/$value"
        Kind.EMAIL -> "mailto:$value"
        Kind.LINK -> value
        Kind.WECHAT, Kind.QQ, Kind.TEXT -> null
    }

    /** For a custom contact typed in: a page if [s] is an https link, text otherwise. */
    fun customKind(s: String?): Kind = if (s?.trim()?.startsWith("https://", ignoreCase = true) == true) Kind.LINK else Kind.TEXT
}
