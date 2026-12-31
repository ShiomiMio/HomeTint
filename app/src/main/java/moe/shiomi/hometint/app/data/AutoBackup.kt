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
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.format.bestEffort

/**
 * A backup kept up to date in a folder the user chose (the system's folder picker; the permission is kept): after each
 * change, [NAME] there is written again (the same file a manual backup writes), so settings come back after a reinstall
 * or a move to a new package with Restore settings. The new backup is written whole under a name of its own first and
 * only then takes [NAME]'s place, the one it replaces kept as [PREVIOUS] ([replace]): an interrupted write never leaves
 * the folder without a whole backup. Nothing is written while the configuration or a library can't be read
 * (Store.damaged), so a good backup is never replaced by what is left. A backup of another installation found in the
 * folder when it is chosen (HomeTint's before a reinstall) is never written over or deleted ([settle]).
 */
object AutoBackup {
    private const val TAG = "HomeTint"
    private const val PREFS = "auto_backup"
    internal const val BASE = "hometint-backup"
    const val NAME = "$BASE.zip"
    /** The backup [NAME] held before the last one. */
    const val PREVIOUS = "$BASE.previous.zip"
    /** The new backup while it is written. */
    internal const val NEW = "$BASE.new.zip"
    /** In place of [BASE] in a folder the other edition backs up to as well. */
    internal val EDITION_BASE = "hometint-" + (if (Edition.MODULE) "lsposed" else "noroot") + "-backup"
    private const val DELAY_MS = 5_000L
    private const val MAX_DELAY_MS = 120_000L

