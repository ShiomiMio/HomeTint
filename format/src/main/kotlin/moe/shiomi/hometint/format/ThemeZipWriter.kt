// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * A zip as Huawei's and Honor's own themes are written: every entry with its CRC and sizes in its local header (no
 * data descriptors after the data, which java.util.zip writes for compressed entries), folders as stored entries of
 * their own, the time of writing. Theme apps that read a theme as a stream find each entry's size where they look
 * for it. A file in a folder gets the folder's entry first when it has none yet: Huawei's and Honor's launchers take an
 * icon's layers ("<name>/foreground.png") only when "<name>/" is an entry of its own. Each entry is compressed whole before it is written: in memory, or in a temporary file once it is large.
 * Not thread-safe; [close] writes the central directory (and closes the stream given).
 */
class ThemeZipWriter(out: OutputStream, time: Long = System.currentTimeMillis()) : Closeable {
    private val out = Counting(out.buffered(64 shl 10))
    private val central = ByteArrayOutputStream()
    private val names = HashSet<String>()
    private var entries = 0
    private var closed = false

    /**
     * Most entries (folders counted): one that would go past it is not written ([put] and [folder] say false). Huawei's
     * and Honor's theme apps unzip an icons module of at most 20000 entries.
     */
    var limit = Int.MAX_VALUE

    /**
     * Most bytes of the zip (its directory counted): an entry that would take it past that is not written ([put] says
     * false). Honor's theme app takes no theme file over 100 MiB where it has no size capability.
     */
    var byteLimit = Long.MAX_VALUE

    /** Each file entry's CRC-32 as it is written, by its name, when set (HwtTheme's sum of an icons module). */
    var crcs: MutableMap<String, Long>? = null

    /** Entries written so far, folders counted. */
    val count: Int get() = entries

    /** The zip's bytes so far, its directory and end counted. */
    val size: Long get() = out.count + central.size() + END
    private val dosTime: Int
    private val dosDate: Int

    init {
        // (Gregorian whatever the locale: a zip's dates are.)
        val c = GregorianCalendar().apply { timeInMillis = time }
        val year = c.get(Calendar.YEAR).coerceIn(1980, 2107)
        dosDate = ((year - 1980) shl 9) or ((c.get(Calendar.MONTH) + 1) shl 5) or c.get(Calendar.DAY_OF_MONTH)
        dosTime = (c.get(Calendar.HOUR_OF_DAY) shl 11) or (c.get(Calendar.MINUTE) shl 5) or (c.get(Calendar.SECOND) / 2)
    }

    /** Whether an entry of [name] was written. */
    fun has(name: String): Boolean = name in names

    /** Folder [name] ("preview/") as an entry of its own; false when it is there already. */
    fun folder(name: String): Boolean {
        val n = if (name.endsWith('/')) name else "$name/"
        if (n in names || entries >= limit) return false
        names += n
        header(n, STORED, 0, 0, 0, directory = true)
        return true
    }

    /**
     * Whether all of [files] would be written: none named already, and within [limit] and [byteLimit] as they are at most
     * (deflate's stored blocks: 5 bytes each 16 KB more than the bytes).
     */
    fun fits(files: List<Pair<String, ByteArray>>): Boolean {
        val added = HashSet<String>()
        var grows = 0L
        for ((name, bytes) in files) {
            if (name in names || !added.add(name)) return false
            var slash = name.indexOf('/')
            while (slash > 0) {
                val f = name.substring(0, slash + 1)
                if (f !in names && added.add(f)) grows += 76L + 2 * f.toByteArray(Charsets.UTF_8).size
                slash = name.indexOf('/', slash + 1)
            }
            grows += 76L + 2 * name.toByteArray(Charsets.UTF_8).size + bytes.size + 5L * (bytes.size / 16_000 + 1)
        }
        return entries + added.size <= limit && (byteLimit == Long.MAX_VALUE || size + grows <= byteLimit)
    }

    /**
     * [bytes] as entry [name], compressed at [level] (or [STORE]d); false when there is one of that name already.
     * [folders]: with an entry of its own for each folder [name] is in (launchers take a theme's layers only with one);
     * false for an entry copied from a zip, whose folders are as that zip has them.
     */
    fun put(name: String, bytes: ByteArray, level: Int = Deflater.BEST_COMPRESSION, folders: Boolean = true): Boolean =
        put(name, bytes.inputStream(), level, folders)

