// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.graphics.drawable.toDrawable
import java.io.File
import java.security.MessageDigest
import moe.shiomi.hometint.R
import moe.shiomi.hometint.apk.AndroidAttrs
import moe.shiomi.hometint.apk.ApkWriter
import moe.shiomi.hometint.apk.Axml
import moe.shiomi.hometint.apk.Manifests
import moe.shiomi.hometint.apk.RawZip
import moe.shiomi.hometint.apk.ResConfig
import moe.shiomi.hometint.apk.ResTable
import moe.shiomi.hometint.apk.ResText
import moe.shiomi.hometint.apk.ResValue
import moe.shiomi.hometint.app.data.IconPackExport.ACTIVITY
import moe.shiomi.hometint.app.data.IconPackExport.DIALOG_ACTIVITY
import moe.shiomi.hometint.app.data.IconPackExport.LANGUAGES
import moe.shiomi.hometint.app.data.IconPackExport.MIN_SDK
import moe.shiomi.hometint.app.data.IconPackExport.PAGE_THEME
import moe.shiomi.hometint.app.data.IconPackExport.Record
import moe.shiomi.hometint.app.data.IconPackExport.Style
import moe.shiomi.hometint.app.data.IconPackExport.TAG
import moe.shiomi.hometint.app.data.IconPackExport.TEMPLATE
import moe.shiomi.hometint.app.data.IconPackExport.THEME
import moe.shiomi.hometint.app.data.IconPackExport.configFor
import moe.shiomi.hometint.app.data.IconPackExport.configOf
import moe.shiomi.hometint.app.data.IconPackExport.stamp
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.WholeIcon
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.bestEffort

/**
 * Making an icon pack (IconPackExport.build): the template's code and resources, every icon as the pack's own drawable,
 * the icon maps launchers read, the pack's values and names (per language), signed with the pack key.
 */
internal object IconPackBuild {
    // ---- making a pack ------------------------------------------------------------------------------------------

    private val THEME_ACTIONS = listOf(
        "org.adw.launcher.THEMES", "org.adw.ActivityStarter.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme",
        "com.dlto.atom.launcher.THEME",
    )

    private val MONET_CATEGORIES = listOf(
        "org.icontheme.CHANGES_WITH_MATERIAL_YOU_COLORS", "org.icontheme.CHANGES_WITH_DARK_MODE", "org.icontheme.FALLBACK_TO_THEMED_ICON",
    )

    /** The most items in the assets copy of the icon map (see where it is written), as ColorOS reads at once. */
    private const val ASSET_ITEMS = 4000

    /** [map]'s items for the assets copy (see where it is written): every one [here], then others up to ASSET_ITEMS. */
    internal fun <T> assetItems(map: List<T>, keywords: Int, here: (T) -> Boolean): List<T> {
        if (map.size + keywords <= ASSET_ITEMS) return map
        var room = ASSET_ITEMS - keywords - map.count(here)
        return map.filter { here(it) || room-- > 0 }
    }

    /** What Lawnchair lists themed-icon sources by (Lawnicons' filter). */
    private const val THEMED_ICON_ACTION = "app.lawnchair.icons.THEMED_ICON"

    /** About how large a payment code kept as text is drawn for a pack (px a side, quiet zone included). */
    private const val QR_PNG_SIDE = 512

    /**
     * An app's icon's name in the pack (after "ht_"): [prefix] ("a_" a Monet icon, "c_" a colour icon), the package of
     * [target] ("pkg" or "pkg/Activity") and, for an activity, a short hash of its class. Each app has its own, so names
     * stay the same from one version to the next whatever other apps come and go or share a picture (numbered in order,
     * they moved when an app was added, and an icon picked app by app in a launcher, which keeps the name, became
     * another one), and launchers' own pickers, which show and search the names, say whose icon it is. (A number is
     * added only when two packages read the same, "com.a_b" and "com_a.b".)
     */
    internal fun drawableName(prefix: String, target: String, used: MutableSet<String>): String {
        val pkg = target.substringBefore('/')
        val act = target.substringAfter('/', "")
        // (The package cut to 120 characters, so names stay within what a pack may name: PackGuard's 160.)
        val base = prefix + pkg.lowercase(java.util.Locale.ROOT).take(120).map { if (it.isLetterOrDigit() && it.code < 128) it else '_' }.joinToString("") +
            if (act.isEmpty()) "" else "_" + Integer.toHexString(act.hashCode())
        var name = base
        var n = 2
        while (!used.add(name)) name = base + "_" + n++
        return name
    }

    /**
     * Apps asking for one of the pack's icons: ADW's action, and Nova's picker (Lawnchair's "open in the icon pack"
     * sends it to the launcher entry); the page answers with the icon as a resource of the pack and as a picture.
     */
    private val PICKER_FILTERS = listOf(
        Manifests.IntentFilter(listOf("org.adw.launcher.icons.ACTION_PICK_ICON"), listOf(Intent.CATEGORY_DEFAULT)),
        Manifests.IntentFilter(listOf("com.novalauncher.THEME"), listOf(Intent.CATEGORY_DEFAULT, "com.novalauncher.category.CUSTOM_ICON_PICKER")),
    )

    /** The themed-icon map's resource name (res/xml), as launchers look it up. */
    private const val GRAYSCALE_MAP = "grayscale_icon_map"

    /**
     * What a pack's Android project (IconPackProject) takes from its build: the pack's own files as source, by their
     * paths in the project, in [files].
     */
    internal class Project(val files: MutableMap<String, ByteArray>)

    /**
     * Builds pack [r] as a signed APK in the cache; returns it and the record with what it holds. With [project], the
     * APK is left unsigned (only checked), the pack's own files go into [project] as source too, and the record comes back
     * with what the pack says where it leaves something empty (its library's version, languages). [config]: what it is
     * made from, when not IconPackExport.configFor (a library that was never added: Convert). [progress] gets how many of
     * the pack's icons were looked at, and of how many; what it throws ends the build. [forHere]: to be installed on this
     * phone, so it also has the icons of apps here that launchers wouldn't draw well (OwnIcons); a pack to pass on never
     * has them, which would say what is on this phone.
     */
    @WorkerThread
    fun build(ctx: Context, input: Record, forHere: Boolean, progress: (Int, Int) -> Unit, project: Project? = null, config: Config? = null): Pair<File, Record> {
        // A folder of its own (another pack may be installing from its folder); folders left by a stopped build go.
        val root = File(ctx.cacheDir, "iconpack")
        val now = System.currentTimeMillis()
        root.listFiles()?.forEach { if (now - it.lastModified() > 3_600_000L) it.deleteRecursively() }
        val dir = File(root, "${input.pkg}-${input.versionCode}").apply {
            deleteRecursively()
            mkdirs()
        }
        // (A build that fails leaves nothing in it.)
        return try {
            SpooledFiles(File(dir, "files")).use { build(ctx, input, forHere, progress, project, config, dir, it) }
        } catch (t: Throwable) {
            dir.deleteRecursively()
            throw t
        }
    }

