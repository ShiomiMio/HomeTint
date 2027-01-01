// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.bestEffort

/**
 * Converting a file without installing anything: an icon pack's APK into a Huawei / Honor theme, and a theme into an
 * icon pack's APK, each through a library made of it (so with everything of the one the other can say, as a library
 * has it). The APK is only read: its resources, through the system; none of its code runs. One conversion at a time, outside the page (a
 * rotation doesn't stop it).
 */
object Convert {
    /** Most bytes of a picked file (as much as a theme HomeTint writes over). */
    const val MAX_BYTES = 512L shl 20

    /** Copies older than this that nothing converts any more are deleted. */
    private const val MAX_AGE_MS = 3_600_000L

    /** An APK's type, as file pickers know it. */
    const val APK_TYPE = "application/vnd.android.package-archive"

    /** What a picked file is. */
    enum class Kind { PACK, THEME }

    /** What a file becomes: an icon pack's APK, or a Huawei / Honor theme. */
    enum class Target { PACK, THEME }

    /**
     * A picked file, copied into the cache ([file]): an icon pack or a theme, its name and version. [foreign]: another
     * system's theme (ForeignThemes), which can become either [Target].
     */
    class Source(val file: File, val kind: Kind, val name: String, val version: String, val foreign: Boolean = false) {
        /** What it becomes when there is only one choice. */
        val target: Target? get() = when {
            kind == Kind.PACK -> Target.THEME
            foreign -> null
            else -> Target.PACK
        }

        /** As a page keeps it (across rotation, and the app being stopped while a file picker is open). */
        fun save() = arrayListOf(file.path, kind.name, name, version, foreign.toString())

        companion object {
            /** A source [save]d before, while its copy is still there. */
            fun restore(ctx: Context, saved: List<String>?): Source? = runCatching {
                val s = saved ?: return null
                val (path, kind, name, version) = s
                Source(File(path).takeIf { it.isFile && it.parentFile == dir(ctx) } ?: return null, Kind.valueOf(kind), name, version,
                    s.getOrNull(4) == "true")
            }.getOrNull()
        }
    }

    /** The file is neither an icon pack nor a theme. */
    class UnknownException : IOException("not an icon pack or a theme")

    private fun dir(ctx: Context) = File(ctx.cacheDir, "convert").apply { mkdirs() }

