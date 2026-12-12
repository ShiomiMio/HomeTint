// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.obj
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * How many times things happened on each day (UTC), for the admins' overview: totals only. Nothing about who is kept
 * or looked at for them (no address, account, cookie or other identifier). A request's user agent and referrer are
 * read to sort it (a program or a person, this app's version, the site that linked here by its host only) and then
 * forgotten. Kept in [file] (written by [save]: every [SAVE_MS] at most, and when the server stops) for [DAYS] days.
 *
 * Keys: "page:<kind>" pages people opened ([PAGE_KINDS]), "page:robot" pages programs fetched, "ref:<host>" pages opened
 * from another site, "catalog" the catalog asked for (the app, every time its community page or daily check loads it),
 * "app:<version>" by which version of the app, "download:app" / "download:web" whole library downloads, "download:counted"
 * those counted for their library (once a day for each person), "bytes" library bytes sent, "upload:new" / "upload:version"
 * libraries published, "signin" sign-ins, "account:new" first sign-ins of people the server didn't know, "like", "keep",
 * "follow", "report", "appeal".
 */
class Stats(private val file: File? = null, private val now: () -> Long = System::currentTimeMillis) {
    /** Day -> key -> count. */
    private val days = java.util.TreeMap<Long, HashMap<String, Long>>()
    private var dirty = false
    private var saved = now()

    init {
        val o = file?.takeIf { it.isFile }?.let { runCatching { Json.obj(it.readBytes()) }.getOrNull() }
        o?.obj("days")?.forEach { (d, counts) ->
            val day = d.toLongOrNull() ?: return@forEach
            val m = HashMap<String, Long>()
            (counts as? Map<*, *>)?.forEach { (k, v) -> if (k is String && v is Number && v.toLong() > 0) m[k] = v.toLong() }
            if (m.isNotEmpty()) days[day] = m
        }
    }

    fun today(): Long = now() / 86_400_000

    /** Counts [n] more of [key] today. */
    @Synchronized
    fun add(key: String, n: Long = 1) {
        if (n <= 0 || key.isEmpty()) return
        val today = today()
        val m = days.getOrPut(today) { HashMap() }
        // (Kinds without a fixed list - sites, app versions - keep [OPEN_MAX] keys a day: beyond, "<kind>:other". A
        // client can't make the file grow by sending made-up names.)
        val kind = key.substringBefore(':', "")
        val k = if (kind in OPEN && key !in m && m.keys.count { it.startsWith("$kind:") } >= OPEN_MAX) "$kind:$OTHER" else key
        m.merge(k, n, Long::plus)
        dirty = true
        while (days.isNotEmpty() && days.firstKey() <= today - DAYS) days.pollFirstEntry()
    }

    /** [key]'s count on each of the [n] days up to and including [last], oldest first. */
    @Synchronized
    fun series(key: String, n: Int, last: Long = today()): List<Long> = (last - n + 1..last).map { days[it]?.get(key) ?: 0L }

    /** The keys starting with [prefix] ("ref:"), summed over the [n] days up to [last]: key without the prefix -> count. */
    @Synchronized
    fun sum(prefix: String, n: Int, last: Long = today()): Map<String, Long> {
        val out = HashMap<String, Long>()
        for ((_, m) in days.subMap(last - n + 1, true, last, true)) for ((k, v) in m) if (k.startsWith(prefix)) out.merge(k.removePrefix(prefix), v, Long::plus)
        return out
    }

    /**
     * Writes the counts if they changed and the last write is [SAVE_MS] old ([force]: now). Whole and synced, so a power
     * cut leaves the file before or after; a crash loses the last few minutes' counts at most.
     */
    fun save(force: Boolean = false) {
        val f = file ?: return
        val o = synchronized(this) {
            if (!dirty || (!force && now() - saved < SAVE_MS)) return
            dirty = false
            saved = now()
            linkedMapOf<String, Any?>("format" to 1, "days" to days.entries.associate { (d, m) -> d.toString() to m.toSortedMap() })
        }
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(Json.write(o).toByteArray())
            out.fd.sync()
        }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        /** Days kept: a year, and a little more to compare with. */
        const val DAYS = 400
        /** The file is written this often at most (a year of counts is a few hundred KB). */
        private const val SAVE_MS = 5 * 60_000L
        /** Different sites, or app versions, a day. */
        private const val OPEN_MAX = 100
        const val OTHER = "other"
        private val OPEN = setOf("ref", "app")

        /** What "page:<kind>" counts: the catalog, a search in it, a library's page, an author's, the list of authors,
         * the policies, one's own pages (signed in), signing in, any other. */
        val PAGE_KINDS = listOf("home", "search", "library", "author", "authors", "policy", "account", "sign-in", "other")

        /** Programs rather than people, by their user agent (most say so). */
        private val ROBOT = Regex("(?i)bot\\b|bot/|crawl|spider|slurp|curl|wget|python|httpclient|http-client|okhttp|go-http|java/|libwww|" +
            "headless|lighthouse|preview|facebookexternalhit|embedly|monitor|uptime|scan|fetch")

        fun robot(userAgent: String?): Boolean = userAgent.isNullOrBlank() || ROBOT.containsMatchIn(userAgent)

        /** The app's version from its user agent ("HomeTint/0.6.0"), or null for anything else. */
        fun appVersion(userAgent: String?): String? =
            userAgent?.let { Regex("^HomeTint/([0-9A-Za-z.+-]{1,24})$").find(it.trim())?.groupValues?.get(1) }

        /** A referrer's host, when it is another site's ([own]: this site's hosts); null otherwise. */
        fun referrer(referer: String?, own: Set<String>): String? {
            val host = runCatching { java.net.URI(referer ?: return null).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
            if (host.isEmpty() || host.length > 100 || !Regex("[a-z0-9.-]+").matches(host) || host in own) return null
            return host
        }
    }
}
