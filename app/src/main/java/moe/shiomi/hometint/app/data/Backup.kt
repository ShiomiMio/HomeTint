// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import androidx.annotation.WorkerThread
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import moe.shiomi.hometint.app.UiPrefs
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Safe
import org.json.JSONObject

/**
 * Backup zip: config.json, libraries/<id>.json (and libraries/<id>.pack: what a library converted from an icon pack
 * keeps of it, PackExtras), icons/<id>.png, colors/<id>.png, sources/<id>.png, and ui.json (the settings app's own
 * choices: UiPrefs.toJson). File names are content hashes.
 *
 * A backup may come from anywhere, so a restore trusts none of it: the configuration goes through the same checks as
 * any loaded one (Config.fromJson: plain targets, cleaned text), every image is decoded within limits and drawn again
 * as a PNG of our own (Monet icons normalised as a library's are; the references follow the new ids), entries and
 * sizes are capped, and it never switches on what needs root (system icon files): that stays as it is here. A backup
 * past any limit is refused whole ([TooLargeException]) rather than restored in part. Old backups read the same way;
 * fields a newer HomeTint adds are ignored by an older one.
 */
object Backup {
    private const val CONFIG = "config.json"
    private const val UI = "ui.json"
    /** An image (HomeTint's own are at most 512 px colour icons and sources, 432 px masks: well below). */
    private const val MAX_ENTRY = 4 shl 20
    /** The configuration (rules, libraries with their texts in every language). */
    private const val CONFIG_MAX = 16 shl 20
    /** One icon in a library's list as HomeTint writes it: name, file, target, source and where it came from (~300 bytes). */
    private const val LIBRARY_ICON_BYTES = 1536
    /** A library's icon list: room for [Config.MAX_LIBRARY_ICONS] icons of [LIBRARY_ICON_BYTES] each. */
    private const val LIBRARY_MAX = Config.MAX_LIBRARY_ICONS * LIBRARY_ICON_BYTES
    private const val MAX_ENTRIES = 50_000
    private const val MAX_TOTAL = 512L shl 20
    /** Largest side of a restored source image (they are only re-read to make a mask again). */
    private const val SOURCE_MAX = 1024

    /** A library's PackExtras: room for [PackExtras.MAX_COMPONENTS] entry points (~100 bytes each) and its files' ids. */
    private const val EXTRAS_MAX = 8 shl 20

    /** ui.json holds four short values (a larger one is ignored: it is the settings app's look, not the configuration). */
    private const val UI_MAX = 4096
    private val SOURCE_ID = Regex("s[0-9a-f]{40}")

