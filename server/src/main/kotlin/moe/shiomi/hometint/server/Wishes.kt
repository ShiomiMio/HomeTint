// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Search
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A new version ([version]) of the library brought icons for [app] (a package) that a wish may be about, on [at]. */
data class MaybeGranted(val version: String, val app: String, val at: Long)

/**
 * Where a wish is: [status] "" (waiting), "planned", "granted" (in [version]), "declined", "removed" (by the library's
 * author; its wisher still sees that), or "withdrawn" (by its wisher, kept only while a report of it waits for an admin);
 * since [changed]. [maybe]: a new version may have granted it; its author hasn't said yet. [reason]: why it was declined, if
 * its author said.
 */
data class WishState(
    val status: String = "", val version: String = "", val changed: Long = 0, val maybe: MaybeGranted? = null, val reason: String = "",
) {
    /** Still to be answered: waiting or planned. */
    val open: Boolean get() = status.isEmpty() || status == "planned"

    companion object {
        val STATUSES = setOf("", "planned", "granted", "declined", "removed", "withdrawn")

        /** The longest reason for declining a wish, or feedback; it is one line. */
        const val REASON_MAX = 200
    }
}

/**
 * User [userId]'s wish for an icon of an app in library [library]: the app's [name] as they gave it, its package [app]
 * when they chose an app of their phone ("" otherwise). [before]: how it was before the author's last answer [batch], to
 * undo that. Only its wisher ever sees it as theirs: authors see apps and how many wish for them ([WishPool]).
 */
data class Wish(
    val id: String, val library: String, val userId: Long, val name: String, val app: String, val at: Long,
    val state: WishState = WishState(), val batch: String = "", val before: WishState? = null,
)

/** Finding the app a wish is about among a library's icons. A library names packages only: names are matched as well as can be. */
object WishMatch {
    /** Longest name of an app in a wish. */
    const val NAME_MAX = 60

    /** [app]: the package found; [exact]: the very one the wish named, else a guess from the app's name. */
    data class Match(val app: String, val exact: Boolean)

    /** Parts of package names that say nothing about the app. */
    private val COMMON = setOf("com", "org", "net", "app", "apps", "android", "mobile", "client", "free", "lite", "pro", "main", "google", "samsung",
        "huawei", "honor", "xiaomi", "miui", "oppo", "coloros", "heytap", "oneplus", "vivo", "tencent", "alibaba", "microsoft", "adobe", "facebook",
        "the", "and", "for", "official", "phone", "launcher", "system", "global", "beta")

    private val NUMBERED = Regex("(?<=[a-z]{3})[0-9]+[a-z]?$")

    /** [name] for comparing: its letters and digits, folded ("Google  Maps" = "google maps" = "googlemaps"). */
    fun key(name: String): String = Search.fold(name).filter { it.isLetterOrDigit() || Character.isSurrogate(it) }

    /** What a typed text says: a package name typed as such is one. */
    fun packageIn(name: String): String = name.trim().takeIf { it.contains('.') && !it.contains(' ') && it == it.lowercase() && Safe.isPackage(it) }.orEmpty()

    /**
     * The one of [apps] a wish for [name] / [app] is about; [known]: packages other wishes gave for names ([key]). Without a
     * package: what others called so, else a widely used app of that name ([KnownApps]), else a package whose parts are the
     * name's words ("Telegram": org.telegram.messenger).
     */
    fun find(name: String, app: String, apps: Set<String>, known: Map<String, Set<String>>): Match? {
        if (app.isNotEmpty()) return if (app in apps) Match(app, true) else null
        for (called in listOf(known, KnownApps.names)) {
            called[key(name)].orEmpty().filter { it in apps }.minWithOrNull(compareBy({ it.length }, { it }))?.let { return Match(it, false) }
        }
        val words = Search.fold(name).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        // (Latin letters throughout: of "微信 pro" only "pro" could be compared.)
        if (words.isEmpty() || key(name).any { it.code > 127 }) return null
        val joined = words.joinToString("")
        val whole = joined.length >= 4 && joined !in COMMON
        val each = words.any { it.length >= 3 && it !in COMMON }
        if (!whole && !each) return null
        return apps.filter { p ->
            // ("gallery3d", "camera2": also without the number at the end.)
            val parts = p.lowercase().split('.', '_').drop(1).flatMap { listOf(it, it.replace(NUMBERED, "")) }
            (whole && joined in parts) || (each && words.all { it in parts })
        }.minWithOrNull(compareBy({ it.length }, { it }))?.let { Match(it, false) }
    }
}

/**
 * The apps each library zip in [files] has icons for, with what those icons are (their CRC-32s and sizes, folded into one
 * number), read from the zip's directory when first asked. The latest [max] zips' are kept.
 */
