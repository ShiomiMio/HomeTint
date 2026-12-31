// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import androidx.core.content.edit
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.format.Safe
import org.json.JSONObject

/**
 * What was typed and chosen in the form for an icon pack (ui/PackEditActivity.kt) or for a library's info
 * (ui/CreateLibraryActivity.kt) and nothing was made of yet: kept when the form is left, there again when it is next
 * opened. A draft holds only what differs from what the form starts with (its record, or what a new one starts with),
 * and which state of the record that was ([stateOf]): a record changed since then is shown as it is, and the draft goes.
 * Read back, everything passes the checks of a record. Kept in preferences of their own, which are in no backup and no log.
 */
internal object Drafts {
    private const val PACK = "pack:"
    private const val LIBRARY = "library:"

    /** The forms left last whose drafts are kept. */
    private const val KEPT = 20

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("form_drafts", Context.MODE_PRIVATE)

    /** The form for pack [pkg] (null: for a new one). */
    fun packKey(pkg: String?): String = PACK + pkg.orEmpty()

    /** The form for a new version of library [id] (null: for a new library). */
    fun libraryKey(id: String?): String = LIBRARY + id.orEmpty()

    // ---- icon packs --------------------------------------------------------------------------------------------------

    /**
     * What pack [r]'s record says, in short, as far as its form shows it ("": a new pack). Its version isn't part of it: a
     * pack that follows HomeTint's icons gets a new one by itself, with everything typed for it as it was.
     */
    fun stateOf(r: Record?): String = if (r == null) "" else digest(IconPackExport.json(r.copy(versionCode = 0, hidden = false, icons = 0,
        stamp = "", at = 0, signer = null, missing = 0, savedVersion = 0, neverInstalled = false, refused = false)))

    /** What form [now] has that it didn't start with ([start]), for [keep]; null: nothing. */
    fun changed(start: Record, now: Record): String? = changes(IconPackExport.json(start), IconPackExport.json(now))

    /** [start] with the draft of form [key] over it; null when there is none, or none for this [state] of its record. */
    fun pack(ctx: Context, key: String, start: Record, state: String): Record? {
        val typed = read(ctx, key, state) ?: return null
        val o = IconPackExport.json(start)
        typed.keys().forEach { o.put(it, typed.get(it)) }
        // (A record without a name is called by its package; a form left without one has none.)
        val r = IconPackExport.record(ctx, o)
            ?.copy(name = if (typed.has("name")) Safe.text(typed.optString("name"), LibraryRef.NAME_MAX) else start.name, versionCode = start.versionCode)
        // (Nothing left of it once checked, or it is what the form starts with by now.)
        return r?.takeIf { changed(start, it) != null } ?: null.also { drop(ctx, key) }
    }

    /** The drafts of packs that have no record any more, or another than they were typed for, go. [records]: every one there is. */
    @Synchronized
    fun prune(ctx: Context, records: List<Record>) {
        val drafts = prefs(ctx).all.filterKeys { it.startsWith(PACK) && it != packKey(null) }
        if (drafts.isEmpty()) return
        // (Of a pack installed and being installed again the first one counts, as in its form.)
        val states = records.distinctBy { it.pkg }.associate { packKey(it.pkg) to stateOf(it) }
        prefs(ctx).edit { drafts.forEach { (key, v) -> if (states[key] == null || parse(v)?.optString("of") != states[key]) remove(key) } }
    }

    /** The pictures of payment codes the packs' drafts name (PackSupport.prune keeps them). */
    fun codes(ctx: Context): Set<String> = prefs(ctx).all.filterKeys { it.startsWith(PACK) }.values.flatMapTo(HashSet()) { v ->
        val support = parse(parse(v)?.optString("typed"))?.optJSONArray("sup") ?: return@flatMapTo emptyList()
        (0 until support.length()).mapNotNull { support.optJSONObject(it)?.optString("v") }
    }

    // ---- libraries ---------------------------------------------------------------------------------------------------

    /** A library's info in the order its form has it, each with a record's check of it. */
    private val INFO = listOf<Pair<String, (String) -> String>>(
        "name" to { Safe.text(it, LibraryRef.NAME_MAX) },
        "author" to { Safe.text(it, LibraryRef.AUTHOR_MAX) },
        "desc" to { Safe.text(it, LibraryRef.DESCRIPTION_MAX, multiline = true) },
        "version" to { Safe.text(it, LibraryRef.VERSION_MAX) },
        "license" to { Safe.text(it, LibraryRef.LICENSE_MAX) },
        "home" to { Safe.https(it).orEmpty() },
        "shape" to { ColorShape.of(it).id },
    )

