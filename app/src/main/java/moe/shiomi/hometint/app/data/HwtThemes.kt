// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import org.json.JSONObject

/**
 * Huawei / Honor themes on this phone: the folder the theme app reads them from (Huawei/Themes, Honor/Themes), reached
 * through the folder the user chose for it (newer Android versions let an app write there only so); the themes in it;
 * and the ones HomeTint wrote from a library, which it updates when that library or the colours its Monet icons are
 * drawn in change. Writing over a theme changes only its icons (HwtTheme.rewrite, HwtExport.rewrite).
 */
object HwtThemes {
    private const val PREFS = "hwt_themes"
    private const val EXTERNAL = "com.android.externalstorage.documents"
    private const val TYPE = "application/octet-stream"

    /** Huawei's theme app. */
    const val HUAWEI_THEMES = "com.huawei.android.thememanager"

    /** Most bytes of a theme copied to be written over (as much as HwtExport reads from one). */
    private const val MAX_THEME_BYTES = 512L shl 20

    /** How long a removed theme can be brought back (its file set aside meanwhile). */
    private const val UNDO_MS = 5 * 60_000L

    private fun brand(name: String) = Build.MANUFACTURER.equals(name, true) || Build.BRAND.equals(name, true)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Bumped when the folder or the themes in it change: pages read it again. */
    val tick = mutableIntStateOf(0)

    /** The folder the theme app reads on this phone's brand. */
    fun defaultFolder(): String = if (brand("HONOR")) "Honor/Themes" else "Huawei/Themes"

    /** Where the folder picker opens: that folder, when there is one. */
    fun initialUri(): Uri = DocumentsContract.buildDocumentUri(EXTERNAL, "primary:" + defaultFolder())

    /** Whether the themes page is offered: on Huawei and Honor phones, and anywhere once a folder was chosen. */
    fun offered(ctx: Context): Boolean = brand("HUAWEI") || brand("HONOR") || prefs(ctx).getString("tree", null) != null

    /** The chosen folder, while HomeTint may still write there. */
    fun folder(ctx: Context): Uri? {
        val t = prefs(ctx).getString("tree", null)?.let(Uri::parse) ?: return null
        return t.takeIf { ctx.contentResolver.persistedUriPermissions.any { p -> p.uri == t && p.isWritePermission } }
    }

    /** A folder was chosen, but HomeTint may no longer write there (it was taken back or removed). */
    fun folderLost(ctx: Context): Boolean = prefs(ctx).getString("tree", null) != null && folder(ctx) == null

    /** The folder as the user knows it: its place in the phone's storage ("Huawei/Themes"). */
    fun folderLabel(ctx: Context): String? {
        val t = prefs(ctx).getString("tree", null)?.let(Uri::parse) ?: return null
        return runCatching { DocumentsContract.getTreeDocumentId(t).substringAfter(':') }.getOrNull()?.ifEmpty { null }
    }

    /** Folder [tree] (from the folder picker) is where themes go from now on. */
    fun setFolder(ctx: Context, tree: Uri) {
        val c = ctx.applicationContext
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { c.contentResolver.takePersistableUriPermission(tree, flags) }
        prefs(c).getString("tree", null)?.let(Uri::parse)?.takeIf { it != tree }?.let { old ->
            runCatching { c.contentResolver.releasePersistableUriPermission(old, flags) }
        }
        prefs(c).edit { putString("tree", tree.toString()) }
        tick.intValue++
    }

    /** A theme in the folder: its file, what its description says (null: it couldn't be read), and HomeTint's record of it. */
    class Installed(
        val uri: Uri,
        val file: String,
        val size: Long,
        val modified: Long,
        val description: HwtTheme.Description?,
        val record: Record?,
    ) {
        /** Its name: the description's title ([chinese]: its Chinese title first), else the file's name. */
        fun title(chinese: Boolean): String = description?.let { d -> (if (chinese) d.titleCn.ifEmpty { d.title } else d.title.ifEmpty { d.titleCn }) }
            ?.ifEmpty { null } ?: file.removeSuffix(".hwt").removeSuffix(".HWT")
    }

