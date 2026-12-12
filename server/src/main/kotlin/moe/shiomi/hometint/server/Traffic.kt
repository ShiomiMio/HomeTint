// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * Counts requests per key in a time window; over [max], [Rejected] "rate_limited". In memory only: the privacy policy
 * promises these counts (per address or person) never reach the disk and go with a restart.
 */
class RateLimiter {
    /** A key's hits and its window (a key is always checked with the same one). */
    private class Hits(@Volatile var windowMs: Long) {
        val times = ArrayList<Long>()
    }

    private val hits = ConcurrentHashMap<String, Hits>()

    fun check(key: String, max: Int, windowMs: Long) {
        if (!allows(key, max, windowMs)) throw Rejected("rate_limited", 429)
    }

    /** Counts a hit for [key] if fewer than [max] were in the last [windowMs]; false (nothing counted) otherwise. */
    fun allows(key: String, max: Int, windowMs: Long): Boolean {
        val now = System.currentTimeMillis()
        var ok = false
        // (In one step with prune, which drops a key it finds without hits: no hit is counted for a key already dropped.)
        hits.compute(key) { _, old ->
            val h = old ?: Hits(windowMs)
            synchronized(h) {
                if (windowMs > h.windowMs) h.windowMs = windowMs
                h.times.removeAll { now - it > windowMs }
                ok = h.times.size < max
                if (ok) h.times += now
                h.takeIf { it.times.isNotEmpty() }
            }
        }
        return ok
    }

    /** Forgets the hits older than their key's window, and keys with none left: a minute's counts don't stay for a day. */
    fun prune(now: Long) {
        for (key in hits.keys) hits.computeIfPresent(key) { _, h ->
            synchronized(h) { h.times.removeAll { now - it > h.windowMs }; h.takeIf { it.times.isNotEmpty() } }
        }
    }

    /** Keys counted now (for tests). */
    internal fun size(): Int = hits.size
}

/**
 * Bytes sent per key today (UTC), against a daily allowance; all forgotten at the turn of the day. The keys in [kept],
 * totals of everyone's (never a person's or an address's: those stay in memory only, as the privacy policy says), are
 * also kept in [file] ([save]: every few seconds and when the server stops), so a restart doesn't hand the day's
 * allowance out again.
 */
class DailyBytes(private val file: File? = null, private val kept: Set<String> = emptySet(), private val maxKeys: Int = MAX_KEYS) {
    private val sent = ConcurrentHashMap<String, Long>()
    @Volatile private var day = 0L
    @Volatile private var dirty = false

    init {
        val o = file?.takeIf { it.isFile }?.let { runCatching { Json.obj(it.readBytes()) }.getOrNull() }
        if (o != null && o.long("day") == today()) {
            day = today()
            o.obj("bytes")?.forEach { (k, v) -> if (k in kept && v is Number) sent[k] = v.toLong() }
        }
    }

    private fun today() = System.currentTimeMillis() / 86_400_000

    private fun roll() {
        val today = today()
        // (Later days only: a thread that read the clock just before midnight must not turn the day back.)
        if (today > day) synchronized(this) {
            if (today > day) {
                sent.clear()
                day = today
                dirty = true
            }
        }
    }

    /** Counts [bytes] for [key] if that stays within [max]; false (nothing counted) otherwise. */
    fun take(key: String, bytes: Long, max: Long): Boolean {
        roll()
        var ok = true
        // A key new today past [maxKeys] is refused as one over its allowance: the map stays bounded however many
        // addresses ask.
        val full = sent.size >= maxKeys && key !in kept
        sent.compute(key) { _, v -> val n = (v ?: 0L) + bytes; if (n > max || (v == null && full)) { ok = false; v } else n }
        if (ok && key in kept) dirty = true
        return ok
    }

    /**
     * Counts each (key, bytes, allowance) of [asks], or none of them: the first one over its allowance gives back what the
     * ones before it took. Null when all were counted, else that first key over.
     */
    fun takeAll(asks: List<Triple<String, Long, Long>>): String? {
        for ((i, a) in asks.withIndex()) {
            if (take(a.first, a.second, a.third)) continue
            for (j in 0 until i) give(asks[j].first, asks[j].second)
            return a.first
        }
        return null
    }

    /** Takes [bytes] off [key]'s count again (counted but not sent). */
    fun give(key: String, bytes: Long) {
        // (Nothing left: the key goes, so given-back counts don't stay in memory for the rest of the day.)
        sent.computeIfPresent(key) { _, v -> (v - bytes).takeIf { it > 0L } }
        if (key in kept) dirty = true
    }

    /** What [key] has used today. */
    fun used(key: String): Long {
        roll()
        return sent[key] ?: 0L
    }

    /** Writes the kept totals if they changed: whole and synced, so a power cut leaves the file before or after. */
    @Synchronized
    fun save() {
        val f = file ?: return
        if (!dirty) return
        dirty = false
        val o = linkedMapOf<String, Any?>("day" to day, "bytes" to kept.associateWith { sent[it] ?: 0L })
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(Json.write(o).toByteArray())
            out.fd.sync()
        }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        /** Keys counted in a day at most: about 20 MB of memory. */
        const val MAX_KEYS = 100_000
    }
}

/** Requests under way per key (a client), [max] at most each. In memory only, and only while they last. */
class AtOnce(private val max: Int) {
    private val n = ConcurrentHashMap<String, Int>()

    /** One more for [key], unless it has [max] already (then false, nothing counted). */
    fun enter(key: String): Boolean {
        var ok = false
        n.compute(key) { _, v -> val c = v ?: 0; if (c >= max) v else { ok = true; c + 1 } }
        return ok
    }

    fun leave(key: String) {
        n.compute(key) { _, v -> if (v == null || v <= 1) null else v - 1 }
    }
}
