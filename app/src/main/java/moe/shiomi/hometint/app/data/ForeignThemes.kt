// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Canvas
import androidx.annotation.WorkerThread
import androidx.core.graphics.createBitmap
import java.io.File
import java.util.zip.ZipFile
import moe.shiomi.hometint.core.AdaptiveDraw
import moe.shiomi.hometint.core.WholeIcon
import moe.shiomi.hometint.format.ForeignTheme
import moe.shiomi.hometint.format.HwtTheme
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Safe

/**
 * Other systems' themes (HyperOS, OriginOS, ColorOS / OxygenOS: [ForeignTheme]; One UI's theme and icon packages and
 * Theme Park's icons, here) rewritten as Huawei themes, which everything that reads a theme then takes: importing as a
 * library, converting into an icon pack or into a Huawei / Honor theme. Nothing in them runs: an APK's resources are
 * only read through the system, as an icon pack's are.
 */
object ForeignThemes {
    /** One UI's packages: the permission a theme or icon package asks for (ThemeCenter tells them apart by it). */
    private const val SAMSUNG_OVERLAY = "com.samsung.android.permission.SAMSUNG_OVERLAY_"

    /** Side of the pictures drawn of a One UI package's resources. */
    private const val SIDE = HwtTheme.ICON_SIDE

    /**
     * [file] rewritten as a Huawei theme into [out] when it is another system's theme: its description then (the
     * title and what else it says); null when it is none (a Huawei theme, a library, an icon pack…).
     * [ForeignTheme.EmptyException] when it is one with no icons that can be read (a paid ColorOS theme).
     */
    @WorkerThread
    fun normalise(ctx: Context, file: File, out: File): HwtTheme.Description? {
        if (isSamsung(ctx, file)) return samsung(ctx, file, out)
        return runCatching { LibraryZip.open(file) }.getOrNull()?.use { z ->
            val kind = ForeignTheme.kindOf(z) ?: return null
            val temp = File(ctx.cacheDir, "foreign-" + System.nanoTime())
            try {
                out.outputStream().use { ForeignTheme.toHwt(z, kind, it, Libraries.MAX_TOTAL_BYTES, temp, HwtPictures) }
            } catch (_: HwtTheme.TooLargeException) {
                throw Libraries.TooLargeException("theme")
            } finally {
                temp.deleteRecursively()
            }
            LibraryZip.open(out).use { h -> h.getEntry(HwtTheme.DESCRIPTION)?.let { e -> h.getInputStream(e).use { LibraryZip.readLimited(it, 64 shl 10) } } }
                ?.let(HwtTheme::description) ?: HwtTheme.Description()
        }
    }

    /** What [file] says about itself when it is another system's theme (read without its icons); null otherwise. */
    @WorkerThread
    fun peek(ctx: Context, file: File): HwtTheme.Description? {
        if (isSamsung(ctx, file)) {
            val title = runCatching {
                ZipFile(file).use { z ->
                    z.getEntry("assets/themes.json")?.let { e -> z.getInputStream(e).use { LibraryZip.readLimited(it, 256 shl 10) } }
                        ?.let { org.json.JSONObject(String(it, Charsets.UTF_8)).optJSONObject("header")?.optString("title") }
                }
            }.getOrNull().orEmpty().ifEmpty { label(ctx, file) }
            return HwtTheme.Description(title = Safe.text(title, moe.shiomi.hometint.format.Limits.NAME_MAX))
        }
        return runCatching { LibraryZip.open(file) }.getOrNull()?.use { z ->
            val kind = ForeignTheme.kindOf(z) ?: return null
            ForeignTheme.describe(z, kind)
        }
    }

    /** Whether [file] is a ColorOS theme that is locked (paid, encrypted): see [ForeignTheme.locked]. */
    fun locked(file: File): Boolean = runCatching {
        LibraryZip.open(file).use { z -> ForeignTheme.kindOf(z) == ForeignTheme.Kind.COLOROS && ForeignTheme.locked(z) }
    }.getOrDefault(false)

    private fun label(ctx: Context, apk: File): String = runCatching {
        ctx.packageManager.getPackageArchiveInfo(apk.path, 0)?.applicationInfo?.let { ai ->
            ai.sourceDir = apk.path
            ai.publicSourceDir = apk.path
            ctx.packageManager.getApplicationLabel(ai).toString()
        }
    }.getOrNull().orEmpty()

