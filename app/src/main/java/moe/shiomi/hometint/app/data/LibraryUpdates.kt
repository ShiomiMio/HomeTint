// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableIntStateOf
import java.io.File
import java.io.IOException
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.format.Versions
import org.json.JSONArray
import org.json.JSONObject

/**
 * Updates of libraries from a community catalog: which are offered, which install by themselves (LibraryRef.autoUpdate,
 * off until the user switches it on), and the ones that did, so the start page can say so, show what changed and undo
 * it. Checked once a day in the background (LibraryUpdateJob) and when the community page opens; nothing is shown
 * outside HomeTint (no notifications).
 */
object LibraryUpdates {
    private const val TAG = "HomeTint"
    /** How long an update installed by itself is shown, and its earlier version kept for its Undo. */
    internal const val KEEP_MS = 3L * 24 * 3600 * 1000
    private const val MAX_RECORDS = 20

    /** What to do about a newer version [available] of a library. */
    enum class Offer { NONE, SHOW, INSTALL }

    /**
     * [lib] and a version [available] in its catalog: nothing when it isn't newer or the user ignored that version; else
     * installed by itself when the library is set to, otherwise offered.
     */
    fun decide(lib: LibraryRef, available: String): Offer {
        if (available.isEmpty() || available == lib.ignored) return Offer.NONE
        val c = Versions.compare(available, lib.version)
        val newer = if (c != null) c > 0 else available != lib.version
        return when {
            !newer -> Offer.NONE
            lib.autoUpdate && lib.community != null -> Offer.INSTALL
            else -> Offer.SHOW
        }
    }

    // ---- updates installed by themselves --------------------------------------------------------------------------

    /**
     * Library [lib] updated by itself from [from] to [to] at [at]; [undo] puts back what it replaced. [seen]: its changes
     * were looked at, so the start page no longer shows it.
     */
    class Record(val lib: String, val from: String, val to: String, val at: Long, val undo: Libraries.UpdateUndo, val seen: Boolean = false)

    /** Bumped when the records change (Compose reads it). */
    val tick = mutableIntStateOf(0)

    /** An update undone on the changes page, for the page it returns to to say so (cleared once said). */
    val undone = androidx.compose.runtime.mutableStateOf<String?>(null)
    private val main = Handler(Looper.getMainLooper())

    private fun file(ctx: Context) = File(ctx.filesDir, "library_updates.json")

    /**
     * The records file is there but can't be read (nor its previous copy): no update is listed, nothing is saved over it
     * (the updates' Undo would be lost), and nothing is cleaned up ([heldFiles] can't say what they need).
     */
    @Volatile
    var recordsUnreadable = false
        private set

    /** The records file's content ({} when there is none yet), or null when it can't be read. */
    private fun load(ctx: Context): JSONObject? {
        val r = Durable.read(file(ctx)) { JSONObject(String(it, Charsets.UTF_8)) }
        recordsUnreadable = r is Durable.Read.Unreadable
        return when (r) {
            is Durable.Read.Ok -> r.value
            Durable.Read.Missing -> JSONObject()
            Durable.Read.Unreadable -> null
        }
    }

    /** The records still kept (newest first). */
    @Synchronized
    fun records(ctx: Context): List<Record> {
        val now = System.currentTimeMillis()
        // (One from the future stays: the clock was set back since, and its Undo still needs its icons.)
        return read(ctx).filter { now - it.at <= KEEP_MS }
    }

    private fun read(ctx: Context): List<Record> = runCatching {
        val a = load(ctx)?.optJSONArray("auto") ?: return emptyList()
        (0 until minOf(a.length(), MAX_RECORDS)).mapNotNull { i -> a.optJSONObject(i)?.let(::recordFrom) }
    }.getOrElse { emptyList() }

    /** Saves [list]; throws when that fails, or when the file there can't be read (its records would be lost). */
    @Synchronized
    private fun write(ctx: Context, list: List<Record>) {
        // (The list was read as empty then: written, it would take every record with it.)
        if (load(ctx) == null) throw IOException("library update records can't be read")
        val json = JSONObject().put("auto", JSONArray().apply { list.take(MAX_RECORDS).forEach { put(recordJson(it)) } }).toString()
        Durable.writeKeepingPrevious(file(ctx), json.toByteArray())
        main.post { tick.intValue++ }
    }

