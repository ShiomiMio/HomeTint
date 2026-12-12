// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Chunk type ids from AOSP ResourceTypes.h. */
internal object Chunk {
    const val STRING_POOL = 0x0001
    const val TABLE = 0x0002
    const val XML = 0x0003
    const val XML_START_NAMESPACE = 0x0100
    const val XML_END_NAMESPACE = 0x0101
    const val XML_START_ELEMENT = 0x0102
    const val XML_END_ELEMENT = 0x0103
    const val XML_RESOURCE_MAP = 0x0180
    const val TABLE_PACKAGE = 0x0200
    const val TABLE_TYPE = 0x0201
    const val TABLE_TYPE_SPEC = 0x0202

    /** ResStringPool_ref meaning "no string". */
    const val NO_INDEX = -1
}

/**
 * A ResStringPool chunk. Strings are kept in the order they were added; [add] reuses an equal unstyled string,
 * [addNew] never does (binary XML needs attribute names with resource ids as their own leading entries).
 *
 * A pool read by [parse] keeps its strings in their original encoding, its styles (spans of the first strings) and
 * its flags; new strings are only appended, so every old index stays valid. While nothing was appended it is written
 * back byte for byte.
 */
internal class StringPool(private val utf8: Boolean) {
    private val strings = ArrayList<String>()
    private val encoded = ArrayList<ByteArray?>() // the original bytes of parsed strings; null = encode on write
    private val index = HashMap<String, Int>()
    private var flags = if (utf8) UTF8_FLAG else 0
    private var styleCount = 0
    private var styleOffsets = IntArray(0)
    private var styleData = ByteArray(0) // spans and their END markers, verbatim
    private var original: ByteArray? = null
    private var parsedCount = 0

    val size: Int get() = strings.size

    operator fun get(i: Int): String = strings[i]

    fun add(s: String): Int = index.getOrPut(s) { addNew(s) }

    fun addNew(s: String): Int {
        strings += s
        encoded += null
        return strings.size - 1
    }

    fun write(out: LeBuffer) {
        val kept = original
        if (kept != null && strings.size == parsedCount) {
            out.bytes(kept)
            return
        }
        val n = strings.size
        out.chunk(Chunk.STRING_POOL, HEADER_SIZE) { start ->
            u32(n) // stringCount
            u32(styleCount)
            u32(flags)
            u32(HEADER_SIZE + 4 * n + 4 * styleCount) // stringsStart, from the chunk start
            val stylesStartAt = size
            u32(0) // stylesStart: patched when there are styles
            val offsets = size
            zeros(4 * n)
            for (o in styleOffsets) u32(o) // relative to stylesStart, unchanged
            val data = size
            strings.forEachIndexed { i, s ->
                setU32(offsets + 4 * i, size - data)
                val e = encoded[i]
                when {
                    e != null -> bytes(e)
                    utf8 -> writeUtf8(this, s)
                    else -> writeUtf16(this, s)
                }
            }
            align4()
            if (styleCount > 0) {
                setU32(stylesStartAt, size - start)
                bytes(styleData)
                align4()
            }
            check(size - start >= HEADER_SIZE)
        }
    }

    private fun writeUtf16(out: LeBuffer, s: String) {
        val len = s.length
        // Lengths above 0x7FFF take two u16s, the first with its high bit set.
        if (len > 0x7FFF) {
            require(len <= 0x7FFF_FFFF)
            out.u16(0x8000 or (len ushr 16)).u16(len and 0xFFFF)
        } else {
            out.u16(len)
        }
        for (c in s) out.u16(c.code)
        out.u16(0)
    }

    private fun writeUtf8(out: LeBuffer, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        // UTF-8 pools store the UTF-16 length, then the byte length, each in one or two bytes (high bit = two).
        utf8Length(out, s.length)
        utf8Length(out, bytes.size)
        out.bytes(bytes).u8(0)
    }

    private fun utf8Length(out: LeBuffer, len: Int) {
        require(len <= 0x7FFF) { "string too long for a UTF-8 string pool ($len)" }
        if (len > 0x7F) out.u8(0x80 or (len ushr 8)).u8(len and 0xFF) else out.u8(len)
    }

    companion object {
        private const val HEADER_SIZE = 28
        private const val UTF8_FLAG = 1 shl 8
        private const val SORTED_FLAG = 1

        /** Reads the pool chunk at [at] in [b]. */
        fun parse(b: ByteArray, at: Int): StringPool {
            val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            fun u16(p: Int) = buf.getShort(p).toInt() and 0xFFFF
            fun u8(p: Int) = b[p].toInt() and 0xFF
            require(at >= 0 && at + HEADER_SIZE <= b.size && u16(at) == Chunk.STRING_POOL) { "no string pool at $at" }
            val headerSize = u16(at + 2)
            val chunkSize = buf.getInt(at + 4)
            require(headerSize >= HEADER_SIZE && chunkSize >= headerSize && at.toLong() + chunkSize <= b.size) {
                "bad string pool header at $at"
            }
            val end = at + chunkSize
            val count = buf.getInt(at + 8)
            val styles = buf.getInt(at + 12)
            val flags = buf.getInt(at + 16)
            val stringsStart = buf.getInt(at + 20)
            val stylesStart = buf.getInt(at + 24)
            require(count >= 0 && styles in 0..count && at.toLong() + headerSize + 4L * (count + styles) <= end) {
                "bad string pool counts at $at"
            }
            val utf8 = flags and UTF8_FLAG != 0
            val pool = StringPool(utf8)
            // Appending would break a sorted pool's binary search; aapt2 never sets the flag anyway.
            pool.flags = flags and SORTED_FLAG.inv()
            val dataEnd = if (styles > 0) at + stylesStart else end
            for (i in 0 until count) {
                val start = at + stringsStart + buf.getInt(at + headerSize + 4 * i)
                require(start in at + headerSize until dataEnd) { "string $i outside its pool" }
                var p = start
                val text: String
                if (utf8) {
                    p += if (u8(p) and 0x80 != 0) 2 else 1 // UTF-16 length
                    var n = u8(p++)
                    if (n and 0x80 != 0) n = (n and 0x7F shl 8) or u8(p++)
                    require(p + n < dataEnd && b[p + n].toInt() == 0) { "string $i not terminated" }
                    text = String(b, p, n, Charsets.UTF_8)
                    p += n + 1
                } else {
                    var n = u16(p)
                    p += 2
                    if (n and 0x8000 != 0) {
                        n = (n and 0x7FFF shl 16) or u16(p)
                        p += 2
                    }
                    require(p.toLong() + 2L * n + 2 <= dataEnd && u16(p + 2 * n) == 0) { "string $i not terminated" }
                    text = String(CharArray(n) { buf.getChar(p + 2 * it) })
                    p += 2 * n + 2
                }
                pool.strings += text
                pool.encoded += b.copyOfRange(start, p)
                // A styled string (index < styles) must not stand in for a plain one.
                if (i >= styles) pool.index.putIfAbsent(text, i)
            }
            if (styles > 0) {
                require(stylesStart in headerSize until chunkSize) { "bad styles start" }
                pool.styleCount = styles
                pool.styleOffsets = IntArray(styles) { buf.getInt(at + headerSize + 4 * count + 4 * it) }
                pool.styleData = b.copyOfRange(at + stylesStart, end)
            }
            pool.original = b.copyOfRange(at, end)
            pool.parsedCount = count
            return pool
        }
    }
}
