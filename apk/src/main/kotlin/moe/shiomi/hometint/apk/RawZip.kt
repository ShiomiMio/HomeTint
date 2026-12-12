// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.READ
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * A zip's entries as they are stored: name, method, CRC, sizes and the stored bytes (still deflated for a deflated
 * entry), so [ApkWriter.copy] can put them into another zip without inflating and deflating them again. Reads the
 * central directory (no zip64, no encryption); every offset is checked against the file.
 */
class RawZip(file: File) : Closeable {
    class Entry(
        val name: String,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val size: Long,
        internal val localHeader: Long,
    ) {
        val isDirectory get() = name.endsWith("/")
    }

    private val channel: FileChannel = FileChannel.open(file.toPath(), READ)
    private val length = channel.size()

    val entries: List<Entry>

    init {
        try {
            entries = readCentralDirectory()
        } catch (t: Throwable) {
            channel.close()
            throw t
        }
    }

    fun entry(name: String): Entry? = entries.firstOrNull { it.name == name }

    /** The entry's bytes as stored: deflated data for a deflated entry, the content for a stored one. */
    fun raw(e: Entry): InputStream {
        val header = read(e.localHeader, LOCAL_HEADER)
        require(header.getInt(0) == LOCAL_SIGNATURE) { "bad local header for ${e.name}" }
        val start = e.localHeader + LOCAL_HEADER + u16(header, 26) + u16(header, 28)
        require(start >= 0 && start + e.compressedSize <= length) { "entry ${e.name} runs past the end" }
        return ChannelInput(channel, start, e.compressedSize)
    }

    /**
     * The entry's content: read up to one byte past the size it declares (a deflated entry that inflates to more is
     * refused, not read to its end), its inflater ended (its native memory freed) however reading ends.
     */
    fun bytes(e: Entry): ByteArray {
        require(e.size < Int.MAX_VALUE - 8) { "entry ${e.name} too large" }
        val inflater = if (e.method == ApkWriter.DEFLATED) Inflater(true) else null
        try {
            val input = when (e.method) {
                ApkWriter.STORED -> raw(e)
                ApkWriter.DEFLATED -> InflaterInputStream(raw(e), inflater)
                else -> throw IllegalArgumentException("method ${e.method} of ${e.name}")
            }
            return input.use { readAtMost(it, e.size.toInt() + 1) }.also { require(it.size.toLong() == e.size) { "size of ${e.name}" } }
        } finally {
            inflater?.end()
        }
    }

    /** At most [max] bytes of [input] (fewer when it ends first). */
    private fun readAtMost(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(max, 1 shl 16))
        val buf = ByteArray(8192)
        var left = max
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size, left))
            if (n < 0) break
            out.write(buf, 0, n)
            left -= n
        }
        return out.toByteArray()
    }

    override fun close() = channel.close()

    private fun readCentralDirectory(): List<Entry> {
        // The end record is in the last 22 + 65535 (comment) bytes.
        val tail = minOf(length, (EOCD_SIZE + 0xFFFF).toLong()).toInt()
        val end = read(length - tail, tail)
        var at = tail - EOCD_SIZE
        while (at >= 0 && end.getInt(at) != EOCD_SIGNATURE) at--
        require(at >= 0) { "no end of central directory" }
        val count = u16(end, at + 10)
        val cdSize = u32(end, at + 12)
        val cdOffset = u32(end, at + 16)
        require(cdOffset + cdSize <= length - tail + at) { "central directory out of range" }
        val cd = read(cdOffset, cdSize.toInt())
        val out = ArrayList<Entry>(count)
        var p = 0
        repeat(count) {
            require(p + CENTRAL_HEADER <= cd.limit() && cd.getInt(p) == CENTRAL_SIGNATURE) { "bad central header" }
            val flags = u16(cd, p + 8)
            require(flags and 1 == 0) { "encrypted entry" }
            val method = u16(cd, p + 10)
            val crc = u32(cd, p + 16)
            val compressed = u32(cd, p + 20)
            val size = u32(cd, p + 24)
            val nameLength = u16(cd, p + 28)
            val extraLength = u16(cd, p + 30)
            val commentLength = u16(cd, p + 32)
            val local = u32(cd, p + 42)
            require(compressed != MAX_U32 && size != MAX_U32 && local != MAX_U32) { "zip64 is not supported" }
            require(p + CENTRAL_HEADER + nameLength <= cd.limit()) { "name out of range" }
            val nameBytes = ByteArray(nameLength)
            cd.position(p + CENTRAL_HEADER)
            cd.get(nameBytes)
            require(local + LOCAL_HEADER <= cdOffset) { "local header out of range" }
            out += Entry(String(nameBytes, Charsets.UTF_8), method, crc, compressed, size, local)
            p += CENTRAL_HEADER + nameLength + extraLength + commentLength
        }
        return out
    }

    private fun read(at: Long, size: Int): ByteBuffer {
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        var p = at
        while (b.hasRemaining()) {
            val n = channel.read(b, p)
            require(n > 0) { "unexpected end of file" }
            p += n
        }
        return b.flip() as ByteBuffer
    }

    private class ChannelInput(private val channel: FileChannel, private var at: Long, private var left: Long) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = channel.read(ByteBuffer.wrap(b, off, minOf(len.toLong(), left).toInt()), at)
            if (n <= 0) return -1
            at += n
            left -= n
            return n
        }
    }

    private companion object {
        private const val LOCAL_SIGNATURE = 0x04034b50
        private const val CENTRAL_SIGNATURE = 0x02014b50
        private const val EOCD_SIGNATURE = 0x06054b50
        const val LOCAL_HEADER = 30
        const val CENTRAL_HEADER = 46
        private const val EOCD_SIZE = 22
        const val MAX_U32 = 0xFFFF_FFFFL

        fun u16(b: ByteBuffer, at: Int) = b.getShort(at).toInt() and 0xFFFF
        fun u32(b: ByteBuffer, at: Int) = b.getInt(at).toLong() and 0xFFFF_FFFFL
    }
}