    /** [files]: the pack's files, kept until the zip is started (its manifest, written first, needs their resource ids). */
    private fun build(
        ctx: Context, input: Record, forHere: Boolean, progress: (Int, Int) -> Unit, project: Project?, config: Config?, dir: File, files: SpooledFiles,
    ): Pair<File, Record> {
        // (What it is made with; [input] is what is kept as its record.)
        var r = input
        val t0 = android.os.SystemClock.elapsedRealtime()
        // (A pack of one library: that library alone, and what the record leaves empty said as the library says it.)
        val c = config ?: configFor(r) ?: error(ctx.getString(R.string.pack_library_removed))
        val lib = r.library?.let { id -> c.libraries.firstOrNull { it.id == id } }
        if (lib != null) r = r.copy(
            author = r.author.ifEmpty { lib.author },
            description = r.description.ifEmpty { lib.description },
            homepage = r.homepage ?: lib.homepage,
            // (Each language a pack has text in, from the library's translation that suits it: "zh-Hant" for Taiwan and
            // Hong Kong, "ja-JP" for Japanese; Chinese only in its own script.)
            translations = r.translations.ifEmpty {
                LANGUAGES.mapNotNull { language ->
                    val tag = Safe.pickLanguage(lib.translations.keys, java.util.Locale.forLanguageTag(language))
                        ?.takeIf { !language.startsWith("zh") || Safe.traditional(it) == Safe.traditional(language) } ?: return@mapNotNull null
                    val t = lib.translations.getValue(tag)
                    language to IconPackExport.Text(t.name.orEmpty(), t.description.orEmpty())
                }.toMap()
            },
            versionName = r.versionName ?: PackNames.version(lib.version),
        )
        val rules = Store.previewRules(c)
        // (From before the apps are read: one updated meanwhile is looked at again, PackState.since.)
        val since = System.currentTimeMillis()
        val apps = Apps.load(ctx, refresh = true)
        val installed = apps.mapTo(HashSet()) { it.pkg }
        val colors = Store.colorMap(c, installed)
        // What libraries converted from icon packs keep of them (PackExtras), and which library gives each app its colour
        // icon (as Store.colorMap picks it): for the pack's calendars, back plates and apps not on this phone.
        val extras = c.libraries.filter { it.enabled }.mapNotNull { l -> Store.packExtras(l.id)?.let { l.id to it } }.toMap()
        val colorOwners = colorOwners(c)
        // A pack of one library: its icons and what it keeps beside them, for what icon maps say beyond an icon per app
        // (its Monet icons as a colour pack's themed icons, Monet calendars, clocks, launchers' keywords, its icons to
        // pick by hand), and the library itself as it is (PackAsset).
        val own = lib?.let { Store.libraryIcons(it.id) }.orEmpty()
        val ownExtras = lib?.let { extras[it.id] }
        // A pack of the applied libraries has what each keeps beside its icons too: an app's from the library giving it
        // its icon, the rest (launchers' keywords, icons to pick) from each library in order.
        val packLibs = if (lib != null) listOf(lib.id) else c.libraries.filter { it.enabled }.map { it.id }
        val iconsByLib = if (lib != null) mapOf(lib.id to own) else packLibs.associateWith { Store.libraryIcons(it) }
        val packIcons = iconsByLib.values.flatten()
        // Which library gives each app its Monet icon (as the hook picks it), and, for the apps in the pack whose Monet
        // icon is a library's, that library: their Monet calendars and clocks are that library's.
        val libraryMasks = if (lib != null) emptyMap() else Store.libraryOwners(c, null)
        val monoOwners = libraryMasks.mapValues { it.value.first }
        val monoLibrary = HashMap<ComponentName, String>()
        // What libraries keep beside their icons, the applied ones' and those icons were picked from by hand.
        val anyExtras = HashMap<String, PackExtras?>(extras)
        fun extrasOf(id: String): PackExtras? = if (id in anyExtras) anyExtras[id] else Store.packExtras(id).also { anyExtras[id] = it }
        // Apps whose icon is a stand-in or was picked by hand from a library: their live icons are the ones of the target
        // it has there, in that library; and for the apps in the pack, that target of their Monet icon.
        val monoSources = if (lib != null) emptyMap() else liveSources(c, color = false)
        val colorSources = if (lib != null) emptyMap() else liveSources(c, color = true)
        val monoSource = HashMap<ComponentName, String>()
        fun monoExtras(cn: ComponentName): PackExtras? = if (lib != null) ownExtras else monoLibrary[cn]?.let(::extrasOf)
        val ownMono = HashMap<String, String>().apply { for (i in own) if (!i.color && i.target != null) putIfAbsent(i.target, i.file) }
        // (Of the settings it is made from, whatever changes meanwhile: it is made again for that.)
        val stamp = IconPackExport.stamp(r, c)
        val look = PackLook.of(r)
        // The template: its resources (the dialog's theme, strings, MDC's own) under the pack's package, ids unchanged
        // (its code refers to them), and the pack's own added after them.
        val template = template(ctx)
        val table = RawZip(template).use { z ->
            ResTable.load(z.bytes(z.entry(ApkWriter.RESOURCES) ?: error("template without a resource table")), r.pkg)
        }
        val nodpi = ResConfig(density = ResConfig.DENSITY_NONE)
        // Its XML files as documents too, for a project's sources.
        val docs = HashMap<String, Axml.Document>()
        // The same bytes are one file: a resource whose file another one in the same folder already has gets that path. (A
        // picture for dark mode and one for both modes too: which mode one is for is in the table, not in its path.)
        val byContent = HashMap<String, String>()
        fun put(path: String, bytes: ByteArray, hash: String = sha(bytes)): String = byContent.getOrPut(path.substringBeforeLast('/').replace("-night-nodpi", "-nodpi") + ":" + hash) {
            files[path] = bytes
            path
        }
        /** Adds [doc] at [path], or where the same XML already is; returns the path the resource names. */
        fun xmlFile(path: String, doc: Axml.Document): String = put(path, doc.toByteArray()).also { docs[it] = doc }
        // Pictures by path, as Store.smallest caches them: 'c' for colour icons (named as the store names them).
        val pictureKinds = HashMap<String, Char>()
        // The first drawable of each picture as it is, by kind and content (name and resource): a library file with the
        // same picture is that drawable (fileDrawable).
        val pictures = HashMap<String, Pair<String, Int>>()
        // (Names and paths of the pack's own resources start with "ht_", apart from the template's.)
        fun png(name: String, bytes: ByteArray, kind: Char = 'i'): Int {
            val hash = sha(bytes)
            val path = put("res/drawable-nodpi/ht_$name.png", bytes, hash)
            pictureKinds[path] = kind
            return table.file("drawable", "ht_$name", path, nodpi).also { pictures.putIfAbsent("$kind:$hash", "ht_$name" to it) }
        }
        // Theme colours by day and at night, as the system's themed icons use them, or the pack's own.
        val (day, dark) = (false to true).let { (d, n) -> r.tint?.let { PackColors.pair(it, d) to PackColors.pair(it, n) } } ?: (null to null)
        fun color(name: String, own: Int?, system: Int, config: ResConfig) = if (own != null) table.color(name, own, config) else table.colorRef(name, system, config)
        val bg = color("ht_bg", day?.first, android.R.color.system_accent1_100, ResConfig.DEFAULT)
        color("ht_bg", dark?.first, android.R.color.system_neutral1_800, ResConfig(night = true))
        val fg = color("ht_fg", day?.second, android.R.color.system_neutral2_700, ResConfig.DEFAULT)
        color("ht_fg", dark?.second, android.R.color.system_accent1_100, ResConfig(night = true))
        // Each Monet icon's glyph (its mask image), by the icon's name.
        val maskIds = HashMap<String, Int>()
        // (Icons whose glyphs are the same picture share its resource: only the pack's own drawables name it.)
        val maskByContent = HashMap<String, Int>()
        /** A Monet icon: the glyph tinted on the theme colour, the glyph again as the monochrome layer. */
        fun themed(name: String, mask: ByteArray): Int {
            val m = maskByContent.getOrPut(sha(mask)) { png("m$name", mask) }
            maskIds[name] = m
            val xml = Axml.tree {
                element("adaptive-icon") {
                    element("background") { ref(AndroidAttrs.drawable, bg) }
                    element("foreground") {
                        element("bitmap") {
                            ref(AndroidAttrs.src, m)
                            ref(AndroidAttrs.tint, fg)
                        }
                    }
                    element("monochrome") { ref(AndroidAttrs.drawable, m) }
                }
            }
            return table.file("drawable", "ht_$name", xmlFile("res/drawable/ht_$name.xml", xml))
        }

        val masks = HashMap<String, String>()
        val colorDrawables = HashMap<String, String>()
        val usedNames = HashSet<String>()
        // Calendars with a Monet icon per day: component and the prefix of its 31 drawables.
        val calendars = ArrayList<Pair<ComponentName, String>>()
        val map = ArrayList<Triple<ComponentName, String, String>>()
        // Each icon's drawable resource by its name (the icon map writes both: see appfilterTree).
        val drawableIds = HashMap<String, Int>()
        // The apps with a Monet icon, for the themed-icon map.
        val themedIcons = ArrayList<ThemedIcon>()
        val glyphIds = HashMap<Int, Int>() // by mask
        /**
         * Icon [name]'s glyph as launchers' themed-icon maps take one (Android 12's grayscale_icon_map, which Lawnchair
         * reads): the drawable is the glyph's own area, which they inset by 20 % within the icon, so the 108 dp mask is
         * drawn 2.5 times the drawable's size (an inset of -75 %), at the size it has in the icon's monochrome layer.
         */
        fun glyph(name: String): Int = glyphIds.getOrPut(maskIds.getValue(name)) {
            val xml = Axml.tree {
                element("inset") {
                    ref(AndroidAttrs.drawable, maskIds.getValue(name))
                    attr(AndroidAttrs.inset, ResValue.fraction(-75f))
                }
            }
            table.file("drawable", "ht_g$name", xmlFile("res/drawable/ht_g$name.xml", xml))
        }
        /**
         * Library file [id] as a drawable with its picture as stored, for PackAsset: one the pack already has with that
         * picture (an icon's, a glyph's), else one of its own ("ht_f<id>"), so a library's files add few drawables to the
         * pack's (a type holds at most ResTable.MAX_ENTRIES). Null when the file isn't here.
         */
        val fileDrawables = HashMap<String, String>()
        fun fileDrawable(id: String): String? {
            fileDrawables[id]?.let { return it }
            val color = Config.isColorId(id)
            if (!color && !PackExtras.isMaskId(id)) return null
            val f = File(if (color) Store.colorsDir else Store.iconsDir, "$id.png").takeIf { it.isFile } ?: return null
            val bytes = f.readBytes()
            val kind = if (color) 'c' else 'i'
            val name = pictures["$kind:${sha(bytes)}"]?.let { (n, res) -> n.also { drawableIds.putIfAbsent(it, res) } }
                ?: "ht_f$id".also { drawableIds[it] = png("f$id", bytes, kind) }
            return name.also { fileDrawables[id] = it }
        }
        /**
         * Colour icon [name] as an adaptive icon of layers [l] (a library keeps them at the adaptive layers' own size), as
         * the icon pack or theme it came from had it; null when a layer's picture isn't here.
         */
        fun adaptive(name: String, l: PackExtras.Layers, night: Boolean = false): Int? {
            val fgLayer = l.foreground?.let { (fileDrawable(it) ?: return null).let(drawableIds::getValue) }
            val bgLayer = l.background?.let { (fileDrawable(it) ?: return null).let(drawableIds::getValue) }
            if (fgLayer == null && bgLayer == null) return null
            val xml = Axml.tree {
                element("adaptive-icon") {
                    element("background") { ref(AndroidAttrs.drawable, bgLayer ?: android.R.color.transparent) }
                    element("foreground") { ref(AndroidAttrs.drawable, fgLayer ?: android.R.color.transparent) }
                }
            }
            return if (night) table.file("drawable", "ht_$name", xmlFile("res/drawable-night/ht_$name.xml", xml), ResConfig(night = true))
            else table.file("drawable", "ht_$name", xmlFile("res/drawable/ht_$name.xml", xml))
        }
        val nightNodpi = ResConfig(night = true, density = ResConfig.DENSITY_NONE)
        // Colour icons' colour files by their drawable, those drawn from layers (by day or at night), and the icon each
        // clock stands in for: what wholePicture makes pictures of.
        val colorIds = HashMap<String, String>()
        val layered = HashSet<String>()
        val clockBases = HashMap<String, String>()
        // (And the files of the clock's layers.)
        val clockFiles = HashMap<String, List<String>>()
        // (Colour resources behind clocks' dials and icons cut to the icon shape, by their colours in light and dark mode:
        // several may have the same.)
        val dials = HashMap<Pair<Int, Int>, Int>()
        fun plate(c: Int, night: Int = c): Int = dials.getOrPut(c to night) {
            val name = if (night == c) "ht_dial_%08x".format(java.util.Locale.ROOT, c) else "ht_dial_%08x_%08x".format(java.util.Locale.ROOT, c, night)
            table.color(name, c).also { if (night != c) table.color(name, night, ResConfig(night = true)) }
        }
        // Those of them whose layers have nothing behind them in places (WholeIcon): launchers would show black there and
        // cut them, so every copy of the map names their whole picture.
        val wholes = HashSet<String>()
        val beside = BesideIcons(c, ::extrasOf)
        /** Colour or mask file [id] as a picture at least [side] pixels wide (0: as it is); null when it isn't here. */
        fun decoded(id: String, side: Int): android.graphics.Bitmap? {
            val f = File(if (Config.isColorId(id)) Store.colorsDir else Store.iconsDir, "$id.png").takeIf { it.isFile } ?: return null
            val o = android.graphics.BitmapFactory.Options()
            if (side > 0) {
                o.inJustDecodeBounds = true
                android.graphics.BitmapFactory.decodeFile(f.path, o)
                o.inJustDecodeBounds = false
                o.inSampleSize = Integer.highestOneBit((minOf(o.outWidth, o.outHeight) / side).coerceAtLeast(1))
            }
            return android.graphics.BitmapFactory.decodeFile(f.path, o)
        }
        /** The pixels of the icon layer files [ids] make on one another (WholeIcon.stack), small; null when one isn't here. */
        fun stacked(ids: List<String>, adaptive: Boolean): IntArray? {
            val pictures = ids.map { decoded(it, WholeIcon.SIDE * 3 / 2) ?: return null }
            return WholeIcon.pixels(WholeIcon.stack(pictures, WholeIcon.SIDE, adaptive))
        }
        val coversAll = HashMap<String, Boolean>()
        /** Whether adaptive layers [l] let what is behind them through. */
        fun seeThrough(l: PackExtras.Layers): Boolean {
            // (Mostly a full background, often one shared by many icons: that settles it.)
            l.background?.let { b -> if (coversAll.getOrPut(b) { stacked(listOf(b), true)?.let(WholeIcon::seeThrough) == false }) return false }
            return stacked(listOfNotNull(l.background, l.foreground), true)?.let(WholeIcon::seeThrough) == true
        }
        /**
         * Colour file [id], the picture of the icon its layer files [ids] draw: made of them again where it has the black
         * Android draws behind clear layers in it (HomeTint once imported them so). As it is without [ids].
         */
        fun wholeBytes(id: String, ids: List<String>, adaptive: Boolean): ByteArray? {
            val bytes = File(Store.colorsDir, "$id.png").takeIf { it.isFile }?.readBytes() ?: return null
            if (ids.isEmpty()) return bytes
            val drawn = stacked(listOf(id), false) ?: return bytes
            val layers = stacked(ids, adaptive) ?: return bytes
            if (!WholeIcon.blackBehind(drawn, layers)) return bytes
            val side = decoded(id, 0)?.let { maxOf(it.width, it.height) } ?: return bytes
            return Store.png(WholeIcon.stack(ids.map { decoded(it, 0) ?: return bytes }, side, adaptive))
        }
        /** The files of colour file [id]'s adaptive layers, drawn first to last; none when no library has them. */
        fun layerFiles(id: String): List<String> =
            beside.layers(id)?.let { listOfNotNull(it.background, it.foreground) }.orEmpty()
        // (The phone's own icon shape, where a pack without one cuts to it, by what it looks like.)
        val plateId = lazy { Previews.plate(ctx, PLATE_ID_SIDE)?.let { p -> Store.idOf('p', Store.png(p)) } }
        /**
         * Picture [bytes] of colour file [id] as the pack shows it ([look], [cut]: see PackLook.draw), as small as it gets;
         * as it is without a look, or when it can't be drawn. Kept as every picture made smaller is (Store.smallest), so a
         * pack made again draws only what is new.
         */
        fun shown(id: String, bytes: ByteArray, cut: Boolean): ByteArray = if (look == null) bytes
        else Store.smallest(PackLook.VERSION + Store.idOf('c', "$id/${look.id}/${if (cut && look.shape == null) plateId.value else ""}".toByteArray()) + ".png") {
            val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val side = if (b == null) 0 else maxOf(b.width, b.height).coerceIn(MIN_LOOK_SIDE, MAX_LOOK_SIDE)
            if (b == null) bytes else Store.png(look.draw(b, side, cut) { Previews.plate(ctx, side) })
        }
        // (The drawables that have one: a picture of several clocks gets it once.)
        val nights = HashSet<String>()
        /** Colour file [id] as drawable [name]'s picture for dark mode, when it is here ([raw]: a clock's layer, never changed). */
        fun nightPicture(name: String, id: String, cut: Boolean = false, raw: Boolean = false) {
            if (name in nights) return
            val b = wholeBytes(id, layerFiles(id), true)?.let { if (raw) it else shown(id, it, cut) } ?: return
            nights += name
            val path = put("res/drawable-night-nodpi/ht_$name.png", b)
            pictureKinds[path] = 'c'
            table.file("drawable", "ht_$name", path, nightNodpi)
        }
        /**
         * Colour icon [name] of colour file [id] ([bytes]): adaptive where a library keeps its layers, else its picture;
         * with its picture for dark mode (PackExtras.darks) as the same drawable's "-night" resource, which launchers
         * take in dark mode.
         */
        fun colorIcon(name: String, id: String, bytes: ByteArray, cut: Boolean = false): Int {
            colorIds["ht_$name"] = id
            // (With a look of the pack's own every icon is a picture.)
            if (look != null) return png(name, shown(id, wholeBytes(id, layerFiles(id), true) ?: bytes, cut), 'c')
                .also { beside.dark(id)?.let { nightPicture(name, it, cut) } }
            val layers = beside.layers(id)
            val dark = beside.dark(id)
            val darkLayers = dark?.let(beside::layers)
            val open = layers?.let(::seeThrough) == true || darkLayers?.let(::seeThrough) == true
            // (No room for a whole picture beside the layers: the picture alone.)
            val room = name.length + WHOLE.length <= MAX_NAME && table.count("drawable") <= OUTSIDE_DRAWABLES
            if (open && room) wholes += "ht_$name"
            val drawn = !open || room
            val res = layers?.takeIf { drawn }?.let { adaptive(name, it) }?.also { layered += "ht_$name" }
                ?: png(name, if (open) wholeBytes(id, layerFiles(id), true) ?: bytes else bytes, 'c')
            if (dark == null) return res
            if (darkLayers?.takeIf { drawn }?.let { adaptive(name, it, night = true) } == null) nightPicture(name, dark)
            else layered += "ht_$name"
            return res
        }
        /**
         * Drawable [d] as a picture, which launchers show as it is, while they cut everything else: for vivo with
         * PackShape.OPEN, and for icons whose layers are see-through ([wholes]) everywhere:
         * the whole picture of a colour icon drawn from layers, or of the icon a clock stands in for, with its picture for
         * dark mode; named after [d] (WHOLE), so the module still finds that one. [d] itself when it is a picture already.
         */
        fun wholePicture(d: String): String {
            val base = clockBases[d]
            if (base == null && d !in layered) return d
            // (A type holds at most 65535 resources: past what the pack's own icons may take, the drawn icon stays.)
            if (table.count("drawable") > OUTSIDE_DRAWABLES + ASSET_ITEMS) return d
            val name = WHOLE + d.removePrefix("ht_")
            if ("ht_$name" in drawableIds) return "ht_$name"
            val id = colorIds[base ?: d] ?: return d
            if (name.length > MAX_NAME) return d
            val clock = clockFiles[d]
            val bytes = wholeBytes(id, clock ?: layerFiles(id), clock == null)?.let { shown(id, it, false) } ?: return d
            drawableIds["ht_$name"] = png(name, bytes, 'c')
            beside.dark(id)?.let { nightPicture(name, it) }
            return "ht_$name"
        }
        val fills = File(dir, "fills")
        val fillIds = HashMap<String, Int>()
        /**
         * Colour file [id] as drawable [name] (by day or at [night]) filling the icon shape: its picture (filled) as the
         * visible part of an adaptive icon, on the colour along its edge. False when it can't be read.
         */
        fun cutPicture(name: String, id: String, night: Boolean): Boolean {
            val bytes = wholeBytes(id, layerFiles(id), true) ?: return false
            val f = filled(fills, bytes) ?: return false
            val back = plate(f.behind)
            val p = f.picture ?: bytes
            val art = sha(p).let { h -> fillIds.getOrPut(h) { png("e${h.take(16)}", p, 'c') } }
            val xml = Axml.tree {
                element("adaptive-icon") {
                    element("background") { ref(AndroidAttrs.drawable, back) }
                    element("foreground") {
                        element("inset") {
                            ref(AndroidAttrs.drawable, art)
                            attr(AndroidAttrs.inset, ResValue.fraction(SIXTH_PERCENT))
                        }
                    }
                }
            }
            if (night) table.file("drawable", "ht_$name", xmlFile("res/drawable-night/ht_$name.xml", xml), ResConfig(night = true))
            else drawableIds["ht_$name"] = table.file("drawable", "ht_$name", xmlFile("res/drawable/ht_$name.xml", xml))
            return true
        }
        /**
         * Colour icon [name] of colour file [id] with ColorShape.SYSTEM: launchers show a pack's pictures as they are and
         * cut only adaptive icons, so it is one, filling the shape as in HomeTint (wholePicture makes its picture as it is
         * for launchers told not to cut). Null when its layers do that already (colorIcon), or there is no room or picture
         * for it.
         */
        fun cutIcon(name: String, id: String, dark: String? = beside.dark(id)): Int? {
            if (table.count("drawable") > CUT_DRAWABLES) return null
            fun solid(file: String): PackExtras.Layers? = beside.layers(file)?.takeIf { !seeThrough(it) }
            val layers = solid(id)
            val darkLayers = dark?.let(::solid)
            if (layers != null && (dark == null || darkLayers != null)) return null
            val own = "ht_$name"
            val res = layers?.let { adaptive(name, it) } ?: (if (cutPicture(name, id, false)) drawableIds[own] else null) ?: return null
            colorIds[own] = id
            layered += own
            if (dark != null && darkLayers?.let { adaptive(name, it, night = true) } == null) cutPicture(name, dark, true)
            return res
        }
        /** Colour icon [name] of colour file [id] ([bytes]), as made or [cut] to the icon shape. */
        fun shapedIcon(name: String, id: String, bytes: ByteArray, cut: Boolean): Int =
            (if (cut && look == null) cutIcon(name, id) else null) ?: colorIcon(name, id, bytes, cut)
        /** Whether colour icons of library [id] are cut to the icon shape. */
        fun cuts(id: String): Boolean = c.libraries.firstOrNull { it.id == id }?.shape == ColorShape.SYSTEM
        /**
         * The Monet glyph size for target [t] ("package/class" or a package; null for no app): the global size times the
         * app's own, as Resolver.resolve sizes an app's Monet icon.
         */
        fun scaleOf(t: String?): Float = Previews.glyphScale(c, t)
        // Library masks at a glyph size, by file and size (Monet icons drawn from library files: calendars' days, clocks'
        // layers, the themed-icon map's glyphs): the last ones used, since a library may have thousands.
        val sizedMasks = object : LinkedHashMap<Pair<String, Float>, ByteArray?>(16, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Float>, ByteArray?>): Boolean = size > SIZED_MASKS
        }
        /** Mask file [id] at glyph size [scale] about the middle; null when the file isn't here. */
        fun sizedMask(id: String, scale: Float): ByteArray? = sizedMasks.getOrPut(id to scale) {
            File(Store.iconsDir, "$id.png").takeIf { it.isFile }?.readBytes()?.let { if (scale == 1f) it else scaledMask(ctx, it, scale) }
        }
        /** An icon of its own named [name] for library file [file]: a colour icon (see shapedIcon), a mask as a Monet icon. */
        fun iconDrawable(name: String, file: String, cut: Boolean): String? {
            val color = Config.isColorId(file)
            drawableIds["ht_$name"] = if (color) {
                val bytes = File(Store.colorsDir, "$file.png").takeIf { it.isFile }?.readBytes() ?: return null
                shapedIcon(name, file, bytes, cut)
            } else themed(name, sizedMask(file, scaleOf(null)) ?: return null)
            return "ht_$name".let { if (it in wholes) wholePicture(it) else it }
        }
        // Library files by a drawable of the pack with their picture (named for its app), for the pickers' list.
        val fileNames = HashMap<String, String>()
        // Calendars' Monet icons for each day from the library (PackExtras.monoCalendars), by the Monet icon's name.
        val monoCalendars = HashMap<String, String?>()
        /** Monet icons for days 1 to 31 ([days]: their masks) beside Monet icon [glyph]: the prefix of their drawables. */
        fun monoCalendar(glyph: String, days: List<String>, scale: Float): String? {
            if (glyph in monoCalendars) return monoCalendars[glyph]
            val prefix = "calm_${glyph}_"
            // (The longest name: day 31's mask, "m<prefix>31".)
            val masks = if (prefix.length + 3 > MAX_NAME) null else days.map { id ->
                sizedMask(id, scale) ?: return null.also { monoCalendars[glyph] = null }
            }
            masks?.forEachIndexed { i, b -> themed(prefix + (i + 1), b) }
            return masks?.let { "ht_$prefix" }.also { monoCalendars[glyph] = it }
        }
        // The first four different icons: the pack's own icon is made of them.
        val samples = ArrayList<ByteArray>()
        val sampled = HashSet<String>()
        fun colorOf(e: AppEntry): String? = colors[e.activityTarget] ?: colors[e.pkg]
        fun colorFor(e: AppEntry): String? {
            val v = colorOf(e) ?: return null
            if (v == "-") return null
            val id = v.substringBefore(':')
            val f = File(Store.colorsDir, "$id.png").takeIf { it.isFile } ?: return null
            // (Each app its own drawable, even where apps share a picture: see drawableName.)
            return colorDrawables.getOrPut(Apps.targetOf(e)) {
                val name = drawableName("c_", Apps.targetOf(e), usedNames)
                val bytes = f.readBytes()
                drawableIds["ht_$name"] = shapedIcon(name, id, bytes, cutValue(v))
                if (r.style == Style.COLOR && samples.size < 4 && sampled.add(id)) samples += shown(id, wholeBytes(id, layerFiles(id), true) ?: bytes, cutValue(v))
                fileNames.putIfAbsent(id, "ht_$name")
                "ht_$name"
            }
        }
        // Calendars whose colour icon comes from a library converted from an icon pack that had day icons for them
        // (PackExtras.calendars): colour-icon target -> the prefix of their 31 drawables (launchers add the day).
        val colorCalendars = HashMap<String, String>()
        fun colorCalendar(t: String, drawable: String, cut: Boolean): String? {
            colorCalendars[t]?.let { return it }
            val days = colorOwners[t]?.let { extras[it] }?.calendars?.get(t)
                ?: (colorSources[t] ?: colorSources[t.substringBefore('/')])?.let { s -> extrasOf(s.lib)?.calendars?.get(s.target) } ?: return null
            val prefix = "cal_" + drawable.removePrefix("ht_") + "_"
            if (prefix.length + 2 > MAX_NAME) return null
            val files = days.map { id -> File(Store.colorsDir, "$id.png").takeIf { it.isFile } ?: return null }
            // (Its days in dark mode as "-night" pictures of the same drawables, all of them or none.)
            val dark = beside.darkDays(days)?.takeIf { d -> d.all { File(Store.colorsDir, "$it.png").isFile } }
            files.forEachIndexed { i, f ->
                // (Each day cut to the icon shape as the icon is.)
                if (cut && look == null && cutIcon(prefix + (i + 1), days[i], dark?.get(i)) != null) return@forEachIndexed
                png(prefix + (i + 1), shown(days[i], f.readBytes(), cut), 'c')
                dark?.let { nightPicture(prefix + (i + 1), it[i], cut) }
            }
            return "ht_$prefix".also { colorCalendars[t] = it }
        }
        // Each app's glyph, resolved and rendered on every core (the slow part: a drawable drawn and a PNG written per
        // app), in order; the resource table is filled in from them on this thread.
        // (A calendar's isn't today's, which would stay: its days are icons of their own, below.)
        val rendered: List<java.util.concurrent.Future<Pair<ByteArray, Resolver.Source>?>> = if (r.style != Style.MONET) emptyList() else {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
            try {
                apps.map { e ->
                    pool.submit<Pair<ByteArray, Resolver.Source>?> { fixedGlyph(ctx, e, rules) }
                }
            } finally {
                pool.shutdown()
            }
        }
        // (Apps not on this phone, below; counted with the ones here for [progress].)
        fun inRange(t: String) = t.substringBefore('/').let { it in installed || r.range.has(it) }
        val outside = outsideIcons(c, installed, r.style, extras).filter { inRange(it.target) }
        val total = apps.size + outside.size
        // The pictures of icons cut to the icon shape are drawn on every core too, where cutPicture finds them.
        val withLayers = extras.values.flatMapTo(HashSet()) { it.layers.keys }
        val cutFiles = LinkedHashSet<String>()
        // (Each with its picture for dark mode.)
        if (r.style == Style.COLOR && look == null) for (v in colors.values) if (cutValue(v)) cutFiles += v.split(':').let { listOfNotNull(it[0], it.getOrNull(2)) }
        if (look == null) for (o in outside) if (o.cut) cutFiles += o.file
        cutFiles -= withLayers
        val ahead = cutFiles.take(CUT_DRAWABLES / 2).map { id -> { filled(fills, File(Store.colorsDir, "$id.png").readBytes()); Unit } }.toMutableList()
        // (And every icon a pack with a look of its own changes, each with its picture for dark mode.)
        if (look != null) (colors.values.filter { it != "-" }.flatMap { v -> v.split(':').let { listOfNotNull(it[0], it.getOrNull(2)) }.map { it to cutValue(v) } } +
            outside.filter { it.color }.map { it.file to it.cut }).distinct().forEach { (id, cut) ->
            val layers = layerFiles(id)
            ahead += { wholeBytes(id, layers, true)?.let { shown(id, it, cut) } }
        }
        // (Where most of the work is here, it is what is counted; what comes after is quick then.)
        val counted = ahead.size < total / 2
        fun step(n: Int) = if (counted) progress(n, total) else progress(0, 0)
        if (ahead.isNotEmpty()) {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
            try {
                ahead.map { work -> pool.submit { work() } }.forEachIndexed { n, job ->
                    if (n % 10 == 0) if (counted) progress(0, total) else progress(((n + 1L) * total / ahead.size).toInt(), total)
                    bestEffort { job.get() }
                }
            } finally {
                pool.shutdownNow()
            }
        }
        val glyphDays = HashMap<String, Int>()
        /** The glyphs of Monet icons [prefix]1 to [prefix]31 as an array, for ThemedIcon.days. */
        fun daysOf(prefix: String): Int = glyphDays.getOrPut(prefix) {
            table.array("ht_${prefix}days", (1..PackExtras.DAYS).map { ResValue.reference(glyph(prefix + it)) })
        }
        // What the pack holds for each app here (PackState), but not for packs: a new version of one has another icon.
        val held = LinkedHashMap<String, String>()
        val packs = IconPackExport.madeHere(ctx) + r.pkg
        for ((n, e) in apps.withIndex()) {
            if (n % 10 == 0) step(n)
            var glyphOf: String? = null
            var mark: String? = null
            val drawable = when (r.style) {
                Style.MONET -> {
                    val got = runCatching { rendered[n].get() }.getOrNull()
                    if (got?.second == Resolver.Source.LIBRARY) (monoOwners[e.activityTarget] ?: monoOwners[e.pkg])?.let { monoLibrary[e.component] = it }
                    if (got?.second == Resolver.Source.LIBRARY || got?.second == Resolver.Source.RULE_FILE)
                        (monoSources[e.activityTarget] ?: monoSources[e.pkg])?.let { s ->
                            monoLibrary[e.component] = s.lib
                            monoSource[e.component] = s.target
                        }
                    val mask = got?.first
                    mark = got?.let { (b, source) -> glyphMark(b, source) }
                    mask?.let { b ->
                        val target = Apps.targetOf(e)
                        val name = masks[target] ?: drawableName("a_", target, usedNames).also { name ->
                            drawableIds["ht_$name"] = themed(name, b)
                            if (samples.size < 4 && sampled.add(sha(b))) samples += b
                            masks[target] = name
                        }
                        glyphOf = name
                        "ht_$name"
                    } ?: colorFor(e)
                }
                Style.COLOR -> colorFor(e)
            }
            if (drawable != null) map += Triple(e.component, drawable, e.label)
            // (A colour icon in a Monet pack stands in for a glyph, which an update of the app may bring.)
            if (!e.pkg.startsWith(IconPackExport.PACKAGE_PREFIX) && e.pkg !in packs) held[e.activityTarget] =
                if (drawable == null) "" else mark ?: colorMark(colorOf(e).orEmpty(), own = r.style == Style.MONET)
            val themedIcon = glyphOf?.let { g ->
                val t = ThemedIcon(e.pkg, e.component.className, glyph(g), e.label)
                themedIcons += t
                // (The library's mask for the app, by this drawable for the pickers' list.)
                (if (lib != null) ownMono[e.activityTarget] ?: ownMono[e.pkg]
                else if (e.component in monoLibrary) Apps.ruleFor(c, e).second?.takeIf { it.kind == moe.shiomi.hometint.core.Rules.Kind.FILE }?.arg
                    ?: (libraryMasks[e.activityTarget] ?: libraryMasks[e.pkg])?.second else null)
                    ?.let { fileNames.putIfAbsent(it, "ht_$g") }
                t
            }
            // A colour icon from a library converted from an icon pack with day icons for this calendar: those too.
            if (drawable != null && glyphOf == null) {
                val t = if (colors[e.activityTarget] != null) e.activityTarget else e.pkg
                colorCalendar(t, drawable, cutValue(colorOf(e).orEmpty()))?.let { calendars += e.component to it }
            }
            // A calendar with an icon per day whose Monet icon is its own: one per day too (launchers take
            // <calendar prefix> and add the day), so the pack shows the date as the app's own icon does.
            if (glyphOf != null && Resolver.dayIconsArray(ctx.packageManager, e.info) != 0) {
                val res = runCatching { Resolver.resolveFixed(ctx, e.component, e.info, rules, Store.localFiles) }.getOrNull()
                if (res?.source == Resolver.Source.NATIVE) {
                    val prefix = "cal_" + glyphOf + "_"
                    var all = true
                    for (day in 1..31) {
                        val mono = Resolver.dayMono(ctx.packageManager, e.info, day) ?: run { all = false; null } ?: break
                        val g = if (res.scale == 1f) mono else android.graphics.drawable.InsetDrawable(mono, (1f - res.scale) / 2f)
                        val bytes = runCatching { Glyphs.render(g) }.getOrNull() ?: run { all = false; null } ?: break
                        themed(prefix + day, bytes)
                    }
                    if (all) {
                        calendars += e.component to "ht_$prefix"
                        themedIcon?.days = daysOf(prefix)
                    }
                }
            }
            // A Monet icon from a library with Monet icons for each day of this calendar: those too.
            val g = glyphOf
            val gx = monoExtras(e.component)
            if (g != null && gx != null && calendars.none { it.first == e.component }) {
                (gx.monoCalendars[e.activityTarget] ?: gx.monoCalendars[e.pkg] ?: monoSource[e.component]?.let { gx.monoCalendars[it] })?.let { monoCalendar(g, it, scaleOf(e.activityTarget)) }
                    ?.let {
                        calendars += e.component to it
                        themedIcon?.days = daysOf(it.removePrefix("ht_"))
                    }
            }
        }
        val mappedHere = map.size
        // Apps not on this phone: the libraries' icons for them, under every entry point known for them (named in the
        // library, or kept from the icon pack a library was converted from), so the pack covers them on other phones too.
        // (An icon for a package alone, with no entry point known, can't be named in an icon map.)
        val mapped = map.mapTo(HashSet()) { it.first }
        // (An app here keeps what it was given above: only its entry points this phone hasn't take a library's icon.)
        val here = apps.mapTo(HashSet()) { it.component }
        // (A pack holds at most 65535 resources of a type and files: icons for apps not here stop short of that.)
        var outsideLeftOut = 0
        // (The entry points given a package's own icon, not one of its entry points': see the order below.)
        val packageWide = HashSet<ComponentName>()
        // (What a colour pack holds for apps not here, by entry point: PackState.others.)
        val outsideValues = HashMap<String, String>()
        for ((n, o) in outside.withIndex()) {
            if (n % 50 == 0) step(apps.size + n)
            if (table.count("drawable") > OUTSIDE_DRAWABLES || files.size > MAX_FILES) {
                outsideLeftOut++
                continue
            }
            val pkg = o.target.substringBefore('/')
            val components = (if ('/' in o.target) listOf(o.target.substringAfter('/')) else o.entryPoints)
                .map { ComponentName(pkg, fullClass(pkg, it)) }.distinct().filter { it !in mapped && it !in here }
            // (A package's Monet icon with no entry point known still goes in the themed-icon map, which names packages.)
            val packageOnly = components.isEmpty() && !o.color && '/' !in o.target && o.entryPoints.isEmpty()
            if (components.isEmpty() && !packageOnly) continue
            val bytes = File(if (o.color) Store.colorsDir else Store.iconsDir, "${o.file}.png").takeIf { it.isFile }?.readBytes() ?: continue
            val scale = scaleOf(o.target)
            val mask = if (o.color || scale == 1f) bytes else scaledMask(ctx, bytes, scale) ?: continue
            val name = drawableName(if (o.color) "c_" else "a_", o.target, usedNames)
            // (As it is drawn: past CUT_DRAWABLES it isn't cut to the icon shape, as it would be for an app here.)
            val value = if (r.style != Style.COLOR || pkg in installed) null
            else colorValue(o.file, o.cut && table.count("drawable") <= CUT_DRAWABLES, beside.dark(o.file))
            drawableIds["ht_$name"] = if (o.color) shapedIcon(name, o.file, bytes, o.cut) else themed(name, mask)
            fileNames.putIfAbsent(o.file, "ht_$name")
            val themedBefore = themedIcons.size
            for (cn in components) {
                mapped += cn
                if ('/' !in o.target) packageWide += cn
                if (value != null) outsideValues["$pkg/${cn.className}"] = value
                map += Triple(cn, "ht_$name", o.name)
                if (!o.color) {
                    themedIcons += ThemedIcon(pkg, cn.className, glyph(name), o.name)
                    monoOwners[o.target]?.let { monoLibrary[cn] = it }
                }
            }
            if (packageOnly) themedIcons += ThemedIcon(pkg, "", glyph(name), o.name)
            if (o.color) colorCalendar(o.target, "ht_$name", o.cut)?.let { prefix -> components.forEach { calendars += it to prefix } }
            else (if (lib != null) ownExtras else monoOwners[o.target]?.let { extras[it] })?.monoCalendars?.get(o.target)
                ?.let { monoCalendar(name, it, scale) }?.let { prefix ->
                    components.forEach { calendars += it to prefix }
                    for (i in themedBefore until themedIcons.size) themedIcons[i].days = daysOf(prefix.removePrefix("ht_"))
                }
        }
        // Apps here: their entry points this phone hasn't (kept from the icon pack a library was converted from), with
        // the icon the app has here, as for apps not here (a pack converted back keeps them).
        val anyEntryPoints = HashMap<String, List<String>>()
        for (x in extras.values) for ((p, acts) in x.components) anyEntryPoints.putIfAbsent(p, acts)
        if (anyEntryPoints.isNotEmpty()) {
            val first = HashMap<String, Triple<ComponentName, String, String>>()
            for (m in map) if (m.first in here) first.putIfAbsent(m.first.packageName, m)
            for ((pkg, m) in first) {
                val acts = (colorOwners[pkg]?.let { extras[it] }?.components?.get(pkg)) ?: anyEntryPoints[pkg] ?: continue
                val themed = themedIcons.firstOrNull { it.pkg == pkg && it.cls == m.first.className }
                for (act in acts) {
                    val cn = ComponentName(pkg, fullClass(pkg, act))
                    if (cn in mapped || cn in here) continue
                    mapped += cn
                    map += Triple(cn, m.second, m.third)
                    if (themed != null) themedIcons += ThemedIcon(pkg, act, themed.glyph, themed.name, themed.days)
                }
            }
        }
        // A colour pack of a library with Monet icons too: those as the pack's themed icons (its themed-icon map), for
        // the apps here and elsewhere, by package or entry point as the library names them; a calendar's Monet icons for
        // each day as Launcher3's themed-icon map has them (an array of 31 glyphs, ThemedIcon.days).
        if (r.style == Style.COLOR) {
            val labels = apps.associate { it.pkg to it.label }
            val done = HashSet<String>()
            /** The glyph of mask file [id] named [name] (for the themed-icon map); null when the file isn't here. */
            fun glyphOf(name: String, id: String, scale: Float): Int? {
                val mask = sizedMask(id, scale) ?: return null
                maskIds[name] = maskByContent.getOrPut(sha(mask)) { png("m$name", mask) }
                return glyph(name)
            }
            // (In a pack of the applied libraries, as the hook picks Monet icons: none from libraries when the order
            // leaves them out, a borrowed icon's copy only for its rule, and an app with a rule of its own its rule's.)
            val librariesOn = lib != null || c.chain.any { it.stage == moe.shiomi.hometint.core.Rules.Stage.LIBRARY && it.enabled }
            fun ruleOf(t: String) = if (lib != null) null else c.rules[t] ?: c.rules[t.substringBefore('/')]
            fun ownRule(t: String) = ruleOf(t)?.kind.let { it != null && it != moe.shiomi.hometint.core.Rules.Kind.AUTO }
            if (lib == null) for (e in apps) {
                val t = Apps.targetOf(e)
                val rule = ruleOf(e.activityTarget) ?: continue
                if (rule.kind == moe.shiomi.hometint.core.Rules.Kind.AUTO || rule.kind == moe.shiomi.hometint.core.Rules.Kind.NONE || t in done) continue
                val mask = fixedGlyph(ctx, e, rules)?.first ?: continue
                val name = drawableName("a_", t, usedNames)
                maskIds[name] = maskByContent.getOrPut(sha(mask)) { png("m$name", mask) }
                done += t
                themedIcons += ThemedIcon(e.pkg, t.substringAfter('/', ""), glyph(name), e.label)
            }
            if (librariesOn) for ((l, icons) in iconsByLib) for (icon in icons) {
                val t = icon.target
                if (icon.color || t == null || t in done || ownRule(t) || !inRange(t)) continue
                if (icon.source != null && (lib != null || c.rules[t]?.line()?.substringBefore(' ') != icon.source)) continue
                val name = drawableName("a_", t, usedNames)
                val scale = scaleOf(t)
                val glyph = glyphOf(name, icon.file, scale) ?: continue
                done += t
                val pkg = t.substringBefore('/')
                // (Each day's glyph "gd<name>_<day>", its mask "md<name>_<day>": names no app's icon has, all of whose
                // names start with a prefix of drawableName's.)
                val days = extras[l]?.monoCalendars?.get(t)?.takeIf { name.length + 5 <= MAX_NAME }?.let { files ->
                    files.mapIndexed { i, f -> glyphOf("d${name}_${i + 1}", f, scale)?.let(ResValue::reference) ?: return@let null }
                }?.let { table.array("ht_${name}_days", it) } ?: 0
                themedIcons += ThemedIcon(pkg, t.substringAfter('/', ""), glyph, icon.name.ifEmpty { labels[pkg] ?: pkg }, days)
            }
        }
        // Clocks whose hands turn with the time (PackExtras.clocks): an app's icon becomes its clock, a colour one from
        // the clock's colour layers, a Monet one from its Monet layers, as launchers take them (dynamic-clock).
        val clocks = ArrayList<PackClock>()
        /**
         * Target [t]'s clock icon of [k]'s colour layers ([monet]: its Monet layers, tinted as the pack's Monet icons are):
         * an adaptive icon whose foreground is a layer per picture, each hand turning about the centre with the level a
         * launcher gives it for the time (at the time [k] shows, as drawn). Colour layers are colour icons, inset to the
         * adaptive icon's visible part (a background layer is its background); Monet layers fill it, as Monet masks do.
         * Colour layers' pictures for dark mode (PackExtras.darks) are the same drawables' "-night" ones, so launchers'
         * clocks take them in dark mode. Null when a picture isn't here.
         */
        fun clockIcon(t: String, k: PackExtras.Clock, monet: Boolean): String? {
            val back = if (monet) null else k.layers.firstOrNull { it.role == LibraryZip.ClockRole.BACKGROUND }
            val front = if (monet) k.monoLayers else k.layers.filter { it !== back }
            if (front.isEmpty()) return null
            // Monet layers beside colour ones, each where the colour layer of its role is (launchers theming icons turn the
            // monochrome layer's hands by the same indexes); a clear layer where the Monet clock has none of that role.
            // (Monet layers of a role the colour ones haven't would stand elsewhere: none, then.)
            val mono: List<PackExtras.ClockLayer?>? = if (monet) front else run {
                val left = k.monoLayers.filter { it.role != LibraryZip.ClockRole.BACKGROUND }.toMutableList()
                if (left.isEmpty()) return@run null
                val placed = front.map { f -> left.firstOrNull { it.role == f.role }?.also { left.remove(it) } }
                placed.takeIf { left.isEmpty() && it.any { l -> l != null && clockTurn(l.role, 0) != null } }
            }
            val darkLayers = beside.darkLayers(k.layers)
            fun idOf(l: PackExtras.ClockLayer): Int? = fileDrawable(l.file)?.let { d ->
                darkLayers?.getOrNull(k.layers.indexOf(l))?.file?.takeIf { it != l.file }?.let { nightPicture(d.removePrefix("ht_"), it, raw = true) }
                drawableIds.getValue(d)
            }
            // (Monet layers at the app's glyph size, as its Monet icon; the size of each picture kept, so hands still turn
            // about the middle.)
            val scale = scaleOf(t)
            fun monoIdOf(l: PackExtras.ClockLayer): Int? = if (scale == 1f) idOf(l) else
                sizedMask(l.file, scale)?.let { b -> maskByContent.getOrPut(sha(b)) { png("s${sha(b).take(16)}", b) } }
            val frontIds = front.map { (if (monet) monoIdOf(it) else idOf(it)) ?: return null }
            val backId = back?.let { idOf(it) ?: return null }
            val monoIds = mono?.map { l -> if (l == null) android.R.color.transparent else monoIdOf(l) ?: return null }
            val name = drawableName(if (monet) "km_" else "k_", t, usedNames)
            if (name.length > MAX_NAME) return null
            val sixth = ResValue.fraction(SIXTH_PERCENT)
            fun Axml.Element.layer(role: LibraryZip.ClockRole, picture: Int, inset: Boolean, tint: Boolean) {
                val turn = clockTurn(role, k.minute)
                fun Axml.Element.drawn() {
                    if (tint) element("bitmap") {
                        ref(AndroidAttrs.src, picture)
                        ref(AndroidAttrs.tint, fg)
                    } else ref(AndroidAttrs.drawable, picture)
                }
                fun Axml.Element.turned() {
                    if (turn == null) drawn() else element("rotate") {
                        attr(AndroidAttrs.fromDegrees, ResValue.float(turn.first))
                        attr(AndroidAttrs.toDegrees, ResValue.float(turn.second))
                        drawn()
                    }
                }
                element("item") {
                    if (!inset) turned() else element("inset") {
                        attr(AndroidAttrs.inset, sixth)
                        turned()
                    }
                }
            }
            // A face with nothing behind it in places (a round dial): launchers cut a moving clock to the icon shape and
            // show black there, so it gets the dial's colour behind it. (A colour resource: launchers read icons for a density,
            // and then Android can't read an adaptive icon with a colour written in it.) In dark mode, the dark face's.
            val behind = if (monet) null else run {
                fun picture(of: List<PackExtras.ClockLayer>) =
                    WholeIcon.stack(of.mapNotNull { decoded(it.file, WholeIcon.SIDE) }, WholeIcon.SIDE, false)
                fun colorBehind(layers: List<PackExtras.ClockLayer>): Int? {
                    val face = picture(layers.filter { it.role != LibraryZip.ClockRole.HOUR && it.role != LibraryZip.ClockRole.MINUTE && it.role != LibraryZip.ClockRole.SECOND })
                    return if (WholeIcon.seeThrough(WholeIcon.pixels(face))) WholeIcon.behind(face, picture(layers)) else null
                }
                val day = colorBehind(k.layers)
                val night = darkLayers?.let(::colorBehind) ?: day
                (day ?: night)?.let { plate(it, night ?: it) }
            }
            val xml = Axml.tree {
                element("adaptive-icon") {
                    element("background") {
                        when {
                            monet -> ref(AndroidAttrs.drawable, bg)
                            behind != null && backId == null -> ref(AndroidAttrs.drawable, behind)
                            behind != null && backId != null -> element("layer-list") {
                                attr(AndroidAttrs.paddingMode, PADDING_STACK)
                                element("item") { ref(AndroidAttrs.drawable, behind) }
                                element("item") {
                                    element("inset") {
                                        ref(AndroidAttrs.drawable, backId)
                                        attr(AndroidAttrs.inset, sixth)
                                    }
                                }
                            }
                            backId != null -> element("inset") {
                                ref(AndroidAttrs.drawable, backId)
                                attr(AndroidAttrs.inset, sixth)
                            }
                            else -> ref(AndroidAttrs.drawable, android.R.color.transparent)
                        }
                    }
                    // (Layers stacked, each in the whole icon: nested, as layer lists are by default, each would sit
                    // inside the padding its inset layers before it report once they have bounds.)
                    element("foreground") {
                        element("layer-list") {
                            attr(AndroidAttrs.paddingMode, PADDING_STACK)
                            front.forEachIndexed { i, l -> layer(l.role, frontIds[i], inset = !monet, tint = monet) }
                        }
                    }
                    if (mono != null && monoIds != null) element("monochrome") {
                        element("layer-list") {
                            attr(AndroidAttrs.paddingMode, PADDING_STACK)
                            mono.forEachIndexed { i, l ->
                                if (l != null) layer(l.role, monoIds[i], inset = false, tint = false)
                                else element("item") { ref(AndroidAttrs.drawable, monoIds[i]) }
                            }
                        }
                    }
                }
            }
            drawableIds["ht_$name"] = table.file("drawable", "ht_$name", xmlFile("res/drawable/ht_$name.xml", xml))
            fun index(role: LibraryZip.ClockRole) = front.indexOfFirst { it.role == role }
            clocks += PackClock(
                "ht_$name", index(LibraryZip.ClockRole.HOUR), index(LibraryZip.ClockRole.MINUTE), index(LibraryZip.ClockRole.SECOND),
                k.hour, k.minute, k.second,
            )
            return "ht_$name"
        }
        // (A library's own clocks; in a pack of several libraries, those of the library giving an app its icon.)
        fun clockFor(cn: ComponentName, t: String, monet: Boolean): PackExtras.Clock? = when {
            lib != null -> ownExtras?.clocks?.get(t)
            monet -> monoExtras(cn)?.let { x -> x.clocks[t] ?: monoSource[cn]?.let { x.clocks[it] } }
            else -> colorOwners[t]?.let { extras[it] }?.clocks?.get(t)
                ?: (colorSources[t] ?: colorSources[t.substringBefore('/')])?.let { s -> extrasOf(s.lib)?.clocks?.get(s.target) }
        }
        val clockNames = HashMap<String, String?>()
        for (i in map.indices) {
            val (cn, d, label) = map[i]
            val monet = d.startsWith("ht_a_")
            if (!monet && !d.startsWith("ht_c_")) continue
            val (t, k) = listOf("${cn.packageName}/${cn.className}", cn.packageName)
                .firstNotNullOfOrNull { t -> clockFor(cn, t, monet)?.let { t to it } } ?: continue
            val key = "$t|$monet"
            val clock = if (key in clockNames) clockNames[key] else clockIcon(t, k, monet).also { clockNames[key] = it }
            if (clock != null) {
                map[i] = Triple(cn, clock, label)
                if (!monet) {
                    clockBases[clock] = d
                    clockFiles[clock] = k.layers.map { it.file }
                }
            }
        }
        for (i in map.indices) if (map[i].second in wholes) map[i] = map[i].copy(second = wholePicture(map[i].second))
        fileNames.replaceAll { _, d -> if (d in wholes) wholePicture(d) else d }
        // Icons for launchers' keywords instead of apps (":BROWSER"…, PackExtras.special): the colour one in a colour
        // pack, the Monet one in a Monet pack, else the other.
        val specials = ArrayList<Pair<String, String>>()
        val keywords = LinkedHashMap<String, Pair<List<String>, Boolean>>()
            .apply { for (l in packLibs) extras[l]?.special?.forEach { (k, fs) -> putIfAbsent(k, fs to cuts(l)) } }
        keywords.forEach { (keyword, icon) ->
            val (files, cut) = icon
            val colour = files.firstOrNull(Config::isColorId)
            val monoFile = files.firstOrNull(PackExtras::isMaskId)
            val file = (if (r.style == Style.COLOR) colour ?: monoFile else monoFile ?: colour) ?: return@forEach
            val name = "sp_" + keyword.drop(1).lowercase(java.util.Locale.ROOT)
            if (!usedNames.add(name)) return@forEach
            iconDrawable(name, file, cut)?.let { specials += keyword to it }
        }
        if (map.isEmpty()) throw Libraries.NoIconsException()
        // Launchers that look an icon up by package (vivo's and ColorOS', for an app's own icon: Settings' lists, the
        // share sheet) take the first item for that package: each package's main entry point first, the one showing the
        // app's own icon (else the one the app starts with), and for an app not here one given the package's own icon.
        // (Otherwise in order: apps here by name, then apps not here.)
        val mains = HashMap<String, ComponentName>()
        for ((pkg, entries) in apps.groupBy { it.pkg }) {
            val own = entries.filter { it.info.icon == 0 || it.info.icon == it.info.applicationInfo.icon }
            val start = runCatching { ctx.packageManager.getLaunchIntentForPackage(pkg)?.component }.getOrNull()
            (own.firstOrNull { it.component == start } ?: own.firstOrNull() ?: entries.firstOrNull { it.component == start })
                ?.let { mains[pkg] = it.component }
        }
        for (cn in map) if (cn.first in packageWide) mains.putIfAbsent(cn.first.packageName, cn.first)
        mainFirst(map, mains, { it.first }, { it.packageName })
        // What colour packs draw for apps they have no icon for: the back plate, mask and picture on top of the icon pack
        // its library (else the first applied library that has them) was converted from.
        val plain = fallbackOf(c, r, extras)
        val shared = plain?.let(OwnIcons::of)
        // (For a phone whose home app wants none: the pack's own scale too, as Theme Park draws the plate at it.)
        val ownIcons = shared?.takeIf { !forHere || moe.shiomi.hometint.app.Launchers.wantsOwnIcons(ctx) }
        val fallback = plain?.let { f ->
            fun file(id: String, name: String): String? = File(Store.colorsDir, "$id.png").takeIf { it.isFile }?.let { png(name, it.readBytes(), 'c'); "ht_$name" }
            PackFallback(
                f.backs.mapIndexedNotNull { i, id -> file(id, "fb_back_${i + 1}") }, f.mask?.let { file(it, "fb_mask") },
                f.upon?.let { file(it, "fb_upon") }, ownIcons?.factor ?: f.scale,
            ).takeIf { it.backs.isNotEmpty() || it.mask != null || it.upon != null }
        }
        if (fallback != null && fallback.scale != plain.scale) table.string(IconPacks.SCALE, plain.scale.toString())
        // Apps here it has no icon for, whose own one a launcher would leave the plate around: drawn into the pack, when it
        // is for this phone. (Not the app a launcher's keyword stands for, which gets the keyword's icon.)
        val ownItems = ArrayList<Triple<ComponentName, String, String>>()
        val ownMarks = if (!forHere || ownIcons == null) null else LinkedHashMap<String, String>().also { marks ->
            val given = map.mapTo(HashSet()) { it.first }
            val byKeyword = specials.mapTo(HashSet()) { (keyword) -> moe.shiomi.hometint.core.PackKeywords.defaultApp(ctx.packageManager, keyword) }
            val rest = apps.filter { it.component !in given && it.pkg !in packs && !it.pkg.startsWith(IconPackExport.PACKAGE_PREFIX) }
            val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
            try {
                val drawn = rest.map { e -> pool.submit<ByteArray?> { ownIcons.of(ctx, e) } }
                val wanted = rest.zip(drawn).mapNotNull { (e, job) ->
                    progress(0, 0)
                    val bytes = job.get()
                    marks[e.activityTarget] = bytes?.let(::ownMark).orEmpty()
                    if (bytes == null || e.pkg in byKeyword) null else e to bytes
                }
                for ((e, bytes) in withMain(wanted, mains, given.mapTo(HashSet()) { it.packageName }, { it.first.component }, { it.packageName })) {
                    if (table.count("drawable") > OUTSIDE_DRAWABLES || files.size > MAX_FILES) break
                    val name = drawableName(OWN_ICON, Apps.targetOf(e), usedNames)
                    drawableIds["ht_$name"] = png(name, bytes, 'c')
                    ownItems += Triple(e.component, "ht_$name", e.label)
                }
            } finally {
                pool.shutdownNow()
            }
        }
        // (Without them but with the scale of this phone's home app, it is made again to be shared as well.)
        val withoutOwn = ownIcons == null && shared != null
        if (ownItems.isNotEmpty() || withoutOwn) table.bool(FOR_HERE, true)
        // (A package's main entry point first here too, whichever of the two its icon is from.)
        val items = (map + ownItems).toMutableList().also { all -> mainFirst(all, mains, { it.first }, { it.packageName }) }

