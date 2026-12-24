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
    /** What the ids of these jobs in UiTasks.running start with, before what is exported (a library's id). */
    const val JOB = "export:"
    private val lock = Any()

    /**
     * Runs [work] as the job for [what] (a library's id, "backup"); it reports how far it is from 0 to 1. [then] gets
     * the outcome on the main thread. False while [what] is being exported already.
     */
    fun <T> start(ctx: Context, what: String, work: (Context, (Float) -> Unit) -> T, then: (Result<T>) -> Unit): Boolean {
        val app = ctx.applicationContext
        return UiTasks.start(JOB + what, { report ->
            WorkJob.during(app) {
                synchronized(lock) {
                    var shown = -1f
                    work(app) { f -> if (f - shown >= 0.01f || f >= 1f) { shown = f; report(UiTasks.Progress(fraction = f)) } }
                }
            }
        }, then)
    }

    /**
     * [write] into document [uri] (one the user chose to save to): into the cache first, the document written only with
     * the finished file, so that an existing file chosen to be written over stays as it was when it fails. When the
     * phone has no room for a second copy ([size]: about how large it gets), into the document at once. A document
     * written to in part, or just made and still empty, is removed.
     */
    @WorkerThread
    fun document(ctx: Context, uri: Uri, size: Long, write: (OutputStream) -> Unit) {
        val temp = File(dir(ctx), "export-" + System.nanoTime())
        var wrote = false
        try {
            if (ctx.cacheDir.usableSpace > size * 2 + ROOM) {
                temp.outputStream().use(write)
                wrote = true
                Convert.writeDocument(ctx, uri, temp)
            } else {
                wrote = true
                (ctx.contentResolver.openOutputStream(uri, "wt") ?: error("no stream")).use(write)
            }
        } catch (t: Throwable) {
            Log.w("HomeTint", "export failed", t)
            val doc = (t as? Convert.DocumentException)?.doc ?: uri
            if (wrote) bestEffort { DocumentsContract.deleteDocument(ctx.contentResolver, doc) } else Convert.deleteIfEmpty(ctx, uri)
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

    /** What an export, import or conversion HomeTint was killed in the middle of left in the cache: gone at the next start. */
    @WorkerThread
    fun cleanUp(ctx: Context) {
        for (name in LEFTOVERS) File(ctx.cacheDir, name).listFiles()?.forEach { it.deleteRecursively() }
        ctx.cacheDir.listFiles { f -> f.isFile && LEFT_FILES.matches(f.name) }?.forEach { it.delete() }
    }

    /** Room left on the phone beside an export's two copies. */
    private const val ROOM = 200L shl 20
    private val LEFTOVERS = listOf("exports")
    /** The library zip a theme holds (HwtExport) and themes exported by versions before 1.1.0. */
    private val LEFT_FILES = Regex("library\\d+\\.zip|export-\\d+\\.hwt")
}
