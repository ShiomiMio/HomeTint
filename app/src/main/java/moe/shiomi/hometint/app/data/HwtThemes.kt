// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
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
import androidx.core.graphics.scale
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.bestEffort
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

    /** The theme apps that apply themes from the folder: Huawei's, Honor's (not checked on a phone of either). */
    private const val HUAWEI_THEMES = "com.huawei.android.thememanager"
    private const val HONOR_THEMES = "com.hihonor.android.thememanager"
    private val THEME_APPS = listOf(HUAWEI_THEMES, HONOR_THEMES)

    /** System properties that give the system's version: EMUI (HarmonyOS 2–4 keep it too), HarmonyOS, MagicOS. */
    private val SYSTEM_PROPS = listOf("ro.build.version.emui", "hw_sc.build.platform.version", "ro.build.version.magic")

    /** Most bytes of a theme copied to be written over (as much as HwtExport reads from one). */
    private const val MAX_THEME_BYTES = 512L shl 20

    /**
     * Most bytes unpacked from a theme to find its description or cover, as much as a theme HomeTint writes over (an
     * entry that unpacks to more can't keep the listing busy).
     */
    private const val MAX_SCAN_BYTES = MAX_THEME_BYTES

    /** How HwtExport draws a library into a theme: raised when that changes, so the themes written before can be updated. */
    private const val DRAWING = 1

    /** How long a removed theme can be brought back (its file set aside meanwhile). */
    private const val UNDO_MS = 5 * 60_000L

    /**
     * Whether the theme app here is Honor's: the app decides, not the brand (Honor phones Huawei made before 2021 run
     * HarmonyOS with Huawei's), then the system or the maker where neither app is found.
     */
    private fun honor(ctx: Context): Boolean = honorThemes(installed = { ctx.packageManager.getLaunchIntentForPackage(it) != null },
        magic = !systemProperty("ro.build.version.magic").isNullOrBlank(), maker = Build.MANUFACTURER)

    internal fun honorThemes(installed: (String) -> Boolean, magic: Boolean, maker: String): Boolean =
        installed(HONOR_THEMES) || !installed(HUAWEI_THEMES) && (magic || maker.equals("HONOR", true))

    private fun brand(name: String) = Build.MANUFACTURER.equals(name, true) || Build.BRAND.equals(name, true)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Bumped when the folder or the themes in it change: pages read it again. */
    val tick = mutableIntStateOf(0)

    /**
     * The folder the theme app here reads: "<prefix>/Themes", the prefix a system property gives
     * (hw.system.folderPrefix on Huawei's, mscw.system.folderPrefix on Honor's, as their theme apps read it), else the
     * brand's name.
     */
    fun defaultFolder(ctx: Context): String {
        val honor = honor(ctx)
        val prefix = systemProperty(if (honor) "mscw.system.folderPrefix" else "hw.system.folderPrefix")?.trim()?.trim('/')
        return (prefix?.ifEmpty { null } ?: if (honor) "Honor" else "Huawei") + "/Themes"
    }

    /**
     * Whether the chosen folder is the one the theme app reads: [defaultFolder], on the phone's own storage for Honor's
     * (which reads only that one; Huawei's reads it on every storage).
     */
    fun folderRead(ctx: Context): Boolean {
        val t = prefs(ctx).getString("tree", null)?.let(Uri::parse) ?: return false
        val id = runCatching { DocumentsContract.getTreeDocumentId(t) }.getOrNull() ?: return false
        return id.substringAfter(':').equals(defaultFolder(ctx), ignoreCase = true) && (!honor(ctx) || id.substringBefore(':') == "primary")
    }

    /**
     * The extension of a theme written here: Honor's own ".hnt" for Honor's theme app (the themes it is known to list and
     * apply), else ".hwt" (the only one Huawei's lists).
     */
    fun extension(ctx: Context): String = if (honor(ctx)) ".hnt" else ".hwt"

    /** Whether [name] is a theme's file name (".hwt", ".hnt"). */
    fun isThemeFile(name: String): Boolean = name.endsWith(".hwt", ignoreCase = true) || name.endsWith(".hnt", ignoreCase = true)

    /**
     * The titles (both kinds, lower case) of the themes in the folder but file [except]: a theme written here takes none
     * of them, as the theme app passes over a theme whose title it lists already. Empty without a folder.
     */
    @WorkerThread
    fun takenTitles(ctx: Context, except: String? = null): Set<String> =
        if (folder(ctx) == null) emptySet() else titles(runCatching { list(ctx) }.getOrNull() ?: emptyList(), except)

    /** Where the folder picker opens: that folder, when there is one. */
    fun initialUri(ctx: Context): Uri = DocumentsContract.buildDocumentUri(EXTERNAL, "primary:" + defaultFolder(ctx))

    @Volatile private var detectedOnce: Boolean? = null

    /**
     * Whether this phone runs EMUI, HarmonyOS or MagicOS, whose theme app applies these themes: a version in the
     * system's properties, that theme app, or a Huawei or Honor phone. (Read once.)
     */
    private fun detected(ctx: Context): Boolean = detectedOnce ?: (SYSTEM_PROPS.any { !systemProperty(it).isNullOrBlank() } || hasThemeApp(ctx) ||
        brand("HUAWEI") || brand("HONOR")).also { detectedOnce = it }

    // android.os.SystemProperties has no public API; a missing class or method only means "not set" (runCatching).
    @SuppressLint("PrivateApi")
    private fun systemProperty(key: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as? String
    }.getOrNull()

    /**
     * Whether the themes page and "Install as theme" are offered: as set in Settings, else where the phone's system has
     * the theme app ([detected]). Exporting a library as a theme and importing one are always there.
     */
    fun shown(ctx: Context): Boolean = UiPrefs.themes ?: detected(ctx)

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
        // (The folder before is let go only once the new one is HomeTint's to keep.)
        if (runCatching { c.contentResolver.takePersistableUriPermission(tree, flags) }.isFailure) return
        prefs(c).getString("tree", null)?.let(Uri::parse)?.takeIf { it != tree }?.let { old ->
            // (Reading it stays with "Themes on this device" when it is a folder chosen there.)
            val rest = if (old in SystemThemes.folders(c)) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else flags
            bestEffort { c.contentResolver.releasePersistableUriPermission(old, rest) }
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
            ?.ifEmpty { null } ?: file.substringBeforeLast('.')
    }

    /**
     * A theme HomeTint wrote from library [library], as that library and the colours were then ([stamp]); [generated]:
     * a theme of HomeTint's own making (its wallpapers and previews too); [own]: installed as that library's theme (not
     * another theme whose icons were replaced with it); [size]: its file's size then (another file of that name later,
     * written by something else, isn't taken for it).
     */
    data class Record(val library: String, val stamp: String, val generated: Boolean, val own: Boolean, val size: Long = -1)

    /**
     * Where theme [file]'s record is kept: by folder ("rec:<folder>/<file>"), so the records of a folder chosen before
     * stay for when it is chosen again.
     */
    /** Whether HomeTint ever wrote a theme on this phone that it has a record of. */
    fun made(ctx: Context): Boolean = prefs(ctx).all.keys.any { it.startsWith("rec:") }

    private fun recordKey(ctx: Context, file: String) = recordPrefix(ctx) + file

    private fun recordPrefix(ctx: Context) = "rec:" + Integer.toHexString(prefs(ctx).getString("tree", null).orEmpty().hashCode()) + "/"

    private fun record(ctx: Context, file: String): Record? = prefs(ctx).getString(recordKey(ctx, file), null)?.let {
        runCatching {
            JSONObject(it).let { j -> Record(j.getString("lib"), j.optString("stamp"), j.optBoolean("gen"), j.optBoolean("own"), j.optLong("size", -1)) }
        }.getOrNull()
    }

    private fun setRecord(ctx: Context, file: String, r: Record?) = prefs(ctx).edit {
        if (r == null) remove(recordKey(ctx, file))
        else putString(recordKey(ctx, file), JSONObject().put("lib", r.library).put("stamp", r.stamp).put("gen", r.generated).put("own", r.own)
            .put("size", r.size).toString())
    }

    /**
     * What a theme written from [lib] now holds: its icons and their shape, the colours its Monet icons are drawn in and
     * their sizes, and for a theme of HomeTint's own making ([generated]) its pictures, drawn in the wallpaper's colours.
     */
    @WorkerThread
    fun stamp(ctx: Context, lib: LibraryRef, generated: Boolean): String {
        val md = MessageDigest.getInstance("SHA-256")
        val icons = Store.libraryIcons(lib.id)
        for (i in icons) md.update("${i.target}|${i.file}|${i.color}\n".toByteArray())
        md.update("d$DRAWING/${lib.shape.id}\n".toByteArray())
        val original = Store.themeOriginal(lib.id)
        val monet = icons.filter { !it.color }
        if (monet.isNotEmpty()) {
            val (bg, fg) = Previews.colors(ctx, dark = false)
            md.update("m$bg/$fg\n".toByteArray())
            val c = Store.config
            md.update("s${c.scale}/${monet.joinToString("/") { Previews.glyphScale(c, it.target).toString() }}\n".toByteArray())
        }
        if (generated) Previews.gradient(ctx).let { (from, to) -> md.update("w$from/$to\n".toByteArray()) }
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

    /** Themes being saved into a folder the user picked ([whileSaving]): theirs may be the theme folder. */
    private val saving = java.util.concurrent.atomic.AtomicInteger()

    /** Runs [block] (saving a theme to a document) with unfinished files in the theme folder kept as they are. */
    fun <T> whileSaving(block: () -> T): T {
        saving.incrementAndGet()
        try {
            return block()
        } finally {
            saving.decrementAndGet()
        }
    }

    /**
     * HomeTint's own files in the folder: ".<name>.hwt.deleted" (set aside for an Undo), ".part" (being written),
     * ".old" (the theme a write replaces, until it is in place); the folder may have added " (1)" when the name was taken.
     */
    private val LEFTOVER = Regex("""^\.(.+\.h[wn]t)( \(\d+\))?\.(deleted|part|old)$""", RegexOption.IGNORE_CASE)

    /** The themes in the folder (by title); null when it can't be read (none chosen, or no longer allowed). */
    @WorkerThread
    fun list(ctx: Context): List<Installed>? {
        val tree = folder(ctx) ?: return null
        val cr = ctx.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = ArrayList<Installed>()
        val leftovers = ArrayList<Pair<MatchResult, Uri>>()
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        // (Read before the folder: a write that starts meanwhile finds its files kept, and a record written meanwhile
        // isn't taken for a stale one.)
        val busy = writing || saving.get() > 0
        val records = prefs(ctx).all
        val c = runCatching { cr.query(children, columns, null, null, null) }.getOrNull() ?: return null
        c.use {
            while (it.moveToNext()) {
                val id = it.getString(0) ?: continue
                val name = it.getString(1) ?: continue
                if (it.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                LEFTOVER.matchEntire(name)?.let { m ->
                    leftovers += m to uri
                    continue
                }
                if (!isThemeFile(name)) continue
                val size = it.getLong(2)
                val modified = it.getLong(3)
                // (A record of another file that had this name: not this one's.)
                val record = record(ctx, name)?.takeIf { r -> r.size < 0 || r.size == size }
                out += Installed(uri, name, size, modified, description(ctx, uri, id, "$size:$modified"), record)
            }
        }
        if (busy || writing || saving.get() > 0) return sorted(ctx, out)
        val names = out.mapTo(HashSet()) { it.file.lowercase() }
        val now = SystemClock.elapsedRealtime()
        for ((m, uri) in leftovers) {
            val name = m.value
            when (m.groupValues[3].lowercase()) {
                "deleted" -> {
                    val at = synchronized(setAside) { setAside[name] }
                    if (at != null && now - at < UNDO_MS) continue
                }
                // A theme set aside by a write that was stopped before the new one was in place: put back.
                "old" -> if (m.groupValues[1].lowercase() !in names) {
                    val back = runCatching { DocumentsContract.renameDocument(cr, uri, m.groupValues[1]) }.getOrNull()
                    if (back != null) {
                        names += m.groupValues[1].lowercase()
                        tick.intValue++
                        continue
                    }
                }
            }
            bestEffort { DocumentsContract.deleteDocument(cr, uri) }
        }
        // Records of this folder's themes no longer there (removed in the theme app or a file manager), or of another
        // file that had a theme's name; those from before records were kept by folder ("rec:<file>").
        val prefix = recordPrefix(ctx)
        val ours = out.filter { it.record != null }.mapTo(HashSet()) { prefix + it.file }
        val stale = records.filter { (k, _) -> k.startsWith("rec:") && k !in ours && (k.startsWith(prefix) || '/' !in k) }
        if (stale.isNotEmpty()) {
            val p = prefs(ctx)
            // (One written again since the folder was read stays.)
            p.edit { stale.forEach { (k, v) -> if (p.getString(k, null) == v) remove(k) } }
        }
        return sorted(ctx, out)
    }

    private fun sorted(ctx: Context, themes: List<Installed>): List<Installed> {
        val chinese = ctx.resources.configuration.locales[0].language == "zh"
        return themes.sortedBy { t -> t.title(chinese).lowercase() }
    }

    /**
     * Entries of the theme read from [input] up to the first [wanted] says it is the one ([read] then reads it), at most
     * [MAX_SCAN_BYTES] unpacked on the way (an entry that unpacks to a great deal can't keep the listing busy).
     */
    private fun <T> scan(input: java.io.InputStream, wanted: (String) -> Boolean, read: (java.util.zip.ZipInputStream) -> T?): T? =
        java.util.zip.ZipInputStream(input.buffered()).use { z ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory && wanted(e.name.replace('\\', '/'))) return@use read(z)
                // (Skipped by reading it here, counted: nextEntry would unpack the rest of it uncounted.)
                while (true) {
                    val n = z.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_SCAN_BYTES) return@use null
                }
                e = z.nextEntry
            }
            null
        }

    /** Theme [uri]'s description, read once for each [version] of the file. */
    private fun description(ctx: Context, uri: Uri, id: String, version: String): HwtTheme.Description? {
        synchronized(descriptions) { descriptions[id]?.takeIf { it.first == version }?.let { return it.second } }
        val d = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                // (Read as a stream up to the description: nothing else of the theme is looked at.)
                scan(input, { it == HwtTheme.DESCRIPTION }) { z -> LibraryZip.readLimited(z, 64 shl 10)?.let(HwtTheme::description) }
            }
        }.getOrNull()
        synchronized(descriptions) { descriptions[id] = version to d }
        return d
    }

    /** Longest side of a cover that is read (a phone's screen is under half of it). */
    private const val MAX_COVER_SIDE = 8192

    /** Theme [t]'s cover (its preview picture), [px] wide, or null. */
    @WorkerThread
    fun cover(ctx: Context, t: Installed, px: Int): android.graphics.Bitmap? = runCatching {
        val bytes = ctx.contentResolver.openInputStream(t.uri)?.use { input ->
            scan(input, { it == "preview/cover.jpg" || it == "preview/cover.png" }) { z -> LibraryZip.readLimited(z, 16 shl 20) }
        } ?: return@runCatching null
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || maxOf(o.outWidth, o.outHeight) > MAX_COVER_SIDE) return@runCatching null
        // A square from its middle.
        var sample = 1
        while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= px) sample *= 2
        val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
        val side = minOf(b.width, b.height)
        val square = android.graphics.Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        square.scale(px, px)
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

        /**
         * The icon pack in APK [apk] (a copy in the cache, Convert.inspect) as a new theme named [name]; [theme]: the file
         * is another system's theme instead (HyperOS, OriginOS, ColorOS, One UI), its icons made into the new theme.
         */
        data class FromPack(val apk: String, val name: String, val theme: Boolean = false) : Op
    }

    /** Writing a theme, one at a time, outside the page (a rotation doesn't stop it). */
    object Job {
        /** What is being written. */
        var running by mutableStateOf<Op?>(null)
            private set

        /** What writing gave (the theme's file name; [leftOut]: icons it had no room for), until the page has said it. */
        class Finished(val op: Op, val result: Result<String>, val leftOut: Int = 0)

        var finished by mutableStateOf<Finished?>(null)

        private val main = Handler(Looper.getMainLooper())

        /** Icons the theme being written had no room for (set on the writing thread, one write at a time). */
        @Volatile private var leftOut = 0
        internal fun leftOut(n: Int) { leftOut = n }

        fun start(ctx: Context, op: Op) {
            val app = ctx.applicationContext
            if (running != null) {
                // (A pack picked while another theme was written waits for it; other writes aren't offered meanwhile.)
                if (op is Op.FromPack) main.postDelayed({ start(app, op) }, 500)
                return
            }
            running = op
            Thread({
                leftOut = 0
                val r = runCatching { run(app, op) }.onFailure { android.util.Log.w("HomeTint", "theme not written", it) }
                val left = if (r.isSuccess) leftOut else 0
                main.post {
                    running = null
                    finished = Finished(op, r, left)
                    tick.intValue++
                }
            }, "HomeTintTheme").start()
        }
    }

    @WorkerThread
    internal fun run(ctx: Context, op: Op): String {
        val work = File(ctx.cacheDir, "themes").apply { mkdirs() }
        // (What a write that was stopped with the app left behind; one write runs at a time.)
        val now = System.currentTimeMillis()
        work.listFiles()?.forEach { if (now - it.lastModified() > 3_600_000L) it.delete() }
        // (And the temporary files theme writing keeps in the cache itself: "hwt-icons…zip", "hwt…part".)
        ctx.cacheDir.listFiles { f -> f.isFile && f.name.startsWith("hwt") && (f.name.endsWith(".zip") || f.name.endsWith(".part")) }
            ?.forEach { if (now - it.lastModified() > 3_600_000L) it.delete() }
        val temp = File(work, "out-" + System.nanoTime() + ".hwt")
        val base = File(work, "base-" + System.nanoTime() + ".hwt")
        try {
            val tree = folder(ctx) ?: throw FolderException()
            // (Read first: what an earlier write left unfinished is cleared then, and not while this one writes.)
            val themes = list(ctx) ?: throw FolderException()
            fun library(id: String) = Store.config.libraries.firstOrNull { it.id == id } ?: throw LibraryGoneException()
            writing = true
            when (op) {
                is Op.Install -> {
                    val lib = library(op.library)
                    // The theme HomeTint installed from it before (still there): that one, as it is now.
                    val own = themes.firstOrNull { it.record?.library == lib.id && it.record.own }
                    if (own != null) return write(ctx, tree, own, lib, temp, base, themes)
                    temp.outputStream().use { HwtExport.write(ctx, lib, it, titles(themes, null), leftOut = Job::leftOut) }
                    val name = unique(HwtExport.fileName(ctx, lib), themes.mapTo(HashSet()) { it.file.lowercase() })
                    val placed = place(ctx, tree, name, null, temp)
                    val generated = Store.themeOriginal(lib.id) == null
                    setRecord(ctx, placed, Record(lib.id, stamp(ctx, lib, generated), generated, own = true, size = temp.length()))
                    return placed
                }
                is Op.Update -> {
                    val t = themes.firstOrNull { it.file == op.file } ?: throw IOException("theme removed")
                    val lib = library(t.record?.library ?: throw LibraryGoneException())
                    return write(ctx, tree, t, lib, temp, base, themes)
                }
                is Op.Replace -> {
                    val t = themes.firstOrNull { it.file == op.file } ?: throw IOException("theme removed")
                    val lib = library(op.library)
                    copy(ctx, t.uri, base)
                    temp.outputStream().use { HwtExport.rewrite(ctx, base, lib, it, Job::leftOut, written = t.record != null) }
                    val placed = place(ctx, tree, renamed(t.file, themes), t.uri, temp, t.file)
                    if (placed != t.file) setRecord(ctx, t.file, null)
                    // (Its own library's icons put back in: still that library's theme.)
                    val own = t.record?.own == true && t.record.library == lib.id
                    setRecord(ctx, placed, Record(lib.id, stamp(ctx, lib, generated = false), generated = false, own = own, size = temp.length()))
                    return placed
                }
                is Op.FromPack -> {
                    temp.outputStream().use {
                        if (op.theme) Convert.foreignTheme(ctx, File(op.apk), op.name, it, {}, titles(themes, null), leftOut = Job::leftOut)
                        else Convert.packTheme(ctx, File(op.apk), it, taken = titles(themes, null), leftOut = Job::leftOut)
                    }
                    val date = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date())
                    val name = unique(HwtTheme.fileName(op.name, date, extension(ctx)), themes.mapTo(HashSet()) { it.file.lowercase() })
                    return place(ctx, tree, name, null, temp)
                }
            }
        } finally {
            writing = false
            temp.delete()
            base.delete()
            if (op is Op.FromPack) File(op.apk).delete()
        }
    }

    /**
     * Theme [t] (HomeTint's, from [lib]) written again from [lib] as it is now: a theme of HomeTint's own making all
     * anew (its pictures in the colours of now); the library's theme, when it was imported from one, from that theme
     * again (icons the library no longer has are that theme's own again); else only its icons.
     */
    private fun write(ctx: Context, tree: Uri, t: Installed, lib: LibraryRef, temp: File, base: File, themes: List<Installed>): String {
        val original = Store.themeOriginal(lib.id)
        val own = t.record?.own == true
        val generated = t.record?.generated == true && original == null
        // (HwtExport.write writes over the theme the library came from, when there is one.)
        if (generated || (own && original != null)) temp.outputStream().use { HwtExport.write(ctx, lib, it, titles(themes, t.file), leftOut = Job::leftOut) }
        else {
            copy(ctx, t.uri, base)
            temp.outputStream().use { HwtExport.rewrite(ctx, base, lib, it, Job::leftOut, written = true) }
        }
        val placed = place(ctx, tree, renamed(t.file, themes), t.uri, temp, t.file)
        if (placed != t.file) setRecord(ctx, t.file, null)
        setRecord(ctx, placed, Record(lib.id, stamp(ctx, lib, generated), generated, own, size = temp.length()))
        return placed
    }

    /**
     * The name theme [file] is written again under: another one ("_2" added before its extension, or taken off), with
     * only the characters Huawei's theme app keeps (a name from before HomeTint wrote "_" in place of "-", too). The
     * theme apps keep what they show of a theme (its previews, its description) by its file while a theme of the same
     * title, author and version is there: written over under its own name, it would show as it was (HarmonyOS 4.2's and
     * MagicOS 11's theme apps; a higher version instead makes Honor's delete the file it had, this one).
     */
    private fun renamed(file: String, themes: List<Installed>): String {
        val stem = file.substringBeforeLast('.')
        // (Only letters, digits, "_" and spaces before the first dot, or Huawei's theme app renames it to the time:
        // ThemeInfo.checkThemeFileName. A theme from elsewhere may have others.)
        val plain = stem.replace(Regex("[-_][0-9]{1,3}$"), "").replace(Regex("[^0-9A-Za-z_ ]+"), "_").trim('_', ' ').ifEmpty { "HomeTint" }
        return unique(plain + file.substring(stem.length), themes.mapTo(HashSet()) { it.file.lowercase() })
    }

    /** [name], or with "_2", "_3"… before its extension when the folder has a file of that name ([taken], in lower case). */
    private fun unique(name: String, taken: Set<String>): String {
        if (name.lowercase() !in taken) return name
        val stem = name.substringBeforeLast('.')
        val ext = name.substring(stem.length)
        return (2..999).asSequence().map { "${stem}_$it$ext" }.first { it.lowercase() !in taken }
    }

    /** The titles of [themes] but file [except] (lower case): see [takenTitles]. */
    private fun titles(themes: List<Installed>, except: String?): Set<String> = themes.filter { it.file != except }
        .flatMap { listOfNotNull(it.description?.title, it.description?.titleCn) }
        .map { it.lowercase() }.filter { it.isNotEmpty() }.toSet()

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

    private fun nameOf(ctx: Context, doc: Uri): String? = runCatching {
        ctx.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /**
     * [temp] put in the folder as [name]: a new file, or in place of theme [existing] (removed once [temp] is there);
     * written beside it first under a hidden name and then renamed (the theme app never finds half a theme). In a
     * folder that can't rename, [existing] is written over as it is named. [existingName]: [existing]'s name, which it
     * gets back when [temp] can't be put in place. (Set aside as ".<name>.old", which [list] puts back under
     * [name] after a write stopped before [name] was there.) Returns the file's name as the folder has it.
     */
    private fun place(ctx: Context, tree: Uri, name: String, existing: Uri?, temp: File, existingName: String = name): String {
        val cr = ctx.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        fun fill(doc: Uri, from: File = temp) {
            val o = cr.openOutputStream(doc, "wt") ?: throw IOException("can't write $doc")
            o.use { out -> from.inputStream().use { it.copyTo(out, 64 * 1024) } }
        }
        val part = DocumentsContract.createDocument(cr, parent, TYPE, ".$name.part") ?: throw IOException("can't create $name")
        try {
            fill(part)
        } catch (t: Throwable) {
            bestEffort { DocumentsContract.deleteDocument(cr, part) }
            throw t
        }
        if (existing == null) {
            runCatching { DocumentsContract.renameDocument(cr, part, name) }.getOrNull()?.let { return nameOf(ctx, it) ?: name }
            // (A folder that can't rename: written under its name.)
            bestEffort { DocumentsContract.deleteDocument(cr, part) }
            val doc = DocumentsContract.createDocument(cr, parent, TYPE, name) ?: throw IOException("can't create $name")
            try {
                fill(doc)
            } catch (t: Throwable) {
                bestEffort { DocumentsContract.deleteDocument(cr, doc) }
                throw t
            }
            return nameOf(ctx, doc) ?: name
        }
        val aside = runCatching { DocumentsContract.renameDocument(cr, existing, ".$name.old") }.getOrNull()
        if (aside == null) {
            // (A folder that can't rename: written over in place, the theme as it was copied first and written back
            // when that fails.)
            bestEffort { DocumentsContract.deleteDocument(cr, part) }
            val keep = File(temp.parentFile, "keep-" + System.nanoTime() + ".hwt")
            try {
                copy(ctx, existing, keep)
                try {
                    fill(existing)
                } catch (t: Throwable) {
                    bestEffort { fill(existing, keep) }
                    throw t
                }
            } finally {
                keep.delete()
            }
            return nameOf(ctx, existing) ?: name
        }
        val placed = runCatching { DocumentsContract.renameDocument(cr, part, name) }.getOrNull()
        if (placed == null) {
            bestEffort { DocumentsContract.renameDocument(cr, aside, existingName) }
            bestEffort { DocumentsContract.deleteDocument(cr, part) }
            throw IOException("can't put $name in place")
        }
        bestEffort { DocumentsContract.deleteDocument(cr, aside) }
        return nameOf(ctx, placed) ?: name
    }

    // ---- removing --------------------------------------------------------------------------------------------------

    /** A theme set aside to be removed, for [restore]: its file name and where it is now ([asideName]: its name there). */
    class Removed(val file: String, val aside: Uri, internal val asideName: String, internal val record: Record?)

    /** Removes theme [t] from the folder: set aside (hidden from the theme app) until its Undo is over. */
    @WorkerThread
    fun remove(ctx: Context, t: Installed): Removed? {
        val name = ".${t.file}.deleted"
        // (Kept before the rename: a listing meanwhile finds it set aside, not a leftover to delete.)
        synchronized(setAside) { setAside[name] = SystemClock.elapsedRealtime() }
        val aside = runCatching { DocumentsContract.renameDocument(ctx.contentResolver, t.uri, name) }.getOrNull()
        if (aside == null) {
            synchronized(setAside) { setAside.remove(name) }
            return null
        }
        // (The folder may have named it otherwise, when that name was taken.)
        val actual = nameOf(ctx, aside) ?: name
        if (actual != name) synchronized(setAside) { setAside[actual] = SystemClock.elapsedRealtime() }
        val r = t.record
        setRecord(ctx, t.file, null)
        tick.intValue++
        return Removed(t.file, aside, actual, r)
    }

    /** Brings back theme [r] (Undo); false when it couldn't be. */
    @WorkerThread
    fun restore(ctx: Context, r: Removed): Boolean {
        val back = runCatching { DocumentsContract.renameDocument(ctx.contentResolver, r.aside, r.file) }.getOrNull() ?: return false
        synchronized(setAside) {
            setAside.remove(r.asideName)
            setAside.remove(".${r.file}.deleted")
        }
        val name = nameOf(ctx, back) ?: r.file
        r.record?.let { setRecord(ctx, name, it) }
        tick.intValue++
        return true
    }

    /** Opens the theme app (where themes in the folder are applied); false when there is none. */
    fun openThemeApp(ctx: Context): Boolean {
        val i = THEME_APPS.firstNotNullOfOrNull { ctx.packageManager.getLaunchIntentForPackage(it) } ?: return false
        return runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** Whether Huawei's or Honor's theme app is installed. */
    fun hasThemeApp(ctx: Context): Boolean = THEME_APPS.any { ctx.packageManager.getLaunchIntentForPackage(it) != null }
}
