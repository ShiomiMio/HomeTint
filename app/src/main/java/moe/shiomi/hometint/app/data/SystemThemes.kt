// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.edit
import androidx.core.graphics.scale
import java.io.File
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Root
import moe.shiomi.hometint.format.ForeignTheme
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.OtherMakers
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.ZipIndex
import moe.shiomi.hometint.format.bestEffort

/**
 * Themes already on this phone, of every system HomeTint reads ([ForeignThemes], and Huawei / Honor themes), to import
 * as a library or convert, as Huawei / Honor themes are on their page:
 * - in folders the user chose (the system's own download folder first: ColorOS's "ColorOS/ThemeStore/Themes/.data",
 *   HyperOS's "MIUI/theme", OriginOS's ".dwd/…/theme/T"), read through the file picker's access;
 * - One UI's theme and icon packages ThemeCenter keeps in /data/overlays/main_packages, and Theme Park's icons
 *   (/data/overlays/themepark/icons): readable by every app (SELinux lets apps read themecenter_data_file);
 * - with root (the LSPosed edition), the theme a system has in use and the ones it comes with, in its own folders.
 * Nothing is written anywhere but HomeTint's cache.
 */
object SystemThemes {
    private const val PREFS = "system_themes"

    /** Changes when the folders change. */
    val tick = mutableIntStateOf(0)

    /** A system whose themes HomeTint reads. */
    enum class Os(val folder: String?) {
        // (Its downloads are in "Themes/.data", hidden: the folder above is the one the file picker can choose.)
        COLOROS("ColorOS/ThemeStore/Themes"),
        HYPEROS("MIUI/theme"),
        ORIGINOS(".dwd/c/o/m/b/b/k/t/h/e/m/e/T"),
        ONEUI(null),
    }

    /** The system property [key]; null when it isn't set or can't be read. */
    internal fun prop(key: String): String? = runCatching {
        @android.annotation.SuppressLint("PrivateApi") // (SystemProperties: how a system's version is told, read only.)
        val c = Class.forName("android.os.SystemProperties")
        c.getMethod("get", String::class.java).invoke(null, key) as String
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** This phone's system, when it is one of those. */
    val os: Os? by lazy {
        val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        when {
            prop("ro.build.version.oplusrom") != null || listOf("oppo", "oneplus", "realme").any { it in brand } -> Os.COLOROS
            prop("ro.mi.os.version.name") != null || prop("ro.miui.ui.version.name") != null || listOf("xiaomi", "redmi", "poco").any { it in brand } -> Os.HYPEROS
            prop("ro.vivo.os.build.display.id") != null || listOf("vivo", "iqoo").any { it in brand } -> Os.ORIGINOS
            "samsung" in brand -> Os.ONEUI
            else -> null
        }
    }

    /** Who made this phone and its system: both, where a phone runs another maker's. */
    val makers: Set<OtherMakers.Maker> by lazy {
        OtherMakers.Maker.of(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty()) + listOfNotNull(
            when (os) {
                Os.COLOROS -> OtherMakers.Maker.OPPO
                Os.HYPEROS -> OtherMakers.Maker.XIAOMI
                Os.ORIGINOS -> OtherMakers.Maker.VIVO
                Os.ONEUI -> OtherMakers.Maker.SAMSUNG
                null -> null
            },
        )
    }

    // ---- folders ---------------------------------------------------------------------------------------------------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The folders chosen, in the order they were. */
    fun folders(ctx: Context): List<Uri> {
        val held = ctx.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri }
        return prefs(ctx).getString("trees", null).orEmpty().split('\n').filter { it.isNotEmpty() }.map(Uri::parse).filter { it in held }
    }