    /**
     * What [input] gives (read to its end, not closed) as entry [name]; false when there is one already (nothing read)
     * or past [limit] (nothing read) or [byteLimit] (read, nothing written).
     */
    fun put(name: String, input: InputStream, level: Int = Deflater.BEST_COMPRESSION, folders: Boolean = true): Boolean {
        if (name in names) return false
        val newFolders = ArrayList<String>(1)
        var slash = if (folders) name.indexOf('/') else -1
        while (slash > 0) {
            name.substring(0, slash + 1).takeIf { it !in names }?.let(newFolders::add)
            slash = name.indexOf('/', slash + 1)
        }
        if (entries + newFolders.size + 1 > limit) return false
        Spill().use { data ->
            val crc = CRC32()
            var size = 0L
            val buf = ByteArray(64 shl 10)
            val deflater = if (level == STORE) null else Deflater(level, true)
            try {
                val sink: OutputStream = if (deflater == null) data else DeflaterOutputStream(data, deflater, 64 shl 10)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    crc.update(buf, 0, n)
                    size += n
                    sink.write(buf, 0, n)
                }
                if (sink is DeflaterOutputStream) sink.finish()
            } finally {
                deflater?.end()
            }
            // (Each entry: a local header and one in the directory, 76 bytes and its name twice.)
            val grows = (newFolders + name).sumOf { 76L + 2 * it.toByteArray(Charsets.UTF_8).size } + data.size
            if (byteLimit != Long.MAX_VALUE && this.size + grows > byteLimit) return false
            for (f in newFolders) { val _ = folder(f) }
            names += name
            crcs?.put(name, crc.value)
            header(name, if (deflater == null) STORED else DEFLATED, crc.value, data.size, size, directory = false)
            data.copyTo(out)
        }
        return true
    }

    private fun header(name: String, method: Int, crc: Long, compressed: Long, size: Long, directory: Boolean) {
        check(!closed)
        val n = name.toByteArray(Charsets.UTF_8)
        if (++entries > 0xFFFF || n.size > 0xFFFF || compressed > MAX || size > MAX || out.count > MAX) throw HwtTheme.TooLargeException()
        // (Plain ASCII names, as Huawei's themes have, without the UTF-8 flag.)
        val flags = if (n.size == name.length) 0 else 0x800
        val needed = if (method == DEFLATED) 20 else 10
        val offset = out.count
        val local = Le()
        local.i32(0x04034b50).i16(needed).i16(flags).i16(method).i16(dosTime).i16(dosDate)
            .i32(crc).i32(compressed).i32(size).i16(n.size).i16(0)
        out.write(local.bytes())
        out.write(n)
        val c = Le()
        c.i32(0x02014b50).i16(20).i16(needed).i16(flags).i16(method).i16(dosTime).i16(dosDate)
            .i32(crc).i32(compressed).i32(size).i16(n.size).i16(0).i16(0).i16(0).i16(0)
            .i32(if (directory) 0x10 else 0).i32(offset)
        central.write(c.bytes())
        central.write(n)
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            val start = out.count
            if (start > MAX) throw HwtTheme.TooLargeException()
            central.writeTo(out)
            out.write(Le().i32(0x06054b50).i16(0).i16(0).i16(entries).i16(entries).i32(central.size().toLong()).i32(start).i16(0).bytes())
        } finally {
            out.close()
        }
    }

    companion object {
        /** Level for an entry stored as it is. */
        const val STORE = -2
        private const val STORED = 0
        private const val DEFLATED = 8
        /** Largest size or offset a zip without ZIP64 records holds. */
        private const val MAX = 0xFFFFFFFFL
        /** Most bytes of an entry kept in memory while it is compressed. */
        private const val IN_MEMORY = 8 shl 20
        /** Bytes of the end of central directory record. */
        private const val END = 22
    }

    /** Little-endian fields. */
    private class Le {
        private val b = ByteArrayOutputStream(64)
        fun i16(v: Int) = apply { b.write(v and 0xFF); b.write((v ushr 8) and 0xFF) }
        fun i32(v: Long) = apply { for (s in 0..3) b.write(((v ushr (8 * s)) and 0xFF).toInt()) }
        fun i32(v: Int) = i32(v.toLong() and 0xFFFFFFFFL)
        fun bytes(): ByteArray = b.toByteArray()
    }

    private class Counting(private val o: OutputStream) : OutputStream() {
        var count = 0L
            private set
        override fun write(b: Int) { o.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { o.write(b, off, len); count += len }
        override fun flush() = o.flush()
        override fun close() = o.close()
    }

    /** Bytes kept in memory up to [IN_MEMORY], in a temporary file past that (deleted when closed). */
    private class Spill : OutputStream() {
        private var memory: ByteArrayOutputStream? = ByteArrayOutputStream(64 shl 10)
        private var file: File? = null
        private var stream: OutputStream? = null
        var size = 0L
            private set

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            val m = memory
            val out = if (m != null && m.size() + len > IN_MEMORY) {
                val f = File.createTempFile("hwt", ".part").also { file = it }
                FileOutputStream(f).buffered(64 shl 10).also { m.writeTo(it); stream = it; memory = null }
            } else m ?: checkNotNull(stream) { "written after copyTo" }
            out.write(b, off, len)
            size += len
        }

        fun copyTo(to: OutputStream) {
            memory?.let { it.writeTo(to); return }
            stream?.close()
            stream = null
            checkNotNull(file) { "bytes not in memory are in a file" }.inputStream().use { it.copyTo(to, 64 shl 10) }
        }

        override fun close() {
            bestEffort { stream?.close() }
            file?.delete()
        }
    }
}