    private fun json(info: List<String>) = JSONObject().apply { INFO.forEachIndexed { i, (key, check) -> put(key, check(info[i])) } }

    /** As for a pack: what library [lib]'s record says of its info ("": a new library). */
    fun stateOf(lib: LibraryRef?): String = if (lib == null) "" else
        digest(json(listOf(lib.name, lib.author, lib.description, lib.version, lib.license, lib.homepage.orEmpty(), lib.shape.id)))

    /** As for a pack, with the info in its order: name, author, description, version, licence, homepage, shape (its id). */
    fun changed(start: List<String>, now: List<String>): String? = changes(json(start), json(now))

    /** As [pack]. */
    fun library(ctx: Context, key: String, start: List<String>, state: String): List<String>? {
        val typed = read(ctx, key, state) ?: return null
        return INFO.mapIndexed { i, (name, check) -> if (typed.has(name)) check(typed.optString(name)) else start[i] }
            .takeIf { changed(start, it) != null } ?: null.also { drop(ctx, key) }
    }

    // ---- keeping them ------------------------------------------------------------------------------------------------

    /** Keeps what [changed] gave as the draft of form [key], whose record was in [state]; null: it has none any more. */
    @Synchronized
    fun keep(ctx: Context, key: String, state: String, typed: String?) {
        if (typed == null) return drop(ctx, key)
        val prefs = prefs(ctx)
        val old = (prefs.all - key).entries.map { it.key to (parse(it.value)?.optLong("at") ?: 0L) }.sortedByDescending { it.second }.drop(KEPT - 1)
        prefs.edit {
            old.forEach { remove(it.first) }
            putString(key, JSONObject().put("at", System.currentTimeMillis()).put("of", state).put("typed", typed).toString())
        }
    }

    fun drop(ctx: Context, key: String) = prefs(ctx).edit { remove(key) }

    /** The draft of each form that something is being made of now: it isn't brought back meanwhile. */
    private val beingMade = ConcurrentHashMap<String, String>()

    /**
     * A new pack or a library is being made of what form [key] holds ([keep]'s [state] and [typed]). What this returns is
     * told how that ended: once it is made, the draft goes. Should making it fail or be given up, or HomeTint end before,
     * the draft is still there.
     */
    fun making(ctx: Context, key: String, state: String, typed: String?): (Boolean) -> Unit {
        if (typed == null) return {}
        val app = ctx.applicationContext
        // (As it is now: the one the form was filled in from may hold more, what a new one starts with by now.)
        keep(app, key, state, typed)
        val draft = prefs(app).getString(key, null) ?: return {}
        beingMade[key] = draft
        return { made ->
            beingMade.remove(key, draft)
            // (What was typed for another one meanwhile stays.)
            if (made && prefs(app).getString(key, null) == draft) drop(app, key)
        }
    }

    /** Drops the draft of form [key]; what [putBack] takes for an Undo (null: there was none). */
    fun take(ctx: Context, key: String): String? = prefs(ctx).getString(key, null)?.also { drop(ctx, key) }

    fun putBack(ctx: Context, key: String, draft: String?) {
        if (draft != null && !prefs(ctx).contains(key)) prefs(ctx).edit { putString(key, draft) }
    }

    /** What was typed in form [key]; null when nothing is kept, or for another [state] of its record (dropped then). */
    private fun read(ctx: Context, key: String, state: String): JSONObject? {
        val draft = prefs(ctx).getString(key, null) ?: return null
        if (draft == beingMade[key]) return null
        return parse(draft)?.takeIf { it.optString("of") == state }?.let { parse(it.optString("typed")) } ?: null.also { drop(ctx, key) }
    }

    private fun parse(v: Any?): JSONObject? = (v as? String)?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** The entries of [now] that differ from [start]'s (one that is gone as "", which reads as none); null: none do. */
    private fun changes(start: JSONObject, now: JSONObject): String? {
        val out = JSONObject()
        for (key in (start.keys().asSequence() + now.keys().asSequence()).toSet()) {
            val v = now.opt(key)
            if (v?.toString() != start.opt(key)?.toString()) out.put(key, v ?: "")
        }
        return if (out.length() == 0) null else out.toString()
    }

    private fun digest(o: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(o.toString().toByteArray()).joinToString("") { "%02x".format(it) }
}
