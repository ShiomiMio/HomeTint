// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.WorkerThread
import java.io.File
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * The last check before a pack leaves HomeTint (installed, updated or shared). Whatever went into it (an author's text
 * and pictures, libraries from anywhere, a crafted records file), the APK must be HomeTint's template as built into
 * HomeTint, byte for byte, plus HomeTint's own data, and its manifest what HomeTint writes: no permission, no component
 * besides the template's pages, nothing debuggable or backed up. Anything else is refused and nothing is installed.
 *
 * The rules are written down rather than derived from the builder, so a mistake in the builder (or anything that
 * reaches into it) can't widen them: entries the template has must be the template's (same size, same CRC-32, so its
 * code is ours), the rest may only be generated pictures and binary XML under fixed names.
 */
object PackGuard {
    /** [template]: only the template's files differ (another HomeTint version, or changed); otherwise what no pack has. */
    class Refused(val why: String, val template: Boolean = false) : SecurityException("icon pack refused: $why")

    private fun refuse(why: String): Nothing = throw Refused(why)

    private fun templateDiffers(why: String): Nothing = throw Refused(why, template = true)

    /** The result of checking an installed pack for the user. */
    sealed interface Verdict {
        data object Clean : Verdict
        data object OtherTemplate : Verdict
        class Bad(val why: String) : Verdict
    }