        // The pack's own icon: four of its icons on the theme colour (glyphs tinted like the others, colour icons as they
        // are); HomeTint's glyph while it holds fewer than four.
        val icon = if (samples.size >= 4) {
            if (r.style == Style.MONET) themed("icon", grid(samples, glyphs = true))
            else {
                val art = grid(samples, glyphs = false)
                val fgId = png("icon_fg", art)
                val monoId = png("icon_mono", tintedWhite(art))
                val xml = Axml.tree {
                    element("adaptive-icon") {
                        element("background") { ref(AndroidAttrs.drawable, bg) }
                        element("foreground") { ref(AndroidAttrs.drawable, fgId) }
                        element("monochrome") { ref(AndroidAttrs.drawable, monoId) }
                    }
                }
                table.file("drawable", "ht_icon", xmlFile("res/drawable/ht_icon.xml", xml))
            }
        } else {
            // HomeTint's own glyph from its resources: the package manager may hand out a themed or icon-pack copy of
            // the app icon (vivo, One UI, HyperOS, Huawei/Honor), even the previous pack's icon for HomeTint.
            val own = runCatching { ctx.resources.getDrawable(R.drawable.ic_launcher_monochrome, ctx.theme) }.getOrNull()
            themed("icon", Glyphs.render(own ?: ctx.resources.getDrawable(R.drawable.ic_grid_view, ctx.theme)))
        }