    fun addFolder(ctx: Context, tree: Uri) {
        if (runCatching { ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isFailure) return
        val list = folders(ctx).filter { it != tree } + tree
        prefs(ctx).edit { putString("trees", list.joinToString("\n")) }
        tick.intValue++
    }

    fun removeFolder(ctx: Context, tree: Uri) {
        // (The Huawei theme folder's access is HwtThemes': kept when it is the same folder.)
        if (HwtThemes.folder(ctx) != tree) bestEffort { ctx.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs(ctx).edit { putString("trees", folders(ctx).filter { it != tree }.joinToString("\n")) }
        tick.intValue++
    }

    /** Where the file picker opens to choose a folder: this system's own download folder. */
    fun initialUri(): Uri? = os?.folder?.let { DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$it") }

    /** The folder as the user knows it ("MIUI/theme"). */
    fun label(tree: Uri): String = runCatching {
        DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { "/" }
    }.getOrDefault(tree.toString())

    // ---- what is found ---------------------------------------------------------------------------------------------

    /** Where a theme was found. */
    sealed interface Place {
        /** A file in a chosen folder. */
        class Document(val uri: Uri) : Place
        /** A file any app can read (One UI's packages). */
        class Readable(val file: File) : Place
        /** Theme Park's icons. */
        class ThemePark(val dir: File) : Place
        /** A system folder read with root ([path]); [kind] what it holds. */
        class System(val path: String, val kind: RootKind) : Place
        /** A theme file in a folder only root reads. */
        class SystemFile(val path: String) : Place
    }

    enum class RootKind { APPLIED, BUILT_IN, MOD_ICONS, DOWNLOADS }

    /**
     * A theme found: [name] its file's name (or a system folder's path); [identity] what it is and says about itself,
     * when that could be read without copying it; [folder] where a file read with root is.
     */
    class Found(val key: String, val name: String, val place: Place, val size: Long = -1, val modified: Long = 0,
                val identity: ForeignTheme.Identity? = null, val folder: String? = null)

    /** A group of themes found: in a chosen folder ([tree]), One UI's own, or a system's folders read with root. */
    class Group(val tree: Uri?, val label: String, val themes: List<Found>, val lost: Boolean = false)

    private val EXTENSIONS = setOf("mtz", "itz", "ctd", "hwt", "hnt", "zip", "apk", "theme")

    /** Extensions only themes have: such a file is listed even when what it is can't be told (a zip64, say). */
    private val THEME_EXTENSIONS = setOf("mtz", "itz", "ctd", "hwt", "hnt")

    /** What files are, by "key:size:modified" (read once while the app runs; a changed file is read again). */
    private val identities = HashMap<String, Result<ForeignTheme.Identity?>>()

    private fun identify(c: SeekableByteChannel): ForeignTheme.Identity? =
        ZipIndex.read(c)?.let { index -> ForeignTheme.identify(index.names) { n, max -> index.read(n, max) } }

    /** [read] on [uri]'s bytes as a channel that seeks (the document's own descriptor: nothing is copied). */
    private fun <T> withChannel(ctx: Context, uri: Uri, read: (SeekableByteChannel) -> T): T? =
        ctx.contentResolver.openFileDescriptor(uri, "r")?.let { pfd -> ParcelFileDescriptor.AutoCloseInputStream(pfd).use { read(it.channel) } }

    private fun identity(key: String, open: () -> ForeignTheme.Identity?): ForeignTheme.Identity? {
        synchronized(identities) { identities[key]?.let { return it.getOrNull() } }
        val r = runCatching(open)
        synchronized(identities) { identities[key] = r }
        return r.getOrNull()
    }

    /** What there is: the chosen folders' themes, then One UI's, then those read with root (when root is given). */
    @WorkerThread
    fun list(ctx: Context): List<Group> {
        sweep(ctx)
        val out = ArrayList<Group>()
        for (tree in folders(ctx)) {
            val found = runCatching { documents(ctx, tree) }.getOrNull()
            out += Group(tree, label(tree), found.orEmpty(), lost = found == null)
        }
        oneUi()?.let { out += it }
        if (Edition.MODULE && rootAsked(ctx)) rootCached()?.takeIf { it.themes.isNotEmpty() }?.let { out += it }
        return out
    }

    /** Files in [tree] (and folders in it, two levels down) that may be themes. Null when it can't be read. */
    private fun documents(ctx: Context, tree: Uri): List<Found>? {
        val cr = ctx.contentResolver
        val out = ArrayList<Found>()
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        fun walk(id: String, depth: Int): Boolean {
            val c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), columns, null, null, null) ?: return false
            c.use {
                while (it.moveToNext() && out.size < MAX_FOUND) {
                    val child = it.getString(0) ?: continue
                    val name = it.getString(1) ?: continue
                    if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 2) walk(child, depth + 1)
                        continue
                    }
                    val size = it.getLong(3)
                    val modified = it.getLong(4)
                    val ext = name.substringAfterLast('.', "").lowercase()
                    // (A file without an extension is looked at too: such a theme can be told by what is in it.)
                    if (ext !in EXTENSIONS && ext.isNotEmpty()) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child)
                    // What it is, from its zip directory and a few small entries; files that are no theme are left out.
                    val identity = identity("doc:$child:$size:$modified") { withChannel(ctx, uri, ::identify) }
                    if (identity == null && ext !in THEME_EXTENSIONS) continue
                    out += Found("doc:$child", name, Place.Document(uri), size, modified, identity)
                }
            }
            return true
        }
        if (!walk(DocumentsContract.getTreeDocumentId(tree), 0)) return null
        return out.sortedByDescending { it.modified }
    }

    private const val MAX_FOUND = 500

    private const val OVERLAYS = "/data/overlays"

    /** One UI's theme and icon packages and Theme Park's icons, when this phone has them and they can be read. */
    private fun oneUi(): Group? {
        val found = ArrayList<Found>()
        File("$OVERLAYS/main_packages").listFiles()?.filter { it.isFile && it.name.endsWith(".apk") && it.canRead() }?.sortedByDescending { it.lastModified() }
            ?.forEach { f ->
                val identity = identity("oneui:${f.name}:${f.length()}:${f.lastModified()}") {
                    java.nio.file.Files.newByteChannel(f.toPath()).use(::identify)
                } ?: return@forEach
                found += Found("oneui:${f.name}", f.name.removeSuffix(".apk"), Place.Readable(f), f.length(), f.lastModified(), identity)
            }
        val park = File("$OVERLAYS/themepark/icons")
        if (park.listFiles()?.any { it.name.endsWith(".png") } == true) found += Found("themepark", "Theme Park", Place.ThemePark(park))
        return found.takeIf { it.isNotEmpty() }?.let { Group(null, "One UI", it) }
    }

    // ---- with root -------------------------------------------------------------------------------------------------

    /** Whether the user asked to read the system's folders with root (asked once: a root manager prompts). */
    fun rootAsked(ctx: Context) = prefs(ctx).getBoolean("root", false)

    fun setRootAsked(ctx: Context, on: Boolean) {
        prefs(ctx).edit { putBoolean("root", on) }
        synchronized(this) { rootRead = null }
        tick.intValue++
    }

    /**
     * Each system's folders: the theme in use, those it comes with, HyperOS's own icons for its apps, and downloads
     * other apps can't read (HyperOS's theme app keeps them in its own folder; the others' are read with root too, so
     * no folder needs choosing).
     */
    private val ROOT_PLACES: List<Pair<String, RootKind>> = listOf(
        "/data/media/0/Android/data/com.android.thememanager/files/MIUI/theme" to RootKind.DOWNLOADS,
        "/data/media/0/MIUI/theme" to RootKind.DOWNLOADS,
        "/data/media/0/ColorOS/ThemeStore/Themes" to RootKind.DOWNLOADS,
        "/data/media/0/.dwd/c/o/m/b/b/k/t/h/e/m/e" to RootKind.DOWNLOADS,
        "/data/theme" to RootKind.APPLIED,
        "/my_product/media/theme" to RootKind.BUILT_IN,
        "/data/system/theme" to RootKind.APPLIED,
        "/system/media/theme/default" to RootKind.BUILT_IN,
        "/product/media/theme/default" to RootKind.BUILT_IN,
        "/product/media/theme/miui_mod_icons" to RootKind.MOD_ICONS,
        "/data/bbkcore/theme" to RootKind.APPLIED,
        "/oem/etc/theme" to RootKind.BUILT_IN,
        "/system/etc/theme" to RootKind.BUILT_IN,
    )

    /** The last root read and when (the page lists again each time it is back; root isn't asked again for a minute). */
    private var rootRead: Pair<Long, Group?>? = null

    private fun rootCached(): Group? {
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(this) { rootRead?.let { (at, g) -> if (now - at < 60_000L) return g } }
        val g = rootThemes()
        synchronized(this) { rootRead = now to g }
        return g
    }

    /** HomeTint's system icons' folder in HyperOS's theme folder (HyperOsIcons): the icons file from before them, their checksums. */
    private const val OWN_STATE = ".runtime/hometint"

    /**
     * Shell: "theme <folder>" goes into the folder a theme's icons are in, itself or the first below it (a theme in use
     * may be a level or more down, OriginOS: "<user>/style/<n>/"; ColorOS's built-in one has them in "uxicons", beside a
     * "default" folder with none); false when there are none. While HomeTint's system icons are in place of a HyperOS
     * theme's (the icons file is the one HyperOsIcons recorded, or was about to), $own is the theme's own, kept beside
     * them; a theme that had none has no icons to read.
     */
    private val GO_TO_THEME = $$"""
        theme() {
          cd "$1" 2>/dev/null || return 1
          own=""
          if [ ! -e icons ] && [ ! -e allApps.xml ] && [ ! -e dynamic ] && [ ! -d uxicons ] && ! ls *.png >/dev/null 2>&1; then
            t=$(find . -maxdepth 4 \( -name icons -o -name allApps.xml \) 2>/dev/null | head -n 1)
            [ -n "$t" ] || return 1
            cd "$(dirname "$t")" || return 1
          fi
          if [ -f icons ] && [ -d $$OWN_STATE ]; then
            s=$(sha256sum icons | cut -d' ' -f1)
            for r in icons.sha256 icons.sha256.new; do
              [ -n "$s" ] && [ "$s" = "$(cat "$$OWN_STATE/$r" 2>/dev/null)" ] && own=$$OWN_STATE/icons.orig
            done
            [ -z "$own" ] || [ -f "$own" ] || return 1
          fi
          return 0
        }
    """.trimIndent() + "\n"

    /**
     * The folders read with root that have icons in them (a theme each, but for downloads), and the theme files in them,
     * three levels down (one root call); null when root is refused. A folder that is another's under a second name
     * (HyperOS: /system/media is /product/media) is read once; HyperOS's widgets, theme files too, have no icons.
     */
    private fun rootThemes(): Group? {
        val script = "seen=:\n" + GO_TO_THEME + ROOT_PLACES.joinToString("\n") { (p, kind) ->
            $$"r=$(readlink -f '$$p'); case \"$seen\" in *\":$r:\"*) r=;; esac; " +
                $$"if [ -n \"$r\" ] && [ -d '$$p' ]; then seen=\"$seen$r:\"; " +
                (if (kind != RootKind.DOWNLOADS) "(theme '$p') && echo 'D $p'; " else "") +
                "find '$p' -maxdepth 3 -type f \\( -name '*.mtz' -o -name '*.itz' -o -name '*.ctd' -o -name '*.hwt' " +
                "-o -name '*.hnt' \\) ! -path '*/gadgets/*' ! -path '*/maml/*' 2>/dev/null | head -n 200 | sed 's/^/F /'; fi"
        } + "\ntrue"
        val r = Root.run(script, 20_000)
        val lines = r.output?.lines()?.map { it.trim() } ?: return null
        val dirs = lines.filter { it.startsWith("D ") }.mapTo(HashSet()) { it.substring(2) }
        val found = ArrayList<Found>()
        for ((p, kind) in ROOT_PLACES) if (p in dirs) found += Found("root:$p", p, Place.System(p, kind))
        for (l in lines) {
            if (!l.startsWith("F /") || l.contains('\'') || l.contains("/../")) continue
            val path = l.substring(2)
            found += Found("rootfile:$path", path.substringAfterLast('/'), Place.SystemFile(path), folder = path.substringBeforeLast('/'))
        }
        return Group(null, "root", found.distinctBy { it.key })
    }

    /** Longest side of a cover that is read. */
    private const val MAX_COVER_SIDE = 8192

    /** [f]'s cover (its preview picture's middle square), [px] wide, or null. */
    @WorkerThread
    fun cover(ctx: Context, f: Found, px: Int): Bitmap? = runCatching {
        val name = f.identity?.cover ?: return null
        val read = { c: SeekableByteChannel -> ZipIndex.read(c)?.read(name, 16 shl 20) }
        val bytes = when (val p = f.place) {
            is Place.Document -> withChannel(ctx, p.uri, read)
            is Place.Readable -> java.nio.file.Files.newByteChannel(p.file.toPath()).use(read)
            else -> null
        } ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || maxOf(o.outWidth, o.outHeight) > MAX_COVER_SIDE) return null
        var sample = 1
        while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= px) sample *= 2
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = minOf(b.width, b.height)
        val square = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        if (side == px) square else square.scale(px, px)
    }.getOrNull()

    // ---- opening ---------------------------------------------------------------------------------------------------

    /** How long a copy stays in the cache. */
    internal const val COPY_MAX_AGE_MS = 3_600_000L

    private fun cache(ctx: Context) = File(ctx.cacheDir, "system-themes").apply { mkdirs() }

    /**
     * The cache folder, without the copies an hour old (an import or conversion has read its own copy by then; a copy
     * is handed on as a uri, so it can't be deleted as soon as it was read).
     */
    private fun sweep(ctx: Context): File {
        val dir = cache(ctx)
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > COPY_MAX_AGE_MS) it.deleteRecursively() }
        return dir
    }

    /**
     * A uri HomeTint can read [f] from (to import or convert it as a picked file is): the document itself, or a copy
     * in the cache, given through HomeTint's file provider (One UI's packages copied; a folder read with root copied
     * as a zip of its theme's files; Theme Park's icons made into a theme). Null when there is nothing to read.
     */
    @WorkerThread
    fun open(ctx: Context, f: Found): Uri? {
        val dir = sweep(ctx)
        val copy = when (val p = f.place) {
            is Place.Document -> return p.uri
            is Place.Readable -> {
                if (p.file.length() > Libraries.MAX_TOTAL_BYTES) throw Libraries.TooLargeException(p.file.name)
                File(dir, "oneui-" + System.nanoTime() + ".apk").also { out ->
                    try {
                        p.file.inputStream().use { i -> out.outputStream().use { i.copyTo(it) } }
                    } catch (t: Throwable) {
                        out.delete()
                        throw t
                    }
                }
            }
            is Place.ThemePark -> File(dir, "themepark-" + System.nanoTime() + ".hwt").takeIf { out ->
                val n = try {
                    ForeignThemes.themePark(p.dir, "Theme Park", Libraries.launcherActivities(ctx), out)
                } catch (t: Throwable) {
                    out.delete()
                    throw t
                }
                n > 0 || run { out.delete(); false }
            }
            is Place.System -> rootCopy(ctx, p)
            is Place.SystemFile -> rootFile(ctx, p.path)
        } ?: return null
        return androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", copy)
    }

    /**
     * [uri], an APK, copied into the cache when it is One UI's theme or icon package (read as a theme then, not as an
     * icon pack): a uri to the copy; null when it is none.
     */
    @WorkerThread
    fun oneUiApk(ctx: Context, uri: Uri): Uri? {
        // Copied only when its manifest names One UI's overlay permissions (read in place, from its zip directory).
        val maybe = runCatching {
            withChannel(ctx, uri) { c -> ZipIndex.read(c)?.read("AndroidManifest.xml", 8 shl 20)?.let(::namesOverlayPermission) }
        }.getOrNull()
        if (maybe == false) return null
        val copy = File(sweep(ctx), "picked-" + System.nanoTime() + ".apk")
        var theme = false
        try {
            Convert.copy(ctx, uri, copy)
            theme = ForeignThemes.isSamsung(ctx, copy)
            return if (theme) androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", copy) else null
        } catch (_: java.io.IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        } finally {
            if (!theme) copy.delete()
        }
    }

    /** HomeTint's own file in its cache, written with root (its owner and the cache folder's SELinux label). */
    private fun owned(dir: File, file: File): String {
        val uid = android.os.Process.myUid()
        return """
            chown $uid:$uid '${file.path}'
            chcon "${'$'}(ls -Zd '${dir.path}' | cut -d' ' -f1)" '${file.path}' 2>/dev/null
            chmod 600 '${file.path}'
        """.trimIndent()
    }

    /** Theme file [path], copied with root into the cache; [Libraries.TooLargeException] when larger than a picked file may be. */
    private fun rootFile(ctx: Context, path: String): File? {
        val dir = cache(ctx)
        if (path.contains('\'') || dir.path.contains('\'')) return null
        val ext = path.substringAfterLast('.', "zip").lowercase().takeIf { it in THEME_EXTENSIONS } ?: "zip"
        val copy = File(dir, "rootfile-" + System.nanoTime() + "." + ext)
        val script = """
            s=${'$'}(stat -c %s '$path') || exit 1
            [ "${'$'}s" -le ${Libraries.MAX_TOTAL_BYTES} ] || { echo large; exit 0; }
            cp '$path' '${copy.path}' || exit 1
        """.trimIndent() + "\n" + owned(dir, copy)
        val r = Root.run(script, 60_000)
        if (r.output?.trim() == "large") throw Libraries.TooLargeException(path.substringAfterLast('/'))
        if (r.output == null || !copy.isFile) {
            copy.delete()
            return null
        }
        return copy
    }

    private const val OVERLAY_PERMISSION = "SAMSUNG_OVERLAY_"

    /** Whether binary manifest [m] has the overlay permissions' prefix among its strings (UTF-8 or UTF-16). */
    private fun namesOverlayPermission(m: ByteArray): Boolean {
        fun has(needle: ByteArray): Boolean {
            outer@ for (i in 0..m.size - needle.size) {
                for (j in needle.indices) if (m[i + j] != needle[j]) continue@outer
                return true
            }
            return false
        }
        return has(OVERLAY_PERMISSION.toByteArray(Charsets.UTF_8)) || has(OVERLAY_PERMISSION.toByteArray(Charsets.UTF_16LE))
    }

    /** The theme's files of folder [p], copied with root as a tar and made into a zip ([THEME_PARTS] only). */
    private fun rootCopy(ctx: Context, p: Place.System): File? {
        val dir = cache(ctx)
        val tar = File(dir, "root-" + System.nanoTime() + ".tar")
        val path = p.path
        if (path.contains('\'') || dir.path.contains('\'')) return null
        // Only the files a theme's icons are in (its description, icons and what goes with them; not its wallpapers,
        // sounds or fonts; of ColorOS's built-in icons, "uxicons", the layers ForeignTheme reads, at most 4000, so tar's
        // arguments stay well under the system's limit), the theme's own icons file when HomeTint's is in its place.
        val script = GO_TO_THEME + """
            theme '$path' || exit 1
            set --
            for f in *; do [ -e "${'$'}f" ] || continue; case "${'$'}f" in icons) set -- "${'$'}@" "./${'$'}{own:-icons}";; description.xml|themeInfo.xml|allApps.xml|dynamicicons|res|launcher|themeicon|resources|descriptions|dynamic|*.png) set -- "${'$'}@" "./${'$'}f";; esac; done
            if [ -d uxicons ]; then
              for f in ${'$'}(find ./uxicons -mindepth 3 -maxdepth 3 -type f \( -name '*recbg.png' -o -name '*recfg.png' -o -name '*rec_night.png' \) 2>/dev/null | head -n 4000); do set -- "${'$'}@" "${'$'}f"; done
            fi
            [ ${'$'}# -gt 0 ] || exit 1
            tar -cf '${tar.path}' "${'$'}@" || exit 1
        """.trimIndent() + "\n" + owned(dir, tar)
        val r = Root.run(script, 60_000)
        if (r.output == null || !tar.isFile) {
            tar.delete()
            return null
        }
        try {
            if (tar.length() > Libraries.MAX_TOTAL_BYTES) throw Libraries.TooLargeException(path.substringAfterLast('/'))
            val zip = File(dir, "root-" + System.nanoTime() + if (p.kind == RootKind.MOD_ICONS) ".hwt" else ".zip")
            try {
                if (p.kind == RootKind.MOD_ICONS) modIcons(tar, zip) else tarToZip(tar, zip)
            } catch (t: Throwable) {
                zip.delete()
                throw t
            }
            return zip.takeIf { it.isFile && it.length() > 0 } ?: run { zip.delete(); null }
        } finally {
            tar.delete()
        }
    }

    /**
     * HyperOS's own icons for its apps (miui_mod_icons: "<package or class>.png", and "dynamic/<package>/0.png" and
     * "1.png", its background and foreground layers) as a Huawei theme.
     */
    private fun modIcons(tar: File, out: File) {
        out.outputStream().use { o ->
            // (One picture at a time: there may be thousands, more than fit in memory together.)
            ForeignTheme.writeHwt(o, HwtTheme.Description(title = "HyperOS")) { put ->
                readTar(tar) { name, bytes ->
                    val parts = name.removePrefix("./").split('/')
                    when {
                        parts.size == 1 && HwtTheme.iconName(parts[0].removeSuffix(".png")) != null && parts[0].endsWith(".png") ->
                            put(parts[0], bytes.readBytes())
                        parts.size == 3 && parts[0] == "dynamic" && Safe.PACKAGE.matches(parts[1]) && (parts[2] == "0.png" || parts[2] == "1.png") ->
                            put("${parts[1]}/${if (parts[2] == "0.png") "background" else "foreground"}.png", bytes.readBytes())
                    }
                }
            }
        }
    }

    internal fun tarToZip(tar: File, out: File) {
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            readTar(tar) { name, bytes ->
                // (The theme's own icons, kept beside HomeTint's: where the theme has them, see GO_TO_THEME.)
                val n = name.removePrefix("./").let { if (it == "$OWN_STATE/icons.orig") HwtTheme.ICONS else it }
                if (Safe.escapes(n)) return@readTar
                z.putNextEntry(ZipEntry(n))
                bytes.copyTo(z, 64 * 1024)
                z.closeEntry()
            }
        }
    }

    /**
     * Each regular file of tar [f] (ustar, as toybox writes it) with its bytes, read as they come: at most
     * [LibraryZip.MAX_ENTRY_BYTES] each (larger ones skipped; a nested zip, as "icons", as large as the tar may be).
     * [Libraries.TooLargeException] past [LibraryZip.MAX_ENTRIES], [java.io.EOFException] when the tar ends in a file.
     */
    internal fun readTar(f: File, got: (String, InputStream) -> Unit) {
        f.inputStream().buffered().use { input ->
            val header = ByteArray(512)
            var count = 0
            var longName: String? = null
            while (true) {
                if (!readFully(input, header)) break
                if (header.all { it == 0.toByte() }) break
                if (++count > LibraryZip.MAX_ENTRIES) throw Libraries.TooLargeException("entries")
                val size = octal(header, 124, 12)
                // (A size that can't be read: what follows can't be found either.)
                if (size < 0) break
                val type = header[156].toInt().toChar()
                val name = longName ?: run {
                    val prefix = text(header, 345, 155)
                    val base = text(header, 0, 100)
                    if (prefix.isEmpty()) base else "$prefix/$base"
                }
                longName = null
                val padded = (size + 511) / 512 * 512
                val last = name.substringAfterLast('/')
                val nested = last == "icons.orig" || last.endsWith(".zip") || '.' !in last
                if (type == 'L') {
                    val b = ByteArray(size.toInt().coerceAtMost(4096))
                    readFully(input, b)
                    skip(input, padded - b.size)
                    longName = String(b, Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
                if ((type == '0' || type == '\u0000') && (nested || size <= LibraryZip.MAX_ENTRY_BYTES)) {
                    val file = Part(input, size)
                    got(name.trimEnd('/'), file)
                    skip(input, file.left + padded - size)
                } else {
                    skip(input, padded)
                }
            }
        }
    }

    /** The next [left] bytes of [input], a file of a tar. */
    private class Part(private val input: InputStream, var left: Long) : InputStream() {
        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = input.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw java.io.EOFException()
            left -= n
            return n
        }
    }

    private fun readFully(input: InputStream, b: ByteArray): Boolean {
        var at = 0
        while (at < b.size) {
            val n = input.read(b, at, b.size - at)
            if (n < 0) return false
            at += n
        }
        return true
    }

    private fun skip(input: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val s = input.skip(left)
            if (s <= 0) {
                if (input.read() < 0) return
                left--
            } else left -= s
        }
    }

    private fun text(b: ByteArray, at: Int, len: Int): String {
        var end = at
        while (end < at + len && b[end] != 0.toByte()) end++
        return String(b, at, end - at, Charsets.UTF_8)
    }

    private fun octal(b: ByteArray, at: Int, len: Int): Long =
        text(b, at, len).trim().let { if (it.isEmpty()) 0L else it.toLongOrNull(8)?.takeIf { n -> n >= 0 } ?: -1L }
}