    /** Preferences: the folder was just chosen and [settle] hasn't looked at it yet; the name backed up under there (none: [BASE]). */
    private const val LOOK = "look"
    private const val BASE_NAME = "base"
    /** Preferences: the checksums of the last two backups written; they stay when automatic backup is turned off. */
    private const val OWN = "own"
    private const val OWN_BEFORE = "own_before"
    /** Preferences: the start page was told that the backup fails ([ended]). */
    private const val TOLD = "told"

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
        synchronized(this) {
            prefs(c).edit { putString("tree", tree.toString()); putString("name", name); putBoolean("failed", false); putBoolean(LOOK, true); putBoolean("due", true); remove(TOLD) }
            changes++
        }
        Failures.solved(c, Failures.Job.BACKUP, "")
        folderName = name
        failed = false
        later(c, 0)
    }

    fun disable(ctx: Context) {
        val c = ctx.applicationContext
        folder(c)?.let { bestEffort { c.contentResolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        synchronized(this) { prefs(c).edit { listOf("tree", "name", "failed", LOOK, BASE_NAME, TOLD).forEach { remove(it) } } }
        Failures.solved(c, Failures.Job.BACKUP, "")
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
        val p = prefs(ctx)
        val r = runCatching {
            val folder = DocumentFolder(ctx, tree)
            // (A folder backed up to before, also by a version that didn't look: what is there is this installation's.)
            val base = if (!p.getBoolean(LOOK, false)) p.getString(BASE_NAME, null) ?: BASE else {
                val own = setOfNotNull(p.getString(OWN, null), p.getString(OWN_BEFORE, null))
                settle(folder, own, both = Edition.otherInstalled(ctx), empty = Store.config == Config()) ?: run {
                    Log.i(TAG, "auto backup waits for a first change: the folder holds another installation's backup")
                    return
                }
            }
            replace(folder, base) { out ->
                val sum = MessageDigest.getInstance("SHA-256")
                Backup.export(DigestOutputStream(out, sum))
                // (Before it takes its place: stopped in between, whichever is there then is known as this installation's.)
                p.edit { putString(OWN_BEFORE, p.getString(OWN, null)); putString(OWN, hex(sum)) }
            }
            // (Another folder may have been chosen meanwhile: that one still has to be looked at.)
            if (folder(ctx) == tree) p.edit { remove(LOOK); putString(BASE_NAME, base) }
        }.onFailure { Log.w(TAG, "auto backup failed", it) }
        val ok = r.isSuccess
        if (ok) Log.i(TAG, "auto backup written")
        took = SystemClock.elapsedRealtime() - start
        if (ok) synchronized(this) {
            written = change
            if (changes == change) p.edit { remove("due") }
        }
        ended(ctx, tree.toString(), r.exceptionOrNull())
    }

    /**
     * How a backup to [tree] ended ([e]: why it failed): kept, and told on the start page until one goes through. Told once:
     * every start of HomeTint tries again, which must not bring back a card that was closed. (Another folder chosen
     * meanwhile, or the backup turned off: nothing to tell of the old one.)
     */
    internal fun ended(ctx: Context, tree: String, e: Throwable?) {
        val p = prefs(ctx)
        synchronized(this) {
            if (p.getString("tree", null) != tree) return
            val told = p.getBoolean(TOLD, false)
            p.edit { putBoolean("failed", e != null); if (e == null) remove(TOLD) else putBoolean(TOLD, true) }
            if (e == null) Failures.solved(ctx, Failures.Job.BACKUP, "")
            else if (!told) Failures.background(ctx, Failures.Job.BACKUP, "", p.getString("name", null).orEmpty(), e.said())
        }
        main.post { failed = p.getBoolean("failed", false) }
    }

    /** The documents of the backup folder, as [replace] uses them ([D]: how a document is named to the folder). */
    internal interface Folder<D : Any> {
        /** The first document named [name], or null. */
        fun find(name: String): D?
        fun create(name: String): D
        /** [doc] written anew (truncated, not appended to). */
        fun write(doc: D, content: (OutputStream) -> Unit)
        fun read(doc: D): InputStream
        /** When [doc] was last written (ms), or null when the folder doesn't say. */
        fun modified(doc: D): Long?
        fun canRename(doc: D): Boolean
        fun rename(doc: D, name: String): D
        fun delete(doc: D)
    }

    /**
     * Before the first backup to a folder just chosen: the name to back up under there ([replace]'s base). A backup in it
     * whose checksum isn't among [own] is another installation's, as a rule HomeTint's before a reinstall; [replace] would
     * delete it at the second change from now. So it gets the time it was made in its name, as a backup saved by hand
     * has, and is left alone from then on. With [both] editions installed it may be the other one's, which still writes
     * it: it stays, and this edition's backups get a name of their own. Null: nothing is to be written yet, as there is
     * nothing to back up ([empty]) and the backup there is probably about to be restored.
     */
    internal fun <D : Any> settle(folder: Folder<D>, own: Set<String>, both: Boolean, empty: Boolean): String? {
        val others = others(folder, BASE, own)
        if (others.isEmpty()) return BASE
        if (empty) return null
        if (!both) {
            others.forEach { setAside(folder, it) }
            return BASE
        }
        others(folder, EDITION_BASE, own).forEach { setAside(folder, it) }
        return EDITION_BASE
    }

    /** The backups named after [base] in [folder] whose checksum isn't among [own]. */
    private fun <D : Any> others(folder: Folder<D>, base: String, own: Set<String>): List<D> =
        listOf("$base.zip", "$base.previous.zip").mapNotNull(folder::find).filter { doc ->
            val sum = MessageDigest.getInstance("SHA-256")
            folder.read(doc).use { i ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    sum.update(buf, 0, n)
                }
            }
            hex(sum) !in own
        }

    /** Gives backup [doc] a dated name no other document has: renamed, or copied where documents can't be renamed. */
    private fun <D : Any> setAside(folder: Folder<D>, doc: D) {
        val stem = BASE + "-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(folder.modified(doc) ?: System.currentTimeMillis()))
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) "$stem.zip" else "$stem-$it.zip" }.first { folder.find(it) == null }
        if (folder.canRename(doc)) {
            folder.rename(doc, name)
            return
        }
        val copy = folder.create(name)
        try {
            folder.write(copy) { out -> folder.read(doc).use { it.copyTo(out) } }
        } catch (t: Throwable) {
            bestEffort { folder.delete(copy) }
            throw t
        }
    }

    private fun hex(sum: MessageDigest) = sum.digest().joinToString("") { "%02x".format(it) }

    /**
     * Writes a new backup into [folder] with [content]: whole under [NEW] first (a leftover of an interrupted run is
     * written over), then [NAME] becomes [PREVIOUS] and [NEW] becomes [NAME], so a whole backup is there at every
     * moment. In a folder whose documents can't be renamed, [NAME] is written over from the new copy, which is kept
     * until that is done. ([base]: what those names begin with in place of [BASE].)
     */
    internal fun <D : Any> replace(folder: Folder<D>, base: String = BASE, content: (OutputStream) -> Unit) {
        val name = "$base.zip"
        val previous = "$base.previous.zip"
        val new = folder.find("$base.new.zip") ?: folder.create("$base.new.zip")
        try {
            folder.write(new, content)
        } catch (t: Throwable) {
            bestEffort { folder.delete(new) }
            throw t
        }
        if (folder.canRename(new)) {
            folder.find(name)?.let { old ->
                folder.find(previous)?.let(folder::delete)
                folder.rename(old, previous)
            }
            folder.rename(new, name)
        } else {
            val doc = folder.find(name) ?: folder.create(name)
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

        override fun modified(doc: Uri): Long? = runCatching {
            resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0).takeIf { it > 0 } else null
            }
        }.getOrNull()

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