    /**
     * Checks installed app [pkg] as a HomeTint pack: a copy of its APK as installed, and the package as the system has
     * it installed. A pack is one APK: split APKs (code and resources nobody checked) refuse it.
     */
    @WorkerThread
    fun verifyInstalled(ctx: Context, pkg: String): Verdict {
        @Suppress("DEPRECATION")
        val installed = ctx.packageManager.getPackageInfo(pkg, COMPONENTS)
        val dir = File(ctx.cacheDir, "verify").apply { deleteRecursively(); mkdirs() }
        val copy = File(dir, "pack.apk")
        return try {
            val app = installed.applicationInfo ?: refuse("no application")
            checkSplits(installed)
            File(app.sourceDir).copyTo(copy, overwrite = true)
            check(ctx, copy, pkg)
            checkInfo(installed, pkg, installed = true)
            Verdict.Clean
        } catch (e: Refused) {
            if (e.template) Verdict.OtherTemplate else Verdict.Bad(e.why)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** What [checkInfo] looks at: every kind of component, permissions and instrumentation. */
    private const val COMPONENTS = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or
        PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS or PackageManager.GET_INSTRUMENTATION

    /** An installed pack has its one APK only (HomeTint installs base.apk alone). */
    internal fun checkSplits(info: PackageInfo) {
        val app = info.applicationInfo
        if (!info.splitNames.isNullOrEmpty() || !app?.splitSourceDirs.isNullOrEmpty() || !app?.splitNames.isNullOrEmpty()) {
            refuse("it has split APKs")
        }
    }

    /**
     * Generated entries: HomeTint's own names ("ht_" + letters, digits and underscores) in these folders only (the
     * "-night" ones hold colour icons' dark mode pictures, IconPackBuild.colorIcon).
     */
    private val GENERATED = Regex("^res/(drawable|drawable-nodpi|drawable-night|drawable-night-nodpi|xml)/ht_[a-z0-9_]{1,160}\\.(png|xml)$")
    private const val MAX_ENTRIES = 100_000
    private const val MAX_ENTRY = 16L shl 20
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Each entry's uncompressed size and CRC-32, read from [zip] (the template as HomeTint carries it). */
    internal fun entries(zip: InputStream): Map<String, Pair<Long, Long>> {
        val out = HashMap<String, Pair<Long, Long>>()
        ZipInputStream(zip).use { z ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val crc = CRC32()
                var size = 0L
                while (true) {
                    val n = z.read(buf)
                    if (n < 0) break
                    crc.update(buf, 0, n)
                    size += n
                }
                out[e.name] = size to crc.value
            }
        }
        return out
    }

    /** The template's entries, from the copy inside HomeTint's own APK (not the cache copy the builder reads). */
    @Volatile
    private var template: Map<String, Pair<Long, Long>>? = null

    private fun template(ctx: Context): Map<String, Pair<Long, Long>> =
        template ?: ctx.assets.open(IconPackExport.TEMPLATE).use(::entries).also { template = it }

    /** Checks pack [apk], made for package [pkg]; throws [Refused] when it is anything but a HomeTint pack. */
    @WorkerThread
    fun check(ctx: Context, apk: File, pkg: String) {
        checkZip(apk, template(ctx))
        // (Read by the system's own parser, as the installer will read it.)
        val info = if (Build.VERSION.SDK_INT >= 33) {
            ctx.packageManager.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(COMPONENTS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageArchiveInfo(apk.path, COMPONENTS)
        } ?: refuse("the system can't read its manifest")
        checkInfo(info, pkg)
    }

    /** The APK's files against the template's ([template]: name -> size and CRC-32). */
    internal fun checkZip(apk: File, template: Map<String, Pair<Long, Long>>) {
        if (template.keys.none { it.startsWith("classes") && it.endsWith(".dex") }) refuse("template without code")
        val seen = HashSet<String>()
        ZipFile(apk).use { zip ->
            val all = zip.entries().toList()
            if (all.size > MAX_ENTRIES) refuse("too many files")
            for (e in all) {
                val name = e.name
                if (!seen.add(name)) refuse("$name twice")
                if (name.isEmpty() || name.startsWith("/") || "\\" in name || "\u0000" in name || name.split('/').any { it == ".." || it == "." }) {
                    refuse("file name $name")
                }
                if (e.isDirectory) refuse("folder $name")
                val known = template[name]
                when {
                    // Written by HomeTint (checked as the system reads them: manifest below, resources by their header).
                    name == "AndroidManifest.xml" -> expect(zip, e, name, xml = true)
                    name == "resources.arsc" -> expectTable(zip, e)
                    // The icon map as text, for launchers that read it from assets or res/raw: line by line as HomeTint writes it.
                    name == "assets/appfilter.xml" || name == RAW_APPFILTER ->
                        checkAppfilter(zip.getInputStream(e).use { upTo(it, MAX_ENTRY.toInt() + 1) }, name)
                    // The library a pack of one library is made of (PackAsset): data, a JSON object only HomeTint reads.
                    name == ASSET -> checkAsset(zip.getInputStream(e).use { upTo(it, MAX_ENTRY.toInt() + 1) })
                    // The template's own files, unchanged: its code among them.
                    known != null -> {
                        val (size, crc) = read(zip, e)
                        if (size != known.first || crc != known.second) templateDiffers("$name differs from the template")
                    }
                    GENERATED.matches(name) -> expect(zip, e, name, xml = name.endsWith(".xml"))
                    else -> refuse("unexpected file $name")
                }
            }
        }
        // Every file of the template's code is there (a pack never leaves any out).
        for (name in template.keys) if (name.startsWith("classes") && name.endsWith(".dex") && name !in seen) templateDiffers("$name missing")
    }

    /** At most [max] bytes from the start of [input] (InputStream.readNBytes is API 33). */
    private fun upTo(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(minOf(max, 64 * 1024))
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun read(zip: ZipFile, e: java.util.zip.ZipEntry): Pair<Long, Long> {
        val crc = CRC32()
        var size = 0L
        zip.getInputStream(e).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                size += n
                if (size > MAX_ENTRY) refuse("${e.name} too large")
                crc.update(buf, 0, n)
            }
        }
        return size to crc.value
    }

    /** A generated file: a PNG, or binary XML (as aapt2 writes it: RES_XML_TYPE, 8-byte header), within the size limit. */
    private fun expect(zip: ZipFile, e: java.util.zip.ZipEntry, name: String, xml: Boolean) {
        val head = zip.getInputStream(e).use { upTo(it, 8) }
        if (head.size < 8) refuse("$name is empty")
        val ok = if (xml) head[0].toInt() == 0x03 && head[1].toInt() == 0x00 && head[2].toInt() == 0x08 && head[3].toInt() == 0x00
        else head.contentEquals(PNG)
        if (!ok) refuse("$name is not ${if (xml) "binary XML" else "a PNG"}")
        read(zip, e)
    }

    /** An attribute value as HomeTint escapes it: no quote, angle bracket or bare ampersand. */
    private const val VALUE = "(?:[^\"<>&\\p{Cntrl}]|&(?:amp|lt|gt|quot|apos);)*"
    private val ITEM = Regex("^    <item component=\"ComponentInfo\\{$VALUE\\}\" drawable=\"[A-Za-z0-9_]{1,200}\" name=\"$VALUE\" />$")
    private val CALENDAR = Regex("^    <calendar component=\"ComponentInfo\\{$VALUE\\}\" prefix=\"[A-Za-z0-9_]{1,200}\" />$")
    /** A launcher keyword's icon (":BROWSER") and a clock (IconPackBuild.clockText): the pack's own drawables and small numbers. */
    private val SPECIAL = Regex("^    <item component=\":[A-Z][A-Z0-9_]{0,63}\" drawable=\"ht_[a-z0-9_]{1,160}\" />$")
    private val CLOCK = Regex(
        "^    <dynamic-clock drawable=\"ht_[a-z0-9_]{1,160}\" hourLayerIndex=\"(-1|[0-9]{1,2})\" minuteLayerIndex=\"(-1|[0-9]{1,2})\" " +
            "secondLayerIndex=\"(-1|[0-9]{1,2})\" defaultHour=\"[0-9]{1,2}\" defaultMinute=\"[0-9]{1,2}\" defaultSecond=\"[0-9]{1,2}\" />$",
    )
    /** What a colour pack draws for apps it has no icon for (IconPackBuild.fallbackText): its own drawables and a scale. */
    private val FALLBACK = listOf(
        Regex("^    <iconback( img([1-9]|[12][0-9]|3[0-2])=\"ht_[a-z0-9_]{1,160}\"){1,32} />$"),
        // (A mask's second picture: the pack's own after the one for vivo, see IconPackBuild.PackFallback.)
        Regex("^    <iconmask img1=\"ht_[a-z0-9_]{1,160}\"( img2=\"ht_[a-z0-9_]{1,160}\")? />$"),
        Regex("^    <iconupon img1=\"ht_[a-z0-9_]{1,160}\" />$"),
        Regex("^    <scale factor=\"[0-9](\\.[0-9]{1,8})?\" />$"),
    )

    /** The text icon map: its header, then item, calendar, keyword, clock and fallback lines only, then its end; nothing else in between. */
    internal fun checkAppfilter(bytes: ByteArray, name: String = "assets/appfilter.xml") {
        if (bytes.size > MAX_ENTRY) refuse("$name too large")
        val text = String(bytes, Charsets.UTF_8)
        if (!text.toByteArray(Charsets.UTF_8).contentEquals(bytes)) refuse("$name is not UTF-8")
        val lines = text.split('\n')
        if (lines.size < 4 || lines[0] != "<?xml version=\"1.0\" encoding=\"utf-8\"?>" || lines[1] != "<resources>" ||
            lines[lines.size - 2] != "</resources>" || lines.last().isNotEmpty()
        ) refuse("$name is not HomeTint's")
        for (line in lines.subList(2, lines.size - 2)) {
            if (!ITEM.matches(line) && !CALENDAR.matches(line) && !SPECIAL.matches(line) && !CLOCK.matches(line) && FALLBACK.none { it.matches(line) }) {
                refuse("$name has a line HomeTint doesn't write")
            }
        }
    }

    /** The text icon map's copy in res/raw (IconPackBuild). */
    private const val RAW_APPFILTER = "res/raw/ht_appfilter.xml"

    /** The library of a pack of one library (IconPacks.HOMETINT_ASSET). */
    private const val ASSET = "assets/" + IconPacks.HOMETINT_ASSET

    /** [ASSET]: UTF-8 text of one JSON object of PackAsset's format, within the size limit (HomeTint reads it as data). */
    private fun checkAsset(bytes: ByteArray) {
        if (bytes.size > MAX_ENTRY) refuse("$ASSET too large")
        val text = String(bytes, Charsets.UTF_8)
        if (!text.toByteArray(Charsets.UTF_8).contentEquals(bytes)) refuse("$ASSET is not UTF-8")
        val ok = runCatching { org.json.JSONObject(text).optInt("format", 0) == PackAsset.FORMAT }.getOrDefault(false)
        if (!ok) refuse("$ASSET is not HomeTint's")
    }

    /** The resource table: RES_TABLE_TYPE with its 12-byte header. */
    private fun expectTable(zip: ZipFile, e: java.util.zip.ZipEntry) {
        val head = zip.getInputStream(e).use { upTo(it, 4) }
        if (head.size < 4 || head[0].toInt() != 0x02 || head[1].toInt() != 0x00 || head[2].toInt() != 0x0C || head[3].toInt() != 0x00) {
            refuse("resources.arsc is not a resource table")
        }
        read(zip, e)
    }

    /**
     * Permissions a system adds to every app, whatever its manifest says: Samsung's app-list permission (One UI with
     * PMRune.PM_NAL_GET_APP_LIST, where an app must hold it to list the installed apps; seen on a user's phone). A pack
     * carries only the template's code, which never lists apps.
     */
    private val SYSTEM_ADDED = setOf("com.samsung.android.permission.GET_APP_LIST")

    /**
     * The manifest as the system parsed it: the package it was made for, the template's pages only, nothing more.
     * [installed]: the package as installed (it may sit on adopted storage, which its flags say).
     */
    internal fun checkInfo(info: PackageInfo, pkg: String, installed: Boolean = false) {
        if (info.packageName != pkg) refuse("package ${info.packageName}")
        val requested = info.requestedPermissions.orEmpty().filterNot { it in SYSTEM_ADDED }
        if (requested.isNotEmpty()) refuse("it asks for permissions: ${requested.joinToString()}")
        if (!info.permissions.isNullOrEmpty()) refuse("it declares permissions")
        if (!info.services.isNullOrEmpty()) refuse("it has services")
        if (!info.providers.isNullOrEmpty()) refuse("it has content providers")
        if (!info.receivers.isNullOrEmpty()) refuse("it has receivers")
        if (!info.instrumentation.isNullOrEmpty()) refuse("it has instrumentation")
        @Suppress("DEPRECATION")
        if (info.sharedUserId != null) refuse("it shares a user id")
        val pages = setOf(IconPackExport.ACTIVITY, IconPackExport.DIALOG_ACTIVITY, "$pkg.Launcher")
        info.activities?.forEach { if (it.name !in pages) refuse("activity ${it.name}") }
        val app = info.applicationInfo ?: refuse("no application")
        val flags = ApplicationInfo.FLAG_DEBUGGABLE or ApplicationInfo.FLAG_ALLOW_BACKUP or ApplicationInfo.FLAG_TEST_ONLY or
            ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC or ApplicationInfo.FLAG_LARGE_HEAP or
            (if (installed) 0 else ApplicationInfo.FLAG_EXTERNAL_STORAGE)
        if (app.flags and flags != 0) refuse("application flags ${Integer.toHexString(app.flags and flags)}")
        if (app.className != null) refuse("an application class")
        if (app.backupAgentName != null) refuse("a backup agent")
        if (app.manageSpaceActivityName != null) refuse("a manage-space activity")
        if (app.permission != null) refuse("an application permission")
    }
}
