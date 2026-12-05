// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.AdaptiveIconDrawable
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import moe.shiomi.hometint.format.Contacts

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

    internal val MONET_CATEGORIES = listOf(
        "org.icontheme.CHANGES_WITH_MATERIAL_YOU_COLORS", "org.icontheme.CHANGES_WITH_DARK_MODE", "org.icontheme.FALLBACK_TO_THEMED_ICON",
    )

    /** What Lawnchair lists themed-icon sources by (Lawnicons' filter). */
    internal const val THEMED_ICON_ACTION = "app.lawnchair.icons.THEMED_ICON"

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
        val base = prefix + pkg.lowercase(java.util.Locale.ROOT).map { if (it.isLetterOrDigit() && it.code < 128) it else '_' }.joinToString("") +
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
    internal const val GRAYSCALE_MAP = "grayscale_icon_map"

    /**
     * What a pack's Android project (IconPackProject) takes from its build: the pack's own files as source, by their
     * paths in the project.
     */
    internal class Project {
        val files = LinkedHashMap<String, ByteArray>()
    }

    /**
     * Builds pack [r] as a signed APK in the cache; returns it and the record with what it holds. With [project], the
     * APK is left unsigned (only checked) and the pack's own files go into [project] as source too. [config]: what it is
     * made from, when not IconPackExport.configFor (a library that was never added: Convert).
     */
    @WorkerThread
    fun build(ctx: Context, input: Record, progress: (Int) -> Unit, project: Project? = null, config: Config? = null): Pair<File, Record> {
        // (What it is made with; [input] is what is kept as its record.)
        var r = input
        val t0 = android.os.SystemClock.elapsedRealtime()
        // A folder of its own (another pack may be installing from its folder); folders left by a stopped build go.
        val root = File(ctx.cacheDir, "iconpack")
        val now = System.currentTimeMillis()
        root.listFiles()?.forEach { if (now - it.lastModified() > 3_600_000L) it.deleteRecursively() }
        val dir = File(root, "${r.pkg}-${r.versionCode}").apply {
            deleteRecursively()
            mkdirs()
        }
        // (A pack of one library: that library alone, and what the record leaves empty said as the library says it.)
        val c = config ?: configFor(r) ?: error(ctx.getString(R.string.pack_library_removed))
        val lib = r.library?.let { id -> c.libraries.firstOrNull { it.id == id } }
        if (lib != null) r = r.copy(
            author = r.author.ifEmpty { lib.author },
            description = r.description.ifEmpty { lib.description },
            homepage = r.homepage ?: lib.homepage,
            translations = r.translations.ifEmpty {
                lib.translations.mapNotNull { (tag, t) ->
                    LANGUAGES.firstOrNull { it.equals(tag, ignoreCase = true) }?.let { it to IconPackExport.Text(t.name.orEmpty(), t.description.orEmpty()) }
                }.toMap()
            },
            versionName = r.versionName ?: PackNames.version(lib.version),
        )
        val rules = Store.previewRules(c)
        val apps = Apps.load(ctx, refresh = true)
        val installed = apps.mapTo(HashSet()) { it.pkg }
        val colors = Store.colorMap(c, installed)
        // What libraries converted from icon packs keep of them (PackExtras), and which library gives each app its colour
        // icon (as Store.colorMap picks it): for the pack's calendars, back plates and apps not on this phone.
        val extras = c.libraries.filter { it.enabled }.mapNotNull { l -> Store.packExtras(l.id)?.let { l.id to it } }.toMap()
        val colorOwners = colorOwners(c)
        val stamp = stamp(ctx, r.style, r.library)
        // The template: its resources (the dialog's theme, strings, MDC's own) under the pack's package, ids unchanged
        // (its code refers to them), and the pack's own added after them.
        val template = template(ctx)
        val table = RawZip(template).use { z ->
            ResTable.load(z.bytes(z.entry(ApkWriter.RESOURCES) ?: error("template without a resource table")), r.pkg)
        }
        val nodpi = ResConfig(density = ResConfig.DENSITY_NONE)
        // Files of the pack, kept until the zip is started (its manifest, written first, needs their resource ids).
        val files = LinkedHashMap<String, ByteArray>()
        // Its XML files as documents too, for a project's sources.
        val docs = HashMap<String, Axml.Document>()
        // The same bytes are one file: a resource whose file another one in the same folder already has gets that path
        // (the folder too, since a project's sources put each file in its path's folder).
        val byContent = HashMap<String, String>()
        fun put(path: String, bytes: ByteArray): String = byContent.getOrPut(path.substringBeforeLast('/') + ":" + sha(bytes)) {
            files[path] = bytes
            path
        }
        /** Adds [doc] at [path], or where the same XML already is; returns the path the resource names. */
        fun xmlFile(path: String, doc: Axml.Document): String = put(path, doc.toByteArray()).also { docs[it] = doc }
        // Pictures by path, as Store.smallest caches them: 'c' for colour icons (named as the store names them).
        val pictureKinds = HashMap<String, Char>()
        // (Names and paths of the pack's own resources start with "ht_", apart from the template's.)
        fun png(name: String, bytes: ByteArray, kind: Char = 'i'): Int {
            val path = put("res/drawable-nodpi/ht_$name.png", bytes)
            pictureKinds[path] = kind
            return table.file("drawable", "ht_$name", path, nodpi)
        }
        // Theme colours by day and at night, as the system's themed icons use them.
        val bg = table.colorRef("ht_bg", android.R.color.system_accent1_100)
        table.colorRef("ht_bg", android.R.color.system_neutral1_800, ResConfig(night = true))
        val fg = table.colorRef("ht_fg", android.R.color.system_neutral2_700)
        table.colorRef("ht_fg", android.R.color.system_accent1_100, ResConfig(night = true))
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
        // The apps with a Monet icon, for the themed-icon map: component, glyph drawable, name.
        val themedIcons = ArrayList<Triple<ComponentName, Int, String>>()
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
        // The first four different icons: the pack's own icon is made of them.
        val samples = ArrayList<ByteArray>()
        val sampled = HashSet<String>()
        fun colorFor(e: AppEntry): String? {
            val v = colors[e.activityTarget] ?: colors[e.pkg] ?: return null
            if (v == "-") return null
            val id = v.substringBefore(':')
            val f = File(Store.colorsDir, "$id.png").takeIf { it.isFile } ?: return null
            // (Each app its own drawable, even where apps share a picture: see drawableName.)
            return colorDrawables.getOrPut(Apps.targetOf(e)) {
                val name = drawableName("c_", Apps.targetOf(e), usedNames)
                val bytes = f.readBytes()
                drawableIds["ht_$name"] = png(name, bytes, 'c')
                if (r.style == Style.COLOR && samples.size < 4 && sampled.add(id)) samples += bytes
                "ht_$name"
            }
        }
        // Calendars whose colour icon comes from a library converted from an icon pack that had day icons for them
        // (PackExtras.calendars): colour-icon target -> the prefix of their 31 drawables (launchers add the day).
        val colorCalendars = HashMap<String, String>()
        fun colorCalendar(t: String, drawable: String): String? {
            colorCalendars[t]?.let { return it }
            val days = colorOwners[t]?.let { extras[it] }?.calendars?.get(t) ?: return null
            val prefix = "cal_" + drawable.removePrefix("ht_") + "_"
            if (prefix.length + 2 > MAX_NAME) return null
            val files = days.map { id -> File(Store.colorsDir, "$id.png").takeIf { it.isFile } ?: return null }
            files.forEachIndexed { i, f -> png(prefix + (i + 1), f.readBytes(), 'c') }
            return "ht_$prefix".also { colorCalendars[t] = it }
        }
        // Each app's glyph, resolved and rendered on every core (the slow part: a drawable drawn and a PNG written per
        // app), in order; the resource table is filled in from them on this thread.
        val rendered: List<java.util.concurrent.Future<ByteArray?>> = if (r.style != Style.MONET) emptyList() else {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
            try {
                apps.map { e ->
                    pool.submit<ByteArray?> {
                        val glyph = runCatching { Resolver.resolve(ctx, e.component, e.info, rules, Store.localFiles).glyph }.getOrNull()
                        glyph?.let { runCatching { Glyphs.render(it) }.getOrNull() }
                    }
                }
            } finally {
                pool.shutdown()
            }
        }
        for ((n, e) in apps.withIndex()) {
            var glyphOf: String? = null
            val drawable = when (r.style) {
                Style.MONET -> {
                    val mask = runCatching { rendered[n].get() }.getOrNull()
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
            glyphOf?.let { themedIcons += Triple(e.component, glyph(it), e.label) }
            // A colour icon from a library converted from an icon pack with day icons for this calendar: those too.
            if (drawable != null && glyphOf == null) {
                val t = if (colors[e.activityTarget] != null) e.activityTarget else e.pkg
                colorCalendar(t, drawable)?.let { calendars += e.component to it }
            }
            // A calendar with an icon per day whose Monet icon is its own: one per day too (launchers take
            // <calendar prefix> and add the day), so the pack shows the date as the app's own icon does.
            if (glyphOf != null && Resolver.dayIconsArray(ctx.packageManager, e.info) != 0) {
                val res = runCatching { Resolver.resolve(ctx, e.component, e.info, rules, Store.localFiles) }.getOrNull()
                if (res?.source == Resolver.Source.NATIVE) {
                    val prefix = "cal_" + glyphOf + "_"
                    var all = true
                    for (day in 1..31) {
                        val mono = Resolver.dayMono(ctx.packageManager, e.info, day) ?: run { all = false; null } ?: break
                        val g = if (res.scale == 1f) mono else android.graphics.drawable.InsetDrawable(mono, (1f - res.scale) / 2f)
                        val bytes = runCatching { Glyphs.render(g) }.getOrNull() ?: run { all = false; null } ?: break
                        themed(prefix + day, bytes)
                    }
                    if (all) calendars += e.component to "ht_$prefix"
                }
            }
            if (n % 10 == 0) progress(map.size)
        }
        val mappedHere = map.size
        // Apps not on this phone: the libraries' icons for them, under every entry point known for them (named in the
        // library, or kept from the icon pack a library was converted from), so the pack covers them on other phones too.
        // (An icon for a package alone, with no entry point known, can't be named in an icon map.)
        val mapped = map.mapTo(HashSet()) { it.first }
        for (o in outsideIcons(c, installed, r.style, extras)) {
            val pkg = o.target.substringBefore('/')
            val components = (if ('/' in o.target) listOf(o.target.substringAfter('/')) else o.entryPoints)
                .map { ComponentName(pkg, it) }.filter { it !in mapped }
            if (components.isEmpty()) continue
            val bytes = File(if (o.color) Store.colorsDir else Store.iconsDir, "${o.file}.png").takeIf { it.isFile }?.readBytes() ?: continue
            val mask = if (o.color || c.scale == 1f) bytes else scaledMask(ctx, bytes, c.scale) ?: continue
            val name = drawableName(if (o.color) "c_" else "a_", o.target, usedNames)
            drawableIds["ht_$name"] = if (o.color) png(name, bytes, 'c') else themed(name, mask)
            for (cn in components) {
                mapped += cn
                map += Triple(cn, "ht_$name", o.name)
                if (!o.color) themedIcons += Triple(cn, glyph(name), o.name)
            }
            if (o.color) colorCalendar(o.target, "ht_$name")?.let { prefix -> components.forEach { calendars += it to prefix } }
            if (map.size % 50 == 0) progress(map.size)
        }
        if (map.isEmpty()) throw Libraries.NoIconsException()
        // What colour packs draw for apps they have no icon for: the back plate, mask and picture on top of the icon pack
        // its library (else the first applied library that has them) was converted from.
        val fallback = if (r.style != Style.COLOR) null else (r.library?.let { extras[it] } ?: c.libraries.firstNotNullOfOrNull { l ->
            extras[l.id]?.takeIf { l.color > 0 && it.fallback != null }
        })?.fallback?.let { f ->
            fun file(id: String, name: String): String? = File(Store.colorsDir, "$id.png").takeIf { it.isFile }?.let { png(name, it.readBytes(), 'c'); "ht_$name" }
            PackFallback(
                f.backs.mapIndexedNotNull { i, id -> file(id, "fb_back_${i + 1}") }, f.mask?.let { file(it, "fb_mask") },
                f.upon?.let { file(it, "fb_upon") }, f.scale,
            ).takeIf { it.backs.isNotEmpty() || it.mask != null || it.upon != null }
        }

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
            val own = (ctx.packageManager.getApplicationIcon(ctx.packageName) as? AdaptiveIconDrawable)?.let {
                (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) it.monochrome else null) ?: it.foreground
            }
            own?.let { themed("icon", Glyphs.render(it)) } ?: themed("icon", Glyphs.render(ctx.getDrawable(R.drawable.ic_grid_view)!!))
        }

        // The name as the user gave it, the number of icons, and what the pack's page shows (the template says the
        // rest in its languages).
        val label = table.string("ht_app_name", r.name)
        table.integer("hometint_icon_count", map.size)
        table.bool("hometint_show_preview", r.preview)
        table.bool("hometint_show_about", r.about)
        table.bool("hometint_show_guide", r.guide)
        table.bool("hometint_monet", r.style == Style.MONET)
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
        for ((tag, t) in r.translations) {
            if (tag !in LANGUAGES) continue
            val config = configOf(tag)
            if (t.name.isNotEmpty()) {
                table.string("ht_app_name", t.name, config)
                table.string("theme_title", t.name, config)
            }
            if (t.description.isNotEmpty()) {
                if (r.description.isEmpty()) {
                    table.string("hometint_description", "")
                    table.string("theme_description", "")
                }
                table.string("hometint_description", t.description, config)
                table.string("theme_description", t.description, config)
            }
        }

        // The icon map, compiled (res/xml) and as text (assets), the two places launchers read it from.
        // (With the app's name, as Lawnicons writes it: the pack's page and launchers show it.)
        val appfilter = appfilterTree(
            map.map { (cn, d, name) -> Triple("${cn.packageName}/${cn.className}", d, name) },
            calendars.map { (cn, prefix) -> "${cn.packageName}/${cn.className}" to prefix },
            drawableIds::getValue,
            fallback,
        )
        // Every icon once, for launchers' "choose an icon" pickers (res/xml/drawable.xml, as icon-pack dashboards write it).
        val drawables = Axml.tree {
            element("resources") {
                for (d in map.map { it.second }.distinct()) element("item") { attr("drawable", d) }
            }
        }
        table.file("xml", "drawable", xmlFile("res/xml/ht_drawable.xml", drawables))
        table.file("xml", "appfilter", xmlFile("res/xml/ht_appfilter.xml", appfilter))
        // Monet packs are a themed-icon source too: package (and, where an app has more than one entry, component) ->
        // glyph, as Lawnicons writes it; launchers look a component up first, then its package.
        if (themedIcons.isNotEmpty()) {
            val grayscale = Axml.tree {
                element("icons") {
                    for ((pkg, entries) in themedIcons.groupBy { it.first.packageName }) {
                        element("icon") {
                            attr("drawable", ResValue.reference(entries[0].second))
                            attr("package", pkg)
                            attr("name", entries[0].third)
                        }
                        if (entries.size > 1) for ((cn, id, name) in entries) element("icon") {
                            attr("drawable", ResValue.reference(id))
                            attr("package", pkg)
                            attr("component", cn.className)
                            attr("name", name)
                        }
                    }
                }
            }
            table.file("xml", GRAYSCALE_MAP, xmlFile("res/xml/ht_grayscale_icon_map.xml", grayscale))
        }
        val text = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
            fallback?.let { append(fallbackText(it)) }
            // (Class names may hold any character: escaped.)
            for ((cn, d, name) in map) append("    <item component=\"ComponentInfo{").append(xml(cn.packageName)).append('/').append(xml(cn.className))
                .append("}\" drawable=\"").append(d).append("\" name=\"").append(xml(name.filterNot { it.isISOControl() })).append("\" />\n")
            for ((cn, prefix) in calendars) append("    <calendar component=\"ComponentInfo{").append(xml(cn.packageName)).append('/')
                .append(xml(cn.className)).append("}\" prefix=\"").append(prefix).append("\" />\n")
            append("</resources>\n")
        }

        val versionCode = r.versionCode
        val launcher = Manifests.IntentFilter(listOf(Intent.ACTION_MAIN), listOf(Intent.CATEGORY_LAUNCHER))
        // Monet icons change with the wallpaper colours and dark mode, and apps the pack has no icon for are best shown
        // with the launcher's own themed icon: said on the ADW filter, as Lawnicons does (the "M3 icon pack" categories),
        // so launchers that read it act on it.
        val changes = if (r.style == Style.MONET) MONET_CATEGORIES else emptyList()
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
            queries = listOf(ctx.packageName),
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
        shrink(files, pictureKinds)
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
            for ((path, bytes) in files) w.add(path, bytes)
            w.add("assets/appfilter.xml", text.toByteArray())
            w.add("resources.arsc", table.build())
            w.finish()
        }
        if (project != null) {
            sources(ctx, project, r.pkg, table, files, docs, manifest, text)
            return unsigned to input
        }
        // The key it was signed with before (a pack never changes signer); missing here, it can't be made.
        val (key, cert) = PackKeys.signerFor(ctx, r) ?: error(ctx.getString(moe.shiomi.hometint.R.string.pack_key_missing))
        ApkWriter.sign(unsigned, signed, key, cert)
        unsigned.delete()
        Log.i(TAG, "icon pack: ${map.size} icons (${map.size - mappedHere} for apps not here) from ${apps.size} apps built in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        return signed to input.copy(icons = map.size, missing = apps.size - mappedHere, stamp = stamp, at = System.currentTimeMillis())
    }

    private val DEX = Regex("classes\\d*\\.dex")

    /**
     * The compiled icon map (res/xml/appfilter): an item per app ([items]: "package/class", drawable name, app name) with
     * its drawable's name, as launchers read it, and its resource id ([idOf] of the name) as "ht_drawable", a reference
     * the pack's own page reads instead of looking thousands of names up; then the calendars ("package/class", prefix of
     * their day drawables). In the Android project export the id is written "@drawable/<name>".
     */
    internal fun appfilterTree(
        items: List<Triple<String, String, String>>, calendars: List<Pair<String, String>>, idOf: (String) -> Int, fallback: PackFallback? = null,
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
            }
        }

    /** The icon map attribute with a drawable's id (the template's Pack.DRAWABLE_ID). */
    internal const val DRAWABLE_ID = "ht_drawable"

    /** Longest name of the pack's own drawables after "ht_" (PackGuard's). */
    private const val MAX_NAME = 160

    /**
     * What a colour pack draws for apps it has no icon for, as launchers read it from the icon map (ADW's iconback,
     * iconmask, iconupon, scale): drawable names, and the app icon's [scale].
     */
    internal class PackFallback(val backs: List<String>, val mask: String?, val upon: String?, val scale: Float) {
        /** [scale] as the icon map writes it ("0.8": at most 4 decimals, never an exponent). */
        val factor: String get() = java.math.BigDecimal(scale.toString()).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    /** [f]'s lines in the text icon map. */
    internal fun fallbackText(f: PackFallback): String = buildString {
        if (f.backs.isNotEmpty()) {
            append("    <iconback")
            f.backs.forEachIndexed { i, d -> append(" img").append(i + 1).append("=\"").append(d).append('"') }
            append(" />\n")
        }
        f.mask?.let { append("    <iconmask img1=\"").append(it).append("\" />\n") }
        f.upon?.let { append("    <iconupon img1=\"").append(it).append("\" />\n") }
        append("    <scale factor=\"").append(f.factor).append("\" />\n")
    }

    /** For each app, the library its colour icon comes from, as Store.colorMap picks it (apps set one by one have none). */
    private fun colorOwners(c: Config): Map<String, String> {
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
        return out
    }

    /** A library icon for an app not on this phone: its target, file, name, kind and the package's known [entryPoints]. */
    private class Outside(val target: String, val file: String, val name: String, val color: Boolean, val entryPoints: List<String>)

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
                val pkg = t.substringBefore('/')
                if (pkg in installed) continue
                val o = Outside(t, icon.file, icon.name.ifEmpty { pkg }, icon.color, own[pkg] ?: anyEntryPoints[pkg].orEmpty())
                if (icon.color) color.putIfAbsent(t, o) else if (monoOn) mono.putIfAbsent(t, o)
            }
        }
        val chosen = if (style == Style.MONET) mono.values + color.values.filter { it.target !in mono } else color.values.toList()
        return chosen.sortedBy { '/' !in it.target }
    }

    /** Monet icon [mask] at glyph size [scale], as the resolver places a library's (an inset of (1 - scale) / 2). */
    private fun scaledMask(ctx: Context, mask: ByteArray, scale: Float): ByteArray? = runCatching {
        val b = android.graphics.BitmapFactory.decodeByteArray(mask, 0, mask.size) ?: return null
        Glyphs.render(android.graphics.drawable.InsetDrawable(android.graphics.drawable.BitmapDrawable(ctx.resources, b), (1f - scale) / 2f))
    }.getOrNull()

    /** [files]' pictures ([kinds]: path -> kind) through Store.smallest on every core (cached); one that fails as it was. */
    private fun shrink(files: MutableMap<String, ByteArray>, kinds: Map<String, Char>) {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
        try {
            val jobs = kinds.mapNotNull { (path, kind) ->
                files[path]?.let { bytes -> path to pool.submit<ByteArray> { Store.smallest(bytes, kind) } }
            }
            for ((path, job) in jobs) runCatching { job.get() }.getOrNull()?.let { files[path] = it }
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
        docs: Map<String, Axml.Document>, manifest: Axml.Document, appfilter: String,
    ) {
        val names: (Int) -> String? = { id ->
            if (id ushr 24 == 0x01) runCatching { ctx.resources.getResourceName(id) }.getOrNull() else table.name(id)
        }
        val res = "app/src/main/res-pack/"
        val added = table.added()
        for (a in added) if (a.isFile) {
            val path = a.string!!
            val dir = path.removePrefix("res/").substringBefore('/')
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
    }

    /**
     * The template APK out of HomeTint's assets, once per HomeTint version (it is stored compressed in the APK, so it
     * can't be read in place); earlier versions' copies go.
     */
    @Synchronized
    internal fun template(ctx: Context): File {
        val dir = File(ctx.cacheDir, "iconpack-template").apply { mkdirs() }
        val file = File(dir, "${moe.shiomi.hometint.BuildConfig.VERSION_CODE}.apk")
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
