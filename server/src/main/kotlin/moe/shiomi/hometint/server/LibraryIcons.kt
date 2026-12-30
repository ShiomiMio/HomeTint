// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.LibraryZip
import java.io.File

/**
 * Every icon of a library, read from its kept zip when a page asks (nothing is unpacked or kept besides it, so libraries
 * uploaded before this show all their icons too). The list is the app's import preview's: Monet icons, then colour
 * icons, each as the zip orders them, an app sharing another's icon through an alias listed with that icon again.
 * Images are the entries the upload check takes ([Validator.usable]), each at most [MAX_BYTES] (an icon is a few KB; a
 * larger one shows as its empty cell). Images read are kept in memory up to [cacheBytes], the latest used; so are the
 * lists of up to [max] libraries, with [maxListed] icons and images in all.
 */
internal class LibraryIcons(private val files: File, private val max: Int = 32, private val maxListed: Int = 100_000, private val cacheBytes: Long = 16L shl 20) {
    /**
     * One icon shown: "mono" or "color", the image it shows ([Index.images]; -1 for one too large to serve) and the app
     * it is for (null: none named).
     */
    class Cell(val kind: String, val image: Int, val app: String?)

    /** A zip's images ([LibraryZip.Item]s, each served once) and the icons shown with them, Monet first. */
    class Index(val images: List<LibraryZip.Item>, val cells: List<Cell>) {
        val size get() = images.size + cells.size
    }

    // (A few libraries' lists, the latest used kept: a page asks for one list and then each of its images. By what is in
    // them too: one library's may be thousands of times another's.)
    private val cache = LinkedHashMap<String, Index>(16, .75f, true)

    /** Keeps [built] as [sha]'s and drops the least recently used lists until the rest is within the limits (the newest always stays). */
    private fun keep(sha: String, built: Index) = synchronized(cache) {
        cache[sha] = built
        var listed = cache.values.sumOf { it.size }
        val oldest = cache.entries.iterator()
        while ((cache.size > max || listed > maxListed) && cache.size > 1) {
            listed -= oldest.next().value.size
            oldest.remove()
        }
    }

    /** The icons of the zip named [sha] (its SHA-256); null when it isn't kept or can't be read. */
    fun index(sha: String): Index? {
        synchronized(cache) { cache[sha]?.let { return it } }
        val built = runCatching { build(File(files, "$sha.zip")) }.getOrNull() ?: return null
        keep(sha, built)
        return built
    }

    // Images read, the latest used kept, at most [cacheBytes] in all (see [remember]).
    private val read = LinkedHashMap<String, Pair<String, ByteArray>>(64, .75f, true)
    private var readBytes = 0L

    /** Keeps [got] as [key] and drops the least recently used images until the total is within [cacheBytes] again. */
    private fun remember(key: String, got: Pair<String, ByteArray>) = synchronized(read) {
        read.put(key, got)?.let { readBytes -= it.second.size }
        readBytes += got.second.size
        val oldest = read.entries.iterator()
        while (readBytes > cacheBytes && read.size > 1 && oldest.hasNext()) {
            val e = oldest.next()
            if (e.key == key) continue
            readBytes -= e.value.second.size
            oldest.remove()
        }
    }

    /** Image [n] of the zip named [sha]: its type and bytes; null when there is none (or it is over [MAX_BYTES]). */
    fun image(sha: String, n: Int): Pair<String, ByteArray>? {
        val key = "$sha/$n"
        synchronized(read) { read[key]?.let { return it } }
        val item = index(sha)?.images?.getOrNull(n) ?: return null
        val file = File(files, "$sha.zip")
        if (!file.isFile) return null
        val got = runCatching {
            LibraryZip.open(file).use { z ->
                val e = z.getEntry(item.raw) ?: return null
                val bytes = z.getInputStream(e).use { LibraryZip.readLimited(it, MAX_BYTES) } ?: return null
                (if (item.path.lowercase().endsWith(".webp")) "image/webp" else "image/png") to bytes
            }
        }.getOrNull() ?: return null
        remember(key, got)
        return got
    }

    private fun build(file: File): Index? {
        if (!file.isFile) return null
        LibraryZip.open(file).use { z ->
            val scan = LibraryZip.scan(z, Validator.usable(z))
            val mono = scan.items.filter { it.kind == LibraryZip.Kind.MONO }
            val color = scan.items.filter { it.kind == LibraryZip.Kind.COLOR }
            val images = mono + color
            // (Too large to serve, by the size the zip declares: shown as an empty cell. readLimited checks what is read.)
            val at = images.withIndex().associate { (i, item) -> item.raw to if ((z.getEntry(item.raw)?.size ?: 0L) > MAX_BYTES) -1 else i }
            val aliased = LibraryZip.aliased(scan)
            fun cells(kind: LibraryZip.Kind, own: List<LibraryZip.Item>, name: String) =
                own.map { Cell(name, at.getValue(it.raw), LibraryZip.appOf(it)) } +
                    aliased.filter { it.second.kind == kind }.mapNotNull { (app, item) -> at[item.raw]?.let { Cell(name, it, app) } }
            return Index(images, cells(LibraryZip.Kind.MONO, mono, "mono") + cells(LibraryZip.Kind.COLOR, color, "color"))
        }
    }

    companion object {
        /** The largest icon served (seed icons are under 6 KB; a 512 px colour picture well under this). */
        const val MAX_BYTES = 128 shl 10
    }
}
