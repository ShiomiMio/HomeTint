// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip

/**
 * Converting a file without installing anything: an icon pack's APK into a Huawei / Honor theme, and a theme into an
 * icon pack's APK, each with the icons for the apps on this phone (as every icon pack HomeTint makes). The APK is only
 * read: its resources, through the system; none of its code runs. One conversion at a time, outside the page (a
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

    /** A picked file, copied into the cache ([file]): an icon pack or a theme, its name and version. */
    class Source(val file: File, val kind: Kind, val name: String, val version: String) {
        /** As a page keeps it (across rotation, and the app being stopped while a file picker is open). */
        fun save() = arrayListOf(file.path, kind.name, name, version)

        companion object {
            /** A source [save]d before, while its copy is still there. */
            fun restore(ctx: Context, saved: List<String>?): Source? = runCatching {
                val (path, kind, name, version) = saved ?: return null
                Source(File(path).takeIf { it.isFile && it.parentFile == dir(ctx) } ?: return null, Kind.valueOf(kind), name, version)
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
        if (size == 0L) runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
    }

    // ---- converting ------------------------------------------------------------------------------------------------

    /** What is being converted (null: nothing), and how many icons are done. */
    var running by mutableStateOf<Kind?>(null)
        private set
    var progress by mutableIntStateOf(0)
        private set

    /** How the last conversion went (the icons written), until a page has said it. */
    class Finished(val kind: Kind, val result: Result<Int>)

    var finished by mutableStateOf<Finished?>(null)

    private val main = Handler(Looper.getMainLooper())

    /**
     * Converts [s] into document [out] (from the system's file picker), written once the conversion is done: when it
     * fails, the document goes again if it was written to or is empty (an existing file chosen to be written over is
     * left as it was). Waits while another conversion runs.
     */
    fun start(ctx: Context, s: Source, out: Uri) {
        val app = ctx.applicationContext
        if (running != null) {
            main.postDelayed({ start(app, s, out) }, 500)
            return
        }
        running = s.kind
        progress = 0
        Thread({
            val step = { n: Int -> main.post { progress = n }; Unit }
            var wrote = false
            val r = runCatching {
                // (Made in the cache first: [out] is written only with a finished file.)
                val (made, icons) = when (s.kind) {
                    Kind.PACK -> {
                        val f = File(dir(app), "out-" + System.nanoTime() + ".hwt")
                        try {
                            f to f.outputStream().use { o -> packTheme(app, s.file, o, step) }
                        } catch (t: Throwable) {
                            f.delete()
                            throw t
                        }
                    }
                    Kind.THEME -> themePack(app, s, step)
                }
                try {
                    val o = app.contentResolver.openOutputStream(out, "wt") ?: throw IOException("no stream")
                    wrote = true
                    o.use { made.inputStream().use { i -> i.copyTo(o) } }
                } finally {
                    if (s.kind == Kind.THEME) made.parentFile?.deleteRecursively() else made.delete()
                }
                icons
            }.onFailure { Log.w("HomeTint", "conversion failed", it) }
            if (r.isFailure) {
                if (wrote) runCatching { DocumentsContract.deleteDocument(app.contentResolver, out) } else deleteIfEmpty(app, out)
            }
            s.file.delete()
            main.post {
                running = null
                finished = Finished(s.kind, r)
            }
        }, "HomeTintConvert").start()
    }

    /**
     * The icon pack in APK [apk] written to [out] as a theme of its own: the pack's icon for each app on this phone it
     * has one for, [HwtTheme.ICON_SIDE] a side; named, credited and versioned as the pack says. Returns the icons
     * written; [Libraries.NoIconsException] when it has none for an app here.
     */
    @WorkerThread
    fun packTheme(ctx: Context, apk: File, out: OutputStream, progress: (Int) -> Unit = {}): Int {
        val a = IconPacks.archive(ctx, apk) ?: throw UnknownException()
        // Its components by package (as IconPacks.matches reads them), the first entry for an app counting.
        val byPkg = HashMap<String, MutableList<Pair<String, IconPacks.Item>>>()
        for (item in IconPacks.items(a.res, a.pkg)) for (c in item.components) {
            val inner = c.removePrefix("ComponentInfo{").removeSuffix("}")
            byPkg.getOrPut(inner.substringBefore('/')) { ArrayList(1) } += inner.substringAfter('/', "") to item
        }
        val chosen = LinkedHashMap<String, IconPacks.Item>()
        for (e in Apps.load(ctx)) {
            val act = e.component.className
            val item = byPkg[e.pkg]?.firstOrNull { (cls, _) -> cls.isEmpty() || cls == act || (cls.startsWith(".") && e.pkg + cls == act) }?.second ?: continue
            chosen.putIfAbsent(Apps.targetOf(e), item)
        }
        if (chosen.isEmpty()) throw Libraries.NoIconsException()
        // (A pack that names no author: HomeTint, which made the theme, as for a library's theme (HwtExport.write).)
        val author = a.author.ifEmpty { "HomeTint" }
        val description = HwtTheme.Description(
            title = a.name,
            titleCn = a.name,
            author = author,
            designer = author,
            version = HwtTheme.version(a.version),
            brief = a.description,
        )
        val icons = chosen.asSequence().map { (target, item) -> target to { IconPacks.drawable(a.res, a.pkg, item.drawable)?.let(::draw) } }
        return HwtExport.writeTheme(ctx, description, icons, out, progress)
    }

    private fun draw(d: Drawable): Bitmap? = runCatching {
        val side = HwtTheme.ICON_SIDE
        createBitmap(side, side).also { b ->
            d.setBounds(0, 0, side, side)
            d.draw(Canvas(b))
        }
    }.getOrNull()

    /**
     * Theme [s] made into an icon pack's APK, in the cache (the caller deletes its folder), with the icons it holds:
     * the theme's icons for the apps on this phone as colour icons, named and credited as the theme says, signed with
     * this phone's pack key. Nothing is installed and no library is added: the icons are HomeTint's files only while
     * the pack is made (then cleaned up with the rest nothing refers to).
     */
    @WorkerThread
    fun themePack(ctx: Context, s: Source, progress: (Int) -> Unit): Pair<File, Int> {
        val inspection = Libraries.inspectOwned(ctx, s.file, s.name)
        try {
            return Store.holdingFiles {
                val made = Libraries.iconsOf(ctx, inspection, progress)
                val id = Libraries.newId()
                Store.writeLibrary(id, made.icons)
                try {
                    val lib = made.entry(id, null).copy(enabled = true)
                    val r = IconPackExport.Record(
                        pkg = IconPackExport.newPackage(), name = lib.name, versionCode = 1, style = IconPackExport.Style.COLOR, hidden = false,
                        icons = 0, stamp = "", at = System.currentTimeMillis(), auto = false, library = id,
                    )
                    val (apk, record) = IconPackExport.build(ctx, r, IconPackExport.libraryConfig(lib), progress)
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