        // The name as the user gave it, the number of icons, and what the pack's page shows (the template says the
        // rest in its languages).
        val label = table.string("ht_app_name", r.name)
        table.integer("hometint_icon_count", map.size)
        table.bool("hometint_show_preview", r.preview)
        table.bool("hometint_show_about", r.about)
        table.bool("hometint_show_guide", r.guide)
        table.bool("hometint_monet", r.style == Style.MONET)
        // (For HomeTint, should it have to make the pack's record again: PackAdoption.)
        table.string(PackAdoption.LIBRARY, lib?.let { it.libId ?: it.id }.orEmpty())
        if (r.cut) table.string("hometint_cut", r.shape.id)
        if (r.size != 1f) table.integer("hometint_size", Math.round(r.size * 100))
        if (r.range != IconPackExport.Range.ALL) table.string(PackAdoption.RANGE, r.range.id)
        r.tint?.let { table.string(PackColors.RESOURCE, PackColors.id(it)) }
        if (r.author.isNotEmpty()) table.string("hometint_author", r.author)
        if (r.description.isNotEmpty()) table.string("hometint_description", r.description)
        r.homepage?.let { table.string("hometint_homepage", it) }
        table.string("hometint_made_with", "HomeTint " + moe.shiomi.hometint.BuildConfig.VERSION_NAME)
        // (Which HomeTint the pack's "manage" row opens: each edition has its own package.)
        table.string("hometint_maker", ctx.packageName)
        table.string("hometint_made_at", java.time.LocalDate.now().toString())
        // Optional, the author's: where icon requests go, and ways to support them (a payment code is a picture of the
        // pack; the others are text). The page reads them by name and number.
        r.request?.let { table.string("hometint_request_email", it) }
        // Credits: the icon libraries the pack's icons come from (name, author, licence, https page), as licences
        // such as CC BY and CC BY-SA ask of whoever shares their icons.
        val credits = Store.creditedLibraries(c, installed).take(64)
        if (credits.isNotEmpty()) table.integer("hometint_source_count", credits.size)
        credits.forEachIndexed { i, lib ->
            table.string("hometint_source_" + i + "_name", lib.name)
            if (lib.author.isNotEmpty()) table.string("hometint_source_" + i + "_author", lib.author)
            if (lib.license.isNotEmpty()) table.string("hometint_source_" + i + "_license", lib.license)
            lib.homepage?.let { table.string("hometint_source_" + i + "_home", it) }
        }
        val support = r.support.mapNotNull { PackSupport.clean(ctx, it) }.take(PackSupport.MAX_ENTRIES)
        if (support.isNotEmpty()) table.integer("hometint_support_count", support.size)
        support.forEachIndexed { i, s ->
            // (A code kept as text goes in as the picture the template shows for a code: drawn here, black on white.)
            table.string("hometint_support_" + i + "_kind", if (s.kind == PackSupport.Kind.QR) PackSupport.Kind.CODE.id else s.kind.id)
            table.string("hometint_support_" + i + "_label", s.label)
            when (s.kind) {
                PackSupport.Kind.CODE -> png("support_$i", PackSupport.codeFile(ctx, s.value).readBytes())
                PackSupport.Kind.QR -> png("support_$i", QrPictures.png(s.value, QR_PNG_SIDE))
                else -> table.string("hometint_support_" + i + "_value", s.value)
            }
        }
        // How to reach the author: kind, their name for it (custom kinds), value as kept; the page shows and opens each.
        val contacts = r.contacts.mapNotNull { Contacts.entry(it.kind.id, it.label, it.value) }.take(Contacts.MAX_ENTRIES)
        if (contacts.isNotEmpty()) table.integer("hometint_contact_count", contacts.size)
        contacts.forEachIndexed { i, c ->
            table.string("hometint_contact_" + i + "_kind", c.kind.id)
            if (c.label.isNotEmpty()) table.string("hometint_contact_" + i + "_label", c.label)
            table.string("hometint_contact_" + i + "_value", c.value)
        }
        // The same details where icon-pack dashboards (CandyBar) keep them, for tools that read those.
        table.string("theme_title", r.name)
        if (r.author.isNotEmpty()) table.string("theme_author", r.author)
        if (r.description.isNotEmpty()) table.string("theme_description", r.description)
        r.homepage?.let { table.string("authorLink", it) }
        // Name and description in the other languages given: the same resources for that locale. (A description only
        // in another language still needs a default value, or the resource wouldn't resolve elsewhere: an empty one.)
        if (r.description.isEmpty() && r.translations.any { (tag, t) -> tag in LANGUAGES && t.description.isNotEmpty() }) {
            table.string("hometint_description", "")
            table.string("theme_description", "")
        }
        for ((tag, t) in r.translations) {
            if (tag !in LANGUAGES) continue
            val config = configOf(tag)
            if (t.name.isNotEmpty()) {
                table.string("ht_app_name", t.name, config)
                table.string("theme_title", t.name, config)
            }
            if (t.description.isNotEmpty()) {
                table.string("hometint_description", t.description, config)
                table.string("theme_description", t.description, config)
            }
        }

