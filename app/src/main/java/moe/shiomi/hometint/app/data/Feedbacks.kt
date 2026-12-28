// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.core.content.edit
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
 * Feedback on community libraries (docs/COMMUNITY.md): a user tells a library's author of a problem, with its icon for an
 * app or with the library, and sees what becomes of it; the author reads it (never who wrote it) and answers. Everything
 * from the server is checked and cleaned here, as in [Community].
 */
object Feedbacks {
    /** The longest text (the server's limit). */
    const val TEXT_MAX = 1000
    private const val NAME_MAX = 60
    private const val MAX = 500
    private val ID = Regex("[0-9A-Za-z_-]{1,64}")

    enum class Status(val code: String) {
        OPEN("open"), FIXED("fixed"), DECLINED("declined"), REMOVED("removed");

        companion object {
            fun of(code: String) = entries.firstOrNull { it.code == code } ?: OPEN
        }
    }

    /** What is new since the user last looked: feedback of theirs that was [fixed], feedback their libraries received ([new]), and what to [confirm]. */
    class News(val fixed: Int, val new: Int, val confirm: Int = 0)

    /** The app a feedback is about: its [name], and its package [pkg]. */
    data class App(val name: String, val pkg: String)

    /** Feedback the user wrote on [library]; [listed]: it can be opened. [version]: the one it was fixed in. */
    data class Mine(
        val id: String, val library: String, private val libraryName: String, private val translations: Map<String, LocalText>, val listed: Boolean,
        val text: String, val app: App?, val at: Long, val status: Status, val version: String, val new: Boolean,
        /** Why its author declined it ("": they didn't say). */
        val reason: String = "",
    ) {
        fun libraryTitle(locale: Locale): String = Wishes.titleOf(libraryName, translations, locale)
    }

    /** The feedback on the user's library [library]: [open] ones, [new] since they last looked, [confirm] ones a new version may have dealt with; [on]: it takes feedback. */
    class Inbox(
        val library: String, private val name: String, private val translations: Map<String, LocalText>, val on: Boolean, val open: Int, val new: Int,
        val rows: List<Row> = emptyList(), val confirm: Int = 0,
    ) {
        fun title(locale: Locale): String = Wishes.titleOf(name, translations, locale)
    }

    /** Feedback received on [day], about version [about] of the library; [icons]: the library's now for its [app]; [maybe]: a version whose icons for it are others. */
    data class Row(
        val id: String, val text: String, val app: App?, val day: Long, val about: String, val status: Status, val version: String, val icons: List<Wishes.Icon>,
        val maybe: String? = null, val reason: String = "",
    )

    // ---- what the server says ----------------------------------------------------------------------------------------

    private fun count(o: Map<String, Any?>, key: String) = o.int(key).coerceAtLeast(0)

    private fun app(o: Map<String, Any?>): App? {
        val pkg = o.str("package").takeIf { Safe.isPackage(it) } ?: return null
        return App(Safe.text(o.str("name"), NAME_MAX).ifEmpty { pkg }, pkg)
    }

    private fun text(o: Map<String, Any?>) = Safe.text(o.str("text"), TEXT_MAX, multiline = true).trim().ifEmpty { null }

    internal fun news(o: Map<String, Any?>?): News? = o?.let { News(count(it, "fixed"), count(it, "new"), count(it, "confirm")) }

    internal fun mine(o: Map<String, Any?>?): Mine? {
        if (o == null) return null
        return Mine(
            id = o.str("id").takeIf { ID.matches(it) } ?: return null,
            library = o.str("library").takeIf(Community::isId) ?: return null,
            libraryName = Safe.text(o.str("libraryName"), Limits.NAME_MAX),
            translations = LibraryInfo.translations(o["translations"].asObject()),
            listed = o.bool("listed"), text = text(o) ?: return null, app = app(o), at = o.long("at").coerceAtLeast(0),
            status = Status.of(o.str("status")), version = Safe.text(o.str("version"), Limits.VERSION_MAX), new = o.bool("new"),
            reason = Safe.text(o.str("reason"), Wishes.REASON_MAX),
        )
    }

    internal fun inbox(source: String, o: Map<String, Any?>?): Inbox? {
        if (o == null) return null
        return Inbox(
            library = o.str("library").takeIf(Community::isId) ?: return null, name = Safe.text(o.str("libraryName"), Limits.NAME_MAX),
            translations = LibraryInfo.translations(o["translations"].asObject()),
            on = o.bool("on"), open = count(o, "open"), new = count(o, "new"),
            rows = o.list("feedback").take(MAX).mapNotNull { row(source, it.asObject()) }.distinctBy { it.id }, confirm = count(o, "confirm"),
        )
    }

    private fun row(source: String, o: Map<String, Any?>?): Row? {
        if (o == null) return null
        return Row(
            id = o.str("id").takeIf { ID.matches(it) } ?: return null, text = text(o) ?: return null, app = app(o), day = o.long("day").coerceIn(0, 1_000_000),
            about = Safe.text(o.str("libraryVersion"), Limits.VERSION_MAX), status = Status.of(o.str("status")),
            version = Safe.text(o.str("version"), Limits.VERSION_MAX), icons = Wishes.icons(source, o),
            maybe = o.obj("maybe")?.let { Safe.text(it.str("version"), Limits.VERSION_MAX) }, reason = Safe.text(o.str("reason"), Wishes.REASON_MAX),
        )
    }

