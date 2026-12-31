// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import androidx.annotation.WorkerThread
import java.io.IOException
import java.util.Locale
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.Limits
import moe.shiomi.hometint.format.LocalText
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str

/**
 * The wishing well (docs/COMMUNITY.md): a user wishes for an app's icon in someone's community library and sees what
 * becomes of it; the library's author sees which apps were wished for and how often (never by whom), and answers.
 * Everything from the server is checked and cleaned here, as in [Community].
 */
object Wishes {
    /** The longest app name a wish takes (the server's limit). */
    const val NAME_MAX = 60
    /** The longest reason for declining a wish, or feedback (the server's limit). */
    const val REASON_MAX = 200
    private const val MAX = 500
    private val ID = Regex("[0-9A-Za-z_-]{1,64}")

    enum class Status(val code: String) {
        WAITING("waiting"), PLANNED("planned"), GRANTED("granted"), DECLINED("declined"), REMOVED("removed");

        val open: Boolean get() = this == WAITING || this == PLANNED

        companion object {
            /** (One this version doesn't know yet: still waiting, as far as it can tell.) */
            fun of(code: String) = entries.firstOrNull { it.code == code } ?: WAITING
        }
    }

    /** What is new since the user last looked: wishes [granted] (the latest one's app: [name]), received ([new]), and apps to [confirm]. */
    class News(val granted: Int, val name: String, val new: Int, val confirm: Int)

    /** A wish the user made: for [name] ([app]: its package, "" when only the name was given) in [library]; [listed]: it can be opened. */
    data class Wish(
        val id: String, val library: String, private val libraryName: String, private val translations: Map<String, LocalText>, val listed: Boolean,
        val name: String, val app: String, val at: Long, val status: Status, val version: String, val new: Boolean,
        /** Why its author declined it ("": they didn't say). */
        val reason: String = "",
    ) {
        fun libraryTitle(locale: Locale): String = titleOf(libraryName, translations, locale)
    }

    /** One of a library's icons: its address, and whether it is a Monet one. */
    data class Icon(val url: String, val mono: Boolean)

    /**
     * What to say before a wish is made: the library has the app already ([has]; [exact]: that very package, else a guess
     * from the name; its [icons]); the user's own wish still open for it ([mine]); its author doesn't plan it ([declined]);
     * [others]: libraries that have it, id to name.
     */
    class Check(val has: String?, val exact: Boolean, val icons: List<Icon>, val mine: Wish?, val declined: Boolean, val others: List<Pair<String, String>>)

    /**
     * The wishes library [library] received, for its author: [open] ones for [apps] apps, [granted], [recent] (the last 30
     * days), [new] since they last looked, [confirm] apps the last version may have brought; [on]: it takes wishes.
     */
    class Pool(
        val library: String, private val name: String, private val translations: Map<String, LocalText>, val version: String, val on: Boolean, val open: Int, val apps: Int, val granted: Int, val recent: Int,
        val new: Int, val confirm: Int, val rows: List<Row> = emptyList(), val changed: Int = 0, val undo: String? = null,
    ) {
        fun title(locale: Locale): String = titleOf(name, translations, locale)
    }

    /** An app wished for by [count] people, last on [day]; [id] names the row in an answer. [maybe]: a version that may have it. */
    data class Row(
        val id: String, val name: String, val app: String, val status: Status, val count: Int, val day: Long, val version: String, val has: Boolean,
        val icons: List<Icon>, val maybe: Maybe?, val reason: String = "",
    )

    /** Version [version] has [app], which is the app wished for ([exact]), or may be by its name. */
    data class Maybe(val version: String, val app: String, val exact: Boolean)

    // ---- what the server says ----------------------------------------------------------------------------------------

    private fun count(o: Map<String, Any?>, key: String) = o.int(key).coerceAtLeast(0)

    private fun pkg(s: String) = s.takeIf { Safe.isPackage(it) }.orEmpty()

    internal fun news(o: Map<String, Any?>?): News? =
        o?.let { News(count(it, "granted"), Safe.text(it.str("name"), NAME_MAX), count(it, "new"), count(it, "confirm")) }

