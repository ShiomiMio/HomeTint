// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import java.io.File

/**
 * Which addresses belong to data centres (hosting providers, VPN and proxy exits): [file] lists IPv4 ranges, one
 * "a.b.c.d/len" (or a single address) a line, "#" starting a comment; the operator keeps it up to date
 * (docs/COMMUNITY.md). Only the answer is ever used ("hosting" or not): the address itself is not kept. Without the
 * file, or for IPv6, nothing is a data centre.
 */
class Networks(private val file: File) {
    /** Sorted, merged ranges as start, end pairs (inclusive). */
    @Volatile private var ranges = LongArray(0)
    @Volatile private var stamp = -1L
    @Volatile private var checked = 0L

    fun hosting(ip: String): Boolean {
        reload()
        val v = ipv4(ip) ?: return false
        val r = ranges
        var lo = 0
        var hi = r.size / 2 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                r[mid * 2] > v -> hi = mid - 1
                r[mid * 2 + 1] < v -> lo = mid + 1
                else -> return true
            }
        }
        return false
    }

    /** Reads the list again when the file changed (looked at once a minute at most). */
    private fun reload() {
        val now = System.currentTimeMillis()
        if (now - checked < 60_000) return
        synchronized(this) {
            if (now - checked < 60_000) return
            checked = now
            val modified = if (file.isFile && file.length() <= MAX_BYTES) file.lastModified() else 0L
            if (modified == stamp) return
            stamp = modified
            ranges = if (modified == 0L) LongArray(0) else runCatching { parse(file.readLines()) }.getOrDefault(LongArray(0))
        }
    }

    companion object {
        private const val MAX_BYTES = 32L shl 20

        private fun ipv4(s: String): Long? {
            val parts = s.trim().split('.')
            if (parts.size != 4) return null
            var v = 0L
            for (p in parts) {
                val n = p.toIntOrNull()?.takeIf { it in 0..255 && p.length <= 3 } ?: return null
                v = (v shl 8) or n.toLong()
            }
            return v
        }

        internal fun parse(lines: List<String>): LongArray {
            val list = ArrayList<LongArray>()
            for (raw in lines) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val start = ipv4(line.substringBefore('/')) ?: continue
                val len = if ('/' in line) line.substringAfter('/').toIntOrNull()?.takeIf { it in 8..32 } ?: continue else 32
                val size = 1L shl (32 - len)
                val first = start and (size - 1).inv() and 0xffffffffL
                list += longArrayOf(first, first + size - 1)
            }
            list.sortBy { it[0] }
            val merged = ArrayList<LongArray>()
            for (r in list) {
                val last = merged.lastOrNull()
                if (last != null && r[0] <= last[1] + 1) last[1] = maxOf(last[1], r[1]) else merged += r
            }
            return LongArray(merged.size * 2) { i -> merged[i / 2][i % 2] }
        }
    }
}
