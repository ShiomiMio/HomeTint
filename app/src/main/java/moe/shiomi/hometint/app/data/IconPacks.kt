// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.TypedValue
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.Rules
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import moe.shiomi.hometint.format.Safe

/** Icon packs (ADW / Nova format), installed or in an APK file: appfilter.xml maps components to drawables. */
object IconPacks {
    data class Pack(val pkg: String, val label: String)
    /** One drawable and the components it is for; [name]: the app name some packs (Lawnicons) give with it. */
    data class Item(val drawable: String, val components: List<String>, val name: String? = null)

    private val ACTIONS = listOf(
        Intent("org.adw.launcher.THEMES"),
        Intent("org.adw.ActivityStarter.THEMES"),
        Intent("com.novalauncher.THEME"),
        Intent("com.gau.go.launcherex.theme"),
        Intent("com.dlto.atom.launcher.THEME"),
        Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"),
        Intent(Intent.ACTION_MAIN).addCategory("com.teslacoilsw.launcher.THEME"),
        // Themed-icon sources (Lawnchair's filter; Lawnicons answers it, as some packs that only map glyphs do).
        Intent("app.lawnchair.icons.THEMED_ICON"),
    )

    @WorkerThread
    fun list(ctx: Context): List<Pack> {
        val pm = ctx.packageManager
        val seen = LinkedHashMap<String, Pack>()
        for (intent in ACTIONS) {
            for (ri in pm.queryIntentActivities(intent, 0)) {
                val pkg = ri.activityInfo.packageName
                // (HomeTint's own exported packs hold its icons already, whatever their names.)
                if (ri.activityInfo.name == IconPackExport.ACTIVITY || ri.activityInfo.name == IconPackExport.DIALOG_ACTIVITY) continue
                if (pkg !in seen) seen[pkg] = Pack(pkg, ri.activityInfo.applicationInfo.loadLabel(pm).toString())
            }
        }
        return seen.values.sortedBy { it.label.lowercase() }
    }

    /**
     * What a pack says about itself, read without running anything of it: its name and version from the system, its
     * author, description and homepage from the strings icon-pack dashboards (CandyBar and the packs built on it, e.g.
     * Arcticons) keep them in, and for the open-source libraries HomeTint knows, their licence (which no pack declares).
     * [mono]: its icons are monochrome glyphs, used as Monet icons as they are.
     */
    data class Meta(
        val name: String,
        val version: String,
        val versionCode: Long,
        val author: String,
        val description: String,
        val homepage: String?,
        val license: String,
        val mono: Boolean,
    )

    private class Known(val author: String?, val license: String, val homepage: String)

    /** Open-source icon libraries (their sources say so; checked 2026-11): author when the pack doesn't name one. */
    private val KNOWN: Map<String, Known> = buildMap {
        val lawnicons = Known("Lawnchair Team", "Apache-2.0", "https://github.com/LawnchairLauncher/lawnicons")
        put("app.lawnchair.lawnicons", lawnicons)
        put("app.lawnchair.lawnicons.play", lawnicons)
        val arcticons = Known(null, "CC BY-SA 4.0", "https://www.arcticons.com/")
        listOf("", ".light", ".you", ".you.play", ".daynight").forEach { put("com.donnnno.arcticons$it", arcticons) }
        put("org.baitmooth.snow", Known(null, "GPL-3.0", "https://github.com/baitmooth/snow"))
        put("org.xphnx.ameixamonochrome", Known(null, "GPL-3.0", "https://gitlab.com/xphnx/ameixa"))
    }

