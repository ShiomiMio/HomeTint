// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import io.github.libxposed.service.XposedService
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.LauncherBridge
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.app.Xposed
import moe.shiomi.hometint.core.ColorLook
import moe.shiomi.hometint.core.IconRender
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.format.SystemApps
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONObject

/**
 * The module configuration: kept in this app's files, published to the launcher through LSPosed (remote
 * preferences for the rules, remote files for the icon masks). Every edit is saved and published, debounced.
 */
// [app] is the Application context (see init), which lives as long as the process: no Activity is ever kept here.
@SuppressLint("StaticFieldLeak")
object Store {
    private const val TAG = "HomeTint"
    private const val PUBLISH_DELAY_MS = 500L
    /** Apps installed one after the other are published together (soon enough that Android hasn't frozen the process yet). */
    private const val APPS_DELAY_MS = 3_000L
    private const val GC_MIN_AGE_MS = 10 * 60_000L
    /** Clean-up runs this long after the last change (both editions, whether anything is published or not). */
    private const val GC_DELAY_MS = 30_000L
    /** How long files a removed library or a replaced configuration needs are kept, so Undo can bring them back. */
    private const val UNDO_HOLD_MS = 5 * 60_000L

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val libIndex = ConcurrentHashMap<String, List<LibIcon>>()

    /**
     * Held while a library's files are read into [libIndex] / [extrasIndex] or written: a read that began before a write
     * can't put what it read after the write's own, and [editLibrary]'s read and write are one step.
     */
    private val libraryLock = Any()

