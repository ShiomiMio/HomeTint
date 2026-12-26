// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import moe.shiomi.hometint.format.bestEffort

/**
 * A backup kept up to date in a folder the user chose (the system's folder picker; the permission is kept): after each
 * change, [NAME] there is written again (the same file a manual backup writes), so settings come back after a reinstall
 * or a move to a new package with Restore settings. The new backup is written whole under a name of its own first and
 * only then takes [NAME]'s place, the one it replaces kept as [PREVIOUS] ([replace]): an interrupted write never leaves
 * the folder without a whole backup. Nothing is written while the configuration or a library can't be read
 * (Store.damaged), so a good backup is never replaced by what is left.
 */
object AutoBackup {
    private const val TAG = "HomeTint"
    private const val PREFS = "auto_backup"
    const val NAME = "hometint-backup.zip"
    /** The backup [NAME] held before the last one. */
    const val PREVIOUS = "hometint-backup.previous.zip"
    /** The new backup while it is written. */
    internal const val NEW = "hometint-backup.new.zip"
    private const val DELAY_MS = 5_000L
    private const val MAX_DELAY_MS = 120_000L

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    // (The application itself: it lives as long as the process.)
    private var app: Application? = null

    /** The last write failed (the folder is gone, or its permission was taken back). */
    var failed by mutableStateOf(false)
        private set

    /** The chosen folder's name, for the settings row. */
    var folderName by mutableStateOf<String?>(null)
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folder(ctx: Context): Uri? = prefs(ctx).getString("tree", null)?.let(Uri::parse)

    fun start(ctx: Context) {
        val c = ctx.applicationContext as Application
        app = c
        failed = prefs(c).getBoolean("failed", false)
        folderName = prefs(c).getString("name", null)
        Store.observe { schedule() }
        // (A change whose backup didn't get written: the process ended first, or the folder couldn't be written then.)
        if (failed || prefs(c).getBoolean("due", false)) schedule()
    }

