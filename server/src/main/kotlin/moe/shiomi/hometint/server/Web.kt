// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.RatingLevel
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Search
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str
import moe.shiomi.hometint.server.Server.Companion.esc
import java.net.URLEncoder
import java.text.Collator
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * The community in a browser (docs/COMMUNITY.md §4.1): the catalog and the authors, searched and sorted as in the app;
 * a page for each library and each author; one's uploads; one's account (profile, data, deleting it); what one keeps.
 * Plain HTML and one stylesheet (web.css), nothing from other sites; a script only where uploading or a dialog needs
 * one (web.js). The text in the browser's language. [base] is the server's own path ("/" usually).
 *
 * Material 3 Expressive throughout, laid out as Google's own apps and sites (the Play Store app on phones; the Google
 * Account's pages, the Chrome Web Store and Google Play on wide windows): a top app bar holding the search bar and the
 * account menu; the destinations as a short navigation bar at the bottom of compact windows, a collapsed navigation
 * rail from 600 px, an expanded one from 1200 px; libraries and authors as cards; detail pages as a header with figures
 * and actions, then sections, with the uploader's other libraries beside them on wide windows.
 */
internal class Web(
    private val messages: Messages, private val base: String, private val cssVersion: String = "", private val jsVersion: String = "",
    /** The server's address (links previews give for a page and its picture). */
    private val publicUrl: String = "",
    /** A library zip's icons, by its SHA-256 ([LibraryIcons]); null where it can't be read. */
    private val iconIndex: (String) -> LibraryIcons.Index? = { null },
    /** The largest library zip taken, in bytes: the page says so before it sends a larger one. */
    private val maxUpload: Long = 0,
) {
    /** A page's language: its text (escaped), plurals, numbers, dates and the order names sort in. */
    inner class Lang(val tag: String) {
        val locale: Locale = Locale.forLanguageTag(tag)
        val rtl = tag in Messages.RTL
        private val compact by lazy { NumberFormat.getCompactNumberInstance(locale, NumberFormat.Style.SHORT).apply { maximumFractionDigits = 1 } }
        private val integer by lazy { NumberFormat.getIntegerInstance(locale) }
        fun t(key: String, vararg args: String) = esc(messages.text(tag, key, *args))
        fun p(key: String, n: Number) = esc(messages.plural(tag, key, n.toLong()))
        /** [key]'s text with numbers in its "%1${'$'}d"… (and a plain "%d", in order); "%%" as "%". */
        fun d(key: String, vararg n: Long) = esc(numbers(messages.text(tag, key), n))
        /** [key]'s plural form for [count], with numbers as [d]. */
        fun pd(key: String, count: Long, vararg n: Long) = esc(numbers(messages.plural(tag, key, count), n))
        private fun numbers(text: String, n: LongArray): String {
            var t = text
            n.forEachIndexed { i, v -> t = t.replace("%${i + 1}${'$'}d", v.toString()) }
            n.forEach { v -> t = t.replaceFirst("%d", v.toString()) }
            return t.replace("%%", "%")
        }
        /** A count as short as the language writes it (1.2万, 12K). */
        fun n(x: Number): String = esc(compact.format(x.toLong()))
        /** A count in full, its digits grouped as the language groups them (12,345): the admins' figures. */
        fun whole(x: Number): String = esc(integer.format(x.toLong()))
        fun date(ms: Long): String =
            esc(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC)))
        /** [key]'s text with [name] (someone's) in place of its one placeholder, kept to its own direction ([bdi]). */
        fun tn(key: String, name: String): String = esc(messages.text(tag, key, MARK)).replace(MARK, bdi(name))
        /** What goes between two sentences: nothing in Chinese and Japanese, a space elsewhere. */
        val gap = if (tag.startsWith("zh") || tag.startsWith("ja")) "" else " "
    }

    /** The catalog's address without its scheme (icons.shiomi.moe), as shiomi.moe's 404 names its home. */
    private val host: String = runCatching { java.net.URI(publicUrl).host }.getOrNull() ?: "HomeTint"

    /** Who is signed in on the web: their name, the form token for their changes, what they like and keep. */
    class Viewer(
        val login: String, val userId: Long, val name: String, val token: String, val liked: Set<String>, val kept: Set<String>,
        val banned: Boolean = false, val admin: Boolean = false,
        /** The authors they follow (user numbers). */
        val following: Set<Long> = emptySet(),
        /** Their picture as others see it (null: their initial). */
        val avatar: String? = null,
    ) {
        val shown get() = name.ifEmpty { "@$login" }
    }

    /**
     * An author as their page and the authors' list show them: their counts, newest library, and what they chose to say
     * about themselves ([bio], [contacts]: empty while hidden for reports); [reportable]: there is such text to report.
     */
    class Author(
        val userId: Long, val login: String, val name: String, val github: Boolean, val libraries: Int, val likes: Int,
        val downloads: Long, val followers: Int, val newest: Library?, val bio: String, val contacts: List<Contact>, val reportable: Boolean,
        /** Their picture (null: their initial). */
        val avatar: String? = null,
        /** An admin removed their picture and keeps them from showing one (admins can lift that on this page). */
        val avatarLocked: Boolean = false,
        /** Their title: "owner" (the site owner), "admin", or none. */
        val role: String? = null,
    ) {
        val shown get() = name.ifEmpty { "@$login" }
    }

    /**
     * A library as the pages show it: with its likes, its uploader's ways to be supported and the name they chose
     * ([ownerName], empty: their GitHub user name is shown).
     */
    class Item(val lib: Library, val likes: Int, val support: List<SupportEntry>, val ownerName: String = "", val downloads: Long = 0,
               /** The uploader's picture (null: their initial). */
               val ownerAvatar: String? = null,
               /** Its ratings shown: how many recommend it, and how many don't. */
               val up: Int = 0, val down: Int = 0)

    /** A decision as its user reads it: whether it may still be appealed and until when; [warned]: see Server.me. */
    class Notice(val d: Decision, val canAppeal: Boolean, val until: Long, val warned: Boolean)

    /**
     * The viewer's part in reviews and moderation, for their own pages: whether they uploaded a library, how many
     * reviews of their libraries and answers to their reviews are new, their title, whether the site owner asked them
     * to be an admin (and they haven't answered).
     */
    class Standing(val libraries: Boolean = false, val newReviews: Int = 0, val newReplies: Int = 0, val role: String? = null, val invited: Boolean = false,
        val newWishes: Int = 0, val wishesToConfirm: Int = 0, val newFeedback: Int = 0, val toConfirm: Int = 0)

    /**
     * What the user set about themselves, and when their account goes ([deleteAt]: 0 while it stays); their picture:
     * which one they chose ("github", "custom", "none"), the two there are, whether an admin removed it ([avatarLocked])
     * or reports hide it, and the one others see ([avatar]).
     */
    class OwnProfile(
        val name: String, val bio: String, val contacts: List<Contact>, val deleteAt: Long, val deleteDays: Int,
        val avatarChoice: String = "github", val githubAvatar: String? = null, val customAvatar: String? = null,
        val avatarLocked: Boolean = false, val avatarHidden: Boolean = false, val avatar: String? = null,
    )

    /** The search a page's app bar holds: where it goes, what was asked, its placeholder, other fields kept. */
    class SearchBox(val action: String, val q: String, val placeholder: String, val keep: Map<String, String> = emptyMap(), val clearLabel: String = "") {
        /** The same list without the search. */
        val clear: String get() = action + if (keep.isEmpty()) "" else "?" + keep.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, Charsets.UTF_8) }
    }

    /** How a page shows when its link is shared: a line about it and its picture (an absolute address). */
    class Preview(val description: String, val image: String)

    private fun title(l: Library, locale: Locale) = pick(l, locale)?.name ?: l.name
    private fun about(l: Library, locale: Locale) = pick(l, locale)?.description ?: l.description
    private fun pick(l: Library, locale: Locale) =
        Safe.pickLanguage(l.translations.keys, locale, "${l.name} ${l.description}")?.let { l.translations[it] }

    /** Who uploaded it, as they are shown: the name they chose, else "@" and their GitHub user name. */
    private fun who(i: Item) = i.ownerName.ifEmpty { "@" + i.lib.owner }

    /** Text someone typed (a name, "@" and a user name), isolated so it keeps its own direction on right-to-left pages. */
    private fun bdi(s: String) = "<bdi>" + esc(s) + "</bdi>"

    /** Text someone wrote, escaped, its lines kept. */
    private fun lines(s: String) = esc(s).replace("\n", "<br>")

    // ---- shared pieces ------------------------------------------------------------------------------------------------

    /**
     * A form posting a change to [action], then back to [back]: hidden fields and one button; [pressed] says the
     * button's toggle state (a like, keeping, following).
     */
    private fun form(v: Viewer, action: String, back: String, fields: Map<String, String>, button: String, cls: String = "button tonal", pressed: Boolean? = null): String =
        """<form method="post" action="${esc(base)}web/${esc(action)}"><input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="${esc(back)}">""" +
            fields.entries.joinToString("") { (k, value) -> """<input type="hidden" name="${esc(k)}" value="${esc(value)}">""" } +
            """<button class="$cls" type="submit"${if (pressed != null) " aria-pressed=\"$pressed\"" else ""}>$button</button></form>"""

    /** The search bar (SearchBarTokens: 56 high, full corner, body large, leading icon), in the app bar. */
    private fun searchBar(s: SearchBox) =
        """<form class="search" role="search" action="${esc(s.action)}" method="get"><label class="search-bar">${WebIcons.svg(WebIcons.SEARCH)}""" +
            """<input type="search" name="q" value="${esc(s.q)}" placeholder="${s.placeholder}" aria-label="${s.placeholder}" maxlength="${Search.MAX_QUERY}" enterkeyhint="search">""" +
            (if (s.q.isEmpty()) "" else """<a class="icon-button search-clear" href="${esc(s.clear)}" aria-label="${s.clearLabel}" title="${s.clearLabel}">${WebIcons.svg(WebIcons.CLOSE)}</a>""") + "</label>" +
            s.keep.entries.joinToString("") { (k, v) -> """<input type="hidden" name="${esc(k)}" value="${esc(v)}">""" } + "</form>"

    /**
     * The order of a list: a chip naming the order chosen, with a trailing arrow, opening a menu of the orders (links: no
     * script needed), at the start of the list's chip row (as the Play Store app's). [options]: address, name, chosen.
     */
    private fun sortMenu(lang: Lang, options: List<Triple<String, String, Boolean>>): String {
        val current = options.firstOrNull { it.third }?.second ?: options.first().second
        return """<details class="menu-anchor sort"><summary class="select-btn"><span class="select-label">${lang.t("srv_sort")}</span>""" +
            """<span>$current</span>${WebIcons.svg(WebIcons.EXPAND)}</summary><div class="menu">""" +
            options.joinToString("") { (href, label, on) ->
                """<a class="mi" href="${esc(href)}"${if (on) " aria-current=\"true\"" else ""}>${if (on) WebIcons.svg(WebIcons.CHECK) else "<span class=\"icon\"></span>"}<span>$label</span></a>"""
            } + "</div></details>"
    }

    /** Figures in a row, each a value over its name, with dividers between (as Google Play's and the Web Store's headers). */
    private fun stats(items: List<Pair<String, String>>) =
        "<ul class=\"stats${if (items.size == 5) " five" else ""}\">" + items.joinToString("") { (v, label) -> "<li><span class=\"stat-value\">$v</span><span class=\"stat-label\">$label</span></li>" } + "</ul>"

    /** The way back, as a breadcrumb naming the page it goes to ([label]). */
    private fun back(lang: Lang, to: String, label: String = lang.t("back")) =
        """<nav class="crumbs"><a href="${esc(base)}${esc(to.removePrefix("/"))}">${WebIcons.svg(WebIcons.BACK, mirrored = true)}<span>$label</span></a></nav>"""

    /**
     * A person's picture ([pic], their own or their GitHub one) over the first letter of how they are shown, on a tinted
     * circle: the letter shows while the picture loads, if it can't, and when there is none. Their name is beside it.
     */
    private fun avatar(shown: String, cls: String = "avatar", pic: String? = null): String {
        val first = shown.removePrefix("@").codePoints().findFirst().let { if (it.isPresent) String(Character.toChars(it.asInt)).uppercase() else "?" }
        val img = if (pic == null) "" else """<img src="${esc(pic)}" alt="" loading="lazy" decoding="async">"""
        return """<span class="$cls${if (pic == null) "" else " pic"}" aria-hidden="true">${esc(first)}$img</span>"""
    }

    /** A switch, as anthropic.com's toggle (a 36 x 22 track, a 16 px knob); [value]: what a form sends while it is on. */
    private fun switch(name: String, checked: Boolean = false, value: String? = null) =
        """<span class="switch-box"><input class="switch" type="checkbox" role="switch" name="$name"${if (value == null) "" else " value=\"$value\""}${if (checked) " checked" else ""}></span>"""

    /** A section title; [to]: a page with all of it, reached from the title and its arrow (as Google Play's). */
    private fun sectionTitle(text: String, to: String? = null) = if (to == null) """<h2 class="section-title">$text</h2>"""
        else """<h2 class="section-title"><a class="title-link" href="${esc(to)}">$text${WebIcons.svg(WebIcons.BACK, cls = "forward")}</a></h2>"""

    /** Nothing to show: an icon, what is missing, and (after a search or a filter) a way back to everything ([clear]). */
    private fun empty(lang: Lang, text: String, clear: String?, icon: String = WebIcons.SEARCH_OFF, go: Pair<String, String>? = null) =
        """<div class="empty">${WebIcons.svg(icon)}<p>$text</p>""" +
            (if (clear == null) "" else """<a class="button tonal" href="${esc(clear)}">${WebIcons.svg(WebIcons.CLOSE)}${lang.t("clear")}</a>""") +
            (go?.let { (href, label) -> """<a class="button tonal" href="${esc(href)}">$label</a>""" } ?: "") + "</div>"

    /** The next part of a long list: a link to the same list showing [next] items. */
    private fun showMore(lang: Lang, href: String) =
        """<div class="more"><a class="button tonal" href="${esc(href)}">${WebIcons.svg(WebIcons.EXPAND)}${lang.t("srv_show_more")}</a></div>"""

    /** Sharing the page: the system's share sheet, or its address copied (web.js reveals the button where it can do either). */
    private fun share(lang: Lang, path: String) =
        """<button class="button tonal" type="button" data-share="${esc(publicUrl + path.removePrefix("/"))}" data-copied="${lang.t("copied")}" hidden>${WebIcons.svg(WebIcons.SHARE)}${lang.t("share")}</button>"""

    private fun script() = """<script src="${esc(base)}web.js?v=${esc(jsVersion)}" defer></script>"""

    /** The footer of a focused page (signing in, a step, a policy): its policies and the language, on one line. */
    private fun slimFooter(lang: Lang) =
        """<footer class="foot-slim"><nav class="foot-slim-inner" aria-label="${lang.t("community_rules")}"><span>HomeTint</span>""" +
            """<a href="${esc(base)}rules">${lang.t("community_rules")}</a><a href="${esc(base)}privacy">${lang.t("community_privacy")}</a>""" +
            """<a href="${esc(base)}language">${lang.t("language")}</a></nav></footer>"""

    /**
     * The dark footer on every other page, as shiomi.moe's: the name large on the start side; the destinations, the
     * policies and supporting development as labelled columns of rows; the notice about who owns what and the copyright
     * in small print under them. (The language is in the masthead, as there.)
     */
    private fun footer(lang: Lang, viewer: Viewer?) =
        """<footer class="site-foot"><div class="foot-inner"><a class="foot-brand" href="${esc(base)}">$logo<span>HomeTint</span></a><div class="foot-cols">""" +
            """<nav class="foot-col" aria-label="${lang.t("community")}"><p class="foot-label">${lang.t("community")}</p>""" +
            destinations(lang, viewer).joinToString("") { (_, href, v) -> """<a href="${esc(href)}">${v.second}</a>""" } +
            """</nav><nav class="foot-col" aria-label="${lang.t("srv_page_policy")}"><p class="foot-label">${lang.t("srv_page_policy")}</p>""" +
            """<a href="${esc(base)}rules">${lang.t("community_rules")}</a><a href="${esc(base)}privacy">${lang.t("community_privacy")}</a></nav>""" +
            """<div class="foot-col"><p class="foot-label">${lang.t("srv_donate")}</p><a href="${esc(base)}support">${lang.t("about_support")}</a></div>""" +
            """</div></div><p class="foot-legal">${lang.t("community_notice")}<br>${lang.t("copyright")}</p></footer>"""

    // ---- the catalog, the authors, what one keeps ---------------------------------------------------------------------

    /** The catalog's search, for the app bar. */
    fun catalogSearch(lang: Lang, query: String, sort: String) =
        SearchBox(base, query.take(Search.MAX_QUERY), lang.t("community_search"), if (sort != "new") mapOf("sort" to sort) else emptyMap(), lang.t("clear"))

    /**
     * The catalog: [query] searched for (as the app searches), sorted by [sort] ("new", "likes", "downloads" or "name"),
     * of one [kind] ("mono", "color"; empty: both); the first [limit] of them.
     */
    fun catalog(lang: Lang, all: List<Item>, query: String, sort: String, notice: String? = null, kind: String = "", limit: Int = PAGE): String {
        val terms = Search.terms(query)
        val found = all.filter { i ->
            (terms.isEmpty() || Search.matches(terms, Search.haystack(listOf(i.lib.name, i.lib.description, i.lib.author, "@" + i.lib.owner, i.ownerName, i.lib.license) +
                i.lib.translations.values.flatMap { listOf(it.name, it.description) }))) &&
                (kind != "mono" || i.lib.mono > 0) && (kind != "color" || i.lib.color > 0)
        }
        val collator = Collator.getInstance(lang.locale)
        val sorted = when (sort) {
            "likes" -> found.sortedByDescending { it.likes }
            "downloads" -> found.sortedByDescending { it.downloads }
            "rating" -> found.sortedByDescending { ratingScore(it.up, it.down) }
            "name" -> found.sortedWith(compareBy(collator) { title(it.lib, lang.locale) })
            else -> found.sortedByDescending { it.lib.updated }
        }
        val q = query.take(Search.MAX_QUERY)
        fun link(s: String = sort, k: String = kind, n: Int = 0, withQuery: Boolean = true): String {
            val params = listOfNotNull("sort=$s".takeIf { s != "new" }, "kind=$k".takeIf { k.isNotEmpty() },
                q.takeIf { it.isNotEmpty() && withQuery }?.let { "q=" + enc(it) }, "n=$n".takeIf { n > 0 })
            return if (params.isEmpty()) base else base + "?" + params.joinToString("&")
        }
        val order = sortMenu(lang, listOf("new" to "community_sort_new", "likes" to "community_sort_likes", "downloads" to "community_sort_downloads",
            "rating" to "community_sort_rating", "name" to "community_sort_name").map { (key, label) -> Triple(link(s = key), lang.t(label), key == sort) })
        // (Monet icons or colour icons: the app's two kinds; filter chips, one chosen at a time.)
        val kinds = listOf("" to "filter_all", "mono" to "section_mono", "color" to "section_color").joinToString("") { (key, label) ->
            val on = key == kind
            """<a class="seg-btn" href="${esc(link(k = key))}"${if (on) " aria-current=\"true\"" else ""}>${lang.t(label)}</a>"""
        }
        val searching = q.isNotEmpty() || kind.isNotEmpty()
        val list = if (sorted.isEmpty()) empty(lang, lang.t(if (all.isEmpty()) "community_empty" else "no_matching_libraries"),
                if (!searching) null else link(k = "", withQuery = false), if (all.isEmpty()) WebIcons.GRID else WebIcons.SEARCH_OFF)
            else cards(lang, sorted.take(limit), showOwner = true, sort) + if (sorted.size > limit) showMore(lang, link(n = limit + PAGE)) else ""
        return """<main class="page wide">
<div class="page-head"><h1 class="display">${lang.t("community")}</h1><p class="count" role="status">${lang.p("library_count", sorted.size)}</p></div>
${if (notice != null) """<p class="banner" role="note">${esc(notice).replace("\n", "<br>")}</p>""" else ""}
<div class="toolbar"><div class="segmented" role="group" aria-label="${lang.t("srv_icons")}">$kinds</div>$order</div>
$list
</main>${script()}"""
    }

    /** The authors' search, for the app bar. */
    fun authorsSearch(lang: Lang, query: String, sort: String) =
        SearchBox(base + "authors", query.take(Search.MAX_QUERY), lang.t("community_authors_search"), if (sort != "popular") mapOf("sort" to sort) else emptyMap(), lang.t("clear"))

    /** The authors: [query] searched for in their names, ranked by [sort]; whom the viewer follows first ([followed]). */
    fun authors(lang: Lang, found: List<Author>, query: String, sort: String, followed: List<Author> = emptyList(), limit: Int = PAGE): String {
        val q = query.take(Search.MAX_QUERY)
        fun link(s: String, n: Int = 0): String {
            val params = listOfNotNull("sort=$s".takeIf { s != "popular" }, q.takeIf { it.isNotEmpty() }?.let { "q=" + enc(it) }, "n=$n".takeIf { n > 0 })
            return base + "authors" + if (params.isEmpty()) "" else "?" + params.joinToString("&")
        }
        val order = sortMenu(lang, listOf("popular" to "community_sort_popular", "likes" to "community_sort_likes", "downloads" to "community_sort_downloads",
            "followers" to "community_sort_followers", "libraries" to "community_sort_libraries", "new" to "community_sort_new")
            .map { (key, label) -> Triple(link(key), lang.t(label), key == sort) })
        val list = if (found.isEmpty()) empty(lang, lang.t("no_matching_authors"), if (q.isEmpty()) null else base + "authors" + (if (sort != "popular") "?sort=$sort" else ""))
            else people(lang, found.take(limit)) + if (found.size > limit) showMore(lang, link(sort, limit + PAGE)) else ""
        // (Whom one follows, above everyone, while not searching.)
        val mine = if (followed.isEmpty() || q.isNotEmpty()) "" else
            """<section class="block first">${sectionTitle(lang.t("community_following"))}${people(lang, followed)}</section>""" +
                """<section class="block">${sectionTitle(lang.t("community_authors"))}"""
        return """<main class="page wide">
<div class="page-head"><h1 class="display">${lang.t("community_authors")}</h1>$order</div>
$mine$list${if (mine.isEmpty()) "" else "</section>"}
</main>${script()}"""
    }

    /** What one keeps (the libraries saved with "keep"), newest first as kept. */
    fun saved(lang: Lang, kept: List<Item>): String = """<main class="page wide">
<div class="page-head"><h1 class="display">${lang.t("community_kept")}</h1></div>
${if (kept.isEmpty()) empty(lang, lang.t("community_empty"), null, WebIcons.BOOKMARK, base to lang.t("community")) else cards(lang, kept, showOwner = true)}
</main>${script()}"""

    /**
     * Authors as a table (as Anthropic's lists): their initial, name and user name (when they chose a name), then their
     * libraries, likes and downloads in columns; on phones the figures go below the name, each with its name.
     */
    private fun people(lang: Lang, found: List<Author>): String {
        fun num(label: String, value: String) = """<span class="num"><span class="num-label">$label</span>$value</span>"""
        return """<ul class="rows people"><li class="rows-head" aria-hidden="true"><span>${lang.t("community_authors")}</span><span>${lang.t("libraries")}</span>""" +
            """<span>${lang.t("srv_stat_likes")}</span><span>${lang.t("srv_downloads")}</span></li>""" + found.joinToString("") { a ->
            """<li><a class="row" href="${esc(base)}user/${esc(a.login)}"><span class="row-main">${avatar(a.shown, pic = a.avatar)}<span class="row-text">""" +
                """<span class="row-title">${bdi(a.shown)}</span>${if (a.name.isEmpty()) "" else "<span class=\"row-sub\"><bdi>@${esc(a.login)}</bdi></span>"}""" +
                (if (a.role == null) "" else "<span class=\"labels\">${roleTag(lang, a.role)}</span>") + "</span></span>" +
                num(lang.t("libraries"), lang.n(a.libraries)) + num(lang.t("srv_stat_likes"), lang.n(a.likes)) + num(lang.t("srv_downloads"), lang.n(a.downloads)) +
                "</a></li>"
        } + "</ul>"
    }

    private fun cards(lang: Lang, items: List<Item>, showOwner: Boolean, sort: String = "") =
        "<ul class=\"grid\">" + items.joinToString("") { i -> "<li>" + card(lang, i, showOwner, sort) + "</li>" } + "</ul>"

    /**
     * One library in the grid: its picture on a tile, its name, who uploaded it, its ratings in a few words (with enough
     * of them), its likes and downloads; ranked by rating ([sort]), its ratings instead (as the app's list says the figure
     * it is ranked by).
     */
    private fun card(lang: Lang, i: Item, showOwner: Boolean, sort: String = ""): String {
        val l = i.lib
        val said = listOf(lang.p("community_likes", i.likes), lang.p("community_downloads", i.downloads)).joinToString(", ")
        val stats = if (sort == "rating") """<span class="card-stats"><span>${ratingLine(lang, i.up, i.down)}</span></span>"""
            else """<span class="card-stats"><span class="vh">$said</span><span aria-hidden="true">${WebIcons.svg(WebIcons.FAVORITE)}${lang.n(i.likes)}</span>""" +
                """<span aria-hidden="true">${WebIcons.svg(WebIcons.DOWNLOAD)}${lang.n(i.downloads)}</span></span>"""
        val level = ratingLevel(lang, i.up, i.down)?.let { "<span class=\"card-level\">$it</span>" }.orEmpty()
        return """<a class="card" href="${esc(base)}library/${esc(l.id)}"><span class="art">${cover(l, "cover")}</span><span class="card-text">""" +
            """<span class="card-title">${bdi(title(l, lang.locale))}</span>${if (showOwner) "<span class=\"card-sub\">${bdi(who(i))}</span>" else ""}""" +
            "$level$stats</span></a>"
    }

    /**
     * A page that isn't (any more), laid out and worded as shiomi.moe's own 404: "404" over the statement (a bold "Lost?",
     * then that nothing is here, or what [key] says is gone) and the way to the catalog, named by its address.
     */
    fun notFound(lang: Lang, key: String = "srv_lost_text"): String = """<main class="page"><header class="page-top lost">
<p class="kicker">404</p>
<h1 class="statement"><b>${lang.t("srv_lost_lead")}</b>${lang.gap}${lang.t(key)}</h1>
<div class="actions"><a class="button" href="${esc(base)}">${esc(host)}</a></div>
</header></main>${script()}"""

    /**
     * Where the service is not offered, laid out as anthropic.com's own "App unavailable" page: its picture (a map pin
     * with a cross, our drawing), the sentence as a serif display title, the source of the country table. (Its own
     * title, sentence and "view supported countries" button follow once those strings and the regions page exist.)
     */
    fun unavailable(lang: Lang): String = """<main class="page gate-page"><section class="gate-block">
<div class="gate-art">$PIN_X</div>
<h1 class="gate-title">${lang.t("srv_unavailable_title")}</h1>
<p class="gate-text">${lang.t("srv_unavailable_text")}</p>
<p class="gate-actions"><a class="button" href="${esc(base)}regions">${lang.t("srv_view_regions")}</a></p>
<p class="gate-credit"><a href="https://db-ip.com" rel="noopener noreferrer">IP Geolocation by DB-IP</a></p>
</section></main>"""

    /**
     * Where the community is offered (the gate's button leads here; open to those it turns away): everywhere but the
     * operator's list, [countries] named in the page's language and sorted; anthropic.com's supported-regions page, the
     * other way round, as this server keeps a list of where it isn't offered. [countries]: where it is offered when
     * [allowList], else where it is not.
     */
    fun regions(lang: Lang, countries: List<String>, allowList: Boolean = false): String = """<main class="page doc"><article class="sheet doc regions-page">
<h1>${lang.t("srv_regions_title")}</h1>
""" + (if (!allowList && countries.isEmpty()) "<p>${lang.t("srv_regions_none")}</p>"
        else "<p>${lang.t(if (allowList) "srv_regions_allowed" else "srv_regions_text")}</p><ul class=\"regions\">" +
            countries.joinToString("") { "<li>${esc(it)}</li>" } + "</ul>") + """
<p class="facts"><a href="https://db-ip.com" rel="noopener noreferrer">IP Geolocation by DB-IP</a></p>
</article></main>"""

    private fun counts(lang: Lang, l: Library): List<String> = buildList {
        if (l.mono > 0 || l.color == 0) add(lang.p("mono_count", l.mono))
        if (l.color > 0) add(lang.p("color_count", l.color))
    }

    /**
     * The library's picture: its cover when it has one, else up to four of its icons in a 2 × 2 grid (as the app makes
     * one); a Monet icon (a white glyph) drawn on a tinted plate as the app themes it.
     */
    private fun cover(l: Library, cls: String): String {
        if (l.previews.isEmpty()) return "<span class=\"$cls\"></span>"
        val kinds = l.previews.indices.map(l::kind)
        fun picture(file: String, kind: String, own: String): String {
            val img = """<img src="${esc(base)}files/${esc(file)}" alt="" loading="lazy" decoding="async">"""
            return if (kind == "mono") "<span class=\"$own mono\">$img</span>" else "<span class=\"$own\">$img</span>"
        }
        if (kinds[0] == "cover" || l.previews.size == 1) return picture(l.previews[0], kinds[0], cls)
        return "<span class=\"$cls grid4\">" + l.previews.take(4).zip(kinds).joinToString("") { (f, k) -> picture(f, k, "cell") } + "</span>"
    }

    // ---- a library's page ---------------------------------------------------------------------------------------------

    /**
     * One library's page (as Google Play's app pages): its header (picture, name, uploader, the download and toggles),
     * figures; then about, its icons (from the one numbered [icons] of each kind on), details, support; the uploader's
     * other libraries ([more]) beside it on wide windows.
     */
    fun library(lang: Lang, i: Item, viewer: Viewer? = null, more: List<Item> = emptyList(), reviews: Reviews? = null, icons: Int = 0): String {
        val l = i.lib
        val part = part(l, icons)
        val dialogs = StringBuilder()
        val ratings = reviews?.let { reviewsBlock(lang, viewer, i, it, "/library/${l.id}", full = false, dialogs) }.orEmpty()
        val name = esc(title(l, lang.locale))
        val description = esc(about(l, lang.locale)).replace("\n", "<br>")
        val facts = buildList {
            add(lang.t("srv_uploader") to """<a href="${esc(base)}user/${esc(l.owner)}">${bdi(who(i))}</a>""")
            if (l.author.isNotEmpty()) add(lang.t("library_author") to bdi(l.author))
            if (l.version.isNotEmpty()) add(lang.t("library_version") to esc(l.version))
            if (l.license.isNotEmpty()) add(lang.t("library_license") to esc(l.license))
            add(lang.t("srv_icons") to counts(lang, l).joinToString("<br>"))
            add(lang.t("srv_size") to size(l.size))
            add(lang.t("srv_updated") to lang.date(l.updated))
            l.homepage?.let { add(lang.t("library_homepage") to """<a href="${esc(it)}" rel="noopener noreferrer nofollow ugc">${esc(it.removePrefix("https://").removeSuffix("/"))}</a>""") }
        }
        val details = facts.joinToString("", "<dl class=\"facts-grid\">", "</dl>") { (k, v) -> "<div><dt>$k</dt><dd>$v</dd></div>" }
        // (The icons by kind, as the app's import preview counts them; the size where one kind leaves room.)
        val figures = stats(buildList {
            add(lang.n(i.likes) to lang.t("srv_stat_likes"))
            add(lang.n(i.downloads) to lang.t("srv_downloads"))
            if (l.mono > 0 || l.color == 0) add(lang.n(l.mono) to lang.t("section_mono"))
            if (l.color > 0) add(lang.n(l.color) to lang.t("section_color"))
            if (this.size < 4) add(size(l.size) to lang.t("srv_size"))
        })
        val report = if (viewer != null && !viewer.banned && viewer.userId != l.ownerId)
            reportForm(lang, viewer, "report/${l.id}", "/library/${l.id}", lang.t("community_report"), listOf("copyright", "inappropriate", "broken", "other")) else ""
        val more = if (more.isEmpty()) "" else """<section class="block">${sectionTitle(lang.tn("srv_more_from", who(i)), base + "user/" + l.owner)}${cards(lang, more, showOwner = false)}</section>"""
        return """<main class="page detail">
${if (part.from == 0) back(lang, "/", lang.t("libraries")) else back(lang, "/library/${l.id}", bdi(title(l, lang.locale)))}
<header class="article-head"><div class="article-text">
<p class="eyebrow"><a class="by" href="${esc(base)}user/${esc(l.owner)}">${avatar(who(i), "avatar tiny", i.ownerAvatar)}${bdi(who(i))}</a>${if (l.license.isEmpty()) "" else "<span>${esc(l.license)}</span>"}</p>
<h1 class="display"><bdi>$name</bdi></h1>
${if (description.isNotEmpty()) """<p class="lead" dir="auto">$description</p>""" else ""}
${if (reviews != null) ratingSummary(lang, i) else ""}
<div class="hero-actions">${actions(lang, i, viewer)}${share(lang, "/library/" + l.id)}${if (viewer?.admin == true) manage(lang, "admin/library/" + l.id) else ""}</div>
<p class="hint">${lang.t("srv_import_hint")}</p>
</div><div class="article-art">${cover(l, "cover large")}</div></header>
$figures
${previews(lang, l, part, "library/${l.id}")}
<section class="block">${sectionTitle(lang.t("srv_details"))}$details</section>
${support(lang, i.support)}
$ratings
$more
$report
</main>
$dialogs${script()}"""
    }

    /** A library's icons by kind ([cells]: none where its zip can't be read), of which a page shows those [from] on. */
    private class Part(val cells: Map<String, List<LibraryIcons.Cell>>, val from: Int)

    private fun part(l: Library, from: Int): Part {
        val cells = iconIndex(l.sha256)?.cells.orEmpty().groupBy { it.kind }
        // (Past the last one of each kind, as after a new version with fewer: from the start.)
        return Part(cells, if (cells.values.any { it.size > from }) from else 0)
    }

    /**
     * The library's icons, as the app's import preview shows them: a section of Monet icons on their plates, then one of
     * colour icons, each named by the app it is for (the server knows no app's label); [ICONS_PAGE] of each, the next
     * ones behind a link to [page] again, as a library may have tens of thousands. Read from the zip ([LibraryIcons]);
     * where it can't be, the previews kept at upload (up to four besides a cover).
     */
    private fun previews(lang: Lang, l: Library, part: Part, page: String): String {
        fun cell(src: String?, kind: String, app: String?): String {
            // (Longer than a package name can be: left out, or a page of such names would be mostly them.)
            val name = app?.takeIf { it.length <= ICON_NAME_MAX }?.let(::esc).orEmpty()
            // (An icon too large to serve: its cell, empty.)
            val img = if (src == null) "" else """<img src="$src" alt="$name"${if (name.isEmpty()) "" else " title=\"$name\""} loading="lazy" decoding="async">"""
            return "<li>" + (if (kind == "mono") "<span class=\"mono\">$img</span>" else img) + "</li>"
        }
        fun section(kind: String, shown: List<String>, more: Boolean = false) =
            if (shown.isEmpty()) "" else """<section class="block" id="icons-$kind">${sectionTitle(lang.t(if (kind == "mono") "section_mono" else "section_color"))}<ul class="previews">""" +
                shown.joinToString("") + "</ul>" + (if (more) showMore(lang, "$base$page?icons=${part.from + ICONS_PAGE}#icons-$kind") else "") + "</section>"
        if (part.cells.isNotEmpty()) {
            val src = { n: Int -> if (n < 0) null else "${esc(base)}files/${l.sha256}/icon/$n" }
            return listOf("mono", "color").joinToString("") { k ->
                val all = part.cells[k].orEmpty()
                section(k, all.drop(part.from).take(ICONS_PAGE).map { cell(src(it.image), k, it.app) }, all.size > part.from + ICONS_PAGE)
            }
        }
        val kept = l.previews.indices.filter { l.kind(it) != "cover" }
        return listOf("mono", "color").joinToString("") { k ->
            section(k, kept.filter { l.kind(it) == k }.map { cell("${esc(base)}files/${esc(l.previews[it])}", k, null) })
        }
    }

    /**
     * What a visitor can do with library [i]: download (the medium filled button, as Google Play's install); like and keep
     * as toggle buttons (signed out: signing in first, then back here).
     */
    private fun actions(lang: Lang, i: Item, v: Viewer?): String {
        val l = i.lib
        val back = "/library/${l.id}"
        val download = """<a class="button download" href="${esc(base)}files/${esc(l.sha256)}.zip">${WebIcons.svg(WebIcons.DOWNLOAD)}${lang.t("download")}</a>"""
        // (Liking and keeping are for signed-in users: offered to visitors as signing in; banned: reading and downloading only.)
        if (v == null) return download +
            """<a class="button tonal" href="${esc(base)}sign-in?next=${esc(back)}">${WebIcons.svg(WebIcons.FAVORITE)}${lang.t("community_like")}</a>""" +
            """<a class="button tonal" href="${esc(base)}sign-in?next=${esc(back)}">${WebIcons.svg(WebIcons.BOOKMARK)}${lang.t("community_favorite")}</a>"""
        if (v.banned) return download
        val liked = l.id in v.liked
        val kept = l.id in v.kept
        val manage = """<a class="button tonal" href="${esc(base)}me">${WebIcons.svg(WebIcons.EDIT)}${lang.t("edit")}</a>"""
        return download +
            (if (l.ownerId == v.userId) manage else form(v, "like/${l.id}", back, mapOf("on" to if (liked) "0" else "1"),
                WebIcons.svg(if (liked) WebIcons.FAVORITE_FILL else WebIcons.FAVORITE) + lang.t(if (liked) "community_unlike" else "community_like"), "button tonal", liked)) +
            form(v, "keep/${l.id}", back, mapOf("on" to if (kept) "0" else "1"),
                WebIcons.svg(if (kept) WebIcons.BOOKMARK_FILL else WebIcons.BOOKMARK) + lang.t(if (kept) "community_unfavorite" else "community_favorite"), "button tonal", kept)
    }

    /** Reporting, folded away until asked for: why ([reasons]) and a note. */
    private fun reportForm(lang: Lang, v: Viewer, action: String, back: String, label: String, reasons: List<String>): String =
        """<details class="disclosure report"><summary class="button text">${WebIcons.svg(WebIcons.ERROR)}$label${WebIcons.svg(WebIcons.EXPAND, cls = "disclosure-arrow")}</summary>
<form class="stack" method="post" action="${esc(base)}web/${esc(action)}"><input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="${esc(back)}">
${select("reason", lang.t("community_report_reason"), reasons.map { it to lang.t(if (it == "avatar") "srv_avatar" else "reason_$it") })}
${textArea("note", lang.t("community_report_note"), 2, 500)}
<div class="row-actions"><button class="button tonal" type="submit">${lang.t("community_report")}</button></div></form></details>"""

    /** An outlined multi-line field ([name]) labelled [label]. */
    private fun textArea(name: String, label: String, rows: Int, max: Int, required: Boolean = false) =
        """<label class="outlined area"><textarea name="$name" rows="$rows" maxlength="$max" placeholder=" "${if (required) " required" else ""}></textarea><span>$label</span></label>"""

    /** An outlined menu field ([name]) choosing one of [options] (value to name). */
    private fun select(name: String, label: String, options: List<Pair<String, String>>) =
        """<label class="outlined select"><select name="$name" required><option value="" disabled selected></option>""" +
            options.joinToString("") { (v, t) -> """<option value="${esc(v)}">$t</option>""" } + """</select><span>$label</span>${WebIcons.svg(WebIcons.EXPAND)}</label>"""

    // ---- ratings and reviews ------------------------------------------------------------------------------------------

    /** The library author's answer to a review; [hidden] / [removed]: said to the author and to admins only. */
    class ReplyView(val text: String, val at: Long, val edited: Long, val hidden: Boolean = false, val removed: Boolean = false)

    /** A report as the admins' pages show it: why, the note, when (never who sent it). */
    class ReportLine(val reason: String, val note: String, val at: Long)

    /**
     * A review as the viewer may see it (the server's rules for its API, [Server.reviewJson]): [who] (the name shown, or
     * "@" and the user name) is null for an anonymous review they may not see through. [mine]: they wrote it; [hidden],
     * [removed]: said to its writer and to admins; [canReply]: they wrote the library and may answer it. [libraryName],
     * [new], [newReply]: in lists across libraries. [user], [reports], [replyReports], [deleted]: for admins.
     */
    class ReviewView(
        val id: String, val library: String, val up: Boolean, val text: String, val at: Long, val edited: Long,
        val who: String?, val login: String?, val avatar: String?, val role: String?, val anonymous: Boolean,
        val mine: Boolean = false, val hidden: Boolean = false, val removed: Boolean = false, val reply: ReplyView? = null,
        val canReply: Boolean = false, val libraryName: String? = null, val new: Boolean = false, val newReply: Boolean = false,
        val user: Long = 0, val reports: List<ReportLine> = emptyList(), val replyReports: List<ReportLine> = emptyList(), val deleted: Long = 0,
    )

    /**
     * A library's ratings and reviews as its pages show them (the API's answer for it): its ratings ([up], [down]), the
     * reviews with words of each kind ([all], [ups], [downs]), those of [filter] from [offset] ([list], [total] in all),
     * the viewer's own ([mine]), whether they may write one and if not why ([why]), whether they wrote the library.
     */
    class Reviews(
        val up: Int, val down: Int, val all: Int, val ups: Int, val downs: Int, val filter: String?, val total: Int, val offset: Int,
        val list: List<ReviewView>, val mine: ReviewView?, val canReview: Boolean, val why: String?, val author: Boolean,
        val maxLength: Int, val maxLines: Int,
    )

    /** The share recommending a library, of how many rated it ("12 ratings, 83% recommend"); or that none did yet. */
    private fun ratingLine(lang: Lang, up: Int, down: Int): String {
        val n = up + down
        return if (n == 0) lang.t("community_no_ratings") else lang.pd("community_rating", n.toLong(), (up * 100L + n / 2) / n, n.toLong())
    }

    /** A library's ratings in a few words ([RatingLevel], as the app says them); null with too few of them. */
    private fun ratingLevel(lang: Lang, up: Int, down: Int): String? = RatingLevel.of(up, down)?.let { lang.t(it.key) }

    /**
     * Under a library's description, the way down to its ratings and reviews: its ratings in a few words (with enough
     * of them), then how many rated it and the share recommending it (as the app's preview of a library says them).
     */
    private fun ratingSummary(lang: Lang, i: Item): String {
        val level = ratingLevel(lang, i.up, i.down)
        val line = ratingLine(lang, i.up, i.down)
        val head = """<span class="rating-head"><span>${level ?: line}</span>${WebIcons.svg(WebIcons.BACK, cls = "forward")}</span>"""
        return """<a class="rating-sum" href="#reviews">$head${if (level == null) "" else "<span class=\"rating-line\">$line</span>"}</a>"""
    }

    /** A title next to a name: the site owner's or an administrator's. */
    private fun roleTag(lang: Lang, role: String?) = when (role) {
        "owner" -> tag(lang.t("role_owner"))
        "admin" -> tag(lang.t("role_admin"))
        else -> ""
    }

    /** When something was written: its date, or when it was written anew. */
    private fun written(lang: Lang, at: Long, edited: Long) = if (edited > 0) lang.t("review_edited").replace("%s", lang.date(edited)) else lang.date(at)

    /** A picture for a review: its writer's, or for an anonymous one nobody's (a person's outline). */
    private fun reviewPic(r: ReviewView) = if (r.who != null) avatar(r.who, "avatar", r.avatar)
        else """<span class="avatar anon" aria-hidden="true">${WebIcons.svg(WebIcons.USER_CIRCLE)}</span>"""

    /**
     * What a review says, one fact a line (as the app's list): the rating; [writer] (lists across libraries); when; the
     * words; its labels (the writer's title, anonymous, hidden or removed, new); the library author's answer under it.
     */
    private fun reviewBody(lang: Lang, r: ReviewView, writer: String? = null, withReply: Boolean = true): String {
        val sb = StringBuilder("""<p class="review-rating">${WebIcons.svg(if (r.up) WebIcons.THUMB_UP_FILL else WebIcons.THUMB_DOWN_FILL)}${lang.t(if (r.up) "review_up" else "review_down")}</p>""")
        if (writer != null) sb.append("""<p class="review-meta">$writer</p>""")
        sb.append("""<p class="review-meta">${written(lang, r.at, r.edited)}</p>""")
        if (r.text.isNotEmpty()) sb.append("""<p class="review-text" dir="auto">${lines(r.text)}</p>""")
        val labels = buildString {
            append(roleTag(lang, r.role))
            // (Anonymous, yet named here: to its writer, and to admins, who see who wrote it.)
            if (r.anonymous && (r.mine || r.who != null)) append(tag(lang.t("review_anonymous_label")))
            if (r.deleted > 0) append(tag(lang.t("srv_review_deleted"), "tertiary"))
            if (r.removed) append(tag(lang.t("review_removed"), "error")) else if (r.hidden) append(tag(lang.t("community_hidden"), "error"))
            if (r.new) append(tag(lang.t("review_new"), "new"))
            if (r.newReply) append(tag(lang.t("review_new_reply"), "new"))
        }
        if (labels.isNotEmpty()) sb.append("""<span class="labels">$labels</span>""")
        r.reply?.takeIf { withReply }?.let { a ->
            sb.append("""<div class="review-reply"><p class="review-reply-label">${lang.t("review_reply_label")}</p><p class="review-meta">${lang.date(if (a.edited > 0) a.edited else a.at)}</p>""" +
                """<p class="review-text" dir="auto">${lines(a.text)}</p>""")
            if (a.removed || a.hidden) sb.append("""<span class="labels">${tag(lang.t(if (a.removed) "review_reply_removed" else "review_reply_hidden"), "error")}</span>""")
            sb.append("</div>")
        }
        return sb.toString()
    }

    /**
     * One review in a list, as the app's: its writer's picture, then their name (in lists across libraries, [across],
     * the library's, the writer on a line under it) and [reviewBody]; what the viewer may do with it in a menu: their own
     * changed or deleted ([own]: on the library's pages), answered by the library's author, reported by others. Dialogs
     * it opens go to [dialogs]; each change comes back to [back].
     */
    private fun reviewItem(lang: Lang, v: Viewer?, r: ReviewView, back: String, dialogs: StringBuilder, author: Boolean, maxLength: Int, maxLines: Int,
                           across: Boolean = false, own: Boolean = !across): String {
        val who = r.who?.let(::bdi) ?: lang.t("review_anonymous")
        val title = if (!across) who else """<a href="${esc(base)}library/${esc(r.library)}">${bdi(r.libraryName ?: r.library)}</a>"""
        val items = StringBuilder()
        if (v != null) {
            if (r.mine && own) {
                if (!r.removed && !v.banned) items.append("""<button class="mi" type="button" data-dialog="review-compose">${WebIcons.svg(WebIcons.EDIT)}<span>${lang.t("edit")}</span></button>""")
                items.append(form(v, "review-delete/${r.library}", back, emptyMap(), WebIcons.svg(WebIcons.DELETE) + "<span>" + lang.t("delete") + "</span>", "mi danger"))
            }
            if (r.canReply && !v.banned) {
                val reply = r.reply
                if (reply == null) items.append("""<button class="mi" type="button" data-dialog="reply-${esc(r.id)}">${WebIcons.svg(WebIcons.CHAT)}<span>${lang.t("review_reply")}</span></button>""")
                else if (!reply.removed) {
                    items.append("""<button class="mi" type="button" data-dialog="reply-${esc(r.id)}">${WebIcons.svg(WebIcons.EDIT)}<span>${lang.t("review_reply_edit")}</span></button>""")
                    items.append(form(v, "review-reply-delete/${r.id}", back, emptyMap(), WebIcons.svg(WebIcons.DELETE) + "<span>" + lang.t("review_reply_delete") + "</span>", "mi danger"))
                }
                if (reply == null || !reply.removed) dialogs.append(replyDialog(lang, v, r, back, maxLength, maxLines))
            }
            if (!v.banned && !r.mine) {
                items.append("""<button class="mi" type="button" data-dialog="report-${esc(r.id)}">${WebIcons.svg(WebIcons.ERROR)}<span>${lang.t("review_report")}</span></button>""")
                dialogs.append(reportDialog(lang, v, r, back, reply = false))
            }
            if (!v.banned && !author && r.reply != null && !r.reply.hidden && !r.reply.removed) {
                items.append("""<button class="mi" type="button" data-dialog="report-reply-${esc(r.id)}">${WebIcons.svg(WebIcons.ERROR)}<span>${lang.t("review_report_reply")}</span></button>""")
                dialogs.append(reportDialog(lang, v, r, back, reply = true))
            }
        }
        val more = lang.t("more_choices")
        val menu = if (items.isEmpty()) "" else
            """<details class="menu-anchor"><summary class="icon-button" aria-label="$more" title="$more">${WebIcons.svg(WebIcons.MORE)}</summary><div class="menu">$items</div></details>"""
        return """<li class="review" id="review-${esc(r.id)}">${reviewPic(r)}<div class="review-main"><p class="review-who">$title</p>""" +
            reviewBody(lang, r, if (across) who else null) + "</div>$menu</li>"
    }

    /** A text field ([name]) with a counter under it ([id]; web.js: as typed; past [maxLines] lines it says so). */
    private fun counted(lang: Lang, id: String, name: String, label: String, value: String, max: Int, maxLines: Int, rows: Int, required: Boolean = false) =
        """<label class="outlined area"><textarea name="$name" rows="$rows" maxlength="$max" placeholder=" " data-count="${esc(id)}" data-lines="$maxLines" """ +
            """data-lines-error="${lang.d("review_too_many_lines", maxLines.toLong())}"${if (required) " required" else ""}>${esc(value)}</textarea><span>$label</span></label>""" +
            """<p class="field-count" id="${esc(id)}" data-format="${lang.t("review_counter")}" data-max="$max">${lang.d("review_counter", value.length.toLong(), max.toLong())}</p>"""

    /** The start of a dialog's form posting to [action], then back to [back]. */
    private fun dialogForm(v: Viewer, id: String, action: String, back: String, title: String) =
        """<dialog class="dialog" id="${esc(id)}" aria-labelledby="${esc(id)}-title"><form method="post" action="${esc(base)}web/${esc(action)}">""" +
            """<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="${esc(back)}"><h2 id="${esc(id)}-title">$title</h2>"""

    private fun dialogEnd(lang: Lang, confirm: String, cls: String = "button") =
        """<div class="dialog-actions"><button class="button tonal" type="button" data-close>${lang.t("srv_cancel")}</button><button class="$cls" type="submit">$confirm</button></div></form></dialog>
"""

    /**
     * Rating library [id] ([name]), as the app's dialog: recommend it or not (a connected pair, nothing chosen at first;
     * the viewer's own review's choice when they change it), a few words if they want (a counter), and whether it is
     * posted anonymously.
     */
    private fun composeDialog(lang: Lang, v: Viewer, id: String, name: String, mine: ReviewView?, back: String, max: Int, maxLines: Int): String {
        fun choice(value: String, on: Boolean, icon: String, label: String) =
            """<label class="seg-btn"><input class="vh" type="radio" name="up" value="$value" required${if (on) " checked" else ""}>${WebIcons.svg(icon)}<span>$label</span></label>"""
        return dialogForm(v, "review-compose", "review/$id", back, lang.tn("review_compose_title", name)) +
            """<fieldset class="choice"><legend>${lang.t("review_choice")}</legend><div class="segmented">""" +
            choice("1", mine?.up == true, WebIcons.THUMB_UP, lang.t("review_up")) + choice("0", mine?.up == false, WebIcons.THUMB_DOWN, lang.t("review_down")) +
            "</div></fieldset>" + counted(lang, "review-compose-count", "text", lang.t("review_text_label"), mine?.text.orEmpty(), max, maxLines, 4) +
            """<label class="check-row switch-row"><span>${lang.t("review_anonymous_switch")}</span>${switch("anonymous", mine?.anonymous == true, "1")}</label>""" +
            dialogEnd(lang, lang.t("review_post"))
    }

    /** The library author's answer to review [r] (written anew: its text in the field). */
    private fun replyDialog(lang: Lang, v: Viewer, r: ReviewView, back: String, max: Int, maxLines: Int): String {
        val to = r.who?.let { lang.tn("review_reply_title", it) } ?: lang.t("review_reply_title").replace("%s", lang.t("review_anonymous"))
        return dialogForm(v, "reply-${r.id}", "review-reply/${r.id}", back, to) +
            counted(lang, "reply-${r.id}-count", "text", lang.t("review_reply"), r.reply?.text.orEmpty(), max, maxLines, 4, required = true) + dialogEnd(lang, lang.t("review_reply_send"))
    }

    /** Reporting review [r], or the library author's answer to it ([reply]): why, and a note. */
    private fun reportDialog(lang: Lang, v: Viewer, r: ReviewView, back: String, reply: Boolean): String =
        dialogForm(v, (if (reply) "report-reply-" else "report-") + r.id, "report-review/${r.id}", back, lang.t(if (reply) "review_report_reply_title" else "review_report_title")) +
            (if (reply) """<input type="hidden" name="part" value="reply">""" else "") + """<div class="stack">""" +
            select("reason", lang.t("community_report_reason"), REVIEW_REASONS.map { it to lang.t("reason_$it") }) + textArea("note", lang.t("community_report_note"), 3, 500) +
            "</div>" + dialogEnd(lang, lang.t("community_report"))

    /**
     * A library's ratings and reviews (as the app's page of them): how many recommend it and how many don't; the viewer's
     * own review, or writing one (or why they can't yet); the reviews with words, newest first. On the library's page the
     * first [SHOWN_REVIEWS] (the rest on the page of them all); on that page ([full]) the filter and the next part.
     */
    private fun reviewsBlock(lang: Lang, v: Viewer?, i: Item, rv: Reviews, back: String, full: Boolean, dialogs: StringBuilder): String {
        val l = i.lib
        val page = "/library/${l.id}/reviews"
        // (Its ratings in a few words over the figures, with enough of them.)
        val sb = StringBuilder(ratingLevel(lang, rv.up, rv.down)?.let { "<p class=\"rating-level\">$it</p>" }.orEmpty())
        sb.append(figures(listOf(Triple(lang.n(rv.up), lang.t("review_figure_up"), null), Triple(lang.n(rv.down), lang.t("review_figure_down"), null))))
        val mine = rv.mine
        fun row(inner: String) = """<ul class="seg own-review"><li>$inner</li></ul>"""
        val own = when {
            mine != null -> """<ul class="reviews">${reviewItem(lang, v, mine, back, dialogs, rv.author, rv.maxLength, rv.maxLines)}</ul>"""
            rv.canReview && v != null -> row("""<button class="li" type="button" data-dialog="review-compose">${WebIcons.svg(WebIcons.CHAT)}<span class="body"><span class="headline">${lang.t("review_write")}</span></span></button>""")
            rv.why == "signed_out" -> row("""<a class="li" href="${esc(base)}sign-in?next=${esc(back)}">${WebIcons.svg(WebIcons.ACCOUNT)}<span class="body"><span class="headline">${lang.t("review_sign_in")}</span></span></a>""")
            rv.why == "not_downloaded" -> row("""<div class="li off">${WebIcons.svg(WebIcons.CHAT)}<span class="body"><span class="headline">${lang.t("review_write")}</span>""" +
                """<span class="supporting">${lang.t("err_not_downloaded")}</span></span></div>""")
            else -> ""
        }
        if (own.isNotEmpty()) sb.append("""<h3 class="sub-title">${lang.t("review_yours")}</h3>$own""")
        if (v != null && !v.banned && (rv.canReview || (mine != null && !mine.removed))) dialogs.append(composeDialog(lang, v, l.id, title(l, lang.locale), mine, back, rv.maxLength, rv.maxLines))
        sb.append("""<h3 class="sub-title">${lang.t("review_list")}</h3>""")
        if (full && rv.all > 0) {
            fun link(f: String?) = base + page.removePrefix("/") + if (f == null) "" else "?filter=$f"
            sb.append("""<div class="toolbar"><div class="segmented" role="group" aria-label="${lang.t("review_list")}">""" +
                listOf(null to "review_filter_all", "up" to "review_filter_up", "down" to "review_filter_down").joinToString("") { (f, label) ->
                    """<a class="seg-btn" href="${esc(link(f))}"${if (f == rv.filter) " aria-current=\"true\"" else ""}>${lang.t(label)}</a>"""
                } + "</div></div>")
        }
        // (The viewer's own review is shown above, not again among the others.)
        val others = rv.list.filter { !it.mine }
        val shown = if (full) others else others.take(SHOWN_REVIEWS)
        if (shown.isEmpty()) sb.append("""<p class="quiet">${lang.t(when (rv.filter) { "up" -> "review_none_up"; "down" -> "review_none_down"; else -> "review_none" })}</p>""")
        else sb.append("<ul class=\"reviews\">" + shown.joinToString("") { reviewItem(lang, v, it, back, dialogs, rv.author, rv.maxLength, rv.maxLines) } + "</ul>")
        if (!full && others.size > shown.size) sb.append("""<div class="more"><a class="button tonal" href="${esc(base)}${esc(page.removePrefix("/"))}">${lang.t("srv_show_more")}</a></div>""")
        if (full && rv.offset + rv.list.size < rv.total) {
            val next = rv.offset + rv.list.size
            sb.append(showMore(lang, base + page.removePrefix("/") + "?" + listOfNotNull(rv.filter?.let { "filter=$it" }, "offset=$next").joinToString("&")))
        }
        // (On their own page its title is the page's: not said again.)
        val head = if (full) "" else sectionTitle(lang.t("review_page"), if (others.size <= SHOWN_REVIEWS) null else base + page.removePrefix("/"))
        return """<section class="block reviews-block" id="reviews">$head$sb</section>"""
    }

    /** All of a library's ratings and reviews, with the filter (the app's page of them). */
    fun libraryReviews(lang: Lang, i: Item, v: Viewer?, rv: Reviews): String {
        val dialogs = StringBuilder()
        val path = "/library/${i.lib.id}/reviews"
        val block = reviewsBlock(lang, v, i, rv, path, full = true, dialogs)
        return """<main class="page narrow">
${back(lang, "/library/${i.lib.id}", bdi(title(i.lib, lang.locale)))}
<div class="page-head"><h1 class="display">${lang.t("review_page")}</h1></div>
$block
</main>
$dialogs${script()}"""
    }

    /**
     * The reviews of the viewer's libraries ([received]: the library's name over each, its writer under it; answering and
     * reporting them in their menus), or the reviews they wrote (each leading to its library's page, where it can be
     * changed). [fresh]: how many are new since they last looked: marked read once the page is shown (web.js).
     */
    fun myReviews(lang: Lang, v: Viewer, received: Boolean, list: List<ReviewView>, total: Int, offset: Int, fresh: Int): String {
        val dialogs = StringBuilder()
        val path = if (received) "/me/reviews" else "/me/written"
        val body = if (list.isEmpty()) empty(lang, lang.t(if (received) "review_none" else "review_none_written"), null, WebIcons.CHAT)
            else "<ul class=\"reviews\">" + list.joinToString("") { reviewItem(lang, v, it, path, dialogs, received, Server.REVIEW_MAX, Server.REVIEW_LINES, across = true) } + "</ul>" +
                if (offset + list.size < total) showMore(lang, base + path.removePrefix("/") + "?offset=${offset + list.size}") else ""
        val seen = if (fresh <= 0) "" else
            """<form class="seen" method="post" action="${esc(base)}web/${if (received) "reviews-seen" else "replies-seen"}" data-seen hidden>""" +
                """<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="${esc(path)}"></form>"""
        return """<main class="page narrow">
${back(lang, "/account", lang.t("community_account"))}
<div class="page-head"><h1 class="display">${lang.t(if (received) "me_reviews_received" else "me_reviews_written")}</h1></div>
$body
</main>
$seen$dialogs${script()}"""
    }

    // ---- wishes and feedback, for the author of a library -------------------------------------------------------------

    /** The viewer's libraries with what was asked of them ([wishes], else feedback): each leads to its own page ([requests]). [libraries]: as the app's answer. */
    fun requestLibraries(lang: Lang, v: Viewer, wishes: Boolean, libraries: List<Map<String, Any?>>): String {
        val path = if (wishes) "me/wishes" else "me/feedback"
        val rows = libraries.joinToString("") { m ->
            // (What waits for the author first, else how many there are.)
            val fact = listOfNotNull(m.count("confirm")?.let { lang.p(if (wishes) "wishes_to_confirm" else "feedback_to_confirm", it) },
                m.count("new")?.let { lang.p(if (wishes) "wishes_new" else "feedback_new", it) },
                m.count("open")?.let { lang.p(if (wishes) "wishes_count" else "feedback_count", it) }).firstOrNull()
            """<li><a class="li" href="${esc(base)}$path/${esc(m.str("library"))}">${WebIcons.svg(if (wishes) WebIcons.GRID else WebIcons.CHAT)}<span class="body"><span class="headline">${bdi(m.str("libraryName"))}</span>""" +
                (if (fact == null) "" else """<span class="supporting">$fact</span>""") + "</span></a></li>"
        }
        // (Marked seen once shown, as the reviews.)
        val seen = if (libraries.all { it.int("new") == 0 }) "" else
            """<form class="seen" method="post" action="${esc(base)}web/${if (wishes) "wishes-seen" else "feedback-seen"}" data-seen hidden>""" +
                """<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/$path"></form>"""
        return """<main class="page narrow">
${back(lang, "/account", lang.t("community_account"))}
<div class="page-head"><h1 class="display">${lang.t(if (wishes) "wishes_received" else "feedback_received")}</h1></div>
${if (rows.isEmpty()) empty(lang, lang.t(if (wishes) "wishes_none" else "feedback_none"), null, WebIcons.CHAT) else "<ul class=\"seg\">$rows</ul>"}
</main>
$seen${script()}"""
    }

    /**
     * What was asked of the viewer's library [m] (the app's answer): what a new version may have settled first, to confirm
     * together, then the rest, each answered from its menu. From [offset] on, [REQUESTS] at a time.
     */
    fun requests(lang: Lang, v: Viewer, wishes: Boolean, m: Map<String, Any?>, offset: Int): String {
        val library = m.str("library")
        val path = (if (wishes) "/me/wishes" else "/me/feedback") + "/" + library
        val kind = if (wishes) "wish" else "feedback"
        val all = m.list(if (wishes) "wishes" else "feedback").mapNotNull { it.asObject() }
        val asked = all.filter { it.obj("maybe") != null }.take(REQUESTS)
        val rest = all.filter { it.obj("maybe") == null }
        val shown = rest.drop(offset).take(REQUESTS)
        val dialogs = StringBuilder()
        val confirm = if (asked.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t(if (wishes) "wishes_confirm_header" else "feedback_confirm_header"))}""" +
            """<form class="stack" method="post" action="${esc(base)}web/$kind-confirm/${esc(library)}"><input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="${esc(path)}">""" +
            asked.joinToString("") { r ->
                val id = r.str(if (wishes) "app" else "id")
                val version = r.obj("maybe")!!.str("version")
                val fact = if (wishes) lang.p("wishes_count", r.int("count")) else r.str("name").ifEmpty { null }?.let(::bdi) ?: version.ifEmpty { null }?.let { lang.tn("version_value", it) }.orEmpty()
                """<label class="check-row"><input type="hidden" name="ask-${esc(id)}" value="1"><input class="checkbox" type="checkbox" name="on-${esc(id)}" value="1"${if (r.obj("maybe")!!.bool("exact", true)) " checked" else ""}>${requestIcon(r)}""" +
                    """<span><span dir="auto">${lines(r.str(if (wishes) "name" else "text"))}</span><br><span class="review-meta">$fact</span></span></label>"""
            } + """<div class="row-actions"><button class="button" type="submit">${lang.t("wishes_confirm")}</button></div></form></section>"""
        val rows = shown.joinToString("") { requestItem(lang, v, wishes, library, it, path, dialogs) }
        return """<main class="page narrow">