        // The icon map, compiled (res/xml) and as text (assets), the two places launchers read it from.
        // (With the app's name, as Lawnicons writes it: the pack's page and launchers show it.)
        val appfilter = appfilterTree(
            items.map { (cn, d, name) -> Triple("${cn.packageName}/${cn.className}", d, name) },
            calendars.map { (cn, prefix) -> "${cn.packageName}/${cn.className}" to prefix },
            drawableIds::getValue,
            fallback,
            specials,
            clocks,
        )
        // Every icon once, for launchers' "choose an icon" pickers (res/xml/drawable.xml, as icon-pack dashboards write
        // it, with each icon's name): the list a library keeps (PackExtras.categories, its categories as dividers), else
        // the icon map's icons, then a library's icons the map leaves out (icons for no app, colour icons of apps with a
        // Monet icon in a Monet pack). A pack of several libraries: the map's icons and those of libraries without a
        // list of their own, then each list.
        val ownNames = HashMap<String, String>().apply { for (i in packIcons) if (i.name.isNotEmpty()) putIfAbsent(i.file, i.name) }
        // (Icons only the other makers' system apps left out have.)
        val leftOut = if (r.range != IconPackExport.Range.USABLE) emptySet() else packIcons.groupBy { it.file }
            .filterValues { same -> same.none { i -> i.target?.let(::inRange) ?: true } }.keys
        fun pick(file: String, cut: Boolean): String? = fileNames[file] ?: run {
            val key = (ownNames[file] ?: "icon").replace('/', '_').take(100)
            val name = drawableName("p_", key, usedNames)
            // (Full: icons to pick by hand alone are what a pack of many libraries can do without. One for the apps here has theirs.)
            if (r.range == IconPackExport.Range.INSTALLED || file in leftOut || table.count("drawable") > OUTSIDE_DRAWABLES || files.size > MAX_FILES) null else iconDrawable(name, file, cut)?.also { fileNames[file] = it }
        }
        // (No count for what is left, the bar moves on; asked often, so cancelling works until the installer has the pack.)
        fun working() = progress(0, 0)
        working()
        val picks = ArrayList<Pair<String?, List<Pair<String, String>>>>()
        val listed = packLibs.filter { extras[it]?.categories?.isNotEmpty() == true }
        if (lib == null || listed.isEmpty()) {
            // (Icons a list names come with that list.)
            val seen = listed.flatMap { l -> extras.getValue(l).categories.flatMap { it.files } }.mapNotNullTo(HashSet()) { fileNames[it] }
            val items = ArrayList<Pair<String, String>>()
            for ((_, d, name) in map) if (seen.add(d)) items += d to name
            for ((l, icons) in iconsByLib) {
                if (l in listed) continue
                for ((n, i) in icons.withIndex()) {
                    if (n % 50 == 0) working()
                    if (i.target != null && !(r.style == Style.MONET && i.color && i.file !in fileNames)) continue
                    pick(i.file, cuts(l))?.let { if (seen.add(it)) items += it to i.name }
                }
            }
            picks += null to items
        }
        for (l in listed) for (cat in extras.getValue(l).categories) {
            working()
            picks += cat.title.ifEmpty { null } to cat.files.mapNotNull { f -> pick(f, cuts(l))?.let { it to ownNames[f].orEmpty() } }
        }
        val drawables = Axml.tree {
            element("resources") {
                for ((title, items) in picks) {
                    if (title != null) element("category") { attr("title", title) }
                    for ((d, name) in items) element("item") {
                        attr("drawable", d)
                        if (name.isNotEmpty()) attr("name", name)
                    }
                }
            }
        }
        table.file("xml", "drawable", xmlFile("res/xml/ht_drawable.xml", drawables))
        table.file("xml", "appfilter", xmlFile("res/xml/ht_appfilter.xml", appfilter))
        // Monet packs are a themed-icon source too: package (and, where an app has more than one entry, component) ->
        // glyph, as Lawnicons writes it; launchers look a component up first, then its package.
        // (A package's entry points first and its own icon last, where the library names one, else its first entry's:
        // launchers that key the map by package keep the last entry for it.)
        if (themedIcons.isNotEmpty()) {
            val grayscale = Axml.tree {
                element("icons") {
                    fun Axml.Element.icon(t: ThemedIcon, drawable: Int, component: Boolean) = element("icon") {
                        attr("drawable", ResValue.reference(drawable))
                        attr("package", t.pkg)
                        if (component) attr("component", t.cls)
                        attr("name", t.name)
                    }
                    for ((_, entries) in themedIcons.groupBy { it.pkg }) {
                        val main = entries.firstOrNull { it.cls.isEmpty() } ?: entries[0]
                        if (entries.size > 1) for (t in entries) if (t.cls.isNotEmpty()) {
                            if (t.days != 0) icon(t, t.days, component = true)
                            icon(t, t.glyph, component = true)
                        }
                        if (main.days != 0) icon(main, main.days, component = false)
                        icon(main, main.glyph, component = false)
                    }
                }
            }
            table.file("xml", GRAYSCALE_MAP, xmlFile("res/xml/ht_grayscale_icon_map.xml", grayscale))
        }
        fun mapText(
            fallback: PackFallback?, icons: List<Triple<ComponentName, String, String>> = items, keywords: List<Pair<String, String>> = specials,
            days: List<Pair<ComponentName, String>> = calendars,
        ) = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
            fallback?.let { append(fallbackText(it)) }
            // (Class names may hold any character: escaped.)
            for ((cn, d, name) in icons) append("    <item component=\"ComponentInfo{").append(xml(cn.packageName)).append('/').append(xml(cn.className))
                .append("}\" drawable=\"").append(d).append("\" name=\"").append(xml(name.filterNot { it.isISOControl() })).append("\" />\n")
            for ((cn, prefix) in days) append("    <calendar component=\"ComponentInfo{").append(xml(cn.packageName)).append('/')
                .append(xml(cn.className)).append("}\" prefix=\"").append(prefix).append("\" />\n")
            for ((keyword, d) in keywords) append("    <item component=\"").append(keyword).append("\" drawable=\"").append(d).append("\" />\n")
            for (k in clocks) append(clockText(k))
            append("</resources>\n")
        }
        val text = mapText(fallback)
        // (Also in res/raw, where some launchers read it.)
        table.file("raw", "appfilter", put("res/raw/ht_appfilter.xml", text.toByteArray()))
        // The pack's OriginOS shape (PackShape): vivo reads the map from assets only and cuts every icon a pack draws
        // to its mask: a mask and a white back plate in that shape there, as the first pictures of the fallback lines.
        // They are nine-patches, which vivo decodes as pictures and ColorOS (which reads the same map first) drops, so
        // there the pack's own fallback pictures, after them, are the only ones (none: as a pack without fallback lines).
        // (The other copies keep what they had: launchers that read those don't cut a pack's own icons.)
        // The assets copy is read by ColorOS (first) and vivo (alone), which use it only for apps on the phone: ColorOS
        // reads 4000 items at a time, an app further on getting its own icon until they are read, and vivo reads the
        // whole file again for each app without an item of its own. So it holds every item of a package here, then
        // items of packages not here while there's room (ASSET_ITEMS in all, keywords counted), in the map's order.
        // (The other copies hold every icon, for launchers that read them. An app installed later whose items were left
        // out of this copy gets its icon there once the pack is made again: PackState.others has only what is in it.)
        val assetItems = assetItems(items, specials.size) { it.first.packageName in installed }
        val shape = r.shape
        // (Nine-patch sources for the Android project export, by the path of the compiled picture.)
        val ninePatchSources = HashMap<String, ByteArray>()
        val assetText = if (shape == PackShape.SYSTEM || (shape == PackShape.OPEN && r.style != Style.COLOR)) mapText(fallback, assetItems)
        else if (shape == PackShape.OPEN) {
            // (Told to the pack's own page and the module: the names wholePicture gives.)
            table.bool("hometint_vivo_open", true)
            /** Day icons [prefix]1 to [prefix]31 as wholePicture has them, when it has them all. */
            fun wholeDays(prefix: String): String = ("ht_" + WHOLE + prefix.removePrefix("ht_"))
                .takeIf { whole -> (1..PackExtras.DAYS).all { wholePicture(prefix + it) == whole + it } } ?: prefix
            mapText(fallback, assetItems.map { (cn, d, name) -> Triple(cn, wholePicture(d), name) }, specials.map { (keyword, d) -> keyword to wholePicture(d) },
                calendars.map { (cn, prefix) -> cn to wholeDays(prefix) })
        } else {
            fun ninePatch(name: String, b: android.graphics.Bitmap): String {
                // (Not through png(): pictures are shrunk before they go in, which would drop the nine-patch chunk.)
                val path = put("res/drawable-nodpi/ht_$name.png", PackShape.ninePatch(PackShape.png(b), b.width, b.height))
                table.file("drawable", "ht_$name", path, nodpi)
                ninePatchSources[path] = PackShape.png(PackShape.ninePatchSource(b))
                return "ht_$name"
            }
            // (The pack's own page shows its icons in it there too.)
            table.string("hometint_vivo_shape", shape.pathData!!)
            val side = PackShape.PACK_SIDE
            val mask = ninePatch("vivo_mask", shape.mask(side)!!)
            val back = ninePatch("vivo_back", shape.plate(side)!!)
            mapText(PackFallback(fallback?.backs.orEmpty(), fallback?.mask, fallback?.upon, fallback?.scale ?: 1f, vivoBack = back, vivoMask = mask), assetItems)
        }
        // A pack of one library holds that library as it is, so HomeTint makes the same library of it again (PackAsset).
        // (Not when only what launchers use is wanted: UiPrefs.fullConversion; nor when it leaves apps out.)
        val asset = lib?.takeIf { r.range == IconPackExport.Range.ALL && moe.shiomi.hometint.app.UiPrefs.fullConversion }?.let { PackAsset.json(it, own, ownExtras, ::fileDrawable).toString().toByteArray() }

        val versionCode = r.versionCode
        val launcher = Manifests.IntentFilter(listOf(Intent.ACTION_MAIN), listOf(Intent.CATEGORY_LAUNCHER))
        // Monet icons change with the wallpaper colours and dark mode, and apps the pack has no icon for are best shown
        // with the launcher's own themed icon: said on the ADW filter, as Lawnicons does (the "M3 icon pack" categories),
        // so launchers that read it act on it.
        // (Colours of its own don't: the first of them.)
        val changes = if (r.style == Style.MONET) MONET_CATEGORIES.drop(if (r.tint != null) 1 else 0) else emptyList()
        val filters = THEME_ACTIONS.map { Manifests.IntentFilter(listOf(it), listOf(Intent.CATEGORY_DEFAULT) + if (it == THEME_ACTIONS[0]) changes else emptyList()) } + listOf(
            Manifests.IntentFilter(listOf(Intent.ACTION_MAIN), listOf("com.anddoes.launcher.THEME")),
            Manifests.IntentFilter(listOf(Intent.ACTION_MAIN), listOf("com.teslacoilsw.launcher.THEME")),
        ) + if (themedIcons.isEmpty()) emptyList() else listOf(
            // Listed as a themed-icon source (Lawnchair's "Themed icon pack"), which reads the map above.
            Manifests.IntentFilter(listOf(THEMED_ICON_ACTION), listOf(Intent.CATEGORY_DEFAULT)),
        )
        val manifest = Manifests.iconPack(
            packageName = r.pkg,
            versionCode = versionCode,
            versionName = r.versionName?.let(PackNames::version) ?: versionCode.toString(),
            minSdk = MIN_SDK,
            targetSdk = ctx.applicationInfo.targetSdkVersion,
            label = label,
            icon = icon,
            roundIcon = icon,
            hasCode = true,
            allowBackup = false,
            // (MDC's Expressive buttons take their padding as paddingStart/End: ignored without RTL support.)
            supportsRtl = true,
            // (One UI: Good Lock's Theme Park, which the page offers as where the pack is used.)
            queries = listOf(ctx.packageName) + if (r.page) listOf(moe.shiomi.hometint.app.Launchers.THEME_PARK, moe.shiomi.hometint.app.Launchers.GOOD_LOCK) else emptyList(),
            // The page names the apps in the phone's language, lists the apps the pack has no icon for, and the
            // launchers it can be chosen in: it sees launchable apps and launchers (no other package visibility).
            queryIntents = if (!r.page) emptyList() else listOf(
                Manifests.IntentFilter(listOf(Intent.ACTION_MAIN), listOf(Intent.CATEGORY_LAUNCHER)),
                Manifests.IntentFilter(listOf(Intent.ACTION_MAIN), listOf(Intent.CATEGORY_HOME)),
                // (ColorOS applies icon packs in its theme editor, which the page opens for its launcher.)
                Manifests.IntentFilter(listOf(moe.shiomi.hometint.core.Keys.COLOROS_THEME_EDIT)),
            ),
            activities = listOf(
                // Its page, or the dialog when it was made without one. Either way the page answers apps asking for one of
                // its icons (its icons only, then: the dialog hands such a request to it).
                if (r.page) Manifests.Activity(ACTIVITY, exported = true, theme = table.id("style", PAGE_THEME), filters = filters + PICKER_FILTERS)
                else Manifests.Activity(DIALOG_ACTIVITY, exported = true, theme = table.id("style", THEME), excludeFromRecents = true, filters = filters),
            ) + (if (r.page) emptyList() else listOf(
                Manifests.Activity(ACTIVITY, exported = true, theme = table.id("style", PAGE_THEME), filters = PICKER_FILTERS),
            )) + listOf(
                // The launcher entry the pack's own switch turns on and off.
                Manifests.Activity("${r.pkg}.Launcher", exported = true, enabled = !r.hidden, targetActivity = if (r.page) ACTIVITY else DIALOG_ACTIVITY, filters = listOf(launcher)),
            ),
        )
        // Its pictures as small as they can be without a pixel changing, since packs are shared.
        shrink(files, pictureKinds, ::working)
        working()
        val unsigned = File(dir, "unsigned.apk")
        val signed = File(dir, "pack.apk")
        ApkWriter(unsigned, manifest.toByteArray()).use { w ->
            // The template's code and resource files as they are stored there (its manifest, table and signature are
            // the pack's own): deflated ones copied as they are, the dex left uncompressed as the template has it.
            RawZip(template).use { z ->
                for (e in z.entries) {
                    if (e.isDirectory || !(e.name.startsWith("res/") || DEX.matches(e.name))) continue
                    w.copy(z, e)
                }
            }
            var n = 0
            for ((path, bytes) in files) {
                if (n++ % 200 == 0) working()
                w.add(path, bytes)
            }
            w.add("assets/appfilter.xml", assetText.toByteArray())
            asset?.let { w.add("assets/" + IconPacks.HOMETINT_ASSET, it) }
            w.add("resources.arsc", table.build())
            w.finish()
        }
        if (project != null) {
            sources(ctx, project, r.pkg, table, files, docs, manifest, assetText, asset, ninePatchSources)
            // (As the pack says it, a library's version and languages with it: the project's build scripts say the same.)
            return unsigned to r
        }
        // The key it was signed with before (a pack never changes signer); missing here, it can't be made.
        val (key, cert) = PackKeys.signerFor(ctx, r) ?: error(ctx.getString(moe.shiomi.hometint.R.string.pack_key_missing))
        working()
        ApkWriter.sign(unsigned, signed, key, cert)
        unsigned.delete()
        // (Timing for the log export, which carries the app's logcat on purpose.)
        @Suppress("LogConditional")
        Log.i(TAG, "icon pack: ${map.size} icons (${map.size - mappedHere} for apps not here) from ${apps.size} apps built in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        if (outsideLeftOut > 0) Log.w(TAG, "icon pack: $outsideLeftOut icons for apps not here left out (too many resources)")
        // (Packages with more to them than an icon: a live one; once they are here, a setting of their own, or a library
        // the pack doesn't credit yet.)
        val credited = credits.mapTo(HashSet()) { it.id }
        val more = calendars.mapTo(HashSet()) { it.first.packageName }
        map.filter { it.second in clockBases }.mapTo(more) { it.first.packageName }
        (c.rules.keys + c.colorRules.keys + (colorOwners.entries + monoOwners.entries).filter { it.value !in credited }.map { it.key })
            .mapTo(more) { it.substringBefore('/') }
        val others = outsideMarks(outsideValues, assetItems.map { (cn) -> "${cn.packageName}/${cn.className}" }, more)
        return signed to input.copy(icons = map.size, missing = apps.size - mappedHere, stamp = stamp, at = System.currentTimeMillis(),
            state = PackState(held, IconPackExport.lookOf(c, r), since, others = others, own = ownMarks.orEmpty(), withoutOwn = withoutOwn))
    }

    private val DEX = Regex("classes\\d*\\.dex")

    /** How many masks at a glyph size are kept while a pack is built. */
    private const val SIZED_MASKS = 128

    /**
     * Class [act] of package [pkg] in full (".Main" is "<pkg>.Main", as Android reads it): vivo matches an item's
     * component only as written in full.
     */
    internal fun fullClass(pkg: String, act: String): String = if (act.startsWith('.')) pkg + act else act

    /**
     * [map] with each package's item for [mains] (its main entry point) moved up to where that package's first item
     * was; everything else stays in order.
     */
    internal fun <T, K> mainFirst(map: MutableList<T>, mains: Map<String, K>, key: (T) -> K, pkgOf: (K) -> String) {
        val byKey = map.associateBy(key)
        val seen = HashSet<String>()
        val out = ArrayList<T>(map.size)
        for (m in map) {
            val k = key(m)
            val pkg = pkgOf(k)
            if (seen.add(pkg)) {
                val main = mains[pkg]?.let(byKey::get)
                if (main != null && main !== m) out += main
                out += m
            } else if (mains[pkg] != k) out += m
        }
        map.clear()
        map.addAll(out)
    }

    /**
     * Those of [entries] that leave their package's icon as it is where launchers look one up by package, and take its
     * first item: of a package in [have] (with an item already), or whose main entry point ([mains]) is among them. Any
     * other alone would stand for the whole app.
     */
    internal fun <T, K> withMain(entries: List<T>, mains: Map<String, K>, have: Set<String>, key: (T) -> K, pkgOf: (K) -> String): List<T> {
        val shown = entries.map(key).filter { mains[pkgOf(it)] == it }.mapTo(HashSet(have), pkgOf)
        return entries.filter { pkgOf(key(it)) in shown }
    }

    /**
     * The compiled icon map (res/xml/appfilter): an item per app ([items]: "package/class", drawable name, app name) with
     * its drawable's name, as launchers read it, and its resource id ([idOf] of the name) as "ht_drawable", a reference
     * the pack's own page reads instead of looking thousands of names up; then the calendars ("package/class", prefix of
     * their day drawables), launchers' keywords ([specials]: ":BROWSER"…, drawable name) and [clocks]. In the Android
     * project export the id is written "@drawable/<name>".
     */
    internal fun appfilterTree(
        items: List<Triple<String, String, String>>, calendars: List<Pair<String, String>>, idOf: (String) -> Int, fallback: PackFallback? = null,
        specials: List<Pair<String, String>> = emptyList(), clocks: List<PackClock> = emptyList(),
    ): Axml.Document =
        Axml.tree {
            element("resources") {
                if (fallback != null) {
                    if (fallback.backs.isNotEmpty()) element("iconback") { fallback.backs.forEachIndexed { i, d -> attr("img${i + 1}", d) } }
                    fallback.mask?.let { d -> element("iconmask") { attr("img1", d) } }
                    fallback.upon?.let { d -> element("iconupon") { attr("img1", d) } }
                    element("scale") { attr("factor", fallback.factor) }
                }
                for ((component, d, name) in items) element("item") {
                    attr("component", "ComponentInfo{$component}")
                    attr("drawable", d)
                    attr("name", name)
                    attr(DRAWABLE_ID, ResValue.reference(idOf(d)))
                }
                for ((component, prefix) in calendars) element("calendar") {
                    attr("component", "ComponentInfo{$component}")
                    attr("prefix", prefix)
                }
                for ((keyword, d) in specials) element("item") {
                    attr("component", keyword)
                    attr("drawable", d)
                }
                // (Numbers as numbers: launchers read them with getAttributeIntValue.)
                for (k in clocks) element("dynamic-clock") {
                    attr("drawable", k.drawable)
                    attr("hourLayerIndex", k.hourLayer)
                    attr("minuteLayerIndex", k.minuteLayer)
                    attr("secondLayerIndex", k.secondLayer)
                    attr("defaultHour", k.hour)
                    attr("defaultMinute", k.minute)
                    attr("defaultSecond", k.second)
                }
            }
        }

    /**
     * A clock icon as launchers take it from an icon map's `<dynamic-clock>`: its drawable, the foreground layers of its
     * hands (-1: none) and the time ([hour] 0–11) its pictures show.
     */
    internal class PackClock(
        val drawable: String, val hourLayer: Int, val minuteLayer: Int, val secondLayer: Int, val hour: Int, val minute: Int, val second: Int,
    )

    /** [k]'s line in the text icon map. */
    internal fun clockText(k: PackClock): String =
        "    <dynamic-clock drawable=\"${k.drawable}\" hourLayerIndex=\"${k.hourLayer}\" minuteLayerIndex=\"${k.minuteLayer}\" " +
            "secondLayerIndex=\"${k.secondLayer}\" defaultHour=\"${k.hour}\" defaultMinute=\"${k.minute}\" defaultSecond=\"${k.second}\" />\n"

    /**
     * How a clock's hand of [role] turns with the level launchers give it (Launcher3's ClockDrawableWrapper): degrees at
     * level 0 and 10000, so that at the time the pictures show (minute [minute]) every hand stands as drawn. The hour hand's
     * level is hours since that time × 60 + the minute (a turn in 720), the minute hand's the hour × 60 + minutes since that
     * time (a turn in 60), the second hand's seconds since that time × 10 (a turn in 600). Null: it doesn't turn.
     */
    private fun clockTurn(role: LibraryZip.ClockRole, minute: Int): Pair<Float, Float>? = when (role) {
        LibraryZip.ClockRole.HOUR -> (-minute / 2f).let { it to it + 5000f }
        LibraryZip.ClockRole.MINUTE -> 0f to 60000f
        LibraryZip.ClockRole.SECOND -> 0f to 6000f
        else -> null
    }

    /**
     * An app's (or a package's: [cls] empty) glyph in the themed-icon map, and its name. An entry of the themed-icon
     * map; [days] (0: none), a calendar's glyphs for each day as an array, which the map names in an entry of its own
     * before this one: launchers take the last entry for a package (this glyph, so they show what they did before),
     * HomeTint reads both (IconPacks.themed).
     */
    private class ThemedIcon(val pkg: String, val cls: String, val glyph: Int, val name: String, var days: Int = 0)

    /** The icon map attribute with a drawable's id (the template's Pack.DRAWABLE_ID). */
    internal const val DRAWABLE_ID = "ht_drawable"

    /** Longest name of the pack's own drawables after "ht_" (PackGuard's). */
    private const val MAX_NAME = 160

    /** What the name of a drawable's whole picture (wholePicture) has after "ht_", before the drawable's own. */
    internal const val WHOLE = "w_"

    /** Drawables past which no icon for an app not here, nor one only to pick by hand, is added (each takes up to three). */
    private const val OUTSIDE_DRAWABLES = 60_000

    /**
     * Drawables past which colour icons aren't cut to the icon shape any more (cutIcon: up to two resources each instead of
     * one, and two more with a picture for dark mode), so that a library's thousands of icons still all fit.
     */
    private const val CUT_DRAWABLES = 30_000

    /** Files past which none is either: a drawable for dark mode is a file more, and an APK holds 65,535 with the template's. */
    private const val MAX_FILES = 60_000

    /** A layer list's android:paddingMode "stack" (LayerDrawable.PADDING_MODE_STACK). */
    private const val PADDING_STACK = 1

    /**
     * A sixth, as the percentage a clock's colour layers and a picture cut to the icon shape are inset by to an adaptive
     * icon's visible part. Stored a hair over 1/6: the nearest stored value (100/6 %) is a hair under it, and
     * InsetDrawable rounds an inset down, so a launcher drawing the icon's layers at 288 px would inset them by 47 px and
     * show each picture 2 px too large.
     */
    private const val SIXTH_PERCENT = 16.66667f

    /** Pictures a pack changes the look of are drawn at least and at most this large. */
    private const val MIN_LOOK_SIDE = 192
    private const val MAX_LOOK_SIDE = 512

    /** The side the phone's icon shape is told from another at. */
    private const val PLATE_ID_SIDE = 64

    /** The smallest picture glyphSide keeps at its own size (IconPacks.drawSide's least). */
    private const val MIN_GLYPH_SIDE = 16

    /**
     * What a colour pack draws for apps it has no icon for, as launchers read it from the icon map (ADW's iconback,
     * iconmask, iconupon, scale): drawable names, and the app icon's [scale]. [vivoBack], [vivoMask]: the shape chosen
     * for vivo (PackShape), first in the text map's fallback lines, which vivo reads the first picture of and ColorOS
     * drops (nine-patches); the compiled map has neither.
     */
    internal class PackFallback(
        val backs: List<String>, val mask: String?, val upon: String?, val scale: Float,
        val vivoBack: String? = null, val vivoMask: String? = null,
    ) {
        /** [scale] as the icon map writes it ("0.8": at most 4 decimals, never an exponent). */
        val factor: String get() = java.math.BigDecimal(scale.toString()).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    /** [f]'s lines in the text icon map. */
    internal fun fallbackText(f: PackFallback): String = buildString {
        // (At most 32 pictures a line, as PackGuard takes them.)
        val backs = (listOfNotNull(f.vivoBack) + f.backs).take(32)
        if (backs.isNotEmpty()) {
            append("    <iconback")
            backs.forEachIndexed { i, d -> append(" img").append(i + 1).append("=\"").append(d).append('"') }
            append(" />\n")
        }
        val masks = listOfNotNull(f.vivoMask, f.mask)
        if (masks.isNotEmpty()) {
            append("    <iconmask")
            masks.forEachIndexed { i, d -> append(" img").append(i + 1).append("=\"").append(d).append('"') }
            append(" />\n")
        }
        f.upon?.let { append("    <iconupon img1=\"").append(it).append("\" />\n") }
        append("    <scale factor=\"").append(f.factor).append("\" />\n")
    }

    /**
     * What libraries keep beside colour files ([extrasOf]: PackExtras by library), for icons made from [c]: what the applied
     * ones say, in order; for an icon picked by hand that none of those has, what the others say too, as it may be one of
     * theirs. (Files are named by their content, so a library that isn't applied may have the same picture as an icon in use.)
     */
    internal class BesideIcons(c: Config, extrasOf: (String) -> PackExtras?) {
        private val applied = c.libraries.filter { it.enabled }.mapNotNull { extrasOf(it.id) }
        private val others: List<PackExtras>

        /** The colour files the others count for: those icons and their pictures for dark mode. */
        private val picked: Set<String>

        init {
            val byHand = c.colorRules.values.mapNotNullTo(HashSet()) { it.file }
            if (byHand.isNotEmpty()) for (l in c.libraries) if (l.enabled) Store.libraryIcons(l.id).forEach { byHand -= it.file }
            others = if (byHand.isEmpty()) emptyList() else c.libraries.filter { !it.enabled }.mapNotNull { extrasOf(it.id) }
            picked = byHand + others.flatMap { x -> byHand.mapNotNull { x.darks[it] } }
        }

        private fun of(id: String) = if (id in picked) applied + others else applied

        /** The layers of colour file [id]. */
        fun layers(id: String): PackExtras.Layers? = of(id).firstNotNullOfOrNull { it.layers[id] }

        /** The picture for dark mode of colour file [id]. */
        fun dark(id: String): String? = of(id).firstNotNullOfOrNull { it.darks[id] }

        /** The applied libraries [having] a live icon; when none has it, the others, one of which it was picked from. */
        private fun with(having: (PackExtras) -> Boolean) = applied.filter(having).ifEmpty { others.filter(having) }

        /** A calendar's icons for each day ([days]) in dark mode: all of them, or null. */
        fun darkDays(days: List<String>): List<String>? = with { days in it.calendars.values }.firstNotNullOfOrNull { it.darkDays(days) }

        /** A clock's colour [layers] in dark mode, in the same order; null when none has a picture for it. */
        fun darkLayers(layers: List<PackExtras.ClockLayer>): List<PackExtras.ClockLayer>? =
            with { x -> x.clocks.values.any { it.layers == layers } }.firstNotNullOfOrNull { it.darkLayers(layers) }
    }

    /** A library icon under [target] in library [lib]: where an app's live icon (clock, calendar) comes from. */
    internal class LiveSource(val lib: String, val target: String)

    /**
     * For each target whose [color] (else Monet) icon isn't simply the first library's icon for it: a stand-in of the same
     * kind (Store.standIns), or one picked by hand from a library (a mask rule from a library, a colour rule of a
     * library's file; the app's own icon there too, whichever library comes first); the library and the target it has
     * there, whose clock and calendars (PackExtras) are the app's.
     */
    internal fun liveSources(c: Config, color: Boolean): Map<String, LiveSource> {
        val out = HashMap<String, LiveSource>()
        // (A file's library icons of this kind, any library's: one picked by hand may be from a library not applied.)
        val byFile = HashMap<String, MutableList<LiveSource>>()
        val own = HashSet<String>()
        for (l in c.libraries) for (i in Store.libraryIcons(l.id)) {
            val t = i.target ?: continue
            if (i.color != color || i.source != null) continue
            byFile.getOrPut(i.file) { ArrayList(1) } += LiveSource(l.id, t)
            if (l.enabled) own += t
        }
        // (Several can share a picture: those of the library it was picked from first, then its icon for this very app.)
        fun picked(t: String, file: String?, from: (String) -> Boolean): LiveSource? =
            file?.let(byFile::get)?.minByOrNull { (if (from(it.lib)) 0 else 2) + if (it.target == t) 0 else 1 }
        if (color) {
            // (A colour rule keeps its library's name only.)
            val names = c.libraries.associate { it.id to it.name }
            for ((t, rule) in c.colorRules) picked(t, rule.file) { names[it] == rule.label }?.let { out[t] = it }
        } else {
            for ((t, rule) in c.rules) {
                if (rule.kind != moe.shiomi.hometint.core.Rules.Kind.FILE || rule.origin?.kind != Origin.KIND_LIBRARY) continue
                picked(t, rule.arg) { it == rule.origin.library }?.let { out[t] = it }
            }
        }
        // (Not for an app whose own rule gives it another icon.)
        fun ruled(t: String) = if (color) t in c.colorRules else Store.ownMonet(c, t)
        for (s in Store.standIns(c, null, color, own)) {
            val t = s.icon.target ?: continue
            if (s.target !in out && !ruled(s.target)) out[s.target] = LiveSource(s.lib.id, t)
        }
        return out
    }

    /** For each app, the library its colour icon comes from, as Store.colorMap picks it (apps set one by one have none). */
    internal fun colorOwners(c: Config): Map<String, String> {
        val out = HashMap<String, String>()
        for (lib in c.libraries) {
            if (!lib.enabled || lib.color == 0) continue
            for (icon in Store.libraryIcons(lib.id)) {
                if (!icon.color) continue
                val t = icon.target ?: continue
                if (t in c.colorRules || t.substringBefore('/') in c.colorRules) continue
                out.putIfAbsent(t, lib.id)
            }
        }
        for (s in Store.standIns(c, null, true, out.keys + c.colorRules.keys)) out.putIfAbsent(s.target, s.lib.id)
        return out
    }

    /**
     * A library icon for an app not on this phone, or for an entry point of one here: its target, file, name, kind, the
     * package's known [entryPoints], and for a colour icon whether the library's are [cut] to the icon shape.
     */
    private class Outside(val target: String, val file: String, val name: String, val color: Boolean, val entryPoints: List<String>, val cut: Boolean)

    /**
     * The applied libraries' icons for apps not [installed], the first library giving an app its icon as for apps here:
     * with [Style.MONET] Monet icons (when libraries are a source of them) and colour icons for apps without one, else
     * colour icons; entry-point targets first (a package's icon then goes to its other entry points). A package's entry
     * points come from the [extras] of the library its icon comes from, else of any library.
     */
    private fun outsideIcons(c: Config, installed: Set<String>, style: Style, extras: Map<String, PackExtras>): List<Outside> {
        val anyEntryPoints = HashMap<String, List<String>>()
        for (x in extras.values) for ((p, acts) in x.components) anyEntryPoints.putIfAbsent(p, acts)
        val monoOn = style == Style.MONET && c.chain.any { it.stage == moe.shiomi.hometint.core.Rules.Stage.LIBRARY && it.enabled }
        val mono = LinkedHashMap<String, Outside>()
        val color = LinkedHashMap<String, Outside>()
        for (lib in c.libraries) {
            if (!lib.enabled) continue
            val own = extras[lib.id]?.components.orEmpty()
            for (icon in Store.libraryIcons(lib.id)) {
                val t = icon.target ?: continue
                // (A borrowed icon's copy is for a rule of an app here only.)
                if (icon.source != null) continue
                val pkg = t.substringBefore('/')
                // (An app here: only its icons for one entry point, which may be one this phone hasn't.)
                if (pkg in installed && '/' !in t) continue
                val o = Outside(t, icon.file, icon.name.ifEmpty { pkg }, icon.color, own[pkg] ?: anyEntryPoints[pkg].orEmpty(),
                    icon.color && lib.shape == ColorShape.SYSTEM)
                if (icon.color) color.putIfAbsent(t, o) else if (monoOn) mono.putIfAbsent(t, o)
            }
        }
        val chosen = if (style == Style.MONET) mono.values + color.values.filter { it.target !in mono } else color.values.toList()
        return chosen.sortedBy { '/' !in it.target }
    }

    /** Whether Store.colorMap's value [v] ("file:shape[:dark]") is an icon cut to the system's icon shape. */
    internal fun cutValue(v: String): Boolean = v.split(':').getOrNull(1) == ColorShape.SYSTEM.id

    /**
     * App [e]'s glyph as a Monet pack holds it (the same every day: Resolver.resolveFixed) and where it is from; null
     * without one.
     */
    internal fun fixedGlyph(ctx: Context, e: AppEntry, rules: moe.shiomi.hometint.core.Rules): Pair<ByteArray, Resolver.Source>? {
        val res = runCatching { Resolver.resolveFixed(ctx, e.component, e.info, rules, Store.localFiles) }.getOrNull()
        return res?.glyph?.let { g -> runCatching { Glyphs.render(g, glyphSide(g)) }.getOrNull()?.let { it to res.source } }
    }

    /** What PackState keeps of glyph [mask]: the app's own when it is from its icon or the system's redraw of it. */
    internal fun glyphMark(mask: ByteArray, source: Resolver.Source): String = PackState.mark(sha(mask), own = source in OWN)

    /** What colour pack [r] made from [c] draws for apps it has no icon for: its library's fallback, else the first applied library's that has one. */
    internal fun fallbackOf(c: Config, r: Record, extras: Map<String, PackExtras>): PackExtras.Fallback? = if (r.style != Style.COLOR) null
    else (r.library?.let { extras[it] } ?: c.libraries.firstNotNullOfOrNull { l -> extras[l.id]?.takeIf { l.color > 0 && it.fallback != null } })?.fallback

    /** What PackState keeps of an app's own icon drawn into a pack ([png]: OwnIcons.of). */
    internal fun ownMark(png: ByteArray): String = PackState.mark(sha(png), own = true)

    /** How the names of apps' own icons begin after "ht_" (OwnIcon.DRAWABLE). */
    private val OWN_ICON = moe.shiomi.hometint.core.OwnIcon.DRAWABLE.removePrefix("ht_")

    /** In a pack with apps' own icons, which isn't passed on (IconPackExport.shareFile). */
    internal const val FOR_HERE = "hometint_for_here"

    /** What PackState keeps of a colour icon ([value]: as Store.colorMap says it); [own]: see PackState.mark. */
    internal fun colorMark(value: String, own: Boolean = false): String = PackState.mark(sha(value.toByteArray()), own)

    /** Colour file [file] as Store.colorMap says it: [cut] to the icon shape or not, with its picture for dark mode ([dark]). */
    internal fun colorValue(file: String, cut: Boolean, dark: String?): String =
        listOfNotNull(file, (if (cut) ColorShape.SYSTEM else ColorShape.KEEP).id, dark).joinToString(":")

    /**
     * PackState.others: the marks of the icons for apps not here ([values]: entry point -> colorValue) that are in the
     * assets copy of the icon map (its entry points: [listed]), which ColorOS and vivo read. Without the packages that
     * would come out otherwise with the app here, for which the pack is made again: those with [more] to them, and
     * those with several icons, as which one is the package's own depends on the entry points here (mainFirst).
     */
    internal fun outsideMarks(values: Map<String, String>, listed: List<String>, more: Set<String>): Map<String, String> {
        val icons = HashMap<String, MutableSet<String>>()
        for ((t, value) in values) icons.getOrPut(t.substringBefore('/')) { HashSet() } += value
        val out = LinkedHashMap<String, String>()
        for (t in listed) {
            val value = values[t] ?: continue
            val pkg = t.substringBefore('/')
            if (pkg !in more && icons.getValue(pkg).size == 1) out[t] = colorMark(value)
        }
        return out
    }

    private val OWN = setOf(Resolver.Source.NATIVE, Resolver.Source.SYSTEM, Resolver.Source.GENERATED)

    /** A picture that fills the icon shape: the colour [behind] it, and the [picture] (null: the one it was made of, as it is). */
    private class Filled(val behind: Int, val picture: ByteArray?)

    /**
     * Colour icon [bytes] as the icon shape shows it (as HomeTint's previews: IconRender.cutToShape): its opaque part, what
     * is clear in it filled in the colours along its edge. Null when it can't be read. Kept in [folder] (of the build) by
     * its content, for the build's threads to make them ahead.
     */
    private fun filled(folder: File, bytes: ByteArray): Filled? = runCatching {
        val kept = File(folder.apply { mkdirs() }, sha(bytes))
        if (!kept.isFile) {
            val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val square = moe.shiomi.hometint.core.IconRender.opaqueSquare(b)
            val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            val full = b.width == b.height && px.all { it ushr 24 == 0xFF }
            val tmp = File.createTempFile("fill", null, folder)
            tmp.outputStream().use { out ->
                out.write(java.nio.ByteBuffer.allocate(4).putInt(moe.shiomi.hometint.core.IconRender.edgeColor(b, square)).array())
                if (!full) out.write(Store.png(moe.shiomi.hometint.core.IconRender.whole(b, square)))
            }
            check(tmp.renameTo(kept) || kept.isFile) { "picture not kept" }
        }
        val data = kept.readBytes()
        Filled(java.nio.ByteBuffer.wrap(data).getInt(), data.copyOfRange(4, data.size).takeIf { it.isNotEmpty() })
    }.getOrNull()

    /**
     * The side to render an app's resolved glyph [g] at: a picture's own (a library's mask, a rule's file), so its
     * pixels stay as they are; else (a vector, a glyph inset to the icon size setting) the usual canvas.
     */
    private fun glyphSide(g: android.graphics.drawable.Drawable): Int =
        (g as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { maxOf(it.width, it.height) }
            ?.takeIf { it in MIN_GLYPH_SIDE..moe.shiomi.hometint.core.Keys.MASK_MAX } ?: moe.shiomi.hometint.core.MonoGenerator.CANVAS

    /** Monet icon [mask] at glyph size [scale], as the resolver places a library's (an inset of (1 - scale) / 2). */
    private fun scaledMask(ctx: Context, mask: ByteArray, scale: Float): ByteArray? = runCatching {
        val b = android.graphics.BitmapFactory.decodeByteArray(mask, 0, mask.size) ?: return null
        Glyphs.render(android.graphics.drawable.InsetDrawable(b.toDrawable(ctx.resources), (1f - scale) / 2f))
    }.getOrNull()

    /**
     * [files]' pictures ([kinds]: path -> kind) through Store.smallest on every core (cached); one that fails as it was.
     * [working] is called on the way; what it throws ends it.
     */
    private fun shrink(files: SpooledFiles, kinds: Map<String, Char>, working: () -> Unit) {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
        try {
            // (Each reads its picture and puts it back itself, so only the ones being worked on are in memory.)
            val jobs = kinds.map { (path, kind) ->
                pool.submit {
                    files[path]?.let { bytes -> Store.smallest(bytes, kind).let { if (it !== bytes) files[path] = it } }
                }
            }
            jobs.forEachIndexed { n, job ->
                if (n % 10 == 0) working()
                bestEffort { job.get() }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * The pack's own files as an Android project's sources: icons and other files under app/src/main/res-pack, named
     * as the table names them (a file name is a resource's name there), its values per language and theme, its
     * manifest, the text icon map. References are written by name: the pack's and the template's from [table], the
     * framework's from the system.
     */
    private fun sources(
        ctx: Context, project: Project, pkg: String, table: ResTable, files: Map<String, ByteArray>,
        docs: Map<String, Axml.Document>, manifest: Axml.Document, appfilter: String, asset: ByteArray?,
        ninePatches: Map<String, ByteArray>,
    ) {
        val names: (Int) -> String? = { id ->
            if (id ushr 24 == 0x01) runCatching { ctx.resources.getResourceName(id) }.getOrNull() else table.name(id)
        }
        val res = "app/src/main/res-pack/"
        val added = table.added()
        for (a in added) if (a.isFile) {
            val path = a.string ?: continue
            // (Not the path's folder: a picture for dark mode may share its file with one for both modes.)
            val dir = listOf(a.type, a.config.qualifiers).filter { it.isNotEmpty() }.joinToString("-")
            // (A nine-patch as its source, which aapt2 compiles to the same picture and chunk.)
            ninePatches[path]?.let { project.files[res + dir + "/" + a.name + ".9.png"] = it; continue }
            project.files[res + dir + "/" + a.name + "." + path.substringAfterLast('.')] =
                docs[path]?.toText(names)?.toByteArray() ?: files.getValue(path)
        }
        for ((dir, text) in ResText.values(added, names)) project.files["$res$dir/values.xml"] = text.toByteArray()
        // (The launcher entry the page switches is "<its package>.Launcher": named after the build's applicationId, so
        // it stays that if the author changes the package.)
        val source = Manifests.projectText(manifest, names)
            .replace("android:name=\"$pkg.Launcher\"", "android:name=\"\${applicationId}.Launcher\"")
        check("\${applicationId}.Launcher" in source) { "no launcher entry" }
        project.files["app/src/main/AndroidManifest.xml"] = source.toByteArray()
        project.files["app/src/main/assets/appfilter.xml"] = appfilter.toByteArray()
        asset?.let { project.files["app/src/main/assets/" + IconPacks.HOMETINT_ASSET] = it }
    }

    /**
     * The template APK out of HomeTint's assets, once per install of HomeTint (it is stored compressed in the APK, so it
     * can't be read in place); earlier installs' copies go. (Per install, not per version: a build installed over
     * another of the same version has its own template, which the guard checks packs against.)
     */
    @Synchronized
    internal fun template(ctx: Context): File {
        val dir = File(ctx.cacheDir, "iconpack-template").apply { mkdirs() }
        val installed = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val file = File(dir, "${moe.shiomi.hometint.BuildConfig.VERSION_CODE}-$installed.apk")
        if (file.isFile && file.length() > 0) return file
        dir.listFiles()?.forEach { it.delete() }
        val tmp = File(dir, "${file.name}.tmp")
        ctx.assets.open(TEMPLATE).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        check(tmp.renameTo(file)) { "template not saved" }
        return file
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    /**
     * Four icons in a 2 x 2 grid on the 108 dp canvas, inside the circle every launcher shape keeps (a square of 42 % of
     * the canvas, each icon filling most of its cell): [glyphs] are cut to their shapes first.
     */
    private fun grid(images: List<ByteArray>, glyphs: Boolean): ByteArray {
        val size = moe.shiomi.hometint.core.MonoGenerator.CANVAS
        val out = androidx.core.graphics.createBitmap(size, size)
        val canvas = android.graphics.Canvas(out)
        val side = size * 0.42f
        val cell = side / 2
        val origin = (size - side) / 2
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)
        images.take(4).forEachIndexed { i, bytes ->
            val b = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@forEachIndexed
            val box = if (glyphs) shapeOf(b) else android.graphics.Rect(0, 0, b.width, b.height)
            if (box.isEmpty) return@forEachIndexed
            val k = cell * (if (glyphs) 0.8f else 0.9f) / maxOf(box.width(), box.height())
            val w = box.width() * k
            val h = box.height() * k
            val cx = origin + (i % 2) * cell + cell / 2
            val cy = origin + (i / 2) * cell + cell / 2
            canvas.drawBitmap(b, box, android.graphics.RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), paint)
        }
        return Store.png(out)
    }

    /** The part of [b] that isn't see-through. */
    private fun shapeOf(b: android.graphics.Bitmap): android.graphics.Rect {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        var l = b.width; var t = b.height; var r = -1; var btm = -1
        for (y in 0 until b.height) for (x in 0 until b.width) {
            if ((px[y * b.width + x] ushr 24) > 16) {
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > btm) btm = y
            }
        }
        return if (r < l) android.graphics.Rect() else android.graphics.Rect(l, t, r + 1, btm + 1)
    }

    /** [png] as a white shape with its alpha (a monochrome layer). */
    private fun tintedWhite(png: ByteArray): ByteArray {
        val b = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
        val out = androidx.core.graphics.createBitmap(b.width, b.height)
        val p = android.graphics.Paint().apply { colorFilter = android.graphics.PorterDuffColorFilter(0xFFFFFFFF.toInt(), android.graphics.PorterDuff.Mode.SRC_IN) }
        android.graphics.Canvas(out).drawBitmap(b, 0f, 0f, p)
        return Store.png(out)
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

}
