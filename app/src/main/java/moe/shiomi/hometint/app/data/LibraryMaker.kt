// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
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
import moe.shiomi.hometint.core.GenMode
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules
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
    ) {
        companion object {
            fun of(lib: LibraryRef) = NewLibrary(lib.name, lib.author, lib.description, lib.version, lib.license, lib.homepage, lib.shape, lib.libId)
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
        val all = made.whole && content == Content.MONO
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
    data class PackInfo(val name: String, val version: String, val versionCode: Long) {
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
        license = info.license, homepage = info.homepage, shape = info.shape, cover = cover,
        libId = info.libId ?: newLibId(), source = source,
    )

    /**
     * A library of these apps' icons as HomeTint shows them now, each matched to its app: to share (it starts
     * switched off, so nothing changes here). Monet icons: own masks are copied as they are, other glyphs are drawn
     * without the app's size setting (a per-app setting, as with every library). Colour icons: the app's own icon.
     * A Monet icon that comes from another library records which (LibIcon.from), so that library's later changes to it
     * can be offered here (Provenance); [self]: the library this makes a new version of, whose own records carry over.
     */
    @WorkerThread
    internal fun create(ctx: Context, info: NewLibrary, content: Content, apps: List<AppEntry>, progress: (Int) -> Unit, self: String? = null): Made {
        val c = Store.config
        val rules = Store.previewRules(c)
        val owners = Store.libraryOwners(c, null)
        val selfIcons = self?.let { Store.libraryIcons(it) }.orEmpty()
        val icons = ArrayList<LibIcon>()
        for (e in apps) {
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
                    icons += LibIcon(e.label, Store.saveMask(bytes), target, from = from)
                }
            }
            if (content.color) {
                runCatching { currentColor(ctx, e) }.getOrNull()?.let { icons += LibIcon(e.label, Store.saveColor(it), target, color = true) }
            }
            if (icons.size % 10 == 0) progress(icons.size)
        }
        val installed = launcherActivities(ctx).keys
        return Made(icons) { id, _ -> madeEntry(id, info, icons, LibSource(LibSource.CREATED, mono = content.mono, color = content.color), installed) }
    }

    /**
     * A library from an installed icon pack: each app's colour icon is the pack's drawable for it, and with
     * [Content.mono] a Monet icon: the drawable itself when the pack's icons are monochrome ([PackOptions.direct], e.g.
     * Lawnicons), else generated from it (the global generation mode), as an app page does with a pack icon. The apps on
     * this phone that the pack covers, or with [PackOptions.whole] every icon in it (matched by package, so apps
     * installed later are covered too). Colour icons of [apps] the pack has no icon for: their own icons as the pack draws
     * such apps (its back plate and mask, [masked]), when it has that. Beside its icons the library keeps what icon packs
     * made from it need of the pack ([PackExtras]): with colour icons, the pack's back plate, mask and picture on top and
     * its calendars' day icons; every entry point the pack names for the packages it covers.
     */
    @WorkerThread
    internal fun createFromPack(ctx: Context, info: NewLibrary, content: Content, o: PackOptions, apps: List<AppEntry>, progress: (Int) -> Unit): Made {
        val pack = o.pack
        val contents = IconPacks.contents(ctx, pack)
        val items = contents.items
        val index = IconPacks.Index(items)
        val fallback = contents.fallback?.takeIf { content.color }
        // A themed-icon map (Lawnicons) names each package's glyph; the first entry for a package counts.
        val themed = if (o.direct && content.mono) IconPacks.themed(ctx, pack).reversed().associateBy { it.pkg } else emptyMap()
        val mode = Store.config.genMode
        val icons = ArrayList<LibIcon>()
        // (For PackExtras: the packages covered, with the entry points of the apps here, and calendars' day icons.)
        val covered = LinkedHashMap<String, MutableSet<String>>()
        val calendars = LinkedHashMap<String, List<String>>()
        val calendarIndex = if (content.color && contents.calendars.isNotEmpty()) IconPacks.Index(contents.calendars) else null
        /** The colour files of the pack's day icons [prefix]1 to [prefix]31; null unless it has all of them. */
        fun days(prefix: String): List<String>? = (1..PackExtras.DAYS).map { d ->
            IconPacks.drawable(ctx, pack, prefix + d)?.let { draw(it, PACK_SIZE) }?.let { Store.saveColor(Store.png(it)) } ?: return null
        }
        /** One app or activity: the pack's drawable as the colour icon, its glyph (or one generated from it) as the Monet icon. */
        fun make(target: String, label: String, item: IconPacks.Item?, useThemed: Boolean) {
            val full = item?.let { IconPacks.drawable(ctx, pack, it.drawable) }
            if (content.color && full != null) draw(full, PACK_SIZE)?.let { icons += LibIcon(label, Store.saveColor(Store.png(it)), target, color = true) }
            if (!content.mono) return
            val glyph = themed[target.substringBefore('/')]?.takeIf { useThemed }?.let { IconPacks.drawable(ctx, pack, it.drawable) }
            packMask(full, glyph, o.direct, mode)?.let { icons += LibIcon(label, Store.saveMask(it), target) }
        }
        if (o.whole) {
            val todo = wholeTargets(items, themed)
            var n = 0
            for ((target, v) in todo) {
                make(target, v.first, v.second, useThemed = '/' !in target)
                covered.getOrPut(target.substringBefore('/')) { LinkedHashSet() }
                if (++n % 25 == 0) progress(icons.size)
                if (icons.size >= Config.MAX_LIBRARY_ICONS - 2) break
            }
            // Calendars: under the target their colour icon has (their entry point, else their package).
            if (calendarIndex != null) {
                val colored = icons.filter { it.color }.mapNotNullTo(HashSet()) { it.target }
                for (cal in contents.calendars) {
                    val t = cal.components.firstNotNullOfOrNull { packTarget(it) } ?: continue
                    val key = t.takeIf { it in colored } ?: t.substringBefore('/').takeIf { it in colored } ?: continue
                    if (key !in calendars) days(cal.drawable)?.let { calendars[key] = it }
                }
            }
        } else {
            for ((n, e) in apps.withIndex()) {
                val item = index.item(e.pkg, e.component.className)
                val target = Apps.targetOf(e)
                val before = icons.size
                if (item != null || e.pkg in themed) make(target, e.label, item, useThemed = true)
                if (item == null && fallback != null) {
                    masked(ctx, pack, fallback, e, PACK_SIZE)?.let { icons += LibIcon(e.label, Store.saveColor(Store.png(it)), target, color = true) }
                }
                if (icons.size > before) {
                    covered.getOrPut(e.pkg) { LinkedHashSet() } += e.component.className
                    calendarIndex?.item(e.pkg, e.component.className)?.let { cal -> if (target !in calendars) days(cal.drawable)?.let { calendars[target] = it } }
                }
                if (n % 10 == 0) progress(icons.size)
            }
        }
        val versionCode = PackInfo.of(ctx, pack)?.versionCode ?: 0
        val source = LibSource(LibSource.PACK, pack, versionCode, content.mono, content.color, o.whole, o.direct)
        val installed = launcherActivities(ctx).keys
        val extras = packExtras(ctx, pack, fallback, calendars, IconPacks.entryPoints(items), covered)
        return Made(icons, extras = extras) { id, _ -> madeEntry(id, info, icons, source, installed) }
    }

    /**
     * What a library converted from [pack] keeps of it (PackExtras): its [fallback]'s pictures drawn as colour files, the
     * [calendars] made, and for each package [covered] the entry points the pack names ([entryPoints]) and those of its
     * apps here; null when that is nothing.
     */
    private fun packExtras(
        ctx: Context, pack: String, fallback: IconPacks.Fallback?, calendars: Map<String, List<String>>,
        entryPoints: Map<String, List<String>>, covered: Map<String, Set<String>>,
    ): PackExtras? {
        fun file(name: String) = IconPacks.drawable(ctx, pack, name)?.let { draw(it, PACK_SIZE) }?.let { Store.saveColor(Store.png(it)) }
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
        return PackExtras(f, calendars, components).takeIf { !it.isEmpty }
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
     * as the conversion makes it ([direct]: the pack's glyph; [themed]: its themed-icon map), drawn in the wallpaper's
     * themed colours; colour icons only, the pack's drawable. Null when the pack has no icon for it.
     */
    @WorkerThread
    fun packPreview(ctx: Context, pack: String, index: IconPacks.Index, themed: Map<String, IconPacks.Themed>, e: AppEntry,
                    content: Content, direct: Boolean, size: Int): Bitmap? {
        val item = index.item(e.pkg, e.component.className)
        val full = item?.let { IconPacks.drawable(ctx, pack, it.drawable) }
        if (!content.mono) return full?.let { draw(it, size) }
        val glyph = themed[e.pkg]?.takeIf { direct }?.let { IconPacks.drawable(ctx, pack, it.drawable) }
        val mask = packMask(full, glyph, direct, Store.config.genMode) ?: return null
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

    private fun draw(d: Drawable, size: Int): Bitmap? = runCatching {
        val b = createBitmap(size, size)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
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

    /** The app's own icon, full colour, as a square PNG. */
    private fun currentColor(ctx: Context, e: AppEntry): ByteArray? {
        val d = Resolver.rawIcon(ctx.packageManager, e.info) ?: return null
        val size = 256
        val b = createBitmap(size, size)
        d.setBounds(0, 0, size, size)
        d.draw(Canvas(b))
        return Store.png(b)
    }

}