    /**
     * Copies [uri] into the cache and says what it is. [UnknownException] when it is neither an icon pack (an APK with
     * an icon map) nor a theme; [Libraries.TooLargeException] past [MAX_BYTES].
     */
    @WorkerThread
    fun inspect(ctx: Context, uri: Uri): Source {
        val dir = dir(ctx)
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > MAX_AGE_MS) it.deleteRecursively() }
        val file = File(dir, "in-" + System.nanoTime())
        try {
            copy(ctx, uri, file)
            // Another system's theme (HyperOS, OriginOS, ColorOS, One UI): becomes an icon pack or a Huawei / Honor theme.
            ForeignThemes.peek(ctx, file)?.let { d ->
                if (ForeignThemes.locked(file)) throw Libraries.LockedThemeException()
                return Source(file, Kind.THEME, ForeignThemes.title(ctx, d).ifEmpty { "Theme" }, d.version, foreign = true)
            }
            IconPacks.archive(ctx, file)?.let { a ->
                if (runCatching { IconPacks.items(a.res, a.pkg) }.getOrDefault(emptyList()).isEmpty()) throw UnknownException()
                return Source(file, Kind.PACK, a.name, a.version)
            }
            val d = runCatching {
                LibraryZip.open(file).use { z ->
                    if (!HwtTheme.isTheme(z)) return@use null
                    z.getEntry(HwtTheme.DESCRIPTION)?.let { e -> z.getInputStream(e).use { LibraryZip.readLimited(it, 64 shl 10) } }
                        ?.let { runCatching { HwtTheme.description(it) }.getOrNull() } ?: HwtTheme.Description()
                }
            }.getOrNull() ?: throw UnknownException()
            val chinese = ctx.resources.configuration.locales[0].language == "zh"
            val name = (if (chinese) d.titleCn.ifEmpty { d.title } else d.title.ifEmpty { d.titleCn }).ifEmpty { "Theme" }
            return Source(file, Kind.THEME, name, d.version)
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    /** Copies [uri] to [file]; [Libraries.TooLargeException] past [MAX_BYTES]. */
    @WorkerThread
    fun copy(ctx: Context, uri: Uri, file: File) {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("can't read $uri")
        input.use { i ->
            file.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw Libraries.TooLargeException("file")
                    o.write(buf, 0, n)
                }
            }
        }
    }

    /**
     * Files picked on a page ([pick], by the page's held-messages key) and what they are, until the page takes them: read
     * outside the page, so a rotation meanwhile doesn't lose them.
     */
    val picked = mutableStateMapOf<String, Result<Source>>()

    /** Reads [uri] for the page [key] ([inspect]); what it is ends up in [picked]. */
    fun pick(ctx: Context, key: String, uri: Uri) {
        val app = ctx.applicationContext
        UiTasks.scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { inspect(app, uri) } }
            // (One the page hasn't taken yet is replaced.)
            picked.put(key, r)?.getOrNull()?.let(::discard)
        }
    }

    /** Deletes [s]'s copy. */
    fun discard(s: Source?) {
        s?.file?.delete()
    }

    /**
     * Writing to a document failed; [doc] is that document as it is now (to remove, written to: [writeDocument]).
     * [begun]: it was opened for writing, so what was in it is gone.
     */
    class DocumentException(val doc: Uri, cause: Throwable, val begun: Boolean = true) : IOException(cause)

    /**
     * Finished file [from] written to document [uri] (one the user chose to save to). A theme in a folder on the phone's
     * storage is set aside under a name no theme app reads (".<name>.part", which the theme folder's listing keeps
     * meanwhile: HwtThemes.whileSaving) while it is written, and given its name back once it is complete: a theme app
     * that read the document while it was still empty (as soon as it was made) and kept what it found would not list it
     * (found with Honor's theme app, which listed themes moved into its folder at once and ones saved there only after
     * it was restarted). Throws [DocumentException] when it can't be written or given its name back.
     */
    @WorkerThread
    fun writeDocument(ctx: Context, uri: Uri, from: File) {
        val cr = ctx.contentResolver
        fun write(doc: Uri) {
            var begun = false
            try {
                val o = cr.openOutputStream(doc, "wt") ?: throw IOException("no stream")
                begun = true
                o.use { from.inputStream().use { i -> i.copyTo(o, 64 * 1024) } }
            } catch (t: Throwable) {
                throw t as? DocumentException ?: DocumentException(doc, t, begun)
            }
        }
        val name = runCatching {
            cr.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                if (c.moveToFirst() && c.getInt(1) and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { uri.authority == EXTERNAL_STORAGE && HwtThemes.isThemeFile(it) }
        if (name == null) return write(uri)
        HwtThemes.whileSaving {
            // (A renamed document has another id: the old Uri is no longer it.)
            val aside = runCatching { DocumentsContract.renameDocument(cr, uri, ".$name.part") }.getOrNull()
            if (aside == null) {
                write(uri)
            } else {
                try {
                    write(aside)
                } catch (t: DocumentException) {
                    throw DocumentException(runCatching { DocumentsContract.renameDocument(cr, aside, name) }.getOrNull() ?: aside, t.cause ?: t, t.begun)
                }
                val done = runCatching { DocumentsContract.renameDocument(cr, aside, name) }
                if (done.getOrNull() == null) throw DocumentException(aside, done.exceptionOrNull() ?: IOException("not renamed"))
            }
        }
    }

    /** The phone's storage as the file picker shows it (where theme folders are). */
    private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

    /**
     * Deletes document [uri] when nothing is in it (one the file picker just made); an existing file chosen to be
     * written over stays.
     */
    @WorkerThread
    fun deleteIfEmpty(ctx: Context, uri: Uri) {
        val size = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull()
        if (size == 0L) bestEffort { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
    }

    // ---- converting ------------------------------------------------------------------------------------------------

    /** What is being converted (null: nothing), and how many icons are done. */
    var running by mutableStateOf<Kind?>(null)
        private set
    var progress by mutableStateOf(Libraries.Progress(0))
        private set

    /** How the last conversion went (the icons written; [leftOut]: those a theme had no room for), until a page has said it. */
    class Finished(val target: Target, val result: Result<Int>, val leftOut: Int = 0)

    var finished by mutableStateOf<Finished?>(null)

    private val main = Handler(Looper.getMainLooper())

    /**
     * Converts [s] into document [out] (from the system's file picker), written once the conversion is done: when it
     * fails, the document goes again if it was written to or is empty (an existing file chosen to be written over is
     * left as it was). Waits while another conversion runs.
     */
    fun start(ctx: Context, s: Source, out: Uri, target: Target) {
        val app = ctx.applicationContext
        if (running != null) {
            main.postDelayed({ start(app, s, out, target) }, 500)
            return
        }
        running = s.kind
        progress = Libraries.Progress(0)
        Thread({
            val step = { p: Libraries.Progress -> main.post { progress = p }; Unit }
            var left = 0
            val r = runCatching { WorkJob.during(app) {
                // (Made in the cache first: [out] is written only with a finished file.)
                val (made, icons) = when {
                    s.kind == Kind.THEME && target == Target.THEME -> themeTheme(app, s, step, HwtThemes.takenTitles(app)) { left = it }
                    s.kind == Kind.PACK -> {
                        val f = File(dir(app), "out-" + System.nanoTime() + ".hwt")
                        try {
                            f to f.outputStream().use { o -> packTheme(app, s.file, o, step, HwtThemes.takenTitles(app)) { left = it } }
                        } catch (t: Throwable) {
                            f.delete()
                            throw t
                        }
                    }
                    else -> themePack(app, s, step)
                }
                try {
                    writeDocument(app, out, made)
                } finally {
                    if (s.kind == Kind.THEME && target == Target.PACK) made.parentFile?.deleteRecursively() else made.delete()
                }
                icons
            } }.onFailure { Log.w("HomeTint", "conversion failed", it) }
            if (r.isFailure) {
                // (An existing file chosen to be written over stays when nothing was written to it.)
                val failed = r.exceptionOrNull() as? DocumentException
                if (failed?.begun == true) bestEffort { DocumentsContract.deleteDocument(app.contentResolver, failed.doc) }
                else deleteIfEmpty(app, failed?.doc ?: out)
            }
            s.file.delete()
            main.post {
                running = null
                finished = Finished(target, r, if (r.isSuccess) left else 0)
            }
        }, "HomeTintConvert").start()
    }

    /**
     * The icon pack in APK [apk] written to [out] as a theme of its own: made into a library first, as converting it
     * does (LibraryMaker.createFromPack: every colour icon it has, not only for the apps on this phone, and what else it
     * has that a theme can say, HwtExport), named, credited and versioned as the pack says. Nothing is installed and no
     * library is added: the icons are HomeTint's files only while the theme is made. Returns the icons written;
     * [Libraries.NoIconsException] when it has none for an app.
     */
    @WorkerThread
    fun packTheme(ctx: Context, apk: File, out: OutputStream, progress: (Libraries.Progress) -> Unit = {}, taken: Set<String> = emptySet(),
                  leftOut: (Int) -> Unit = {}): Int {
        val a = IconPacks.archive(ctx, apk) ?: throw UnknownException()
        return IconPacks.reading(a) {
            Store.holdingFiles {
                val info = LibraryMaker.NewLibrary(a.name, a.author, a.description, a.version,
                    translations = LibraryMaker.packTexts(a.meta, a.name, a.description, ctx.resources.configuration.locales[0]))
                // (A pack HomeTint made has its library's own Monet icons too: a theme draws those of apps with no
                // colour icon, as from the library itself, HwtExport.chosen.)
                val content = if (a.meta.hometint) LibraryMaker.Content.BOTH else LibraryMaker.Content.COLOR
                val made = LibraryMaker.createFromPack(ctx, info, content, LibraryMaker.PackOptions(a.pkg, whole = true),
                    Apps.load(ctx), progress)
                val lib = made.entry("convert", null)
                // (A pack that names no author: HomeTint, which made the theme, as for a library's theme (HwtExport.write).)
                val author = lib.author.ifEmpty { HwtTheme.WRITER }
                val (title, titleCn) = HwtExport.unique(lib.name to lib.title(Locale.SIMPLIFIED_CHINESE), taken)
                val description = HwtTheme.Description(
                    title = title,
                    titleCn = titleCn,
                    author = author,
                    designer = lib.designer.ifEmpty { author },
                    brief = lib.description,
                )
                HwtExport.writeTheme(ctx, description, made.icons, made.extras, out, leftOut = leftOut, lib = lib)
            }
        }
    }

    /**
     * Theme [s] (another system's) written as a Huawei / Honor theme of its own, in the cache: made into a library first
     * ([Libraries.iconsOf]: its icons as colour icons, its look for other apps), named, credited and versioned as the
     * theme says. Nothing is installed and no library is added.
     */
    @WorkerThread
    fun themeTheme(ctx: Context, s: Source, progress: (Libraries.Progress) -> Unit, taken: Set<String>, leftOut: (Int) -> Unit): Pair<File, Int> {
        val f = File(dir(ctx), "out-" + System.nanoTime() + ".hwt")
        try {
            return f to f.outputStream().use { o -> foreignTheme(ctx, s.file, s.name, o, progress, taken, leftOut) }
        } catch (t: Throwable) {
            f.delete()
            throw t
        }
    }

    /**
     * Another system's theme [file] written to [out] as a Huawei / Honor theme of its own (see [themeTheme]), titled
     * apart from the themes [taken]; the icons written.
     */
    @WorkerThread
    fun foreignTheme(ctx: Context, file: File, name: String, out: java.io.OutputStream, progress: (Libraries.Progress) -> Unit, taken: Set<String>,
                     leftOut: (Int) -> Unit): Int {
        val inspection = Libraries.inspectOwned(ctx, file, name)
        try {
            return Store.holdingFiles {
                val made = Libraries.iconsOf(ctx, inspection, progress)
                val lib = made.entry("convert", null)
                val author = lib.author.ifEmpty { HwtTheme.WRITER }
                val (title, titleCn) = HwtExport.unique(lib.name to lib.title(Locale.SIMPLIFIED_CHINESE), taken)
                val description = HwtTheme.Description(title = title, titleCn = titleCn, author = author,
                    designer = lib.designer.ifEmpty { author }, version = lib.version, brief = lib.description)
                HwtExport.writeTheme(ctx, description, made.icons, made.extras, out, leftOut = leftOut, lib = lib)
            }
        } finally {
            Libraries.discard(inspection)
        }
    }

    /**
     * Theme [s] made into an icon pack's APK, in the cache (the caller deletes its folder), as a library of it has it:
     * its icons as colour icons, with its look for apps without an icon, adaptive layers, clocks and icons for
     * launchers' keywords; named and credited as the theme says, signed with this phone's pack key. Nothing is installed and no library is added: the icons are HomeTint's files only while
     * the pack is made (then cleaned up with the rest nothing refers to).
     */
    @WorkerThread
    fun themePack(ctx: Context, s: Source, progress: (Libraries.Progress) -> Unit): Pair<File, Int> {
        val inspection = Libraries.inspectOwned(ctx, s.file, s.name)
        try {
            return Store.holdingFiles {
                val made = Libraries.iconsOf(ctx, inspection, progress)
                val id = Libraries.newId()
                Store.writeLibrary(id, made.icons)
                // (What the theme has beyond its icons: its look for other apps, layers, clocks, keywords.)
                Store.writePackExtras(id, made.extras)
                try {
                    val lib = made.entry(id, null).copy(enabled = true)
                    val r = IconPackExport.Record(
                        pkg = IconPackExport.newPackage(), name = lib.name, versionCode = 1, style = IconPackExport.Style.COLOR, hidden = false,
                        icons = 0, stamp = "", at = System.currentTimeMillis(), auto = false, library = id,
                    )
                    val (apk, record) = IconPackExport.build(ctx, r, forHere = false, IconPackExport.libraryConfig(lib)) { n, all -> progress(Libraries.Progress(n, all)) }
                    apk to record.icons
                } finally {
                    Store.dropLibrary(id)
                }
            }
        } finally {
            Libraries.discard(inspection)
        }
    }
}