${back(lang, if (wishes) "/me/wishes" else "/me/feedback", lang.t(if (wishes) "wishes_received" else "feedback_received"))}
<div class="page-head"><h1 class="display">${bdi(m.str("libraryName"))}</h1></div>
$confirm
${if (all.isEmpty()) empty(lang, lang.t(if (wishes) "wishes_none" else "feedback_none"), null, WebIcons.CHAT) else if (rows.isEmpty()) "" else "<ul class=\"reviews\">$rows</ul>"}
${if (offset + shown.size < rest.size) showMore(lang, base + path.removePrefix("/") + "?offset=${offset + shown.size}") else ""}
</main>
$dialogs${script()}"""
    }

    /** One wish (an app, for everyone who wished for it) or one feedback, with the answers its author can give in its menu. */
    private fun requestItem(lang: Lang, v: Viewer, wishes: Boolean, library: String, r: Map<String, Any?>, back: String, dialogs: StringBuilder): String {
        val id = r.str(if (wishes) "app" else "id")
        val action = (if (wishes) "wish" else "feedback") + "-answer/" + library
        val status = r.str("status")
        fun answer(name: String, icon: String, label: String, cls: String = "mi") =
            form(v, action, back, mapOf("row" to id, "do" to name), WebIcons.svg(icon) + "<span>" + lang.t(label) + "</span>", cls)
        val items = StringBuilder()
        if (wishes && status !in setOf("planned", "granted")) items.append(answer("plan", WebIcons.EDIT, "wish_mark_planned"))
        if (status !in setOf("granted", "fixed")) items.append(answer(if (wishes) "grant" else "fix", WebIcons.CHECK, if (wishes) "wish_mark_granted" else "feedback_mark_fixed"))
        if (status in setOf("waiting", "planned", "open")) {
            val title = lang.t(if (wishes) "wish_mark_declined" else "feedback_mark_declined")
            items.append("""<button class="mi" type="button" data-dialog="decline-${esc(id)}">${WebIcons.svg(WebIcons.CLOSE)}<span>$title</span></button>""")
            dialogs.append(dialogForm(v, "decline-$id", action, back, title) + """<input type="hidden" name="row" value="${esc(id)}"><input type="hidden" name="do" value="decline">""" +
                counted(lang, "decline-$id-count", "reason", lang.t("answer_reason"), "", WishState.REASON_MAX, 1, 2) + dialogEnd(lang, lang.t("wishes_confirm")))
        }
        if (status !in setOf("waiting", "open")) items.append(answer("reopen", WebIcons.CHAT, if (wishes) "wish_reopen" else "feedback_reopen"))
        items.append(answer("delete", WebIcons.DELETE, "delete", "mi danger"))
        val said = lang.t(when (status) {
            "planned" -> "wish_planned"
            "granted" -> "wish_granted"
            "declined" -> if (wishes) "wish_not_planned" else "feedback_declined"
            "fixed" -> "feedback_fixed"
            "open" -> "feedback_open"
            else -> "wish_waiting"
        })
        // (As in the app: which app under it, how many wish for it or when it was written at the end, the author's reason last.)
        val about = if (wishes) r.str("package").ifEmpty { null }?.let { """<span class="mono-text">${esc(it)}</span>""" } else r.str("name").ifEmpty { null }?.let(::bdi)
        val end = if (wishes) lang.p("wishes_count", r.int("count")) else lang.date(r.long("day") * 86_400_000)
        val reason = r.str("reason").ifEmpty { null }?.let { """<p class="review-meta">${lang.tn("author_reason", it)}</p>""" }.orEmpty()
        val more = lang.t("more_choices")
        return """<li class="review" id="request-${esc(id)}">${requestIcon(r)}<div class="review-main"><p class="${if (wishes) "review-who" else "review-text"}" dir="auto">${lines(r.str(if (wishes) "name" else "text"))}</p>""" +
            (if (about == null) "" else """<p class="review-meta">$about</p>""") + """<span class="labels">${tag(said, if (status in setOf("granted", "fixed")) "new" else "tertiary")}</span>$reason</div>""" +
            """<div class="review-end"><span class="review-meta">$end</span><details class="menu-anchor"><summary class="icon-button" aria-label="$more" title="$more">${WebIcons.svg(WebIcons.MORE)}</summary><div class="menu">$items</div></details></div></li>"""
    }

    /** What a wish or feedback [r] is about: the library's icon for the app (a Monet one first), else the app's first letter; of the library as a whole, a bubble. */
    private fun requestIcon(r: Map<String, Any?>): String {
        val icon = r.list("icons").mapNotNull { it.asObject() }.let { all -> all.firstOrNull { it.str("kind") == "mono" } ?: all.firstOrNull() }
        val name = r.str("name").ifEmpty { r.str("package") }
        if (icon == null) return if (name.isNotEmpty()) avatar(name) else """<span class="avatar" aria-hidden="true">${WebIcons.svg(WebIcons.CHAT)}</span>"""
        val img = """<img src="${esc(icon.str("url"))}" alt="" loading="lazy" decoding="async">"""
        return """<span class="request-icon" aria-hidden="true">${if (icon.str("kind") == "mono") "<span class=\"mono\">$img</span>" else img}</span>"""
    }

    private fun Map<String, Any?>.count(key: String): Int? = int(key).takeIf { it > 0 }

    // ---- an author's page ---------------------------------------------------------------------------------------------

    /** An uploader's page: the name they chose, their figures, following them, about them, their libraries, contacts, support. */
    fun user(lang: Lang, items: List<Item>, viewer: Viewer? = null, author: Author): String {
        val first = items.first()
        val login = first.lib.owner
        val title = esc(who(first))
        val figures = stats(listOf(lang.n(author.libraries) to lang.t("libraries"), lang.n(author.likes) to lang.t("srv_stat_likes"),
            lang.n(author.downloads) to lang.t("srv_downloads"), lang.n(author.followers) to lang.t("srv_stat_followers")))
        // (Following: a GitHub account other than one's own; visitors are offered it as signing in.)
        val follow = if (viewer == null && author.userId > 0) """<a class="button" href="${esc(base)}sign-in?next=/user/${esc(login)}">${WebIcons.svg(WebIcons.PERSON_ADD)}${lang.t("community_follow")}</a>"""
        else if (viewer == null || viewer.banned || viewer.userId == author.userId || author.userId <= 0) "" else {
            val on = author.userId in viewer.following
            form(viewer, "follow/$login", "/user/$login", mapOf("on" to if (on) "0" else "1"),
                WebIcons.svg(if (on) WebIcons.CHECK else WebIcons.PERSON_ADD) + lang.t(if (on) "community_unfollow" else "community_follow"),
                "button tonal", on)
        }
        val contacts = author.contacts.joinToString("") { c -> contactItem(lang, c) }
        // (A local account, added by the operator, has no GitHub user to link to.)
        val rows = (if (first.lib.ownerId <= 0) "" else
            """<li><a class="li" href="https://github.com/${esc(login)}" rel="noopener noreferrer nofollow">${WebIcons.svg(WebIcons.LINK)}<span class="body"><span class="headline">GitHub</span><span class="supporting"><bdi>@${esc(login)}</bdi></span></span></a></li>""") + contacts
        val sorted = items.sortedByDescending { it.lib.updated }
        // (Admins: their picture removed and locked can be allowed again here, as nothing lists it once decided.)
        val unlock = if (viewer?.admin == true && author.avatarLocked)
            form(viewer, "admin-avatar-allow/${author.userId}", "/user/$login", emptyMap(), lang.t("srv_admin_allow_avatar"), "button text") else ""
        // (Their profile's text while there is some to report; their picture while one is shown.)
        val reasons = (if (author.reportable) listOf("inappropriate", "other") else emptyList()) + (if (author.avatar != null) listOf("avatar") else emptyList())
        val report = if (viewer != null && !viewer.banned && viewer.userId != first.lib.ownerId && reasons.isNotEmpty())
            reportForm(lang, viewer, "report-name/$login", "/user/$login", lang.t("community_report_profile"), reasons) else ""
        return """<main class="page detail">