    /** Single thread for all file and LSPosed work, so saves, publishes and imports never interleave. */
    val io: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "HomeTintStore") }

    @Volatile
    var config = Config()
        private set

    /** Bumped on every change: what was read before one is of other settings (PreviewData). */
    @Volatile
    var revision = 0L
        private set

    val iconsDir get() = File(app.filesDir, "icons").apply { mkdirs() }
    /** Colour icons of libraries (and their covers): "c" + SHA-1, never sent to the launcher. */
    val colorsDir get() = File(app.filesDir, "colors").apply { mkdirs() }
    val sourcesDir get() = File(app.filesDir, "sources").apply { mkdirs() }
    val librariesDir get() = File(app.filesDir, "libraries").apply { mkdirs() }
    /**
     * The Huawei / Honor themes libraries were imported from, by library id ("<id>.hwt"): what a theme written from that
     * library keeps (its wallpapers, lock screen, everything but the icons). Not in backups (a theme may be large).
     */
    val themesDir get() = File(app.filesDir, "themes").apply { mkdirs() }

    /** The theme library [id] was imported from, if it was. */
    fun themeOriginal(id: String): File? = File(themesDir, "$id.hwt").takeIf { it.isFile }

    /**
     * Library [id]'s theme ([themeOriginal]) moved aside for an Undo ("<id>.hwt.undo-<time>": cleaned up as anything the
     * configuration doesn't refer to, once Undo is over); null when it has none.
     */
    fun setThemeAside(id: String): File? {
        val f = themeOriginal(id) ?: return null
        val aside = File(themesDir, "$id.hwt.undo-" + System.currentTimeMillis())
        if (!f.renameTo(aside)) return null
        keepFilesForUndo()
        aside.setLastModified(System.currentTimeMillis())
        return aside
    }

    /** Theme [aside] (from [setThemeAside]) as library [id]'s theme again. */
    fun putThemeBack(id: String, aside: File) {
        if (aside.isFile) aside.renameTo(File(themesDir, "$id.hwt"))
    }
    private val configFile get() = File(app.filesDir, "config.json")
    private fun state() = app.getSharedPreferences("publish", Context.MODE_PRIVATE)

    /** Why the saved configuration couldn't be used as it was saved; the settings say so. */
    enum class Problem {
        /**
         * config.json is damaged and has no readable previous copy: HomeTint shows its defaults and saves, publishes and
         * cleans up nothing (the damaged file stays where it is) until a backup is restored or the settings are reset.
         */
        UNREADABLE,

        /** config.json was damaged or gone, and its previous copy was used: the last change or so may be missing. */
        FROM_PREVIOUS,
    }

    /** What was wrong with the saved configuration at start (null: nothing); Compose reads it. */
    var problem by mutableStateOf<Problem?>(null)
        private set

    /** The saved configuration couldn't be read: nothing is saved over it, published or cleaned up ([Problem.UNREADABLE]). */
    val configUnreadable: Boolean get() = problem == Problem.UNREADABLE

    /** The user has seen [Problem.FROM_PREVIOUS]. */
    fun dismissProblem() {
        if (problem != Problem.FROM_PREVIOUS) return
        problem = null
        // (config.json is written again: missing at the next start, the same would be said once more.)
        io.execute { save(config) }
    }

    /** The last save of the configuration failed (storage full or such); the next one that goes through clears it. */
    var saveFailed by mutableStateOf(false)
        private set

    /**
     * Why the icons couldn't be handed to the launcher the last time (storage full, the framework refused), in the
     * system's words; null when they were, or nothing was tried. Compose reads it.
     */
    var publishProblem by mutableStateOf<String?>(null)
        private set

    fun dismissPublishProblem() {
        publishProblem = null
    }

    private fun markSaveFailed(v: Boolean) {
        if (saveFailed != v) saveFailed = v
    }

    /** Libraries whose icon list is there but can't be read (see [libraryIcons]). */
    private val unreadable: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Libraries whose [PackExtras] file is there but can't be read (see [packExtras]). */
    private val unreadableExtras: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Libraries of the configuration whose icon list can't be read (they show no icons) or what they keep beside it (their
     * dark icons, clocks and calendars don't show); nothing is cleaned up meanwhile.
     */
    val unreadableLibraries: Set<String>
        get() = config.libraries.mapNotNullTo(LinkedHashSet()) { lib -> lib.id.takeIf { it in unreadable || it in unreadableExtras } }

    /**
     * Something the configuration needs can't be read: nothing is cleaned up or deleted from the launcher, and no
     * automatic backup replaces a good one with what is left.
     */
    val damaged: Boolean get() = configUnreadable || unreadableLibraries.isNotEmpty()

    /**
     * Whether the settings or library [id] (null: an applied one) can't be read, each read here first: what was made of
     * them before (icon packs, system icon files) then stays as it is, rather than be made again from what is left.
     */
    @WorkerThread
    fun cannotRead(id: String? = null): Boolean {
        if (configUnreadable) return true
        val ids = config.libraries.mapNotNull { lib -> lib.id.takeIf { if (id == null) lib.enabled else it == id } }
        ids.forEach {
            libraryIcons(it)
            packExtras(it)
        }
        return ids.any { it in unreadable || it in unreadableExtras }
    }

    /**
     * Whether HomeTint's icons are to be in the system's own places; while the settings can't be read, whether they are
     * there (a restored backup then leaves them on instead of taking them away).
     */
    internal val systemIconsOn: Boolean
        get() = if (configUnreadable) SystemIcons.written(app) || HyperOsIcons.written(app) else config.systemIcons

    fun init(ctx: Context) {
        app = ctx.applicationContext
        synchronized(libraryLock) {
            forgetLibraries()
        }
        gcHoldUntil = 0L
        pngMinSwept = false
        saveFailed = false
        publishProblem = null
        oldPngMinGone = false
        when (val r = Durable.read(configFile) { Config.fromJson(JSONObject(String(it, Charsets.UTF_8))) }) {
            is Durable.Read.Ok -> {
                config = r.value
                problem = if (r.fromPrevious) Problem.FROM_PREVIOUS else null
                if (r.fromPrevious) Log.w(TAG, "config.json unreadable or missing: its previous copy is used")
            }
            Durable.Read.Missing -> {
                config = Config()
                problem = null
            }
            Durable.Read.Unreadable -> {
                Log.e(TAG, "config.json can't be read: nothing is saved over it until a backup is restored or settings are reset")
                config = Config()
                problem = Problem.UNREADABLE
            }
        }
        scheduleGc()
    }

    fun observe(l: () -> Unit) {
        listeners += l
    }

    fun unobserve(l: () -> Unit) {
        listeners -= l
    }

    /** Compose observes this: read it in a composable to recompose on every configuration change. */
    val tick = androidx.compose.runtime.mutableIntStateOf(0)

    private fun changed() {
        synchronized(this) { revision++ }
        main.post {
            tick.intValue++
            listeners.forEach { it() }
        }
    }

    /** Something the configuration refers to changed (a library's icons): previews and the launcher read it again. */
    fun touched() {
        changed()
        main.post { schedulePublish() }
    }

    fun update(f: (Config) -> Config) {
        val c: Config
        synchronized(this) {
            c = f(config)
            if (c == config) return
            config = c
        }
        // The latest one, whatever thread changed it last (saves of older configs could otherwise land after it).
        io.execute { save(config) }
        changed()
        schedulePublish()
    }

    /**
     * A configuration with its libraries' icon lists, taken before a reset or a restored backup so it can be undone. A
     * library that couldn't be read isn't among them: an Undo leaves its file as it is, rather than empty it.
     */
    class Snapshot internal constructor(
        internal val config: Config, internal val libraries: Map<String, List<LibIcon>>, internal val extras: Map<String, PackExtras?> = emptyMap(),
    )

    @Volatile
    private var gcHoldUntil = 0L

    /** Keeps files the configuration no longer refers to for a while, so an Undo can bring them back. */
    fun keepFilesForUndo() {
        // (Not the wall clock: set right by the network, it could jump past the end at once.)
        gcHoldUntil = SystemClock.elapsedRealtime() + UNDO_HOLD_MS
    }

    /** The current configuration, for [restore]; keeps the files it refers to for a while. [also]: libraries it doesn't name. */
    @WorkerThread
    fun snapshot(also: Set<String> = emptySet()): Snapshot {
        keepFilesForUndo()
        val c = config
        val ids = c.libraries.mapTo(LinkedHashSet()) { it.id } + also
        val icons = ids.associateWith(::libraryIcons)
        val extras = ids.associateWith(::packExtras)
        return Snapshot(c, icons.filterKeys { it !in unreadable }, extras.filterKeys { it !in unreadableExtras })
    }

    @WorkerThread
    fun restore(s: Snapshot) {
        keepFilesForUndo()
        s.libraries.forEach { (id, icons) -> writeLibrary(id, icons) }
        s.extras.forEach { (id, x) -> writePackExtras(id, x) }
        replaceAll(s.config)
    }

    /** The libraries of [s] as they were, as far as that goes: a restore stopped halfway (the configuration is still [s]'s). */
    @WorkerThread
    internal fun putBack(s: Snapshot) {
        s.libraries.forEach { (id, icons) -> if (libIndex[id] !== icons) bestEffort { writeLibrary(id, icons) } }
        s.extras.forEach { (id, x) -> if (extrasIndex[id] !== x) bestEffort { writePackExtras(id, x) } }
    }

    /** Undoable reset: returns what was replaced. */
    @WorkerThread
    fun reset(): Snapshot = snapshot().also {
        replaceAll(Config())
        keepFilesForUndo()
    }

    /**
     * Replaces the whole configuration (a restored backup, a reset, an Undo of those): saved first, so when that fails
     * (it throws) nothing is replaced. A configuration that couldn't be read is copied aside first and never deleted.
     */
    @WorkerThread
    internal fun replaceAll(c: Config) {
        val bytes = c.toJson().toString(1).toByteArray()
        if (configUnreadable) {
            Durable.copyAside(configFile)
            Durable.copyAside(Durable.previous(configFile))
            Durable.write(configFile, bytes)
            // The previous copy was unreadable as well: replaced too, so damage before the next save falls back to this
            // configuration instead of reading as unreadable again.
            val prev = Durable.previous(configFile)
            runCatching { Durable.write(prev, bytes) }.onFailure { prev.delete() }
        } else {
            Durable.writeKeepingPrevious(configFile, bytes)
        }
        synchronized(this) { config = c }
        problem = null
        markSaveFailed(false)
        synchronized(libraryLock) { forgetLibraries() }
        changed()
        main.post { schedulePublish() }
    }

    @WorkerThread
    private fun save(c: Config) {
        if (configUnreadable) {
            Log.w(TAG, "configuration not saved: config.json can't be read (restore a backup or reset the settings)")
            return
        }
        try {
            Durable.writeKeepingPrevious(configFile, c.toJson().toString(1).toByteArray())
            markSaveFailed(false)
        } catch (t: Throwable) {
            Log.e(TAG, "configuration not saved", t)
            markSaveFailed(true)
        }
    }

    // ---- icon files ----------------------------------------------------------------------------------------------

    private fun hash(prefix: Char, bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-1").digest(bytes)
        return prefix + d.joinToString("") { "%02x".format(it) }
    }

    /**
     * HomeTint's PNG [f] as small as PngCompress makes it, without changing how a pixel looks: for what leaves the phone
     * (libraries shared, exported or uploaded, icon packs). Kept in the cache under its own name (a content hash: never
     * stale); the file as it is when that is smaller or it can't be read, and as it is without its metadata
     * ([PngCompress.stripped]) when its colours aren't sRGB's (a theme's Display P3 layers): written again here, they
     * would be cut to sRGB's. One of 16 bits a channel is written again at 8 (LIBRARY_FORMAT §3), in sRGB.
     */
    @WorkerThread
    fun smallest(f: File): ByteArray = smallest(f.name) { f.readBytes() }

    /** PNG [bytes] as [smallest] makes a file of them: cached by their id as [kind] (a colour icon's is its file's). */
    @WorkerThread
    fun smallest(bytes: ByteArray, kind: Char): ByteArray = smallest(hash(kind, bytes) + ".png") { bytes }

    /** Where [smallest] keeps what it made ("png-min" before 1.0.5 made pictures with a colour profile sRGB's). */
    private const val PNG_MIN = "png-min-2"

    /** A picture in [PNG_MIN] not used for this long goes: it can be made again. */
    private const val PNG_MIN_KEEP_MS = 30 * 86_400_000L

    @Volatile private var oldPngMinGone = false
    @Volatile private var pngMinSwept = false

    /** What [read] gives as [smallest] makes a file of it, cached under [name], which has to name what it holds. */
    @WorkerThread
    internal fun smallest(name: String, read: () -> ByteArray): ByteArray {
        if (!oldPngMinGone) {
            oldPngMinGone = true
            bestEffort { File(app.cacheDir, "png-min").deleteRecursively() }
        }
        val cache = File(File(app.cacheDir, PNG_MIN).apply { mkdirs() }, name)
        if (cache.isFile && cache.length() > 0) {
            // (When it was last of use: see [collectGarbage].)
            val now = System.currentTimeMillis()
            if (now - cache.lastModified() > PNG_MIN_KEEP_MS / 10) cache.setLastModified(now)
            return cache.readBytes()
        }
        val original = read()
        // (Already so small: not kept in the cache either, the file itself is as quick to read.)
        if (moe.shiomi.hometint.format.PngCompress.isPacked(original)) return original
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(original, 0, original.size, bounds)
        // (Android's own reading says what its colours are; an sRGB profile is sRGB's. Where it says nothing, its chunks.)
        val space = bounds.outColorSpace
        val own = if (space != null) space != ColorSpace.get(ColorSpace.Named.SRGB) else moe.shiomi.hometint.format.PngCompress.hasColorProfile(original)
        val deep = bounds.outConfig == Bitmap.Config.RGBA_F16 ||
            (original.size > 24 && original[1] == 'P'.code.toByte() && original[12] == 'I'.code.toByte() && original[24].toInt() == 16)
        val best = if (own && !deep) moe.shiomi.hometint.format.PngCompress.stripped(original) ?: original else {
            // (Not premultiplied: the pixels exactly as the file has them; in sRGB, as getPixels gives them.)
            val o = BitmapFactory.Options().apply {
                inPremultiplied = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val b = BitmapFactory.decodeByteArray(original, 0, original.size, o) ?: return original
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            b.recycle()
            val small = runCatching { moe.shiomi.hometint.format.PngCompress.encode(o.outWidth, o.outHeight, px) }.getOrNull()
            if (small != null && (small.size < original.size || deep || own)) small else original
        }
        bestEffort { writeAtomic(cache, best) }
        return best
    }

    /** The id [bytes] are stored under as a mask ('i'), a colour icon ('c') or a source image ('s'): their hash. */
    fun idOf(kind: Char, bytes: ByteArray): String = hash(kind, bytes)

    fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** Stores a mask (white glyph on transparent, 108 dp canvas) and returns its id. */
    @WorkerThread
    fun saveMask(bytes: ByteArray): String {
        val id = hash('i', bytes)
        keep(File(iconsDir, "$id.png"), bytes)
        return id
    }

    /**
     * Content-addressed file [f] holding [bytes]: written when it isn't there (or is empty), else marked as used just
     * now, so a clean-up running meanwhile doesn't take a file an import has just found again.
     */
    private fun keep(f: File, bytes: ByteArray) {
        if (f.length() > 0 && f.setLastModified(System.currentTimeMillis())) return
        writeAtomic(f, bytes)
    }

    @WorkerThread
    fun saveMask(b: Bitmap) = saveMask(png(b))

    /** Stores a colour icon (PNG) and returns its id. */
    @WorkerThread
    fun saveColor(bytes: ByteArray): String {
        val id = hash('c', bytes)
        keep(File(colorsDir, "$id.png"), bytes)
        return id
    }

    fun color(id: String?): Bitmap? =
        if (Config.isColorId(id)) BitmapFactory.decodeFile(File(colorsDir, "$id.png").path) else null

    /** Stores an original image (for regenerating a mask with another mode) and returns its id. */
    @WorkerThread
    fun saveSource(b: Bitmap): String = saveSource(png(b))

    @WorkerThread
    fun saveSource(bytes: ByteArray): String {
        val id = hash('s', bytes)
        keep(File(sourcesDir, "$id.png"), bytes)
        return id
    }

    fun mask(id: String?): Bitmap? =
        if (Keys.isFileId(id)) BitmapFactory.decodeFile(File(iconsDir, "$id.png").path) else null

    /** Whether [mask] has a file for [id] (not whether it can be read). */
    fun hasMask(id: String?) = Keys.isFileId(id) && File(iconsDir, "$id.png").isFile

    fun source(id: String?): Bitmap? =
        if (id != null && id.matches(Regex("s[0-9a-f]{40}"))) BitmapFactory.decodeFile(File(sourcesDir, "$id.png").path) else null

    // (A temporary file of its own each time: images are saved from several threads at once, as a restore does, and two
    // of them may be the same picture.)
    private fun writeAtomic(f: File, bytes: ByteArray) {
        val tmp = File.createTempFile(f.name, ".tmp", f.parentFile)
        try {
            tmp.writeBytes(bytes)
            try {
                java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            } catch (e: IOException) {
                // (Another thread saved the same picture meanwhile: named by its content, it is this one.)
                if (f.length() != bytes.size.toLong()) throw IOException("not saved: ${f.name}", e)
            }
        } finally {
            tmp.delete()
        }
    }

    /** Masks for previews, alpha-only (a quarter of ARGB), up to 8 MB; ids are content hashes, so never stale. */
    private val previewMasks = object : android.util.LruCache<String, Bitmap>(8 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** As [Previews.trim], for what they are drawn from. */
    fun trim() = previewMasks.evictAll()

    val localFiles = Resolver.Files { id ->
        previewMasks.get(id) ?: mask(id)?.let { argb ->
            val a = IconRender.toAlpha8(argb) ?: argb
            if (a !== argb) argb.recycle()
            previewMasks.put(id, a)
            a
        }
    }

    // ---- libraries ------------------------------------------------------------------------------------------------

    /**
     * Library [id]'s icons (none when it has no file). A file that is there but can't be read gives none as well, and
     * the library counts as unreadable ([unreadableLibraries]): nothing is cleaned up while it does, and the file is
     * kept aside, never written over ([writeLibrary]).
     */
    fun libraryIcons(id: String): List<LibIcon> {
        libIndex[id]?.let { return it }
        return synchronized(libraryLock) { readLibrary(id) }
    }

    private fun readLibrary(id: String): List<LibIcon> {
        libIndex[id]?.let { return it }
        if (id in unreadable) return emptyList()
        return when (val r = Durable.read(File(librariesDir, "$id.json")) { Config.libIconsFromJson(JSONObject(String(it, Charsets.UTF_8))) }) {
            is Durable.Read.Ok -> r.value.also { libIndex[id] = it }
            Durable.Read.Missing -> emptyList<LibIcon>().also { libIndex[id] = it }
            Durable.Read.Unreadable -> {
                Log.e(TAG, "library $id can't be read")
                unreadable += id
                // (Read after the page was drawn, as on a cold start: it looks again, and says so.)
                main.post { tick.intValue++ }
                emptyList()
            }
        }
    }

    /** What was read of the libraries, forgotten: read again when next needed ([libraryLock] held). */
    private fun forgetLibraries() {
        libIndex.clear()
        extrasIndex.clear()
        unreadable.clear()
        unreadableExtras.clear()
    }

    /** Library [id]'s file gone, and what was read of it: a library that was never added (Convert's). */
    @WorkerThread
    internal fun dropLibrary(id: String) = synchronized(libraryLock) {
        libIndex.remove(id)
        File(librariesDir, "$id.json").delete()
        File(librariesDir, "$id$EXTRAS").delete()
        extrasIndex.remove(id)
        Unit
    }

    @WorkerThread
    fun writeLibrary(id: String, icons: List<LibIcon>) = synchronized(libraryLock) {
        writeOver(File(librariesDir, "$id.json"), id in unreadable, Config.libIconsToJson(icons).toString().toByteArray())
        unreadable -= id
        libIndex[id] = icons
    }

    /**
     * [bytes] into a library's file [f]. One that couldn't be read ([damaged]) is kept aside, not written over: it may
     * still be recovered by hand. When the write fails it is put back, so the library doesn't pass for an empty one, whose
     * pictures would be cleaned up.
     */
    private fun writeOver(f: File, damaged: Boolean, bytes: ByteArray) {
        val aside = if (damaged) Durable.setAside(f) else null
        try {
            Durable.write(f, bytes)
        } catch (t: Throwable) {
            aside?.renameTo(f)
            throw t
        }
    }

    /**
     * Library [id]'s icons changed by [change] (given them as they are; null leaves them as they are), read and written
     * as one step: edits made at the same time (an update, the saved library, a replaced icon) never lose one another.
     * Returns the icons before, or null when nothing changed.
     */
    @WorkerThread
    fun editLibrary(id: String, change: (List<LibIcon>) -> List<LibIcon>?): List<LibIcon>? = synchronized(libraryLock) {
        val before = readLibrary(id)
        val after = change(before) ?: return null
        writeLibrary(id, after)
        before
    }

    /** A library's icons before [replaceIcon], and its [PackExtras] when those changed too (null: they didn't), for [putBack]. */
    class Before internal constructor(internal val icons: List<LibIcon>, internal val extras: PackExtras?)

    /**
     * Library [id]'s [icon] (its name, file, app and kind say which) made picture [file], the user's own, with the live
     * icon the library had for that app gone: it would be drawn instead. Null when the library doesn't have the icon.
     */
    @WorkerThread
    fun replaceIcon(id: String, icon: LibIcon, file: String): Before? = synchronized(libraryLock) {
        val before = editLibrary(id) { icons ->
            val i = icons.indexOfFirst { it.file == icon.file && it.name == icon.name && it.target == icon.target && it.color == icon.color }
            // (The stored entry, with everything it holds: [icon] may only name it, as kept across a rotation. The picture is
            // the user's own now: changes of the library the icon was made from no longer concern it.)
            if (i < 0) null else icons.toMutableList().also { it[i] = icons[i].copy(file = file, from = null, edited = true) }
        } ?: return null
        val extras = packExtras(id)
        val left = extras?.withoutLive(libraryIcons(id))
        if (left == extras) return Before(before, null)
        writePackExtras(id, left)
        Before(before, extras)
    }

    /** Undoes [replaceIcon] in library [id]. */
    @WorkerThread
    fun putBack(id: String, before: Before) = synchronized(libraryLock) {
        writeLibrary(id, before.icons)
        before.extras?.let { writePackExtras(id, it) }
        Unit
    }

    /**
     * What library [id] keeps of the icon pack it was converted from (PackExtras); null when nothing, or when its file is
     * there but can't be read: the library then counts as unreadable ([unreadableLibraries]), as with its icon list.
     */
    fun packExtras(id: String): PackExtras? = synchronized(libraryLock) {
        if (id in extrasIndex) return extrasIndex[id]
        if (id in unreadableExtras) return null
        when (val r = Durable.read(File(librariesDir, "$id$EXTRAS")) { PackExtras.fromJson(JSONObject(String(it, Charsets.UTF_8))) }) {
            is Durable.Read.Ok -> r.value.takeIf { !it.isEmpty }.also { extrasIndex[id] = it }
            Durable.Read.Missing -> null.also { extrasIndex[id] = null }
            Durable.Read.Unreadable -> {
                Log.e(TAG, "what library $id keeps beside its icons can't be read")
                unreadableExtras += id
                null
            }
        }
    }

    /** Library [id]'s [PackExtras] written (none: its file goes). */
    @WorkerThread
    fun writePackExtras(id: String, extras: PackExtras?) = synchronized(libraryLock) {
        val f = File(librariesDir, "$id$EXTRAS")
        val damaged = id in unreadableExtras
        if (extras != null && !extras.isEmpty) writeOver(f, damaged, extras.toJson().toString().toByteArray())
        else if (damaged) Durable.setAside(f)
        else bestEffort { f.delete() }
        unreadableExtras -= id
        extrasIndex[id] = extras?.takeIf { !it.isEmpty }
    }

    /** Read [PackExtras] by library (null: read, none). */
    private val extrasIndex: MutableMap<String, PackExtras?> = java.util.Collections.synchronizedMap(HashMap())

    /** The suffix of a library's [PackExtras] file beside its icon list. */
    private const val EXTRAS = ".pack"

    /** A library taken out of the configuration, where it was and what was typed for a new version of it ([Drafts]), for [restoreLibrary]. */
    class Removed internal constructor(internal val lib: LibraryRef, internal val index: Int, internal val draft: String?)

    /** Removes a library; its file stays until garbage collection, so the removal can be undone. */
    fun deleteLibrary(id: String): Removed? {
        keepFilesForUndo()
        val draft = Drafts.take(app, Drafts.libraryKey(id))
        var removed: Removed? = null
        update { c ->
            val i = c.libraries.indexOfFirst { it.id == id }
            if (i < 0) c else {
                removed = Removed(c.libraries[i], i, draft)
                c.copy(libraries = c.libraries.filterIndexed { j, _ -> j != i })
            }
        }
        return removed
    }

    fun restoreLibrary(r: Removed) {
        keepFilesForUndo()
        update { c ->
            if (c.libraries.any { it.id == r.lib.id }) c
            else c.copy(libraries = c.libraries.toMutableList().apply { add(r.index.coerceAtMost(size), r.lib) })
        }
        Drafts.putBack(app, Drafts.libraryKey(r.lib.id), r.draft)
    }

    /**
     * The libraries whose icons a pack made now holds, for its credits: each applied library that gives at least one
     * app here its Monet or colour icon (the first library wins an app, as in libraryMap and colorMap), and the ones
     * icons set app by app came from. In the order they are applied.
     */
    fun creditedLibraries(c: Config, installed: Set<String>?): List<LibraryRef> {
        val used = LinkedHashSet<String>()
        val mono = HashSet<String>()
        val color = HashSet<String>()
        for (lib in c.libraries) {
            if (!lib.enabled) continue
            for (icon in libraryIcons(lib.id)) {
                val t = icon.target ?: continue
                if (installed != null && t.substringBefore('/') !in installed) continue
                val won = if (icon.color) color.add(t) else mono.add(t)
                if (won) used += lib.id
            }
        }
        for (s in standIns(c, installed, false, mono)) used += s.lib.id
        for (s in standIns(c, installed, true, color)) used += s.lib.id
        c.rules.values.mapNotNullTo(used) { r -> r.origin?.takeIf { it.kind == Origin.KIND_LIBRARY }?.library }
        return c.libraries.filter { it.id in used }
    }

    /** target -> mask id from the enabled libraries (first library wins); [installed] limits it to those apps. */
    fun libraryMap(c: Config, installed: Set<String>?): LinkedHashMap<String, String> =
        libraryOwners(c, installed).mapValuesTo(LinkedHashMap()) { it.value.second }

    /** As [libraryMap], with the library each mask comes from: target -> (library id, mask id). */
    fun libraryOwners(c: Config, installed: Set<String>?): LinkedHashMap<String, Pair<String, String>> {
        val out = LinkedHashMap<String, Pair<String, String>>()
        for (lib in c.libraries) {
            if (!lib.enabled) continue
            for (icon in libraryIcons(lib.id)) {
                if (icon.color) continue
                val t = icon.target ?: continue
                if (installed != null && t.substringBefore('/') !in installed) continue
                // A borrowed icon's copy stands in only for the rule it was saved with.
                if (icon.source != null && c.rules[t]?.line()?.substringBefore(' ') != icon.source) continue
                out.putIfAbsent(t, lib.id to icon.file)
            }
        }
        for (s in standIns(c, installed, false, out.keys)) out.putIfAbsent(s.target, s.lib.id to s.icon.file)
        return out
    }

    /** An applied library's [icon] standing in for app [target] of the same kind ([standIns]). */
    class StandIn(val target: String, val lib: LibraryRef, val icon: LibIcon)

    /**
     * With [Config.sameKind]: for each kind of system app (SystemApps) an applied library has a [color] (else Monet) icon
     * for under some package, that icon (the first library's, as for an app's own) for the packages of that kind
     * ([installed] ones; all without) that no applied library gives one ([has]: the targets that have one). Android's
     * Contacts package gets none: on many phones it is Phone too. There, Phone's entry point ([phones]) gets the icon of a
     * library's Phone, not Contacts', unless a colour icon was chosen for the whole package.
     */
    fun standIns(c: Config, installed: Set<String>?, color: Boolean, has: Set<String>): List<StandIn> {
        if (!c.sameKind) return emptyList()
        val byKind = LinkedHashMap<String, Pair<LibraryRef, LibIcon>>()
        for (lib in c.libraries) {
            if (!lib.enabled || (color && lib.color == 0)) continue
            var entry: LibIcon? = null
            for (icon in libraryIcons(lib.id)) {
                if (icon.color != color || icon.source != null) continue
                val t = icon.target ?: continue
                val role = SystemApps.roleOf(t) ?: continue
                if ('/' !in t) byKind.putIfAbsent(role.key, lib to icon) else if (entry == null && isPhoneEntry(t)) entry = icon
            }
            // (Another phone's Phone in its Contacts package, where the library has no Phone app.)
            entry?.let { byKind.putIfAbsent(PHONE, lib to it) }
        }
        if (byKind.isEmpty()) return emptyList()
        val out = ArrayList<StandIn>()
        for (role in SystemApps.ROLES) {
            val (lib, icon) = byKind[role.key] ?: continue
            for (pkg in role.apps) {
                if (pkg == SHARED_CONTACTS || '/' in pkg || pkg in has) continue
                if (installed != null && pkg !in installed) continue
                out += StandIn(pkg, lib, icon)
            }
        }
        val (lib, icon) = byKind[PHONE] ?: return out
        for (t in phones()) {
            val pkg = t.substringBefore('/')
            if (t in has || (color && pkg in c.colorRules) || (installed != null && pkg !in installed)) continue
            out += StandIn(t, lib, icon)
        }
        return out
    }

    /** What library [lib] alone, applied or not, gives apps it has no [color] (else Monet) icon of their own for ([standIns]). */
    fun standInsOf(lib: LibraryRef, color: Boolean): Map<String, LibIcon> {
        val own = libraryIcons(lib.id).filter { it.color == color }.mapNotNullTo(HashSet()) { it.target }
        return standIns(Config(libraries = listOf(lib.copy(enabled = true)), sameKind = config.sameKind), null, color, own).associate { it.target to it.icon }
    }

    private const val PHONE = "dialer"

    /** Whether [target] is Phone as an entry point of a Contacts package. */
    private fun isPhoneEntry(target: String) =
        SystemApps.roleOf(target)?.key == PHONE && SystemApps.roleOf(target.substringBefore('/'))?.key == "contacts"

    /**
     * This phone's Phone where it is an entry point of the Contacts package ("<package>/<class>"), as on HyperOS, ColorOS,
     * HarmonyOS and MagicOS; empty where Phone is an app of its own. Read once.
     */
    private fun phones(): List<String> = phoneEntries ?: runCatching {
        SystemApps.ROLES.first { it.key == "contacts" }.apps.flatMap { pkg ->
            app.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0)
                .map { pkg + "/" + it.activityInfo.name }
        }.filter(::isPhoneEntry).also { phoneEntries = it }
    }.getOrDefault(emptyList())

    /** What [phones] found (tests set it). */
    @Volatile internal var phoneEntries: List<String>? = null

    /** Android's Contacts package, Phone too on many phones: never given another app's icon of its kind. */
    internal const val SHARED_CONTACTS = "com.android.contacts"

    /**
     * target -> "file:shape" for colour icons from the applied libraries (first library wins), ":dark" added for one
     * with a picture for dark mode (PackExtras.darks, [besideIcons]); [installed] limits it to those apps.
     */
    fun colorMap(c: Config, installed: Set<String>?): LinkedHashMap<String, String> {
        val darks = besideIcons(c) { it.darks }
        val out = colorFiles(c, installed)
        if (darks.isNotEmpty()) for (e in out.entries) {
            val file = e.value.substringBefore(':')
            darks[file]?.takeIf { e.value != "-" }?.let { e.setValue(e.value + ":" + it) }
        }
        return out
    }

    /**
     * What libraries keep beside their colour icons ([of] them: pictures for dark mode, layers), by icon file: the applied
     * libraries', the first one's where several have it. One that is switched off counts only for icons set by hand that no
     * applied library has: those come from it. (Libraries by one author often share their pictures.)
     */
    private fun <V> besideIcons(c: Config, of: (PackExtras) -> Map<String, V>): Map<String, V> {
        val out = HashMap<String, V>()
        val (on, off) = c.libraries.partition { it.enabled }
        for (lib in on) packExtras(lib.id)?.let(of)?.forEach { (icon, v) -> out.putIfAbsent(icon, v) }
        val picked = c.colorRules.values.mapNotNullTo(HashSet()) { it.file }
        if (picked.isEmpty()) return out
        for (lib in on) for (icon in libraryIcons(lib.id)) if (icon.color) picked -= icon.file
        for (lib in off) packExtras(lib.id)?.let(of)?.forEach { (icon, v) -> if (icon in picked) out.putIfAbsent(icon, v) }
        return out
    }

    /**
     * [colors] (colorMap) as the launcher reads it ([Keys.COLORS]): with both layers of each icon cut to the system's
     * shape that has them, for launchers that move them apart (Launcher3, dragging an icon and opening an app).
     */
    internal fun layeredColors(c: Config, colors: Map<String, String>): Map<String, String> {
        val layers = besideIcons(c) { it.layers }
        if (layers.isEmpty()) return colors
        return colors.mapValues { (_, v) ->
            val parts = v.split(':')
            val l = layers[parts[0]]
            val shaped = c.fillShape || parts.getOrNull(1) == ColorShape.SYSTEM.id
            if (!shaped || l?.foreground == null || l.background == null) v
            else listOf(parts[0], parts[1], parts.getOrElse(2) { "" }, l.foreground, l.background).joinToString(":")
        }
    }

    /** The live icons the launcher draws for apps whose icon is a library's ([Keys.LIVE]) and the files they need. */
    internal class LiveIcons(val text: String, val masks: Set<String>, val colors: Set<String>)

    /**
     * For each app ([installed] ones; all without) whose Monet or colour icon comes from a library that keeps a live
     * icon for it (PackExtras: clocks, calendars), that live icon, as [Keys.LIVE] lines: the library giving the app's
     * icon as for its static icon (libraryOwners, IconPackBuild.colorOwners), or the one an icon picked by hand or a
     * stand-in comes from (IconPackBuild.liveSources). An app whose own rule gives it another Monet icon gets no Monet
     * live icon.
     */
    internal fun liveIcons(c: Config, installed: Set<String>?): LiveIcons {
        fun here(t: String) = installed == null || t.substringBefore('/') in installed
        val monet = LinkedHashMap<String, IconPackBuild.LiveSource>()
        // (An app with a rule of its own: only the library its icon was picked from, below, not the first one with an icon.)
        for ((t, owner) in libraryOwners(c, installed)) if (!ownMonet(c, t)) monet[t] = IconPackBuild.LiveSource(owner.first, t)
        for ((t, src) in IconPackBuild.liveSources(c, false)) if (here(t)) monet[t] = src
        val color = LinkedHashMap<String, IconPackBuild.LiveSource>()
        for ((t, lib) in IconPackBuild.colorOwners(c)) if (here(t)) color[t] = IconPackBuild.LiveSource(lib, t)
        for ((t, src) in IconPackBuild.liveSources(c, true)) if (here(t)) color[t] = src
        fun <V> lookup(m: Map<String, V>, t: String): V? = m[t] ?: m[t.substringBefore('/')]
        val lines = ArrayList<String>()
        val masks = HashSet<String>()
        val colors = HashSet<String>()
        fun darkLine(t: String, kind: Char, files: List<String>?) {
            if (files == null) return
            colors += files
            lines += "$t=$kind|" + files.joinToString(";")
        }
        fun clockLine(t: String, kind: Char, k: PackExtras.Clock, layers: List<PackExtras.ClockLayer>, into: MutableSet<String>) {
            if (layers.isEmpty()) return
            into += layers.map { it.file }
            lines += "$t=$kind|${k.hour},${k.minute},${k.second}|" + layers.joinToString(";") { "${it.role.id}:${it.file}" }
        }
        fun daysLine(t: String, kind: Char, days: List<String>, into: MutableSet<String>) {
            if (days.size != PackExtras.DAYS) return
            into += days
            lines += "$t=$kind|" + days.joinToString(";")
        }
        for ((t, src) in monet) {
            val x = packExtras(src.lib) ?: continue
            lookup(x.clocks, src.target)?.let { clockLine(t, 'k', it, it.monoLayers, masks) }
            lookup(x.monoCalendars, src.target)?.let { daysLine(t, 'd', it, masks) }
        }
        for ((t, src) in color) {
            val x = packExtras(src.lib) ?: continue
            // (Their pictures for dark mode, §2.12, on lines of their own: this library's, as another may have the same hands on
            // another face.)
            lookup(x.clocks, src.target)?.let { k ->
                clockLine(t, 'K', k, k.layers, colors)
                darkLine(t, 'N', x.darkLayers(k.layers)?.map { it.file })
            }
            lookup(x.calendars, src.target)?.let { days ->
                daysLine(t, 'D', days, colors)
                darkLine(t, 'E', x.darkDays(days))
            }
        }
        return LiveIcons(lines.sorted().joinToString("\n"), masks, colors)
    }

    /** Whether app or entry point [t] has a rule that says where its Monet icon comes from (as Rules.find: its package's too). */
    internal fun ownMonet(c: Config, t: String): Boolean =
        (c.rules[t] ?: c.rules[t.substringBefore('/')])?.let { it.kind != Rules.Kind.AUTO } ?: false

    private fun colorFiles(c: Config, installed: Set<String>?): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        // Set one by one first: a chosen icon, or the system's own (no colour icon from any library).
        val own = HashSet<String>()
        for ((t, r) in c.colorRules) {
            if (installed != null && t.substringBefore('/') !in installed) continue
            own += t
            // ("-": the system's own icon; published so an entry point set this way doesn't fall back to its package.)
            out[t] = r.file?.let { it + ":" + r.shape.id } ?: "-"
        }
        for (lib in c.libraries) {
            if (!lib.enabled || lib.color == 0) continue
            for (icon in libraryIcons(lib.id)) {
                if (!icon.color) continue
                val t = icon.target ?: continue
                if (installed != null && t.substringBefore('/') !in installed) continue
                if (t in own || t.substringBefore('/') in own) continue
                out.putIfAbsent(t, icon.file + ":" + lib.shape.id)
            }
        }
        for (s in standIns(c, installed, true, out.keys)) out.putIfAbsent(s.target, s.icon.file + ":" + s.lib.shape.id)
        return out
    }

    /** The configuration as the hook sees it, for previews (libraries unfiltered). */
    fun previewRules(c: Config = config): Rules = Rules.parse(
        c.rulesText(),
        libraryMap(c, null).entries.joinToString("\n") { "${it.key}=${it.value}" },
        c.chainText(), c.scale, c.genMode.id, false, revision,
    )

    // ---- publishing -----------------------------------------------------------------------------------------------

    private val publishTask = Runnable {
        io.execute {
            // (The no-root edition has no launcher side: its icons go out as icon packs.)
            if (Edition.MODULE) {
                publish(force = false)
                SystemIcons.request(app, config)
                HyperOsIcons.request(app, config)
                HyperOsIconsJob.schedule(app)
                PackRefreshJob.schedule(app)
            }
            LibraryUpdateJob.schedule(app)
        }
    }

    private val appsTask = Runnable { io.execute { publish(force = false) } }

    /**
     * Apps were installed or removed: published again soon, as the launcher is only given the icons of the apps on the
     * phone. For the launcher's own word (StatusProvider) and where HomeTint notices it itself (Apps.load), from any
     * thread; what comes meanwhile is done with it (One UI's launcher draws every icon again when one changes).
     */
    fun appsChanged() {
        if (Edition.MODULE && !main.hasCallbacks(appsTask)) main.postDelayed(appsTask, APPS_DELAY_MS)
    }

    private val gcTask = Runnable {
        io.execute { runCatching { collectGarbage(config) }.onFailure { Log.w(TAG, "clean-up failed", it) } }
    }

    /** Files nothing refers to are cleaned up a while after the last change, in both editions. */
    private fun scheduleGc() {
        main.removeCallbacks(gcTask)
        main.postDelayed(gcTask, GC_DELAY_MS)
    }

    private fun schedulePublish() {
        scheduleGc()
        main.removeCallbacks(publishTask)
        main.postDelayed(publishTask, PUBLISH_DELAY_MS)
    }

    /** Requests made before LSPosed connected to the app; carried out once it does (io thread only). */
    private var pendingRefresh = false
    private var pendingRearm = false

    fun onServiceBound() = io.execute {
        publish(force = pendingRefresh)
        SystemIcons.request(app, config)
        HyperOsIcons.request(app, config)
        pendingRefresh = false
        if (pendingRearm) rearmNow()
    }

    /** The system icon files once more where the last run didn't go through (root may have been granted since). */
    fun syncSystemIcons() {
        if (Edition.MODULE) io.execute {
            SystemIcons.request(app, config)
            HyperOsIcons.request(app, config)
        }
    }

    /**
     * Republishes with a new stamp, so the launcher rebuilds its icons even if nothing changed; [done] (main thread) gets
     * null, or why they couldn't be handed over ([publishProblem]).
     */
    fun refreshLauncher(done: (String?) -> Unit = {}) = io.execute {
        if (!Edition.MODULE) return@execute
        var problem: String? = null
        if (Xposed.service == null) pendingRefresh = true else {
            publish(force = true)
            problem = publishProblem
        }
        main.post { done(problem) }
    }

    /** Hands the icons over once more after [publishProblem]. */
    fun retryPublish() {
        publishProblem = null
        io.execute { publish(force = false) }
    }

    /**
     * Whether One UI Home or vivo's launcher is told to show its own icons (Keys.OWN_ICONS): not a setting, so no backup or
     * other edition takes it along.
     */
    val ownIcons: Boolean get() = state().getBoolean("own_icons", false)

    /**
     * One UI Home and vivo's launcher keep HomeTint's icons after it is switched off or removed. [on]: their own come back
     * while HomeTint is still there (LauncherBridge.State.ownIcons says when they have); off: HomeTint's again.
     */
    fun setOwnIcons(on: Boolean) = io.execute {
        state().edit(commit = true) { putBoolean("own_icons", on) }
        if (Edition.MODULE) publish(force = false)
    }

    /** Turns HomeTint back on after it paused itself; [done] (main thread) gets null, or why the framework refused. */
    fun rearmGuard(done: (String?) -> Unit) = io.execute {
        val problem = rearmNow()
        android.os.Handler(android.os.Looper.getMainLooper()).post { done(problem) }
    }

    @WorkerThread
    private fun rearmNow(): String? {
        if (!Edition.MODULE) return null
        val s = Xposed.service
        pendingRearm = s == null
        if (s == null) return null
        return runCatching {
            val prefs = s.getRemotePreferences(Keys.GROUP)
            // (Always above the last one, also when the clock was set back: the launcher re-arms when it grows.)
            prefs.edit(commit = true) { putLong(Keys.GUARD_RESET, maxOf(prefs.getLong(Keys.GUARD_RESET, 0) + 1, System.currentTimeMillis())) }
        }.onFailure { Log.w(TAG, "re-arm failed", it) }.exceptionOrNull()?.said()
    }

    /** Publishing has its own lock: update() takes the Store's on the main thread, and a publish may upload for long. */
    private val publishLock = Any()

    /**
     * The last write to the framework's preferences didn't go through: this process' copy of them says otherwise, so all
     * of them are sent the next time ([publishLock] held).
     */
    private var resend = false

    @WorkerThread
    fun publish(force: Boolean): Boolean = synchronized(publishLock) { publishLocked(force) }

    /**
     * The apps whose icons are published: those on the phone, archived ones too. Android soon stops showing HomeTint
     * those, so the launcher is asked for them; without an answer they are the ones it named last.
     */
    private fun publishedApps(): Set<String> {
        val here = Libraries.launcherActivities(app).keys
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return here
        val before = state().getStringSet(ARCHIVED, null).orEmpty()
        val now = LauncherBridge.archived(app) ?: return here + before
        if (now != before) state().edit { putStringSet(ARCHIVED, now) }
        return here + now
    }

    private fun publishLocked(force: Boolean): Boolean {
        if (!Edition.MODULE) return false
        // (The launcher keeps what it was given last rather than the defaults shown in place of a damaged configuration.)
        if (configUnreadable) return false
        val s = Xposed.service ?: return false
        val c = config
        return try {
            val installedNow = publishedApps()
            val library = libraryMap(c, installedNow)
            val colors = colorMap(c, installedNow).let { if (Launchers.current(app) in Keys.NO_ICON_PACKS) layeredColors(c, it) else it }
            val colorsText = colors.entries.joinToString("\n") { "${it.key}=${it.value}" }
            // (Each icon's file, its picture for dark mode and its layers: Keys.COLORS.)
            val colorFiles = colors.values.filter { it != "-" }
                .flatMapTo(LinkedHashSet()) { v -> v.split(':').filterIndexed { i, f -> i != 1 && f.isNotEmpty() } }
            val files = LinkedHashSet<String>()
            c.rules.values.forEach { if (it.kind == Rules.Kind.FILE) it.arg?.let(files::add) }
            files += library.values
            val live = liveIcons(c, installedNow)
            files += live.masks
            colorFiles += live.colors
            val rulesText = c.rulesText()
            val libraryText = library.entries.joinToString("\n") { "${it.key}=${it.value}" }
            val chain = c.chainText()
            val colorLook = ColorLook.text(c.colorLook())
            val digest = listOf(rulesText, libraryText, chain, c.scale, c.genMode.id, c.debug, c.scope.id, colorsText, files.sorted(), c.launcherPack,
                live.text, c.fillShape, colorLook, c.launcherMenu, c.monetPictures, ownIcons).toString()
            val prefs = s.getRemotePreferences(Keys.GROUP)
            val st = state()
            val stamp = System.currentTimeMillis()
            val values = mapOf<String, Any>(
                Keys.RULES to rulesText,
                Keys.LIBRARY to libraryText,
                Keys.CHAIN to chain,
                Keys.SCALE to c.scale,
                Keys.GEN_MODE to c.genMode.id,
                Keys.SCOPE to c.scope.id,
                Keys.COLORS to colorsText,
                Keys.ICON_PACK to c.launcherPack,
                Keys.LIVE to live.text,
                Keys.FILL_SHAPE to c.fillShape,
                Keys.COLOR_LOOK to colorLook,
                Keys.LAUNCHER_MENU to c.launcherMenu,
                Keys.MONET to c.monetPictures,
                Keys.OWN_ICONS to ownIcons,
                Keys.DEBUG to c.debug,
                // A forced republish draws every icon again (part of each app's icon-cache state); an edit keeps it.
                Keys.REBUILD to if (force) stamp else st.getLong("rebuild", 0),
            )
            // (Only what changed is sent: LSPosed passes a write on to the launcher in one message, which can't hold the whole
            // configuration of a phone with very many library icons, and after one that is too large it passes on no more.)
            val changed = if (resend) values else unsent(values, prefs.all)
            // (Files of a publish that was cut short.)
            val cut = st.getStringSet(SENDING, null).orEmpty()
            val published = st.getString("digest", null) == digest && prefs.getLong(Keys.STAMP, 0) == st.getLong("stamp", -1) &&
                changed.isEmpty() && cut.isEmpty()
            if (published && !force) {
                publishProblem = null
                return true
            }

            val remote = s.listRemoteFiles().toHashSet()
            // (A refresh looks at each file there, as a crash of the phone may have left one cut short.)
            fun missing(ids: Set<String>, dir: File) = toSend(ids, remote, cut) { id ->
                val size = if (force) runCatching { s.openRemoteFile(id).use { it.statSize } }.getOrDefault(-1L) else -1L
                size < 0 || size == File(dir, "$id.png").length()
            }
            val masks = missing(files, iconsDir)
            val pictures = missing(colorFiles, colorsDir)
            val sending = masks.isNotEmpty() || pictures.isNotEmpty() || cut.isNotEmpty()
            if (sending) st.edit(commit = true) { putStringSet(SENDING, cut + masks + pictures) }
            upload(s, masks, iconsDir)
            upload(s, pictures, colorsDir)
            // (Committed, not applied: LSPosed passes it on to the launcher when written.)
            resend = true
            val e = prefs.edit()
            changed.forEach { (key, value) -> e.put(key, value) }
            if (!e.putLong(Keys.STAMP, stamp).commit()) {
                Log.w(TAG, "publish failed: the framework didn't take the settings")
                publishProblem = "LSPosed didn't take the settings"
                return false
            }
            resend = false
            st.edit {
                putString("digest", digest)
                putLong("stamp", stamp)
                putLong("rebuild", values.getValue(Keys.REBUILD) as Long)
            }
            // Masks the launcher no longer needs (none while an applied library can't be read: its masks would look
            // unneeded; one cut short goes all the same, or it would pass for whole later).
            val known = c.libraries.none { it.enabled && (it.id in unreadable || it.id in unreadableExtras) }
            for (id in remote) {
                val unneeded = Keys.isFileId(id) && id !in files || Config.isColorId(id) && id !in colorFiles
                if (unneeded && (known || id in cut)) s.deleteRemoteFile(id)
            }
            if (sending) st.edit { remove(SENDING) }
            publishProblem = null
            true
        } catch (t: Throwable) {
            Log.w(TAG, "publish failed", t)
            publishProblem = t.said()
            false
        }
    }

    /** In [state]: the files a publish is sending, until it is through (it may be killed at any of them). */
    private const val SENDING = "sending"

    /** The archived apps the launcher named last ([publishedApps]). */
    private const val ARCHIVED = "archived"

    /** What of [values] isn't in [sent], the framework's preferences as they are. */
    internal fun unsent(values: Map<String, Any>, sent: Map<String, *>): Map<String, Any> = values.filter { (key, value) -> sent[key] != value }

    private fun SharedPreferences.Editor.put(key: String, value: Any) {
        when (value) {
            is String -> putString(key, value)
            is Boolean -> putBoolean(key, value)
            is Float -> putFloat(key, value)
            is Long -> putLong(key, value)
            else -> error("no preference: $key")
        }
    }

    /**
     * Which of the files [ids] the launcher still has to be given: those not among [remote], and those there but cut short:
     * a publish that didn't get to its end was sending them ([cut]), or they aren't [whole] (asked only of files there).
     */
    internal fun toSend(ids: Set<String>, remote: Set<String>, cut: Set<String>, whole: (String) -> Boolean): Set<String> =
        ids.filterTo(LinkedHashSet()) { it !in remote || it in cut || !whole(it) }

    /** Copies the files [ids] from [dir] ("<id>.png") to LSPosed's remote files, where the launcher reads them. */
    private fun upload(s: XposedService, ids: Set<String>, dir: File) {
        for (id in ids) {
            val f = File(dir, "$id.png")
            if (!f.isFile) continue
            try {
                s.openRemoteFile(id).use { pfd ->
                    FileOutputStream(pfd.fileDescriptor).use { out ->
                        out.channel.truncate(0)
                        out.write(f.readBytes())
                    }
                }
            } catch (t: Throwable) {
                // (Opening it made it: what is there of it would pass for the icon.)
                bestEffort { s.deleteRemoteFile(id) }
                throw t
            }
        }
    }

    /** Jobs running that save icons and refer to them only once done (see [holdingFiles]). */
    private val filesHeld = AtomicInteger()

    /** Runs [block] with clean-up held off: for jobs that save icons and refer to them only when done (library imports). */
    fun <T> holdingFiles(block: () -> T): T {
        filesHeld.incrementAndGet()
        try {
            return block()
        } finally {
            filesHeld.decrementAndGet()
        }
    }

    /**
     * Deletes local masks, sources and library files nothing refers to: only files older than a few minutes (in-flight
     * edits survive), and nothing while an Undo may still need them, while an import is saving icons, or while the
     * configuration or one of its libraries can't be read (what they refer to is unknown then). Files kept aside
     * because they couldn't be read stay.
     */
    @WorkerThread
    internal fun collectGarbage(c: Config) {
        if (SystemClock.elapsedRealtime() < gcHoldUntil) return
        if (configUnreadable || filesHeld.get() > 0) return
        val keepIcons = HashSet<String>()
        val keepSources = HashSet<String>()
        c.looks().flatMap { it.rules.values }.forEach { r ->
            if (r.kind == Rules.Kind.FILE) r.arg?.let(keepIcons::add)
            r.origin?.src?.let(keepSources::add)
        }
        val keepColors = HashSet<String>()
        c.libraries.forEach { lib ->
            libraryIcons(lib.id).forEach { if (it.color) keepColors += it.file else keepIcons += it.file }
            lib.cover?.let(keepColors::add)
            packExtras(lib.id)?.files?.forEach { if (Config.isColorId(it)) keepColors += it else keepIcons += it }
        }
        c.looks().flatMap { it.colorRules.values }.forEach { r -> r.file?.let(keepColors::add) }
        if (c.libraries.any { it.id in unreadable || it.id in unreadableExtras }) return
        // Versions before updates installed by themselves, while those can still be looked at and undone (when that
        // list can't be read, what it holds is unknown: nothing is deleted).
        val (heldMasks, heldColors) = runCatching { LibraryUpdates.heldFiles(app) }.getOrNull() ?: return
        keepIcons += heldMasks
        keepColors += heldColors
        val now = System.currentTimeMillis()
        val small = File(app.cacheDir, PNG_MIN)
        // (Once a start: there may be tens of thousands.)
        if (!pngMinSwept) {
            pngMinSwept = true
            small.listFiles()?.forEach { if (now - it.lastModified() > PNG_MIN_KEEP_MS) it.delete() }
        }
        fun sweep(dir: File, suffix: String, keep: Set<String>) = dir.listFiles()?.forEach { f ->
            if (!Durable.isSetAside(f.name) && f.name.removeSuffix(suffix) !in keep && now - f.lastModified() > GC_MIN_AGE_MS) {
                f.delete()
                // (With the smaller copy an export made of it.)
                if (suffix == ".png") File(small, f.name).delete()
            }
        }
        sweep(iconsDir, ".png", keepIcons)
        sweep(sourcesDir, ".png", keepSources)
        sweep(colorsDir, ".png", keepColors)
        // (A library's PackExtras file, "<id>.pack", stays with it.)
        sweep(librariesDir, ".json", c.libraries.flatMapTo(HashSet()) { listOf(it.id, it.id + EXTRAS) })
        // (Also a theme kept for an install that never finished: "<id>.pending".)
        sweep(themesDir, ".hwt", c.libraries.mapTo(HashSet()) { it.id })
    }
}
