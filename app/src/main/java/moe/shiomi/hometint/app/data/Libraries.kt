// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.R
import moe.shiomi.hometint.app.CommunityFeature
import moe.shiomi.hometint.app.data.LibraryMaker.Content
import moe.shiomi.hometint.app.data.LibraryMaker.NewLibrary
import moe.shiomi.hometint.app.data.LibraryMaker.PackOptions
import moe.shiomi.hometint.app.data.LibraryMaker.create
import moe.shiomi.hometint.app.data.LibraryMaker.createFromPack
import moe.shiomi.hometint.app.data.LibraryMaker.packUpdate
import moe.shiomi.hometint.app.data.PackExtras.Companion.turns
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.MonoGenerator
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Dedupe
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.ImageHeader
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.PngCompress
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.SystemApps
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONObject

/**
 * Icon libraries (format: docs/LIBRARY_FORMAT.md, for authors docs/CREATING_LIBRARIES.md). A library can hold Monet
 * icons (monochrome glyphs, the home-screen kind) and colour icons (like an icon pack's), matched to apps by package
 * name: "<package>/monochrome.png" and "<package>/icon.png", "<package>/<Activity>_monochrome.png" and "_icon.png" for
 * one entry point; "aliases" let another app use a folder's files. Its info (name, author, description, version,
 * license, homepage, suggested shape, translations) is in "hometint-library.json". Fields are only ever added (an
 * older HomeTint ignores the ones it doesn't know) and a higher "format" is read as far as it is understood. Zips without it import as before: Monet
 * icons only, matched by the system-redraw layout or a file named after the package; the rest can be picked by hand.
 *
 * Everything in a zip is someone else's: paths and targets are checked (Safe), text is cleaned, images larger than
 * [MAX_IMAGE_SIDE] are refused before they are decoded, and every image is drawn again as a PNG of our own, so
 * nothing of the original file reaches the launcher or the system.
 */

object Libraries {
    /** The zip holds no usable PNG / WebP image. */
    class NoIconsException : IllegalArgumentException("no icons")

    /** Another system's theme whose icons are encrypted (a paid ColorOS theme): nothing of it can be read. */
    class LockedThemeException : IllegalArgumentException("theme encrypted")

    /**
     * The zip is past a limit: its aliases would add more icons than any library needs ([LibraryZip.MAX_ALIASED], as the
     * community server refuses them), or its pictures more bytes than an import reads. Nothing is installed.
     */
    class TooLargeException(what: String) : IllegalArgumentException("too large: $what")

    /**
     * The running job, outside any screen: leaving the page, rotating or switching panes doesn't cancel it. Compose
     * reads the state; [finished] holds the last outcome, with what it was and which page says it, until that page has
     * shown it (a new job drops an outcome nobody saw).
     */
    object Task {
        var running by mutableStateOf(false)
            private set
        var progress by mutableStateOf(Progress(0))
            private set
        enum class Kind { INSTALL, CREATE, CONVERT, UPDATE }

        /**
         * What the running (or last) job does: install a zip, make a library of apps' icons, convert an icon pack, or
         * update an installed library in place.
         */
        var kind by mutableStateOf(Kind.INSTALL)
            private set

        /** The installed library the running job updates, if it updates one. */
        var replacing by mutableStateOf<String?>(null)
            private set

        /** The page that says how the running job went ([Finished.owner]). */
        var owner by mutableStateOf<String?>(null)
            private set

        /**
         * A job's outcome: [kind], the library it updated ([replace]) and the page that says how it went ([owner]:
         * [OWNER_START] for an update started on the start page, [OWNER_PACKS] for a library installed to be made into an
         * icon pack, else null: the libraries page, which says it for every other job; both can be on screen side by side).
         */
        class Finished(val result: Result<LibraryRef>, val kind: Kind, val owner: String?, val replace: String?)

        var finished by mutableStateOf<Finished?>(null)
        const val OWNER_START = "start"
        const val OWNER_PACKS = "packs"

        /** What the last update changed, for its Undo. */
        @Volatile
        var undo: UpdateUndo? = null
            set(value) {
                field = value
                undoAt = SystemClock.elapsedRealtime()
            }

        @Volatile
        private var undoAt = 0L

        /** [undo] while the files it brings back are surely still there (UiTasks.UNDO_MS): the outcome may be said hours later. */
        fun freshUndo(): UpdateUndo? = undo?.takeIf { SystemClock.elapsedRealtime() - undoAt <= UiTasks.UNDO_MS }

        private val main = Handler(Looper.getMainLooper())

        /**
         * [community]: the catalog entry the zip came from (docs/COMMUNITY.md), recorded on the library. [replace]: the
         * installed library this zip updates (its icons replaced, its place, switch and choices kept). [asPack]: then
         * made into an icon pack of its own (LibraryPacks), the library itself staying switched off. [use]: used at once, before
         * the others ([Config.using]); apps set one by one keep their setting. [content]: what a
         * Huawei / Honor theme's icons become ([Inspection.theme]: Monet icons generated from them, as when converting
         * an icon pack, the colour icons themselves, or both); other zips install what they hold.
         */
        fun install(ctx: Context, inspection: Inspection, community: String? = null, replace: String? = null, asPack: Boolean = false,
                    from: String? = null, content: Content = Content.COLOR, use: Boolean = false) {
            val app = ctx.applicationContext
            val id = Safe.communityId(community)
            val then: ((LibraryRef) -> Unit)? = when {
                asPack -> ({ ref -> LibraryPacks.install(app, ref.id) })
                use && replace == null -> ({ ref -> Store.update { it.using(ref.id) } })
                else -> null
            }
            run(app, inspection.title(app.resources.configuration.locales[0]), if (replace != null) Kind.UPDATE else Kind.INSTALL, replace, if (asPack) OWNER_PACKS else from, then) { p -> fromZip(app, inspection, id, content, progress = p).copy(zip = true) }
        }

        /**
         * Library [own]'s icons that came from library [source] made what they are there now (Provenance.applied): a new
         * version of [own], with Undo. [from]: the page that says how it went.
         */
        fun applySource(ctx: Context, own: String, source: String, from: String? = null) {
            val app = ctx.applicationContext
            run(app, nameOf(app, own), Kind.UPDATE, own, from) { _ ->
                val c = Store.config
                val o = c.libraries.firstOrNull { it.id == own } ?: throw IllegalStateException("library removed")
                val s = c.libraries.firstOrNull { it.id == source } ?: throw IllegalStateException("library removed")
                val icons = Provenance.applied(o, Store.libraryIcons(own), s, Store.libraryIcons(source), c.libraries) { icon, now ->
                    LibraryMaker.ownCopy(app, icon, now)
                }
                val installed = launcherActivities(app).keys
                Made(icons, extras = Store.packExtras(own)) { id, old ->
                    val base = old ?: o
                    base.copy(id = id, version = moe.shiomi.hometint.format.Versions.next(base.version), count = icons.count { !it.color },
                        color = icons.count { it.color },
                        matched = matched(icons.mapNotNull { it.target }, installed))
                }
            }
        }

        /**
         * A library of [apps]' icons: as HomeTint shows them now, or from icon pack [pack]; [replace]: updates that library.
         * [ended]: told on the main thread whether it was made.
         */
        fun create(ctx: Context, info: NewLibrary, content: Content, apps: List<AppEntry>, pack: PackOptions? = null, replace: String? = null,
                   from: String? = null, offered: Set<String> = emptySet(), ended: (Boolean) -> Unit = {}) {
            val app = ctx.applicationContext
            val what = if (replace != null) Kind.UPDATE else if (pack == null) Kind.CREATE else Kind.CONVERT
            // (A new version made on the create page: its name and shape are what the user left there.)
            if (pack == null) run(app, info.name, what, replace, from, ended = ended) { p -> create(app, info, content, apps, p, self = replace, offered = offered).copy(edited = true) }
            else run(app, info.name, what, replace, from, ended = ended) { p -> createFromPack(app, info, content, pack, apps, p, self = replace).copy(edited = true) }
        }

        /**
         * A new version of converted library [lib], made at once from its pack as it is now with the choices it was made
         * with (packUpdate, worked out on the job's thread). [from]: the page that says how it went.
         */
        fun updateFromPack(ctx: Context, lib: LibraryRef, from: String? = null) {
            val app = ctx.applicationContext
            run(app, nameOf(app, lib.id), Kind.UPDATE, lib.id, from) { p ->
                val plan = packUpdate(app, lib) ?: throw NoIconsException()
                createFromPack(app, plan.info, plan.content, plan.options, plan.apps, p, self = lib.id).copy(edited = true)
            }
        }

        /** The job for library [name] failed: said on [page] until it is closed, or tried again. */
        private fun failed(page: String, name: String, e: Throwable) = Failures.show(Failures.Failure(page, "job:$name", {
            it.getString(when (e) {
                is NoIconsException -> R.string.import_no_icons
                is TooLargeException -> R.string.import_too_large
                else -> R.string.import_failed
            })
        }, e.said()))

        private fun nameOf(ctx: Context, id: String) =
            Store.config.libraries.firstOrNull { it.id == id }?.title(ctx.resources.configuration.locales[0]).orEmpty()