    /** [block] (which saves the records), never throwing: false when it failed (logged). */
    private inline fun saving(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (t: Throwable) {
        Log.w(TAG, "library update records not saved", t)
        false
    }

    /**
     * Adds [r], in place of an earlier record of the same library: one not looked at yet is merged into it (its Undo goes
     * back to before the first, and "from" says that version); one already looked at just makes way.
     */
    @Synchronized
    fun add(ctx: Context, r: Record) {
        val old = records(ctx)
        val earlier = old.firstOrNull { it.lib == r.lib && !it.seen }
        val merged = if (earlier == null) r else Record(r.lib, earlier.from, r.to, r.at, Libraries.UpdateUndo(
            // (What the user changed between the two stays theirs.)
            Libraries.restored(r.undo.lib, earlier.undo.lib, earlier.undo.after), earlier.undo.icons, combine(earlier.undo.rules, r.undo.rules), combine(earlier.undo.colorRules, r.undo.colorRules),
            extras = earlier.undo.extras, after = r.undo.after,
            schemes = (earlier.undo.schemes.keys + r.undo.schemes.keys).associateWith { id ->
                val a = earlier.undo.schemes[id]
                val b = r.undo.schemes[id]
                Libraries.Moved(combine(a?.rules.orEmpty(), b?.rules.orEmpty()), combine(a?.colorRules.orEmpty(), b?.colorRules.orEmpty()))
            },
        ))
        write(ctx, listOf(merged) + old.filter { it.lib != r.lib })
    }

    private fun <V> combine(first: Map<String, Pair<V?, V?>>, second: Map<String, Pair<V?, V?>>): Map<String, Pair<V?, V?>> {
        val out = LinkedHashMap(first)
        for ((k, v) in second) out[k] = (first[k]?.first ?: v.first) to v.second
        return out
    }

    /** False when that couldn't be saved (never throws). */
    @Synchronized
    fun markSeen(ctx: Context, lib: String, at: Long): Boolean = saving {
        write(ctx, records(ctx).map { if (it.lib == lib && it.at == at) Record(it.lib, it.from, it.to, it.at, it.undo, seen = true) else it })
    }

    /** False when that couldn't be saved (never throws). */
    @Synchronized
    fun remove(ctx: Context, lib: String, at: Long): Boolean = saving { write(ctx, records(ctx).filter { !(it.lib == lib && it.at == at) }) }

    /** Library [lib] was updated by hand since: its record goes, as its Undo would put a version before both back. Never throws. */
    @Synchronized
    fun forget(ctx: Context, lib: String) {
        val all = records(ctx)
        if (all.any { it.lib == lib }) saving { write(ctx, all.filter { it.lib != lib }) }
    }

    /**
     * Undoes update [r]: the library as it was, and that version ignored, so it isn't installed again by itself (it can
     * still be installed from the community page).
     */
    @WorkerThread
    fun undo(ctx: Context, r: Record) {
        synchronized(Libraries.lock) {
            Libraries.undo(r.undo)
            Store.update { c -> c.copy(libraries = c.libraries.map { if (it.id == r.lib) it.copy(ignored = r.to) else it }) }
        }
        remove(ctx, r.lib, r.at)
    }

    /**
     * Icon files the kept records need (masks, colour icons), so they aren't cleaned up before their Undo. Throws when
     * the records can't be read (what they need is unknown: the clean-up then deletes nothing).
     */
    @Synchronized
    fun heldFiles(ctx: Context): Pair<Set<String>, Set<String>> {
        val masks = HashSet<String>()
        val colors = HashSet<String>()
        val records = records(ctx)
        if (recordsUnreadable) throw IOException("library update records can't be read")
        for (r in records) {
            r.undo.icons.forEach { if (it.color) colors += it.file else masks += it.file }
            r.undo.lib.cover?.let(colors::add)
            for (m in r.undo.schemes.values + Libraries.Moved(r.undo.rules, r.undo.colorRules)) {
                m.rules.values.forEach { (a, _) -> a?.takeIf { it.kind == moe.shiomi.hometint.core.Rules.Kind.FILE }?.arg?.let(masks::add) }
                m.colorRules.values.forEach { (a, _) -> a?.file?.let(colors::add) }
            }
            r.undo.extras?.files?.forEach { if (Config.isColorId(it)) colors += it else masks += it }
        }
        return masks to colors
    }

    // (Stored with the configuration's own JSON for libraries, rules and colour rules: a configuration of one library.)
    private fun recordJson(r: Record): JSONObject {
        return movedJson(Libraries.Moved(r.undo.rules, r.undo.colorRules), listOf(r.undo.lib), listOfNotNull(r.undo.after))
            .put("lib", r.lib).put("from", r.from).put("to", r.to).put("at", r.at).put("seen", r.seen)
            .put("icons", Config.libIconsToJson(r.undo.icons))
            .apply { r.undo.extras?.let { put("extras", it.toJson()) } }
            .apply { if (r.undo.schemes.isNotEmpty()) put("schemes", JSONObject().apply { r.undo.schemes.forEach { (id, m) -> put(id, movedJson(m)) } }) }
    }

    /** [m] as two configurations, before and after (with these libraries), and the apps it is about. */
    private fun movedJson(m: Libraries.Moved, before: List<LibraryRef> = emptyList(), after: List<LibraryRef> = emptyList()): JSONObject {
        fun rules(pick: (Pair<AppRule?, AppRule?>) -> AppRule?) = m.rules.mapNotNull { (k, v) -> pick(v)?.let { k to it } }.toMap()
        fun colors(pick: (Pair<ColorRule?, ColorRule?>) -> ColorRule?) = m.colorRules.mapNotNull { (k, v) -> pick(v)?.let { k to it } }.toMap()
        return JSONObject().put("keys", JSONArray((m.rules.keys + m.colorRules.keys).toList()))
            .put("before", Config(libraries = before, rules = rules { it.first }, colorRules = colors { it.first }).toJson())
            .put("after", Config(libraries = after, rules = rules { it.second }, colorRules = colors { it.second }).toJson())
    }

    private fun movedFrom(o: JSONObject, before: Config, after: Config): Libraries.Moved {
        val keys = o.optJSONArray("keys")?.let { a -> (0 until minOf(a.length(), 5000)).map { a.optString(it) } }.orEmpty().toSet()
        return Libraries.Moved(
            keys.filter { it in before.rules || it in after.rules }.associateWith { before.rules[it] to after.rules[it] },
            keys.filter { it in before.colorRules || it in after.colorRules }.associateWith { before.colorRules[it] to after.colorRules[it] },
        )
    }

    private fun recordFrom(o: JSONObject): Record? {
        val lib = o.optString("lib").takeIf(Config::isLibraryId) ?: return null
        val before = Config.fromJson(o.optJSONObject("before") ?: return null)
        val after = Config.fromJson(o.optJSONObject("after") ?: JSONObject())
        val entry = before.libraries.firstOrNull { it.id == lib } ?: return null
        val moved = movedFrom(o, before, after)
        val schemes = o.optJSONObject("schemes")?.let { all ->
            all.keys().asSequence().mapNotNull { id ->
                val m = all.optJSONObject(id) ?: return@mapNotNull null
                id to movedFrom(m, Config.fromJson(m.optJSONObject("before") ?: JSONObject()), Config.fromJson(m.optJSONObject("after") ?: JSONObject()))
            }.toMap()
        }.orEmpty()
        val icons = Config.libIconsFromJson(o.optJSONObject("icons") ?: JSONObject())
        return Record(lib, moe.shiomi.hometint.format.Safe.text(o.optString("from"), LibraryRef.VERSION_MAX),
            moe.shiomi.hometint.format.Safe.text(o.optString("to"), LibraryRef.VERSION_MAX), o.optLong("at"),
            Libraries.UpdateUndo(entry, icons, moved.rules, moved.colorRules, extras = o.optJSONObject("extras")?.let(PackExtras::fromJson)?.takeIf { !it.isEmpty },
                after = after.libraries.firstOrNull { it.id == lib }, schemes = schemes),
            o.optBoolean("seen", false))
    }

    // ---- checking -------------------------------------------------------------------------------------------------

    /**
     * Libraries with a newer version in their catalog's last copy that are offered (not ignored, not set to install by
     * themselves): library id -> that version.
     */
    @WorkerThread
    fun offered(ctx: Context, libs: List<LibraryRef>): Map<String, String> =
        CommunityFeature.updates(ctx, libs).filter { (id, v) -> libs.firstOrNull { it.id == id }?.let { decide(it, v) } != Offer.NONE }

    /** What a check did: how many updates it [installed], and how many are [waiting] for a network that isn't metered. */
    class Checked(val installed: Int, val waiting: Int)

    /**
     * Fetches the catalogs ([fetch]: the ones libraries here come from, each only re-sent when it changed) and installs
     * the newer versions of libraries set to update by themselves, each checked as every download is and recorded for
     * the start page. [background]: nobody asked for it, so nothing is downloaded over a [metered] network (a library can
     * be many megabytes); what waits for another one is offered meanwhile like any update ([offered]). A large one
     * ([CommunityFeature.asksFirst]) waits too, unless it is the library the user [asked] for. (Does nothing with the
     * community switched off.)
     */
    @WorkerThread
    internal fun check(ctx: Context, fetch: Boolean, background: Boolean = false, asked: String? = null, metered: () -> Boolean = { isMetered(ctx) }): Checked =
        synchronized(checking) { checkNow(ctx, fetch, background, asked, metered) }

    /** Whether the network is metered (mobile data, a hotspot). Without a network to tell of: [offline] (the system says yes too). */
    internal fun isMetered(ctx: Context, offline: Boolean = true): Boolean {
        val c = ctx.getSystemService(ConnectivityManager::class.java) ?: return offline
        return if (c.activeNetwork == null) offline else c.isActiveNetworkMetered
    }

    /** One check at a time (the daily job and the community page may overlap): the second finds the update installed. */
    private val checking = Any()

    private fun checkNow(ctx: Context, fetch: Boolean, background: Boolean, asked: String?, metered: () -> Boolean): Checked {
        val libs = Store.config.libraries
        // (Nothing to update any more, the community switched off or the libraries gone: no failure to tell of either.)
        if (!CommunityFeature.enabled || libs.none { it.community != null }) {
            solved(ctx, emptySet())
            return Checked(0, 0)
        }
        if (fetch) CommunityFeature.refreshCatalogs(ctx, libs)
        var n = 0
        val failed = HashSet<String>()
        val waiting = HashSet<String>()
        for ((id, found) in CommunityFeature.newerVersions(ctx, Store.config.libraries)) {
            val lib = Store.config.libraries.firstOrNull { it.id == id } ?: continue
            val (source, entry) = found
            if (decide(lib, entry.version) != Offer.INSTALL) continue
            if (if (background) metered() else lib.id != asked && CommunityFeature.asksFirst(ctx, entry, metered)) {
                waiting += lib.id
                continue
            }
            runCatching { if (install(ctx, lib, source, entry)) n++ }.onFailure {
                Log.w(TAG, "library updates: ${lib.id} not updated", it)
                failed += lib.id
                Failures.background(ctx, Failures.Job.LIBRARY, lib.id, lib.name, it.said())
            }
        }
        // (Said on the start page until it works, or there is nothing to install any more: not tried again yet, it stays.)
        solved(ctx, failed + waiting)
        // (The daily job sees to its own.)
        if (!background && waiting.isNotEmpty()) LibraryUpdateJob.whenUnmetered(ctx)
        return Checked(n, waiting.size)
    }

    /** Takes back the failures told of before, but for the libraries in [failed]. */
    private fun solved(ctx: Context, failed: Set<String>) =
        Failures.kept(ctx).filter { it.job == Failures.Job.LIBRARY && it.id !in failed }.forEach { Failures.solved(ctx, it.job, it.id) }

    /** Downloads [e] (size and SHA-256 checked), reads it and installs it over [lib] when it is that library's next version. */
    @WorkerThread
    private fun install(ctx: Context, lib: LibraryRef, source: String, e: Community.Entry): Boolean {
        val zip = CommunityFeature.download(ctx, source, e) ?: error("download failed")
        val s = Libraries.inspectFile(ctx, zip, e.name)
        // (The same catalog entry at the same source, which only its uploader can replace: as sure as an update gets.)
        val same = Libraries.existing(s.meta, s.name, e.id) { CommunityFeature.sameSource(ctx, it, e.id) }
        if (same == null || !same.second || same.first.id != lib.id) {
            Libraries.discard(s)
            error("the file isn't this library's next version")
        }
        val (ref, undo) = Libraries.updateNow(ctx, s, e.id, lib.id) ?: return false
        add(ctx, Record(lib.id, lib.version, ref.version, System.currentTimeMillis(), undo))
        return true
    }
}