    /** The name [d] gives for this phone's language ("" when none). */
    fun title(ctx: Context, d: HwtTheme.Description): String {
        val chinese = ctx.resources.configuration.locales[0].language == "zh"
        return if (chinese) d.titleCn.ifEmpty { d.title } else d.title.ifEmpty { d.titleCn }
    }

    // ---- One UI ----------------------------------------------------------------------------------------------------

    /** Whether APK [file] is a One UI theme or icon package (asks for one of ThemeCenter's overlay permissions). */
    internal fun isSamsung(ctx: Context, file: File): Boolean = runCatching {
        // (Only an APK is asked of the system: other files would only fill its log with parse failures.)
        if (ZipFile(file).use { it.getEntry("AndroidManifest.xml") == null }) return false
        val pi = ctx.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_PERMISSIONS) ?: return false
        pi.requestedPermissions.orEmpty().any { it.startsWith(SAMSUNG_OVERLAY) }
    }.getOrDefault(false)

    /**
     * Icon names of One UI's icon packages and the apps each is for (One UI's own table, framework-res
     * "theme_app_icons"): a package draws only these. A One UI phone's own table comes before it ([systemTable]).
     */
    private val ONE_UI_ICONS: Map<String, List<String>> = mapOf(
        "ic_phone" to listOf("com.samsung.android.dialer", "com.samsung.android.dialer/com.samsung.android.dialer.DialtactsActivity"),
        "ic_contact" to listOf("com.samsung.android.app.contacts", "com.samsung.android.app.contacts/com.samsung.android.contacts.activities.PeopleActivity", "com.samsung.contacts"),
        "ic_message" to listOf("com.samsung.android.messaging", "com.android.mms"),
        "ic_email" to listOf("com.samsung.android.email.provider"),
        "ic_internet" to listOf("com.sec.android.app.sbrowser"),
        "ic_camera" to listOf("com.sec.android.app.camera"),
        "ic_gallery" to listOf("com.sec.android.gallery3d"),
        "ic_clock" to listOf("com.sec.android.app.clockpackage"),
        "ic_calculator" to listOf("com.sec.android.app.popupcalculator"),
        "ic_s_planner" to listOf("com.samsung.android.calendar", "com.samsung.android.app.calendar"),
        "ic_settings" to listOf("com.android.settings"),
        "ic_myfiles" to listOf("com.sec.android.app.myfiles"),
        "ic_notes" to listOf("com.samsung.android.app.notes"),
        "ic_voicerecorder" to listOf("com.sec.android.app.voicenote"),
        "ic_reminder" to listOf("com.samsung.android.app.reminder"),
        "ic_galaxystore" to listOf("com.sec.android.app.samsungapps"),
        "ic_themestore" to listOf("com.samsung.android.themestore"),
        "ic_game_launcher" to listOf("com.samsung.android.game.gamehome"),
        "ic_shealth" to listOf("com.sec.android.app.shealth"),
        "ic_samsungpay" to listOf("com.samsung.android.spay"),
        "ic_smartmanager" to listOf("com.samsung.android.lool", "com.samsung.android.sm_cn", "com.samsung.android.sm"),
        "ic_secure_folder" to listOf("com.samsung.knox.securefolder"),
        "ic_bixby" to listOf("com.samsung.android.bixby.agent"),
        "ic_tips" to listOf("com.samsung.android.app.tips"),
        "ic_find" to listOf("com.samsung.android.app.find"),
        "ic_smart_switch" to listOf("com.sec.android.easyMover"),
        "ic_galaxycare" to listOf("com.samsung.android.voc", "com.samsung.oh"),
        "ic_galaxy_shop" to listOf("com.samsung.android.galaxy"),
        "ic_samsung_connect" to listOf("com.samsung.android.oneconnect"),
        "ic_tvplus" to listOf("com.samsung.android.tvplus"),
        "ic_ar_zone" to listOf("com.samsung.android.arzone"),
        "ic_penup" to listOf("com.sec.penup"),
        "ic_radio" to listOf("com.sec.android.app.fm"),
        "ic_video" to listOf("com.samsung.android.videolist"),
        "ic_music" to listOf("com.sec.android.app.music", "com.samsung.android.app.music.chn"),
        "ic_gear" to listOf("com.samsung.android.app.watchmanager"),
        "ic_sim_toolkit_1" to listOf("com.android.stk"),
        "ic_sim_toolkit_2" to listOf("com.android.stk2"),
        "ic_playstore" to listOf("com.android.vending"),
        "ic_chrome" to listOf("com.android.chrome"),
        "ic_gmail" to listOf("com.google.android.gm"),
        "ic_maps" to listOf("com.google.android.apps.maps"),
        "ic_s_finder" to listOf("com.samsung.android.app.galaxyfinder"),
        "ic_samsung_free" to listOf("com.samsung.android.app.spage"),
        "ic_sassistant" to listOf("com.samsung.android.app.sreminder"),
        "ic_s_roaming" to listOf("com.samsung.android.globalroaming"),
        "ic_memo" to listOf("com.samsung.android.app.memo"),
        "ic_snote" to listOf("com.samsung.android.snote"),
        "ic_scrapbook" to listOf("com.samsung.android.app.pinboard"),
        "ic_svoice" to listOf("com.samsung.voiceserviceplatform", "com.vlingo.midas", "com.samsung.android.voicewakeup"),
        "ic_side_sync" to listOf("com.sec.android.sidesync30", "com.sec.android.sidesync.source"),
        "ic_dmb" to listOf("com.sec.android.app.dmb", "com.samsung.android.app.dtv.dmb"),
        "ic_galaxy_essentials" to listOf("com.sec.android.app.moreservices"),
        "ic_backup_restore" to listOf("com.bst.sync"),
        "ic_milk_music" to listOf("com.sec.android.app.soundalive"),
        "ic_my_knox" to listOf("com.sec.enterprise.knox.express", "com.sec.enterprise.knox.cloudmdm.smdms.agent.myknox", "com.sec.knox.switcher"),
    )

    /** One UI's own table on this phone (framework-res xml "theme_app_icons": ThemeApp className → iconId), if it has one. */
    private fun systemTable(): Map<String, List<String>> = runCatching {
        val res = Resources.getSystem()
        @android.annotation.SuppressLint("DiscouragedApi") // (One UI's resource, not in the SDK: looked up by name.)
        val id = res.getIdentifier("theme_app_icons", "xml", "android")
        if (id == 0) return emptyMap()
        val out = LinkedHashMap<String, MutableList<String>>()
        res.getXml(id).use { p ->
            while (p.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (p.eventType != org.xmlpull.v1.XmlPullParser.START_TAG || p.name != "ThemeApp") continue
                val cls = p.getAttributeValue(null, "className") ?: continue
                val icon = p.getAttributeValue(null, "iconId") ?: continue
                if (Safe.PACKAGE.matches(cls)) out.getOrPut(icon) { ArrayList() } += cls
            }
        }
        out
    }.getOrDefault(emptyMap())

    /** The resources of APK [apk] and its package, read as an icon pack's are; null when the system can't read it. */
    private fun resources(ctx: Context, apk: File): Pair<Resources, String>? = runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(apk.path, 0) ?: return null
        val ai = pi.applicationInfo ?: return null
        ai.sourceDir = apk.path
        ai.publicSourceDir = apk.path
        if (!Safe.isPackage(pi.packageName)) return null
        pm.getResourcesForApplication(ai) to pi.packageName
    }.getOrNull()

    /** A One UI theme or icon package [apk] as a Huawei theme on [out]. */
    private fun samsung(ctx: Context, apk: File, out: File): HwtTheme.Description {
        val temp = File(ctx.cacheDir, "foreign-" + System.nanoTime()).apply { mkdirs() }
        try {
            var title = ""
            var iconApk = apk
            ZipFile(apk).use { z ->
                z.getEntry("assets/themes.json")?.let { e -> z.getInputStream(e).use { LibraryZip.readLimited(it, 256 shl 10) } }?.let { b ->
                    title = runCatching { org.json.JSONObject(String(b, Charsets.UTF_8)).optJSONObject("header")?.optString("title").orEmpty() }.getOrDefault("")
                }
                // A whole theme: its icons are a package of their own inside it ("<package>.appicon.apk").
                z.entries().asSequence().firstOrNull { it.name.startsWith("assets/") && it.name.endsWith(".appicon.apk") && '/' !in it.name.removePrefix("assets/") }
                    ?.let { e ->
                        if (e.size > Libraries.MAX_TOTAL_BYTES) throw Libraries.TooLargeException("theme")
                        val f = File(temp, "appicon.apk")
                        z.getInputStream(e).use { i -> f.outputStream().use { o -> copyCapped(i, o, Libraries.MAX_TOTAL_BYTES) } }
                        iconApk = f
                    }
            }
            val (res, pkg) = resources(ctx, iconApk) ?: throw Convert.UnknownException()
            // (Both tables: the system's gives some apps by a class that is no entry point, SmartThings' for one.)
            val table = LinkedHashMap<String, LinkedHashSet<String>>()
            for (t in listOf(systemTable(), ONE_UI_ICONS)) for ((icon, targets) in t) table.getOrPut(icon) { LinkedHashSet() } += targets
            val files = ArrayList<Pair<String, ByteArray>>()
            fun picture(name: String): ByteArray? = runCatching {
                @android.annotation.SuppressLint("DiscouragedApi") // (The package's resources are only known by name.)
                val id = res.getIdentifier(name, "drawable", pkg)
                if (id == 0) return null
                val d = res.getDrawable(id, null)
                val b = WholeIcon.of(d, SIDE) ?: createBitmap(SIDE, SIDE).also { AdaptiveDraw.draw(d, Canvas(it), SIDE, null) }
                Store.png(b).also { b.recycle() }
            }.getOrNull()
            for ((icon, targets) in table) {
                if (icon == "ic_icon_bg" || icon == "ic_mask") continue
                val png = picture(icon) ?: continue
                for (t in targets) {
                    val stem = Safe.target(t)?.let { it.substringAfter('/', "").ifEmpty { it } } ?: continue
                    files += "$stem.png" to png
                }
            }
            if (files.isEmpty()) throw Libraries.NoIconsException()
            // Its look for apps it has no icon for: the plate behind their icons, unless it is used for none (icon_bg_range 2).
            @android.annotation.SuppressLint("DiscouragedApi")
            val range = res.getIdentifier("icon_bg_range", "integer", pkg).takeIf { it != 0 }?.let { runCatching { res.getInteger(it) }.getOrNull() } ?: 2
            if (range != 2) {
                picture("ic_icon_bg")?.let { files += "icon_background.png" to it }
                picture("ic_mask")?.let { files += "icon_mask.png" to it }
            }
            val label = title.ifEmpty { label(ctx, apk) }
            val d = HwtTheme.Description(title = Safe.text(label, moe.shiomi.hometint.format.Limits.NAME_MAX))
            out.outputStream().use { ForeignTheme.writeHwt(it, d, files) }
            return d
        } finally {
            temp.deleteRecursively()
        }
    }

    /**
     * Theme Park's icons ([dir]: "<package>.png", or "<package>-<hex>.png" for one activity, the hex its class name's
     * hashCode) as a Huawei theme on [out], the activities told by this phone's ([activities]).
     */
    @WorkerThread
    fun themePark(dir: File, title: String, activities: Map<String, List<String>>, out: File): Int {
        val files = ArrayList<Pair<String, ByteArray>>()
        for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
            if (!f.isFile || !f.name.endsWith(".png") || f.length() > LibraryZip.MAX_ENTRY_BYTES) continue
            val stem = f.name.removeSuffix(".png")
            val pkg = stem.substringBefore('-')
            if (!Safe.PACKAGE.matches(pkg)) continue
            val hex = stem.substringAfter('-', "")
            val name = if (hex.isEmpty()) pkg else activities[pkg]?.firstOrNull { Integer.toHexString(it.hashCode()) == hex } ?: continue
            files += "$name.png" to (bestEffortRead(f) ?: continue)
        }
        if (files.isEmpty()) return 0
        out.outputStream().use { ForeignTheme.writeHwt(it, HwtTheme.Description(title = title), files) }
        return files.size
    }

    private fun bestEffortRead(f: File): ByteArray? = runCatching { f.readBytes() }.getOrNull()

    private fun copyCapped(i: java.io.InputStream, o: java.io.OutputStream, max: Long) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw Libraries.TooLargeException("theme")
            o.write(buf, 0, n)
        }
    }
}
