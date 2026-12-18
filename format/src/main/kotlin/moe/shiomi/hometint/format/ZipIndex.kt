// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SeekableByteChannel
import java.util.zip.Inflater

/**
 * A zip's central directory, read from a channel that can seek (a file a document provider gives), and single entries
 * read from it: what a theme is and says about itself is told without reading the rest of a file that may be hundreds
 * of megabytes. Zip64 is not read (themes are far under 4 GB): such a file has no index.
 */
class ZipIndex private constructor(private val channel: SeekableByteChannel, private val entries: Map<String, Entry>) {
    private class Entry(val method: Int, val compressed: Long, val size: Long, val offset: Long)

    /** The entries' names, in the directory's order. */
    val names: List<String> = entries.keys.toList()

    /** Entry [name]'s bytes, or null when it isn't there, is larger than [max] or can't be read. */
    fun read(name: String, max: Int): ByteArray? = runCatching {
        val e = entries[name] ?: return null
        if (e.size > max || e.compressed > max.toLong() * 4 + 1024) return null
        val header = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
        channel.position(e.offset)
        fill(header) ?: return null
        if (header.getInt(0) != LOCAL) return null
        val skip = (header.getShort(26).toInt() and 0xffff) + (header.getShort(28).toInt() and 0xffff)
        channel.position(e.offset + 30 + skip)
        val data = ByteBuffer.allocate(e.compressed.toInt())
        fill(data) ?: return null
        when (e.method) {
            0 -> data.array()
            8 -> {
                val inflater = Inflater(true)
                try {
                    inflater.setInput(data.array())
                    val out = ByteArrayOutputStream(e.size.toInt().coerceAtLeast(64))
                    val buf = ByteArray(16 shl 10)
                    while (!inflater.finished()) {
                        val n = inflater.inflate(buf)
                        if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                        out.write(buf, 0, n)
                        if (out.size() > max) return null
                    }
                    out.toByteArray()
                } finally {
                    inflater.end()
                }
            }
            else -> null
        }
    }.getOrNull()

    private fun fill(b: ByteBuffer): ByteBuffer? {
        while (b.hasRemaining()) if (channel.read(b) < 0) return null
        return b
    }

    companion object {
        private const val LOCAL = 0x04034b50
        private const val CENTRAL = 0x02014b50
        private const val END = 0x06054b50

        /** Most bytes of a central directory read (60 000 entries of long names fit). */
        private const val MAX_DIRECTORY = 16 shl 20

        /** The index of the zip in [channel], or null when it is none (or zip64, or past the limits). */
        fun read(channel: SeekableByteChannel): ZipIndex? = runCatching {
            val size = channel.size()
            if (size < 22) return null
            // The end record: in the last 22 bytes, or before a comment of up to 64 KiB.
            val tail = minOf(size, 22L + 0xffff).toInt()
            val end = ByteBuffer.allocate(tail).order(ByteOrder.LITTLE_ENDIAN)
            channel.position(size - tail)
            while (end.hasRemaining()) if (channel.read(end) < 0) return null
            var at = tail - 22
            while (at >= 0 && end.getInt(at) != END) at--
            if (at < 0) return null
            val count = end.getShort(at + 10).toInt() and 0xffff
            val dirSize = end.getInt(at + 12).toLong() and 0xffffffffL
            val dirStart = end.getInt(at + 16).toLong() and 0xffffffffL
            if (count == 0xffff || dirStart == 0xffffffffL || dirSize > MAX_DIRECTORY || dirStart + dirSize > size) return null
            if (count > LibraryZip.MAX_ENTRIES) return null
            val dir = ByteBuffer.allocate(dirSize.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            channel.position(dirStart)
            while (dir.hasRemaining()) if (channel.read(dir) < 0) return null
            val map = LinkedHashMap<String, Entry>()
            var p = 0
            repeat(count) {
                if (p + 46 > dir.limit() || dir.getInt(p) != CENTRAL) return null
                val method = dir.getShort(p + 10).toInt() and 0xffff
                val compressed = dir.getInt(p + 20).toLong() and 0xffffffffL
                val plain = dir.getInt(p + 24).toLong() and 0xffffffffL
                val nameLen = dir.getShort(p + 28).toInt() and 0xffff
                val extraLen = dir.getShort(p + 30).toInt() and 0xffff
                val commentLen = dir.getShort(p + 32).toInt() and 0xffff
                val offset = dir.getInt(p + 42).toLong() and 0xffffffffL
                if (p + 46 + nameLen > dir.limit() || offset >= size) return null
                val name = String(dir.array(), p + 46, nameLen, Charsets.UTF_8).replace('\\', '/')
                map.putIfAbsent(name, Entry(method, compressed, plain, offset))
                p += 46 + nameLen + extraLen + commentLen
            }
            ZipIndex(channel, map)
        }.getOrNull()
    }
}
