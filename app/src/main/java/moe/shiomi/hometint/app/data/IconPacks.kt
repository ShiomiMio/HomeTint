// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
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

    @SuppressLint("DiscouragedApi")
    @WorkerThread
    fun meta(ctx: Context, pkg: String): Meta? = runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageInfo(pkg, 0)
        val res = pm.getResourcesForApplication(pkg)
        fun string(vararg names: String): String? = string(res, pkg, *names)
        val known = KNOWN[pkg]
        Meta(
            name = Safe.text(pi.applicationInfo?.loadLabel(pm)?.toString(), LibraryRef.NAME_MAX),
            version = Safe.text(pi.versionName, LibraryRef.VERSION_MAX),
            versionCode = pi.longVersionCode,
            author = Safe.text(string("theme_author", "authorName", "developer_name") ?: known?.author, LibraryRef.AUTHOR_MAX),
            // (Dashboards' "about" text is HTML; the short description is plain.)
            description = Safe.text(string("theme_description"), LibraryRef.DESCRIPTION_MAX, multiline = true),
            homepage = Safe.https(string("authorLink", "developer_link")) ?: known?.homepage,
            license = known?.license.orEmpty(),
            mono = known != null || res.getIdentifier(THEMED_MAP, "xml", pkg) != 0,
        )
    }.getOrNull()

    /** The first of string resources [names] pack [pkg] has with some text in it. */
    @SuppressLint("DiscouragedApi")
    private fun string(res: Resources, pkg: String, vararg names: String): String? = names.firstNotNullOfOrNull { n ->
        val id = res.getIdentifier(n, "string", pkg)
        if (id == 0) null else runCatching { res.getString(id) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * An icon pack in an APK file, read as it is without installing it: nothing of it runs, only its resources are read
     * ([res]); [name], [version], [author] and [description] as [meta] gives them for an installed pack.
     */
    class Archive(val pkg: String, val name: String, val version: String, val author: String, val description: String, val res: Resources)

    /** The app in APK [apk], read without installing it; null when it isn't one the system can read. */
    @WorkerThread
    fun archive(ctx: Context, apk: java.io.File): Archive? = runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(apk.path, 0) ?: return@runCatching null
        val ai = pi.applicationInfo ?: return@runCatching null
        // (Where its resources are: the system looks there only for installed apps otherwise.)
        ai.sourceDir = apk.path
        ai.publicSourceDir = apk.path
        val res = pm.getResourcesForApplication(ai)
        val pkg = pi.packageName
        Archive(
            pkg,
            Safe.text(runCatching { ai.loadLabel(pm).toString() }.getOrNull(), LibraryRef.NAME_MAX).ifEmpty { pkg },
            Safe.text(pi.versionName, LibraryRef.VERSION_MAX),
            Safe.text(string(res, pkg, "theme_author", "authorName", "developer_name") ?: KNOWN[pkg]?.author, LibraryRef.AUTHOR_MAX),
            Safe.text(string(res, pkg, "theme_description"), LibraryRef.DESCRIPTION_MAX, multiline = true),
            res,
        )
    }.getOrNull()

    /** The themed-icon map (Android 12's Pixel format, which Lawnicons ships): package -> monochrome drawable. */
    private const val THEMED_MAP = "grayscale_icon_map"

    /** One entry of a pack's themed-icon map: [drawable] is a resource id in the pack. */
    data class Themed(val pkg: String, val drawable: Int, val name: String?)

    @SuppressLint("DiscouragedApi")
    @WorkerThread
    fun themed(ctx: Context, pkg: String): List<Themed> = runCatching {
        val res = ctx.packageManager.getResourcesForApplication(pkg)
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
        ctx.packageManager.getResourcesForApplication(pkg).getDrawable(id, null)
    }.getOrNull()

    @WorkerThread
    fun items(ctx: Context, pkg: String): List<Item> = items(ctx.packageManager.getResourcesForApplication(pkg), pkg)

    /** The icons of pack [pkg] whose resources are [res] (installed or an [Archive]). */
    @WorkerThread
    fun items(res: Resources, pkg: String): List<Item> {
        val byDrawable = LinkedHashMap<String, MutableList<String>>()
        val names = HashMap<String, String>()
        parse(res, pkg) { component, drawable, name ->
            byDrawable.getOrPut(drawable) { mutableListOf() } += component
            if (name != null) names.putIfAbsent(drawable, name)
        }
        return byDrawable.map { Item(it.key, it.value, names[it.key]) }
    }

    @SuppressLint("DiscouragedApi")
    private fun parse(res: Resources, pkg: String, item: (String, String, String?) -> Unit) {
        val xmlId = res.getIdentifier("appfilter", "xml", pkg)
        // Closed after reading (the resource parser and the asset stream hold native resources).
        if (xmlId != 0) {
            res.getXml(xmlId).use { read(it, item) }
        } else {
            res.assets.open("appfilter.xml").use { input ->
                read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) }, item)
            }
        }
    }

    private fun read(parser: XmlPullParser, item: (String, String, String?) -> Unit) {
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                val component = parser.getAttributeValue(null, "component")
                val drawable = parser.getAttributeValue(null, "drawable")
                val name = parser.getAttributeValue(null, "name")?.let { Safe.text(it, 120) }?.ifEmpty { null }
                if (component != null && !drawable.isNullOrEmpty()) item(component, drawable, name)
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
        drawable(ctx.packageManager.getResourcesForApplication(pkg), pkg, name)
    }.getOrNull()

    /** Drawable [name] of pack [pkg] whose resources are [res] (installed or an [Archive]). */
    @SuppressLint("DiscouragedApi", "UseCompatLoadingForDrawables")
    fun drawable(res: Resources, pkg: String, name: String): Drawable? = runCatching {
        val id = res.getIdentifier(name, "drawable", pkg)
        if (id == 0) null else res.getDrawable(id, null)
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
        val label = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString() }.getOrDefault(pkg)
        ColorRule(Store.saveColor(Store.png(b)), shape, "pack", label)
    }.getOrNull()
}
