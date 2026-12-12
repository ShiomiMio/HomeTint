// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Writes an unsigned APK (a plain zip) straight into [file]: AndroidManifest.xml first, then entries in the order
 * they are added. Only the central directory records stay in memory, so packs with thousands of images do not.
 * Stored entries (always resources.arsc; by default already-compressed images) start on a 4-byte boundary, padded with
 * the Android alignment extra field as zipalign/apksigner do; sizes and CRCs are in the local headers (no data
 * descriptors); no zip64, so up to 65535 entries and 4 GiB.
 *
 * ```
 * ApkWriter.write(out, manifest, key, cert) {
 *     add("resources.arsc", table.build())
 *     add("res/xml/appfilter.xml", appfilter)
 * }
 * ```
 * or, in two steps: `ApkWriter(unsigned, manifest).use { …; it.finish() }` and then [sign].
 */
class ApkWriter(private val file: File, manifest: ByteArray) : Closeable {
    private val channel: FileChannel = FileChannel.open(file.toPath(), CREATE, TRUNCATE_EXISTING, WRITE)
    private var pos = 0L
    private val records = ArrayList<Record>()
    private val names = HashSet<String>()
    private var finished = false
    private var closed = false
    private var failed = false // an entry broke off half-written: the zip must not be finished
    private val buffer = ByteArray(64 * 1024)
    private val deflated = ByteArray(64 * 1024)

    private class Record(
        val name: ByteArray, val flags: Int, val method: Int, val crc: Int, val compressed: Long, val size: Long,
        val offset: Long,
    )

    init {
        try {
            add(MANIFEST, manifest, compress = true)
        } catch (t: Throwable) {
            channel.close()
            throw t
        }
    }

    fun add(name: String, data: ByteArray, compress: Boolean = compressByDefault(name)) =
        add(name, ByteArrayInputStream(data), compress)

    fun add(name: String, source: File, compress: Boolean = compressByDefault(name)) =
        source.inputStream().use { add(name, it, compress) }

    /**
     * Streams [input] into the zip once; its CRC and sizes are filled into the local header afterwards. If reading
     * [input] fails, the writer cannot be finished any more.
     */
    fun add(name: String, input: InputStream, compress: Boolean = compressByDefault(name)) {
        check(!finished && !closed && !failed) { if (failed) "an earlier entry failed" else "already finished" }
        require(name.isNotEmpty() && !name.startsWith("/") && !name.contains('\\') && !name.endsWith("/") &&
            name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "entry name: $name" }
        check(records.size < 0xFFFF) { "too many entries" }
        require(names.add(name)) { "duplicate entry $name" }
        try {
            write(name, input, compress)
        } catch (t: Throwable) {
            failed = true
            throw t
        }
    }

