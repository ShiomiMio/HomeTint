// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import moe.shiomi.hometint.format.bestEffort

/**
 * Files that must never be left half written (the configuration, library lists, pack records): written to a temporary
 * file beside them, synced to storage, then moved over the old one in one step; a failed move throws and leaves the old
 * file as it was. [writeKeepingPrevious] keeps the version it replaces as "<name>.bak", and [read] falls back to it.
 */
internal object Durable {
    /** What [read] found. */
    sealed interface Read<out T> {
        /** Neither the file nor its previous copy is there (nothing was ever saved). */
        data object Missing : Read<Nothing>

        /** [value] read; [fromPrevious]: from the previous copy, the file itself being unreadable or gone. */
        data class Ok<T>(val value: T, val fromPrevious: Boolean = false) : Read<T>

        /** The file is there but can't be read, and no readable previous copy either: nothing may be saved over it. */
        data object Unreadable : Read<Nothing>
    }

    /** The previous version of [f], kept by [writeKeepingPrevious]. */
    fun previous(f: File) = File(f.path + ".bak")

    /** [bytes] into [f], whole or not at all. Throws when it didn't go through ([f] then stays as it was). */
    fun write(f: File, bytes: ByteArray) {
        val dir = f.absoluteFile.parentFile ?: throw IOException("no folder for ${f.name}")
        dir.mkdirs()
        val tmp = File.createTempFile(f.name + ".", ".tmp", dir)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            move(tmp, f)
            syncDir(dir)
        } finally {
            tmp.delete()
        }
    }

    /**
     * As [write], keeping what [f] held as [previous]. Only call it while [f] is known good (read whole, or written by
     * HomeTint): [read] moves an unreadable file aside, so a damaged file never replaces a good previous copy.
     */
    fun writeKeepingPrevious(f: File, bytes: ByteArray) {
        val dir = f.absoluteFile.parentFile ?: throw IOException("no folder for ${f.name}")
        dir.mkdirs()
        val tmp = File.createTempFile(f.name + ".", ".tmp", dir)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            // (Between the two moves only the previous copy and the new one exist, both whole: read falls back to it.)
            if (f.isFile) move(f, previous(f))
            move(tmp, f)
            syncDir(dir)
        } finally {
            tmp.delete()
        }
    }

    /**
     * [f] read with [parse] (which throws when the content isn't what it should be), else its previous copy. When [f] is
     * unreadable and the previous copy isn't, [f] is moved aside ([setAside]) so the next write keeps the good copy.
     */
    fun <T> read(f: File, parse: (ByteArray) -> T): Read<T> {
        val main = attempt(f, parse)
        if (main is Read.Ok) return main
        val prev = attempt(previous(f), parse)
        if (prev is Read.Ok) {
            if (main is Read.Unreadable) setAside(f)
            return Read.Ok(prev.value, fromPrevious = true)
        }
        return if (main is Read.Missing && prev is Read.Missing) Read.Missing else Read.Unreadable
    }

    private fun <T> attempt(f: File, parse: (ByteArray) -> T): Read<T> {
        if (!f.exists()) return Read.Missing
        return try {
            Read.Ok(parse(f.readBytes()))
        } catch (_: Exception) {
            Read.Unreadable
        } catch (_: OutOfMemoryError) {
            Read.Unreadable
        }
    }

    /**
     * Moves damaged [f] out of the way as "<name>.broken-<time>", which nothing ever deletes (it may still be
     * recovered by hand); returns where it went, or null when it couldn't be moved.
     */
    fun setAside(f: File): File? {
        if (!f.exists()) return null
        val to = File(f.path + ".broken-" + System.currentTimeMillis())
        return runCatching { move(f, to); to }.getOrNull()
    }

    /**
     * As [setAside], but a copy: [f] stays where it is until something replaces it. Throws when the copy can't be made;
     * null when there is no [f].
     */
    fun copyAside(f: File): File? {
        if (!f.exists()) return null
        val to = File(f.path + ".broken-" + System.currentTimeMillis())
        Files.copy(f.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return to
    }

    /** Whether [name] is a file [setAside] made (cleanups leave those alone). */
    fun isSetAside(name: String) = name.contains(".broken-")

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** The folder's entry for the moved file on storage too (best effort: not every system opens folders this way). */
    private fun syncDir(dir: File) {
        bestEffort { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
