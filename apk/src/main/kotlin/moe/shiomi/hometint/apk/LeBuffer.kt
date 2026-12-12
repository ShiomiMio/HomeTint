// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

/** A growable little-endian byte buffer; every Android binary format here is little-endian. */
internal class LeBuffer(initial: Int = 256) {
    private var bytes = ByteArray(initial.coerceAtLeast(16))
    var size = 0
        private set

    private fun room(n: Int) {
        if (size + n <= bytes.size) return
        var cap = bytes.size
        while (cap < size + n) cap = Math.multiplyExact(cap, 2)
        bytes = bytes.copyOf(cap)
    }

    fun u8(v: Int): LeBuffer {
        room(1)
        bytes[size++] = v.toByte()
        return this
    }

    fun u16(v: Int): LeBuffer {
        require(v in 0..0xFFFF) { "u16 out of range: $v" }
        room(2)
        bytes[size++] = v.toByte()
        bytes[size++] = (v ushr 8).toByte()
        return this
    }

    fun u32(v: Int): LeBuffer {
        room(4)
        bytes[size++] = v.toByte()
        bytes[size++] = (v ushr 8).toByte()
        bytes[size++] = (v ushr 16).toByte()
        bytes[size++] = (v ushr 24).toByte()
        return this
    }

    fun u32(v: Long): LeBuffer {
        require(v in 0..0xFFFF_FFFFL) { "u32 out of range: $v" }
        return u32(v.toInt())
    }

    fun u64(v: Long): LeBuffer {
        u32((v and 0xFFFF_FFFFL).toInt())
        return u32((v ushr 32).toInt())
    }

    fun bytes(b: ByteArray, off: Int = 0, len: Int = b.size - off): LeBuffer {
        room(len)
        System.arraycopy(b, off, bytes, size, len)
        size += len
        return this
    }

    fun buffer(b: LeBuffer): LeBuffer = bytes(b.bytes, 0, b.size)

    fun zeros(n: Int): LeBuffer {
        room(n)
        size += n // the array is zero beyond size: it only grows and is never rewound
        return this
    }

    fun align4(): LeBuffer = zeros((4 - size % 4) % 4)

    private fun setU16(at: Int, v: Int) {
        require(v in 0..0xFFFF && at + 2 <= size)
        bytes[at] = v.toByte()
        bytes[at + 1] = (v ushr 8).toByte()
    }

    fun setU32(at: Int, v: Int) {
        require(at + 4 <= size)
        bytes[at] = v.toByte()
        bytes[at + 1] = (v ushr 8).toByte()
        bytes[at + 2] = (v ushr 16).toByte()
        bytes[at + 3] = (v ushr 24).toByte()
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    /** Bytes written as a ResChunk_header chunk: writes the header, runs [body], then patches the chunk size. */
    inline fun chunk(type: Int, headerSize: Int, body: LeBuffer.(start: Int) -> Unit): LeBuffer {
        val start = size
        u16(type).u16(headerSize).u32(0)
        body(start)
        setU32(start + 4, size - start)
        return this
    }
}