${back(lang, "/authors", lang.t("community_authors"))}
<header class="article-head person"><div class="article-text">
${if (first.ownerName.isEmpty() && author.role == null) "" else "<p class=\"eyebrow\">" + (if (first.ownerName.isEmpty()) "" else "<span><bdi>@${esc(login)}</bdi></span>") + roleTag(lang, author.role) + "</p>"}
<h1 class="display"><bdi>$title</bdi></h1>
${if (author.bio.isNotEmpty()) "<p class=\"lead\" dir=\"auto\">${lines(author.bio)}</p>" else ""}
<div class="hero-actions">$follow${share(lang, "/user/$login")}$unlock${if (viewer?.admin == true && author.userId > 0) manage(lang, "admin/user/${author.userId}") else ""}</div>
</div><div class="article-art">${avatar(author.shown, "avatar huge", author.avatar)}</div></header>
$figures
<section class="block">${sectionTitle(lang.t("libraries"))}
${cards(lang, sorted, showOwner = false)}</section>
${if (rows.isNotEmpty()) "<section class=\"block\">${sectionTitle(lang.t("community_contacts"))}<ul class=\"seg\">$rows</ul></section>" else ""}
${support(lang, first.support)}
$report
</main>${script()}"""
    }

    /** What a contact is called: the user's own name for it, else its kind (a page without a name: its host). */
    private fun contactTitle(lang: Lang, c: Contact): String = when {
        c.label.isNotEmpty() -> esc(c.label)
        else -> when (c.kind) {
            "telegram" -> "Telegram"
            "x" -> "X"
            "qq" -> "QQ"
            "wechat" -> lang.t("contact_kind_wechat")
            "coolapk" -> lang.t("contact_kind_coolapk")
            "email" -> lang.t("community_contact_email")
            "link" -> esc(host(c.value))
            else -> lang.t("community_contact_link")
        }
    }

    /**
     * A contact on an author's page: a user name ("@name") opens its page, an address the mail app; an ID or a line of
     * text can be selected and copied. One that doesn't read as a contact (an old record) is left out.
     */
    private fun contactItem(lang: Lang, c: Contact): String {
        val e = c.entry ?: return ""
        val icon = WebIcons.svg(when { e.kind == Contacts.Kind.EMAIL -> WebIcons.MAIL; e.link != null -> WebIcons.CHAIN; else -> WebIcons.ADDRESS }, mirrored = e.link == null)
        // (A page without a name whose address is only its host is named by that host: one line, not the host twice.)
        val bare = c.label.isEmpty() && c.kind == "link" && e.shown.removePrefix("www.") == host(c.value)
        val body = """<span class="body"><span class="headline">${contactTitle(lang, c)}</span>""" +
            (if (bare) "" else if (e.link != null) """<span class="supporting"><bdi>${esc(e.shown)}</bdi></span>""" else "<code>${esc(e.shown)}</code>") + "</span>"
        val link = e.link
        return if (link != null) """<li><a class="li" href="${esc(link)}" rel="noopener noreferrer nofollow ugc">$icon$body</a></li>"""
        else """<li><div class="li">$icon$body</div></li>"""
    }

    /** How to support an uploader: pages open, addresses can be selected and copied, codes are shown to scan. */
    private fun support(lang: Lang, entries: List<SupportEntry>): String = if (entries.isEmpty()) "" else
        "<section class=\"block\">${sectionTitle(lang.t("community_tip"))}<ul class=\"seg\">${supportRows(lang, entries)}</ul></section>"

    /**
     * Supporting HomeTint's development (the footer's link): the author's ways in the rows an uploader's support uses.
     * Alipay only in Chinese, where it is used (as in the Chinese READMEs, the app's About page and shiomi.moe's
     * donation page); the EVM address everywhere.
     */
    fun donate(lang: Lang): String {
        val entries = buildList {
            if (lang.tag.startsWith("zh")) add(SupportEntry("qr", "Alipay", AUTHOR_ALIPAY))
            add(SupportEntry("address", "Ethereum / EVM", AUTHOR_EVM))
        }
        return """<main class="page narrow">