    /**
     * [e] of [from] as it is stored there: a stored entry stays stored (aligned), a deflated one is copied byte for
     * byte with its CRC and sizes, without inflating and deflating it again.
     */
    fun copy(from: RawZip, e: RawZip.Entry) {
        if (e.method == STORED) return from.raw(e).use { add(e.name, it, compress = false) }
        require(e.method == DEFLATED) { "method ${e.method} of ${e.name}" }
        if (e.name == RESOURCES) return add(e.name, from.bytes(e)) // must be stored
        check(!finished && !closed && !failed) { if (failed) "an earlier entry failed" else "already finished" }
        val name = e.name
        require(name.isNotEmpty() && !name.startsWith("/") && !name.contains('\\') && !name.endsWith("/") &&
            name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "entry name: $name" }
        check(records.size < 0xFFFF) { "too many entries" }
        require(names.add(name)) { "duplicate entry $name" }
        try {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val flags = if (nameBytes.size != name.length) 0x0800 else 0
            val headerAt = pos
            val header = LeBuffer(LOCAL_HEADER + nameBytes.size)
                .u32(0x04034b50).u16(20).u16(flags).u16(DEFLATED).u16(DOS_TIME).u16(DOS_DATE)
                .u32(e.crc).u32(e.compressedSize).u32(e.size)
                .u16(nameBytes.size).u16(0).bytes(nameBytes)
            write(header.toByteArray())
            val dataAt = pos
            from.raw(e).use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    write(buffer, n)
                }
            }
            check(pos - dataAt == e.compressedSize) { "short copy of $name" }
            check(pos <= MAX_U32) { "zip64 is not supported" }
            records += Record(nameBytes, flags, DEFLATED, e.crc.toInt(), e.compressedSize, e.size, headerAt)
        } catch (t: Throwable) {
            failed = true
            throw t
        }
    }

    private fun write(name: String, input: InputStream, compress: Boolean) {
        val stored = !compress || name == RESOURCES
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val flags = if (nameBytes.size != name.length) 0x0800 else 0 // bit 11: UTF-8 name
        val method = if (stored) STORED else DEFLATED
        val headerAt = pos

        val extra = LeBuffer(16)
        if (stored) {
            // Extra field 0xD935: u16 alignment, then zeros so the data begins on an ALIGNMENT boundary.
            val pad = ((ALIGNMENT - (headerAt + LOCAL_HEADER + nameBytes.size + 6) % ALIGNMENT) % ALIGNMENT).toInt()
            extra.u16(ALIGNMENT_EXTRA_ID).u16(2 + pad).u16(ALIGNMENT).zeros(pad)
        }
        val header = LeBuffer(LOCAL_HEADER + nameBytes.size + extra.size)
            .u32(0x04034b50).u16(if (stored) 10 else 20).u16(flags).u16(method).u16(DOS_TIME).u16(DOS_DATE)
            .u32(0).u32(0).u32(0) // crc, compressed size, size: patched below
            .u16(nameBytes.size).u16(extra.size).bytes(nameBytes).buffer(extra)
        write(header.toByteArray())
        val dataAt = pos
        if (stored) check(dataAt % ALIGNMENT == 0L)

        val crc = CRC32()
        var size = 0L
        val deflater = if (stored) null else Deflater(Deflater.DEFAULT_COMPRESSION, true) // raw deflate, no zlib header
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                crc.update(buffer, 0, n)
                size += n
                if (deflater == null) {
                    write(buffer, n)
                } else {
                    deflater.setInput(buffer, 0, n)
                    while (!deflater.needsInput()) write(deflated, deflater.deflate(deflated))
                }
            }
            if (deflater != null) {
                deflater.finish()
                while (!deflater.finished()) write(deflated, deflater.deflate(deflated))
            }
        } finally {
            deflater?.end()
        }
        val compressed = pos - dataAt
        check(size <= MAX_U32 && compressed <= MAX_U32 && pos <= MAX_U32) { "zip64 is not supported" }
        val patch = LeBuffer(12).u32(crc.value).u32(compressed).u32(size).toByteArray()
        writeAt(patch, headerAt + 14)
        records += Record(nameBytes, flags, method, crc.value.toInt(), compressed, size, headerAt)
    }

    /** Writes the central directory and its end record; the file is then a complete unsigned APK. */
    fun finish() {
        check(!finished && !closed && !failed) { if (failed) "an earlier entry failed" else "already finished" }
        val cdAt = pos
        for (r in records) {
            val cd = LeBuffer(CENTRAL_HEADER + r.name.size)
                .u32(0x02014b50).u16(20).u16(if (r.method == STORED) 10 else 20) // made by 2.0, needed
                .u16(r.flags).u16(r.method).u16(DOS_TIME).u16(DOS_DATE)
                .u32(r.crc).u32(r.compressed).u32(r.size)
                .u16(r.name.size).u16(0).u16(0) // name, extra, comment lengths
                .u16(0).u16(0).u32(0) // disk, internal attributes, external attributes
                .u32(r.offset).bytes(r.name)
            write(cd.toByteArray())
        }
        val cdSize = pos - cdAt
        check(pos <= MAX_U32) { "zip64 is not supported" }
        write(eocd(records.size, cdSize, cdAt))
        finished = true
        close()
    }

    override fun close() {
        if (closed) return
        closed = true
        channel.close()
    }

    private fun write(bytes: ByteArray, len: Int = bytes.size) {
        writeAt(bytes, pos, len)
        pos += len
    }

    private fun writeAt(bytes: ByteArray, at: Long, len: Int = bytes.size) {
        val b = ByteBuffer.wrap(bytes, 0, len)
        var p = at
        while (b.hasRemaining()) p += channel.write(b, p)
    }

    companion object {
        const val MANIFEST = "AndroidManifest.xml"
        const val RESOURCES = "resources.arsc"

        /** Stored entries start on this boundary (resources.arsc must be 4-byte aligned for targetSdk ≥ 30). */
        private const val ALIGNMENT = 4

        internal const val STORED = 0
        internal const val DEFLATED = 8
        internal const val LOCAL_HEADER = 30
        internal const val CENTRAL_HEADER = 46
        private const val ALIGNMENT_EXTRA_ID = 0xD935
        private const val DOS_TIME = 0
        private const val DOS_DATE = (1 shl 5) or 1 // 1980-01-01, like aapt2
        private const val MAX_U32 = 0xFFFF_FFFFL

        /** resources.arsc and already-compressed images are stored, everything else deflated. */
        private fun compressByDefault(name: String): Boolean {
            if (name == RESOURCES) return false
            val ext = name.substringAfterLast('/').substringAfterLast('.', "").lowercase()
            return ext !in setOf("png", "jpg", "jpeg", "webp", "gif")
        }

        internal fun eocd(entries: Int, cdSize: Long, cdOffset: Long): ByteArray = LeBuffer(22)
            .u32(0x06054b50).u16(0).u16(0) // signature, this disk, disk with the central directory
            .u16(entries).u16(entries).u32(cdSize).u32(cdOffset).u16(0) // no comment
            .toByteArray()

        /**
         * Signs [unsigned] into [signed] with APK Signature Scheme v2 and, when [v3], also v3. [key] is only used
         * through java.security.Signature (an AndroidKeyStore key works): EC keys sign with ECDSA-SHA256, RSA keys
         * with RSASSA-PKCS1-v1_5-SHA256. [cert] is the certificate of that key.
         */
        fun sign(unsigned: File, signed: File, key: PrivateKey, cert: X509Certificate, v3: Boolean = true) =
            ApkSigning.sign(unsigned, signed, key, cert, v3)

        /**
         * Writes a signed APK to [out] in one go: the entries [block] adds go to a temporary unsigned APK next to
         * [out], which is signed into [out] and deleted. If signing fails, the partly written [out] is deleted.
         */
        fun write(
            out: File, manifest: ByteArray, key: PrivateKey, cert: X509Certificate, v3: Boolean = true,
            block: ApkWriter.() -> Unit,
        ) {
            val tmp = File(out.absoluteFile.parentFile, out.name + ".unsigned")
            try {
                ApkWriter(tmp, manifest).use {
                    it.block()
                    it.finish()
                }
                try {
                    sign(tmp, out, key, cert, v3)
                } catch (t: Throwable) {
                    out.delete() // a half-written APK
                    throw t
                }
            } finally {
                tmp.delete()
            }
        }
    }
}