    internal fun wish(o: Map<String, Any?>?): Wish? {
        if (o == null) return null
        return Wish(
            id = o.str("id").takeIf { ID.matches(it) } ?: return null,
            library = o.str("library").takeIf(Community::isId) ?: return null,
            libraryName = Safe.text(o.str("libraryName"), Limits.NAME_MAX),
            translations = LibraryInfo.translations(o["translations"].asObject()),
            listed = o.bool("listed"),
            name = Safe.text(o.str("name"), NAME_MAX).ifEmpty { return null },
            app = pkg(o.str("package")), at = o.long("at").coerceAtLeast(0), status = Status.of(o.str("status")),
            version = Safe.text(o.str("version"), Limits.VERSION_MAX), new = o.bool("new"), reason = Safe.text(o.str("reason"), REASON_MAX),
        )
    }

    internal fun icons(source: String, o: Map<String, Any?>): List<Icon> = o.list("icons").take(4).mapNotNull { v ->
        val i = v.asObject() ?: return@mapNotNull null
        Community.fileUrl(source, i.str("url"))?.let { Icon(it, i.str("kind") == "mono") }
    }

    internal fun check(source: String, o: Map<String, Any?>): Check {
        val has = o.obj("has")
        return Check(
            has = has?.let { pkg(it.str("package")) }?.ifEmpty { null }, exact = has?.bool("exact") == true, icons = has?.let { icons(source, it) }.orEmpty(),
            mine = wish(o.obj("mine")), declined = o.bool("declined"),
            others = o.list("others").take(5).mapNotNull { v ->
                val l = v.asObject() ?: return@mapNotNull null
                val name = Safe.text(l.str("name"), Limits.NAME_MAX).ifEmpty { return@mapNotNull null }
                l.str("id").takeIf(Community::isId)?.let { it to name }
            },
        )
    }

    /** A library's [name] in the user's language, where its author gave one. */
    internal fun titleOf(name: String, translations: Map<String, LocalText>, locale: Locale): String =
        Safe.pickLanguage(translations.keys, locale, name)?.let { translations[it]?.name } ?: name

    internal fun pool(source: String, o: Map<String, Any?>?): Pool? {
        if (o == null) return null
        return Pool(
            library = o.str("library").takeIf(Community::isId) ?: return null, name = Safe.text(o.str("libraryName"), Limits.NAME_MAX),
            translations = LibraryInfo.translations(o["translations"].asObject()),
            version = Safe.text(o.str("version"), Limits.VERSION_MAX), on = o.bool("on"), open = count(o, "open"), apps = count(o, "apps"),
            granted = count(o, "granted"), recent = count(o, "recent"), new = count(o, "new"), confirm = count(o, "confirm"),
            rows = o.list("wishes").take(MAX).mapNotNull { row(source, it.asObject()) }.distinctBy { it.id },
            changed = count(o, "changed"), undo = o.str("undo").takeIf { ID.matches(it) },
        )
    }

    private fun row(source: String, o: Map<String, Any?>?): Row? {
        if (o == null) return null
        return Row(
            id = o.str("app").takeIf { ID.matches(it) } ?: return null, name = Safe.text(o.str("name"), NAME_MAX).ifEmpty { return null },
            app = pkg(o.str("package")), status = Status.of(o.str("status")), count = count(o, "count"), day = o.long("day").coerceAtLeast(0),
            version = Safe.text(o.str("version"), Limits.VERSION_MAX), has = o.bool("has"), icons = icons(source, o),
            maybe = o.obj("maybe")?.let { Maybe(Safe.text(it.str("version"), Limits.VERSION_MAX), pkg(it.str("package")), it.bool("exact")) },
            reason = Safe.text(o.str("reason"), REASON_MAX),
        )
    }

    // ---- asking it ---------------------------------------------------------------------------------------------------

    private fun send(ctx: Context, source: String, method: String, path: String, body: Map<String, Any?>? = null) =
        Community.authed(ctx, source, method, "api/v1/$path", body?.let { Json.write(it).toByteArray() })

    private fun <T : Any> T?.orBad(): T = this ?: throw IOException("bad answer")

    private fun library(id: String): String {
        require(Community.isId(id))
        return "libraries/$id/wishes"
    }

    private fun wished(name: String, app: String) = mapOf("name" to name) + if (app.isEmpty()) emptyMap() else mapOf("package" to app)

    /** Library [e] takes wishes of [login] (null: not signed in): listed for everyone, and not their own. */
    fun takes(e: Community.Entry, login: String?) =
        e.wishes == true && !e.private && !e.hidden && (login == null || !e.owner.equals(login, ignoreCase = true))

    /** The user's wishes, newest first. */
    @WorkerThread
    fun mine(ctx: Context, source: String): List<Wish> =
        send(ctx, source, "GET", "me/wishes").list("wishes").take(MAX * 4).mapNotNull { wish(it.asObject()) }.distinctBy { it.id }

