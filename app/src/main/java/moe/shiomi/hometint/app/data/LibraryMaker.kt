// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import java.io.File
import moe.shiomi.hometint.app.data.Libraries.Made
import moe.shiomi.hometint.app.data.Libraries.Task
import moe.shiomi.hometint.app.data.Libraries.launcherActivities
import moe.shiomi.hometint.app.data.Libraries.newLibId
import moe.shiomi.hometint.core.AdaptiveDraw
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.core.WholeIcon
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe

/** Making a library: from HomeTint's current icons, or converted from an installed icon pack, and their updates. */
object LibraryMaker {
    // ---- making a library ------------------------------------------------------------------------------------------

    /** What a new library holds. */
    enum class Content(val mono: Boolean, val color: Boolean) {
        MONO(true, false), COLOR(false, true), BOTH(true, true);

        companion object {
            fun of(mono: Boolean, color: Boolean) = if (mono && color) BOTH else if (color) COLOR else MONO
        }
    }

    /** A new library's info; [libId]: kept from the library an update replaces. */
    data class NewLibrary(
        val name: String,
        val author: String,
        val description: String,
        val version: String = "",
        val license: String = "",
        val homepage: String? = null,
        val shape: ColorShape = ColorShape.KEEP,
        val libId: String? = null,
        val translations: Map<String, moe.shiomi.hometint.format.LocalText> = emptyMap(),
    ) {
        companion object {
            fun of(lib: LibraryRef) = NewLibrary(lib.name, lib.author, lib.description, lib.version, lib.license, lib.homepage, lib.shape, lib.libId,
                lib.translations)
        }
    }

    /** Converting icon pack [pack]: [whole] every icon it has (not only this phone's apps); [direct] its icons are monochrome. */
    data class PackOptions(val pack: String, val whole: Boolean = false, val direct: Boolean = false)

    /** The libraries converted from an icon pack that has been updated since: library id -> the pack's new version. */
    @WorkerThread
    fun packUpdates(ctx: Context, libraries: List<LibraryRef>): Map<String, String> = libraries.mapNotNull { l ->
        val s = l.source?.takeIf { it.kind == LibSource.PACK } ?: return@mapNotNull null
        val now = PackInfo.of(ctx, s.pack ?: return@mapNotNull null) ?: return@mapNotNull null
        if (now.versionCode > s.packVersion) l.id to now.version else null
    }.toMap()

    /** A new version of a converted library, ready for Task.create (the job itself runs there). */
    class PackUpdate(val info: NewLibrary, val content: Content, val apps: List<AppEntry>, val options: PackOptions)

    /**
     * Converted library [lib] made again from its pack as it is now, with everything the create page starts an update
     * from: its info, the version the pack has now, what it was made with (Monet and/or colour icons, every icon or
     * this phone's apps) and the apps it covers. Null if it was not converted from a pack, the pack is gone or none of
     * its apps are left.
     */
    @WorkerThread
    fun packUpdate(ctx: Context, lib: LibraryRef): PackUpdate? {
        val made = lib.source?.takeIf { it.kind == LibSource.PACK } ?: return null
        val pack = made.pack ?: return null
        val meta = IconPacks.meta(ctx, pack) ?: return null
        val contents = runCatching { IconPacks.contents(ctx, pack) }.getOrNull()
        val index = IconPacks.Index(contents?.items.orEmpty())
        val content = Content.of(made.mono, made.color)
        // (Colour icons: apps the pack has no icon for may have its back plate and mask (masked).)
        val masks = content.color && contents?.fallback != null
        val apps = Apps.load(ctx).filter { e -> masks || index.item(e.pkg, e.component.className) != null }
        val all = made.whole
        val covered = Store.libraryIcons(lib.id).mapNotNullTo(HashSet()) { it.target }
        val chosen = apps.filter { it.activityTarget in covered || it.pkg in covered }
        if (!all && chosen.isEmpty()) return null
        val info = NewLibrary.of(lib).copy(
            version = meta.version.ifEmpty { moe.shiomi.hometint.format.Versions.next(lib.version) },
            shape = if (content.color) lib.shape else ColorShape.KEEP,
        )
        return PackUpdate(info, content, chosen, PackOptions(pack, whole = all, direct = meta.mono && content.mono))
    }

    /** What an installed icon pack says about itself: its name and version (and its version code, to notice updates). */
    private data class PackInfo(val name: String, val version: String, val versionCode: Long) {
        companion object {
            fun of(ctx: Context, pkg: String): PackInfo? = runCatching {
                val pm = ctx.packageManager
                val pi = pm.getPackageInfo(pkg, 0)
                PackInfo(
                    Safe.text(pi.applicationInfo?.loadLabel(pm)?.toString(), LibraryRef.NAME_MAX),
                    Safe.text(pi.versionName, LibraryRef.VERSION_MAX),
                    pi.longVersionCode,
                )
            }.getOrNull()
        }
    }

    /** The library entry for icons made here (created or converted); [installed]: this phone's apps. */
    private fun madeEntry(id: String, info: NewLibrary, icons: List<LibIcon>, source: LibSource, installed: Set<String>, cover: String? = null) = LibraryRef(
        id, info.name, false, icons.count { !it.color }, icons.mapNotNullTo(HashSet()) { it.target?.substringBefore('/')?.takeIf(installed::contains) }.size,
        author = info.author, description = info.description, version = info.version, color = icons.count { it.color },
        license = info.license, homepage = info.homepage, shape = info.shape, cover = cover, translations = info.translations,
        libId = info.libId ?: newLibId(), source = source,
    )

    /**
     * A library of these apps' icons as HomeTint shows them now, each matched to its app: to share (it starts
     * switched off, so nothing changes here). Monet icons: own masks are copied as they are, other glyphs are drawn
     * without the app's size setting (a per-app setting, as with every library). Colour icons: the app's own icon.
     * A Monet icon that comes from another library records which (LibIcon.from), so that library's later changes to it
     * can be offered here (Provenance); [self]: the library this makes a new version of, whose own records carry over,
     * with its icons replaced by hand and those of packages not [offered] to choose from ([keptIcons]).
     */
    @WorkerThread
    internal fun create(ctx: Context, info: NewLibrary, content: Content, apps: List<AppEntry>, progress: (Libraries.Progress) -> Unit, self: String? = null,
                        offered: Set<String> = emptySet()): Made {
        val c = Store.config
        val rules = Store.previewRules(c)
        val owners = Store.libraryOwners(c, null)
        val selfIcons = self?.let { Store.libraryIcons(it) }.orEmpty()
        val made = ArrayList<LibIcon>()
        for ((n, e) in apps.withIndex()) {
            if (n % 10 == 0) progress(Libraries.Progress(n, apps.size))
            val target = Apps.targetOf(e)
            if (content.mono) {
                val rule = Apps.ruleFor(c, e).second
                runCatching { currentMask(ctx, e, rule, rules) }.getOrNull()?.let { (bytes, source) ->
                    val gave = when (source) {
                        Resolver.Source.RULE_FILE -> Gave.OWN_MASK
                        Resolver.Source.LIBRARY -> Gave.LIBRARY
                        else -> Gave.OTHER
                    }
                    val from = runCatching { origin(c, e.activityTarget, e.pkg, rule, gave, owners, self, selfIcons) }.getOrNull()
                    made += LibIcon(e.label, Store.saveMask(bytes), target, from = from)
                }
            }
            if (content.color) {
                runCatching { currentColor(ctx, e) }.getOrNull()?.let { made += LibIcon(e.label, Store.saveColor(it), target, color = true) }
            }
        }
        val icons = withEdited(made, selfIcons) + keptIcons(selfIcons, content, offered).take(maxOf(0, Config.MAX_LIBRARY_ICONS - made.size))
        val installed = launcherActivities(ctx).keys
        // (A new version keeps the cover chosen for the library, on the upload page.)
        return Made(icons) { id, old ->
            madeEntry(id, info, icons, LibSource(LibSource.CREATED, mono = content.mono, color = content.color), installed, old?.cover)
        }
    }