        /**
         * [name]: the library's, said when HomeTint is killed before it is done (Failures.recover). [then]: run on the
         * main thread after the job succeeded, with the library it made or updated. [ended]: see [create].
         */
        private fun run(app: Context, name: String, what: Kind, replace: String?, from: String? = null, then: ((LibraryRef) -> Unit)? = null,
                        ended: (Boolean) -> Unit = {}, job: ((Progress) -> Unit) -> Made) {
            if (running) return
            running = true
            kind = what
            replacing = replace
            owner = from
            finished = null
            // (Tried again: what is said of it now is how it goes this time.)
            Failures.clear(Failures.LIBRARIES, "job:$name")
            Failures.clear(Failures.MAKE, "job:$name")
            progress = Progress(0)
            Thread({
                // (One library job at a time, also against an update installed in the background: LibraryUpdates.)
                Failures.begun(app, name)
                val r = runCatching { WorkJob.during(app) {
                    // (Icons it saves are referred to only once it is done: no clean-up meanwhile.)
                    synchronized(lock) {
                        Store.holdingFiles {
                            val made = job { n -> main.post { progress = n } }
                            if (made.icons.isEmpty()) throw NoIconsException()
                            if (replace != null) replaceLibrary(replace, made).let { (ref, u) ->
                                // The theme it was imported from, when a new version's theme takes its place or a new
                                // version from a zip that isn't a theme no longer goes with it (its wallpapers and the
                                // rest): set aside for the Undo.
                                val aside = if (made.keep != null || made.zip) Store.setThemeAside(ref.id) else null
                                made.keep?.let { k -> bestEffort { k(ref.id) } }
                                // (A theme that couldn't be kept: the one before stays.)
                                if (made.keep != null && aside != null && Store.themeOriginal(ref.id) == null) Store.putThemeBack(ref.id, aside)
                                undo = UpdateUndo(u.lib, u.icons, u.rules, u.colorRules, aside?.takeIf { it.isFile }, u.extras, u.after)
                                // (An earlier update installed by itself: its Undo would now take this one back too.)
                                LibraryUpdates.forget(app, ref.id)
                                ref
                            }
                            else {
                                val id = newId()
                                Store.writeLibrary(id, made.icons)
                                Store.writePackExtras(id, made.extras)
                                made.keep?.let { k -> bestEffort { k(id) } }
                                made.entry(id, null).also { ref -> Store.update { it.copy(libraries = it.libraries + ref) } }
                            }
                        }
                    }
                } }
                Failures.ended(app)
                main.post {
                    running = false
                    replacing = null
                    finished = Finished(r, what, from, replace)
                    // (Kept here rather than by the libraries page, which may be opened only after another job.)
                    if (from != OWNER_START) r.exceptionOrNull()?.let { e -> failed(if (from == null) Failures.LIBRARIES else Failures.MAKE, name, e) }
                    ended(r.isSuccess)
                    r.getOrNull()?.let { ref -> then?.invoke(ref) }
                }
            }, "HomeTintLibrary").start()
        }
    }

    /** Held while a library is made, installed or updated (Task's thread, or LibraryUpdates in the background). */
    internal val lock = Any()

    /**
     * Inspected zip [s] installed over library [replace] at once, on the calling thread (an update installed by itself,
     * LibraryUpdates): the same as Task.install does, without a page. Returns the library as updated and its Undo, or
     * null while Task is busy (it is tried again next time).
     */
    @WorkerThread
    fun updateNow(ctx: Context, s: Inspection, community: String?, replace: String): Pair<LibraryRef, UpdateUndo>? {
        if (Task.running) {
            discard(s)
            return null
        }
        return synchronized(lock) {
            Store.holdingFiles {
                val made = fromZip(ctx.applicationContext, s, Safe.communityId(community)) { }.copy(zip = true)
                if (made.icons.isEmpty()) throw NoIconsException()
                replaceLibrary(replace, made)
            }
        }
    }

