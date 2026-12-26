// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.WorkerThread
import java.io.File
import java.io.OutputStream
import moe.shiomi.hometint.format.bestEffort

/**
 * Libraries, themes and backups written to a file the user chose or made for sharing: outside any page (UiTasks), with
 * how far each is. One at a time: a second one waits for the first, as each takes all the phone has.
 */
object Exports {
    /** What the ids of these jobs in UiTasks.running start with, before what is exported and a number of their own. */
    private const val JOB = "export:"
    private val lock = Any()

    /** The exports running or waiting: what each exports ([start]'s) and how far it is (negative: it waits). */
    fun running(): List<Triple<String, String, Float>> = UiTasks.running.entries.filter { it.key.startsWith(JOB) }.sortedBy { it.key.substringAfterLast(':').toLong() }
        .map { (id, p) -> Triple(id, id.removePrefix(JOB).substringBeforeLast(':'), p.fraction) }

    /**
     * Runs [work] as the job for [what] (a library's id, "backup"); it reports how far it is from 0 to 1. [then] gets
     * the outcome on the main thread.
     */
    fun <T> start(ctx: Context, what: String, work: (Context, (Float) -> Unit) -> T, then: (Result<T>) -> Unit) {
        val app = ctx.applicationContext
        // (A number of its own each: never one running already.)
        val _ = UiTasks.start("$JOB$what:${System.nanoTime()}", { report ->
            WorkJob.during(app) {
                synchronized(lock) {
                    var shown = -1f
                    work(app) { f -> if (f - shown >= 0.01f || f >= 1f) { shown = f; report(UiTasks.Progress(fraction = f)) } }
                }
            }
        }, then)
    }

    /**
     * Bytes free where [dir] is. (Lint would count other apps' caches too, which the system clears only for who
     * allocates its files with StorageManager: written as ours are, a file fails once the free space is gone.)
     */
    @android.annotation.SuppressLint("UsableSpace")
    fun freeSpace(dir: File): Long = dir.usableSpace

    /**
     * [write] into document [uri] (one the user chose to save to): into the cache first, the document written only with
     * the finished file, so that an existing file chosen to be written over stays as it was when it fails. When the
     * phone has no room for a second copy ([size]: about how large it gets), into the document at once. A document
     * written to in part, or just made and still empty, is removed.
     */
    @WorkerThread
    fun document(ctx: Context, uri: Uri, size: Long, write: (OutputStream) -> Unit) {
        val temp = File(dir(ctx), "export-" + System.nanoTime())
        // Whether something may be in the document that isn't all of it.
        var broken = false
        try {
            if (freeSpace(ctx.cacheDir) > size * 2 + ROOM) {
                temp.outputStream().use(write)
                Convert.writeDocument(ctx, uri, temp)
            } else {
                val o = ctx.contentResolver.openOutputStream(uri, "wt") ?: error("no stream")
                broken = true
                o.use(write)
            }
        } catch (t: Throwable) {
            Log.w("HomeTint", "export failed", t)
            val doc = (t as? Convert.DocumentException)?.also { broken = it.begun }?.doc ?: uri
            if (broken) bestEffort { DocumentsContract.deleteDocument(ctx.contentResolver, doc) } else Convert.deleteIfEmpty(ctx, doc)
            throw t
        } finally {
            temp.delete()
        }
    }

    /** About how large library [lib] is as a file. */
    @WorkerThread
    fun size(lib: LibraryRef): Long {
        val files = HashSet<String>()
        Store.libraryIcons(lib.id).mapTo(files) { it.file }
        Store.packExtras(lib.id)?.files?.let(files::addAll)
        return files.sumOf { File(if (Config.isColorId(it)) Store.colorsDir else Store.iconsDir, "$it.png").length() }
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "exports").apply { mkdirs() }

    /**
     * What an import, an export or a conversion HomeTint was killed in the middle of left in the cache (hundreds of
     * megabytes with a large library) goes at the next start. Listed at once, as this run writes there too, and deleted
     * in the background.
     */
    fun cleanUp(ctx: Context) {
        val left = LEFTOVERS.flatMap { File(ctx.cacheDir, it).listFiles()?.asList().orEmpty() } +
            ctx.cacheDir.listFiles { f -> LEFT_FILES.matches(f.name) }?.asList().orEmpty()
        if (left.isNotEmpty()) Thread({ left.forEach { bestEffort { it.deleteRecursively() } } }, "HomeTintLeftovers").start()
    }

    /** Room left on the phone beside an export's two copies. */
    private const val ROOM = 200L shl 20
    /** The folders of the cache only work under way uses: exports, imports (Libraries.incoming) and conversions. */
    private val LEFTOVERS = listOf("exports", "incoming", "convert")
    /** Single files of such work: the library a theme holds, projects, themes being read, exports of older versions. */
    private val LEFT_FILES = Regex("library\\d+\\.zip|export-\\d+\\.hwt|project\\d+\\.tmp|(foreign|overrides)-\\d+")
}
