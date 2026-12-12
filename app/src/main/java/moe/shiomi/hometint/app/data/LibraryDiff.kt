// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.graphics.BitmapFactory
import androidx.annotation.WorkerThread
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile

/** Where one side of a change is shown from: an icon file HomeTint keeps, or a picture in a zip being looked at. */
sealed interface IconSrc {
    data class Stored(val file: String) : IconSrc
    data class InZip(val zip: File, val path: String) : IconSrc
}

/** One icon on one side of a comparison: [id] is what HomeTint stores it as (the content hash of its own PNG). */
data class DiffIcon(val name: String, val target: String?, val color: Boolean, val id: String, val src: IconSrc)

/** A library's name, version, author, licence, homepage or description, before and after. */
data class MetaChange(val field: Field, val old: String, val new: String) {
    enum class Field { NAME, VERSION, AUTHOR, LICENSE, HOMEPAGE, DESCRIPTION }
}

/** What a new version of a library changes: icons added, changed (before, after), removed, how many stay; its info. */
class Diff(
    val added: List<DiffIcon>,
    val changed: List<Pair<DiffIcon, DiffIcon>>,
    val removed: List<DiffIcon>,
    val unchanged: Int,
    val meta: List<MetaChange> = emptyList(),
) {
    val icons get() = added.size + changed.size + removed.size

    fun withMeta(m: List<MetaChange>) = Diff(added, changed, removed, unchanged, m)
}

/**
 * Comparing two versions of a library (an update before it is installed, or one installed by itself afterwards). Icons
 * are paired by kind and app (by name when they have no app); a pair is the same icon when its stored picture is the
 * same.
 */
object LibraryDiff {
    /** Icons as they are paired: kind and app, else name; the second and later icon with one key gets a number. */
    private fun keyed(icons: List<DiffIcon>): LinkedHashMap<String, DiffIcon> {
        val out = LinkedHashMap<String, DiffIcon>()
        for (i in icons) {
            val base = (if (i.color) "c:" else "m:") + (i.target ?: ("#" + i.name))
            var key = base
            var n = 2
            while (key in out) key = base + "#" + n++
            out[key] = i
        }
        return out
    }

    /** [old] against [new]; [same] says whether two pictures are the same (their ids by default). */
    fun compare(old: List<DiffIcon>, new: List<DiffIcon>, same: (DiffIcon, DiffIcon) -> Boolean = { a, b -> a.id == b.id }): Diff {
        val o = keyed(old)
        val n = keyed(new)
        val added = ArrayList<DiffIcon>()
        val changed = ArrayList<Pair<DiffIcon, DiffIcon>>()
        var unchanged = 0
        for ((k, v) in n) {
            val before = o[k]
            when {
                before == null -> added += v
                same(before, v) -> unchanged++
                else -> changed += before to v
            }
        }
        val removed = o.filterKeys { it !in n }.values.toList()
        return Diff(added, changed, removed, unchanged)
    }

    /** What changed in the info, field by field (the name only when the user didn't rename it: an update keeps theirs). */
    fun meta(old: LibraryRef, name: String, version: String, author: String, license: String, homepage: String?, description: String): List<MetaChange> =
        buildList {
            if (!old.renamed && name.isNotEmpty() && name != old.name) add(MetaChange(MetaChange.Field.NAME, old.name, name))
            if (version != old.version) add(MetaChange(MetaChange.Field.VERSION, old.version, version))
            if (author != old.author) add(MetaChange(MetaChange.Field.AUTHOR, old.author, author))
            if (license != old.license) add(MetaChange(MetaChange.Field.LICENSE, old.license, license))
            if ((homepage ?: "") != (old.homepage ?: "")) add(MetaChange(MetaChange.Field.HOMEPAGE, old.homepage.orEmpty(), homepage.orEmpty()))
            if (description != old.description) add(MetaChange(MetaChange.Field.DESCRIPTION, old.description, description))
        }

    /** A library's stored icons as one side. */
    fun stored(icons: List<LibIcon>): List<DiffIcon> = icons.map { DiffIcon(it.name, it.target, it.color, it.file, IconSrc.Stored(it.file)) }

    /** Two stored versions of a library: [before] (its entry and icons then) and [after]. */
    fun ofStored(before: LibraryRef, beforeIcons: List<LibIcon>, after: LibraryRef, afterIcons: List<LibIcon>): Diff =
        compare(stored(beforeIcons), stored(afterIcons))
            .withMeta(meta(before.copy(renamed = false), after.name, after.version, after.author, after.license, after.homepage, after.description))

