// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.edit
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Root
import moe.shiomi.hometint.format.ForeignTheme
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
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
        COLOROS("ColorOS/ThemeStore/Themes/.data"),
        HYPEROS("MIUI/theme"),
        ORIGINOS(".dwd/c/o/m/b/b/k/t/h/e/m/e/T"),
        ONEUI(null),
    }

    private fun prop(key: String): String? = runCatching {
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
    }

    enum class RootKind { APPLIED, BUILT_IN, MOD_ICONS }

    /** A theme found: [name] its file's name (or a system folder's path). */
    class Found(val key: String, val name: String, val place: Place, val size: Long = -1, val modified: Long = 0)

    /** A group of themes found: in a chosen folder ([tree]), One UI's own, or a system's folders read with root. */
    class Group(val tree: Uri?, val label: String, val themes: List<Found>, val lost: Boolean = false)

    private val EXTENSIONS = setOf("mtz", "itz", "ctd", "hwt", "hnt", "zip", "apk", "theme")

    /** What there is: the chosen folders' themes, then One UI's, then those read with root (when root is given). */
    @WorkerThread
    fun list(ctx: Context): List<Group> {
        val out = ArrayList<Group>()
        for (tree in folders(ctx)) {
            val found = runCatching { documents(ctx, tree) }.getOrNull()
            out += Group(tree, label(tree), found.orEmpty(), lost = found == null)
        }
        oneUi()?.let { out += it }
        if (Edition.MODULE && rootAsked(ctx)) rootThemes()?.let { out += it }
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
                    val ext = name.substringAfterLast('.', "").lowercase()
                    // (ColorOS keeps its downloads without an extension.)
                    if (ext !in EXTENSIONS && !(ext.isEmpty() && size > MIN_THEME_BYTES)) continue
                    out += Found("doc:$child", name, Place.Document(DocumentsContract.buildDocumentUriUsingTree(tree, child)), size, it.getLong(4))
                }
            }
            return true
        }
        if (!walk(DocumentsContract.getTreeDocumentId(tree), 0)) return null
        return out.sortedByDescending { it.modified }
    }

    private const val MAX_FOUND = 500
    private const val MIN_THEME_BYTES = 16L shl 10

    private const val OVERLAYS = "/data/overlays"

    /** One UI's theme and icon packages and Theme Park's icons, when this phone has them and they can be read. */
    private fun oneUi(): Group? {
        val found = ArrayList<Found>()
        File("$OVERLAYS/main_packages").listFiles()?.filter { it.isFile && it.name.endsWith(".apk") && it.canRead() }?.sortedByDescending { it.lastModified() }
            ?.forEach { found += Found("oneui:${it.name}", it.name.removeSuffix(".apk"), Place.Readable(it), it.length(), it.lastModified()) }
        val park = File("$OVERLAYS/themepark/icons")
        if (park.listFiles()?.any { it.name.endsWith(".png") } == true) found += Found("themepark", "Theme Park", Place.ThemePark(park))
        return found.takeIf { it.isNotEmpty() }?.let { Group(null, "One UI", it) }
    }

    // ---- with root -------------------------------------------------------------------------------------------------

    /** Whether the user asked to read the system's folders with root (asked once: a root manager prompts). */
    fun rootAsked(ctx: Context) = prefs(ctx).getBoolean("root", false)

    fun setRootAsked(ctx: Context, on: Boolean) {
        prefs(ctx).edit { putBoolean("root", on) }
        tick.intValue++
    }

    /** Each system's folders: the theme in use, those it comes with, HyperOS's own icons for its apps. */
    private val ROOT_PLACES: List<Pair<String, RootKind>> = listOf(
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

    /** The folders read with root that exist (one root call); null when root is refused. */
    private fun rootThemes(): Group? {
        val script = ROOT_PLACES.joinToString("\n") { (p, _) -> "[ -d '$p' ] && echo '$p'" } + "\ntrue"
        val r = Root.run(script, 10_000)
        val there = r.output?.lines()?.map { it.trim() }?.toSet() ?: return null
        val found = ROOT_PLACES.filter { it.first in there }.map { (p, kind) -> Found("root:$p", p, Place.System(p, kind)) }
        return Group(null, "root", found)
    }

    // ---- opening ---------------------------------------------------------------------------------------------------

    private fun cache(ctx: Context) = File(ctx.cacheDir, "system-themes").apply { mkdirs() }

    /**
     * A uri HomeTint can read [f] from (to import or convert it as a picked file is): the document itself, or a copy
     * in the cache, given through HomeTint's file provider (One UI's packages copied; a folder read with root copied
     * as a zip of its theme's files; Theme Park's icons made into a theme). Null when there is nothing to read.
     */
    @WorkerThread
    fun open(ctx: Context, f: Found): Uri? {
        val dir = cache(ctx)
        val now = System.currentTimeMillis()
        // (Copies an hour old are gone: an import or conversion has read its own copy by then.)
        dir.listFiles()?.forEach { if (now - it.lastModified() > 3_600_000L) it.deleteRecursively() }
        val copy = when (val p = f.place) {
            is Place.Document -> return p.uri
            is Place.Readable -> {
                if (p.file.length() > Libraries.MAX_TOTAL_BYTES) throw Libraries.TooLargeException(p.file.name)
                File(dir, "oneui-" + System.nanoTime() + ".apk").also { out -> p.file.inputStream().use { i -> out.outputStream().use { i.copyTo(it) } } }
            }
            is Place.ThemePark -> File(dir, "themepark-" + System.nanoTime() + ".hwt").takeIf { out ->
                ForeignThemes.themePark(p.dir, "Theme Park", Libraries.launcherActivities(ctx), out) > 0 || run { out.delete(); false }
            }
            is Place.System -> rootCopy(ctx, p)
        } ?: return null
        return androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", copy)
    }

    /**
     * [uri], an APK, copied into the cache when it is One UI's theme or icon package (read as a theme then, not as an
     * icon pack): a uri to the copy; null when it is none.
     */
    @WorkerThread
    fun oneUiApk(ctx: Context, uri: Uri): Uri? {
        val copy = File(cache(ctx), "picked-" + System.nanoTime() + ".apk")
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

    /** The theme's files of folder [p], copied with root as a tar and made into a zip ([THEME_PARTS] only). */
    private fun rootCopy(ctx: Context, p: Place.System): File? {
        val dir = cache(ctx)
        val tar = File(dir, "root-" + System.nanoTime() + ".tar")
        val path = p.path
        val uid = android.os.Process.myUid()
        if (path.contains('\'') || dir.path.contains('\'')) return null
        // Only the files a theme's icons are in (its description, icons and what goes with them; not its wallpapers,
        // sounds or fonts). A theme in use may be a level or more down (OriginOS: "<user>/style/<n>/"): the first
        // folder with icons in it then.
        val script = """
            cd '$path' || exit 1
            if [ ! -e icons ] && [ ! -e allApps.xml ] && [ ! -e dynamic ] && ! ls *.png >/dev/null 2>&1; then
              t=${'$'}(find . -maxdepth 4 \( -name icons -o -name allApps.xml \) 2>/dev/null | head -n 1)
              [ -n "${'$'}t" ] || exit 1
              cd "${'$'}(dirname "${'$'}t")" || exit 1
            fi
            set --
            for f in *; do [ -e "${'$'}f" ] || continue; case "${'$'}f" in description.xml|themeInfo.xml|allApps.xml|icons|dynamicicons|res|launcher|themeicon|resources|descriptions|dynamic|*.png) set -- "${'$'}@" "${'$'}f";; esac; done
            [ ${'$'}# -gt 0 ] || exit 1
            tar -cf '${tar.path}' "${'$'}@" || exit 1
            # (HomeTint's own file, as one it wrote: its owner and the cache folder's SELinux label.)
            chown $uid:$uid '${tar.path}'
            chcon "${'$'}(ls -Zd '${dir.path}' | cut -d' ' -f1)" '${tar.path}' 2>/dev/null
            chmod 600 '${tar.path}'
        """.trimIndent()
        val r = Root.run(script, 60_000)
        if (r.output == null || !tar.isFile) {
            tar.delete()
            return null
        }
        try {
            if (tar.length() > Libraries.MAX_TOTAL_BYTES) return null
            val zip = File(dir, "root-" + System.nanoTime() + if (p.kind == RootKind.MOD_ICONS) ".hwt" else ".zip")
            if (p.kind == RootKind.MOD_ICONS) modIcons(tar, zip) else tarToZip(tar, zip)
            return zip.takeIf { it.isFile && it.length() > 0 }
        } finally {
            tar.delete()
        }
    }

    /**
     * HyperOS's own icons for its apps (miui_mod_icons: "<package or class>.png", and "dynamic/<package>/0.png" and
     * "1.png", its background and foreground layers) as a Huawei theme.
     */
    private fun modIcons(tar: File, out: File) {
        val files = ArrayList<Pair<String, ByteArray>>()
        readTar(tar) { name, bytes ->
            val parts = name.removePrefix("./").split('/')
            when {
                parts.size == 1 && HwtTheme.iconName(parts[0].removeSuffix(".png")) != null && parts[0].endsWith(".png") -> files += parts[0] to bytes
                parts.size == 3 && parts[0] == "dynamic" && Safe.PACKAGE.matches(parts[1]) && (parts[2] == "0.png" || parts[2] == "1.png") ->
                    files += "${parts[1]}/${if (parts[2] == "0.png") "background" else "foreground"}.png" to bytes
            }
        }
        out.outputStream().use { ForeignTheme.writeHwt(it, HwtTheme.Description(title = "HyperOS"), files) }
    }

    private fun tarToZip(tar: File, out: File) {
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            readTar(tar) { name, bytes ->
                val n = name.removePrefix("./")
                if (Safe.escapes(n)) return@readTar
                z.putNextEntry(ZipEntry(n))
                z.write(bytes)
                z.closeEntry()
            }
        }
    }

    /**
     * Each regular file of tar [f] (ustar, as toybox writes it) with its bytes: at most [LibraryZip.MAX_ENTRY_BYTES] each
     * (larger ones skipped; a nested zip, as "icons", up to [MAX_NESTED]), at most [LibraryZip.MAX_ENTRIES].
     */
    internal fun readTar(f: File, got: (String, ByteArray) -> Unit) {
        f.inputStream().buffered().use { input ->
            val header = ByteArray(512)
            var count = 0
            var longName: String? = null
            while (true) {
                if (!readFully(input, header)) break
                if (header.all { it == 0.toByte() }) break
                if (++count > LibraryZip.MAX_ENTRIES) break
                val size = octal(header, 124, 12)
                val type = header[156].toInt().toChar()
                var name = longName ?: run {
                    val prefix = text(header, 345, 155)
                    val base = text(header, 0, 100)
                    if (prefix.isEmpty()) base else "$prefix/$base"
                }
                longName = null
                val padded = (size + 511) / 512 * 512
                val max = if (name.endsWith("icons") || name.endsWith("dynamicicons") || name.endsWith(".zip") || '.' !in name.substringAfterLast('/'))
                    MAX_NESTED else LibraryZip.MAX_ENTRY_BYTES.toLong()
                if (type == 'L') {
                    val b = ByteArray(size.toInt().coerceAtMost(4096))
                    readFully(input, b)
                    skip(input, padded - b.size)
                    longName = String(b, Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
                if ((type == '0' || type == '\u0000') && size <= max) {
                    val b = ByteArray(size.toInt())
                    if (!readFully(input, b)) break
                    skip(input, padded - size)
                    name = name.trimEnd('/')
                    got(name, b)
                } else {
                    skip(input, padded)
                }
            }
        }
    }

    /** Most bytes of a nested zip ("icons") held while a tar is read. */
    private const val MAX_NESTED = 64L shl 20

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
        text(b, at, len).trim().toLongOrNull(8) ?: 0L
}