    /** Backs up into folder [tree] (from the folder picker) from now on, starting now. */
    fun enable(ctx: Context, tree: Uri) {
        val c = ctx.applicationContext
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        bestEffort { c.contentResolver.takePersistableUriPermission(tree, flags) }
        folder(c)?.takeIf { it != tree }?.let { old -> bestEffort { c.contentResolver.releasePersistableUriPermission(old, flags) } }
        val name = runCatching { displayName(c, DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))) }.getOrNull()
        prefs(c).edit { putString("tree", tree.toString()); putString("name", name); putBoolean("failed", false); putBoolean("due", true) }
        folderName = name
        failed = false
        synchronized(this) { changes++ }
        later(c, 0)
    }

    fun disable(ctx: Context) {
        val c = ctx.applicationContext
        folder(c)?.let { bestEffort { c.contentResolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        prefs(c).edit { clear() }
        folderName = null
        failed = false
    }

    private val task = Runnable {
        app?.let { c ->
            io.execute {
                try {
                    write(c)
                } finally {
                    WorkJob.end(c)
                }
            }
        }
    }

    /** Writes a backup in [delay] ms, in place of one still waiting; HomeTint is kept running until it is written. */
    private fun later(c: Context, delay: Long) {
        // (On the main thread, as the task: each one posted holds WorkJob once.)
        main.post {
            if (main.hasCallbacks(task)) main.removeCallbacks(task) else WorkJob.begin(c)
            main.postDelayed(task, delay)
        }
    }

    /** Something a backup holds changed (the configuration, or the app's own choices: UiPrefs): written again shortly. */
    internal fun schedule() {
        val c = app ?: return
        if (folder(c) == null) return
        synchronized(this) {
            changes++
            if (!prefs(c).getBoolean("due", false)) prefs(c).edit { putBoolean("due", true) }
        }
        later(c, delayAfter(took))
    }

    /** Counts what [schedule] was told of, so a backup knows whether there was more meanwhile ("due" is kept until there wasn't). */
    private var changes = 0

    /** [changes] as they were when the last backup that went through began. */
    private var written = -1

    /** How long the last backup took to write (ms). */
    @Volatile private var took = 0L

    /**
     * How long after a change its backup starts, the last one having taken [took]: the whole of large libraries is
     * written each time (it may be minutes), so changes made one after the other are waited for that long, to go in one.
     */
    internal fun delayAfter(took: Long): Long = took.coerceIn(DELAY_MS, MAX_DELAY_MS)

    @WorkerThread
    private fun write(ctx: Context) {
        val tree = folder(ctx) ?: return
        // (Nothing new since: a change made while the last one waited for its turn is in that one.)
        val change = synchronized(this) { changes.also { if (it == written) return } }
        // (Every library read first, so one that can't be read is known before anything is written.)
        val start = SystemClock.elapsedRealtime()
        Store.config.libraries.forEach {
            Store.libraryIcons(it.id)
            Store.packExtras(it.id)
        }
        if (Store.damaged) {
            Log.w(TAG, "auto backup skipped: the configuration or a library can't be read")
            return
        }
        val ok = runCatching { replace(DocumentFolder(ctx, tree)) { Backup.export(it) } }
            .onFailure { Log.w(TAG, "auto backup failed", it) }.isSuccess
        if (ok) Log.i(TAG, "auto backup written")
        took = SystemClock.elapsedRealtime() - start
        if (ok) synchronized(this) {
            written = change
            if (changes == change) prefs(ctx).edit { remove("due") }
        }
        prefs(ctx).edit { putBoolean("failed", !ok) }
        main.post { failed = !ok }
    }

    /** The documents of the backup folder, as [replace] uses them ([D]: how a document is named to the folder). */
    internal interface Folder<D : Any> {
        /** The first document named [name], or null. */
        fun find(name: String): D?
        fun create(name: String): D
        /** [doc] written anew (truncated, not appended to). */
        fun write(doc: D, content: (OutputStream) -> Unit)
        fun read(doc: D): InputStream
        fun canRename(doc: D): Boolean
        fun rename(doc: D, name: String): D
        fun delete(doc: D)
    }

    /**
     * Writes a new backup into [folder] with [content]: whole under [NEW] first (a leftover of an interrupted run is
     * written over), then [NAME] becomes [PREVIOUS] and [NEW] becomes [NAME], so a whole backup is there at every
     * moment. In a folder whose documents can't be renamed, [NAME] is written over from the new copy, which is kept
     * until that is done.
     */
    internal fun <D : Any> replace(folder: Folder<D>, content: (OutputStream) -> Unit) {
        val new = folder.find(NEW) ?: folder.create(NEW)
        try {
            folder.write(new, content)
        } catch (t: Throwable) {
            bestEffort { folder.delete(new) }
            throw t
        }
        if (folder.canRename(new)) {
            folder.find(NAME)?.let { old ->
                folder.find(PREVIOUS)?.let(folder::delete)
                folder.rename(old, PREVIOUS)
            }
            folder.rename(new, NAME)
        } else {
            val doc = folder.find(NAME) ?: folder.create(NAME)
            folder.write(doc) { out -> folder.read(new).use { it.copyTo(out) } }
            folder.delete(new)
        }
    }

    /** The folder the user chose, through DocumentsContract. */
    private class DocumentFolder(ctx: Context, private val tree: Uri) : Folder<Uri> {
        private val resolver = ctx.contentResolver
        private val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

        override fun find(name: String): Uri? {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
            resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
            return null
        }

        override fun create(name: String): Uri =
            DocumentsContract.createDocument(resolver, parent, "application/zip", name) ?: error("couldn't create $name")

        // ("wt": the file written anew, not appended to or left longer than the new backup.)
        override fun write(doc: Uri, content: (OutputStream) -> Unit) {
            resolver.openOutputStream(doc, "wt")?.use(content) ?: error("no stream")
        }

        override fun read(doc: Uri): InputStream = resolver.openInputStream(doc) ?: error("no stream")

        override fun canRename(doc: Uri): Boolean = runCatching {
            resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                c.moveToFirst() && c.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0
            } ?: false
        }.getOrDefault(false)

        override fun rename(doc: Uri, name: String): Uri =
            DocumentsContract.renameDocument(resolver, doc, name) ?: error("couldn't rename to $name")

        override fun delete(doc: Uri) {
            if (!DocumentsContract.deleteDocument(resolver, doc)) error("couldn't delete")
        }
    }

    private fun displayName(ctx: Context, doc: Uri): String? =
        ctx.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
}