    @WorkerThread
    fun meta(ctx: Context, pkg: String): Meta? = opened[pkg]?.meta ?: runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageInfo(pkg, 0)
        metaOf(pm, pi, pi.applicationInfo, pm.getResourcesForApplication(pkg))
    }.getOrNull()

    /** What package [pi] (app [ai], resources [res]) says about itself, installed or in a file. */
    @SuppressLint("DiscouragedApi")
    private fun metaOf(pm: PackageManager, pi: PackageInfo, ai: ApplicationInfo?, res: Resources): Meta {
        val pkg = pi.packageName
        fun string(vararg names: String): String? = string(res, pkg, *names)
        val known = KNOWN[pkg]
        return Meta(
            name = Safe.text(runCatching { ai?.loadLabel(pm)?.toString() }.getOrNull(), LibraryRef.NAME_MAX),
            version = Safe.text(pi.versionName, LibraryRef.VERSION_MAX),
            versionCode = pi.longVersionCode,
            author = Safe.text(string("theme_author", "authorName", "developer_name") ?: known?.author, LibraryRef.AUTHOR_MAX),
            // (Dashboards' "about" text is HTML; the short description is plain.)
            description = Safe.text(string("theme_description"), LibraryRef.DESCRIPTION_MAX, multiline = true),
            homepage = Safe.https(string("authorLink", "developer_link")) ?: known?.homepage,
            license = known?.license.orEmpty(),
            mono = known != null || res.getIdentifier(THEMED_MAP, "xml", pkg) != 0,
        )
    }

    /** The first of string resources [names] pack [pkg] has with some text in it. */
    @SuppressLint("DiscouragedApi")
    private fun string(res: Resources, pkg: String, vararg names: String): String? = names.firstNotNullOfOrNull { n ->
        val id = res.getIdentifier(n, "string", pkg)
        if (id == 0) null else runCatching { res.getString(id) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * An icon pack in APK file [file], read as it is without installing it: nothing of it runs, only its resources are
     * read ([res]); [meta] as for an installed pack, its name the package when it has no label.
     */
    class Archive(val pkg: String, val meta: Meta, val res: Resources, val file: File) {
        val name get() = meta.name.ifEmpty { pkg }
        val version get() = meta.version
        val author get() = meta.author
        val description get() = meta.description
    }

    /** Most entries an APK file read here may have. */
    private const val MAX_ENTRIES = 200_000

    /** Most bytes its resource table, and each XML file in it (manifest, icon map), may unpack to. */
    private const val MAX_TABLE_BYTES = 128L shl 20
    private const val MAX_XML_BYTES = 16L shl 20

    /**
     * Whether APK [apk] can be handed to the system to read: what its zip directory says the system would unpack (the
     * manifest, the resource table, XML) is within bounds, so a crafted file can't make the app run out of memory.
     */
    private fun withinBounds(apk: File): Boolean = runCatching {
        java.util.zip.ZipFile(apk).use { z ->
            if (z.size() > MAX_ENTRIES) return@use false
            for (e in z.entries()) {
                val limit = when {
                    e.name == "resources.arsc" -> MAX_TABLE_BYTES
                    e.name.endsWith(".xml", ignoreCase = true) -> MAX_XML_BYTES
                    else -> continue
                }
                if (e.size !in 0..limit) return@use false
            }
            true
        }
    }.getOrDefault(false)

    /** The app in APK [apk], read without installing it; null when it isn't one the system can read. */
    @WorkerThread
    fun archive(ctx: Context, apk: File): Archive? = runCatching {
        if (!withinBounds(apk)) return@runCatching null
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(apk.path, 0) ?: return@runCatching null
        val ai = pi.applicationInfo ?: return@runCatching null
        // (Where its resources are: the system looks there only for installed apps otherwise.)
        ai.sourceDir = apk.path
        ai.publicSourceDir = apk.path
        val res = pm.getResourcesForApplication(ai)
        if (!Safe.isPackage(pi.packageName)) return@runCatching null
        Archive(pi.packageName, metaOf(pm, pi, ai, res), res, apk)
    }.getOrNull()

    // ---- packs opened from APK files -------------------------------------------------------------------------------

    /** The file is not an icon pack the system can read (no icons mapped to apps). */
    class NotPackException : IOException("not an icon pack")

    /**
     * Icon packs opened from APK files ([open]), by package: read as if installed (meta, items, drawables) for as long
     * as the app runs, since a library is made from one in the background; a newer file of a package replaces it.
     */
    private val opened = ConcurrentHashMap<String, Archive>()

    /** The pack opened from a file for package [pkg], if one is. */
    fun opened(pkg: String?): Archive? = pkg?.let { opened[it] }

    private fun openedDir(ctx: Context) = File(ctx.cacheDir, "packs").apply { mkdirs() }

    /**
     * Opens the icon pack in [uri] (copied into the cache, nothing installed): read as if installed from now on.
     * [NotPackException] when it isn't one; [Libraries.TooLargeException] past [Convert.MAX_BYTES].
     */
    @WorkerThread
    fun open(ctx: Context, uri: Uri): Archive {
        val dir = openedDir(ctx)
        val file = File(dir, "pack-" + System.nanoTime() + ".apk")
        try {
            Convert.copy(ctx, uri, file)
            return open(ctx, file) ?: throw NotPackException()
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    /**
     * Opens the icon pack in file [file] of the cache (again, after the app was restarted) unless it is open; null when
     * it isn't an icon pack or is gone.
     */
    @WorkerThread
    @Synchronized
    fun open(ctx: Context, file: File): Archive? {
        opened.values.firstOrNull { it.file == file }?.let { return it }
        if (!file.isFile || file.parentFile != openedDir(ctx)) return null
        val a = archive(ctx, file)?.takeIf { a -> runCatching { items(a.res, a.pkg) }.getOrDefault(emptyList()).isNotEmpty() } ?: return null
        opened[a.pkg] = a
        // (The copies nothing reads any more: a replaced file of the same pack, and those of an earlier run.)
        val kept = opened.values.mapTo(HashSet()) { it.file }
        openedDir(ctx).listFiles()?.forEach { if (it !in kept) it.delete() }
        return a
    }

    /**
     * Stops reading pack [a] from the file it was opened from (the installed app's again, if it is installed), unless
     * its package was opened from another file since.
     */
    fun close(a: Archive) {
        if (opened.remove(a.pkg, a)) a.file.delete()
    }

    /** Pack [pkg]'s resources: the file it was opened from, else the installed app's. */
    private fun resources(ctx: Context, pkg: String): Resources = opened[pkg]?.res ?: ctx.packageManager.getResourcesForApplication(pkg)

    /** The themed-icon map (Android 12's Pixel format, which Lawnicons ships): package -> monochrome drawable. */
    private const val THEMED_MAP = "grayscale_icon_map"

    /** One entry of a pack's themed-icon map: [drawable] is a resource id in the pack. */
    data class Themed(val pkg: String, val drawable: Int, val name: String?)

    @SuppressLint("DiscouragedApi")
    @WorkerThread
    fun themed(ctx: Context, pkg: String): List<Themed> = runCatching {
        val res = resources(ctx, pkg)
        val id = res.getIdentifier(THEMED_MAP, "xml", pkg)
        if (id == 0) return emptyList()
        val out = ArrayList<Themed>()
        res.getXml(id).use { p ->
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "icon") {
                    val app = p.getAttributeValue(null, "package")
                    val d = p.getAttributeResourceValue(null, "drawable", 0)
                    if (d != 0 && Safe.isPackage(app)) out += Themed(app, d, p.getAttributeValue(null, "name")?.let { Safe.text(it, 120) })
                }
                ev = p.next()
            }
        }
        out
    }.getOrElse { emptyList() }

    /** Drawable [id] of pack [pkg]. */
    @SuppressLint("UseCompatLoadingForDrawables")
    fun drawable(ctx: Context, pkg: String, id: Int): Drawable? = runCatching {
        resources(ctx, pkg).let { res -> if (fits(res, id)) res.getDrawable(id, null) else null }
    }.getOrNull()

    @WorkerThread
    fun items(ctx: Context, pkg: String): List<Item> = items(resources(ctx, pkg), pkg)

    /** Pack [pkg]'s icons and what it draws for apps it has no icon for, read in one go. */
    @WorkerThread
    fun contents(ctx: Context, pkg: String): Contents = contents(resources(ctx, pkg), pkg)

    /**
     * A pack's icon map: its [items], its [fallback] for apps it has no icon for (null when it has none), and its
     * [calendars] (each an item whose "drawable" is the prefix of its 31 day drawables, launchers adding the day).
     */
    class Contents(val items: List<Item>, val fallback: Fallback?, val calendars: List<Item> = emptyList())

    /** A `<calendar component="…" prefix="…"/>` entry ([attrs] in order) as an item named by its prefix; null if invalid. */
    internal fun calendarOf(attrs: List<Pair<String, String>>): Item? {
        val component = attrs.firstOrNull { it.first == "component" }?.second ?: return null
        val prefix = attrs.firstOrNull { it.first == "prefix" }?.second?.trim() ?: return null
        return if (Fallback.isDrawableName(prefix)) Item(prefix, listOf(component)) else null
    }

    /**
     * Every entry point [items] name, by package (".Act" made full, invalid ones left out; an entry naming a package
     * alone names none), at most [max] in all.
     */
    fun entryPoints(items: List<Item>, max: Int = PackExtras.MAX_COMPONENTS): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        var n = 0
        for (item in items) for (c in item.components) {
            val t = Safe.target(c.trim().removePrefix("ComponentInfo{").removeSuffix("}")) ?: continue
            if ('/' !in t) continue
            val list = out.getOrPut(t.substringBefore('/')) { ArrayList(1) }
            val act = t.substringAfter('/')
            if (act !in list) {
                list += act
                if (++n >= max) return out
            }
        }
        return out
    }

    private const val MAX_CALENDARS = 256

    /** Most components read from a pack's icon map (the largest packs map a few tens of thousands). */
    private const val MAX_COMPONENTS = 200_000

    private class Enough : RuntimeException()

    /** The icons of pack [pkg] whose resources are [res] (installed or an [Archive]). */
    @WorkerThread
    fun items(res: Resources, pkg: String): List<Item> = contents(res, pkg).items

    /** [contents] of pack [pkg] whose resources are [res]. */
    @WorkerThread
    fun contents(res: Resources, pkg: String): Contents {
        val byDrawable = LinkedHashMap<String, MutableList<String>>()
        val names = HashMap<String, String>()
        val fallback = Fallback.Reader()
        val calendars = ArrayList<Item>()
        var count = 0
        try {
            parse(res, pkg, { tag, attrs ->
                if (tag == "calendar") calendarOf(attrs)?.let { if (calendars.size < MAX_CALENDARS) calendars += it } else fallback.tag(tag, attrs)
            }) { component, drawable, name ->
                byDrawable.getOrPut(drawable) { mutableListOf() } += component
                if (name != null) names.putIfAbsent(drawable, name)
                if (++count >= MAX_COMPONENTS) throw Enough()
            }
        } catch (_: Enough) {
        }
        return Contents(byDrawable.map { Item(it.key, it.value, names[it.key]) }, fallback.result(), calendars)
    }

    /**
     * What a pack draws for an app it has no icon for, as launchers do (ADW's iconback, iconmask, iconupon and scale):
     * one of its back plates ([backs]), the app's own icon at [scale] with [mask]'s opaque parts cut out of it, and
     * [upon] on top. Drawable names.
     */
    data class Fallback(val backs: List<String>, val mask: String?, val upon: String?, val scale: Float) {
        /** Collects the fallback tags of an icon map ([tag]: a tag's name and its attributes, in order). */
        class Reader {
            private val backs = ArrayList<String>()
            private var mask: String? = null
            private var upon: String? = null
            private var scale = 1f

            fun tag(name: String, attrs: List<Pair<String, String>>) {
                // (Several back plates: img1, img2…; one mask and one picture on top: the first named counts.)
                fun images() = attrs.filter { it.first.startsWith("img") }.map { it.second }.filter { DRAWABLE_NAME.matches(it) }
                when (name) {
                    "iconback" -> images().forEach { if (it !in backs && backs.size < MAX_BACKS) backs += it }
                    "iconmask" -> if (mask == null) mask = images().firstOrNull()
                    "iconupon" -> if (upon == null) upon = images().firstOrNull()
                    "scale" -> attrs.firstOrNull { it.first == "factor" }?.second?.trim()?.toFloatOrNull()
                        ?.takeIf { it >= MIN_SCALE && it <= MAX_SCALE }?.let { scale = it }
                }
            }

            /** The fallback read, or null when the map has no back plate, mask or picture on top (a scale alone draws nothing). */
            fun result(): Fallback? = if (backs.isEmpty() && mask == null && upon == null) null else Fallback(backs.toList(), mask, upon, scale)
        }

        companion object {
            private val DRAWABLE_NAME = Regex("[A-Za-z0-9_]{1,200}")

            /** Whether [s] can be a drawable's name in a pack (letters, digits and underscores). */
            fun isDrawableName(s: String): Boolean = DRAWABLE_NAME.matches(s)
            private const val MAX_BACKS = moe.shiomi.hometint.format.LibraryZip.MAX_BACKS
            /** A scale under 1 % draws a dot (packs use about 0.5 to 1). */
            internal const val MIN_SCALE = moe.shiomi.hometint.format.LibraryZip.MIN_FALLBACK_SCALE
            private const val MAX_SCALE = moe.shiomi.hometint.format.LibraryZip.MAX_FALLBACK_SCALE

            /** Which of [count] back plates app [seed] gets: the same one every time. */
            fun backIndex(seed: String, count: Int): Int = Math.floorMod(seed.hashCode(), count)
        }
    }

    /**
     * A pack's icons by the package they are for. An app takes the icon named for its own entry point; else one named
     * for its package alone; else one named for another of its package's entry points, as launchers fall back (system
     * apps' entry points differ between ROMs and versions, while packs keep one name for each).
     */
    class Index(items: List<Item>) {
        private val byPkg = HashMap<String, MutableList<Pair<String, Item>>>()

        init {
            for (item in items) for (c in item.components) {
                val inner = c.trim().removePrefix("ComponentInfo{").removeSuffix("}")
                val pkg = inner.substringBefore('/')
                if (pkg.isEmpty()) continue
                byPkg.getOrPut(pkg) { ArrayList(1) } += inner.substringAfter('/', "") to item
            }
        }

        /** The icon for app [pkg] whose entry point is [act] (null: any of the package's), or null if the pack has none. */
        fun item(pkg: String, act: String?): Item? {
            val list = byPkg[pkg] ?: return null
            if (act != null) list.firstOrNull { (a, _) -> a == act || (a.startsWith(".") && pkg + a == act) }?.let { return it.second }
            return (list.firstOrNull { it.first.isEmpty() } ?: list.first()).second
        }
    }

    /**
     * App icon [icon] as pack [pkg] draws an app it has no icon for ([f]), [size] a side; [seed] (the app) picks one of
     * several back plates, the same one every time. Null when it can't be drawn.
     */
    @WorkerThread
    fun masked(ctx: Context, pkg: String, f: Fallback, icon: Drawable, size: Int, seed: String): Bitmap? = runCatching {
        val res = resources(ctx, pkg)
        val out = createBitmap(size, size)
        val canvas = Canvas(out)
        f.backs.takeIf { it.isNotEmpty() }?.let { drawable(res, pkg, it[Fallback.backIndex(seed, it.size)]) }?.let {
            it.setBounds(0, 0, size, size)
            it.draw(canvas)
        }
        // The app's icon on a layer of its own, so the mask cuts it alone, not the back plate.
        val layer = createBitmap(size, size)
        val lc = Canvas(layer)
        val side = (size * f.scale).toInt().coerceAtLeast(1)
        val at = (size - side) / 2
        icon.setBounds(at, at, at + side, at + side)
        icon.draw(lc)
        f.mask?.let { drawable(res, pkg, it) }?.let { m ->
            val mb = createBitmap(size, size)
            m.setBounds(0, 0, size, size)
            m.draw(Canvas(mb))
            lc.drawBitmap(mb, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
        }
        canvas.drawBitmap(layer, 0f, 0f, null)
        f.upon?.let { drawable(res, pkg, it) }?.let {
            it.setBounds(0, 0, size, size)
            it.draw(canvas)
        }
        out
    }.getOrNull()

    /**
     * Whether drawable [id] of a pack can be decoded: a picture at most [Libraries.MAX_IMAGE_SIDE] on a side (read from
     * its header), or a drawable in XML.
     */
    private fun fits(res: Resources, id: Int): Boolean {
        val v = TypedValue()
        res.getValue(id, v, true)
        val path = v.string?.toString() ?: return true
        if (path.endsWith(".xml", ignoreCase = true)) return true
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        res.openRawResource(id).use { BitmapFactory.decodeStream(it, null, o) }
        return o.outWidth in 1..Libraries.MAX_IMAGE_SIDE && o.outHeight in 1..Libraries.MAX_IMAGE_SIDE
    }

    @SuppressLint("DiscouragedApi")
    private fun parse(res: Resources, pkg: String, other: (String, List<Pair<String, String>>) -> Unit, item: (String, String, String?) -> Unit) {
        val xmlId = res.getIdentifier("appfilter", "xml", pkg)
        // Closed after reading (the resource parser and the asset stream hold native resources).
        if (xmlId != 0) {
            res.getXml(xmlId).use { read(it, other, item) }
        } else {
            res.assets.open("appfilter.xml").use { input ->
                read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) }, other, item)
            }
        }
    }

    /** Tags read from an icon map besides its items: the [Fallback]'s, and calendars ([calendarOf]). */
    private val FALLBACK_TAGS = setOf("iconback", "iconmask", "iconupon", "scale", "calendar")

    private fun read(parser: XmlPullParser, other: (String, List<Pair<String, String>>) -> Unit, item: (String, String, String?) -> Unit) {
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                val component = parser.getAttributeValue(null, "component")
                val drawable = parser.getAttributeValue(null, "drawable")
                val name = parser.getAttributeValue(null, "name")?.let { Safe.text(it, 120) }?.ifEmpty { null }
                if (component != null && !drawable.isNullOrEmpty()) item(component, drawable, name)
            } else if (ev == XmlPullParser.START_TAG && parser.name in FALLBACK_TAGS) {
                other(parser.name, (0 until minOf(parser.attributeCount, 64)).map { parser.getAttributeName(it) to parser.getAttributeValue(it) })
            }
            ev = parser.next()
        }
    }

    /** "ComponentInfo{pkg/act}" entries naming this app. */
    fun matches(item: Item, pkg: String, act: String?): Boolean = item.components.any {
        val inner = it.removePrefix("ComponentInfo{").removeSuffix("}")
        val p = inner.substringBefore('/')
        val a = inner.substringAfter('/', "")
        p == pkg && (act == null || a.isEmpty() || a == act || (a.startsWith(".") && pkg + a == act))
    }

    /**
     * The installed packs whose icons are monochrome glyphs (Lawnicons, Arcticons and other themed-icon sources), with
     * what they say about themselves, that no library here was converted from yet: what can be moved over to HomeTint.
     * (Not packs made with HomeTint, by either edition or an older version: their icons are HomeTint's already.)
     */
    @WorkerThread
    fun migratable(ctx: Context, converted: Set<String>): List<Pair<Pack, Meta>> =
        list(ctx).filter { it.pkg !in converted && !PackNames.isHomeTintPack(ctx, it.pkg) }
            .mapNotNull { p -> meta(ctx, p.pkg)?.takeIf { it.mono }?.let { p to it } }

    fun drawable(ctx: Context, pkg: String, name: String): Drawable? = runCatching {
        drawable(resources(ctx, pkg), pkg, name)
    }.getOrNull()

    /** Drawable [name] of pack [pkg] whose resources are [res] (installed or an [Archive]). */
    @SuppressLint("DiscouragedApi", "UseCompatLoadingForDrawables")
    fun drawable(res: Resources, pkg: String, name: String): Drawable? = runCatching {
        val id = res.getIdentifier(name, "drawable", pkg)
        if (id == 0 || !fits(res, id)) null else res.getDrawable(id, null)
    }.getOrNull()

    /** Size a pack drawable is drawn at to generate a Monet icon from (kept as the rule's source picture). */
    private const val SOURCE_SIZE = 256

    /** A Monet icon generated from drawable [name] of pack [pkg] ([mode]), as an app's rule; null if it can't be drawn. */
    @WorkerThread
    fun monetRule(ctx: Context, pkg: String, name: String, mode: GenMode, scale: Float): AppRule? = runCatching {
        val d = drawable(ctx, pkg, name) ?: return@runCatching null
        val b = createBitmap(SOURCE_SIZE, SOURCE_SIZE)
        d.setBounds(0, 0, SOURCE_SIZE, SOURCE_SIZE)
        d.draw(Canvas(b))
        MonoGenerator.fromBitmap(b, mode)?.let {
            AppRule(Rules.Kind.FILE, Store.saveMask(it), mode, scale, Origin(Origin.KIND_PACK, src = Store.saveSource(b), pack = pkg, name = name))
        }
    }.getOrNull()

    /** Drawable [name] of pack [pkg] as an app's colour icon, drawn at 512 px; null if it can't be drawn. */
    @WorkerThread
    fun colorRule(ctx: Context, pkg: String, name: String, shape: ColorShape): ColorRule? = runCatching {
        val d = drawable(ctx, pkg, name) ?: return@runCatching null
        val size = 512
        val b = createBitmap(size, size)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        val label = opened[pkg]?.name ?: runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString() }.getOrDefault(pkg)
        ColorRule(Store.saveColor(Store.png(b)), shape, "pack", label)
    }.getOrNull()
}