    /**
     * Inspected zip [s] against installed library [lib]: every picture in it made into HomeTint's own PNG as installing
     * makes it (on every core; nothing is saved), and compared by that. Pairs whose PNGs differ are compared pixel by
     * pixel too: the same picture saved by another Android version can come out as other bytes.
     */
    @WorkerThread
    fun ofInspection(s: Libraries.Inspection, lib: LibraryRef, budgetBytes: Long = Libraries.MAX_TOTAL_BYTES): Diff {
        val old = stored(Store.libraryIcons(lib.id))
        val paths = (s.mono.map { it.path to false } + s.color.map { it.path to true }).distinct()
        val ids = HashMap<Pair<String, Boolean>, String>()
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
        // (As installing reads it: at most so many bytes in all, each entry once; past that the comparison stops.)
        val budget = ByteBudget(budgetBytes)
        try {
            ZipFile(s.file).use { z ->
                val jobs = paths.map { p -> p to pool.submit(Callable { normalized(z, p.first, p.second, budget)?.let { Store.idOf(if (p.second) 'c' else 'i', it) } }) }
                for ((p, job) in jobs) {
                    val id = try {
                        job.get()
                    } catch (e: ExecutionException) {
                        // (A picture that can't be read is left out; a zip past the budget is not compared at all.)
                        val cause = e.cause
                        if (cause is Libraries.TooLargeException) throw cause
                        null
                    }
                    id?.let { ids[p] = it }
                }
            }
        } finally {
            pool.shutdownNow()
        }
        val new = s.mono.mapNotNull { e -> ids[e.path to false]?.let { DiffIcon(e.name, e.target, false, it, IconSrc.InZip(s.file, e.path)) } } +
            s.color.mapNotNull { e -> ids[e.path to true]?.let { DiffIcon(e.name, e.target, true, it, IconSrc.InZip(s.file, e.path)) } }
        val first = compare(old, new)
        // (Pictures read again only where they differ: within a budget of their own, as large.)
        val again = ByteBudget(budgetBytes)
        val diff = if (first.changed.isEmpty()) first else ZipFile(s.file).use { z ->
            compare(old, new) { a, b -> a.id == b.id || samePixels(a, b, z, again) }
        }
        return diff.withMeta(meta(lib, s.name, s.meta.version, s.meta.author, s.meta.license, s.meta.homepage, s.meta.description))
    }

    /**
     * Bytes left to read of a zip, shared by the threads reading it: each read takes its share first (the entry's
     * declared size, at most [maxEntry]) and gives back what it didn't use, so together they never read past [total].
     */
    internal class ByteBudget(total: Long, private val maxEntry: Int = moe.shiomi.hometint.format.LibraryZip.MAX_ENTRY_BYTES) {
        private val left = AtomicLong(total)

        /** Bytes not taken now. */
        val remaining: Long get() = left.get()

        /**
         * An entry declaring [declared] bytes (-1: unknown), read by [read] (at most the bytes it is given, null when
         * there are more): null when it is past its own limit or larger than it said; [Libraries.TooLargeException]
         * when the budget has no room left for it.
         */
        fun read(declared: Long, read: (Int) -> ByteArray?): ByteArray? {
            val want = if (declared in 0..maxEntry.toLong()) declared else maxEntry.toLong()
            val got = take(want)
            if (got < want) {
                left.addAndGet(got)
                throw Libraries.TooLargeException("more than ${Libraries.MAX_TOTAL_BYTES shr 20} MB of pictures")
            }
            val bytes = try {
                read(got.toInt())
            } catch (t: Throwable) {
                left.addAndGet(got)
                throw t
            }
            left.addAndGet(got - (bytes?.size ?: 0))
            return bytes
        }

        private fun take(want: Long): Long {
            while (true) {
                val l = left.get()
                val t = minOf(maxOf(l, 0), want)
                if (left.compareAndSet(l, l - t)) return t
            }
        }
    }

    /** A zip entry as installing stores it, or null when it is no usable image; read within [budget]. */
    private fun normalized(z: ZipFile, path: String, color: Boolean, budget: ByteBudget): ByteArray? {
        val e = z.getEntry(path) ?: return null
        val bytes = budget.read(e.size) { max -> z.getInputStream(e).use { Libraries.readLimited(it, max) } } ?: return null
        return if (color) Libraries.normalizeColor(bytes) else Libraries.normalize(bytes)
    }

    private fun samePixels(stored: DiffIcon, inZip: DiffIcon, z: ZipFile, budget: ByteBudget): Boolean {
        val src = inZip.src as? IconSrc.InZip ?: return false
        val bytes = try {
            normalized(z, src.path, inZip.color, budget)
        } catch (e: Libraries.TooLargeException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return false
        return runCatching {
            val f = File(if (stored.color) Store.colorsDir else Store.iconsDir, stored.id + ".png")
            val a = BitmapFactory.decodeFile(f.path) ?: return false
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
            a.sameAs(b)
        }.getOrDefault(false)
    }
}