    // ---- asking it ---------------------------------------------------------------------------------------------------

    private fun send(ctx: Context, source: String, method: String, path: String, body: Map<String, Any?>? = null) =
        Community.authed(ctx, source, method, "api/v1/$path", body?.let { Json.write(it).toByteArray() })

    private fun <T : Any> T?.orBad(): T = this ?: throw IOException("bad answer")

    private fun library(id: String): String {
        require(Community.isId(id))
        return "libraries/$id/feedback"
    }

    private fun own(id: String): String {
        require(ID.matches(id))
        return "me/feedback/$id"
    }

    /** The user's feedback, newest first. */
    @WorkerThread
    fun mine(ctx: Context, source: String): List<Mine> =
        send(ctx, source, "GET", "me/feedback").list("feedback").take(MAX * 4).mapNotNull { mine(it.asObject()) }.distinctBy { it.id }

    /** The user's libraries that others can write feedback on, without what they wrote ([Inbox.rows]). */
    @WorkerThread
    fun inboxes(ctx: Context, source: String): List<Inbox> =
        send(ctx, source, "GET", "me/inboxes").list("inboxes").take(MAX).mapNotNull { inbox(source, it.asObject()) }.distinctBy { it.library }

    /** The user has seen what was fixed, or ([received]) what was written on their libraries. */
    @WorkerThread
    fun seen(ctx: Context, source: String, received: Boolean) {
        send(ctx, source, "POST", if (received) "me/inboxes/seen" else "me/feedback/seen")
    }

    @WorkerThread
    fun write(ctx: Context, source: String, library: String, text: String, app: App?): Mine =
        mine(send(ctx, source, "POST", library(library), mapOf("text" to text) + if (app == null) emptyMap() else mapOf("package" to app.pkg, "name" to app.name)).obj("feedback")).orBad()

    @WorkerThread
    fun withdraw(ctx: Context, source: String, id: String) {
        send(ctx, source, "DELETE", own(id))
    }

    /** Takes [withdraw] back (for a few minutes). */
    @WorkerThread
    fun restore(ctx: Context, source: String, id: String) {
        send(ctx, source, "PUT", own(id))
    }

    @WorkerThread
    fun inbox(ctx: Context, source: String, library: String): Inbox = inbox(source, send(ctx, source, "GET", library(library))).orBad()

    @WorkerThread
    fun take(ctx: Context, source: String, library: String, on: Boolean): Inbox = inbox(source, send(ctx, source, "PUT", library(library), mapOf("on" to on))).orBad()

    /** Answers feedback [ids]: "fix", "decline" ([reason]: why), "reopen", "delete", "keep" (not fixed yet), or "undo" for the answer before. */
    @WorkerThread
    fun answer(ctx: Context, source: String, library: String, ids: List<String>, action: String, reason: String = ""): Inbox =
        inbox(source, send(ctx, source, "POST", library(library) + "/answer", mapOf("ids" to ids, "action" to action) + Wishes.why(reason))).orBad()

    /** Reports what the author said when they declined the user's feedback [id]. */
    @WorkerThread
    fun reportReason(ctx: Context, source: String, id: String, reason: String, note: String) {
        send(ctx, source, "POST", own(id) + "/report", mapOf("reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true)))
    }

    // ---- what is being written ---------------------------------------------------------------------------------------

    /** What was typed about a library and not sent yet: kept until it is (or cleared), the last [DRAFTS] libraries' of them. */
    class Draft(val text: String, val app: App?)

    private const val DRAFTS = 20

    private fun drafts(ctx: Context) = ctx.getSharedPreferences("feedback_drafts", Context.MODE_PRIVATE)

    fun draft(ctx: Context, source: String, library: String): Draft? {
        val o = drafts(ctx).getString("$source$library", null)?.let { Json.obj(it.toByteArray()) } ?: return null
        return Draft(o.str("text"), app(o))
    }

    fun keepDraft(ctx: Context, source: String, library: String, text: String, app: App?) {
        val prefs = drafts(ctx)
        val key = "$source$library"
        if (text.isBlank()) return prefs.edit { remove(key) }
        val old = (prefs.all - key).entries.map { it.key to (it.value as? String)?.let { v -> Json.obj(v.toByteArray()) }?.long("at") }.sortedByDescending { it.second ?: 0L }.drop(DRAFTS - 1)
        prefs.edit {
            old.forEach { remove(it.first) }
            putString(key, Json.write(mapOf("text" to text, "at" to System.currentTimeMillis()) + if (app == null) emptyMap() else mapOf("package" to app.pkg, "name" to app.name)))
        }
    }

    @WorkerThread
    fun report(ctx: Context, source: String, library: String, id: String, reason: String, note: String): Inbox =
        inbox(source, send(ctx, source, "POST", library(library) + "/report",
            mapOf("id" to id, "reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true)))).orBad()
}