    /** [made], a new version of a library with icons [old]: those replaced by hand stay the user's, for the apps it still has. */
    internal fun withEdited(made: List<LibIcon>, old: List<LibIcon>): List<LibIcon> {
        val own = old.filter { it.edited && it.target != null }
        if (own.isEmpty()) return made
        val targets = made.mapTo(HashSet()) { it.target to it.color }
        return made.map { m ->
            val t = m.target ?: return@map m
            // (An app with one entry point has its package as the target, and its activity once it has more.)
            val o = own.firstOrNull { it.color == m.color && it.target == t } ?: own.firstOrNull {
                it.color == m.color && (it.target to it.color) !in targets && (it.target == t.substringBefore('/') || it.target?.substringBefore('/') == t)
            }
            if (o == null) m else m.copy(file = o.file, from = null, edited = true)
        }
    }

    /**
     * The icons of [old] a new version made from this phone's icons keeps as they are: those for no app and for packages
     * that weren't [offered] to choose from (not installed any more, say), of the kinds it holds ([content]).
     */
    internal fun keptIcons(old: List<LibIcon>, content: Content, offered: Set<String>): List<LibIcon> =
        old.filter { (if (it.color) content.color else content.mono) && it.target?.substringBefore('/') !in offered }

    /**
     * A library from an installed icon pack (or one opened from its file). A pack HomeTint made of one library holds that
     * library as it is (PackAsset): it is that library again, exactly. Any other pack: each app's colour icon is the
     * pack's drawable for it (a picture as the pack has it, its own pixels), with an adaptive icon's two layers beside
     * it, and with [Content.mono] a Monet icon: the pack's glyph for it where it has one (its themed-icon map's, or its
     * adaptive icon's monochrome layer), the drawable itself when the pack's icons are monochrome ([PackOptions.direct],
     * e.g. Lawnicons), else one generated from it (the global generation mode), as an app page does with a pack icon. The
     * apps on this phone that the pack covers, or with [PackOptions.whole] every icon in it (matched by package, so apps
     * installed later are covered too) and what it has beyond icons for apps: its icons to pick by hand (drawable.xml,
     * in its categories) and its launchers' keywords' icons. Colour icons of [apps] the pack has no icon for: their own
     * icons as the pack draws such apps (its back plate and mask, [masked]), when it has that. Beside its icons the
     * library keeps what icon packs made from it need of the pack ([PackExtras]): its back plate, mask and picture on
     * top, calendars' icons for each day, clocks' layers, icons' pictures for dark mode, every entry point it names for the
     * packages it covers. [self]: the library this makes a new version of, whose icons replaced by hand stay.
     */
    @WorkerThread
    internal fun createFromPack(ctx: Context, info: NewLibrary, content: Content, o: PackOptions, apps: List<AppEntry>, progress: (Libraries.Progress) -> Unit, self: String? = null): Made {
        val pack = o.pack
        val selfIcons = self?.let { Store.libraryIcons(it) }.orEmpty()
        // (The version the icons are read from: a file's, when the pack was opened from one, not the installed app's.)
        val versionCode = IconPacks.meta(ctx, pack)?.versionCode ?: PackInfo.of(ctx, pack)?.versionCode ?: 0
        val source = LibSource(LibSource.PACK, pack, versionCode, content.mono, content.color, o.whole, o.direct)
        val installed = launcherActivities(ctx).keys
        // A pack HomeTint made has Monet icons exactly where it has glyphs for them (its themed-icon map, its drawables'
        // monochrome layers): none are generated from its colour pictures, and its glyphs are HomeTint's masks as they
        // are (not a monochrome pack's, to place).
        val hometint = IconPacks.meta(ctx, pack)?.hometint == true
        val direct = o.direct && !hometint
        exact(ctx, pack, content, o, apps)?.let { x ->
            val kept = withEdited(x.icons, selfIcons)
            return Made(kept, extras = x.extras?.withoutLive(kept)?.takeIf { !it.isEmpty }) { id, _ -> withInfo(madeEntry(id, info, x.icons, source, installed, x.cover), x.info, info) }
        }
        val contents = IconPacks.contents(ctx, pack)
        val items = contents.items
        val index = IconPacks.Index(items)
        val fallback = contents.fallback?.takeIf { content.color }
        // A themed-icon map (Lawnicons) names a glyph for each package, or entry point; the first entry for one counts, a
        // glyph before a calendar's glyphs for each day (Launcher3's array), which count for the days.
        val themedList = if (content.mono) IconPacks.themed(ctx, pack) else emptyList()
        val themedBy = IconPacks.themedByTarget(themedList)
        val themed = themedBy.values.filter { it.component == null }.associateBy { it.pkg }
        val themedDays = themedList.filter { it.days.size == PackExtras.DAYS }.reversed().associateBy { it.target }
        val clockTags = contents.clocks.associateBy { it.drawable }
        val mode = Store.config.genMode
        val icons = ArrayList<LibIcon>()
        // (For PackExtras: the packages covered, with the entry points of the apps here, calendars' day icons and clocks;
        // adaptive icons' layers and pictures for dark mode are in [pictures].)
        val covered = LinkedHashMap<String, MutableSet<String>>()
        val calendars = LinkedHashMap<String, List<String>>()
        val monoCalendars = LinkedHashMap<String, List<String>>()
        val clocks = LinkedHashMap<String, PackExtras.Clock>()
        val calendarIndex = if (content.color && contents.calendars.isNotEmpty()) IconPacks.Index(contents.calendars) else null
        // (Each drawable read once, however many apps or lists name it.)
        fun <V> HashMap<String, V?>.once(key: String, make: () -> V?): V? = if (containsKey(key)) get(key) else make().also { put(key, it) }
        val drawables = IconPacks.Drawables(ctx, pack)
        val pictures = PackPictures(object : PackPictures.Source<Bitmap> {
            // (A clock as it stands at the time it shows.)
            override fun picture(name: String) = clockTags[name]?.let { clockPicture(ctx, pack, it, hometint) } ?: drawables.picture(name)
            override fun layers(name: String): Pair<Bitmap?, Bitmap?>? {
                // (A HomeTint pack names the whole picture of an icon with see-through layers, and has the layers beside it.)
                val drawn = if (hometint && name.startsWith("ht_" + IconPackBuild.WHOLE)) "ht_" + name.removePrefix("ht_" + IconPackBuild.WHOLE) else name
                val d = drawables.denseDrawable(drawn) as? AdaptiveIconDrawable ?: return null
                fun layer(l: Drawable?) = l?.let { draw(it, IconPacks.drawSide(it, PACK_SIZE, IconPacks.PICTURE_MAX)) }
                return layer(d.foreground) to layer(d.background)
            }
            override fun night(name: String) = drawables.nightPicture(name)
            // (sameAs doesn't tell a picture without transparency from one that only happens to have none: two files.)
            override fun same(a: Bitmap, b: Bitmap) = a.hasAlpha() == b.hasAlpha() && a.sameAs(b)
            override fun bytes(p: Bitmap) = p.allocationByteCount
            override fun save(p: Bitmap) = saveColorPicture(p)
        }, clockTags.keys)
        val generated = HashMap<String, String?>()
        /** A Monet icon generated from drawable [name] (a monochrome pack's: its glyph). */
        fun generatedMask(name: String): String? = generated.once(name) {
            val d = drawables.drawable(name)
            // (An adaptive icon's monochrome layer is its glyph, placed as launchers theme it; a monochrome pack's
            // drawables are its glyphs, placed as HomeTint's.)
            monochromeOf(d)?.takeIf { !direct }?.let { m -> runCatching { Glyphs.render(m, monoSide(m)) }.getOrNull()?.let(Store::saveMask) }
                ?: if (hometint) null else packMask(d, null, direct, mode)?.let(Store::saveMask)
        }
        /** Glyph drawable [id] of the themed-icon map as a Monet icon (one drawn from a whole mask: that mask as it is). */
        fun themedMask(id: Int): String? {
            val d = IconPacks.drawable(ctx, pack, id) ?: return null
            wholeMask(d)?.let { m -> return runCatching { Glyphs.render(m, monoSide(m)) }.getOrNull()?.let(Store::saveMask) }
            return packMask(null, d, true, mode)?.let(Store::saveMask)
        }
        val tintedGlyphs = HashMap<String, Boolean?>()
        // (A Monet pack with colours of its own says them.)
        val theme by lazy { themeColors(ctx) + listOfNotNull(IconPacks.color(ctx, pack, "ht_bg")) }
        /**
         * Whether drawable [name] is only a Monet icon drawn in colour (a glyph tinted on a theme colour, the same glyph
         * its monochrome layer): with Monet icons too, its colour picture (today's theme colours) isn't kept.
         */
        fun onlyMonet(name: String): Boolean = content.mono && tintedGlyphs.once(name) { tintedGlyph(drawables.drawable(name), theme) } == true
        val monoCalendarIndex = if (content.mono && contents.calendars.isNotEmpty()) IconPacks.Index(contents.calendars) else null
        /** [target]'s Monet icons for each day, when the pack's day icons [prefix]1 to [prefix]31 are all Monet icons drawn in colour (a Monet pack's). */
        fun monoDays(target: String, prefix: String) {
            if (target in monoCalendars || !onlyMonet(prefix + 1)) return
            (1..PackExtras.DAYS).map { d -> prefix + d }.takeIf { names -> names.all(::onlyMonet) }
                ?.map { generatedMask(it) ?: return }?.let { monoCalendars[target] = it }
        }
        /** A clock's layers for [target], as drawable [item] and the themed-icon map's entry [t] have them. */
        fun keepClock(target: String, item: IconPacks.Item?, t: IconPacks.Themed?) {
            if (target in clocks || clocks.size >= PackExtras.MAX_CLOCKS) return
            val tag = item?.let { clockTags[it.drawable] }
            // (A Monet clock drawn in colour has no colour layers of its own: today's theme colours on its Monet ones.)
            val read = if (content == Content.BOTH && item != null && onlyMonet(item.drawable)) Content.MONO else content
            val (colour, mono) = tag?.let { clockLayers(ctx, pack, it, read, hometint) } ?: (emptyList<PackExtras.ClockLayer>() to emptyList())
            val themedMono = if (mono.isEmpty() && content.mono) t?.clock?.let { themedClockLayers(ctx, pack, it) }.orEmpty() else mono
            val time = tag ?: t?.clock ?: return
            // (The same clock as the pack has it in dark mode: its layers' pictures, where they are the same layers.)
            if (tag != null && colour.isNotEmpty() && drawables.nightChanges(tag.drawable)) {
                val dark = clockLayers(ctx, pack, tag, Content.COLOR, hometint, night = true)?.first.orEmpty()
                if (dark.map { it.role } == colour.map { it.role })
                    colour.zip(dark).forEach { (day, night) -> if (day.file != night.file) pictures.darks.putIfAbsent(day.file, night.file) }
            }
            PackExtras.Clock(colour, themedMono, time.hour, time.minute, time.second)
                .takeIf { (it.layers + it.monoLayers).any { l -> l.role.turnsHand } }?.let { clocks[target] = it }
        }
        // (Drawable -> the Monet icon an app got of it, for the lists that name that drawable.)
        val monoOf = HashMap<String, String>()
        /**
         * One app or activity: the pack's drawable as the colour icon, its glyph (or one generated from it) as the Monet
         * icon. The themed-icon map's entry for its [activity] counts first (an app with one entry point has the package
         * as its target), then one for [target], then with [useThemed] one for its package.
         */
        fun make(target: String, label: String, item: IconPacks.Item?, useThemed: Boolean, activity: String = target) {
            val pkg = target.substringBefore('/')
            val t = themedBy[activity] ?: themedBy[target] ?: themedBy[pkg]?.takeIf { useThemed }
            if (content.color && item != null && !onlyMonet(item.drawable)) pictures.file(item.drawable)?.let { f ->
                icons += LibIcon(label, f, target, color = true)
                pictures.keepBeside(item.drawable, f)
            }
            if (content.mono) {
                val mask = t?.let { themedMask(it.drawable) } ?: item?.let { generatedMask(it.drawable) }
                mask?.let {
                    icons += LibIcon(label, it, target)
                    if (item != null) monoOf.putIfAbsent(item.drawable, it)
                }
                val td = themedDays[activity] ?: themedDays[target] ?: themedDays[pkg]?.takeIf { useThemed }
                if (mask != null && td != null && target !in monoCalendars) {
                    td.days.map { themedMask(it) ?: return@map null }.takeIf { d -> d.all { it != null } }?.let { monoCalendars[target] = it.filterNotNull() }
                }
            }
            if ((item != null && item.drawable in clockTags) || t?.clock != null) keepClock(target, item, t)
        }
        // How far it is, of [all]: each colour picture made ahead, then each app something is left to do for.
        var done = 0
        var all = 0
        fun step() {
            if (++done % 10 == 0) progress(Libraries.Progress(done, all))
        }
        /** Makes the colour pictures of drawables [names], on several threads, before the icons below ask for them one by one. */
        fun ahead(names: List<String>) = pictures.ahead(names.asSequence().filterNot { onlyMonet(it).also { skipped -> if (skipped) step() } }, done = ::step)
        if (o.whole) {
            val todo = wholeTargets(items, themed)
            if (content.color) {
                // (No more than the library has room for.)
                val names = todo.values.take(Config.MAX_LIBRARY_ICONS / (if (content.mono) 2 else 1)).mapNotNull { it.second?.drawable }.distinct()
                all = names.size + (if (content.mono) todo.size else 0)
                ahead(names)
            } else all = todo.size
            for ((target, v) in todo) {
                make(target, v.first, v.second, useThemed = '/' !in target)
                val pkg = target.substringBefore('/')
                if (pkg !in covered) covered[pkg] = LinkedHashSet()
                if (content.mono) step()
                if (icons.size >= Config.MAX_LIBRARY_ICONS - 2) break
            }
            // Calendars: under the target their colour icon has (their entry point, else their package); a Monet pack's
            // days, Monet icons drawn in colour (as HomeTint writes them), under the target its Monet icon has.
            if (calendarIndex != null) {
                val colored = icons.filter { it.color }.mapNotNullTo(HashSet()) { it.target }
                for (cal in contents.calendars) {
                    val t = cal.components.firstNotNullOfOrNull { packTarget(it) } ?: continue
                    val key = t.takeIf { it in colored } ?: t.substringBefore('/').takeIf { it in colored } ?: continue
                    if (key !in calendars) pictures.days(cal.drawable)?.let { calendars[key] = it }
                }
            }
            if (content.mono && contents.calendars.isNotEmpty()) {
                val monet = icons.filter { !it.color }.mapNotNullTo(HashSet()) { it.target }
                for (cal in contents.calendars) {
                    val t = cal.components.firstNotNullOfOrNull { packTarget(it) } ?: continue
                    val key = t.takeIf { it in monet } ?: t.substringBefore('/').takeIf { it in monet } ?: continue
                    monoDays(key, cal.drawable)
                }
            }
        } else {
            val found = apps.map { index.item(it.pkg, it.component.className) }
            val names = if (content.color) found.mapNotNull { it?.drawable }.distinct() else emptyList()
            all = names.size + (if (content.mono) apps.size else found.count { it == null })
            ahead(names)
            for ((e, item) in apps.zip(found)) {
                val target = Apps.targetOf(e)
                val before = icons.size
                if (item != null || themedBy.containsKey(e.activityTarget) || e.pkg in themed) make(target, e.label, item, useThemed = true, activity = e.activityTarget)
                if (item == null && fallback != null) {
                    masked(ctx, pack, fallback, e, PACK_SIZE)?.let { icons += LibIcon(e.label, Store.saveColor(Store.png(it)), target, color = true) }
                }
                if (icons.size > before) {
                    covered.getOrPut(e.pkg) { LinkedHashSet() } += e.component.className
                    calendarIndex?.item(e.pkg, e.component.className)?.let { cal -> if (target !in calendars) pictures.days(cal.drawable)?.let { calendars[target] = it } }
                    if (content.mono && icons.any { !it.color && it.target == target }) monoCalendarIndex?.item(e.pkg, e.component.className)?.let { monoDays(target, it.drawable) }
                }
                if (content.mono || item == null) step()
            }
        }
        // Every icon: what the pack has beyond icons for apps.
        val categories = ArrayList<PackExtras.Category>()
        val special = LinkedHashMap<String, List<String>>()
        if (o.whole) {
            // A file the lists below name that no icon has: an icon of its own, for no app (a library refers to its icons'
            // files only, LIBRARY_FORMAT.md §2.6). Whether it is one now.
            val iconFiles = icons.mapTo(HashSet()) { it.file }
            fun loose(label: String, file: String): Boolean {
                if (file in iconFiles) return true
                if (icons.size >= Config.MAX_LIBRARY_ICONS - 2) return false
                iconFiles += file
                icons += LibIcon(label, file, null, color = Config.isColorId(file))
                return true
            }
            // Its icons to pick by hand (drawable.xml), in its order and categories: those for no app as icons of their own.
            val byTitle = LinkedHashMap<String, MutableList<String>>()
            var listed = 0
            val pickable = IconPacks.pickable(ctx, pack)
            if (content.color) pictures.ahead(pickable.asSequence().map { it.drawable }.filterNot(::onlyMonet))
            for (p in pickable) {
                if (listed >= PackExtras.MAX_CATEGORY_FILES || (byTitle.size >= PackExtras.MAX_CATEGORIES && p.category !in byTitle)) break
                val label = p.name ?: Safe.text(p.drawable, 120)
                val colour = if (content.color && !onlyMonet(p.drawable)) pictures.file(p.drawable)?.takeIf { f -> loose(label, f).also { if (it) pictures.keepBeside(p.drawable, f) } } else null
                val mask = if (content.mono) (monoOf[p.drawable] ?: generatedMask(p.drawable))?.takeIf { loose(label, it) } else null
                val file = colour ?: mask ?: continue
                val list = byTitle.getOrPut(p.category) { ArrayList() }
                if (file !in list) {
                    list += file
                    listed++
                }
            }
            byTitle.forEach { (title, files) -> categories += PackExtras.Category(title, files) }
            // Launchers' keywords (":BROWSER"…): their icons.
            for (item in items) for (k in item.components) {
                val key = k.trim()
                if (!LibraryZip.SPECIAL.matches(key) || key in special || special.size >= PackExtras.MAX_SPECIAL) continue
                // (HomeTint names a keyword's icon "ht_sp_<keyword>".)
                val label = Safe.text(item.drawable.removePrefix("ht_sp_"), 120)
                listOfNotNull(
                    if (content.color && !onlyMonet(item.drawable)) pictures.file(item.drawable) else null,
                    if (content.mono) (monoOf[item.drawable] ?: generatedMask(item.drawable)) else null,
                ).filter { loose(label, it) }.takeIf { it.isNotEmpty() }?.let { special[key] = it }
            }
        }
        val extras = (packExtras(ctx, pack, fallback, IconPacks.entryPoints(items), covered) ?: PackExtras()).copy(
            calendars = calendars, monoCalendars = monoCalendars, categories = categories, layers = pictures.layers, clocks = clocks, special = special,
            darks = pictures.darks,
        )
        val cover = IconPacks.appIcon(ctx, pack)?.let { draw(it, IconPacks.drawSide(it, PACK_SIZE, IconPacks.PICTURE_MAX)) }?.let(::saveColorPicture)
        val kept = withEdited(icons, selfIcons)
        // (What the pack has for an app whose icon stays the user's would be drawn instead of it.)
        return Made(kept, extras = extras.withoutLive(kept).takeIf { !it.isEmpty }) { id, _ -> madeEntry(id, info, icons, source, installed, cover) }
    }

