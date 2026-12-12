// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The countries or regions the service is offered in: when [allowed] (community.properties "allowedCountries") has
 * any, only those, as Anthropic lists the countries and regions it supports; never those in [blocked]
 * ("blockedCountries"). Codes are ISO 3166-1 alpha-2. A visitor's country is told by their address in a country table the operator keeps on the server ([file],
 * dataDir/geoip.csv: "first address,last address,country code" a line, IPv4 and IPv6, as in DB-IP's free "IP to
 * Country Lite", CC BY 4.0). An address is looked up in memory for its request and never kept, nor its country.
 * Without the table, or for an address it doesn't know, no one is turned away: blocking is for when it is needed, and
 * a wrong "no" costs an honest person more than a missed one costs the server.
 */
class Regions(private val file: File, val blocked: Set<String>, val allowed: Set<String> = emptySet()) {
    /** The ranges, sorted by first address: IPv4 as numbers; IPv6 by their first 64 bits (sign bit flipped, so signed order is address order). */
    private class Table(
        val v4From: LongArray, val v4To: LongArray, val v4Where: Array<String>,
        val v6From: LongArray, val v6To: LongArray, val v6Where: Array<String>,
        val modified: Long,
    )

    @Volatile private var table: Table? = null
    @Volatile private var lookedAt = 0L
    private val loading = AtomicBoolean(false)

    /** Whether a table is loaded (the pages then name where it is from, as its licence asks). */
    val loaded: Boolean get() = table != null

    /** Whether any country or region is turned away. */
    val active: Boolean get() = blocked.isNotEmpty() || allowed.isNotEmpty()

    /** Whether [ip]'s country or region is one the service is not offered in (an unknown one never is). */
    fun blocks(ip: String): Boolean {
        if (!active) return false
        val cc = country(ip) ?: return false
        return cc in blocked || (allowed.isNotEmpty() && cc !in allowed)
    }

    /** [ip]'s country code, or null when unknown. */
    fun country(ip: String): String? {
        refresh()
        val t = table ?: return null
        // (An IPv4 address written as IPv6, "::ffff:1.2.3.4": looked up as IPv4.)
        val ip = ip.removePrefix("::ffff:").removePrefix("::FFFF:").let { if (it.contains('.') && !it.contains(':')) it else ip }
        return if (ip.contains(':')) {
            val key = v6Key(ip) ?: return null
            find(t.v6From, t.v6To, key)?.let { t.v6Where[it] }
        } else {
            val key = v4(ip) ?: return null
            find(t.v4From, t.v4To, key)?.let { t.v4Where[it] }
        }
    }

    /** Waits for the table to be read (tests, and the server's start, which then has it before the first request). */
    fun loadNow() {
        val m = if (file.isFile) file.lastModified() else 0L
        table = if (m == 0L) null else read(file, m)
        lookedAt = System.currentTimeMillis()
    }

    /** At most once a minute: a changed table is read again, in the background (the old one serves meanwhile). */
    private fun refresh() {
        val now = System.currentTimeMillis()
        if (now - lookedAt < 60_000) return
        lookedAt = now
        val m = if (file.isFile) file.lastModified() else 0L
        if (m == (table?.modified ?: 0L)) return
        if (m == 0L) {
            table = null
            return
        }
        if (!loading.compareAndSet(false, true)) return
        Thread {
            try {
                table = read(file, m)
            } catch (e: Exception) {
                System.err.println("geoip.csv: ${e.javaClass.simpleName}")
            } finally {
                loading.set(false)
            }
        }.apply { isDaemon = true }.start()
    }

    companion object {
        private val CODE = Regex("[A-Z]{2}")

        private fun read(file: File, modified: Long): Table {
            class Ranges {
                val from = ArrayList<Long>()
                val to = ArrayList<Long>()
                val where = ArrayList<String>()
            }
            val r4 = Ranges()
            val r6 = Ranges()
            val codes = HashMap<String, String>()
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val parts = line.split(',').map { it.trim().removeSurrounding("\"") }
                    if (parts.size < 3) continue
                    val cc = parts[2].uppercase().takeIf { CODE.matches(it) }?.let { codes.getOrPut(it) { it } } ?: continue
                    if (parts[0].contains(':')) {
                        val a = v6Key(parts[0]) ?: continue
                        val b = v6Key(parts[1]) ?: continue
                        if (a > b) continue
                        r6.from += a; r6.to += b; r6.where += cc
                    } else {
                        val a = v4(parts[0]) ?: continue
                        val b = v4(parts[1]) ?: continue
                        if (a > b) continue
                        r4.from += a; r4.to += b; r4.where += cc
                    }
                }
            }
            fun sorted(r: Ranges): Triple<LongArray, LongArray, Array<String>> {
                val order = r.from.indices.sortedBy { r.from[it] }
                return Triple(LongArray(order.size) { r.from[order[it]] }, LongArray(order.size) { r.to[order[it]] }, Array(order.size) { r.where[order[it]] })
            }
            val (f4, t4, w4) = sorted(r4)
            val (f6, t6, w6) = sorted(r6)
            return Table(f4, t4, w4, f6, t6, w6, modified)
        }

        /** The range holding [key]: the last one starting at or before it, if it reaches it. */
        private fun find(from: LongArray, to: LongArray, key: Long): Int? {
            var lo = 0
            var hi = from.size - 1
            var at = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (from[mid] <= key) {
                    at = mid
                    lo = mid + 1
                } else hi = mid - 1
            }
            return at.takeIf { it >= 0 && key <= to[it] }
        }

        /** "a.b.c.d" as a number, or null. */
        internal fun v4(s: String): Long? {
            val parts = s.split('.')
            if (parts.size != 4) return null
            var n = 0L
            for (p in parts) {
                if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
                val v = p.toInt()
                if (v > 255) return null
                n = (n shl 8) or v.toLong()
            }
            return n
        }

        /** An IPv6 address's first 64 bits, sign bit flipped (null if it isn't one: only literal addresses are parsed, never names). */
        internal fun v6Key(s: String): Long? {
            if (s.length > 45 || !s.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' } || !s.contains(':')) return null
            val b = runCatching { InetAddress.getByName(s).address }.getOrNull()?.takeIf { it.size == 16 } ?: return null
            var n = 0L
            for (i in 0 until 8) n = (n shl 8) or (b[i].toLong() and 0xff)
            return n xor Long.MIN_VALUE
        }
    }
}
