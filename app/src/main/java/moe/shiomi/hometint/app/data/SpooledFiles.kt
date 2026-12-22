// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * A pack's files by their paths, in the order they were first added, kept in [spool] instead of in memory: a library
 * with thousands of icons makes a pack larger than an app may use. Each value is read when it is asked for. Files may
 * be read and replaced from several threads. Closing it deletes [spool].
 */
internal class SpooledFiles(private val spool: File) : AbstractMutableMap<String, ByteArray>(), Closeable {
    private class Place(val at: Long, val size: Int)

    private val places = LinkedHashMap<String, Place>()
    private val data = RandomAccessFile(spool, "rw").apply { setLength(0) }

    @Synchronized
    override fun put(key: String, value: ByteArray): ByteArray? {
        val at = data.length()
        data.seek(at)
        data.write(value)
        // (What it replaces isn't read back: nobody asks for it.)
        places[key] = Place(at, value.size)
        return null
    }

    @Synchronized
    override fun get(key: String): ByteArray? = places[key]?.let { p ->
        ByteArray(p.size).also {
            data.seek(p.at)
            data.readFully(it)
        }
    }

    @Synchronized
    override fun containsKey(key: String): Boolean = key in places

    override val size: Int @Synchronized get() = places.size

    /** For going through them once they are all added; what an entry holds is read as it is reached. */
    override val entries: MutableSet<MutableMap.MutableEntry<String, ByteArray>> = object : AbstractMutableSet<MutableMap.MutableEntry<String, ByteArray>>() {
        override val size: Int get() = this@SpooledFiles.size

        override fun add(element: MutableMap.MutableEntry<String, ByteArray>): Boolean = throw UnsupportedOperationException()

        override fun iterator(): MutableIterator<MutableMap.MutableEntry<String, ByteArray>> {
            val paths = synchronized(this@SpooledFiles) { places.keys.toList() }.iterator()
            return object : MutableIterator<MutableMap.MutableEntry<String, ByteArray>> {
                override fun hasNext(): Boolean = paths.hasNext()
                override fun next(): MutableMap.MutableEntry<String, ByteArray> = paths.next().let { java.util.AbstractMap.SimpleEntry(it, getValue(it)) }
                override fun remove(): Unit = throw UnsupportedOperationException()
            }
        }
    }

    override fun close() {
        data.close()
        spool.delete()
    }
}