    /**
     * A picture as a library's colour file (squared and at most its size, Libraries.normalizeColor). In sRGB with 8 bits a
     * channel, reading it back from a PNG gives the same pixels, so it is encoded once. In other colours, or with more
     * bits, that rounds them (or their profile): it goes through a PNG first, as it always did, and a library made again
     * from its pack keeps its files.
     */
    internal fun saveColorPicture(b: Bitmap): String? {
        val plain = b.config == Bitmap.Config.ARGB_8888 && b.colorSpace == ColorSpace.get(ColorSpace.Named.SRGB)
        return (if (plain) Libraries.normalizeColor(b) else Libraries.normalizeColor(Store.png(b)))?.let(Store::saveColor)
    }

    /** The side to render Monet glyph [d] at: a picture's own (up to the largest Monet icon), else the usual canvas. */
    private fun monoSide(d: Drawable): Int = IconPacks.drawSide(d, MonoGenerator.CANVAS, moe.shiomi.hometint.core.Keys.MASK_MAX)

    /**
     * The whole 108 dp mask a themed-icon map's glyph [d] is drawn from, when it is one: an inset of −75 % of a picture,
     * so that launchers, which inset the glyph by 20 % within the icon, draw the mask over the whole icon (as HomeTint's
     * packs write it, IconPackBuild.glyph). Null for any other glyph.
     */
    private fun wholeMask(d: Drawable): Drawable? {
        val inner = (d as? InsetDrawable)?.drawable as? android.graphics.drawable.BitmapDrawable ?: return null
        val w = inner.intrinsicWidth
        return inner.takeIf { w > 0 && kotlin.math.abs(d.intrinsicWidth * 2.5f - w) <= 3f }
    }