    /**
     * A theme HomeTint wrote from library [library], as that library and the colours were then ([stamp]); [generated]:
     * a theme of HomeTint's own making (its wallpapers and previews too); [own]: installed as that library's theme (not
     * another theme whose icons were replaced with it).
     */
    data class Record(val library: String, val stamp: String, val generated: Boolean, val own: Boolean)

    private fun record(ctx: Context, file: String): Record? = prefs(ctx).getString("rec:$file", null)?.let {
        runCatching { JSONObject(it).let { j -> Record(j.getString("lib"), j.optString("stamp"), j.optBoolean("gen"), j.optBoolean("own")) } }.getOrNull()
    }

    private fun setRecord(ctx: Context, file: String, r: Record?) = prefs(ctx).edit {
        if (r == null) remove("rec:$file")
        else putString("rec:$file", JSONObject().put("lib", r.library).put("stamp", r.stamp).put("gen", r.generated).put("own", r.own).toString())
    }

    /**
     * What a theme written from [lib] now holds: its icons, the colours its Monet icons are drawn in, and for a theme
     * of HomeTint's own making ([generated]) its pictures, drawn in the wallpaper's colours.
     */
    @WorkerThread
    fun stamp(ctx: Context, lib: LibraryRef, generated: Boolean): String {
        val md = MessageDigest.getInstance("SHA-256")
        val icons = Store.libraryIcons(lib.id)
        for (i in icons) md.update("${i.target}|${i.file}|${i.color}\n".toByteArray())
        val original = Store.themeOriginal(lib.id)
        if (icons.any { !it.color }) {
            val (bg, fg) = Previews.colors(ctx, dark = false)
            md.update("m$bg/$fg\n".toByteArray())
        }
        if (generated) md.update("w${ctx.getColor(android.R.color.system_accent1_100)}/${ctx.getColor(android.R.color.system_accent3_200)}\n".toByteArray())
        // (Icons taken from a theme the library was imported from: that theme's own files.)
        original?.let { md.update("o${it.length()}\n".toByteArray()) }
        return md.digest().take(12).joinToString("") { "%02x".format(it) }
    }

    /** Whether theme [t] (HomeTint's) shows its library as it was, while that library and its colours changed since. */
    @WorkerThread
    fun outdated(ctx: Context, t: Installed): Boolean {
        val r = t.record ?: return false
        val lib = Store.config.libraries.firstOrNull { it.id == r.library } ?: return false
        return stamp(ctx, lib, r.generated) != r.stamp
    }

    // ---- reading the folder ----------------------------------------------------------------------------------------

    /** Descriptions read, by document: (size, time) they were read at, and what they said. */
    private val descriptions = HashMap<String, Pair<String, HwtTheme.Description?>>()

    /** Themes set aside to be removed (file name -> when), until their Undo is over. */
    private val setAside = HashMap<String, Long>()

    /** A theme is being written ([Job]): its unfinished files in the folder are not leftovers. */
    @Volatile private var writing = false