    /** A zip already on this device (a checked download) read as [inspect] reads one: a copy of it in the cache. */
    @WorkerThread
    fun inspectFile(ctx: Context, zip: File, fallbackName: String): Inspection {
        val dir = incoming(ctx)
        val file = File(dir, newId() + ".zip")
        try {
            zip.copyTo(file)
            return read(ctx, file, fallbackName)
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    // ---- copies in the cache ---------------------------------------------------------------------------------------

    /** How long a copy no preview holds stays in the cache (one left by a preview closed without installing). */
    private const val INCOMING_MAX_AGE_MS = 3_600_000L

    /**
     * The inspections made in this process, held weakly: a copy in "incoming" stays as long as the inspection reading
     * it does (a preview left open for hours keeps its file), and goes with the next clean-up once it is an hour old
     * and nothing holds its inspection any more.
     */
    private val open = java.util.WeakHashMap<Inspection, Unit>()

    private fun incoming(ctx: Context) = File(ctx.cacheDir, "incoming").apply { mkdirs() }

    /** [s] from now on keeps its copy from the clean-up, as long as it is alive. */
    internal fun track(s: Inspection): Inspection {
        synchronized(open) { open[s] = Unit }
        return s
    }

    /** Whether an inspection still alive reads [file]. */
    internal fun inUse(file: File): Boolean = synchronized(open) { open.keys.any { it.file == file || it.original == file } }

    /** Deletes copies in [dir] older than an hour that no inspection reads any more ([now]: the time). */
    internal fun cleanIncoming(dir: File, now: Long = System.currentTimeMillis()) {
        dir.listFiles()?.forEach { if (now - it.lastModified() > INCOMING_MAX_AGE_MS && !inUse(it)) it.delete() }
    }

    /** [s] is no longer needed (its preview closed without installing): its copy is deleted now. */
    fun discard(s: Inspection) {
        synchronized(open) { open.remove(s) }
        s.file.delete()
        s.original?.delete()
    }

    /**
     * What a job made: its icons, and the library entry for them ([old]: the library it updates, or null). [zip]: from a
     * zip (an update drops how the library was made here); [edited]: made on the create page, whose name and shape win.
     */
    data class Made(
        val icons: List<LibIcon>,
        val zip: Boolean = false,
        val edited: Boolean = false,
        /** Run once the library has its id, before it is in the list (a theme it was imported from kept with it). */
        val keep: ((id: String) -> Unit)? = null,
        /**
         * What it keeps of an icon pack (converted from one, or from a library zip that has them, §2.4); a new version
         * without them drops the old ones.
         */
        val extras: PackExtras? = null,
        val entry: (id: String, old: LibraryRef?) -> LibraryRef,
    )

    /** Undo of an update: the entry and icons before, and per-app settings it moved (key -> before and after). */
    class UpdateUndo(
        val lib: LibraryRef,
        val icons: List<LibIcon>,
        val rules: Map<String, Pair<AppRule?, AppRule?>>,
        val colorRules: Map<String, Pair<ColorRule?, ColorRule?>>,
        /** The theme the library was imported from before, set aside (Store.setThemeAside). */
        val theme: File? = null,
        /** What it kept of an icon pack before. */
        val extras: PackExtras? = null,
        /** The entry as the update left it: what differs from it at the Undo, the user changed since ([restored]). */
        val after: LibraryRef? = null,
    )

    /**
     * Replaces library [id]'s icons with [made]'s: its place in the list, its switch, the shape chosen when it was applied
     * and a name the user gave stay (see [merged]); per-app settings that use its icons, also in saved schemes, move to the
     * same app's (or name's) new icon. Returns it and what changed, for its Undo.
     */
    @WorkerThread
    internal fun replaceLibrary(id: String, made: Made): Pair<LibraryRef, UpdateUndo> {
        if (Store.config.libraries.none { it.id == id }) throw IllegalStateException("library removed")
        val oldIcons = Store.libraryIcons(id)
        val oldExtras = Store.packExtras(id)
        Store.keepFilesForUndo()
        Store.writeLibrary(id, made.icons)
        Store.writePackExtras(id, made.extras)
        var done: Pair<LibraryRef, UpdateUndo>? = null
        Store.update { c ->
            val old = c.libraries.firstOrNull { it.id == id } ?: return@update c
            val r = merged(old, made.entry(id, old), made.zip, made.edited)
            val m = remap(c, id, oldIcons, made.icons)
            done = r to UpdateUndo(old, oldIcons, diff(c.rules, m.rules), diff(c.colorRules, m.colorRules), extras = oldExtras, after = r)
            m.copy(libraries = c.libraries.map { if (it.id == id) r else it })
        }
        // The icons changed even when the entry didn't: previews and the launcher read them again.
        Store.touched()
        return done ?: throw IllegalStateException("library removed")
    }

    private fun <V> diff(before: Map<String, V>, after: Map<String, V>): Map<String, Pair<V?, V?>> =
        (before.keys + after.keys).filter { before[it] != after[it] }.associateWith { before[it] to after[it] }

    /**
     * Puts back what update [u] changed; per-app settings changed again since, and what the user chose for the library
     * since, stay as they are now.
     */
    @WorkerThread
    fun undo(u: UpdateUndo) {
        Store.keepFilesForUndo()
        val icons = Store.libraryIcons(u.lib.id)
        val elsewhere = pickedElsewhere(Store.config, u.lib.id)
        Store.writeLibrary(u.lib.id, u.icons)
        Store.writePackExtras(u.lib.id, u.extras)
        u.theme?.let { Store.putThemeBack(u.lib.id, it) }
        Store.update { c ->
            if (c.libraries.none { it.id == u.lib.id }) return@update c
            val rules = LinkedHashMap(c.rules)
            for ((k, v) in u.rules) if (rules[k] == v.second) { val before = v.first; if (before == null) rules.remove(k) else rules[k] = before }
            val colors = LinkedHashMap(c.colorRules)
            for ((k, v) in u.colorRules) if (colors[k] == v.second) { val before = v.first; if (before == null) colors.remove(k) else colors[k] = before }
            c.copy(libraries = c.libraries.map { if (it.id == u.lib.id) restored(it, u.lib, u.after) else it }, rules = rules, colorRules = colors,
                schemes = schemesBefore(c.schemes, u, icons, elsewhere))
        }
        Store.touched()
    }

    /**
     * Saved [schemes] before update [u]: their icons of the library ([icons]: its own until now) are the earlier ones
     * again. A setting the update moved in the look in use too goes back as it does there; any other as an update moves
     * it, the other way round (also in schemes saved since, which would otherwise show a version that isn't here), but for
     * colour icons picked [elsewhere].
     */
    internal fun schemesBefore(schemes: List<Scheme>, u: UpdateUndo, icons: List<LibIcon>, elsewhere: Set<ColorRule> = emptySet()): List<Scheme> {
        fun <V : Any> back(now: Map<String, V>, moved: Map<String, V>, inUse: Map<String, Pair<V?, V?>>): Map<String, V> =
            now.mapValues { (k, v) -> inUse[k]?.takeIf { it.second == v }?.first ?: moved[k] ?: v }
        return schemes.map { s ->
            val moved = remap(s.look, u.lib.id, icons, u.icons)
            val colors = moved.colorRules.filterKeys { s.look.colorRules[it] !in elsewhere }
            s.copy(look = s.look.copy(rules = back(s.look.rules, moved.rules, u.rules), colorRules = back(s.look.colorRules, colors, u.colorRules)))
        }
    }

    /**
     * The colour icons in [c]'s saved schemes that were picked from another library than [id]: a colour rule keeps only its
     * library's name, and libraries by one author often share their pictures.
     */
    private fun pickedElsewhere(c: Config, id: String): Set<ColorRule> {
        val picked = c.schemes.flatMapTo(HashSet()) { it.look.colorRules.values }
        val out = HashSet<ColorRule>()
        for (lib in c.libraries) {
            val named = picked.filter { it.from == "library" && it.label == lib.name }
            if (lib.id == id || named.isEmpty()) continue
            val files = Store.libraryIcons(lib.id).filter { it.color }.mapTo(HashSet()) { it.file }
            out += named.filter { it.file in files }
        }
        return out
    }

    /**
     * The entry [before] an update, back in place of the one [now]: what belongs to the user (its switch, shape, name,
     * updating by itself, versions ignored) as they changed it since the update left it as [after] (null: recorded by an
     * earlier HomeTint, unknown).
     */
    internal fun restored(now: LibraryRef, before: LibraryRef, after: LibraryRef?): LibraryRef {
        if (after == null) return before
        fun <V> pick(of: (LibraryRef) -> V): V = if (of(now) == of(after)) of(before) else of(now)
        val kept = before.copy(enabled = pick { it.enabled }, saved = pick { it.saved }, shape = pick { it.shape },
            autoUpdate = pick { it.autoUpdate }, ignored = pick { it.ignored }, skip = pick { it.skip })
        if (now.name == after.name && now.renamed == after.renamed) return kept
        return kept.copy(name = now.name, renamed = now.renamed,
            translations = before.translations.mapValues { (_, t) -> t.copy(name = null) }.filterValues { it.description != null })
    }

    /**
     * [new] (an update's entry) with what belongs to the user from [old]: its place and switch, the shape chosen when it
     * was applied and a name the user gave (unless [edited]: made on the create page, where both were shown). An update
     * bringing colour icons the library didn't have is switched off, so turning it on asks how they are drawn. From a
     * [zip], how it was made here no longer applies.
     */
    internal fun merged(old: LibraryRef, new: LibraryRef, zip: Boolean = false, edited: Boolean = false): LibraryRef {
        val keepName = old.renamed && !edited
        return new.copy(
            id = old.id,
            enabled = old.enabled && !(old.color == 0 && new.color > 0),
            saved = old.saved,
            shape = if (edited || !old.enabled) new.shape else old.shape,
            name = if (keepName) old.name else new.name,
            renamed = keepName,
            translations = if (keepName) new.translations.mapValues { (_, t) -> t.copy(name = null) }.filterValues { it.description != null }
            else new.translations,
            // (Made here, the cover may be one chosen for it on the upload page, and nothing says who drew the icons.)
            cover = if (zip) new.cover ?: old.cover else old.cover ?: new.cover,
            designer = new.designer.ifEmpty { old.designer },
            community = new.community ?: old.community,
            communitySource = if (new.community != null) new.communitySource else old.communitySource,
            libId = new.libId ?: old.libId,
            source = if (zip) null else new.source ?: old.source,
            autoUpdate = old.autoUpdate,
            // (A version ignored before stays ignored only while it is still ahead of this one.)
            ignored = old.ignored?.takeIf { v -> moe.shiomi.hometint.format.Versions.compare(v, new.version)?.let { it > 0 } ?: (v != new.version) },
            skip = old.skip,
        )
    }

    /**
     * Per-app settings that use [old] icons of library [libId] (Monet rules made from it, colour icons picked from it)
     * pointed at the icon for the same app in [new], else the one with the same name; left as they are when it has none.
     * Those in saved schemes too: going back to one shows the library as it is now.
     */
    internal fun remap(c: Config, libId: String, old: List<LibIcon>, new: List<LibIcon>): Config {
        fun match(o: LibIcon) = new.firstOrNull { it.color == o.color && o.target != null && it.target == o.target }
            ?: new.firstOrNull { it.color == o.color && it.name == o.name }
        // The old icon a setting of [key] used: the file is a content hash, so several apps may share it; the one for
        // that app (or its package) first.
        fun oldIcon(key: String, file: String?, color: Boolean): LibIcon? {
            val same = old.filter { it.color == color && it.file == file }
            return same.firstOrNull { it.target == key } ?: same.firstOrNull { it.target == key.substringBefore('/') } ?: same.firstOrNull()
        }
        fun rules(look: Config) = look.rules.mapValues { (key, r) ->
            val origin = r.origin
            if (r.kind != Rules.Kind.FILE || origin?.kind != Origin.KIND_LIBRARY || origin.library != libId) return@mapValues r
            val o = oldIcon(key, r.arg, false) ?: return@mapValues r
            val n = match(o) ?: return@mapValues r
            r.copy(arg = n.file, origin = origin.copy(name = n.name))
        }
        fun colors(look: Config) = look.colorRules.mapValues { (key, r) ->
            if (r.from != "library" || r.file == null) return@mapValues r
            val o = oldIcon(key, r.file, true) ?: return@mapValues r
            val n = match(o) ?: return@mapValues r
            r.copy(file = n.file)
        }
        fun moved(look: Config) = look.copy(rules = rules(look), colorRules = colors(look))
        return moved(c).copy(schemes = c.schemes.map { it.copy(look = moved(it.look)) })
    }

    /**
     * The installed library [meta] (a zip being imported) is a version of: the same id, else the one from the same
     * community entry; null when none. [sure] is false for a guess (same name and author, no id), offered but not chosen.
     * [sameSource]: whether a library with that entry's id came from the same source as the zip (any source can list an id).
     */
    fun existing(meta: Meta, name: String, community: String?, uploadedFrom: String? = null,
                 sameSource: (LibraryRef) -> Boolean = { true }): Pair<LibraryRef, Boolean>? {
        val libs = Store.config.libraries.filter { !it.saved }
        // The same community entry: the server lets only its uploader replace it. ([uploadedFrom]: the library here this
        // phone uploaded as that entry: the very same.)
        community?.let { c -> libs.firstOrNull { (it.community == c && sameSource(it)) || it.id == uploadedFrom }?.let { return it to true } }
        meta.id?.let { id ->
            libs.firstOrNull { it.libId == id }?.let { lib ->
                // Anyone can write an id: another author, or another community entry, makes it a guess.
                val sameAuthor = lib.author.isEmpty() || meta.author.isEmpty() || lib.author.equals(meta.author, ignoreCase = true)
                val sameEntry = community == null || lib.community == null || (lib.community == community && sameSource(lib))
                return lib to (sameAuthor && sameEntry)
            }
        }
        if (meta.id != null) return null
        val guess = libs.firstOrNull { it.libId == null && it.name.equals(name, ignoreCase = true) && it.author.equals(meta.author, ignoreCase = true) }
        return guess?.let { it to false }
    }

    // Layout and limits of a library zip: the shared format module (the community server checks the same).
    private const val MAX_ENTRY_BYTES = LibraryZip.MAX_ENTRY_BYTES
    /** The most bytes an import reads of a zip (its pictures, each counted once). */
    internal const val MAX_TOTAL_BYTES = LibraryZip.MAX_PICTURE_BYTES
    /** Images declaring a larger side are refused unread (a small file can declare an enormous picture). */
    const val MAX_IMAGE_SIDE = LibraryZip.MAX_IMAGE_SIDE
    /** Largest side of a stored colour icon. */
    private const val COLOR_MAX = 512
    private val PACKAGE = Safe.PACKAGE
    private const val INFO = LibraryZip.INFO
    private const val FORMAT = LibraryZip.FORMAT
    private val UNSAFE = Regex("[\\\\/:*?\"<>|\\x00-\\x1f]")

    // ---- reading a zip ---------------------------------------------------------------------------------------------

    /** A library's info as its zip states it, or what is known of a zip without one. All text is cleaned. */
    data class Meta(
        val format: Int,
        val name: String?,
        val author: String,
        val description: String,
        val version: String,
        val license: String = "",
        val homepage: String? = null,
        val shape: ColorShape = ColorShape.KEEP,
        val translations: Map<String, LocalText> = emptyMap(),
        /** App -> the app whose folder it uses ("aliases"): both are targets. */
        val aliases: Map<String, String> = emptyMap(),
        /** The zip has an info file that couldn't be read as JSON: its files are read by their locations anyway (the preview says so). */
        val broken: Boolean = false,
        /** The library's own id (§4.4), if it has one. */
        val id: String? = null,
        val designer: String = "",
    ) {
        companion object {
            fun of(i: LibraryInfo) = Meta(
                i.format, i.name, i.author, i.description, i.version, i.license, i.homepage, ColorShape.of(i.shape),
                i.translations, i.aliases, i.broken, i.id, i.designer,
            )
        }
    }

    /** One icon in a zip being looked at: where it is, what it is called, and the app it belongs to (if any). */
    data class Entry(val path: String, val name: String, val target: String?)

    /**
     * A zip copied into the cache and read, before anything is installed: what the preview shows and what install
     * stores. [matched] counts this phone's apps that would get an icon from it.
     */
    class Inspection(
        val file: File,
        val name: String,
        val meta: Meta,
        val mono: List<Entry>,
        val color: List<Entry>,
        val cover: String?,
        val matched: Int,
        /** Converted from a Huawei / Honor theme ([HwtTheme]): its icons are in [color]; installing may make Monet icons of them. */
        val theme: Boolean = false,
        /** The theme itself (a copy in the cache), when [theme]. */
        val original: File? = null,
        /** What the zip has of an icon pack (§2.4, §2.5): calendars, fallback, entry points. */
        val extras: ZipExtras? = null,
    ) {
        /** The name to show in [locale] (the info's translation, if any). */
        fun title(locale: java.util.Locale) = local(locale)?.name ?: name

        /** The description to show in [locale]. */
        fun about(locale: java.util.Locale) = local(locale)?.description ?: meta.description

        /**
         * Icons past the most a library holds ([Config.MAX_LIBRARY_ICONS]), all from aliases: left out, not installed.
         * (The preview may say so.)
         */
        var leftOut = 0
            internal set

        private fun local(locale: java.util.Locale) =
            Safe.pickLanguage(meta.translations.keys, locale, "${meta.name} ${meta.description}")?.let { meta.translations[it] }
    }

    /** Copies [uri] into the cache and reads its info and icons; nothing is installed. [fallbackName]: plain zips. */
    @WorkerThread
    fun inspect(ctx: Context, uri: Uri, fallbackName: String): Inspection {
        val dir = incoming(ctx)
        // Copies left by an earlier preview that was closed without installing (not those a preview still reads).
        cleanIncoming(dir)
        val file = File(dir, newId() + ".zip")
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("unreadable")
            input.use { i ->
                file.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_TOTAL_BYTES) throw TooLargeException("file")
                        o.write(buf, 0, n)
                    }
                }
            }
            return read(ctx, file, fallbackName)
        } catch (t: Throwable) {
            // (Also a copy that failed halfway: up to 256 MB otherwise left in the cache.)
            file.delete()
            throw t
        }
    }

    /** Reads [file] (a copy in the cache, the inspection's from now on) as [inspect] does: Convert's picked theme. */
    @WorkerThread
    internal fun inspectOwned(ctx: Context, file: File, fallbackName: String): Inspection = try {
        read(ctx, file, fallbackName)
    } catch (t: Throwable) {
        file.delete()
        throw t
    }

    /**
     * [s]'s icons saved as HomeTint's own files (a theme's as colour icons), for a library that is never added: Convert
     * makes an icon pack of them. [s] is discarded.
     */
    @WorkerThread
    internal fun iconsOf(ctx: Context, s: Inspection, progress: (Progress) -> Unit): Made = fromZip(ctx, s, null, Content.COLOR, keepOriginal = false, progress = progress)

    private fun read(ctx: Context, file: File, fallbackName: String): Inspection {
        val activities = launcherActivities(ctx)
        // Another system's theme (ForeignThemes): rewritten as a Huawei theme first, then read as one; nothing of the
        // file itself is kept with the library (no theme of that kind is written back over it).
        val hwt = File(file.parentFile, newId() + ".hwt")
        val foreign = try {
            ForeignThemes.normalise(ctx, file, hwt)
        } catch (e: moe.shiomi.hometint.format.ForeignTheme.EmptyException) {
            hwt.delete()
            throw if (e.locked) LockedThemeException() else NoIconsException()
        } catch (t: Throwable) {
            hwt.delete()
            throw t
        }
        if (foreign != null) {
            file.delete()
            val converted = File(hwt.parentFile, newId() + ".zip")
            try {
                convertTheme(hwt, converted, activities)
                return read(converted, ForeignThemes.title(ctx, foreign).ifEmpty { fallbackName }, activities, true)
            } catch (t: Throwable) {
                converted.delete()
                throw t
            } finally {
                hwt.delete()
            }
        }
        hwt.delete()
        val theme = LibraryZip.open(file).use(HwtTheme::isTheme)
        if (!theme) return read(file, fallbackName, activities, false)
        // A Huawei / Honor theme: its icons as a library zip of their own, read as any other; the theme's copy stays
        // with the inspection (installing keeps it with the library: what a theme written from it keeps).
        val converted = File(file.parentFile, newId() + ".zip")
        try {
            convertTheme(file, converted, activities)
            return read(converted, fallbackName, activities, true, original = file)
        } catch (t: Throwable) {
            converted.delete()
            throw t
        }
    }

    /**
     * Theme [file] written to [out] as a library zip ([HwtTheme.toLibrary], its pictures drawn by [HwtPictures]): each icon for the installed app or
     * activity its name gives ([activities]), else for the package it names. (A class more than one app has, as a game
     * engine's own activity, tells no app.)
     */
    private fun convertTheme(file: File, out: File, activities: Map<String, List<String>>) {
        val byClass = HashMap<String, String?>()
        for ((pkg, list) in activities) for (cls in list.toSet()) byClass[cls] = if (cls in byClass) null else "$pkg/$cls"
        // Huawei's and Honor's Phone ("com.android.contacts.activities.DialtactsActivity"): this phone's Phone where it is
        // an entry point of the Contacts package under another class name (ColorOS, MIUI).
        val dialer = SystemApps.ROLES.first { it.key == "contacts" }.apps.firstNotNullOfOrNull { pkg ->
            activities[pkg]?.firstOrNull { SystemApps.roleOf("$pkg/$it")?.key == "dialer" }?.let { "$pkg/$it" }
        }
        try {
            LibraryZip.open(file).use { z ->
                out.outputStream().use { o ->
                    HwtTheme.toLibrary(z, o, MAX_TOTAL_BYTES, { stem ->
                        if (stem in activities) stem else byClass[stem] ?: dialer?.takeIf { stem == SystemApps.DIALER_CLASS }
                    }, HwtPictures)
                }
            }
        } catch (_: HwtTheme.TooLargeException) {
            throw TooLargeException("theme")
        }
    }

    private fun read(file: File, fallbackName: String, activities: Map<String, List<String>>, theme: Boolean, original: File? = null): Inspection {
        val installed = activities.keys
        LibraryZip.open(file).use { z ->
            // (Image headers checked here, so the preview's counts are what installing brings.)
            val scan = try {
                LibraryZip.scan(z) { e -> runCatching { z.getInputStream(e).use(ImageHeader::usable) }.getOrDefault(false) }
            } catch (_: LibraryZip.TooManyEntriesException) {
                throw TooLargeException("entries")
            }
            val meta = Meta.of(scan.info)
            val dialer = { pkg: String -> activities[pkg]?.firstOrNull { SystemApps.roleOf("$pkg/$it")?.key == "dialer" } }
            // (Counted before anything is made of them, with the same rule the community server refuses them by.)
            if (LibraryZip.aliasCount(scan, dialer) > LibraryZip.MAX_ALIASED) throw TooLargeException("aliases")
            val (mono, color, cover, leftOut) = entries(scan, dialer)
            if (mono.isEmpty() && color.isEmpty()) throw NoIconsException()
            val matched = matched(mono.mapNotNull { it.target } + color.mapNotNull { it.target }, installed)
            val name = meta.name?.takeIf { it.isNotBlank() } ?: fallbackName
            val extras = zipExtras(scan).takeIf { !it.isEmpty }
            return track(Inspection(file, name, meta, mono, color, cover, matched, theme, original, extras).also { it.leftOut = leftOut })
        }
    }

    /** What a library zip has of an icon pack (§2.4, §2.5, §2.7–§2.10), still in the zip: made into [PackExtras] when it is installed. */
    class ZipExtras(
        val calendars: List<LibraryZip.Calendar>, val fallback: LibraryZip.Fallback?, val scale: Float, val entryPoints: Map<String, List<String>>,
        val monoCalendars: List<LibraryZip.Calendar> = emptyList(),
        val categories: List<Pair<String, List<LibraryZip.Item>>> = emptyList(),
        val layered: List<LibraryZip.Layered> = emptyList(),
        val clocks: List<LibraryZip.ClockIcon> = emptyList(),
        val special: Map<String, List<LibraryZip.Item>> = emptyMap(),
        val dateBackgrounds: Map<String, LibraryZip.Item> = emptyMap(),
        val calendarText: LibraryZip.CalendarText? = null,
        val dynamic: Map<String, Map<String, LibraryZip.Item>> = emptyMap(),
        val darks: Map<LibraryZip.Item, LibraryZip.Item> = emptyMap(),
    ) {
        val isEmpty: Boolean get() = calendars.isEmpty() && fallback == null && entryPoints.isEmpty() && monoCalendars.isEmpty() &&
            categories.isEmpty() && layered.isEmpty() && clocks.isEmpty() && special.isEmpty() && dateBackgrounds.isEmpty() && calendarText == null &&
            dynamic.isEmpty() && darks.isEmpty()
    }

    /** What [scan] has of an icon pack. */
    private fun zipExtras(scan: LibraryZip.Scan) = ZipExtras(
        LibraryZip.calendars(scan).take(PackExtras.MAX_CALENDARS), LibraryZip.fallback(scan), scan.info.fallbackScale, scan.entryPoints,
        LibraryZip.calendars(scan, mono = true).take(PackExtras.MAX_CALENDARS),
        LibraryZip.categories(scan).take(PackExtras.MAX_CATEGORIES),
        LibraryZip.layered(scan).take(PackExtras.MAX_LAYERED),
        LibraryZip.clocks(scan).take(PackExtras.MAX_CLOCKS),
        LibraryZip.special(scan),
        LibraryZip.dateBackgrounds(scan).entries.take(PackExtras.MAX_CALENDARS).associate { it.key to it.value },
        scan.packData.calendarText,
        LibraryZip.dynamicPictures(scan),
        darks(scan).entries.take(PackExtras.MAX_LAYERED).associate { it.key to it.value },
    )

    /** [scan]'s dark pictures (§2.12) HomeTint uses: not the dark days of a calendar that has some of them only. */
    private fun darks(scan: LibraryZip.Scan): Map<LibraryZip.Item, LibraryZip.Item> {
        val all = LibraryZip.darks(scan)
        val days = LibraryZip.calendars(scan).filter { LibraryZip.darkDays(it, all) != null }.flatMapTo(HashSet()) { it.days }
        return all.filterKeys { it.kind != LibraryZip.Kind.DAY || it in days }
    }

    /** What [entries] makes of a scan: Monet and colour icons, the cover's entry, and how many icons didn't fit. */
    internal data class Entries(val mono: List<Entry>, val color: List<Entry>, val cover: String?, val leftOut: Int)

    /**
     * [scan]'s icons, each matched to its app as the format says ([LibraryZip.appOf], [dialer]: this phone's dialer),
     * then what its aliases add (another app using the same files; an older HomeTint just doesn't know them), at most
     * [max] in all: the zip's own icons first, aliases in their order; the rest is counted as left out.
     */
    internal fun entries(scan: LibraryZip.Scan, dialer: (String) -> String?, max: Int = Config.MAX_LIBRARY_ICONS): Entries {
        val mono = ArrayList<Entry>()
        val color = ArrayList<Entry>()
        var cover: String? = null
        var room = max
        var leftOut = 0
        fun add(item: LibraryZip.Item, entry: Entry) {
            if (room <= 0) {
                leftOut++
                return
            }
            room--
            if (item.kind == LibraryZip.Kind.COLOR) color += entry else mono += entry
        }
        for (item in scan.items) {
            when (item.kind) {
                // (The first, as the community server shows it.)
                LibraryZip.Kind.COVER -> if (cover == null) cover = item.raw
                LibraryZip.Kind.MONO, LibraryZip.Kind.COLOR -> add(item, Entry(item.raw, LibraryZip.displayName(item.path), LibraryZip.appOf(item, dialer)))
                // (What a library keeps of an icon pack: not icons, read on their own: ZipExtras.)
                LibraryZip.Kind.DAY, LibraryZip.Kind.MONO_DAY, LibraryZip.Kind.FALLBACK, LibraryZip.Kind.LAYER, LibraryZip.Kind.DARK, LibraryZip.Kind.CLOCK,
                LibraryZip.Kind.MONO_CLOCK, LibraryZip.Kind.DATE_BACKGROUND, LibraryZip.Kind.DYNAMIC -> {}
            }
        }
        for ((alias, item) in LibraryZip.aliased(scan, dialer)) add(item, Entry(item.raw, alias, alias))
        return Entries(mono, color, cover, leftOut)
    }

    /**
     * [x] as a library keeps it ([PackExtras]): its pictures stored by [store] (a zip entry's name and whether it is a
     * colour picture -> the file's id, null when it can't be used; a calendar missing a day goes as a whole). Null when
     * nothing is left.
     */
    internal fun packExtras(x: ZipExtras, store: (String, Boolean) -> String?): PackExtras? {
        val f = x.fallback?.let { fb ->
            PackExtras.Fallback(fb.backs.mapNotNull { store(it.raw, true) }, fb.mask?.let { store(it.raw, true) }, fb.upon?.let { store(it.raw, true) }, x.scale)
                .takeIf { it.backs.isNotEmpty() || it.mask != null || it.upon != null }
        }
        fun days(list: List<LibraryZip.Calendar>, color: Boolean): Map<String, List<String>> {
            val out = LinkedHashMap<String, List<String>>()
            for (c in list) {
                val days = ArrayList<String>(LibraryZip.DAYS)
                for (d in c.days) days += store(d.raw, color) ?: break
                if (days.size == LibraryZip.DAYS) out[c.target] = days
            }
            return out
        }
        fun icon(item: LibraryZip.Item) = store(item.raw, item.kind == LibraryZip.Kind.COLOR)
        var listed = 0
        val categories = x.categories.mapNotNull { (title, items) ->
            val files = items.take(maxOf(0, PackExtras.MAX_CATEGORY_FILES - listed)).mapNotNull(::icon)
            listed += files.size
            files.takeIf { it.isNotEmpty() }?.let { PackExtras.Category(title, it) }
        }
        val layers = LinkedHashMap<String, PackExtras.Layers>()
        for (l in x.layered) {
            val icon = store(l.icon.raw, true) ?: continue
            PackExtras.Layers(l.foreground?.let { store(it.raw, true) }, l.background?.let { store(it.raw, true) })
                .takeIf { it.files.isNotEmpty() }?.let { layers.putIfAbsent(icon, it) }
        }
        val clocks = LinkedHashMap<String, PackExtras.Clock>()
        for (c in x.clocks) {
            fun set(list: List<Pair<LibraryZip.ClockRole, LibraryZip.Item>>, color: Boolean): List<PackExtras.ClockLayer> {
                val out = list.map { (role, item) -> PackExtras.ClockLayer(role, store(item.raw, color) ?: return emptyList()) }
                return if (out.any { it.role.turns }) out else emptyList()
            }
            val clock = PackExtras.Clock(set(c.layers, true), set(c.monoLayers, false), c.clock.hour, c.clock.minute, c.clock.second)
            if (clock.layers.isNotEmpty() || clock.monoLayers.isNotEmpty()) clocks[c.target] = clock
        }
        val special = x.special.mapValues { (_, items) -> items.mapNotNull(::icon) }.filterValues { it.isNotEmpty() }
        val dateBackgrounds = x.dateBackgrounds.mapNotNull { (t, item) -> store(item.raw, true)?.let { t to it } }.toMap()
        val dynamic = x.dynamic.mapValues { (_, m) -> m.mapNotNull { (n, item) -> store(item.raw, true)?.let { n to it } }.toMap() }.filterValues { it.isNotEmpty() }
        val darks = LinkedHashMap<String, String>()
        for ((icon, dark) in x.darks) {
            val i = store(icon.raw, true) ?: continue
            store(dark.raw, true)?.let { darks.putIfAbsent(i, it) }
        }
        return PackExtras(f, days(x.calendars, true), x.entryPoints, days(x.monoCalendars, false), categories, layers, clocks, special, dateBackgrounds,
            x.calendarText, dynamic, darks)
            .takeIf { !it.isEmpty }
    }

    /** A small image of one icon in an inspected zip, for the preview (Monet icons: the mask). */
    @WorkerThread
    fun thumbnail(file: File, path: String, size: Int): Bitmap? = runCatching {
        ZipFile(file).use { z ->
            val e = z.getEntry(path) ?: return null
            val bytes = z.getInputStream(e).use { readLimited(it, MAX_ENTRY_BYTES) } ?: return null
            decodeSampled(bytes, size)
        }
    }.getOrNull()

    /**
     * An inspected zip's icons, as a new library (switched off until it is applied) or an update of one. A theme's
     * icons ([Inspection.theme]) become what [content] says: colour icons, Monet icons generated from them, or both.
     */
    @WorkerThread
    internal fun fromZip(ctx: Context, s: Inspection, community: String?, content: Content = Content.COLOR, keepOriginal: Boolean = true,
                        progress: (Progress) -> Unit): Made {
        val installed = launcherActivities(ctx).keys
        val icons = ArrayList<LibIcon>()
        var cover: String? = null
        val kept: File?
        var extras: PackExtras? = null
        try {
            ZipFile(s.file).use { z ->
                val reader = ZipPictures(MAX_TOTAL_BYTES) { path -> z.getEntry(path)?.let(z::getInputStream) }
                // Every picture stored first, on several threads: what follows takes them from there. (An icon that no
                // longer fits in the library isn't read.)
                reader.prepare(wanted(s, content)) { done, all ->
                    if (done % 25 == 0 || done == all) progress(Progress(done, all))
                }
                if (s.theme) {
                    // (Each picture read once for both kinds; Monet icons first, as in every library.)
                    val mono = ArrayList<LibIcon>()
                    val color = ArrayList<LibIcon>()
                    val each = (if (content.mono) 1 else 0) + (if (content.color) 1 else 0)
                    for (e in s.color) {
                        if (mono.size + color.size + each > Config.MAX_LIBRARY_ICONS) break
                        if (content.mono) reader.generated(e.path)?.let { mono += LibIcon(e.name, it, e.target) }
                        if (content.color) reader.stored(e.path, color = true)?.let { color += LibIcon(e.name, it, e.target, color = true) }
                    }
                    icons += mono
                    icons += color
                }
                for (e in s.mono) {
                    if (icons.size >= Config.MAX_LIBRARY_ICONS) break
                    val id = reader.stored(e.path, color = false) ?: continue
                    icons += LibIcon(e.name, id, e.target)
                }
                for (e in s.color) {
                    if (s.theme || icons.size >= Config.MAX_LIBRARY_ICONS) break
                    val id = reader.stored(e.path, color = true) ?: continue
                    icons += LibIcon(e.name, id, e.target, color = true)
                }
                cover = s.cover?.let { reader.stored(it, color = true) }
                extras = s.extras?.let { x -> packExtras(x) { raw, color -> reader.stored(raw, color) } }
                    // (A theme's are its colour icons': with only Monet icons taken, those with no colour icon to go with
                    // them aren't, as for an icon pack's.)
                    ?.let { x -> if (s.theme) x.only(content.mono, content.color) else x }
            }
            // The theme it was imported from, kept for the library (taken out before the inspection is discarded).
            kept = s.original?.takeIf { keepOriginal && s.theme && it.isFile }?.let { o ->
                val k = File(Store.themesDir, newId() + ".pending")
                k.takeIf { o.renameTo(it) || runCatching { o.copyTo(it); true }.getOrDefault(false) }
            }
        } finally {
            discard(s)
        }
        val matched = matched(icons.mapNotNull { it.target }, installed)
        val theme = kept
        val keep: ((String) -> Unit)? = theme?.let { k ->
            { id ->
                val to = File(Store.themesDir, "$id.hwt")
                // (Made new for clean-up, which spares only files younger than a few minutes besides the libraries'.)
                if (k.renameTo(to)) to.setLastModified(System.currentTimeMillis()) else k.delete()
            }
        }
        return Made(icons, keep = keep, extras = extras) { id, _ ->
            LibraryRef(
                id, s.name, false, icons.count { !it.color }, matched,
                author = s.meta.author, description = s.meta.description, version = s.meta.version,
                color = icons.count { it.color }, cover = cover, shape = s.meta.shape,
                translations = s.meta.translations, license = s.meta.license, homepage = s.meta.homepage, designer = s.meta.designer,
                community = community, communitySource = community?.let { c -> CommunityFeature.downloadedFrom(ctx, c) }, libId = s.meta.id,
            )
        }
    }

    /** How far a job is: pictures (or icons) [done] of [all] (0: how many isn't known). */
    data class Progress(val done: Int, val all: Int = 0)

    /** The pictures [fromZip] takes of inspected zip [s], in the order it takes them. */
    private fun wanted(s: Inspection, content: Content): Set<ZipPictures.Want> {
        val out = LinkedHashSet<ZipPictures.Want>()
        if (s.theme) {
            val each = (if (content.mono) 1 else 0) + (if (content.color) 1 else 0)
            for (e in s.color.take(Config.MAX_LIBRARY_ICONS / maxOf(each, 1))) {
                if (content.mono) out += ZipPictures.Want(e.path, color = false, generated = true)
                if (content.color) out += ZipPictures.Want(e.path, color = true)
            }
        }
        s.mono.take(Config.MAX_LIBRARY_ICONS).forEach { out += ZipPictures.Want(it.path, color = false) }
        if (!s.theme) s.color.take((Config.MAX_LIBRARY_ICONS - s.mono.size).coerceAtLeast(0)).forEach { out += ZipPictures.Want(it.path, color = true) }
        s.cover?.let { out += ZipPictures.Want(it, color = true) }
        s.extras?.let { x -> packExtras(x) { raw, color -> raw.also { out += ZipPictures.Want(raw, color) } } }
        return out
    }

    /**
     * Pictures of a zip stored as HomeTint's own files, each read, decoded and stored once however many icons use it
     * (aliases name the same file again and again): [open] gives an entry's stream by its name. At most [budget] bytes
     * are read in all, counting each entry once; past that it stops with [TooLargeException] rather than leaving icons
     * out (or reading on). [store] makes a picture's bytes into a stored id (null: not usable): normalised and saved;
     * [generate] a Monet icon generated from a colour icon's bytes ([generated]).
     */
    internal class ZipPictures(
        private val budget: Long,
        private val maxEntry: Int = MAX_ENTRY_BYTES,
        private val store: (ByteArray, Boolean) -> String? = { b, color ->
            if (color) normalizeColor(b)?.let(Store::saveColor) else normalize(b)?.let(Store::saveMask)
        },
        private val generate: (ByteArray) -> String? = { b -> generatedMask(b)?.let(Store::saveMask) },
        private val open: (String) -> InputStream?,
    ) {
        private val done = HashMap<Pair<String, Boolean>, String?>()
        private val made = HashMap<String, String?>()

        /** The picture read last (a theme's icon is read once for its colour icon and its generated Monet icon). */
        private var last: Pair<String, ByteArray>? = null

        /** Bytes read so far. */
        var read = 0L
            private set

        /** Picture [path] wanted as a colour icon or a mask, or a Monet icon [generated] from it. */
        data class Want(val path: String, val color: Boolean, val generated: Boolean = false)

        /**
         * [wants] stored on several threads, for [stored] and [generated] to find: a zip's pictures are read one after
         * the other, decoding them is what takes long. [progress]: how many are done, of all.
         */
        fun prepare(wants: Collection<Want>, progress: (Int, Int) -> Unit = { _, _ -> }) {
            var n = 0
            InOrder.run(wants.asSequence().map { it to bytes(it.path) }, { (_, b) -> b?.size ?: 0 },
                { (w, b) -> b?.let { if (w.generated) generate(it) else store(it, w.color) } }) { (w, _), id ->
                if (w.generated) made[w.path] = id else done[w.path to w.color] = id
                progress(++n, wants.size)
            }
        }

        /** [path]'s picture as a stored colour icon or mask, or null when it isn't a usable image. */
        fun stored(path: String, color: Boolean): String? {
            val key = path to color
            if (key in done) return done[key]
            val id = bytes(path)?.let { store(it, color) }
            done[key] = id
            return id
        }

        /** A Monet icon generated from the colour icon at [path] (as an icon pack's icons are converted), or null. */
        fun generated(path: String): String? {
            if (path in made) return made[path]
            val id = bytes(path)?.let(generate)
            made[path] = id
            return id
        }

        private fun bytes(path: String): ByteArray? {
            last?.let { (p, b) -> if (p == path) return b }
            val left = budget - read
            if (left <= 0) throw TooLargeException("more than ${budget shr 20} MB of pictures")
            val max = minOf(maxEntry.toLong(), left).toInt()
            val input = open(path) ?: return null
            val b = input.use { readLimited(it, max) }
            if (b == null) {
                // (One entry past its own limit is left out, as the scan leaves those; past what is left of the budget,
                // nothing more is read.)
                if (max < maxEntry) throw TooLargeException("more than ${budget shr 20} MB of pictures")
                return null
            }
            read += b.size
            last = path to b
            return b
        }
    }

    /** Size a theme's icon is drawn at before a Monet icon is generated from it (as an icon pack's are). */
    private const val GENERATE_SOURCE = 256

    /** A Monet icon generated from colour icon [bytes] with the generation mode set in HomeTint, or null. */
    internal fun generatedMask(bytes: ByteArray): Bitmap? =
        decodeSampled(bytes, GENERATE_SOURCE)?.let { runCatching { MonoGenerator.fromBitmap(it, Store.config.genMode) }.getOrNull() }

    fun newId(): String = "L" + ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** An id for a library made here ("id" in its info, §4.4), so its later versions can update it elsewhere. */
    fun newLibId(): String = "hometint-" + ByteArray(8).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    // ---- writing a zip ---------------------------------------------------------------------------------------------

    /** File name for a library's zip. */
    fun fileName(name: String): String = name.replace(UNSAFE, "_").trim().ifEmpty { "HomeTint" } + ".zip"

    /**
     * Writes [lib] as a library zip (docs/LIBRARY_FORMAT.md): its info, cover, "<package>/monochrome.png" and
     * "<package>/icon.png" (or "<package>/<Activity>_…" for one entry point), Monet icons without an app under
     * "icons/", and what it keeps of an icon pack (§2.4, §2.5: calendars' day icons, the fallback's pictures, entry
     * points). On another phone it matches the apps by itself. Returns the icons written.
     *
     * As small as it can be, since it is shared and uploaded: an app whose icons are all the same as another app's is
     * an alias of that app (§4.3) instead of copies of its files ([dedupe]); every picture goes through Store.smallest
     * (lossless, on several threads, cached) and is stored as it is (deflating a PNG again gains nothing); the info is
     * compact, at zlib's best level. [progress] gets the pictures written so far, of all.
     */
    @WorkerThread
    fun writeZip(lib: LibraryRef, out: OutputStream, progress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int =
        writeZip(lib, Store.libraryIcons(lib.id), Store.packExtras(lib.id), out, progress)

    /** Library [lib] of [icons] and [allExtras] (its files HomeTint's) written to [out] as [writeZip] writes one. */
    internal fun writeZip(lib: LibraryRef, icons: List<LibIcon>, allExtras: PackExtras?, out: OutputStream,
                          progress: (done: Int, total: Int) -> Unit = { _, _ -> }): Int {
        val used = HashSet<String>()
        val entries = ArrayList<ZipIcon>()
        for (icon in icons) {
            val f = File(if (icon.color) Store.colorsDir else Store.iconsDir, "${icon.file}.png")
            if (!f.isFile) continue
            val path = zipPath(icon, used) ?: continue
            used += path
            entries += ZipIcon(path, icon.file, icon.color)
        }
        val n = entries.size
        val (aliases, kept) = dedupe(entries, allExtras)
        val files = ArrayList<Pair<String, File>>()
        lib.cover?.let { File(Store.colorsDir, "$it.png") }?.takeIf { it.isFile }?.let { files += "cover.png" to it }
        for (e in kept) files += e.path to File(if (e.color) Store.colorsDir else Store.iconsDir, "${e.file}.png")
        // (An alias takes its app's calendars, clock and calendar background, the same as its own: §4.3.)
        val extras = allExtras?.withoutTargets(aliases.keys)
        val iconPaths = HashMap<String, String>()
        for (e in kept) iconPaths.putIfAbsent(e.file, e.path)
        files += extrasFiles(extras, kept.groupBy({ it.file }, { it.path })) { id -> File(if (Config.isColorId(id)) Store.colorsDir else Store.iconsDir, "$id.png").takeIf { it.isFile } }
        val packData = extras?.let { packData(it, iconPaths, files.mapTo(HashSet()) { f -> f.first }) }?.takeIf { !it.isEmpty }
        var written = 0
        ZipOutputStream(BufferedOutputStream(out)).use { z ->
            z.setLevel(java.util.zip.Deflater.BEST_COMPRESSION)
            writeInfo(z, lib, aliases, extras?.fallback?.scale?.takeIf { it != 1f && files.any { (p, _) -> LibraryZip.fallbackPart(p) != null } })
            extras?.components?.takeIf { it.isNotEmpty() }?.let { c ->
                z.putNextEntry(ZipEntry(LibraryZip.ENTRY_POINTS))
                z.write(LibraryZip.entryPointsJson(c).toByteArray())
                z.closeEntry()
            }
            packData?.let { d ->
                z.putNextEntry(ZipEntry(LibraryZip.PACK_DATA))
                z.write(LibraryZip.packDataJson(d).toByteArray())
                z.closeEntry()
            }
            InOrder.run(files.asSequence(), work = { (_, f) -> Store.smallest(f) }) { (path, _), bytes ->
                z.putNextEntry(ZipEntry(path).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = bytes.size.toLong()
                    crc = java.util.zip.CRC32().apply { update(bytes) }.value
                })
                z.write(bytes)
                z.closeEntry()
                progress(++written, files.size)
            }
        }
        return n
    }

    /**
     * The pictures of [extras] as a library zip holds them (§2.4, §2.7–§2.9), with their files ([file]: a file's id, colour
     * or mask -> the file, null when it is gone): the fallback's (its order kept), each calendar's 31 day icons, colour and
     * Monet (a calendar missing one, or whose paths would be too long to be read, is left out), the layers of colour icons
     * beside the icons ([icons]: an icon's file -> its paths in the zip: every app it is of gets them), clocks' layers (a
     * set missing one is left out),
     * calendars' backgrounds, and beside each colour picture of these its dark one (§2.12; a calendar's days all or none).
     */
    internal fun extrasFiles(extras: PackExtras?, icons: Map<String, List<String>> = emptyMap(), file: (String) -> File?): List<Pair<String, File>> {
        if (extras == null) return emptyList()
        val out = ArrayList<Pair<String, File>>()
        /** The dark picture of [id], a colour picture at [path]. */
        fun dark(id: String, path: String) {
            val p = LibraryZip.darkPath(path).takeIf { it.length <= Safe.MAX_ZIP_PATH } ?: return
            extras.darks[id]?.let(file)?.let { out += p to it }
        }
        extras.fallback?.let { f ->
            f.backs.forEachIndexed { i, id -> file(id)?.let { out += ".iconback_${i + 1}.png" to it } }
            f.mask?.let(file)?.let { out += ".iconmask.png" to it }
            f.upon?.let(file)?.let { out += ".iconupon.png" to it }
        }
        for ((calendars, suffix) in listOf(extras.calendars to "icon", extras.monoCalendars to "monochrome")) for ((t, days) in calendars) {
            val pkg = t.substringBefore('/')
            val act = t.substringAfter('/', "")
            val stem = if (act.isEmpty()) "$pkg/.${suffix}_" else "$pkg/.${act}_${suffix}_"
            if (stem.length + "31.png".length > Safe.MAX_ZIP_PATH) continue
            val fs = ArrayList<File>(LibraryZip.DAYS)
            for (id in days) fs += file(id) ?: break
            if (fs.size != LibraryZip.DAYS) continue
            fs.forEachIndexed { i, f -> out += "$stem${i + 1}.png" to f }
            if (extras.darkDays(days)?.all { file(it) != null } == true) days.forEachIndexed { i, id -> dark(id, "$stem${i + 1}.png") }
        }
        for ((icon, l) in extras.layers) for (path in icons[icon].orEmpty()) {
            val (fg, bg) = LibraryZip.layerPaths(path) ?: continue
            l.foreground?.let(file)?.let { out += fg to it }
            l.background?.let(file)?.let { out += bg to it }
        }
        for (icon in extras.darks.keys) icons[icon]?.forEach { dark(icon, it) }
        for ((t, c) in extras.clocks) for ((layers, name) in listOf(c.layers to "clock_", c.monoLayers to "clock_mono_")) {
            val fs = layers.mapNotNull { file(it.file) }
            if (fs.size != layers.size) continue
            val paths = fs.indices.mapNotNull { LibraryZip.appExtraPath(t, "$name${it + 1}.png") }
            if (paths.size != fs.size) continue
            fs.forEachIndexed { i, f ->
                out += paths[i] to f
                dark(layers[i].file, paths[i])
            }
        }
        for ((t, id) in extras.dateBackgrounds) {
            val p = LibraryZip.appExtraPath(t, "calendar_background.png") ?: continue
            file(id)?.let {
                out += p to it
                dark(id, p)
            }
        }
        for ((t, m) in extras.dynamic) for ((name, id) in m) {
            val p = LibraryZip.appExtraPath(t, "dynamic_$name.png") ?: continue
            file(id)?.let { out += p to it }
        }
        return out
    }

    /**
     * What a library zip says of [extras] in its pack data file (§2.10): categories and keywords' icons by their paths
     * ([icons]: an icon's file -> its path in the zip; icons not in it are left out) and the clocks whose layers are
     * among [written].
     */
    internal fun packData(extras: PackExtras, icons: Map<String, String>, written: Set<String>): LibraryZip.PackData {
        val categories = extras.categories.map { c -> c.title to c.files.mapNotNull { icons[it] } }.filter { it.second.isNotEmpty() }
        val special = extras.special.mapValues { (_, fs) -> fs.mapNotNull { icons[it] } }.filterValues { it.isNotEmpty() }
        val clocks = LinkedHashMap<String, LibraryZip.Clock>()
        for ((t, c) in extras.clocks) {
            fun roles(layers: List<PackExtras.ClockLayer>, name: String) =
                layers.map { it.role }.takeIf { r -> r.indices.all { LibraryZip.appExtraPath(t, "$name${it + 1}.png") in written } }.orEmpty()
            val layers = roles(c.layers, "clock_")
            val mono = roles(c.monoLayers, "clock_mono_")
            if (layers.isNotEmpty() || mono.isNotEmpty()) clocks[t] = LibraryZip.Clock(layers, mono, c.hour, c.minute, c.second)
        }
        return LibraryZip.PackData(categories, special, clocks, extras.calendarText)
    }

    /** An icon as it goes into a zip: its path there, its file here (an id: the same picture, the same id), its kind. */
    internal data class ZipIcon(val path: String, val file: String, val color: Boolean)

    /**
     * [entries] with the apps whose icons (Monet and colour, as many as they have) are all the same as an earlier app's
     * taken out, and those apps as aliases of it (§4.3: an alias uses all of its app's icons, so only apps alike in
     * every icon qualify). The rule is :format's [Dedupe] (the library tool writes aliases by it too).
     */
    internal fun dedupe(entries: List<ZipIcon>, extras: PackExtras? = null): Pair<Map<String, String>, List<ZipIcon>> {
        val pictures = entries.map { Dedupe.Picture(it.path, it.color, it.file) }
        val aliases = Dedupe.aliases(pictures, extras = extras?.let(::extrasKeys).orEmpty())
        if (aliases.isEmpty()) return emptyMap<String, String>() to entries
        val kept = Dedupe.kept(pictures, aliases).mapTo(HashSet()) { it.path }
        return aliases to entries.filter { it.path in kept }
    }

    /**
     * A key of each target's calendars, clock, calendar background and dynamic pictures in [extras] ([Dedupe.aliases]): apps with the same
     * key have the same of each (files are ids: the same picture, the same id).
     */
    internal fun extrasKeys(extras: PackExtras): Map<String, String> {
        val parts = HashMap<String, MutableList<String>>()
        fun add(t: String, part: String) { parts.getOrPut(t) { ArrayList() } += part }
        for ((t, days) in extras.calendars) add(t, "day:" + days.joinToString(","))
        for ((t, days) in extras.monoCalendars) add(t, "monoday:" + days.joinToString(","))
        for ((t, c) in extras.clocks) add(t, "clock:" + c.layers.joinToString(",") { "${it.role.id}=${it.file}" } + ";" +
            c.monoLayers.joinToString(",") { "${it.role.id}=${it.file}" } + ";${c.hour}:${c.minute}:${c.second}")
        for ((t, f) in extras.dateBackgrounds) add(t, "background:$f")
        for ((t, m) in extras.dynamic) for ((name, f) in m) add(t, "dynamic:$name:$f")
        return parts.mapValues { (_, p) -> Dedupe.extrasKey(p) }
    }

    /** The info file (compact JSON: it goes out with every copy), with [aliases] in order and the fallback's [scale] (§4.5). */
    private fun writeInfo(z: ZipOutputStream, lib: LibraryRef, aliases: Map<String, String>, scale: Float?) {
        z.putNextEntry(ZipEntry(INFO))
        z.write(JSONObject().apply {
            put("format", FORMAT)
            put("name", lib.name)
            lib.libId?.let { put("id", it) }
            if (lib.author.isNotEmpty()) put("author", lib.author)
            if (lib.designer.isNotEmpty()) put("designer", lib.designer)
            if (lib.description.isNotEmpty()) put("description", lib.description)
            if (lib.version.isNotEmpty()) put("version", lib.version)
            if (lib.license.isNotEmpty()) put("license", lib.license)
            lib.homepage?.let { put("homepage", it) }
            if (lib.shape != ColorShape.KEEP) put("shape", lib.shape.id)
            if (lib.translations.isNotEmpty()) put("translations", LibraryRef.translationsJson(lib.translations))
            if (aliases.isNotEmpty()) put("aliases", JSONObject().apply { for ((app, of) in aliases) put(app, of) })
            // (As the float reads: 0.8, not 0.800000011920929.)
            scale?.let { put("fallback", JSONObject().put("scale", it.toString().toDouble())) }
            put("app", "HomeTint")
            put("app_version", BuildConfig.VERSION_NAME)
        }.toString().toByteArray())
        z.closeEntry()
    }

    internal fun zipPath(icon: LibIcon, used: Set<String>): String? {
        val suffix = if (icon.color) "icon" else "monochrome"
        val t = icon.target
        if (t != null) {
            val pkg = t.substringBefore('/')
            val act = t.substringAfter('/', "").let { if (it.startsWith(".")) pkg + it else it }
            val p = if (act.isEmpty()) "$pkg/$suffix.png" else "$pkg/${act}_$suffix.png"
            // (A path past the format's limit would be written but never read: such an icon goes as one to pick by hand.)
            if (PACKAGE.matches(pkg) && p !in used && p.length <= Safe.MAX_ZIP_PATH) return p
        }
        // Icons without an app, to be picked by hand: under "icons/", a colour one as ".<name>_icon.png" (§2.6; not
        // "._…", a macOS resource file's name).
        // (A Monet icon's name read back as the icon it is: not as a widget's size variant ("_4x2", left out), nor as one
        // of the app its name, as it is cut, would be the package or class name of. A colour icon's, a dot file's, is
        // read as neither.)
        val cut = icon.name.replace(UNSAFE, "_").trim().trimStart('.', '_').take(80)
        val name = if (icon.color) cut else cut.replace(LibraryZip.SIZE_VARIANT) { "_${it.groupValues[1]}-${it.groupValues[2]}" }
        val base = (if (!icon.color && Safe.target(name.removeSuffix("_monochrome")) != null) name.replace('.', '_') else name)
            .ifEmpty { "icon" }
        fun path(n: String) = if (icon.color) "icons/.${n}_icon.png" else "icons/$n.png"
        var p = path(base)
        var i = 2
        while (p in used) p = path("$base (${i++})")
        return p
    }

    /** Library [lib] as a zip in the cache (one at a time) and the address other apps may read it from. */
    @WorkerThread
    fun shareFile(ctx: Context, lib: LibraryRef, progress: (done: Int, total: Int) -> Unit = { _, _ -> }): Uri {
        val dir = File(ctx.cacheDir, "shared").apply {
            deleteRecursively()
            mkdirs()
        }
        val f = File(dir, fileName(lib.name))
        try {
            f.outputStream().use { writeZip(lib, it, progress) }
        } catch (t: Throwable) {
            f.delete()
            throw t
        }
        return androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }

    // ---- the saved library -----------------------------------------------------------------------------------------

    /**
     * Adds a mask to the saved library (created on first use, named [defaultName]). The icon becomes [target]'s
     * library match; an older icon matched to the same target stays in the library, unmatched. One at a time: two
     * quick saves could otherwise lose one, or make two saved libraries.
     */
    @WorkerThread
    @Synchronized
    fun save(ctx: Context, defaultName: String, iconName: String, target: String?, mask: ByteArray, source: String? = null): LibraryRef {
        val file = Store.saveMask(mask)
        val existing = Store.config.libraries.firstOrNull { it.saved }
        val id = existing?.id ?: newId()
        var icons = emptyList<LibIcon>()
        val _ = Store.editLibrary(id) { old ->
            (old.filterNot { it.file == file && it.target == target }
                .map { if (target != null && !it.color && it.target == target) it.copy(target = null) else it } + LibIcon(iconName, file, target, source))
                .also { icons = it }
        }
        val installed = launcherActivities(ctx).keys
        val matched = matched(icons.mapNotNull { it.target }, installed)
        var result = existing ?: LibraryRef(id, defaultName, true, 0, 0, saved = true)
        Store.update { c ->
            val cur = c.libraries.firstOrNull { it.id == id }
            result = (cur ?: result).copy(count = icons.count { !it.color }, matched = matched)
            c.copy(libraries = if (cur != null) c.libraries.map { if (it.id == id) result else it } else c.libraries + result)
        }
        return result
    }

    /** Libraries [ids]' matched apps among the installed ones (for the list summary after app installs/removals). */
    @WorkerThread
    fun matchedCounts(ctx: Context, ids: List<String>): Map<String, Int> {
        val installed = launcherActivities(ctx).keys
        return ids.associateWith { id -> matched(Store.libraryIcons(id).mapNotNull { it.target }, installed) }
    }

    /** [icons] with those for apps on this phone ([target]: the app an icon is for) before the rest, each in their order. */
    @WorkerThread
    fun <T> hereFirst(ctx: Context, icons: List<T>, target: (T) -> String?): List<T> {
        val installed = launcherActivities(ctx).keys
        val (here, rest) = icons.partition { i -> target(i)?.substringBefore('/')?.let(installed::contains) == true }
        return here + rest
    }

    /**
     * Apps here ([installed] packages) a library with icons for [targets] gives one: its own, and with Config.sameKind
     * this phone's apps of a kind of system app it has an icon for under another package (Store.standIns).
     */
    internal fun matched(targets: Collection<String>, installed: Set<String>, sameKind: Boolean = Store.config.sameKind): Int {
        val out = targets.mapNotNullTo(HashSet()) { it.substringBefore('/').takeIf(installed::contains) }
        if (sameKind) for (t in targets) {
            if ('/' in t) continue
            val role = moe.shiomi.hometint.format.SystemApps.roleOf(t) ?: continue
            for (p in role.apps) if (p in installed && p != Store.SHARED_CONTACTS) out += p
        }
        return out.size
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    /**
     * The apps with a launcher entry here, and their entry points: this user's; its other profiles' (a work profile's: the
     * launcher looks icons up by package for them too); and archived ones, still on the home screen (without entry
     * points). Android's private space can't be seen by an app that isn't the home app.
     */
    @SuppressLint("QueryPermissionsNeeded") // (Only the archived ones are wanted of the list, as far as they can be seen.)
    internal fun launcherActivities(ctx: Context): Map<String, List<String>> {
        val pm = ctx.packageManager
        val own = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.activityInfo.name }
        val la = ctx.getSystemService(LauncherApps::class.java)
        val profiles = runCatching { la.profiles - Process.myUserHandle() }.getOrDefault(emptyList()).flatMap { user ->
            runCatching { la.getActivityList(null, user).map { it.componentName.packageName to it.componentName.className } }.getOrDefault(emptyList())
        }
        val archived = if (Build.VERSION.SDK_INT < 35) emptyList() else runCatching {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES))
                .mapNotNull { a -> a.packageName.takeIf { a.isArchived } }
        }.getOrDefault(emptyList())
        return entryPoints(own, profiles, archived)
    }

    /** [launcherActivities] of what the system lists: [own] first, each entry point once. */
    internal fun entryPoints(own: List<Pair<String, String>>, profiles: List<Pair<String, String>>, archived: List<String>): Map<String, List<String>> {
        val out = own.groupByTo(LinkedHashMap(), { it.first }, { it.second })
        for ((pkg, name) in profiles) {
            // (Android's stand-in for an app without a launcher entry.)
            if (name == "android.app.AppDetailsActivity") continue
            val names = out.getOrPut(pkg) { ArrayList() }
            if (name !in names) names += name
        }
        for (pkg in archived) if (pkg !in out) out[pkg] = ArrayList()
        return out
    }

    /** Most bytes read from one image file someone picks or drops. */
    const val MAX_IMAGE_BYTES = 32 shl 20

    /** The stream's bytes, or null when there are more than [max]. */
    internal fun readLimited(input: InputStream, max: Int): ByteArray? = LibraryZip.readLimited(input, max)

    /**
     * Decodes an image no larger than [max] on its longer side. The size is read first: a small file can declare an
     * enormous picture, so one declaring more than [MAX_IMAGE_SIDE] on a side is refused unread.
     */
    internal fun decodeSampled(bytes: ByteArray, max: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val big = maxOf(bounds.outWidth, bounds.outHeight)
        if (big <= 0 || bounds.outWidth > MAX_IMAGE_SIDE || bounds.outHeight > MAX_IMAGE_SIDE) return null
        val o = BitmapFactory.Options().apply { inSampleSize = 1 }
        while (big / (o.inSampleSize * 2) >= max) o.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    }

    /**
     * A Monet icon as a PNG of our own: transparent square icons are drawn again as they are (at most MASK_MAX), opaque
     * images become a generated mask. Null if not an image. (The original bytes only when they are nothing but pixels:
     * whatever else a file carried stays out. Drawn again, a library's packed picture would be larger, and packed once
     * more for every export.)
     */
    internal fun normalize(bytes: ByteArray): ByteArray? {
        val b = decodeSampled(bytes, Keys.MASK_MAX) ?: return null
        if (b.width < 16 || b.height < 16) return null
        if (b.width == b.height && b.width <= Keys.MASK_MAX && MonoGenerator.hasTransparency(b)) return if (keepsBytes(bytes, b.width, b.height)) bytes else Store.png(b)
        return MonoGenerator.fromImportedMono(b)?.let(Store::png)
    }

    /** Whether image file [bytes], decoded at [width] × [height], is kept as it is: nothing but pixels, and no more of them than that. */
    internal fun keepsBytes(bytes: ByteArray, width: Int, height: Int): Boolean = PngCompress.isPlain(bytes) && ImageHeader.size(bytes) == width to height

    /** A colour icon as a square PNG of our own, at most [COLOR_MAX] px (centred on transparency when it isn't square). */
    internal fun normalizeColor(bytes: ByteArray): ByteArray? = decodeSampled(bytes, COLOR_MAX)?.let { b ->
        if (b.width == b.height && b.width in 16..COLOR_MAX && keepsBytes(bytes, b.width, b.height)) bytes else normalizeColor(b)
    }

    /** [b] as [normalizeColor] makes a colour icon of a file's picture. */
    internal fun normalizeColor(b: Bitmap): ByteArray? {
        if (b.width < 16 || b.height < 16) return null
        val side = minOf(COLOR_MAX, maxOf(b.width, b.height))
        if (b.width == b.height && b.width <= COLOR_MAX) return Store.png(b)
        val out = createBitmap(side, side)
        val k = side / maxOf(b.width, b.height).toFloat()
        val w = b.width * k
        val h = b.height * k
        Canvas(out).drawBitmap(b, null, RectF((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
        return Store.png(out)
    }
}