    /**
     * Whether [d] is a Monet icon drawn in colour: an adaptive icon in today's theme colours ([theme]: a background of
     * one of them, a picture of one colour on it) whose monochrome layer is the same picture (IconPackBuild.themed), or
     * whose hands are its monochrome layers' own (a Monet clock). (A colour icon whose monochrome layer is its own
     * picture has a background of its own colour, or a picture of its own colours.)
     */
    private fun tintedGlyph(d: Drawable?, theme: Set<Int>): Boolean {
        val a = d as? AdaptiveIconDrawable ?: return false
        val back = when (val b = a.background) {
            is android.graphics.drawable.ColorDrawable -> b.color
            is android.graphics.drawable.ColorStateListDrawable -> b.colorStateList.defaultColor
            else -> return false
        }
        if (back !in theme) return false
        val m = monochromeOf(a) ?: return false
        val f = a.foreground ?: return false
        fun same(x: Bitmap?, y: Bitmap?) = x != null && y != null && (x === y || x.sameAs(y))
        // (A Monet clock, IconPackBuild.clockIcon: a layer list of hands, each its monochrome layer's own, tinted.)
        val glyph = if (f is android.graphics.drawable.LayerDrawable && m is android.graphics.drawable.LayerDrawable) {
            f.numberOfLayers > 0 && f.numberOfLayers == m.numberOfLayers &&
                (0 until f.numberOfLayers).all { same(layerBitmap(f.getDrawable(it)), layerBitmap(m.getDrawable(it))) }
        } else same((f as? android.graphics.drawable.BitmapDrawable)?.bitmap, (m as? android.graphics.drawable.BitmapDrawable)?.bitmap)
        return glyph && oneColour(f)
    }