${back(lang, "/")}
<h1 class="display">${lang.t("about_support")}</h1>
<ul class="seg">${supportRows(lang, entries)}</ul>
</main>"""
    }

    /**
     * A support entry's name as typed, except a payment code named Alipay or WeChat Pay in any of their usual forms:
     * that service's name in the page's language, as the app shows it (SupportEditor.supportName). Plain text.
     */
    private fun supportName(lang: Lang, e: SupportEntry): String {
        if (e.kind == "page" || e.kind == "address") return e.label
        return when (e.label.lowercase(Locale.ROOT).filterNot { it.isWhitespace() }) {
            in ALIPAY_NAMES -> messages.text(lang.tag, "pay_alipay")
            in WECHAT_PAY_NAMES -> messages.text(lang.tag, "pay_wechat")
            else -> e.label
        }
    }

    private fun supportRows(lang: Lang, entries: List<SupportEntry>): String = entries.map { it to supportName(lang, it) }.joinToString("") { (e, name) ->
        when (e.kind) {
            "page" -> """<li><a class="li" href="${esc(e.value)}" rel="noopener noreferrer nofollow ugc">${WebIcons.svg(WebIcons.SUPPORT)}<span class="body"><span class="headline">${esc(e.label)}</span><span class="supporting">${esc(host(e.value))}</span></span></a></li>"""
            "address" -> """<li><div class="li">${WebIcons.svg(WebIcons.ADDRESS, mirrored = true)}<span class="body"><span class="headline">${esc(e.label)}</span><code>${esc(e.value)}</code></span></div></li>"""
            // (Scanned by payment apps: kept dark on light whatever the page's theme; not shown when no code holds it.)
            "qr" -> QrSvg.svg(e.value, name)?.let { qr ->
                """<li><div class="li code">${WebIcons.svg(WebIcons.CODE)}<span class="body"><span class="headline">${esc(name)}</span><span class="qr-plate">$qr</span></span></div></li>"""
            }.orEmpty()
            else -> """<li><div class="li code">${WebIcons.svg(WebIcons.CODE)}<span class="body"><span class="headline">${esc(name)}</span><img src="${esc(base)}files/code-${esc(e.value)}.png" alt="${esc(name)}" width="240" height="240" loading="lazy" decoding="async"></span></div></li>"""
        }
    }

    // ---- moderation notices and the admins' page ----------------------------------------------------------------------

    /** What a decision is about, as its title. */
    private fun decisionTitle(lang: Lang, d: Decision) = when (d.kind) {
        "account" -> lang.t("mod_account_banned")
        "name" -> lang.t("mod_name_removed").replace("%s", bdi(d.name))
        "review" -> lang.t("mod_review_removed").replace("%s", bdi(d.name))
        "reply" -> lang.t("mod_reply_removed").replace("%s", bdi(d.name))
        else -> lang.t("mod_library_banned").replace("%s", bdi(d.name))
    }

    /** What a decision says to its user: what and why, the admin's note, the appeal (or the way to make it) and its answer. */
    private fun notice(lang: Lang, v: Viewer, n: Notice, head: Boolean = true): String {
        val d = n.d
        val title = decisionTitle(lang, d)
        val status = when (d.status) {
            "pending" -> lang.t("mod_appeal_pending")
            "upheld" -> lang.t("mod_appeal_upheld")
            "overturned" -> lang.t("mod_appeal_overturned")
            else -> if (n.canAppeal) lang.t("mod_appeal_until").replace("%s", lang.date(n.until)) else lang.t("mod_appeal_closed")
        }
        val sb = StringBuilder("""<section class="notice${if (d.standing) "" else " reversed"}${if (head) "" else " gate-detail"}">""")
        // (What happened and against what; which part of the policy is not said, nor how it was found. Without its head:
        // the banned account's page already says it in its own head.)
        if (head) sb.append("""<div class="notice-head">${WebIcons.svg(if (d.standing) WebIcons.ERROR else WebIcons.INFO)}<h2 class="notice-title">$title</h2></div>""" +
            """<p>${lang.t("mod_policy_violation")}</p><p class="meta">${lang.date(d.at)}</p>""")
        if (d.note.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_note")}</p><p dir="auto">${lines(d.note)}</p>""")
        if (d.appeal.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_your_appeal")}</p><p dir="auto">${lines(d.appeal)}</p>""")
        if (d.answeredAt > 0 && d.answer.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_answer")}</p><p dir="auto">${lines(d.answer)}</p>""")
        sb.append("""<p class="status">$status</p>""")
        if (n.warned && d.kind == "library" && d.standing) sb.append("""<p class="hint">${lang.t("mod_warning")}</p>""")
        if (n.canAppeal) sb.append("""<form class="stack" method="post" action="${esc(base)}web/appeal/${esc(d.id)}"><input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/me">""" +
            """<p class="hint">${lang.t("mod_appeal_hint")}</p>""" + textArea("text", lang.t("mod_appeal"), 4, 2000, required = true) +
            """<div class="row-actions"><button class="button tonal" type="submit">${lang.t("mod_appeal")}</button></div></form>""")
        sb.append("""<div class="row-actions"><a class="button text" href="${esc(base)}rules">${lang.t("community_rules")}</a></div></section>""")
        return sb.toString()
    }

    /** Someone on the admins' pages: "@" and their user name, a link to their file when they have a user number. */
    private fun person(userId: Long, login: String) = if (userId > 0) """<a href="${esc(base)}admin/user/$userId"><bdi>@${esc(login)}</bdi></a>"""
        else "<bdi>@${esc(login)}</bdi>"

    /**
     * Moderation, for admins: hidden libraries not decided yet (their reports; take down or put back), appeals (uphold
     * or reverse, with an answer), accounts with repeated take-downs (ban). [rules] / [accountRules]: what may be named.
     */
    fun admin(lang: Lang, v: Viewer, q: Server.Queue, rules: Collection<String>, accountRules: Collection<String>, nameRules: Collection<String>,
              reviews: List<ReviewView> = emptyList()): String {
        val review = q.review
        val appeals = q.appeals
        val accounts = q.accounts
        val names = q.names
        fun choose(options: Collection<String>) = select("rule", lang.t("srv_admin_choose"), options.map { it to lang.t("reason_$it") })
        fun field(name: String, label: String) = textArea(name, label, 2, 1000)
        fun post(action: String, inner: String, buttons: String) =
            """<form class="stack" method="post" action="${esc(base)}web/$action"><input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/admin">$inner<div class="row-actions">$buttons</div></form>"""
        val sb = StringBuilder("""<main class="page admin">
${adminNav(lang, "")}
<div class="page-head"><h1 class="display">${lang.t("srv_admin_queue")}</h1></div>""")
        if (review.isEmpty() && appeals.isEmpty() && accounts.isEmpty() && names.isEmpty() && q.avatars.isEmpty() && q.reported.isEmpty() && q.done.isEmpty() && reviews.isEmpty() && q.wishes.isEmpty() && q.feedback.isEmpty()) sb.append("""<p class="empty">${lang.t("srv_admin_empty")}</p>""")
        // A library to decide on: what it is, who sent it and what speaks against them, its reports; take down or leave.
        fun case(k: Server.Case, hidden: Boolean) {
            val l = k.lib
            sb.append("""<section class="notice plain"><div class="case">${cover(l, "cover")}<div><h3 class="notice-title"><a href="${esc(base)}admin/library/${esc(l.id)}">${bdi(l.name)}</a></h3>""")
            sb.append("""<p class="meta">${person(l.ownerId, l.owner)} · ${esc(l.license)} · ${lang.date(l.updated)}</p></div><a class="button text" href="${esc(base)}files/${esc(l.sha256)}.zip">${WebIcons.svg(WebIcons.DOWNLOAD)}${lang.t("download")}</a></div>""")
            if (l.description.isNotEmpty()) sb.append("<p dir=\"auto\">${lines(l.description)}</p>")
            if (k.risk.reasons.isNotEmpty()) sb.append("<ul class=\"reports\">" + k.risk.reasons.joinToString("") { (key, n) -> "<li>${lang.t(key).replace("%s", n.toString())}</li>" } + "</ul>")
            if (k.reports.isNotEmpty()) sb.append("<ul class=\"reports\">" + k.reports.joinToString("") { r ->
                "<li>${lang.t("reason_" + r.reason)}${if (r.note.isNotEmpty()) " · " + lines(r.note) else ""}</li>" } + "</ul>")
            sb.append(post("admin-ban/${l.id}", choose(rules) + field("note", lang.t("srv_admin_note")),
                """<button class="button" type="submit">${lang.t("srv_admin_ban")}</button>"""))
            if (hidden) sb.append(post("admin-show/${l.id}", "", """<button class="button text" type="submit">${lang.t("srv_admin_restore")}</button>"""))
            sb.append("</section>")
        }
        if (review.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_review")))
            review.forEach { case(it, hidden = true) }
        }
        if (appeals.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_appeals")))
            for (d in appeals) {
                val title = decisionTitle(lang, d)
                sb.append("""<section class="notice plain"><h3 class="notice-title">$title</h3><p class="meta">${person(d.userId, d.login)} · ${lang.t("mod_rule").replace("%s", lang.t("reason_" + d.rule))} · ${lang.date(d.at)}</p>""")
                if (d.note.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_note")}</p><p dir="auto">${lines(d.note)}</p>""")
                sb.append("""<p class="label">${lang.t("mod_appeal")}</p><p dir="auto">${lines(d.appeal)}</p>""")
                sb.append(post("admin-decide/${d.id}", field("answer", lang.t("mod_answer")),
                    """<button class="button tonal" type="submit" name="action" value="uphold">${lang.t("srv_admin_uphold")}</button>""" +
                        """<button class="button text" type="submit" name="action" value="overturn">${lang.t("srv_admin_overturn")}</button>"""))
                sb.append("</section>")
            }
        }
        if (accounts.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_accounts")))
            for ((uid, login, risk) in accounts) {
                sb.append("""<section class="notice plain"><h3 class="notice-title">${person(uid, login)}</h3>""")
                sb.append("<ul class=\"reports\">" + risk.reasons.joinToString("") { (key, n) -> "<li>${lang.t(key).replace("%s", n.toString())}</li>" } + "</ul>")
                sb.append(post("admin-ban-user/$uid", choose(accountRules) + field("note", lang.t("srv_admin_note")),
                    """<button class="button" type="submit">${lang.t("srv_admin_ban_account")}</button>"""))
                sb.append("</section>")
            }
        }
        if (q.reported.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_reported")))
            q.reported.forEach { case(it, hidden = false) }
        }
        // Reviews hidden or reported, and the library authors' answers to them: the review as its library's page shows
        // it (named, an anonymous one too), its reports; remove it or put it back; the same for the answer under it.
        if (reviews.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_reviews")))
            // (One fact a line: the reason, then what the reporter wrote.)
            fun reports(list: List<ReportLine>) = if (list.isEmpty()) "" else "<ul class=\"reports\">" + list.joinToString("") { r ->
                "<li>${lang.t("reason_" + r.reason)}${if (r.note.isNotEmpty()) "<br><span dir=\"auto\">" + lines(r.note) + "</span>" else ""}</li>" } + "</ul>"
            for (r in reviews) {
                sb.append("""<section class="notice plain review-case"><div class="case">${reviewPic(r)}<div><h3 class="notice-title"><a href="${esc(base)}admin/library/${esc(r.library)}">${bdi(r.libraryName ?: r.library)}</a></h3>""")
                sb.append("""<p class="meta">${person(r.user, r.login.orEmpty())}</p></div></div>""")
                sb.append(reviewBody(lang, r, withReply = false)).append(reports(r.reports))
                if (!r.removed) sb.append(post("admin-review-remove/${r.id}", choose(REVIEW_REASONS) + field("note", lang.t("srv_admin_note")),
                    """<button class="button" type="submit">${lang.t("srv_admin_remove_review")}</button>"""))
                if (r.hidden && !r.removed && r.deleted == 0L) sb.append(post("admin-review-show/${r.id}", "", """<button class="button text" type="submit">${lang.t("srv_admin_restore")}</button>"""))
                r.reply?.let { a ->
                    sb.append("""<div class="review-reply"><p class="review-reply-label">${lang.t("review_reply_label")}</p><p class="review-meta">${lang.date(if (a.edited > 0) a.edited else a.at)}</p>""" +
                        """<p class="review-text" dir="auto">${lines(a.text)}</p>""")
                    if (a.removed || a.hidden) sb.append("""<span class="labels">${tag(lang.t(if (a.removed) "review_reply_removed" else "review_reply_hidden"), "error")}</span>""")
                    sb.append(reports(r.replyReports))
                    if (!a.removed) sb.append(post("admin-review-remove-reply/${r.id}", choose(REVIEW_REASONS) + field("note", lang.t("srv_admin_note")),
                        """<button class="button" type="submit">${lang.t("srv_admin_remove_reply")}</button>"""))
                    if (a.hidden && !a.removed) sb.append(post("admin-review-show-reply/${r.id}", "", """<button class="button text" type="submit">${lang.t("srv_admin_restore")}</button>"""))
                    sb.append("</div>")
                }
                sb.append("</section>")
            }
        }
        // Wishes a library's author reported (gone from their list already): the text, who wished it and to which library.
        if (q.wishes.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_wishes")))
            for (w in q.wishes) {
                sb.append("""<section class="notice plain"><h3 class="notice-title" dir="auto">${lines(w.wish.name)}</h3>""")
                sb.append("""<p class="meta">${if (w.userId > 0) person(w.userId, w.login) + "<br>" else ""}<a href="${esc(base)}admin/library/${esc(w.wish.library)}">${bdi(w.libraryName)}</a><br>${lang.date(w.wish.at)}</p>""")
                sb.append("<ul class=\"reports\">" + w.reports.joinToString("") { r ->
                    "<li>${lang.t("reason_" + r.reason)}${if (r.note.isNotEmpty()) "<br><span dir=\"auto\">" + lines(r.note) + "</span>" else ""}</li>" } + "</ul>")
                sb.append(post("admin-wish-done/${w.wish.id}", "", """<button class="button tonal" type="submit">${lang.t("srv_admin_wish_done")}</button>"""))
                sb.append("</section>")
            }
        }
        // Feedback a library's author reported (gone from their list already).
        if (q.feedback.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_feedback")))
            for (f in q.feedback) {
                val app = if (f.feedback.app.isEmpty()) "" else bdi(f.feedback.name) + "<br>"
                sb.append("""<section class="notice plain"><p dir="auto">${lines(f.feedback.text)}</p>""")
                sb.append("""<p class="meta">$app${if (f.userId > 0) person(f.userId, f.login) + "<br>" else ""}<a href="${esc(base)}admin/library/${esc(f.feedback.library)}">${bdi(f.libraryName)}</a><br>${lang.date(f.feedback.at)}</p>""")
                sb.append("<ul class=\"reports\">" + f.reports.joinToString("") { r ->
                    "<li>${lang.t("reason_" + r.reason)}${if (r.note.isNotEmpty()) "<br><span dir=\"auto\">" + lines(r.note) + "</span>" else ""}</li>" } + "</ul>")
                sb.append(post("admin-feedback-done/${f.feedback.id}", "", """<button class="button tonal" type="submit">${lang.t("srv_admin_wish_done")}</button>"""))
                sb.append("</section>")
            }
        }
        // What was decided in the last month: to look up, and to reverse when it was wrong.
        if (q.done.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_done")))
            for (d in q.done) {
                val status = when (d.status) {
                    "upheld" -> lang.t("mod_appeal_upheld")
                    "overturned" -> lang.t("mod_appeal_overturned")
                    else -> ""
                }
                sb.append("""<section class="notice plain"><h3 class="notice-title">${decisionTitle(lang, d)}</h3><p class="meta">${person(d.userId, d.login)} · ${lang.t("mod_rule").replace("%s", lang.t("reason_" + d.rule))} · ${lang.date(d.at)}${if (status.isEmpty()) "" else " · $status"}</p>""")
                if (d.note.isNotEmpty()) sb.append("<p dir=\"auto\">${lines(d.note)}</p>")
                if (d.standing) sb.append(post("admin-decide/${d.id}", """<input type="hidden" name="action" value="overturn">""",
                    """<button class="button text" type="submit">${lang.t("srv_admin_overturn")}</button>"""))
                sb.append("</section>")
            }
        }
        if (names.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_names")))
            for (n in names) {
                val uid = n.userId
                val rs = n.reports
                sb.append("""<section class="notice plain"><h3 class="notice-title">${person(uid, n.login)}</h3><p dir="auto">${lines(n.text)}</p>""")
                sb.append("<ul class=\"reports\">" + rs.joinToString("") { r ->
                    // (Reported before they wrote what is above: the text it was about.)
                    "<li>${lang.t("reason_" + r.reason)}${if (r.note.isNotEmpty()) " · " + lines(r.note) else ""}" +
                        n.before(r)?.let { """<br><q dir="auto">${lines(it)}</q>""" }.orEmpty() + "</li>" } + "</ul>")
                sb.append(post("admin-name-remove/$uid", choose(nameRules) + field("note", lang.t("srv_admin_note")),
                    """<button class="button" type="submit">${lang.t("srv_admin_remove_name")}</button>"""))
                sb.append(post("admin-name-show/$uid", "", """<button class="button text" type="submit">${lang.t("srv_admin_restore")}</button>"""))
                sb.append("</section>")
            }
        }
        // Reported pictures: the picture, whose, its state and reports; remove it (and lock their pictures), put it back, unlock.
        if (q.avatars.isNotEmpty()) {
            sb.append(sectionTitle(lang.t("srv_admin_avatars")))
            for (a in q.avatars) {
                val tags = buildList {
                    if (!a.current) add(lang.t("srv_admin_avatar_replaced"))
                    if (a.hidden) add(lang.t("community_hidden"))
                    if (a.locked) add(lang.t("srv_admin_avatar_locked"))
                }.joinToString("") { """<span class="tag">$it</span>""" }
                sb.append("""<section class="notice plain"><div class="case"><span class="avatar large pic" aria-hidden="true"><img src="${esc(a.url)}" alt="" loading="lazy" decoding="async"></span>""")
                sb.append("""<div><h3 class="notice-title">${person(a.userId, a.login)}</h3>${if (tags.isEmpty()) "" else "<span class=\"labels\">$tags</span>"}</div></div>""")
                sb.append("<ul class=\"reports\">" + a.reports.joinToString("") { r ->
                    "<li>${lang.t("srv_avatar")}${if (r.note.isNotEmpty()) " · " + lines(r.note) else ""}</li>" } + "</ul>")
                val buttons = StringBuilder()
                if (!a.locked) buttons.append(post("admin-avatar-remove/${a.userId}", "", """<button class="button" type="submit">${lang.t("srv_admin_remove_avatar")}</button>"""))
                if (a.hidden) buttons.append(post("admin-avatar-show/${a.userId}", "", """<button class="button text" type="submit">${lang.t("srv_admin_restore")}</button>"""))
                if (a.locked) buttons.append(post("admin-avatar-allow/${a.userId}", "", """<button class="button text" type="submit">${lang.t("srv_admin_allow_avatar")}</button>"""))
                sb.append(buttons).append("</section>")
            }
        }
        sb.append("</main>")
        return sb.toString()
    }

    // ---- the admins' pages: the overview, finding people and libraries, a person's file, a library's file, the log ------

    /** One series of an admins' chart: its name (text for the page) and a count for each day. */
    class Series(val name: String, val values: List<Long>)

    /** A line of the admins' log, with the admins' page of what it acted on ([href], under [base]; null: none known). */
    class AuditRow(val at: Long, val admin: Long, val adminLogin: String, val action: String, val target: String, val href: String?)

    /** A row of an admins' list: its page, a picture, a title, a line under it, labels, and its figures. */
    private class Line(val href: String, val pic: String, val title: String, val sub: String, val tags: String, val nums: List<String>)

    /** The admins' search, in the app bar of their pages: people and libraries, hidden, private and taken down ones too. */
    fun adminSearch(lang: Lang, q: String) = SearchBox(base + "admin/search", q.trim().take(100), lang.t("srv_admin_search"), clearLabel = lang.t("clear"))

    /** The admins' own destinations, as pills above their pages: what waits, the overview, the log ([current]: the one shown; null: none). */
    private fun adminNav(lang: Lang, current: String?) =
        """<nav class="admin-nav" aria-label="${lang.t("srv_admin")}">""" + listOf("" to "srv_admin_queue", "overview" to "srv_admin_overview", "audit" to "srv_admin_audit", "admins" to "me_admins")
            .joinToString("") { (path, key) ->
                """<a class="pill" href="${esc(base)}admin${if (path.isEmpty()) "" else "/$path"}"${if (path == current) " aria-current=\"page\"" else ""}>${lang.t(key)}</a>"""
            } + "</nav>"

    /** A day (its UTC number) as the page's language writes a date. */
    private fun day(lang: Lang, d: Long) = lang.date(d * 86_400_000)

    /** A moment to the minute, in UTC (the log, sign-ins, the server's start). */
    private fun utc(ms: Long) = esc(Instant.ofEpochMilli(ms).toString().take(16).replace('T', ' ')) + " UTC"

    private fun tag(text: String, cls: String = "") = """<span class="tag${if (cls.isEmpty()) "" else " $cls"}">$text</span>"""

    /** A share of [whole] as one of the classes p0…p100 (web.css: the pages allow no style attributes); anything above 0 shows. */
    private fun share(part: Long, whole: Long) = "p" + if (part <= 0 || whole <= 0) 0 else Math.round(part * 100.0 / whole).toInt().coerceIn(1, 100)

    private fun facts(rows: List<Pair<String, String>>) = rows.joinToString("", "<dl class=\"facts-grid\">", "</dl>") { (k, v) -> "<div><dt>$k</dt><dd>$v</dd></div>" }

    /** Nothing in a part of a page: a dash. */
    private val none = """<p class="quiet">—</p>"""

    /**
     * A column chart of [series] over [days] (UTC day numbers), stacked when there are several (named in a legend), a
     * column a day (a week over a year); the total over it, the highest column's value at the top line, the first and
     * last dates under it. Each column says its date and values in a title, which web.js shows as a tooltip (and with
     * the arrow keys); the daily table below the charts holds every value too. The legend shares the line over the
     * columns with the highest value, a line every chart has, so the columns of charts side by side line up.
     */
    private fun chart(lang: Lang, title: String, days: List<Long>, series: List<Series>, fmt: (Long) -> String): String {
        val step = if (days.size > 120) 7 else 1
        // (Weeks counted back from today: the last column ends today, the first may be short.)
        val groups = days.indices.reversed().chunked(step).map { it.reversed() }.reversed()
        val sums = groups.map { g -> series.map { s -> g.sumOf { s.values.getOrElse(it) { 0L } } } }
        val max = sums.maxOfOrNull { it.sum() } ?: 0L
        fun said(g: List<Int>) = if (g.size == 1) day(lang, days[g[0]]) else day(lang, days[g.first()]) + " – " + day(lang, days[g.last()])
        val total = fmt(series.sumOf { it.values.sum() })
        val cols = groups.zip(sums).joinToString("") { (g, vs) ->
            val at = said(g)
            val tip = at + " · " + series.zip(vs).joinToString(" · ") { (s, v) -> (if (series.size > 1) s.name + " " else "") + fmt(v) }
            """<span class="col" title="$tip" data-d="$at" data-v="${vs.joinToString("|") { fmt(it) }}">""" +
                vs.mapIndexed { i, v -> if (v <= 0) "" else """<span class="bar s${i + 1} ${share(v, max)}"></span>""" }.joinToString("") + "</span>"
        }
        val legend = if (series.size < 2) "" else
            "<ul class=\"legend\">" + series.mapIndexed { i, s -> """<li><span class="key s${i + 1}"></span>${s.name}</li>""" }.joinToString("") + "</ul>"
        return """<figure class="chart"><figcaption><span class="chart-title">$title</span><span class="chart-total">$total</span></figcaption>""" +
            """<div class="plot-head">$legend""" + (if (max > 0) """<span class="plot-max" aria-hidden="true">${fmt(max)}</span>""" else "") + "</div>" +
            """<div class="plot${if (max > 0) " has-max" else ""}" role="img" aria-label="$title, $total">""" +
            """<div class="cols">$cols</div></div><div class="chart-axis" aria-hidden="true"><span>${day(lang, days.first())}</span><span>${day(lang, days.last())}</span></div></figure>"""
    }

    /** Names with counts, most first, each with a bar as long as its share of the largest (one hue: one series). */
    private fun ranked(lang: Lang, items: List<Pair<String, Long>>): String {
        if (items.isEmpty()) return none
        val max = items.maxOf { it.second }
        return "<ul class=\"ranked\">" + items.joinToString("") { (name, n) ->
            """<li><span class="ranked-line"><span class="ranked-name">$name</span><span class="ranked-num">${lang.whole(n)}</span></span>""" +
                """<span class="ranked-bar" aria-hidden="true"><span class="${share(n, max)}"></span></span></li>"""
        } + "</ul>"
    }

    /** Figures as compact items (anthropic.com's): each a hairline, a mono label and its value; [href]: where it leads. */
    private fun figures(items: List<Triple<String, String, String?>>) = "<ul class=\"figures\">" + items.joinToString("") { (value, label, href) ->
        val inner = "<span class=\"stat-value\">$value</span><span class=\"stat-label\">$label</span>"
        if (href == null) "<li>$inner</li>" else """<li><a href="${esc(href)}">$inner</a></li>"""
    } + "</ul>"

    /** A list in rows (as the authors'): [head] names the main column and each figure's; each row leads to its page. */
    private fun rowList(head: List<String>, rows: List<Line>): String =
        """<ul class="rows n${head.size - 1}"><li class="rows-head" aria-hidden="true">""" + head.joinToString("") { "<span>$it</span>" } + "</li>" + rows.joinToString("") { r ->
            """<li><a class="row" href="${esc(r.href)}"><span class="row-main">${r.pic}<span class="row-text"><span class="row-title">${r.title}</span>""" +
                (if (r.sub.isEmpty()) "" else "<span class=\"row-sub\">${r.sub}</span>") + (if (r.tags.isEmpty()) "" else "<span class=\"labels\">${r.tags}</span>") + "</span></span>" +
                r.nums.mapIndexed { i, v -> """<span class="num"><span class="num-label">${head[i + 1]}</span>$v</span>""" }.joinToString("") + "</a></li>"
        } + "</ul>"

    /** What an admin's lists say about a library's state (see [Server.LibraryFile]); [public] said too when asked. */
    private fun stateTag(lang: Lang, state: String, public: Boolean = false) = when (state) {
        "hidden" -> tag(lang.t("srv_hidden"), "error")
        "taken-down" -> tag(lang.t("mod_taken_down"), "error")
        "owner-banned" -> tag(lang.t("srv_state_owner_banned"), "error")
        "private" -> tag(lang.t("srv_private"), "tertiary")
        "owner-leaving" -> tag(lang.t("srv_state_owner_leaving"), "tertiary")
        else -> if (public) tag(lang.t("srv_state_public")) else ""
    }

    private fun libLine(lang: Lang, l: Library, state: String, nums: List<String>) =
        Line(base + "admin/library/" + l.id, cover(l, "cover"), bdi(l.name), "<bdi>@${esc(l.owner)}</bdi>", stateTag(lang, state), nums)

    /** What a page counted ([Stats.PAGE_KINDS]) is called. */
    private fun pageKind(lang: Lang, kind: String) = lang.t(when (kind) {
        "home" -> "srv_page_home"
        "search" -> "srv_page_search"
        "library" -> "srv_page_library"
        "author" -> "community_author_page"
        "authors" -> "srv_page_authors"
        "policy" -> "srv_page_policy"
        "account" -> "srv_page_account"
        "sign-in" -> "srv_page_sign_in"
        else -> "reason_other"
    })

    /** A site or app version in the overview ([Stats.OTHER]: the rest of a busy day's). */
    private fun named(lang: Lang, key: String) = if (key == Stats.OTHER) lang.t("reason_other") else "<bdi>${esc(key)}</bdi>"

    /** A button opening dialog [id]. */
    private fun opens(id: String, label: String, cls: String = "button tonal") = """<button class="$cls" type="button" data-dialog="$id">$label</button>"""

    /** An admin's step that needs a reason ([rules]; null: none) and a note to the person, asked in a dialog, then [back]. */
    private fun adminDialog(lang: Lang, v: Viewer, id: String, action: String, back: String, title: String, rules: Collection<String>?): String =
        """<dialog class="dialog" id="$id" aria-labelledby="$id-title"><form method="post" action="${esc(base)}web/${esc(action)}">
<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="${esc(back)}">
<h2 id="$id-title">$title</h2><div class="stack">""" + (rules?.let { r -> select("rule", lang.t("srv_admin_choose"), r.map { it to lang.t("reason_$it") }) } ?: "") +
            textArea("note", lang.t("srv_admin_note"), 3, 1000) + """</div>
<div class="dialog-actions"><button class="button tonal" type="button" data-close>${lang.t("srv_cancel")}</button><button class="button" type="submit">$title</button></div>
</form></dialog>
"""

    /** A decision on a file: what, why, when and its state; its note, appeal and answer; answering an appeal, or reversing it. */
    private fun adminDecision(lang: Lang, v: Viewer, d: Decision, back: String): String {
        val status = when (d.status) {
            "pending" -> lang.t("mod_appeal_pending")
            "upheld" -> lang.t("mod_appeal_upheld")
            "overturned" -> lang.t("mod_appeal_overturned")
            else -> ""
        }
        fun post(inner: String, buttons: String) = """<form class="stack" method="post" action="${esc(base)}web/admin-decide/${esc(d.id)}"><input type="hidden" name="token" value="${esc(v.token)}">""" +
            """<input type="hidden" name="back" value="${esc(back)}">$inner<div class="row-actions">$buttons</div></form>"""
        val sb = StringBuilder("""<section class="notice plain"><h3 class="notice-title">${decisionTitle(lang, d)}</h3>""" +
            """<p class="meta">${lang.t("mod_rule").replace("%s", lang.t("reason_" + d.rule))} · ${lang.date(d.at)}${if (status.isEmpty()) "" else " · $status"}</p>""")
        if (d.note.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_note")}</p><p dir="auto">${lines(d.note)}</p>""")
        if (d.appeal.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_appeal")}</p><p dir="auto">${lines(d.appeal)}</p>""")
        if (d.answer.isNotEmpty()) sb.append("""<p class="label">${lang.t("mod_answer")}</p><p dir="auto">${lines(d.answer)}</p>""")
        when {
            d.status == "pending" -> sb.append(post(textArea("answer", lang.t("mod_answer"), 2, 1000),
                """<button class="button tonal" type="submit" name="action" value="uphold">${lang.t("srv_admin_uphold")}</button>""" +
                    """<button class="button text" type="submit" name="action" value="overturn">${lang.t("srv_admin_overturn")}</button>"""))
            d.standing && d.status.isEmpty() -> sb.append(post("""<input type="hidden" name="action" value="overturn">""",
                """<button class="button text" type="submit">${lang.t("srv_admin_overturn")}</button>"""))
        }
        return sb.append("</section>").toString()
    }

    /** Reports in a table: what ([what]), why, the note, when; [counted]: say those that don't count towards hiding. Never who. */
    private fun reportTable(lang: Lang, reports: List<Report>, what: (Report) -> String, counted: Boolean = false): String =
        """<div class="table-wrap"><table class="data log"><thead><tr><th scope="col">${lang.t("srv_target")}</th><th scope="col">${lang.t("community_report_reason")}</th>""" +
            """<th scope="col">${lang.t("community_report_note")}</th><th scope="col">${lang.t("srv_date")}</th></tr></thead><tbody>""" + reports.joinToString("") { r ->
            val reason = lang.t(if (r.reason == "avatar") "srv_avatar" else "reason_" + r.reason) + if (counted && !r.counts) " " + tag(lang.t("srv_report_not_counted")) else ""
            """<tr><td>${what(r)}</td><td>$reason</td><td dir="auto">${lines(r.note)}</td><td class="mono-text">${lang.date(r.at)}</td></tr>"""
        } + "</tbody></table></div>"

    /** What speaks against someone: its sum, then each reason with its count. */
    private fun riskBlock(lang: Lang, r: Server.Risk): String = if (r.reasons.isEmpty()) "" else
        """<section class="block">${sectionTitle(lang.t("srv_risk"))}${facts(listOf(lang.t("srv_risk_score") to lang.whole(r.score)))}""" +
            "<ul class=\"reports\">" + r.reasons.joinToString("") { (key, n) -> "<li>${lang.t(key).replace("%s", n.toString())}</li>" } + "</ul></section>"

    /**
     * The admins' overview of the last [days] days (as [Server.overview] counts them): what waits; the activity as charts;
     * pages by kind, the sites that linked here, the app's versions; the operator's own site, when its counts are kept;
     * the totals now; the most downloaded libraries this week, the newest, the most downloaded authors; the server; every
     * day's counts in a table. Counting began with the server that counts: the days before it show as 0.
     */
    fun adminOverview(lang: Lang, o: Server.Overview, days: Int): String {
        fun of(key: String) = o.series[key].orEmpty()
        val count: (Long) -> String = { lang.whole(it) }
        val data: (Long) -> String = { bytes(it) }
        fun one(key: String, label: String, fmt: (Long) -> String = count) = chart(lang, lang.t(label), o.days, listOf(Series(lang.t(label), of(key))), fmt)
        fun many(label: String, vararg parts: Pair<String, String>) = chart(lang, lang.t(label), o.days, parts.map { (k, l) -> Series(lang.t(l), of(k)) }, count)
        val charts = one("pages", "srv_stat_pages") + one("catalog", "srv_stat_catalog") +
            many("srv_downloads", "downloadsApp" to "srv_from_app", "downloadsWeb" to "srv_from_web") + one("bytes", "srv_stat_traffic", data) +
            one("newAccounts", "srv_new_accounts") + one("signins", "srv_signins") +
            many("srv_stat_uploads", "uploads" to "srv_new_libraries", "versions" to "srv_new_versions") +
            many("srv_stat_interactions", "likes" to "srv_stat_likes", "keeps" to "community_kept", "follows" to "srv_stat_follows") +
            many("srv_stat_moderation", "reports" to "srv_reports", "appeals" to "srv_stat_appeals") + one("robots", "srv_stat_robots")
        val periods = ADMIN_DAYS.joinToString("") { d ->
            """<a class="seg-btn" href="${esc(base)}admin/overview${if (d == 30) "" else "?days=$d"}"${if (d == days) " aria-current=\"true\"" else ""}>${lang.p("srv_last_days", d)}</a>"""
        }
        // What waits for an admin (as on /admin, which each leads to), and what was decided in the last 30 days.
        val waits = listOf("review" to "srv_admin_review", "reported" to "srv_admin_reported", "appeals" to "srv_admin_appeals", "accounts" to "srv_admin_accounts",
            "names" to "srv_admin_names", "avatars" to "srv_admin_avatars", "wishes" to "srv_admin_wishes", "feedback" to "srv_admin_feedback", "decided" to "srv_admin_done").filter { (o.waiting[it.first] ?: 0) > 0 }
        val open = waits.any { it.first != "decided" }
        val queue = (if (open) "" else """<p class="quiet">${lang.t("srv_admin_empty")}</p>""") +
            (if (waits.isEmpty()) "" else figures(waits.map { (k, label) -> Triple(lang.whole(o.waiting[k] ?: 0), lang.t(label), base + "admin") }))
        val kinds = Stats.PAGE_KINDS.map { pageKind(lang, it) to (o.pages[it] ?: 0L) }.filter { it.second > 0 }.sortedByDescending { it.second }
        // The operator's own site (counted by its reverse proxy, read from its file): people and programs, its parts, who linked there.
        val site = o.site?.let { s ->
            fun sv(key: String) = s.series[key].orEmpty()
            val siteCharts = chart(lang, lang.t("srv_stat_pages"), o.days, listOf(Series(lang.t("srv_stat_pages"), sv("pages"))), count) +
                chart(lang, lang.t("srv_stat_robots"), o.days, listOf(Series(lang.t("srv_stat_robots"), sv("robots"))), count)
            val sections = s.sections.map { (k, n) -> (if (k == "home") lang.t("srv_page_home") else if (k == Stats.OTHER) lang.t("reason_other") else "<bdi>/${esc(k)}/</bdi>") to n }
            """<section class="block">${sectionTitle(lang.t("srv_site"))}<p class="quiet">${lang.t("srv_site_counted", utc(s.updatedAt))}</p><div class="charts two">$siteCharts</div>""" +
                """<div class="split"><section>${sectionTitle(lang.t("srv_site_sections"))}${ranked(lang, sections)}</section>""" +
                """<section>${sectionTitle(lang.t("srv_referrers"))}${ranked(lang, s.referrers.map { named(lang, it.first) to it.second })}</section></div></section>"""
        }.orEmpty()
        val t = o.totals
        val totals = figures(listOf("libraries" to "libraries", "creators" to "srv_creators", "people" to "srv_people", "signedIn" to "srv_signed_in_now",
            "monoIcons" to "section_mono", "colorIcons" to "section_color", "fromGithub" to "srv_from_github", "private" to "srv_private",
            "downloads" to "srv_downloads", "likes" to "srv_stat_likes", "keeps" to "community_kept", "follows" to "srv_stat_follows",
            "hidden" to "srv_hidden", "takenDown" to "mod_taken_down", "banned" to "srv_banned", "deleting" to "srv_deleting")
            .map { (k, label) -> Triple(lang.whole(t[k] ?: 0L), lang.t(label), null) })
        val popular = if (o.popular.isEmpty()) none else
            rowList(listOf(lang.t("libraries"), lang.t("srv_downloads")), o.popular.map { (l, n) -> libLine(lang, l, "public", listOf(lang.whole(n))) })
        val newest = if (o.newest.isEmpty()) none else
            rowList(listOf(lang.t("libraries"), lang.t("srv_created")), o.newest.map { libLine(lang, it, "public", listOf(lang.date(it.created))) })
        val authors = if (o.authors.isEmpty()) none else
            rowList(listOf(lang.t("community_authors"), lang.t("libraries"), lang.t("srv_downloads"), lang.t("srv_stat_followers")), o.authors.map { a ->
                Line(base + "admin/user/" + a.userId, avatar("@" + a.login), "<bdi>@${esc(a.login)}</bdi>", "#${a.userId}", "",
                    listOf(lang.whole(a.libraries), lang.whole(a.downloads), lang.whole(a.followers)))
            })
        // The server: since when, memory, threads, files, disk, today's bytes against the day's limits (a meter where there is one).
        val sv = o.server
        fun num(k: String) = (sv[k] as? Number)?.toLong() ?: 0L
        fun meter(part: Long, whole: Long) = if (whole <= 0) "" else """<span class="meter" aria-hidden="true"><span class="${share(part, whole)}"></span></span>"""
        fun against(part: Long, whole: Long) = bytes(part) + (if (whole > 0) " / " + bytes(whole) else "") + meter(part, whole)
        val server = facts(listOf(
            lang.t("srv_uptime") to """<span class="mono-text">${utc(num("startedAt"))}</span>""",
            "Java" to esc(sv["java"]?.toString().orEmpty()),
            lang.t("srv_memory") to against(num("memoryUsed"), num("memoryMax")),
            lang.t("srv_threads") to "${lang.whole(num("threadsBusy"))} / ${lang.whole(num("threads"))}",
            lang.t("srv_files") to "${lang.whole(num("files"))} · ${bytes(num("filesBytes"))}",
            lang.t("srv_disk") to against(num("diskFree"), num("diskTotal")),
            lang.t("srv_traffic_today") to against(num("bytesToday"), num("bytesPerDay")),
            lang.t("srv_traffic_anon") to against(num("anonymousBytesToday"), num("anonymousBytesPerDay")),
        ))
        // Every day's counts (the charts' values, without the pointer), newest first.
        val columns = listOf("pages" to lang.t("srv_stat_pages"), "robots" to lang.t("srv_stat_robots"), "catalog" to lang.t("srv_stat_catalog"),
            "downloadsApp" to lang.t("srv_downloads") + " · " + lang.t("srv_from_app"), "downloadsWeb" to lang.t("srv_downloads") + " · " + lang.t("srv_from_web"),
            "bytes" to lang.t("srv_stat_traffic"), "uploads" to lang.t("srv_new_libraries"), "versions" to lang.t("srv_new_versions"),
            "newAccounts" to lang.t("srv_new_accounts"), "signins" to lang.t("srv_signins"), "likes" to lang.t("srv_stat_likes"),
            "keeps" to lang.t("community_kept"), "follows" to lang.t("srv_stat_follows"), "reports" to lang.t("srv_reports"), "appeals" to lang.t("srv_stat_appeals"))
        val table = """<div class="table-wrap"><table class="data"><thead><tr><th scope="col">${lang.t("srv_date")}</th>""" +
            columns.joinToString("") { "<th scope=\"col\">${it.second}</th>" } + "</tr></thead><tbody>" + o.days.indices.reversed().joinToString("") { i ->
            "<tr><th scope=\"row\">${day(lang, o.days[i])}</th>" + columns.joinToString("") { (k, _) ->
                val v = of(k).getOrElse(i) { 0L }
                "<td>${if (k == "bytes") bytes(v) else lang.whole(v)}</td>"
            } + "</tr>"
        } + "</tbody></table></div>"
        return """<main class="page admin">
${adminNav(lang, "overview")}
<div class="page-head"><h1 class="display">${lang.t("srv_admin_overview")}</h1><div class="segmented">$periods</div></div>
<section class="block first">${sectionTitle(lang.t("srv_admin_queue"), base + "admin")}$queue</section>
<section class="block">${sectionTitle(lang.p("srv_last_days", days))}<div class="charts">$charts</div></section>
<div class="block split three"><section>${sectionTitle(lang.t("srv_page_kinds"))}${ranked(lang, kinds)}</section>
<section>${sectionTitle(lang.t("srv_referrers"))}${ranked(lang, o.referrers.map { named(lang, it.first) to it.second })}</section>
<section>${sectionTitle(lang.t("srv_app_versions"))}${ranked(lang, o.appVersions.map { named(lang, it.first) to it.second })}</section></div>
$site
<section class="block">${sectionTitle(lang.t("srv_totals"))}$totals</section>
<div class="block split"><section>${sectionTitle(lang.t("community_sort_popular"))}$popular</section><section>${sectionTitle(lang.t("community_sort_new"))}$newest</section></div>
<section class="block">${sectionTitle(lang.t("srv_top_authors"))}$authors</section>
<section class="block">${sectionTitle(lang.t("srv_server"))}$server</section>
<details class="disclosure"><summary class="button text">${lang.t("srv_daily")}${WebIcons.svg(WebIcons.EXPAND, cls = "disclosure-arrow")}</summary>$table</details>
</main>${script()}"""
    }

    /** What the admins' search [q] found ([states]: each library's, as [stateTag] says it): people, then libraries. */
    fun adminFound(lang: Lang, q: String, f: Server.Found, states: Map<String, String>): String {
        val people = if (f.people.isEmpty()) "" else """<section class="block first">${sectionTitle(lang.t("srv_people"))}""" +
            rowList(listOf(lang.t("srv_people"), lang.t("libraries")), f.people.map { p ->
                val shown = p.name.ifEmpty { "@" + p.login }
                Line(base + "admin/user/" + p.userId, avatar(shown), bdi(shown), (if (p.name.isEmpty()) "" else "<bdi>@${esc(p.login)}</bdi> · ") + "#${p.userId}",
                    if (p.banned) tag(lang.t("srv_banned"), "error") else "", listOf(lang.whole(p.libraries)))
            }) + "</section>"
        val libraries = if (f.libraries.isEmpty()) "" else """<section class="block${if (people.isEmpty()) " first" else ""}">${sectionTitle(lang.t("libraries"))}""" +
            rowList(listOf(lang.t("libraries"), lang.t("srv_updated")), f.libraries.map { libLine(lang, it, states[it.id].orEmpty(), listOf(lang.date(it.updated))) }) + "</section>"
        val nothing = if (q.isNotBlank() && people.isEmpty() && libraries.isEmpty()) empty(lang, lang.t("srv_nothing_found"), null) else ""
        return """<main class="page admin">
${adminNav(lang, null)}
<div class="page-head"><h1 class="display">${lang.t("srv_admin_search")}</h1></div>
$people$libraries$nothing
</main>"""
    }

    /**
     * Someone's file, for admins: who they are and their state; banning them or lifting it, signing them out; their figures,
     * account, profile (removing its text or picture, or putting it back), what speaks against them, their libraries,
     * the decisions about them, the reports about them (never who sent them), the reports they sent, what they did.
     * [picture]: theirs, shown or not; [authorPage]: others can see one of their libraries; [states]: their libraries';
     * [names]: libraries' names by id, for the reports.
     */
    fun adminPerson(lang: Lang, v: Viewer, p: Server.PersonFile, picture: String?, authorPage: Boolean, states: Map<String, String>,
                    names: Map<String, String>, accountRules: Collection<String>, nameRules: Collection<String>): String {
        val pr = p.profile
        val shown = pr?.name?.ifEmpty { null } ?: "@${p.login}"
        val back = "/admin/user/${p.userId}"
        val dialogs = StringBuilder()
        val tags = buildList {
            if (p.admin) add(tag(lang.t("srv_admin_tag")))
            if (p.banned != null) add(tag(lang.t("srv_banned"), "error"))
            if (pr != null && pr.deleteAt > 0L) add(tag(lang.t("community_deleting", lang.date(pr.deleteAt)), "tertiary"))
        }.joinToString("")
        val actions = StringBuilder()
        if (authorPage) actions.append("""<a class="button tonal" href="${esc(base)}user/${esc(p.login)}">${lang.t("community_author_page")}</a>""")
        if (p.banned == null) {
            actions.append(opens("ban", lang.t("srv_admin_ban_account")))
            dialogs.append(adminDialog(lang, v, "ban", "admin-ban-user/${p.userId}", back, lang.t("srv_admin_ban_account"), accountRules))
        } else {
            actions.append(opens("unban", lang.t("srv_admin_unban")))
            dialogs.append(adminDialog(lang, v, "unban", "admin-unban-user/${p.userId}", back, lang.t("srv_admin_unban"), null))
        }
        if (p.sessions > 0) actions.append(form(v, "admin-sign-out/${p.userId}", back, emptyMap(), lang.t("srv_admin_sign_out")))
        fun yes(b: Boolean) = lang.t(if (b) "srv_yes" else "srv_no")
        val signedIn = p.lastSignIn > 0
        val account = facts(listOf(
            lang.t("srv_user_number") to "<span class=\"mono-text\">#${p.userId}</span>",
            "GitHub" to (if (p.userId > 0) """<a href="https://github.com/${esc(p.login)}" rel="noopener noreferrer nofollow"><bdi>@${esc(p.login)}</bdi></a>""" else "<bdi>@${esc(p.login)}</bdi>"),
            lang.t("srv_last_sign_in") to (if (signedIn) "<span class=\"mono-text\">${utc(p.lastSignIn)}</span>" else "—"),
            lang.t("srv_sessions") to lang.whole(p.sessions),
            lang.t("srv_github_age") to (if (signedIn) yes(p.seasoned) else "—"),
            lang.t("srv_hosting") to (if (signedIn) yes(p.hosting) else "—"),
            lang.t("srv_liked") to lang.whole(p.liked), lang.t("community_kept") to lang.whole(p.kept), lang.t("community_following") to lang.whole(p.following),
        ))
        // The profile as they wrote it (shown or not), with its state; the picture their choice points at, with its state.
        val profile = StringBuilder()
        if (pr != null) {
            val textState = when {
                pr.removedBy.isNotEmpty() -> tag(lang.t("srv_profile_removed"), "error")
                pr.nameHidden -> tag(lang.t("srv_hidden"), "error")
                else -> ""
            }
            val avatarState = listOfNotNull(if (pr.avatarLocked) tag(lang.t("srv_admin_avatar_locked"), "error") else null,
                if (pr.avatarHidden) tag(lang.t("srv_hidden"), "error") else null).joinToString("")
            val avatarActions = StringBuilder()
            if (picture != null && !pr.avatarLocked) avatarActions.append(form(v, "admin-avatar-remove/${p.userId}", back, emptyMap(), lang.t("srv_admin_remove_avatar")))
            if (pr.avatarHidden) avatarActions.append(form(v, "admin-avatar-show/${p.userId}", back, emptyMap(), lang.t("srv_admin_restore"), "button text"))
            if (pr.avatarLocked) avatarActions.append(form(v, "admin-avatar-allow/${p.userId}", back, emptyMap(), lang.t("srv_admin_allow_avatar"), "button text"))
            val choice = lang.t(when (pr.avatar) { "custom" -> "srv_avatar_custom"; "none" -> "srv_avatar_none"; else -> "srv_avatar_github" })
            val rows = buildList {
                add(lang.t("community_name") to (if (pr.name.isEmpty()) "—" else bdi(pr.name)) + if (textState.isEmpty()) "" else " $textState")
                if (pr.bio.isNotEmpty()) add(lang.t("community_bio") to "<span dir=\"auto\">${lines(pr.bio)}</span>")
                if (pr.contacts.isNotEmpty()) add(lang.t("community_contacts") to pr.contacts.joinToString("<br>") { c -> contactTitle(lang, c) + " · <bdi>${esc(c.entry?.shown ?: c.value)}</bdi>" })
                if (pr.support.isNotEmpty()) add(lang.t("community_tip") to pr.support.joinToString("<br>") { e ->
                    esc(e.label) + " · " + if (e.kind == "code") """<a href="${esc(base)}files/code-${esc(e.value)}.png">code-${esc(e.value.take(12))}</a>""" else "<bdi>${esc(e.value)}</bdi>"
                })
                add(lang.t("srv_avatar") to "<span class=\"avatar-line\">" + avatar(shown, "avatar large", picture) + "<span>$choice${if (avatarState.isEmpty()) "" else " $avatarState"}</span></span>" +
                    (if (avatarActions.isEmpty()) "" else "<div class=\"row-actions\">$avatarActions</div>"))
            }
            profile.append(facts(rows))
            // (Removing the text: a decision they may appeal; hidden for reports: shown again.)
            val textActions = StringBuilder()
            if (pr.text.isNotEmpty() && pr.removedBy.isEmpty()) {
                textActions.append(opens("remove-name", lang.t("srv_admin_remove_name")))
                dialogs.append(adminDialog(lang, v, "remove-name", "admin-name-remove/${p.userId}", back, lang.t("srv_admin_remove_name"), nameRules))
            }
            if (pr.nameHidden) textActions.append(form(v, "admin-name-show/${p.userId}", back, emptyMap(), lang.t("srv_admin_restore"), "button text"))
            if (textActions.isNotEmpty()) profile.append("<div class=\"row-actions block-actions\">$textActions</div>")
        }
        fun library(id: String) = names[id]?.let { """<a href="${esc(base)}admin/library/${esc(id)}">${bdi(it)}</a>""" } ?: "<span class=\"mono-text\">${esc(id)}</span>"
        fun ofPerson(key: String, label: String): String {
            val uid = key.split(':').getOrNull(1)?.toLongOrNull() ?: return label
            return if (uid == p.userId) label else """<a href="${esc(base)}admin/user/$uid">$label · #$uid</a>"""
        }
        fun what(r: Report) = when {
            r.library.startsWith("user:") -> ofPerson(r.library, lang.t("community_profile"))
            r.library.startsWith("avatar:") -> ofPerson(r.library, lang.t("srv_avatar"))
            else -> library(r.library)
        }
        val libraries = if (p.libraries.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("libraries"))}""" +
            rowList(listOf(lang.t("libraries"), lang.t("srv_updated")), p.libraries.map { libLine(lang, it, states[it.id].orEmpty(), listOf(lang.date(it.updated))) }) + "</section>"
        val decisions = if (p.decisions.isEmpty()) "" else
            """<section class="block">${sectionTitle(lang.t("srv_decisions"))}""" + p.decisions.joinToString("") { adminDecision(lang, v, it, back) } + "</section>"
        val about = if (p.reportsAbout.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("srv_reports_about"))}${reportTable(lang, p.reportsAbout, ::what)}</section>"""
        val sent = if (p.reportsBy.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("srv_reports_by"))}${reportTable(lang, p.reportsBy, ::what, counted = true)}</section>"""
        val incidents = if (p.incidents.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("srv_incidents"))}<ul class="reports">""" + p.incidents.joinToString("") { i ->
            val kind = when (i.kind) { "reupload" -> "srv_incident_reupload"; "unsafe" -> "srv_incident_unsafe"; else -> "srv_incident_rate" }
            "<li>${lang.t(kind)} · <span class=\"mono-text\">${utc(i.at)}</span></li>"
        } + "</ul></section>"
        return """<main class="page admin">
${adminNav(lang, null)}
<header class="hero person-hero">${avatar(shown, "avatar large", picture)}<div class="hero-text"><h1 class="display">${bdi(shown)}</h1><p class="byline"><bdi>@${esc(p.login)}</bdi> · #${p.userId}</p>${if (tags.isEmpty()) "" else "<p class=\"labels\">$tags</p>"}</div></header>
<div class="hero-actions">$actions</div>
${stats(listOf(lang.n(p.libraries.size) to lang.t("libraries"), lang.n(p.likesReceived) to lang.t("srv_stat_likes"), lang.n(p.downloads) to lang.t("srv_downloads"), lang.n(p.followers) to lang.t("srv_stat_followers")))}
<section class="block">${sectionTitle(lang.t("srv_details"))}$account</section>
${if (profile.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("community_profile"))}$profile</section>"""}
${riskBlock(lang, p.risk)}$libraries$decisions$about$sent$incidents
</main>$dialogs${script()}"""
    }

    /**
     * A library's file, for admins: its head (uploader, state, name, description; its public page, the zip, hiding or
     * putting it back, taking it down); its figures; its details (the repository it comes from too); its icons; its
     * reports (never who sent them); the decisions about it; the same zip uploaded by others; what speaks against its
     * uploader. [states]: those copies' states. [icons]: as in [library].
     */
    fun adminLibrary(lang: Lang, v: Viewer, f: Server.LibraryFile, states: Map<String, String>, rules: Collection<String>, icons: Int = 0): String {
        val l = f.lib
        val back = "/admin/library/${l.id}"
        val dialogs = StringBuilder()
        val uploader = f.ownerName.ifEmpty { "@" + l.owner }
        val owner = if (l.ownerId > 0) """<a class="by" href="${esc(base)}admin/user/${l.ownerId}">${bdi(uploader)}</a>""" else bdi(uploader)
        val down = f.state == "taken-down"
        val actions = StringBuilder()
        if (f.state == "public") actions.append("""<a class="button tonal" href="${esc(base)}library/${esc(l.id)}">${lang.t("srv_public_page")}</a>""")
        actions.append("""<a class="button tonal" href="${esc(base)}files/${esc(l.sha256)}.zip" download="${esc(fileName(l))}">${WebIcons.svg(WebIcons.DOWNLOAD)}${lang.t("download")}</a>""")
        actions.append(if (l.hidden || down) form(v, "admin-show/${l.id}", back, emptyMap(), lang.t("srv_admin_restore"))
            else form(v, "admin-hide/${l.id}", back, emptyMap(), lang.t("srv_admin_hide")))
        if (!down) {
            actions.append(opens("take-down", lang.t("srv_admin_ban")))
            dialogs.append(adminDialog(lang, v, "take-down", "admin-ban/${l.id}", back, lang.t("srv_admin_ban"), rules))
        }
        val details = facts(buildList {
            add(lang.t("srv_id") to "<code>${esc(l.id)}</code>")
            add(lang.t("community_sort_name") to bdi(l.name))
            if (l.author.isNotEmpty()) add(lang.t("library_author") to bdi(l.author))
            add(lang.t("srv_uploader") to owner)
            if (l.version.isNotEmpty()) add(lang.t("library_version") to esc(l.version))
            if (l.license.isNotEmpty()) add(lang.t("library_license") to esc(l.license))
            add(lang.t("srv_icons") to counts(lang, l).joinToString("<br>"))
            add(lang.t("srv_size") to size(l.size))
            add(lang.t("srv_created") to lang.date(l.created))
            add(lang.t("srv_updated") to lang.date(l.updated))
            l.homepage?.let { add(lang.t("library_homepage") to """<a href="${esc(it)}" rel="noopener noreferrer nofollow ugc">${esc(it.removePrefix("https://").removeSuffix("/"))}</a>""") }
            if (l.private) add(lang.t("srv_private") to lang.t("mine_private_until").replace("%s", lang.date(l.expires)))
            f.repo?.let { r ->
                add("GitHub" to """<a href="https://github.com/${esc(r.repo)}" rel="noopener noreferrer nofollow">${esc(r.repo)}</a>""" +
                    (if (r.tag.isEmpty()) "" else " · ${esc(r.tag)}") + (if (r.checked > 0) " · ${lang.date(r.checked)}" else "") +
                    (if (r.error.isEmpty()) "" else " " + tag(lang.t(errorKey(r.error)), "error")))
            }
            add("SHA-256" to "<code>${esc(l.sha256)}</code>")
        })
        val description = esc(l.description).replace("\n", "<br>")
        val reports = if (f.reports.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("srv_reports"))}${reportTable(lang, f.reports, { bdi(l.name) })}</section>"""
        val decisions = if (f.decisions.isEmpty()) "" else
            """<section class="block">${sectionTitle(lang.t("srv_decisions"))}""" + f.decisions.joinToString("") { adminDecision(lang, v, it, back) } + "</section>"
        val same = if (f.sameContent.isEmpty()) "" else """<section class="block">${sectionTitle(lang.t("srv_same_content"))}""" +
            rowList(listOf(lang.t("libraries"), lang.t("srv_updated")), f.sameContent.map { libLine(lang, it, states[it.id].orEmpty(), listOf(lang.date(it.updated))) }) + "</section>"
        return """<main class="page admin">
${adminNav(lang, null)}
<header class="article-head"><div class="article-text">
<p class="eyebrow">$owner${stateTag(lang, f.state, public = true)}</p>
<h1 class="display"><bdi>${esc(l.name)}</bdi></h1>
${if (description.isEmpty()) "" else """<p class="lead" dir="auto">$description</p>"""}
<div class="hero-actions">$actions</div>
</div><div class="article-art">${cover(l, "cover large")}</div></header>
${stats(listOf(lang.n(f.downloads) to lang.t("srv_downloads"), lang.n(f.downloads7) to lang.p("srv_last_days", 7), lang.n(f.downloads30) to lang.p("srv_last_days", 30),
            lang.n(f.likes) to lang.t("srv_stat_likes"), lang.n(f.kept) to lang.t("community_kept")))}
<section class="block">${sectionTitle(lang.t("srv_details"))}$details</section>
${previews(lang, l, part(l, icons), "admin/library/${l.id}")}$reports$decisions$same${riskBlock(lang, f.risk)}
</main>$dialogs${script()}"""
    }

    /**
     * The admins' log, newest first, [size] lines a page from [offset]: when (UTC), who, what, on what (its file, when
     * known). An admin, an action or a target narrows it (each a chip to take off); newer and older pages.
     */
    fun adminAudit(lang: Lang, rows: List<AuditRow>, offset: Int, more: Boolean, size: Int, admin: Long, action: String, target: String): String {
        fun link(o: Int = 0, a: Long = admin, ac: String = action, t: String = target): String {
            val ps = listOfNotNull("offset=$o".takeIf { o > 0 }, "admin=$a".takeIf { a > 0 }, ac.takeIf { it.isNotEmpty() }?.let { "action=" + enc(it) },
                t.takeIf { it.isNotEmpty() }?.let { "target=" + enc(it) })
            return base + "admin/audit" + if (ps.isEmpty()) "" else "?" + ps.joinToString("&")
        }
        val chips = buildList {
            if (admin > 0) add(lang.t("srv_admin_tag") + " #" + admin to link(a = 0))
            if (action.isNotEmpty()) add(lang.t("srv_action") + " " + esc(action) to link(ac = ""))
            if (target.isNotEmpty()) add(lang.t("srv_target") + " " + esc(target) to link(t = ""))
        }.joinToString("") { (label, href) -> """<a class="chip" href="${esc(href)}" title="${lang.t("clear")}">$label${WebIcons.svg(WebIcons.CLOSE)}</a>""" }
        val filtered = admin > 0 || action.isNotEmpty() || target.isNotEmpty()
        val list = if (rows.isEmpty()) empty(lang, lang.t("srv_nothing_found"), if (filtered) link(a = 0, ac = "", t = "") else null) else
            """<div class="table-wrap"><table class="data log"><thead><tr><th scope="col">${lang.t("srv_time")}</th><th scope="col">${lang.t("srv_admin_tag")}</th>""" +
                """<th scope="col">${lang.t("srv_action")}</th><th scope="col">${lang.t("srv_target")}</th></tr></thead><tbody>""" + rows.joinToString("") { r ->
                // (User number 0: the operator, from the server's own commands.)
                val who = if (r.admin == 0L) lang.t("srv_operator") else """<a href="${esc(link(a = r.admin))}"><bdi>@${esc(r.adminLogin.ifEmpty { "#" + r.admin })}</bdi></a>"""
                val on = if (r.href != null) """<a class="mono-text" href="${esc(base + r.href)}">${esc(r.target)}</a>""" else "<span class=\"mono-text\">${esc(r.target)}</span>"
                """<tr><td class="mono-text">${utc(r.at)}</td><td>$who</td><td><a class="mono-text" href="${esc(link(ac = r.action))}">${esc(r.action)}</a></td><td>$on</td></tr>"""
            } + "</tbody></table></div>"
        val pager = listOfNotNull(
            if (offset > 0) """<a class="button tonal" href="${esc(link(o = maxOf(0, offset - size)))}">${lang.t("srv_newer")}</a>""" else null,
            if (more) """<a class="button tonal" href="${esc(link(o = offset + size))}">${lang.t("srv_older")}</a>""" else null,
        ).joinToString("")
        return """<main class="page admin">
${adminNav(lang, "audit")}
<div class="page-head"><h1 class="display">${lang.t("srv_admin_audit")}</h1></div>
${if (chips.isEmpty()) "" else "<div class=\"chips\">$chips</div>"}
$list
${if (pager.isEmpty()) "" else "<div class=\"pager\">$pager</div>"}
</main>"""
    }

    /** The way from a public page to its admins' file ([path] under [base]). */
    private fun manage(lang: Lang, path: String) = """<a class="button tonal" href="${esc(base)}$path">${WebIcons.svg(WebIcons.GAVEL)}${lang.t("srv_manage")}</a>"""

    /**
     * The site owner asked the viewer to be an admin: their answer, until given (as the app's card): accepting says
     * what it means first, in a dialog ([dialogs]).
     */
    private fun invite(lang: Lang, v: Viewer, st: Standing?, back: String, dialogs: StringBuilder): String {
        if (st?.invited != true || v.banned) return ""
        dialogs.append(dialogForm(v, "admin-accept", "appointment", back, lang.t("admin_invite_title")) +
            """<input type="hidden" name="action" value="accept"><p>${lang.t("admin_accept_body")}</p>""" + dialogEnd(lang, lang.t("admin_invite_accept")))
        return """<section class="notice invite"><div class="notice-head">${WebIcons.svg(WebIcons.SHIELD)}<h2 class="notice-title">${lang.t("admin_invite_title")}</h2></div>""" +
            """<div class="row-actions">${opens("admin-accept", lang.t("admin_invite_accept"))}""" +
            form(v, "appointment", back, mapOf("action" to "decline"), lang.t("admin_invite_decline"), "button text") + "</div></section>"
    }

    // ---- My uploads -----------------------------------------------------------------------------------------------------

    /** The account waiting to be deleted: when, and taking it back (on My uploads and the account page). */
    private fun deleting(lang: Lang, v: Viewer, p: OwnProfile, back: String) = if (p.deleteAt <= 0) "" else
        """<section class="notice"><div class="notice-head">${WebIcons.svg(WebIcons.INFO)}<h2 class="notice-title">${lang.t("community_deleting").replace("%1${'$'}s", lang.date(p.deleteAt))}</h2></div>""" +
            """<div class="row-actions">${form(v, "restore-account", back, emptyMap(), lang.t("undo"), "button tonal")}</div></section>"""

    /**
     * "My uploads", only them: what the admins decided about them, uploading (the page's script sends the zip, with
     * progress; a zip dropped on the page too), and each library with its state and what can be done with it.
     * [done]: what the last change did, said in a snackbar ("deleted").
     */
    fun me(lang: Lang, v: Viewer, mine: List<Item>, privateDays: Int, notices: List<Notice> = emptyList(), down: Set<String> = emptySet(),
           repos: Map<String, RepoLink> = emptyMap(), profile: OwnProfile = OwnProfile(v.name, "", emptyList(), 0, 14), done: String? = null,
           uploaded: String? = null, standing: Standing? = null): String {
        // (Dialogs go at the end of the page, outside the lists: one to publish from a repository, one per library to link one.)
        val dialogs = StringBuilder()
        val rows = mine.joinToString("") { mineRow(lang, v, it, it.lib.id in down, repos[it.lib.id], dialogs) }
        val upload = if (v.banned || profile.deleteAt > 0) "" else {
            dialogs.append(repoDialog(lang, v, "repo-publish", "repo-publish/new", lang.t("repo_publish"), private = true))
            """<section class="block upload" id="upload" data-token="${esc(v.token)}" data-max="$maxUpload" data-large="${lang.t("err_too_large")}" data-error="${lang.t("err_server")}" data-checking="${lang.t("upload_checking")}" data-sending="${lang.t("uploading")}">
${sectionTitle(lang.t("upload"))}
<ul class="seg">
<li><label class="li">${WebIcons.svg(WebIcons.UPLOAD)}<span class="body"><span class="headline">${lang.t("srv_upload_library")}</span></span><input class="vh" type="file" accept=".zip,application/zip"></label></li>
<li><label class="li">${WebIcons.svg(WebIcons.HIDE)}<span class="body"><span class="headline">${lang.t("upload_private")}</span><span class="supporting">${lang.p("upload_private_summary", privateDays)}</span></span>${switch("private")}</label></li>
<li><button class="li" type="button" data-dialog="repo-publish">${WebIcons.svg(WebIcons.REPO)}<span class="body"><span class="headline">${lang.t("repo_publish")}</span></span></button></li>
</ul>
<div class="upload-state"><p class="status" role="status"></p><div class="progress" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-label="${lang.t("uploading")}" hidden><span class="active"></span><span class="track"></span><span class="stop"></span></div></div>
<p class="hint">${lang.t("upload_rules")} <a href="${esc(base)}rules">${lang.t("community_rules")}</a></p>
</section>"""
        }
        val list = if (mine.isEmpty()) empty(lang, lang.t("community_empty"), null, WebIcons.UPLOAD) else """<ul class="seg">$rows</ul>"""
        // (A banned account: said as anthropic.com's sign-in says a disabled account, a pink alert with the policy linked;
        // its details and the appeal under it.)
        val ban = notices.firstOrNull { it.d.kind == "account" && it.d.standing }
        val head = """<div class="page-head"><h1 class="display">${lang.t("community_mine")}</h1></div>""" + (if (ban == null) "" else {
            val rules = lang.t("community_rules")
            // (The policy's name linked where the sentence names it, whatever its case; CJK sentences end with a full-width stop.)
            val msg = esc(lang.t("mod_policy_violation"))
            val found = Regex(Regex.escape(esc(rules)), RegexOption.IGNORE_CASE).find(msg)
            val said = if (found == null) msg else msg.replaceRange(found.range, """<a href="${esc(base)}rules">${found.value}</a>""")
            val stop = if (lang.tag.startsWith("zh") || lang.tag.startsWith("ja")) "。" else ". "
            """<p class="ban-alert" role="alert">${decisionTitle(lang, ban.d)}$stop$said</p>""" + notice(lang, v, ban, head = false)
        })
        val rest = notices.filter { it !== ban }
        return """<main class="page narrow">
$head
${deleting(lang, v, profile, "/me")}
${invite(lang, v, standing, "/me", dialogs)}
${if (rest.isEmpty()) "" else "<div class=\"notices\">" + rest.joinToString("") { notice(lang, v, it) } + "</div>"}
$upload
<section class="block">${sectionTitle(lang.t("libraries"))}
$list</section>
</main>
${when {
            done == "deleted" -> """<div class="snackbar" role="status">${lang.t("community_deleted")}</div>"""
            uploaded != null -> """<div class="snackbar" role="status">${lang.tn("uploaded", uploaded)}</div>"""
            else -> ""
        }}
$dialogs${script()}"""
    }

    /**
     * One of the user's libraries: its picture, name (a link while others can see it), version and counts, its state as
     * labels; what can be done with it in a menu (a new version, who sees it, its GitHub repository, deleting it).
     */
    private fun mineRow(lang: Lang, v: Viewer, i: Item, taken: Boolean, repo: RepoLink?, dialogs: StringBuilder): String {
        val l = i.lib
        // (While others can see it, the row's picture and text open its page.)
        val open = !l.private && !l.hidden && !v.banned && !taken
        val name = """<span class="headline">${bdi(l.name)}</span>"""
        val line = listOfNotNull(l.version.takeIf { it.isNotEmpty() }?.let { lang.t("version_value", it) }, lang.p("community_likes", i.likes),
            lang.p("community_downloads", i.downloads)).joinToString(" · ")
        val tags = buildList {
            if (l.private) add("tertiary" to lang.t("mine_private_until").replace("%s", lang.date(l.expires)))
            if (taken) add("error" to lang.t("mod_taken_down")) else if (l.hidden) add("error" to lang.t("community_hidden"))
            if (repo != null) {
                add("" to lang.t("repo_linked").replace("%1${'$'}s", esc(repo.repo)))
                if (repo.error.isNotEmpty()) add("error" to lang.t(errorKey(repo.error)))
            }
        }.joinToString("") { (cls, text) -> """<span class="tag${if (cls.isEmpty()) "" else " $cls"}">$text</span>""" }
        val items = StringBuilder()
        if (!v.banned) {
            items.append("""<label class="mi">${WebIcons.svg(WebIcons.UPLOAD)}<span>${lang.t("srv_upload_new_version")}</span><input class="vh" type="file" accept=".zip,application/zip" data-replace="${esc(l.id)}"></label>""")
            if (!taken) {
                items.append(form(v, "visibility/${l.id}", "/me", mapOf("private" to if (l.private) "0" else "1"),
                    WebIcons.svg(if (l.private) WebIcons.PUBLIC else WebIcons.HIDE) + "<span>" + lang.t(if (l.private) "mine_make_public" else "mine_make_private") + "</span>", "mi"))
                if (repo != null) {
                    items.append(form(v, "repo-sync/${l.id}", "/me", emptyMap(), WebIcons.svg(WebIcons.SYNC) + "<span>" + lang.t("repo_check") + "</span>", "mi"))
                    items.append(form(v, "repo-unlink/${l.id}", "/me", emptyMap(), WebIcons.svg(WebIcons.CHAIN) + "<span>" + lang.t("repo_unlink") + "</span>", "mi"))
                } else {
                    items.append("""<button class="mi" type="button" data-dialog="repo-${esc(l.id)}">${WebIcons.svg(WebIcons.CHAIN)}<span>${lang.t("repo_link")}</span></button>""")
                    dialogs.append(repoDialog(lang, v, "repo-${l.id}", "repo-link/${l.id}", lang.t("repo_link"), private = false))
                }
            }
        }
        items.append("""<a class="mi danger" href="${esc(base)}me/delete/${esc(l.id)}">${WebIcons.svg(WebIcons.DELETE)}<span>${lang.t("delete")}</span></a>""")
        val more = lang.t("more_choices")
        val main = """${cover(l, "cover")}<span class="body">$name<span class="supporting">$line</span>${if (tags.isEmpty()) "" else "<span class=\"labels\">$tags</span>"}</span>"""
        return """<li><div class="li two">${if (open) """<a class="li-main" href="${esc(base)}library/${esc(l.id)}">$main</a>""" else """<span class="li-main">$main</span>"""}""" +
            """<details class="menu-anchor"><summary class="icon-button" aria-label="$more" title="$more">${WebIcons.svg(WebIcons.MORE)}</summary><div class="menu">$items</div></details></div></li>"""
    }

    /** Linking a GitHub repository (to library or a new one): what it lets the server do, what a repository must hold, its name. */
    private fun repoDialog(lang: Lang, v: Viewer, id: String, action: String, title: String, private: Boolean): String =
        """<dialog class="dialog" id="${esc(id)}" aria-labelledby="${esc(id)}-title"><form method="post" action="${esc(base)}web/${esc(action)}">
<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/me">
<h2 id="${esc(id)}-title">$title</h2>
<p>${lang.t("repo_authorize_body")}</p>
<p>${lang.t("repo_rules")}</p>
<label class="outlined"><input name="repo" required maxlength="140" pattern="[A-Za-z0-9][A-Za-z0-9\-]*/[A-Za-z0-9._\-]+" placeholder=" " autocapitalize="off" autocomplete="off" spellcheck="false"><span>${lang.t("repo_name")}</span></label>
${if (private) """<label class="check-row"><input class="checkbox" type="checkbox" name="private" value="1"><span>${lang.t("upload_private")}</span></label>""" else ""}
<div class="dialog-actions"><button class="button tonal" type="button" data-close>${lang.t("srv_cancel")}</button><button class="button" type="submit">${lang.t("repo_authorize")}</button></div>
</form></dialog>
"""

    // ---- an uploader's own figures, the administrators -----------------------------------------------------------------

    /** One of the viewer's libraries in their figures: its counts; [listed]: others can see its page. */
    class LibraryFigures(val lib: Library, val listed: Boolean, val downloads: Long, val likes: Long, val keeps: Long, val up: Long, val down: Long, val reviews: Long)

    /**
     * The viewer's own figures (the API's for them, counts only): downloads, likes and new followers a day for the last
     * days ([days]: UTC day numbers, oldest first), the totals, each library's.
     */
    class CreatorFigures(
        val days: List<Long>, val downloadsByDay: List<Long>, val likesByDay: List<Long>, val followersByDay: List<Long>,
        val downloads: Long, val likes: Long, val followers: Long, val keeps: Long, val up: Long, val down: Long, val reviews: Long,
        val libraries: List<LibraryFigures>,
    )

    /**
     * "My figures" (the app's page of them): the last 7 days as figures, the last 30 as a chart each (downloads, likes,
     * new followers), the totals, then each library's in rows (with its state when others can't see it).
     */
    fun creatorStats(lang: Lang, f: CreatorFigures): String {
        val head = """${back(lang, "/account", lang.t("community_account"))}
<div class="page-head"><h1 class="display">${lang.t("me_stats")}</h1></div>"""
        if (f.libraries.isEmpty()) return """<main class="page narrow">$head${empty(lang, lang.t("stats_none"), null, WebIcons.UPLOAD, base + "me" to lang.t("community_mine"))}</main>${script()}"""
        val count: (Long) -> String = { lang.whole(it) }
        fun week(series: List<Long>) = count(series.takeLast(7).sum())
        val recent = figures(listOf(Triple(week(f.downloadsByDay), lang.t("srv_downloads"), null), Triple(week(f.likesByDay), lang.t("srv_stat_likes"), null),
            Triple(week(f.followersByDay), lang.t("stats_new_followers"), null)))
        val charts = """<div class="charts">""" + listOf("srv_downloads" to f.downloadsByDay, "srv_stat_likes" to f.likesByDay, "stats_new_followers" to f.followersByDay)
            .joinToString("") { (key, values) -> chart(lang, lang.t(key), f.days, listOf(Series(lang.t(key), values)), count) } + "</div>"
        val total = figures(listOf(Triple(count(f.downloads), lang.t("srv_downloads"), null), Triple(count(f.likes), lang.t("srv_stat_likes"), null),
            Triple(count(f.followers), lang.t("srv_stat_followers"), null), Triple(count(f.keeps), lang.t("stats_keeps"), null),
            Triple(count(f.up), lang.t("review_figure_up"), null), Triple(count(f.down), lang.t("review_figure_down"), null), Triple(count(f.reviews), lang.t("stats_reviews"), null)))
        val rows = rowList(listOf(lang.t("libraries"), lang.t("srv_downloads"), lang.t("srv_stat_likes"), lang.t("review_figure_up"), lang.t("review_figure_down")),
            f.libraries.map { lf ->
                val l = lf.lib
                val tags = (if (l.private) tag(lang.t("stats_private"), "tertiary") else "") + (if (l.hidden) tag(lang.t("community_hidden"), "error") else "")
                Line(base + if (lf.listed) "library/" + l.id else "me", cover(l, "cover"), bdi(title(l, lang.locale)), if (l.version.isEmpty()) "" else lang.t("version_value", l.version),
                    tags, listOf(count(lf.downloads), count(lf.likes), count(lf.up), count(lf.down)))
            })
        return """<main class="page wide creator">
$head
<section class="block first">${sectionTitle(lang.t("stats_last_7"))}$recent</section>
<section class="block">${sectionTitle(lang.t("stats_last_30"))}$charts</section>
<section class="block">${sectionTitle(lang.t("stats_total"))}$total</section>
<section class="block">${sectionTitle(lang.t("stats_libraries"))}$rows</section>
</main>${script()}"""
    }

    /** Someone with an admin's title: the site owner or an admin ([appointed] by the owner; not [accepted] yet: asked). */
    class AdminRow(val userId: Long, val login: String, val role: String, val appointed: Boolean, val accepted: Long, val avatar: String? = null)

    /**
     * This server's administrators (the app's page of them): each with their title (asked ones: so labelled); the site
     * owner ([canAppoint]) asks someone, withdraws an invitation or ends an appointment; an appointed admin
     * ([canResign]) gives it up. Each step in a dialog.
     */
    fun admins(lang: Lang, v: Viewer, rows: List<AdminRow>, canAppoint: Boolean, canResign: Boolean): String {
        val dialogs = StringBuilder()
        val back = "/admin/admins"
        val more = lang.t("more_choices")
        val items = rows.joinToString("") { a ->
            val pending = a.appointed && a.accepted == 0L
            val main = """${avatar("@" + a.login, "avatar", a.avatar)}<span class="body"><span class="headline"><bdi>@${esc(a.login)}</bdi></span>""" +
                // (Invited and not answered yet: not an admin, so not called one.)
                """<span class="supporting">${lang.t(if (pending) "admins_pending" else if (a.role == "owner") "role_owner" else "role_admin")}</span></span>"""
            val menu = if (!canAppoint || !a.appointed) "" else {
                val id = "revoke-${a.userId}"
                dialogs.append(dialogForm(v, id, "admin-appoint", back, lang.tn("admins_revoke_title", a.login)) +
                    """<input type="hidden" name="login" value="${esc(a.login)}"><input type="hidden" name="action" value="revoke">""" + dialogEnd(lang, lang.t("admins_revoke_confirm")))
                """<details class="menu-anchor"><summary class="icon-button" aria-label="$more" title="$more">${WebIcons.svg(WebIcons.MORE)}</summary><div class="menu">""" +
                    """<button class="mi danger" type="button" data-dialog="$id">${WebIcons.svg(WebIcons.DELETE)}<span>${lang.t(if (pending) "admins_withdraw" else "admins_revoke")}</span></button></div></details>"""
            }
            """<li><div class="li two">""" + (if (a.userId > 0) """<a class="li-main" href="${esc(base)}admin/user/${a.userId}">$main</a>""" else """<span class="li-main">$main</span>""") + "$menu</div></li>"
        }
        val invite = if (!canAppoint) "" else {
            dialogs.append(dialogForm(v, "admin-invite", "admin-appoint", back, lang.t("admins_invite")) + """<input type="hidden" name="action" value="invite">""" +
                """<p>${lang.t("admins_invite_message")}</p><label class="outlined"><input name="login" required maxlength="39" pattern="@?[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}" """ +
                """title="${lang.t("admins_invite_invalid")}" placeholder=" " autocapitalize="off" autocomplete="off" spellcheck="false"><span>GitHub</span></label>""" +
                dialogEnd(lang, lang.t("admins_invite_send")))
            """<li><button class="li" type="button" data-dialog="admin-invite">${WebIcons.svg(WebIcons.PERSON_ADD)}<span class="body"><span class="headline">${lang.t("admins_invite")}</span></span></button></li>"""
        }
        val resign = if (!canResign) "" else {
            dialogs.append(dialogForm(v, "admin-resign", "appointment", "/account", lang.t("admins_resign_title")) + """<input type="hidden" name="action" value="resign">""" +
                """<p>${lang.t("admins_resign_body")}</p>""" + dialogEnd(lang, lang.t("admins_resign_confirm")))
            """<li><button class="li danger" type="button" data-dialog="admin-resign">${WebIcons.svg(WebIcons.LOGOUT)}<span class="body"><span class="headline">${lang.t("admins_resign")}</span></span></button></li>"""
        }
        return """<main class="page admin">
${adminNav(lang, "admins")}
<div class="page-head"><h1 class="display">${lang.t("me_admins")}</h1></div>
<ul class="seg">$items$invite$resign</ul>
</main>
$dialogs${script()}"""
    }

    // ---- the account ------------------------------------------------------------------------------------------------------

    /**
     * One's account, as the Google Account's pages: who one is; the author profile as rows (each field and its value,
     * opening the editor); one's author page; admin; one's data; signing out; deleting the account (or taking that back).
     */
    fun account(lang: Lang, v: Viewer, p: OwnProfile, authorPage: Boolean, standing: Standing? = null): String {
        fun row(label: String, value: String, icon: String) =
            """<li><button class="li" type="button" data-dialog="profile">${WebIcons.svg(icon)}<span class="body"><span class="headline">$label</span>""" +
                (if (value.isEmpty()) "" else """<span class="supporting">$value</span>""") + "</span></button></li>"
        // (One's picture: which one, or why none is shown.)
        val picture = when {
            p.avatarLocked -> lang.t("srv_avatar_locked")
            p.avatarHidden -> lang.t("srv_avatar_hidden")
            else -> lang.t(when (p.avatarChoice) { "custom" -> "srv_avatar_custom"; "none" -> "srv_avatar_none"; else -> "srv_avatar_github" })
        }
        val avatarRow = """<li><button class="li" type="button" data-dialog="avatar">${avatar(v.shown, "avatar", p.avatar)}<span class="body"><span class="headline">${lang.t("srv_avatar")}</span>""" +
            """<span class="supporting">$picture</span></span></button></li>"""
        val profileRows = avatarRow + row(lang.t("community_name"), esc(p.name.ifEmpty { "@" + v.login }), WebIcons.PERSON) +
            row(lang.t("community_bio"), lines(p.bio), WebIcons.EDIT) +
            row(lang.t("community_contacts"), p.contacts.joinToString("<br>") { esc(it.entry?.shown ?: it.value) }, WebIcons.MAIL) +
            (if (!authorPage) "" else """<li><a class="li" href="${esc(base)}user/${esc(v.login)}">${WebIcons.svg(WebIcons.ACCOUNT)}<span class="body"><span class="headline">${lang.t("community_author_page")}</span></span></a></li>""")
        val admin = if (!v.admin) "" else
            """<li><a class="li" href="${esc(base)}admin">${WebIcons.svg(WebIcons.GAVEL)}<span class="body"><span class="headline">${lang.t("srv_admin")}</span></span></a></li>"""
        // (As the app's: reviews of their libraries and their figures once they uploaded one, the reviews they wrote
        // (banned too: they may delete them), this server's administrators for its owner and administrators.)
        fun link(path: String, icon: String, label: String, supporting: String? = null) =
            """<li><a class="li" href="${esc(base)}$path">${WebIcons.svg(icon)}<span class="body"><span class="headline">$label</span>""" +
                (if (supporting == null) "" else """<span class="supporting">$supporting</span>""") + "</span></a></li>"
        val st = standing ?: Standing()
        val reviews = (if (!st.libraries) "" else link("me/reviews", WebIcons.CHAT, lang.t("me_reviews_received"), st.newReviews.takeIf { it > 0 }?.let { lang.p("me_reviews_new", it) }) +
            link("me/wishes", WebIcons.GRID, lang.t("wishes_received"), (if (st.wishesToConfirm > 0) lang.p("wishes_to_confirm", st.wishesToConfirm) else if (st.newWishes > 0) lang.p("wishes_new", st.newWishes) else null)) +
            link("me/feedback", WebIcons.ERROR, lang.t("feedback_received"), (if (st.toConfirm > 0) lang.p("feedback_to_confirm", st.toConfirm) else if (st.newFeedback > 0) lang.p("feedback_new", st.newFeedback) else null)) +
            link("me/stats", WebIcons.CHART, lang.t("me_stats"))) +
            link("me/written", WebIcons.EDIT, lang.t("me_reviews_written"), st.newReplies.takeIf { it > 0 }?.let { lang.p("me_replies_new", it) }) +
            (if (st.role == null || v.banned) "" else link("admin/admins", WebIcons.SHIELD, lang.t("me_admins"), lang.t(if (st.role == "owner") "role_owner" else "role_admin")))
        val dialogs = StringBuilder()
        val signOut = form(v, "../sign-out", "/", emptyMap(),
            WebIcons.svg(WebIcons.LOGOUT) + """<span class="body"><span class="headline">${lang.t("community_sign_out")}</span></span>""", "li")
        val leave = if (p.deleteAt > 0) "" else
            """<li><a class="li danger" href="${esc(base)}me/delete-account">${WebIcons.svg(WebIcons.DELETE)}<span class="body"><span class="headline">${lang.t("community_delete_account")}</span></span></a></li>"""
        return """<main class="page narrow">
<header class="hero person-hero">${avatar(v.shown, "avatar large", v.avatar)}<div class="hero-text"><h1 class="display">${bdi(v.shown)}</h1>${if (v.name.isEmpty()) "" else "<p class=\"byline\"><bdi>@${esc(v.login)}</bdi></p>"}</div></header>
${deleting(lang, v, p, "/account")}
${invite(lang, v, standing, "/account", dialogs)}
<section class="block">${sectionTitle(lang.t("community_profile"))}<ul class="seg">$profileRows</ul><p class="hint">${lang.t("community_contacts_public")}</p></section>
<section class="block">${sectionTitle(lang.t("community_account"))}<ul class="seg">$reviews$admin
<li><a class="li" href="${esc(base)}me/export" download>${WebIcons.svg(WebIcons.DOWNLOAD)}<span class="body"><span class="headline">${lang.t("community_export")}</span></span></a></li>
<li>$signOut</li>$leave</ul></section>
</main>
${profileDialog(lang, v, p)}${avatarDialog(lang, v, p)}$dialogs${script()}"""
    }

    /**
     * Choosing one's picture: their GitHub one, one they upload (the page's script crops it to a square and sends it as a
     * PNG; the server keeps it and shows it straight away), or none (their initial). Locked by an admin: said, nothing to upload.
     */
    private fun avatarDialog(lang: Lang, v: Viewer, p: OwnProfile): String {
        fun option(value: String, label: String, pic: String?, enabled: Boolean = true) =
            """<label class="check-row pick${if (enabled) "" else " off"}"><input class="radio" type="radio" name="avatar" value="$value"""" +
                (if (p.avatarChoice == value) " checked" else "") + (if (enabled) "" else " disabled") + """>${avatar(v.shown, "avatar", pic)}<span>$label</span></label>"""
        val choices = option("github", lang.t("srv_avatar_github"), p.githubAvatar) +
            (if (p.avatarLocked) "" else option("custom", lang.t("srv_avatar_custom"), p.customAvatar, p.customAvatar != null)) +
            option("none", lang.t("srv_avatar_none"), null)
        val state = when {
            p.avatarLocked -> """<p class="banner" role="note">${lang.t("srv_avatar_locked")}</p>"""
            p.avatarHidden -> """<p class="banner" role="note">${lang.t("srv_avatar_hidden")}</p>"""
            else -> ""
        }
        val upload = if (p.avatarLocked || p.deleteAt > 0) "" else
            """<div class="avatar-upload" data-avatar-upload data-token="${esc(v.token)}" data-error="${lang.t("err_server")}" data-bad-image="${lang.t("srv_avatar_bad_image")}" data-sending="${lang.t("uploading")}">""" +
                """<label class="button tonal">${WebIcons.svg(WebIcons.UPLOAD)}${lang.t("srv_avatar_upload")}<input class="vh" type="file" accept="image/png,image/jpeg,image/webp,image/gif"></label>""" +
                """<p class="hint">${lang.t("srv_avatar_hint")}</p><p class="status" role="status"></p></div>"""
        // (Deleting the uploaded one: its own form, outside the choice's.)
        val delete = if (p.customAvatar == null || p.avatarLocked) "" else
            """<form method="post" action="${esc(base)}web/avatar-delete"><input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/account">""" +
                """<button class="button text danger" type="submit">${WebIcons.svg(WebIcons.DELETE)}${lang.t("srv_avatar_delete")}</button></form>"""
        return """<dialog class="dialog" id="avatar" aria-labelledby="avatar-title"><form method="post" action="${esc(base)}web/profile">
<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/account">
<h2 id="avatar-title">${lang.t("srv_avatar")}</h2>
$state<fieldset class="picks"><legend class="vh">${lang.t("srv_avatar")}</legend>$choices</fieldset>
$upload
<div class="dialog-actions"><button class="button tonal" type="button" data-close>${lang.t("srv_cancel")}</button><button class="button" type="submit">${lang.t("save")}</button></div>
</form>$delete</dialog>
"""
    }

    /** Editing one's name, about text and contacts (one per line), as the app's profile page; public on the author page. */
    private fun profileDialog(lang: Lang, v: Viewer, p: OwnProfile): String =
        """<dialog class="dialog" id="profile" aria-labelledby="profile-title"><form method="post" action="${esc(base)}web/profile">
<input type="hidden" name="token" value="${esc(v.token)}"><input type="hidden" name="back" value="/account">
<h2 id="profile-title">${lang.t("community_profile")}</h2>
<p>${lang.t("community_contacts_public")}</p>
<div class="stack">
<label class="outlined"><input name="name" value="${esc(p.name)}" maxlength="40" placeholder=" " autocomplete="nickname"><span>${lang.t("community_name")}</span></label>
<label class="outlined area"><textarea name="bio" rows="3" maxlength="300" placeholder=" ">${esc(p.bio)}</textarea><span>${lang.t("community_bio")}</span></label>
<div><label class="outlined area"><textarea name="contacts" rows="3" maxlength="1200" placeholder=" " autocapitalize="off" spellcheck="false">${esc(p.contacts.joinToString("\n") { it.entry?.shown ?: it.value })}</textarea><span>${lang.t("community_contacts")}</span></label>
<p class="supporting-text">${lang.t("srv_contacts_hint")}</p></div>
</div>
<div class="dialog-actions"><button class="button tonal" type="button" data-close>${lang.t("srv_cancel")}</button><button class="button" type="submit">${lang.t("save")}</button></div>
</form></dialog>
"""

    /** Asked before the account is deleted: what goes and when, and that it can be taken back until then. */
    fun deleteAccountAsk(lang: Lang, v: Viewer, days: Int): String = """<main class="page narrow"><section class="sheet">
<h1>${lang.t("community_delete_account_title")}</h1>
<p>${lang.p("community_delete_account_body", days)}</p>
<div class="sheet-actions"><a class="button tonal" href="${esc(base)}account">${lang.t("srv_cancel")}</a>${form(v, "delete-account", "/account", emptyMap(), lang.t("community_delete_account"), "button danger")}</div>
</section></main>"""

    /** The pages' language: following the browser, or one chosen (each named in its own language). */
    fun languages(lang: Lang, tags: List<String>, chosen: Boolean, from: String = ""): String {
        val rows = (listOf("auto") + tags).joinToString("") { t ->
            val name = if (t == "auto") lang.t("srv_language_auto")
                else esc(OWN_NAMES[t] ?: Locale.forLanguageTag(t).let { l -> l.getDisplayName(l).replaceFirstChar { it.titlecase(l) } })
            val current = if (t == "auto") !chosen else chosen && t == lang.tag
            val mark = if (current) WebIcons.svg(WebIcons.CHECK) else "<span class=\"icon\"></span>"
            """<li><a class="li" href="${esc(base)}language?set=${esc(t)}${if (from.isEmpty()) "" else "&amp;from=" + esc(enc(from))}"${if (current) " aria-current=\"true\"" else ""}>$mark<span class="body"><span class="headline" lang="${if (t == "auto") esc(lang.tag) else esc(t)}">$name</span></span></a></li>"""
        }
        return """<main class="page narrow">
${back(lang, from.ifEmpty { "/" })}
<h1 class="display">${lang.t("language")}</h1>
<ul class="seg languages">$rows</ul>
</main>"""
    }

    /** Languages as their speakers name them where the system's names say it otherwise. */
    private val OWN_NAMES = mapOf("zh-CN" to "简体中文", "zh-TW" to "繁體中文（台灣）", "zh-HK" to "繁體中文（香港）", "id" to "Bahasa Indonesia")

    /** Asked before a library is deleted. */
    fun deleteAsk(lang: Lang, v: Viewer, l: Library): String = """<main class="page narrow"><section class="sheet">
<h1>${lang.t("community_delete_title").replace("%s", bdi(l.name))}</h1>
<p>${lang.t("community_delete_body")}</p>
<div class="sheet-actions"><a class="button tonal" href="${esc(base)}me">${lang.t("srv_cancel")}</a>${form(v, "delete/${l.id}", "/me", emptyMap(), lang.t("delete"), "button danger")}</div>
</section></main>"""

    /** Something refused, said plainly as the 404 says its sentence, with the way back. */
    fun problem(lang: Lang, message: String, back: String = "/me"): String = """<main class="page"><header class="page-top">
<h1 class="statement">${esc(message)}</h1>
<div class="actions"><a class="button" href="${esc(base)}${esc(back.removePrefix("/"))}">${lang.t("back")}</a></div>
</header></main>${script()}"""

    // ---- the page around them -------------------------------------------------------------------------------------------

    fun libraryPreview(lang: Lang, i: Item): Preview = Preview(
        about(i.lib, lang.locale).lineSequence().firstOrNull().orEmpty().take(200).ifEmpty { who(i) },
        i.lib.previews.firstOrNull()?.let { publicUrl + "files/" + it }.orEmpty())

    fun authorPreview(lang: Lang, a: Author): Preview = Preview(
        a.bio.lineSequence().firstOrNull().orEmpty().take(200).ifEmpty { messages.plural(lang.tag, "library_count", a.libraries.toLong()) },
        a.newest?.previews?.firstOrNull()?.let { publicUrl + "files/" + it }.orEmpty())

    /** HomeTint's mark: its themed icon layer (four rounded squares, the first hollow) on a primary container plate. */
    private val logo = """<svg class="logo" viewBox="0 0 108 108" aria-hidden="true" focusable="false"><rect width="108" height="108" rx="30"/><path fill-rule="evenodd" d="M40,34 H45 A6,6 0 0 1 51,40 V45 A6,6 0 0 1 45,51 H40 A6,6 0 0 1 34,45 V40 A6,6 0 0 1 40,34 Z M40,36.5 H45 A3.5,3.5 0 0 1 48.5,40 V45 A3.5,3.5 0 0 1 45,48.5 H40 A3.5,3.5 0 0 1 36.5,45 V40 A3.5,3.5 0 0 1 40,36.5 Z M63,34 H68 A6,6 0 0 1 74,40 V45 A6,6 0 0 1 68,51 H63 A6,6 0 0 1 57,45 V40 A6,6 0 0 1 63,34 Z M40,57 H45 A6,6 0 0 1 51,63 V68 A6,6 0 0 1 45,74 H40 A6,6 0 0 1 34,68 V63 A6,6 0 0 1 40,57 Z M63,57 H68 A6,6 0 0 1 74,63 V68 A6,6 0 0 1 68,74 H63 A6,6 0 0 1 57,68 V63 A6,6 0 0 1 63,57 Z"/></svg>"""

    /** The destinations: the catalog, the authors, one's own uploads (signing in first when signed out). */
    private fun destinations(lang: Lang, viewer: Viewer?): List<Triple<String, String, Pair<String, String>>> = listOf(
        Triple("catalog", base, WebIcons.GRID to lang.t("libraries")),
        Triple("authors", base + "authors", WebIcons.GROUP to lang.t("community_authors")),
        Triple("mine", if (viewer == null) base + "sign-in?next=/me" else base + "me", WebIcons.UPLOAD to lang.t("community_mine")),
    )

    /**
     * The account menu behind the viewer's initial in the app bar (as Google's): who is signed in, then what one keeps,
     * the account page, moderation (admins), the language, signing out.
     */
    private fun accountMenu(lang: Lang, v: Viewer): String {
        val label = lang.t("community_account")
        val signOut = form(v, "../sign-out", "/", emptyMap(), WebIcons.svg(WebIcons.LOGOUT) + "<span>" + lang.t("community_sign_out") + "</span>", "mi")
        return """<details class="menu-anchor account-menu"><summary class="account" aria-label="$label" title="${esc(v.shown)}">${avatar(v.shown, "avatar small", v.avatar)}</summary>""" +
            """<div class="menu"><div class="menu-head">${avatar(v.shown, pic = v.avatar)}<span class="menu-head-text"><span class="menu-head-name">${bdi(v.shown)}</span>${if (v.name.isEmpty()) "" else "<span class=\"menu-head-sub\"><bdi>@${esc(v.login)}</bdi></span>"}</span></div><div class="menu-divider" role="separator"></div>""" +
            """<a class="mi" href="${esc(base)}saved">${WebIcons.svg(WebIcons.BOOKMARK)}<span>${lang.t("community_kept")}</span></a>""" +
            """<a class="mi" href="${esc(base)}account">${WebIcons.svg(WebIcons.ACCOUNT)}<span>$label</span></a>""" +
            (if (!v.admin) "" else """<a class="mi" href="${esc(base)}admin">${WebIcons.svg(WebIcons.GAVEL)}<span>${lang.t("srv_admin")}</span></a>""") +
            """<a class="mi" href="${esc(base)}language">${WebIcons.svg(WebIcons.LANGUAGE)}<span>${lang.t("language")}</span></a>$signOut</div></details>"""
    }

    /**
     * The page around [body]: [title], the stylesheet, the language and its direction; the top app bar (the [search] the
     * page has; [back]: where the back button in it goes on phones), the account menu, and (unless [bare]: signing in,
     * the policies) the destinations with [current] selected.
     */
    fun page(lang: Lang, title: String, body: String, viewer: Viewer? = null, bare: Boolean = false, current: String = "", preview: Preview? = null,
             search: SearchBox? = null, back: String? = null, here: String = ""): String {
        val language = """<a class="icon-button language" href="${esc(base)}language" aria-label="${lang.t("language")}" title="${lang.t("language")}">${WebIcons.svg(WebIcons.LANGUAGE)}</a>"""
        val account = when {
            bare -> ""
            // (Signing in comes back to the page it was asked from.)
            viewer == null -> """<a class="button small" href="${esc(base)}sign-in${if (here.isEmpty()) "" else "?next=" + esc(here)}">${lang.t("community_sign_in_short")}</a>"""
            else -> accountMenu(lang, viewer)
        }
        val label = lang.t("community")
        val nav = if (bare) "" else """<nav class="pills" aria-label="$label">""" + destinations(lang, viewer).joinToString("") { (key, href, v) ->
            """<a class="pill" href="${esc(href)}"${if (key == current) " aria-current=\"page\"" else ""}>${v.second}</a>"""
        } + "</nav>"
        val masthead = """<header class="masthead${if (search != null) " has-search" else ""}"><div class="masthead-inner"><a class="brand" href="${esc(base)}">$logo<span>HomeTint</span></a>""" +
            nav + (search?.let(::searchBar) ?: "") + """<div class="tools">${if (viewer != null) "" else language}$account</div></div></header>"""
        val head = """<!doctype html><html lang="${esc(lang.tag)}" dir="${if (lang.rtl) "rtl" else "ltr"}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover"><meta name="color-scheme" content="light dark"><meta name="referrer" content="same-origin">""" +
            """<meta name="theme-color" content="#faf9f5" media="(prefers-color-scheme: light)"><meta name="theme-color" content="#1f1e1d" media="(prefers-color-scheme: dark)">""" +
            """<title>${esc(title)}</title><link rel="icon" href="${esc(base)}favicon.svg" type="image/svg+xml"><link rel="stylesheet" href="${esc(base)}web.css?v=${esc(cssVersion)}">""" +
            (if (preview == null) "" else """<meta name="description" content="${esc(preview.description)}"><meta property="og:type" content="website">""" +
                """<meta property="og:title" content="${esc(title)}"><meta property="og:description" content="${esc(preview.description)}">""" +
                (if (preview.image.isEmpty()) "" else """<meta property="og:image" content="${esc(preview.image)}">""")) + "</head>"
        return """$head<body class="site${if (bare) " single" else ""}">$masthead$body${if (bare) slimFooter(lang) else footer(lang, viewer)}</body></html>"""
    }

    companion object {
        /** A map pin with a cross over a clay shadow (shiomi.moe's web-tools/ink_art.py pin_x): where the community isn't offered. */
        private const val PIN_X = """<svg class="ink-art gate-pic" viewBox="0 0 240 240" aria-hidden="true" focusable="false" data-art="pin-x"><path class="paper" d="M74.4 120.3C66.1 105.3 71.5 114.9 70.3 112.0C69.2 109.2 68.3 106.1 67.6 103.1C67.0 100.1 66.6 96.9 66.5 93.8C66.4 90.6 66.5 87.4 66.9 84.3C67.3 81.2 68.0 78.0 68.9 75.0C69.9 72.0 71.1 69.0 72.6 66.1C74.1 63.3 75.8 60.6 77.8 58.1C79.8 55.5 82.0 53.2 84.4 51.0C86.8 48.9 89.5 47.0 92.3 45.3C95.1 43.7 98.1 42.2 101.1 41.1C104.1 40.0 107.3 39.1 110.5 38.6C113.7 38.0 117.0 37.7 120.2 37.8C123.5 37.8 126.7 38.1 129.8 38.7C133.0 39.3 136.1 40.1 139.0 41.3C142.0 42.4 144.9 43.8 147.5 45.5C150.2 47.1 152.8 49.0 155.1 51.1C157.5 53.2 159.7 55.5 161.6 58.0C163.6 60.4 165.3 63.1 166.8 65.9C168.4 68.7 169.7 71.7 170.7 74.7C171.7 77.7 172.6 80.8 173.1 84.0C173.6 87.1 173.9 90.3 173.9 93.5C173.9 96.7 173.6 99.9 173.1 103.0C172.5 106.1 171.7 109.2 170.6 112.2C169.4 115.1 174.7 105.7 166.4 120.7C158.0 135.7 135.9 202.1 120.5 202.0C105.2 202.0 82.8 135.3 74.4 120.3Z"/><path class="ink" d="M73.5 120.3C65.2 105.1 70.5 114.7 69.4 111.8C68.3 108.8 67.6 105.7 67.0 102.7C66.5 99.6 66.3 96.4 66.3 93.3C66.4 90.1 66.7 87.0 67.3 83.9C67.8 80.8 68.7 77.7 69.7 74.8C70.8 71.8 72.1 68.9 73.7 66.2C75.2 63.5 76.9 60.9 78.9 58.5C80.8 56.0 83.0 53.8 85.3 51.7C87.6 49.7 90.1 47.8 92.7 46.2C95.3 44.5 98.0 43.1 100.9 42.0C103.8 40.8 106.8 39.9 109.8 39.3C112.8 38.7 116.0 38.3 119.1 38.2C122.3 38.1 125.5 38.3 128.6 38.8C131.8 39.2 135.0 40.0 138.0 41.0C141.1 42.1 144.1 43.4 147.0 44.9C149.8 46.5 152.6 48.3 155.1 50.3C157.7 52.4 160.1 54.7 162.2 57.2C164.3 59.6 166.3 62.3 167.9 65.2C169.5 68.0 170.9 71.0 172.0 74.1C173.1 77.1 173.8 80.4 174.3 83.6C174.7 86.8 174.9 90.1 174.7 93.4C174.6 96.6 174.1 99.9 173.3 103.1C172.6 106.2 171.5 109.4 170.2 112.4C168.9 115.4 173.9 106.0 165.4 121.0C157.0 136.0 134.6 202.6 119.3 202.4C104.0 202.3 81.8 135.4 73.5 120.3Z"/><path class="ink" d="M100.0 71.7C100.5 72.2 102.0 73.6 102.9 74.6C103.9 75.5 104.8 76.5 105.8 77.5C106.7 78.5 107.7 79.4 108.6 80.4C109.6 81.4 110.5 82.4 111.5 83.4C112.4 84.4 113.3 85.4 114.3 86.4C115.2 87.4 116.1 88.3 117.1 89.3C118.0 90.3 119.0 91.3 119.9 92.2C120.9 93.2 121.8 94.1 122.8 95.1C123.8 96.0 124.7 96.9 125.7 97.9C126.7 98.8 127.6 99.7 128.6 100.7C129.6 101.6 130.5 102.5 131.5 103.5C132.5 104.4 133.4 105.3 134.4 106.3C135.4 107.2 136.3 108.2 137.3 109.1C138.2 110.0 139.6 111.4 140.1 111.9"/><path class="ink" d="M140.0 72.1C139.5 72.6 138.1 74.1 137.1 75.0C136.2 76.0 135.3 77.0 134.3 77.9C133.4 78.9 132.5 79.8 131.5 80.8C130.6 81.7 129.6 82.6 128.7 83.6C127.7 84.5 126.8 85.4 125.8 86.3C124.9 87.3 123.9 88.2 123.0 89.1C122.0 90.0 121.0 91.0 120.1 91.9C119.1 92.8 118.1 93.8 117.1 94.7C116.2 95.7 115.2 96.6 114.2 97.6C113.2 98.5 112.3 99.5 111.3 100.5C110.3 101.4 109.4 102.4 108.4 103.4C107.5 104.3 106.5 105.3 105.6 106.3C104.6 107.2 103.7 108.2 102.7 109.1C101.8 110.1 100.4 111.5 100.0 112.0"/><path class="clay" d="M145.9 214.1C145.6 214.5 145.2 215.7 144.0 216.4C142.7 217.1 140.7 217.8 138.3 218.4C136.0 218.9 133.0 219.4 129.9 219.6C126.9 219.9 123.3 220.1 120.0 220.1C116.7 220.0 113.1 219.9 110.1 219.6C107.0 219.2 104.0 218.8 101.7 218.2C99.3 217.7 97.3 216.9 96.1 216.2C94.8 215.5 94.1 214.7 94.1 213.9C94.1 213.1 94.8 212.3 96.0 211.6C97.3 210.9 99.3 210.2 101.6 209.6C104.0 209.1 107.0 208.6 110.0 208.4C113.1 208.1 116.6 207.9 119.9 207.9C123.2 207.9 126.8 208.1 129.8 208.4C132.9 208.7 135.9 209.2 138.3 209.7C140.6 210.3 142.6 211.0 143.9 211.7C145.2 212.4 145.6 213.6 145.9 214.0C146.3 214.4 146.3 213.7 145.9 214.1Z"/><path class="ink" d="M145.9 214.0C145.5 214.3 145.1 215.6 143.9 216.3C142.6 217.0 140.6 217.7 138.3 218.2C135.9 218.8 132.9 219.2 129.9 219.5C126.8 219.8 123.3 220.0 120.0 220.0C116.7 220.0 113.2 219.8 110.1 219.5C107.1 219.2 104.1 218.7 101.7 218.2C99.4 217.6 97.4 216.9 96.1 216.2C94.8 215.5 94.1 214.6 94.1 213.9C94.1 213.1 94.7 212.3 96.0 211.5C97.2 210.8 99.2 210.1 101.5 209.6C103.9 209.1 106.9 208.6 109.9 208.3C112.9 208.1 116.5 207.9 119.8 207.9C123.1 207.9 126.7 208.1 129.8 208.4C132.8 208.8 135.9 209.3 138.3 209.8C140.6 210.4 142.7 211.1 144.0 211.8C145.3 212.5 145.7 213.8 146.1 214.2C146.4 214.5 146.2 213.6 145.9 214.0Z"/></svg>"""

        /** A payment code's usual names for Alipay and WeChat Pay, lowercased without spaces (the app's SupportEditor). */
        private val ALIPAY_NAMES = setOf("alipay", "支付宝", "支付寶", "アリペイ", "알리페이")
        private val WECHAT_PAY_NAMES = setOf("wechatpay", "weixinpay", "微信支付", "微信收款", "ウィーチャットペイ", "위챗페이")

        /** How many cards a list shows at first, and how many more each "show more" adds. */
        const val PAGE = 48

        /** How many icons of each kind a library's page shows at a time, and the longest name one is given there. */
        const val ICONS_PAGE = 240
        private const val ICON_NAME_MAX = 255

        /** How many wishes or feedback an author's page shows at a time. */
        const val REQUESTS = 100

        /** Reviews on a library's page (the rest on the page of them all). */
        const val SHOWN_REVIEWS = 3

        /** What a review can be reported or removed for, in the app's order (as the server takes them). */
        val REVIEW_REASONS = listOf("spam", "inappropriate", "other")

        /**
         * How the catalog ranks by rating (the app's ratingScore): the lower bound of the Wilson score interval (95 %) of
         * the share recommending it, so that two people recommending a library don't rank it above one a hundred recommend
         * and two don't.
         */
        fun ratingScore(up: Int, down: Int): Double {
            val n = (up + down).toDouble()
            if (n <= 0) return 0.0
            val z = 1.96
            val p = up / n
            return (p + z * z / (2 * n) - z * Math.sqrt((p * (1 - p) + z * z / (4 * n)) / n)) / (1 + z * z / n)
        }

        /** The overview's periods (days); 30 unless asked. */
        val ADMIN_DAYS = listOf(7, 30, 90, 365)

        /** Lines of the admins' log a page. */
        const val ADMIN_LOG_PAGE = 100

        /** Stands in for a name while its sentence is escaped (a private-use character: no text holds it). */
        private const val MARK = "\uE000"

        /** The author's Alipay payment code (its QR Code's text) and EVM wallet address: the app's (Author.kt), for [donate]. */
        private const val AUTHOR_ALIPAY = "https://qr.alipay.com/fkx10965yoxqgumgshyyyda"
        private const val AUTHOR_EVM = "0x065DD4B7409FCFC466373ed2E3b693a6262d0D0E"

        /** The site's icon: HomeTint's mark on its plate (the scheme's primary container), light or dark as the system. */
        const val FAVICON = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108"><style>rect{fill:#141413}path{fill:#faf9f5}@media (prefers-color-scheme:dark){rect{fill:#faf9f5}path{fill:#141413}}</style><rect width="108" height="108" rx="30"/><path fill-rule="evenodd" d="M40,34 H45 A6,6 0 0 1 51,40 V45 A6,6 0 0 1 45,51 H40 A6,6 0 0 1 34,45 V40 A6,6 0 0 1 40,34 Z M40,36.5 H45 A3.5,3.5 0 0 1 48.5,40 V45 A3.5,3.5 0 0 1 45,48.5 H40 A3.5,3.5 0 0 1 36.5,45 V40 A3.5,3.5 0 0 1 40,36.5 Z M63,34 H68 A6,6 0 0 1 74,40 V45 A6,6 0 0 1 68,51 H63 A6,6 0 0 1 57,45 V40 A6,6 0 0 1 63,34 Z M40,57 H45 A6,6 0 0 1 51,63 V68 A6,6 0 0 1 45,74 H40 A6,6 0 0 1 34,68 V63 A6,6 0 0 1 40,57 Z M63,57 H68 A6,6 0 0 1 74,63 V68 A6,6 0 0 1 68,74 H63 A6,6 0 0 1 57,68 V63 A6,6 0 0 1 63,57 Z"/></svg>"""

        /** A download's file name: the library's name, kept to letters, digits and a few marks. */
        fun fileName(l: Library): String =
            l.name.map { if (it.isLetterOrDigit() || it in " -_().") it else '_' }.joinToString("").trim().take(80).ifEmpty { "library" } + ".zip"

        fun size(bytes: Long): String = when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0)
        }

        /** A count of bytes up to terabytes (the admins' pages). */
        fun bytes(n: Long): String = when {
            n < 1L shl 30 -> size(n)
            n < 1L shl 40 -> String.format(Locale.ROOT, "%.1f GB", n / (1L shl 30).toDouble())
            else -> String.format(Locale.ROOT, "%.1f TB", n / (1L shl 40).toDouble())
        }

        private fun host(url: String) = runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.").orEmpty()

        private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

        /** The text for an error code of the API, as the app words it. */
        fun errorKey(code: String): String = when (code) {
            "signed_out" -> "err_signed_out"
            "no_license" -> "err_no_license"
            "no_info", "no_name" -> "err_incomplete"
            "no_icons" -> "import_no_icons"
            "unsafe_paths" -> "unsafe_zip"
            "not_a_zip" -> "import_failed"
            "too_large" -> "err_too_large"
            "quota" -> "err_quota"
            "rate_limited" -> "err_rate_limited"
            "duplicate" -> "err_duplicate"
            "not_owner" -> "err_not_owner"
            "not_found" -> "err_not_found"
            "version_not_higher" -> "srv_version_not_higher"
            "private_used_up" -> "err_private_used_up"
            "account_deleting" -> "srv_account_deleting"
            "bad_token", "bad_origin", "already_banned", "not_pending" -> "srv_try_again"
            "banned" -> "err_banned"
            "note_required" -> "srv_note_required"
            "admin_reauth" -> "err_admin_reauth"
            "taken_down" -> "err_taken_down"
            "already_appealed" -> "err_already_appealed"
            "appeal_closed" -> "mod_appeal_closed"
            "region_unsupported" -> "err_region_unsupported"
            "repo_not_found" -> "err_repo_not_found"
            "repo_not_yours" -> "err_repo_not_yours"
            "repo_private" -> "err_repo_private"
            "repo_linked" -> "err_repo_linked"
            "no_release" -> "err_no_release"
            "no_library_asset" -> "err_no_library_asset"
            "github_unavailable" -> "err_github_unavailable"
            "bad_email" -> "err_bad_email"
            "bad_contact" -> "contact_invalid"
            "bad_link" -> "community_source_invalid"
            "bad_image" -> "srv_avatar_bad_image"
            "avatar_locked" -> "srv_avatar_locked"
            "self" -> "err_self"
            "own_library" -> "err_own_library"
            "owner" -> "err_owner"
            "not_downloaded" -> "err_not_downloaded"
            "already_admin" -> "err_already_admin"
            "too_long" -> "err_too_long"
            else -> "err_server"
        }
    }
}