    /** The themes in the folder (by title); null when it can't be read (none chosen, or no longer allowed). */
    @WorkerThread
    fun list(ctx: Context): List<Installed>? {
        val tree = folder(ctx) ?: return null
        val cr = ctx.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = ArrayList<Installed>()
        val leftovers = ArrayList<Pair<String, Uri>>()
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val c = runCatching { cr.query(children, columns, null, null, null) }.getOrNull() ?: return null
        c.use {
            while (it.moveToNext()) {
                val id = it.getString(0) ?: continue
                val name = it.getString(1) ?: continue
                if (it.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                // HomeTint's own leftovers: themes set aside for an Undo that is over, files a write didn't finish.
                if (name.startsWith(".") && (name.endsWith(".hwt.deleted") || name.endsWith(".hwt.part") || name.endsWith(".hwt.old"))) {
                    leftovers += name to uri
                    continue
                }
                if (!name.endsWith(".hwt", ignoreCase = true)) continue
                val size = it.getLong(2)
                val modified = it.getLong(3)
                out += Installed(uri, name, size, modified, description(ctx, uri, id, "$size:$modified"), record(ctx, name))
            }
        }
        val now = SystemClock.elapsedRealtime()
        for ((name, uri) in leftovers) {
            val at = synchronized(setAside) { setAside[name.removePrefix(".").removeSuffix(".deleted")] }
            if (name.endsWith(".deleted") && at != null && now - at < UNDO_MS) continue
            if (!name.endsWith(".deleted") && writing) continue
            runCatching { DocumentsContract.deleteDocument(cr, uri) }
        }
        val chinese = ctx.resources.configuration.locales[0].language == "zh"
        return out.sortedBy { t -> t.title(chinese).lowercase() }
    }

    /** Theme [uri]'s description, read once for each [version] of the file. */
    private fun description(ctx: Context, uri: Uri, id: String, version: String): HwtTheme.Description? {
        synchronized(descriptions) { descriptions[id]?.takeIf { it.first == version }?.let { return it.second } }
        val d = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                // (Read as a stream up to the description: nothing else of the theme is looked at.)
                java.util.zip.ZipInputStream(input.buffered()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.name.replace('\\', '/') == HwtTheme.DESCRIPTION && !e.isDirectory) {
                            return@use LibraryZip.readLimited(z, 64 shl 10)?.let(HwtTheme::description)
                        }
                    }
                    null
                }
            }
        }.getOrNull()
        synchronized(descriptions) { descriptions[id] = version to d }
        return d
    }

    /** Theme [t]'s cover (its preview picture), [px] wide, or null. */
    @WorkerThread
    fun cover(ctx: Context, t: Installed, px: Int): android.graphics.Bitmap? = runCatching {
        ctx.contentResolver.openInputStream(t.uri)?.use { input ->
            java.util.zip.ZipInputStream(input.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val n = e.name.replace('\\', '/')
                    if (n == "preview/cover.jpg" || n == "preview/cover.png") {
                        val bytes = LibraryZip.readLimited(z, 16 shl 20) ?: return@use null
                        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                        if (o.outWidth <= 0 || o.outHeight <= 0) return@use null
                        // A square from its middle.
                        var sample = 1
                        while (o.outWidth / (sample * 2) >= px) sample *= 2
                        val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@use null
                        val side = minOf(b.width, b.height)
                        val square = android.graphics.Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
                        return@use android.graphics.Bitmap.createScaledBitmap(square, px, px, true)
                    }
                }
                null
            }
        }
    }.getOrNull()

    // ---- writing ---------------------------------------------------------------------------------------------------

    /** The folder can't be reached: none chosen, or HomeTint may no longer write there. */
    class FolderException : IOException("theme folder not reachable")

    /** The library a theme was written from was removed. */
    class LibraryGoneException : IOException("library removed")

    /** What [Job] does. */
    sealed interface Op {
        /** Library [library] as a theme: a new one, or the one HomeTint wrote from it before, as it is now. */
        data class Install(val library: String) : Op

        /** HomeTint's theme [file] from its library as it is now. */
        data class Update(val file: String) : Op

        /** Theme [file]'s icons from library [library] (everything else in it stays). */
        data class Replace(val file: String, val library: String) : Op
    }

    /** Writing a theme, one at a time, outside the page (a rotation doesn't stop it). */
    object Job {
        /** What is being written. */
        var running by mutableStateOf<Op?>(null)
            private set

        /** What writing gave (the theme's file name), until the page has said it. */
        class Finished(val op: Op, val result: Result<String>)

        var finished by mutableStateOf<Finished?>(null)

        private val main = Handler(Looper.getMainLooper())

        fun start(ctx: Context, op: Op) {
            if (running != null) return
            running = op
            val app = ctx.applicationContext
            Thread({
                val r = runCatching { run(app, op) }.onFailure { android.util.Log.w("HomeTint", "theme not written", it) }
                main.post {
                    running = null
                    finished = Finished(op, r)
                    tick.intValue++
                }
            }, "HomeTintTheme").start()
        }
    }

    @WorkerThread
    private fun run(ctx: Context, op: Op): String {
        val tree = folder(ctx) ?: throw FolderException()
        // (Read first: what an earlier write left unfinished is cleared then, and not while this one writes.)
        val themes = list(ctx) ?: throw FolderException()
        fun library(id: String) = Store.config.libraries.firstOrNull { it.id == id } ?: throw LibraryGoneException()
        val work = File(ctx.cacheDir, "themes").apply { mkdirs() }
        val temp = File(work, "out-" + System.nanoTime() + ".hwt")
        val base = File(work, "base-" + System.nanoTime() + ".hwt")
        writing = true
        try {
            when (op) {
                is Op.Install -> {
                    val lib = library(op.library)
                    // The theme HomeTint installed from it before (still there): that one, as it is now.
                    val own = themes.firstOrNull { it.record?.library == lib.id && it.record.own }
                    if (own != null) return write(ctx, tree, own, lib, temp, base)
                    temp.outputStream().use { HwtExport.write(ctx, lib, it) }
                    val name = unique(HwtExport.fileName(lib), themes.mapTo(HashSet()) { it.file.lowercase() })
                    val placed = place(ctx, tree, name, null, temp)
                    val generated = Store.themeOriginal(lib.id) == null
                    setRecord(ctx, placed, Record(lib.id, stamp(ctx, lib, generated), generated, own = true))
                    return placed
                }
                is Op.Update -> {
                    val t = themes.firstOrNull { it.file == op.file } ?: throw IOException("theme removed")
                    val lib = library(t.record?.library ?: throw LibraryGoneException())
                    return write(ctx, tree, t, lib, temp, base)
                }
                is Op.Replace -> {
                    val t = themes.firstOrNull { it.file == op.file } ?: throw IOException("theme removed")
                    val lib = library(op.library)
                    copy(ctx, t.uri, base)
                    temp.outputStream().use { HwtExport.rewrite(ctx, base, lib, it) }
                    val placed = place(ctx, tree, t.file, t.uri, temp)
                    setRecord(ctx, placed, Record(lib.id, stamp(ctx, lib, generated = false), generated = false, own = false))
                    return placed
                }
            }
        } finally {
            writing = false
            temp.delete()
            base.delete()
        }
    }

    /**
     * Theme [t] (HomeTint's, from [lib]) written again from [lib] as it is now: a theme of HomeTint's own making all
     * anew (its pictures in the colours of now), else only its icons.
     */
    private fun write(ctx: Context, tree: Uri, t: Installed, lib: LibraryRef, temp: File, base: File): String {
        val generated = t.record?.generated == true && Store.themeOriginal(lib.id) == null
        if (generated) temp.outputStream().use { HwtExport.write(ctx, lib, it) }
        else {
            copy(ctx, t.uri, base)
            temp.outputStream().use { HwtExport.rewrite(ctx, base, lib, it) }
        }
        val placed = place(ctx, tree, t.file, t.uri, temp)
        setRecord(ctx, placed, Record(lib.id, stamp(ctx, lib, generated), generated, t.record?.own == true))
        return placed
    }

    /** [name], or with "-2", "-3"… before ".hwt" when the folder has a file of that name ([taken], in lower case). */
    private fun unique(name: String, taken: Set<String>): String {
        if (name.lowercase() !in taken) return name
        val stem = name.removeSuffix(".hwt")
        return (2..999).asSequence().map { "$stem-$it.hwt" }.first { it.lowercase() !in taken }
    }

    /** Document [uri] copied to [to], at most [MAX_THEME_BYTES]. */
    private fun copy(ctx: Context, uri: Uri, to: File) {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("can't read $uri")
        input.use { i ->
            to.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_THEME_BYTES) throw Libraries.TooLargeException("theme")
                    o.write(buf, 0, n)
                }
            }
        }
    }

    /**
     * [temp] put in the folder as [name]: a new file, or over theme [existing]; written beside it first under a hidden
     * name and then renamed (the theme app never finds half a theme). Returns the file's name as the folder has it.
     */
    private fun place(ctx: Context, tree: Uri, name: String, existing: Uri?, temp: File): String {
        val cr = ctx.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        fun fill(doc: Uri) {
            val o = cr.openOutputStream(doc, "wt") ?: throw IOException("can't write $doc")
            o.use { out -> temp.inputStream().use { it.copyTo(out, 64 * 1024) } }
        }
        fun nameOf(doc: Uri): String = runCatching {
            cr.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: name
        val part = DocumentsContract.createDocument(cr, parent, TYPE, ".$name.part") ?: throw IOException("can't create $name")
        try {
            fill(part)
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(cr, part) }
            throw t
        }
        if (existing == null) {
            runCatching { DocumentsContract.renameDocument(cr, part, name) }.getOrNull()?.let { return nameOf(it) }
            // (A folder that can't rename: written under its name.)
            runCatching { DocumentsContract.deleteDocument(cr, part) }
            val doc = DocumentsContract.createDocument(cr, parent, TYPE, name) ?: throw IOException("can't create $name")
            try {
                fill(doc)
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(cr, doc) }
                throw t
            }
            return nameOf(doc)
        }
        val aside = runCatching { DocumentsContract.renameDocument(cr, existing, ".$name.old") }.getOrNull()
        if (aside == null) {
            // (A folder that can't rename: written over in place.)
            runCatching { DocumentsContract.deleteDocument(cr, part) }
            fill(existing)
            return name
        }
        val placed = runCatching { DocumentsContract.renameDocument(cr, part, name) }.getOrNull()
        if (placed == null) {
            runCatching { DocumentsContract.renameDocument(cr, aside, name) }
            runCatching { DocumentsContract.deleteDocument(cr, part) }
            throw IOException("can't put $name in place")
        }
        runCatching { DocumentsContract.deleteDocument(cr, aside) }
        return nameOf(placed)
    }

    // ---- removing --------------------------------------------------------------------------------------------------

    /** A theme set aside to be removed, for [restore]: its file name and where it is now. */
    class Removed(val file: String, val aside: Uri, internal val record: Record?)

    /** Removes theme [t] from the folder: set aside (hidden from the theme app) until its Undo is over. */
    @WorkerThread
    fun remove(ctx: Context, t: Installed): Removed? {
        val aside = runCatching { DocumentsContract.renameDocument(ctx.contentResolver, t.uri, ".${t.file}.deleted") }.getOrNull() ?: return null
        synchronized(setAside) { setAside[t.file] = SystemClock.elapsedRealtime() }
        val r = t.record
        setRecord(ctx, t.file, null)
        tick.intValue++
        return Removed(t.file, aside, r)
    }

    /** Brings back theme [r] (Undo). */
    @WorkerThread
    fun restore(ctx: Context, r: Removed) {
        val back = runCatching { DocumentsContract.renameDocument(ctx.contentResolver, r.aside, r.file) }.getOrNull() ?: return
        synchronized(setAside) { setAside.remove(r.file) }
        val name = runCatching {
            ctx.contentResolver.query(back, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: r.file
        r.record?.let { setRecord(ctx, name, it) }
        tick.intValue++
    }

    /** Opens Huawei's theme app (where themes in the folder are applied); false when it isn't installed. */
    fun openThemeApp(ctx: Context): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(HUAWEI_THEMES) ?: return false
        return runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** Whether Huawei's theme app is installed. */
    fun hasThemeApp(ctx: Context): Boolean = ctx.packageManager.getLaunchIntentForPackage(HUAWEI_THEMES) != null
}
