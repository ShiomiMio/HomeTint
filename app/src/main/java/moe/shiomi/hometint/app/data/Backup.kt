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
 *
 * Neither way holds more than a few pictures in memory (InOrder): a backup with several large libraries is a gigabyte
 * and more. The pictures of a restore that fails half way are files nothing refers to, which the clean-up takes.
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
    /** Files in a backup: a library with an icon for every app has up to 20,000, and someone may have a dozen of them. */
    private const val MAX_ENTRIES = 500_000
    private const val MAX_TOTAL = 8L shl 30
    /** Room left on the phone by a restore; checked once every [ROOM_EVERY] pictures. */
    private const val MIN_ROOM = 200L shl 20
    private const val ROOM_EVERY = 256
    /** Largest side of a restored source image (they are only re-read to make a mask again). */
    private const val SOURCE_MAX = 1024

    /** A library's PackExtras: room for [PackExtras.MAX_COMPONENTS] entry points (~100 bytes each) and its files' ids. */
    private const val EXTRAS_MAX = 8 shl 20

    /** ui.json holds a few short values (a larger one is ignored: it is the settings app's look, not the configuration). */
    private const val UI_MAX = 4096
    private val SOURCE_ID = Regex("s[0-9a-f]{40}")

    /** Every file a backup made now holds besides its lists: the colour icons, masks and source images in use. */
    private class Pictures(val colors: Set<String>, val icons: Set<String>, val sources: Set<String>) {
        fun files(): Sequence<Pair<String, File>> =
            colors.asSequence().map { "colors/$it.png" to File(Store.colorsDir, "$it.png") } +
                icons.asSequence().map { "icons/$it.png" to File(Store.iconsDir, "$it.png") } +
                sources.asSequence().map { "sources/$it.png" to File(Store.sourcesDir, "$it.png") }
        val size get() = colors.size + icons.size + sources.size
    }

    private fun pictures(c: Config): Pictures {
        val icons = HashSet<String>()
        val sources = HashSet<String>()
        val colors = HashSet<String>()
        c.looks().flatMap { it.rules.values }.forEach { r ->
            if (r.kind == Rules.Kind.FILE) r.arg?.let(icons::add)
            r.origin?.src?.let(sources::add)
        }
        for (lib in c.libraries) {
            Store.libraryIcons(lib.id).forEach { if (it.color) colors += it.file else icons += it.file }
            lib.cover?.let(colors::add)
            Store.packExtras(lib.id)?.files?.forEach { if (Config.isColorId(it)) colors += it else icons += it }
        }
        c.looks().flatMap { it.colorRules.values }.forEach { r -> r.file?.let(colors::add) }
        return Pictures(colors, icons, sources)
    }

    /** About how large a backup made now is (its pictures: the rest is small). */
    @WorkerThread
    fun size(): Long = pictures(Store.config).files().sumOf { (_, f) -> f.length() }

    /** Writes a backup to [out]; [progress] hears how far it is (0 to 1). */
    @WorkerThread
    fun export(out: OutputStream, progress: (Float) -> Unit = {}) {
        val c = Store.config
        val pictures = pictures(c)
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            put(CONFIG, c.toJson().toString(1).toByteArray())
            put(UI, UiPrefs.toJson().toString(1).toByteArray())
            for (lib in c.libraries) {
                put("libraries/${lib.id}.json", Config.libIconsToJson(Store.libraryIcons(lib.id)).toString().toByteArray())
                Store.packExtras(lib.id)?.let { x -> put("libraries/${lib.id}.pack", x.toJson().toString().toByteArray()) }
            }
            var done = 0
            for ((name, f) in pictures.files()) {
                progress(done++.toFloat() / pictures.size)
                if (!f.isFile) continue
                // (As it is: deflating a PNG again gains nothing and takes most of the time.)
                val bytes = f.readBytes()
                z.putNextEntry(ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = bytes.size.toLong()
                    crc = java.util.zip.CRC32().apply { update(bytes) }.value
                })
                z.write(bytes)
                z.closeEntry()
            }
        }
        progress(1f)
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
     * how far the images are (0 to 1, of those its lists name): decoding each again is what takes long.
     *
     * Images are decoded again on several threads while the backup is read. Two kinds need no decoding: a file already here under the id the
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
        var entries = 0
        var total = 0L

        // Every image decoded within limits and stored as a PNG of our own: old id -> new id, where it isn't the same (as
        // it is for HomeTint's own files, which come out byte for byte the same).
        val t0 = System.nanoTime()
        val ids = HashMap<String, String>()
        var images = 0
        var here = 0
        var expected = 0
        val copied = java.util.concurrent.atomic.AtomicInteger()

        /** The images the lists read so far name (they come before the images). */
        fun named(): Int {
            val all = HashSet<String>()
            config?.let { c ->
                c.rules.values.forEach { r ->
                    if (r.kind == Rules.Kind.FILE) r.arg?.let(all::add)
                    r.origin?.src?.let(all::add)
                }
                c.colorRules.values.forEach { r -> r.file?.let(all::add) }
                c.libraries.forEach { it.cover?.let(all::add) }
            }
            libraries.values.forEach { l -> l.forEach { all += it.file } }
            extras.values.forEach { all += it.files }
            return all.size
        }

        /** From a trusted source, HomeTint's own file stored as it is (see above), or null. */
        fun direct(i: Image): String? {
            if (!trusted || !isPng(i.bytes) || Store.idOf(i.kind, i.bytes) != i.id) return null
            copied.incrementAndGet()
            return when (i.kind) {
                'i' -> Store.saveMask(i.bytes)
                'c' -> Store.saveColor(i.bytes)
                else -> Store.saveSource(i.bytes)
            }
        }

        // (A picture that isn't one decodes to null and is left out; any other failure, such as a full disk or no memory,
        // stops the restore before anything is replaced. Masks are made safe as a library's are: square, at most MASK_MAX,
        // with transparency, else a mask generated from the picture. HomeTint's own come out byte for byte the same.)
        fun store(i: Image): String? = if (i.here) i.id else direct(i) ?: when (i.kind) {
            'i' -> Libraries.normalize(i.bytes)?.let(Store::saveMask)
            'c' -> Libraries.normalizeColor(i.bytes)?.let(Store::saveColor)
            else -> Libraries.decodeSampled(i.bytes, SOURCE_MAX)?.let { bm -> Store.saveSource(bm).also { bm.recycle() } }
        }

        /** The backup read on: its lists as they come, its images handed out one by one. */
        fun images(z: ZipInputStream): Sequence<Image> = sequence {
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
                fun id(folder: String) = name.removePrefix("$folder/").removeSuffix(".png")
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
                    "icons" -> id(kind).let { if (Keys.isFileId(it)) yield(Image('i', it, bytes, isHere(it))) }
                    "colors" -> id(kind).let { if (Config.isColorId(it)) yield(Image('c', it, bytes, isHere(it))) }
                    "sources" -> id(kind).let { if (SOURCE_ID.matches(it)) yield(Image('s', it, bytes, isHere(it))) }
                }
            }
        }
        ZipInputStream(input).use { z ->
            InOrder.run(images(z), { it.bytes.size }, ::store) { i, id ->
                if (images++ == 0) expected = named()
                if (i.here) here++
                if (id != null && id != i.id) ids[i.id] = id
                if (images % ROOM_EVERY == 0 && Exports.freeSpace(Store.colorsDir) < MIN_ROOM) throw IOException("no space left")
                progress(images.toFloat() / maxOf(images, expected))
            }
        }
        val c = config ?: throw NotABackupException()
        // (Timing for the log export, which carries the app's logcat on purpose.)
        @Suppress("LogConditional")
        android.util.Log.i("HomeTint", "restore: $images images ($here already here, ${copied.get()} kept as they are) in ${(System.nanoTime() - t0) / 1_000_000} ms")
        // A file the backup doesn't carry may already be here (the backup was made on this phone).
        fun id(old: String?): String? = old?.let { ids[it] ?: it.takeIf(::isHere) }

        fun rules(from: Config) = LinkedHashMap<String, AppRule>().apply {
            from.rules.forEach { (target, r) ->
                val arg = if (r.kind == Rules.Kind.FILE) id(r.arg) ?: return@forEach else r.arg
                put(target, r.copy(arg = arg, origin = r.origin?.let { o -> o.copy(src = id(o.src)) }))
            }
        }
        fun colorRules(from: Config) = LinkedHashMap<String, ColorRule>().apply {
            from.colorRules.forEach { (target, r) ->
                if (r.file == null) put(target, r) else id(r.file)?.let { put(target, r.copy(file = it)) }
            }
        }
        val rules = rules(c)
        val kept = c.libraries.filter { it.id in libraries }.map { it.copy(cover = id(it.cover)) }
        val schemes = c.schemes.map { s -> s.copy(look = s.look.copy(rules = rules(s.look), colorRules = colorRules(s.look))) }
        // (System icon files need root and write outside the app: only the user turns them on, never a restore.)
        val restored = c.copy(rules = rules, libraries = kept, colorRules = colorRules(c), schemes = schemes, systemIcons = Store.systemIconsOn)
        val before = Store.snapshot(libraries.keys)
        try {
            libraries.forEach { (lib, icons) -> Store.writeLibrary(lib, icons.mapNotNull { i -> id(i.file)?.let { i.copy(file = it) } }) }
            libraries.keys.forEach { lib -> Store.writePackExtras(lib, extras[lib]?.mapFiles(::id)) }
            Store.replaceAll(restored)
        } catch (t: Throwable) {
            // (Storage full, say: the settings stay as they are, so the libraries written so far go back to theirs.)
            Store.putBack(before)
            throw t
        }
        // (An Undo is offered from now on, however long the pictures took.)
        Store.keepFilesForUndo()
        uiJson?.let(ui)
        return rules.size + kept.size
    }

    /** An image of a backup: 'i' a mask, 'c' a colour icon, 's' a source image; [here]: this phone has the file. */
    private class Image(val kind: Char, val id: String, val bytes: ByteArray, val here: Boolean)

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