internal class LibraryApps(private val files: File, private val max: Int = 64) {
    private val cache = object : LinkedHashMap<String, Map<String, Long>>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, Long>>) = size > max
    }
    // (The same few thousand package names in every library: each kept once.)
    private val names = ConcurrentHashMap<String, String>()

    fun of(sha: String): Map<String, Long> {
        cached(sha)?.let { return it }
        val read = read(File(files, "$sha.zip"))?.mapKeys { (k, _) -> names.getOrPut(k) { k } } ?: return emptyMap()
        synchronized(cache) { cache[sha] = read }
        return read
    }

    fun cached(sha: String): Map<String, Long>? = synchronized(cache) { cache[sha] }

    companion object {
        /** The apps library zip [file] has icons for; null when it can't be read. */
        fun read(file: File): Map<String, Long>? = runCatching {
            LibraryZip.open(file).use { z ->
                val scan = LibraryZip.scan(z) { true }
                val out = HashMap<String, Long>()
                fun add(target: String, item: LibraryZip.Item) {
                    val e = z.getEntry(item.raw) ?: return
                    // (Summed, so that the entries' order doesn't matter.)
                    out.merge(target.substringBefore('/'), (e.crc * 31 + e.size) * 2 + if (item.kind == LibraryZip.Kind.MONO) 1 else 0, Long::plus)
                }
                for (item in scan.items) {
                    if (item.kind == LibraryZip.Kind.MONO || item.kind == LibraryZip.Kind.COLOR) LibraryZip.appOf(item)?.let { add(it, item) }
                }
                for ((app, item) in LibraryZip.aliased(scan)) add(app, item)
                out
            }
        }.getOrNull()
    }
}

/**
 * A library's wishes as its author sees them: apps, each with how many people wish for it, by where the wishes are.
 * Never who: a row's [Row.id] is made of the library, the app and the status alone, times are whole days, rows are in the
 * order of their numbers and names, and a name spelled in several ways shows as most spelled it.
 */
internal object WishPool {
    /** One app: [wishes] are all of its row's, [counted] those that count (shown only if there are any). */
    class Row(val id: String, val name: String, val app: String, val status: String, val wishes: List<Wish>, val counted: List<Wish>, val maybe: MaybeGranted?) {
        /** The day (since 1970) of the latest wish in it. */
        val day: Long get() = (counted.maxOfOrNull { it.at } ?: 0L) / 86_400_000
    }

    /**
     * [all] of library [library]'s wishes in rows (each app's waiting, planned, granted… ones apart, those a new version may have
     * granted apart from the rest), most wished for first. A wish by name alone counts with the one app others named so, else
     * with the widely used app of that name.
     * [counts]: whether a wish counts (its wisher isn't banned or leaving).
     */
    fun rows(library: String, all: List<Wish>, counts: (Wish) -> Boolean = { true }): List<Row> {
        val named = HashMap<String, MutableSet<String>>()
        for (w in all) if (w.app.isNotEmpty()) named.getOrPut(WishMatch.key(w.name)) { HashSet() } += w.app
        fun app(w: Wish) = w.app.ifEmpty { WishMatch.key(w.name).let { named[it] ?: KnownApps.names[it] }?.singleOrNull().orEmpty() }
        return all.filter { it.state.status != "removed" && it.state.status != "withdrawn" }
            .groupBy { w -> Triple(app(w).ifEmpty { "name:" + WishMatch.key(w.name) }, w.state.status, w.state.maybe != null) }
            .map { (k, ws) ->
                val counted = ws.filter(counts)
                val name = counted.ifEmpty { ws }.groupingBy { it.name }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).first().key
                Row(Store.hash("wish\n$library\n${k.first}\n${k.second}\n${k.third}").take(24), name, k.first.takeUnless { it.startsWith("name:") }.orEmpty(),
                    k.second, ws, counted, ws.mapNotNull { it.state.maybe }.maxByOrNull { it.at })
            }
            .sortedWith(compareByDescending<Row> { it.counted.size }.thenBy { it.name.lowercase() }.thenBy { it.id })
    }

    /** Wish [s] after the author's answer [action] at [now]; [version]: the library's; [reason]: why it is declined. Null: no such answer. */
    fun answered(s: WishState, action: String, version: String, now: Long, reason: String = ""): WishState? = when (action) {
        "grant" -> WishState("granted", s.maybe?.version ?: version, now)
        "plan" -> WishState("planned", "", now)
        "decline" -> WishState("declined", "", now, reason = reason)
        "reopen" -> WishState("", "", now)
        "delete" -> WishState("removed", "", now)
        // ("Not this one": it stays as it was, and that version isn't asked about again.)
        "keep" -> s.copy(maybe = null)
        else -> null
    }

    val ACTIONS = setOf("grant", "plan", "decline", "reopen", "delete", "keep")
}