    /** The user's libraries that others can wish to, without the wishes ([Pool.rows]). */
    @WorkerThread
    fun pools(ctx: Context, source: String): List<Pool> =
        send(ctx, source, "GET", "me/pools").list("pools").take(MAX).mapNotNull { pool(source, it.asObject()) }.distinctBy { it.library }

    /** The user has seen which wishes came true, or ([received]) what was wished for in their libraries. */
    @WorkerThread
    fun seen(ctx: Context, source: String, received: Boolean) {
        send(ctx, source, "POST", if (received) "me/pools/seen" else "me/wishes/seen")
    }

    @WorkerThread
    fun check(ctx: Context, source: String, library: String, name: String, app: String): Check =
        check(source, send(ctx, source, "POST", library(library) + "/check", wished(name, app)))

    @WorkerThread
    fun make(ctx: Context, source: String, library: String, name: String, app: String): Wish =
        wish(send(ctx, source, "POST", library(library), wished(name, app)).obj("wish")).orBad()

    @WorkerThread
    fun withdraw(ctx: Context, source: String, id: String) {
        require(ID.matches(id))
        send(ctx, source, "DELETE", "me/wishes/$id")
    }

    /** Takes [withdraw] back (for a few minutes). */
    @WorkerThread
    fun restore(ctx: Context, source: String, id: String) {
        require(ID.matches(id))
        send(ctx, source, "PUT", "me/wishes/$id")
    }

    @WorkerThread
    fun pool(ctx: Context, source: String, library: String): Pool = pool(source, send(ctx, source, "GET", library(library))).orBad()

    @WorkerThread
    fun take(ctx: Context, source: String, library: String, on: Boolean): Pool = pool(source, send(ctx, source, "PUT", library(library), mapOf("on" to on))).orBad()

    /** Answers wishes: a row's id to "grant", "plan", "decline" ([reason]: why), "reopen", "delete" or "keep" (it didn't come true yet). */
    @WorkerThread
    fun answer(ctx: Context, source: String, library: String, changes: Map<String, String>, reason: String = ""): Pool =
        pool(source, send(ctx, source, "POST", library(library) + "/answer",
            mapOf("changes" to changes.map { (app, action) -> mapOf("app" to app, "action" to action) }) + why(reason))).orBad()

    internal fun why(reason: String) = Safe.text(reason, REASON_MAX).trim().let { if (it.isEmpty()) emptyMap() else mapOf("reason" to it) }

    /** Reports what the author said when they declined the user's wish [id]. */
    @WorkerThread
    fun reportReason(ctx: Context, source: String, id: String, reason: String, note: String) {
        require(ID.matches(id))
        send(ctx, source, "POST", "me/wishes/$id/report", mapOf("reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true)))
    }

    @WorkerThread
    fun undo(ctx: Context, source: String, library: String, undo: String): Pool =
        pool(source, send(ctx, source, "POST", library(library) + "/answer", mapOf("undo" to undo))).orBad()

    @WorkerThread
    fun report(ctx: Context, source: String, library: String, row: String, reason: String, note: String): Pool =
        pool(source, send(ctx, source, "POST", library(library) + "/report",
            mapOf("app" to row, "reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true)))).orBad()

    // ---- the apps on this device -------------------------------------------------------------------------------------

    /** An app here a wish could be for. */
    data class App(val label: String, val pkg: String)

    private fun key(s: String) = s.filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)

    /** Up to [max] of [apps] that [typed] may mean: names that begin with it first, then those with it in their name, then in their package. */
    fun suggest(typed: String, apps: List<App>, max: Int = 6): List<App> {
        val q = key(typed)
        if (q.isEmpty()) return emptyList()
        fun rank(a: App): Int {
            val name = key(a.label)
            return when {
                name == q -> 0
                name.startsWith(q) -> 1
                q in name -> 2
                q.length >= 3 && a.pkg.contains(typed.trim(), ignoreCase = true) -> 3
                else -> 4
            }
        }
        return apps.distinctBy { it.pkg }.map { it to rank(it) }.filter { it.second < 4 }.sortedBy { it.second }.take(max).map { it.first }
    }

    /** The package of the app typed as [name]: the one app here called just that ("" when there is none, or several). */
    fun packageOf(name: String, apps: List<App>): String {
        val q = key(name)
        return if (q.isEmpty()) "" else apps.filter { key(it.label) == q }.distinctBy { it.pkg }.singleOrNull()?.pkg.orEmpty()
    }
}