    @WorkerThread
    fun export(out: OutputStream) {
        val c = Store.config
        val icons = HashSet<String>()
        val sources = HashSet<String>()
        c.rules.values.forEach { r ->
            if (r.kind == Rules.Kind.FILE) r.arg?.let(icons::add)
            r.origin?.src?.let(sources::add)
        }
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            put(CONFIG, c.toJson().toString(1).toByteArray())
            put(UI, UiPrefs.toJson().toString(1).toByteArray())
            val colors = HashSet<String>()
            for (lib in c.libraries) {
                val list = Store.libraryIcons(lib.id)
                put("libraries/${lib.id}.json", Config.libIconsToJson(list).toString().toByteArray())
                list.forEach { if (it.color) colors += it.file else icons += it.file }
                lib.cover?.let(colors::add)
                Store.packExtras(lib.id)?.let { x ->
                    put("libraries/${lib.id}.pack", x.toJson().toString().toByteArray())
                    x.files.forEach { if (Config.isColorId(it)) colors += it else icons += it }
                }
            }
            c.colorRules.values.forEach { r -> r.file?.let(colors::add) }
            colors.forEach { id -> File(Store.colorsDir, "$id.png").takeIf { it.isFile }?.let { put("colors/$id.png", it.readBytes()) } }
            icons.forEach { id -> File(Store.iconsDir, "$id.png").takeIf { it.isFile }?.let { put("icons/$id.png", it.readBytes()) } }
            sources.forEach { id -> File(Store.sourcesDir, "$id.png").takeIf { it.isFile }?.let { put("sources/$id.png", it.readBytes()) } }
        }
    }

    /** Whether [input] is a HomeTint backup: its configuration among the first entries (export writes it first). */
    fun isBackup(input: InputStream): Boolean = runCatching {
        ZipInputStream(input).use { z -> generateSequence { z.nextEntry }.take(8).any { it.name == CONFIG } }
    }.getOrDefault(false)

    /** The file has no HomeTint configuration in it. */
    class NotABackupException : IOException("not a HomeTint backup")

    /** The backup is past one of the limits ([what]): nothing of it is restored. */
    class TooLargeException(val what: String) : IOException("backup too large: $what")

    /**
     * Restores a backup, replacing the whole configuration; returns how many custom apps and libraries it brought. The
     * settings app's own choices, when the backup has them, go to [ui] (UiPrefs.fromJson checks each). [progress] hears
     * how far the images are (0 to 1): decoding each again is what takes long.
     *
     * Images are decoded again on several threads. Two kinds need no decoding: a file already here under the id the
     * backup names (ids are content hashes of HomeTint's own files: it is the same picture), and, from a [trusted]
     * source, a PNG whose content hash is its id. Trusted is the other edition of HomeTint moving its settings over,
     * through the way in only apps signed with HomeTint's key may use: its files were made safe when they came into it,
     * and the hash shows the bytes are those files (decoding would give them back byte for byte). Twice as fast.
     */
    @WorkerThread
    fun import(input: InputStream, progress: (Float) -> Unit = {}, trusted: Boolean = false, ui: (JSONObject) -> Unit = {}): Int {
        var config: Config? = null
        var uiJson: JSONObject? = null
        val libraries = HashMap<String, List<LibIcon>>()
        val extras = HashMap<String, PackExtras>()
        val masks = HashMap<String, ByteArray>()
        val colors = HashMap<String, ByteArray>()
        val sources = HashMap<String, ByteArray>()
        var entries = 0
        var total = 0L
        ZipInputStream(input).use { z ->
            while (true) {
                val e = (try { z.nextEntry } catch (x: java.util.zip.ZipException) { throw Safe.zipError(x) }) ?: break
                if (Safe.escapes(e.name)) throw Safe.UnsafeZipException()
                if (e.isDirectory) continue
                if (++entries > MAX_ENTRIES) throw TooLargeException("more than $MAX_ENTRIES files")
                val name = e.name
                val kind = kindOf(name)
                if (kind == null) {
                    // (Something a later HomeTint adds, or not ours: skipped, its size counted all the same.)
                    total += skip(z, MAX_TOTAL - total)
                    if (total > MAX_TOTAL) throw TooLargeException("more than ${MAX_TOTAL shr 20} MB")
                    continue
                }
                val max = when (kind) {
                    CONFIG -> CONFIG_MAX
                    UI -> UI_MAX
                    "libraries" -> LIBRARY_MAX
                    "packs" -> EXTRAS_MAX
                    else -> MAX_ENTRY
                }
                val bytes = read(z, max) ?: if (kind == UI) {
                    total += UI_MAX
                    continue
                } else {
                    throw TooLargeException(name)
                }
                total += bytes.size
                if (total > MAX_TOTAL) throw TooLargeException("more than ${MAX_TOTAL shr 20} MB")
                when (kind) {
                    CONFIG -> config = Config.fromJson(JSONObject(String(bytes, Charsets.UTF_8)))
                    UI -> uiJson = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()
                    "libraries" -> {
                        val id = name.removePrefix("libraries/").removeSuffix(".json")
                        if (Config.isLibraryId(id)) {
                            val o = JSONObject(String(bytes, Charsets.UTF_8))
                            // (A longer list would be cut when it is read: refused rather than restored in part.)
                            if ((o.optJSONArray("icons")?.length() ?: 0) > Config.MAX_LIBRARY_ICONS) throw TooLargeException(name)
                            libraries[id] = Config.libIconsFromJson(o)
                        }
                    }
                    "packs" -> {
                        val id = name.removePrefix("libraries/").removeSuffix(".pack")
                        if (Config.isLibraryId(id)) runCatching { PackExtras.fromJson(JSONObject(String(bytes, Charsets.UTF_8))) }.getOrNull()?.let { extras[id] = it }
                    }
                    "icons" -> {
                        val id = name.removePrefix("icons/").removeSuffix(".png")
                        if (Keys.isFileId(id)) masks[id] = bytes
                    }
                    "colors" -> {
                        val id = name.removePrefix("colors/").removeSuffix(".png")
                        if (Config.isColorId(id)) colors[id] = bytes
                    }
                    "sources" -> {
                        val id = name.removePrefix("sources/").removeSuffix(".png")
                        if (SOURCE_ID.matches(id)) sources[id] = bytes
                    }
                }
            }
        }
        val c = config ?: throw NotABackupException()

        // Every image decoded within limits and stored as a PNG of our own: old id -> new id (the same for HomeTint's
        // own files, which come out byte for byte the same).
        val t0 = System.nanoTime()
        val ids = HashMap<String, String>()
        val images = masks.size + colors.size + sources.size
        var decoded = 0
        var here = 0
        val copied = java.util.concurrent.atomic.AtomicInteger()
        fun step() {
            decoded++
            progress(decoded.toFloat() / images)
        }
        /** From a trusted source, HomeTint's own file stored as it is (see above), or null: 'i' mask, 'c' colour, 's' source. */
        fun direct(kind: Char, id: String, b: ByteArray): String? {
            if (!trusted || !isPng(b) || Store.idOf(kind, b) != id) return null
            copied.incrementAndGet()
            return when (kind) {
                'i' -> Store.saveMask(b)
                'c' -> Store.saveColor(b)
                else -> Store.saveSource(b)
            }
        }
        val work = ArrayList<Pair<String, () -> String?>>(images)
        // (A picture that isn't one decodes to null and is left out; any other failure, such as a full disk or no memory,
        // stops the restore before anything is replaced, as before.)
        // (Masks made safe as a library's are: square, at most MASK_MAX, with transparency, else a mask generated from
        // the picture. HomeTint's own come out byte for byte the same.)
        masks.forEach { (id, b) -> work += id to { direct('i', id, b) ?: Libraries.normalize(b)?.let(Store::saveMask) } }
        colors.forEach { (id, b) -> work += id to { direct('c', id, b) ?: Libraries.normalizeColor(b)?.let(Store::saveColor) } }
        sources.forEach { (id, b) ->
            work += id to { direct('s', id, b) ?: Libraries.decodeSampled(b, SOURCE_MAX)?.let { bm -> Store.saveSource(bm).also { bm.recycle() } } }
        }
        // (Results and progress are taken on this thread, in order.)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
        try {
            val futures = work.map { (id, job) ->
                id to if (isHere(id)) null else pool.submit(java.util.concurrent.Callable { job() })
            }
            for ((id, f) in futures) {
                if (f == null) {
                    ids[id] = id
                    here++
                } else {
                    val new = try {
                        f.get()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        throw e.cause ?: e
                    }
                    new?.let { ids[id] = it }
                }
                step()
            }
        } finally {
            pool.shutdownNow()
        }
        // (Timing for the log export, which carries the app's logcat on purpose.)
        @Suppress("LogConditional")
        android.util.Log.i("HomeTint", "restore: $images images ($here already here, ${copied.get()} kept as they are) in ${(System.nanoTime() - t0) / 1_000_000} ms")
        // A file the backup doesn't carry may already be here (the backup was made on this phone).
        fun id(old: String?): String? = old?.let { ids[it] ?: it.takeIf(::isHere) }

        val rules = LinkedHashMap<String, AppRule>()
        c.rules.forEach { (target, r) ->
            val arg = if (r.kind == Rules.Kind.FILE) id(r.arg) ?: return@forEach else r.arg
            rules[target] = r.copy(arg = arg, origin = r.origin?.let { o -> o.copy(src = id(o.src)) })
        }
        libraries.forEach { (lib, icons) -> Store.writeLibrary(lib, icons.mapNotNull { i -> id(i.file)?.let { i.copy(file = it) } }) }
        libraries.keys.forEach { lib -> Store.writePackExtras(lib, extras[lib]?.mapFiles(::id)) }
        val kept = c.libraries.filter { it.id in libraries }.map { it.copy(cover = id(it.cover)) }
        val colorRules = LinkedHashMap<String, ColorRule>()
        c.colorRules.forEach { (target, r) ->
            if (r.file == null) colorRules[target] = r else id(r.file)?.let { colorRules[target] = r.copy(file = it) }
        }
        // (System icon files need root and write outside the app: only the user turns them on, never a restore.)
        Store.replaceAll(c.copy(rules = rules, libraries = kept, colorRules = colorRules, systemIcons = Store.config.systemIcons))
        uiJson?.let(ui)
        return rules.size + kept.size
    }

    private fun isPng(b: ByteArray): Boolean =
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    private fun isHere(id: String): Boolean = when {
        Keys.isFileId(id) -> File(Store.iconsDir, "$id.png").isFile
        Config.isColorId(id) -> File(Store.colorsDir, "$id.png").isFile
        SOURCE_ID.matches(id) -> File(Store.sourcesDir, "$id.png").isFile
        else -> false
    }

    /** Which of the backup's parts [name] is (CONFIG, UI, or the folder: libraries, icons, colors, sources); null: none. */
    private fun kindOf(name: String): String? = when {
        name == CONFIG -> CONFIG
        name == UI -> UI
        name.startsWith("libraries/") && name.endsWith(".json") -> "libraries"
        name.startsWith("libraries/") && name.endsWith(".pack") -> "packs"
        name.startsWith("icons/") && name.endsWith(".png") -> "icons"
        name.startsWith("colors/") && name.endsWith(".png") -> "colors"
        name.startsWith("sources/") && name.endsWith(".png") -> "sources"
        else -> null
    }

    /** The entry's bytes, or null when there are more than [max]. */
    private fun read(input: InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Reads past the entry, at most [max] + 1 bytes (enough to say it is too much); returns how many it read. */
    private fun skip(input: InputStream, max: Long): Long {
        val buf = ByteArray(16 * 1024)
        var n = 0L
        while (n <= max) {
            val r = input.read(buf)
            if (r < 0) break
            n += r
        }
        return n
    }
}