    /** Whether [d] draws in one colour (a tinted picture): every pixel of it more than half opaque the same colour. */
    private fun oneColour(d: Drawable): Boolean = runCatching {
        val s = ONE_COLOUR_SIDE
        val b = createBitmap(s, s)
        d.setBounds(0, 0, s, s)
        d.draw(Canvas(b))
        val px = IntArray(s * s).also { b.getPixels(it, 0, s, 0, 0, s, s) }
        // (Colours as read back, not premultiplied: those of faint pixels a little off.)
        fun near(x: Int, y: Int) = (0..2).all { k -> kotlin.math.abs((x shr (8 * k) and 0xFF) - (y shr (8 * k) and 0xFF)) <= ONE_COLOUR_SLACK }
        val first = px.firstOrNull { it ushr 24 >= 0x80 } ?: return@runCatching false
        px.all { it ushr 24 < 0x80 || near(it, first) }
    }.getOrDefault(false)

    /** The system's palette today (system_accent1_0 to system_neutral2_1000): the colours themed icons are drawn in. */
    @android.annotation.SuppressLint("DiscouragedApi")
    private fun themeColors(ctx: Context): Set<Int> {
        val res = ctx.resources
        val tones = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)
        return listOf("accent1", "accent2", "accent3", "neutral1", "neutral2").flatMapTo(HashSet()) { p ->
            tones.mapNotNull { t -> res.getIdentifier("system_${p}_$t", "color", "android").takeIf { it != 0 }?.let { res.getColor(it, null) } }
        }
    }

    /** The picture a clock's layer [d] draws, through its wrappers (a hand's rotate). */
    private fun layerBitmap(d: Drawable?): Bitmap? = when (d) {
        is android.graphics.drawable.BitmapDrawable -> d.bitmap
        is android.graphics.drawable.DrawableWrapper -> layerBitmap(d.drawable)
        else -> null
    }

    /** An adaptive icon's monochrome layer (Android 13). */
    private fun monochromeOf(d: Drawable?): Drawable? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) (d as? AdaptiveIconDrawable)?.monochrome else null

    /** What a library a pack HomeTint made of one library holds, cut to what the conversion takes. */
    private class Exact(val icons: List<LibIcon>, val extras: PackExtras?, val cover: String?, val info: LibraryInfo)

    /**
     * The library pack [pack] holds as it is (PackAsset), when HomeTint made it of one library: its Monet and/or colour
     * icons as [content] says, every one or with [PackOptions.whole] off those of [apps] (and what goes with them), each
     * picture the pack's own. Null when the pack holds none.
     */
    private fun exact(ctx: Context, pack: String, content: Content, o: PackOptions, apps: List<AppEntry>): Exact? {
        val json = IconPacks.hometintAsset(ctx, pack) ?: return null
        val read = PackAsset.read(json) { drawable, color ->
            val bytes = IconPacks.file(ctx, pack, drawable) ?: return@read null
            if (color) Libraries.normalizeColor(bytes)?.let(Store::saveColor) else Libraries.normalize(bytes)?.let(Store::saveMask)
        } ?: return null
        val here = if (o.whole) null else apps.flatMapTo(HashSet()) { listOf(it.activityTarget, it.pkg) }
        val icons = read.icons.filter { (if (it.color) content.color else content.mono) && (here == null || it.target in here) }
        val targets = if (here == null) null else icons.mapNotNullTo(HashSet()) { it.target }
        val extras = read.extras?.only(content.mono, content.color, targets, icons.mapTo(HashSet()) { it.file })
        return Exact(icons, extras, read.cover, read.info)
    }

    /**
     * Library entry [lib] with what [i] (the library a pack held) says that [given] (the info the conversion was given)
     * leaves empty or can't say: designer, translations, the shape of its colour icons, its own id (unless a library here
     * has it: that one is the library, this one a copy). A name or description that is the library's own in one of its
     * languages (the pack shows it in the phone's) is its own main one again, with those in all its languages ([given]'s
     * lack the phone's, the pack's own there), and the pack's version its own.
     */
    internal fun withInfo(lib: LibraryRef, i: LibraryInfo, given: NewLibrary): LibraryRef {
        val m = Libraries.Meta.of(i)
        val id = m.id?.takeIf { given.libId == null && Store.config.libraries.none { l -> l.libId == it } }
        val names = setOfNotNull(m.name) + m.translations.values.mapNotNull { it.name }
        val descriptions = setOf(m.description) + m.translations.values.mapNotNull { it.description }
        val ownName = lib.name in names
        val ownDescription = lib.description.isEmpty() || lib.description in descriptions
        return lib.copy(
            name = m.name?.takeIf { it.isNotBlank() && ownName } ?: lib.name,
            author = lib.author.ifEmpty { m.author },
            description = if (ownDescription) m.description.ifEmpty { lib.description } else lib.description,
            version = if (m.version.isNotEmpty() && (lib.version.isEmpty() || lib.version == given.version)) m.version else lib.version,
            license = lib.license.ifEmpty { m.license }, homepage = lib.homepage ?: m.homepage,
            shape = if (lib.shape == ColorShape.KEEP) m.shape else lib.shape, designer = lib.designer.ifEmpty { m.designer },
            translations = texts(if (ownName) m.translations else given.translations, if (ownDescription) m.translations else given.translations),
            libId = id ?: lib.libId,
        )
    }

    /** Texts in other languages: the names of [names], the descriptions of [descriptions]. */
    private fun texts(names: Map<String, LocalText>, descriptions: Map<String, LocalText>): Map<String, LocalText> =
        (names.keys + descriptions.keys).associateWith { LocalText(names[it]?.name, descriptions[it]?.description) }
            .filterValues { it.name != null || it.description != null }

    /**
     * What a library converted from the pack [meta] tells of is called in other languages: as the pack is, its names while
     * [name] is the pack's own and its descriptions while [description] is. When the pack has another form of the
     * language these two are read in ([locale]: Traditional Chinese on a phone in Simplified), which would be shown for
     * want of this one, this one is named too.
     */
    internal fun packTexts(meta: IconPacks.Meta, name: String, description: String, locale: java.util.Locale): Map<String, LocalText> {
        val none = emptyMap<String, LocalText>()
        val out = texts(
            if (name == meta.name) meta.translations else none,
            if (meta.description.isEmpty() || description == meta.description) meta.translations else none,
        )
        if (Safe.pickLanguage(out.keys, locale) == null) return out
        val own = Safe.languageTag(locale.language + "-" + locale.country) ?: return out
        return mapOf(own to LocalText(name, description.ifEmpty { null })) + (out - own)
    }

    /** Hour, minute and second hands turn; the rest stands. */
    private val LibraryZip.ClockRole.turnsHand: Boolean
        get() = this == LibraryZip.ClockRole.HOUR || this == LibraryZip.ClockRole.MINUTE ||
            this == LibraryZip.ClockRole.SECOND

    /** The level Launcher3 gives a clock's hand of [role] at the time [tag] says its pictures show (ClockDrawableWrapper). */
    private fun clockLevel(tag: IconPacks.ClockTag, role: LibraryZip.ClockRole): Int = when (role) {
        LibraryZip.ClockRole.HOUR -> tag.minute
        LibraryZip.ClockRole.MINUTE -> tag.hour * 60
        else -> 0
    }

    /**
     * [list] with each layer in its whole bounds. Nested, as layer lists are by default, a layer sits inside the padding
     * of the layers before it, and an inset layer reports its inset as padding once it has bounds; a drawable copied
     * from the resources' cache has its layers' bounds, so a clock's hands would be placed (and its size measured) by
     * how the last copy was drawn. HomeTint writes its clocks stacked (IconPackBuild.clockIcon).
     */
    private fun stacked(list: android.graphics.drawable.LayerDrawable) {
        list.paddingMode = android.graphics.drawable.LayerDrawable.PADDING_MODE_STACK
    }

    /** The role of layer [i] of clock [tag]. */
    private fun clockRole(tag: IconPacks.ClockTag, i: Int): LibraryZip.ClockRole = when (i) {
        tag.hourIndex -> LibraryZip.ClockRole.HOUR
        tag.minuteIndex -> LibraryZip.ClockRole.MINUTE
        tag.secondIndex -> LibraryZip.ClockRole.SECOND
        else -> LibraryZip.ClockRole.STATIC
    }

    /**
     * Clock [tag]'s layer list (an adaptive icon's foreground, or the drawable itself) with its hands at the time it shows,
     * its layers stacked ([stacked]).
     */
    private fun clockList(d: Drawable, tag: IconPacks.ClockTag): android.graphics.drawable.LayerDrawable? {
        val list = ((d as? AdaptiveIconDrawable)?.foreground ?: d) as? android.graphics.drawable.LayerDrawable ?: return null
        if (list.numberOfLayers > LibraryZip.MAX_CLOCK_LAYERS) return null
        stacked(list)
        for (i in 0 until list.numberOfLayers) list.getDrawable(i)?.level = clockLevel(tag, clockRole(tag, i))
        return list
    }

    /**
     * Clock [tag]'s drawable; of a pack HomeTint made ([hometint]) without the colour it puts behind a see-through face
     * (IconPackBuild.clockIcon), which isn't the clock's. In dark mode with [night].
     */
    private fun clockDrawable(ctx: Context, pack: String, tag: IconPacks.ClockTag, hometint: Boolean, night: Boolean = false): Drawable? {
        val d = IconPacks.denseDrawable(ctx, pack, tag.drawable, night)
        // (Its Monet clocks, "ht_km_…", have a theme colour of their own there.)
        if (!hometint || d !is AdaptiveIconDrawable || !tag.drawable.startsWith("ht_k_")) return d
        val back = d.background
        val own = when {
            back is android.graphics.drawable.ColorDrawable -> android.graphics.Color.TRANSPARENT.toDrawable()
            back is android.graphics.drawable.LayerDrawable && back.numberOfLayers == 2 && back.getDrawable(0) is android.graphics.drawable.ColorDrawable -> back.getDrawable(1)
            else -> return d
        }
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) AdaptiveIconDrawable(own, d.foreground, d.monochrome)
        else AdaptiveIconDrawable(own, d.foreground)
    }

    /** Clock [tag]'s whole icon as it stands at the time it shows, at the size colour icons are drawn. */
    internal fun clockPicture(ctx: Context, pack: String, tag: IconPacks.ClockTag, hometint: Boolean): Bitmap? {
        val d = clockDrawable(ctx, pack, tag, hometint) ?: return null
        clockList(d, tag) ?: return null
        return draw(d, IconPacks.drawSide(d, IconPacks.PICTURE_MAX, IconPacks.PICTURE_MAX))
    }

    /**
     * Clock [tag]'s layers, each as it stands at the time the clock shows: colour layers ([Content.color]) in a colour
     * icon's space (an adaptive icon's background, then its foreground's layers, cut to its visible part; a layer list's
     * as they are), and Monet layers ([Content.mono]) of an adaptive icon's monochrome layer list, at the size Monet
     * icons have their canvas. As in dark mode with [night]. Null when it isn't a clock of layers.
     */
    private fun clockLayers(ctx: Context, pack: String, tag: IconPacks.ClockTag, content: Content, hometint: Boolean, night: Boolean = false):
        Pair<List<PackExtras.ClockLayer>, List<PackExtras.ClockLayer>>? {
        val d = clockDrawable(ctx, pack, tag, hometint, night) ?: return null
        val list = clockList(d, tag) ?: return null
        val adaptive = d as? AdaptiveIconDrawable
        // (Its pictures at their own size: an adaptive icon's visible part is its layers' pictures' colour-icon space.)
        val size = IconPacks.drawSide(d, PACK_SIZE, IconPacks.PICTURE_MAX)
        /**
         * [l] drawn on a colour icon's canvas: an adaptive layer half as large again, its middle shown, laid out as
         * AdaptiveIconDrawable lays out its layers. An inset layer whose picture comes out a pixel past the canvas on
         * every side shows it on the canvas: its inset is a sixth stored a hair under 1/6 (HomeTint's packs before
         * 1.0.3 among them, IconPackBuild.SIXTH_PERCENT), which InsetDrawable rounds down.
         */
        fun flat(l: Drawable): String? = runCatching {
            val b = createBitmap(size, size)
            if (adaptive != null) {
                val c = size / 2
                val half = (size / (ADAPTIVE_VIEWPORT * 2)).toInt()
                l.setBounds(c - half, c - half, c + half, c + half)
                (l as? InsetDrawable)?.drawable?.let { inner ->
                    val r = inner.bounds
                    if (r.left == -1 && r.top == -1 && r.right == size + 1 && r.bottom == size + 1) inner.setBounds(0, 0, size, size)
                }
            } else l.setBounds(0, 0, size, size)
            l.draw(Canvas(b))
            saveColorPicture(b)
        }.getOrNull()
        val colour = ArrayList<PackExtras.ClockLayer>()
        if (content.color) {
            // (A clear background is none.)
            adaptive?.background?.takeUnless { (it as? android.graphics.drawable.ColorDrawable)?.alpha == 0 }?.let { bg -> colour += PackExtras.ClockLayer(LibraryZip.ClockRole.BACKGROUND, flat(bg) ?: return null) }
            for (i in 0 until list.numberOfLayers) {
                val l = list.getDrawable(i) ?: return null
                colour += PackExtras.ClockLayer(clockRole(tag, i), flat(l) ?: return null)
            }
        }
        val mono = ArrayList<PackExtras.ClockLayer>()
        val monoList = (monochromeOf(adaptive) as? android.graphics.drawable.LayerDrawable)?.also(::stacked)
        if (content.mono && monoList != null && monoList.numberOfLayers == list.numberOfLayers) {
            val monoSize = monoSide(monoList)
            for (i in 0 until monoList.numberOfLayers) {
                val l = monoList.getDrawable(i) ?: return null
                // (A clear layer stands in for a hand the Monet clock hasn't: IconPackBuild.clockIcon.)
                if ((l as? android.graphics.drawable.ColorDrawable)?.alpha == 0) continue
                val role = clockRole(tag, i)
                l.level = clockLevel(tag, role)
                val bytes = runCatching { Glyphs.render(l, monoSize) }.getOrNull() ?: return null
                mono += PackExtras.ClockLayer(role, Store.saveMask(bytes))
            }
        }
        return colour to mono
    }

    /**
     * A themed-icon map's clock ([tag]: its layer list, or an adaptive icon's foreground one) as Monet layers: each layer
     * as it stands at the time it shows, placed as launchers place a themed-icon map's glyph (its middle 40 %).
     */
    private fun themedClockLayers(ctx: Context, pack: String, tag: IconPacks.ClockTag): List<PackExtras.ClockLayer>? {
        val d = IconPacks.drawable(ctx, pack, tag.drawable) ?: return null
        val list = clockList(d, tag) ?: return null
        return (0 until list.numberOfLayers).map { i ->
            val l = list.getDrawable(i) ?: return null
            val bytes = runCatching { Glyphs.render(InsetDrawable(l, 0.3f)) }.getOrNull() ?: return null
            PackExtras.ClockLayer(clockRole(tag, i), Store.saveMask(bytes))
        }
    }

    /**
     * What a library converted from [pack] keeps of it (PackExtras): its [fallback]'s pictures as colour files (as the
     * pack has them), and for each package [covered] the entry points the pack names ([entryPoints]) and those of its
     * apps here; null when that is nothing.
     */
    private fun packExtras(
        ctx: Context, pack: String, fallback: IconPacks.Fallback?, entryPoints: Map<String, List<String>>, covered: Map<String, Set<String>>,
    ): PackExtras? {
        fun file(name: String) = IconPacks.picture(ctx, pack, name)?.let(::saveColorPicture)
        val f = fallback?.let { fb ->
            PackExtras.Fallback(fb.backs.mapNotNull(::file), fb.mask?.let(::file), fb.upon?.let(::file), fb.scale)
                .takeIf { it.backs.isNotEmpty() || it.mask != null || it.upon != null }
        }
        val components = LinkedHashMap<String, List<String>>()
        var n = 0
        for ((pkg, here) in covered) {
            val all = (entryPoints[pkg].orEmpty() + here).distinct().take(PackExtras.MAX_COMPONENTS - n)
            if (all.isNotEmpty()) components[pkg] = all
            n += all.size
            if (n >= PackExtras.MAX_COMPONENTS) break
        }
        return PackExtras(f, components = components).takeIf { !it.isEmpty }
    }

    /**
     * A pack icon's Monet icon (mask): with [direct], a monochrome pack's glyph ([themedGlyph] from its themed-icon map,
     * else the one in [full]), its shape (alpha) as it is, placed like every Monet icon (centred, the size HomeTint's
     * glyphs have), since packs draw theirs on canvases of their own; otherwise generated from [full] ([mode]).
     */
    private fun packMask(full: Drawable?, themedGlyph: Drawable?, direct: Boolean, mode: GenMode): Bitmap? = if (direct) {
        (themedGlyph ?: full?.let(::glyphOf))?.let { draw(it, GLYPH_SOURCE) }?.let { runCatching { MonoGenerator.fromBitmap(it, GenMode.SILHOUETTE) }.getOrNull() }
    } else {
        full?.let { draw(it, MONO_SOURCE) }?.let { runCatching { MonoGenerator.fromBitmap(it, mode) }.getOrNull() }
    }

    /**
     * App [e]'s icon as a library converted from [pack] would hold it, at [size]: with Monet icons, the Monet icon made
     * as the conversion makes it ([themed]: its themed-icon map's glyph, by target; else its adaptive icon's monochrome
     * layer; [direct]: the pack's glyph; none generated from a pack HomeTint made, [hometint]), drawn in the wallpaper's
     * themed colours; colour icons only, the pack's drawable. Null when the pack has no icon for it.
     */
    @WorkerThread
    fun packPreview(ctx: Context, pack: String, index: IconPacks.Index, themed: Map<String, IconPacks.Themed>, e: AppEntry,
                    content: Content, direct: Boolean, size: Int, hometint: Boolean = false): Bitmap? {
        val item = index.item(e.pkg, e.component.className)
        val full = item?.let { IconPacks.drawable(ctx, pack, it.drawable) }
        if (!content.mono) return full?.let { draw(it, size) }
        val glyph = (themed[e.activityTarget] ?: themed[e.pkg])?.let { IconPacks.drawable(ctx, pack, it.drawable) }
        fun rendered(m: Drawable) = runCatching { Glyphs.render(m) }.getOrNull()?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        // (As createFromPack makes them: themedMask, generatedMask.)
        val mask = when {
            glyph != null -> wholeMask(glyph)?.let(::rendered) ?: packMask(null, glyph, true, Store.config.genMode)
            else -> monochromeOf(full)?.takeIf { !direct }?.let(::rendered)
                ?: if (hometint) null else packMask(full, null, direct, Store.config.genMode)
        } ?: return null
        return Previews.themed(ctx, mask.toDrawable(ctx.resources), size)
    }

    /** App [e]'s own icon as pack [pack] draws apps it has no icon for ([f]: its back plate, mask…), at [size]. */
    @WorkerThread
    fun masked(ctx: Context, pack: String, f: IconPacks.Fallback, e: AppEntry, size: Int): Bitmap? =
        Resolver.rawIcon(ctx.packageManager, e.info)?.let { IconPacks.masked(ctx, pack, f, it, size, e.pkg) }

    /** App [e]'s own icon in full colour, as a library's colour icon takes it, at [size]. */
    @WorkerThread
    fun colorPreview(ctx: Context, e: AppEntry, size: Int): Bitmap? = Resolver.rawIcon(ctx.packageManager, e.info)?.let { draw(it, size) }

    /** The glyph in a monochrome pack's drawable: an adaptive icon's monochrome layer, else its foreground; else itself. */
    private fun glyphOf(d: Drawable): Drawable =
        if (d is AdaptiveIconDrawable) {
            (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) d.monochrome else null) ?: d.foreground ?: d
        } else d

    internal fun draw(d: Drawable, size: Int): Bitmap? = runCatching {
        WholeIcon.of(d, size)?.let { return@runCatching it }
        val b = createBitmap(size, size)
        AdaptiveDraw.draw(d, Canvas(b), size, null)
        b
    }.getOrNull()

    /**
     * Every icon of a pack as target -> (label, item): the first drawable named for a package covers the package (so
     * apps installed later are covered too); another one for one of its activities covers that activity; packages only
     * in the themed-icon map ([themed]) come last, without an item.
     */
    internal fun wholeTargets(items: List<IconPacks.Item>, themed: Map<String, IconPacks.Themed>): LinkedHashMap<String, Pair<String, IconPacks.Item?>> {
        val todo = LinkedHashMap<String, Pair<String, IconPacks.Item?>>()
        for (item in items) {
            for (t in item.components.mapNotNull { packTarget(it) }) {
                val pkg = t.substringBefore('/')
                val label = item.name ?: Safe.text(item.drawable, 120)
                if (pkg !in todo) todo[pkg] = label to item
                else if ('/' in t && t !in todo && todo[pkg]?.second?.drawable != item.drawable) todo[t] = label to item
            }
        }
        for ((pkg, t) in themed) if (pkg !in todo) todo[pkg] = (t.name ?: pkg) to null
        return todo
    }

    /** "ComponentInfo{pkg/act}" (an icon pack's appfilter entry) as a target "pkg/act" (".act" made full); null if invalid. */
    internal fun packTarget(component: String): String? {
        val inner = component.trim().removePrefix("ComponentInfo{").removeSuffix("}")
        val pkg = inner.substringBefore('/')
        if (!Safe.isPackage(pkg)) return null
        val act = inner.substringAfter('/', "").let { if (it.startsWith(".")) pkg + it else it }
        return if (act.isEmpty()) pkg else Safe.target("$pkg/$act") ?: pkg
    }

    private const val PACK_SIZE = 512
    /** AdaptiveIconDrawable's share of its layers that shows (1 / (1 + 2 × its 25 % extra inset)), as it computes it. */
    private const val ADAPTIVE_VIEWPORT = 1f / (1 + 2 * 0.25f)
    /** The side oneColour draws a picture at (px), and how far apart (of 255) its colours may be and still be one. */
    private const val ONE_COLOUR_SIDE = 96
    private const val ONE_COLOUR_SLACK = 6
    private const val MONO_SOURCE = 256
    /** A monochrome pack's glyph is drawn at this size before it is placed. */
    private const val GLYPH_SOURCE = 384

    /** App [e]'s Monet icon as HomeTint shows it (a PNG mask) and what gave it ([Resolver.Source.RULE_FILE]: its own mask). */
    private fun currentMask(ctx: Context, e: AppEntry, rule: AppRule?, rules: Rules): Pair<ByteArray, Resolver.Source>? {
        if (rule?.kind == Rules.Kind.FILE) {
            rule.arg?.let { id -> File(Store.iconsDir, "$id.png").takeIf { it.isFile }?.let { return it.readBytes() to Resolver.Source.RULE_FILE } }
        }
        val r = Resolver.resolve(ctx, e.component, e.info, rules, Store.localFiles)
        val glyph = r.glyph?.let { if (r.scale != 1f && it is InsetDrawable) it.drawable else it } ?: return null
        return Glyphs.render(glyph) to r.source
    }

    /** What gave an app its Monet icon, as far as where it came from goes. */
    internal enum class Gave { OWN_MASK, LIBRARY, OTHER }

    /**
     * Which library an app's Monet icon came from ([activityTarget] and [pkg]: the app's entry point and package), if
     * another one gave it: a mask set for the app from a library ([Gave.OWN_MASK], its rule's origin), or the applied
     * library the source order took it from ([Gave.LIBRARY]; [owners] as Store.libraryOwners lists them: the entry point
     * first, then the package). Not HomeTint's own saved library (it has no versions). An icon of [self] (a new version
     * of the same library) keeps the origin it had ([selfIcons]). [icons]: a library's icons by id.
     */
    internal fun origin(
        c: Config, activityTarget: String, pkg: String, rule: AppRule?, gave: Gave, owners: Map<String, Pair<String, String>>,
        self: String?, selfIcons: List<LibIcon>, icons: (String) -> List<LibIcon> = Store::libraryIcons,
    ): LibFrom? {
        val (libId, file, key) = when (gave) {
            Gave.OWN_MASK -> {
                val o = rule?.origin?.takeIf { it.kind == Origin.KIND_LIBRARY } ?: return null
                Triple<String, String, String?>(o.library ?: return null, rule.arg ?: return null, null)
            }
            Gave.LIBRARY -> {
                val key = if (activityTarget in owners) activityTarget else pkg
                val (lib, f) = owners[key] ?: return null
                Triple<String, String, String?>(lib, f, key)
            }
            Gave.OTHER -> return null
        }
        val lib = c.libraries.firstOrNull { it.id == libId } ?: return null
        if (lib.saved) return null
        fun pick(list: List<LibIcon>): LibIcon? {
            val same = list.filter { !it.color && it.file == file }
            return same.firstOrNull { it.target == key || it.target == activityTarget || it.target == pkg } ?: same.firstOrNull()
        }
        if (libId == self) return pick(selfIcons)?.from
        val icon = pick(icons(libId))
        return LibFrom(lib.id, lib.libId, lib.community, lib.version, file, icon?.target ?: key, icon?.name.orEmpty())
    }

    /**
     * The Monet icon a library made here takes from [now] (another library's new icon) in place of its [icon]: the same
     * file when [icon] was that library's file as it was (a mask set from a library is copied as it is), else drawn as
     * [create] draws a glyph from an applied library.
     */
    @WorkerThread
    internal fun ownCopy(ctx: Context, icon: LibIcon, now: LibIcon): String {
        if (icon.file == icon.from?.file) return now.file
        val b = Store.mask(now.file) ?: return now.file
        return Store.saveMask(Glyphs.render(b.toDrawable(ctx.resources)))
    }

    /** The app's own icon, full colour, as a square PNG: drawn as the create page shows it (no black where it is clear). */
    private fun currentColor(ctx: Context, e: AppEntry): ByteArray? = colorPreview(ctx, e, CURRENT_SIZE)?.let(Store::png)

    private const val CURRENT_SIZE = 256
}
