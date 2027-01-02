// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.WorkerThread
import io.github.libxposed.service.HookedTarget
import moe.shiomi.hometint.app.data.HyperOsIcons
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys

/**
 * Which launcher HomeTint works with here: the default home app when it is one the module hooks (Keys.LAUNCHERS, and
 * Keys.PACK_LAUNCHERS for icon packs alone), else the first of those installed (the ColorOS launcher first), else the
 * ColorOS launcher's name (none installed: nothing answers to it). Only the ColorOS launcher has every feature (home-screen-only Monet icons, system icon
 * files); Launcher3-based ones (Pixel, AOSP) take Monet and colour icons through their own themed icons.
 */
// (Holds the application context only, which lives as long as the process.)
@android.annotation.SuppressLint("StaticFieldLeak")
object Launchers {
    @Volatile
    private var app: Context? = null

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    fun current(ctx: Context? = app): String {
        val c = ctx ?: return Keys.LAUNCHER
        val home = runCatching {
            c.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
        return pick(home) { installed(c, it) }
    }

    /**
     * The launcher to work with: [home] when the module hooks it, else the first hooked one [installed] says is there,
     * else Keys.LAUNCHER.
     */
    internal fun pick(home: String?, installed: (String) -> Boolean): String {
        val hooked = Keys.LAUNCHERS + Keys.PACK_LAUNCHERS
        return home?.takeIf { it in hooked } ?: hooked.firstOrNull(installed) ?: Keys.LAUNCHER
    }

    /**
     * The name of the launcher to work with, as LSPosed's scope list shows it: its label in the system's language (which
     * HomeTint may not be set to), or its package where it has none.
     */
    // (Lint's AppBundleLocaleChanges: the locale is the launcher's resources', read here; HomeTint's own never changes.)
    @android.annotation.SuppressLint("AppBundleLocaleChanges")
    fun label(ctx: Context): String {
        val pkg = current(ctx)
        return runCatching {
            val pm = ctx.packageManager
            val app = pm.getApplicationInfo(pkg, 0)
            if (Build.VERSION.SDK_INT >= 33 && app.labelRes != 0) {
                val config = Configuration(ctx.resources.configuration)
                config.setLocales(ctx.getSystemService(LocaleManager::class.java).systemLocales)
                pm.getResourcesForApplication(app, config).getString(app.labelRes)
            } else pm.getApplicationLabel(app).toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
    }

    /**
     * Whether the module has something to work in here: a launcher it hooks, or HyperOS, whose theme it writes. On other
     * makers' systems (Motorola, Nothing, Huawei…) it doesn't: icon packs and themes still work there.
     */
    fun supported(ctx: Context): Boolean = HyperOsIcons.supported || installed(ctx, current(ctx))

    /**
     * Whether home app [home] shows the module's icons itself. Not another one (Nova, Lawnchair) on a phone whose own
     * launcher the module works in: icon packs bring them there. (Null: the system asks which one, not known.)
     */
    internal fun hooksHome(home: String?): Boolean = home == null || home in Keys.LAUNCHERS || home in Keys.PACK_LAUNCHERS

    internal fun installed(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0)
        true
    } catch (_: Exception) {
        false
    }

    /** The home app the system starts (none while it asks which one). */
    fun home(ctx: Context): String? = runCatching {
        ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }.getOrNull()?.takeIf { it != "android" }

    /** The system's screen for choosing the home app (Default apps where it has no screen of its own). */
    fun homeSettings(ctx: Context): Intent? = listOf(android.provider.Settings.ACTION_HOME_SETTINGS, android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        .map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        .firstOrNull { runCatching { ctx.packageManager.resolveActivity(it, 0) }.getOrNull() != null }

    /**
     * A launcher here that applies icon packs, and the screen where one is chosen: its settings (ColorOS: the theme editor,
     * vivo: Home settings › Icons › Icon style), or another app's ([appPkg], [appLabel]: One UI's through Good Lock's
     * Theme Park). [apply]: where it asks whether to apply the pack it is told, when it has that.
     */
    class PackLauncher(val pkg: String, val label: String, val open: Intent, private val apply: ((String) -> Intent)? = null,
                       val appPkg: String = pkg, val appLabel: String = label) {
        /** Where icon pack [pack] (its package) is applied. */
        fun open(pack: String): Intent = apply?.invoke(pack) ?: open
    }

    /** vivo's launcher: on OriginOS 7 since its December 2026 update it applies icon packs (PackShape.supported). */
    const val VIVO = "com.bbk.launcher2"
    /** vivo's Home settings › Icons › Icon style, where an icon pack is chosen (exported, no permission). */
    private const val VIVO_ICON_SETTINGS = "com.bbk.launcher2.action.ICON_SETTINGS_ACTIVITY"
    /** One UI Home, which reads no icon packs: Good Lock's Theme Park makes a theme of one ([THEME_PARK]). */
    const val SAMSUNG = "com.sec.android.app.launcher"
    const val THEME_PARK = "com.samsung.android.themedesigner"
    const val GOOD_LOCK = "com.samsung.android.goodlock"

    /** Xiaomi's launcher (HyperOS): it reads only Xiaomi themes' icons, no icon packs (HyperOS 4's firmware). */
    private const val MIUI_HOME = "com.miui.home"

    /** Whether the home app is one that shows no icon packs at all: what one holds doesn't matter to it. */
    fun ignoresPacks(ctx: Context): Boolean = home(ctx) == MIUI_HOME

    /** Fossify Launcher: it has settings, with no icon packs in them. */
    private const val FOSSIFY_HOME = "org.fossify.home"

    /**
     * How launcher [pkg] is asked to apply icon pack [pack]: the action it answers and its extras; null when it can't be.
     * (Niagara: help.niagaralauncher.app/article/24; Lawnchair since 16 beta; Nova's and Square Home's as icon packs' own
     * apps use them. As PackActivity.applying, iconpack.)
     */
    internal fun applying(pkg: String, pack: String): Pair<String, Map<String, String>>? = when {
        pkg == "bitpit.launcher" -> "bitpit.launcher.APPLY_ICONS" to mapOf("packageName" to pack)
        pkg.startsWith("app.lawnchair") -> "app.lawnchair.APPLY_ICONS" to mapOf("packageName" to pack)
        pkg == "com.teslacoilsw.launcher" -> "com.teslacoilsw.launcher.APPLY_ICON_THEME" to
            mapOf("com.teslacoilsw.launcher.extra.ICON_THEME_TYPE" to "GO", "com.teslacoilsw.launcher.extra.ICON_THEME_PACKAGE" to pack)
        pkg == "com.ss.squarehome2" -> "com.ss.squarehome2.ACTION_APPLY_ICONPACK" to mapOf("com.ss.squarehome2.EXTRA_ICONPACK" to pack)
        else -> null
    }

    /** The screen of [applying] in launcher [pkg], when the one here has it (an older one may not). */
    private fun applyScreen(ctx: Context, pkg: String): ((String) -> Intent)? {
        val action = applying(pkg, "")?.first ?: return null
        val screen = runCatching { ctx.packageManager.resolveActivity(Intent(action).setPackage(pkg), 0) }.getOrNull()
            ?.activityInfo?.takeIf { it.exported }?.name ?: return null
        return { pack ->
            Intent(action).setClassName(pkg, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply { applying(pkg, pack)?.second?.forEach { (k, v) -> putExtra(k, v) } }
        }
    }

    /**
     * Whether launcher [pkg] can show an icon pack, and where it is chosen: null when it can't (Pixel's and AOSP's;
     * Huawei's and Honor's, which take themes instead; Xiaomi's; Fossify's; vivo's before it lists packs; One UI's without Theme Park), else
     * the screen, and the app it belongs to when not the launcher.
     */
    private fun packScreen(ctx: Context, pkg: String): Triple<Intent, String, String?>? {
        val pm = ctx.packageManager
        fun resolves(i: Intent) = runCatching { pm.resolveActivity(i, 0) }.getOrNull()
        return when {
            pkg in Keys.NO_ICON_PACKS || pkg in moe.shiomi.hometint.format.HwtTheme.LAUNCHERS || pkg == MIUI_HOME || pkg == FOSSIFY_HOME -> null
            pkg == Keys.LAUNCHER -> resolves(Intent(Keys.COLOROS_THEME_EDIT))?.let {
                Triple(Intent(Keys.COLOROS_THEME_EDIT).setClassName(it.activityInfo.packageName, it.activityInfo.name), pkg, null)
            }
            pkg == VIVO -> if (!moe.shiomi.hometint.app.data.PackShape.supported(ctx)) null
                else resolves(Intent(VIVO_ICON_SETTINGS).setPackage(VIVO))?.let { Triple(Intent(VIVO_ICON_SETTINGS).setClassName(VIVO, it.activityInfo.name), pkg, null) }
            // (Theme Park may have no launcher entry of its own: then Good Lock, which lists it.)
            pkg == SAMSUNG -> runCatching {
                pm.getApplicationInfo(THEME_PARK, 0)
                pm.getLaunchIntentForPackage(THEME_PARK) ?: pm.getLaunchIntentForPackage(GOOD_LOCK)
            }.getOrNull()?.let { open ->
                Triple(open, THEME_PARK, runCatching { pm.getApplicationInfo(THEME_PARK, 0).loadLabel(pm).toString() }.getOrNull())
            }
            // (Settings only the launcher itself may open are found all the same (Niagara, Action Launcher): then the
            // launcher, whose menu has them.)
            // (All of them asked for: with several, as Microsoft Launcher has, "the" one is the system's own chooser.)
            else -> runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(pkg), 0) }.getOrNull().orEmpty().let { all ->
                all.firstOrNull { it.activityInfo.exported } ?: all.firstOrNull()
            }?.let {
                if (it.activityInfo.exported) Intent(Intent.ACTION_APPLICATION_PREFERENCES).setClassName(pkg, it.activityInfo.name)
                else pm.getLaunchIntentForPackage(pkg)
            }?.let { Triple(it, pkg, null) }
        }
    }

    /** ColorOS' setting naming the icon pack chosen (Settings.System; any app may read it, it isn't one Android declares). */
    private const val COLOROS_PACK_SETTING = "icon_pack_name"

    /** One UI's setting naming the package of the icon theme in use (Settings.System); empty with the stock icons. */
    private const val SAMSUNG_THEME_SETTING = "current_sec_appicon_theme_package"

    /**
     * Whether the home app keeps showing pack [pack]'s icons as they were before it was updated, until the pack is chosen
     * again: vivo's (its framework reads a pack once) and ColorOS' (its launcher keeps the icons it drew), only when
     * [pack] is the one chosen there or the setting naming it can't be read; One UI's through Theme Park, only while a
     * theme made there is in use and once Theme Park was opened from here to apply a pack ([applied]).
     */
    fun keepsOldPack(ctx: Context, pack: String, applied: Boolean): Boolean {
        val home = home(ctx) ?: return false
        // (One UI: Theme Park made a theme of the pack's pictures, which only a new theme replaces. Which pack it was
        // made of isn't known.)
        if (home == SAMSUNG) return applied && themeParkThemeUsed(ctx) && readsPacks(ctx, home)
        if (home != VIVO && home != Keys.LAUNCHER) return false
        // (No setting: no pack is chosen. A setting that can't be read: it may be this one.)
        val chosen = runCatching { chosenPack(ctx, home) ?: return false }.getOrNull()
        return (chosen == null || chosen == pack) && readsPacks(ctx, home)
    }

    /**
     * Whether a pack for this phone has apps' own icons drawn into it (OwnIcons). Not with One UI's home app: Theme Park
     * leaves every app a pack has an icon for as it is when a shape is chosen for all, and the module draws them itself.
     */
    fun wantsOwnIcons(ctx: Context): Boolean = home(ctx) != SAMSUNG

    /** Whether One UI is the home app and shows icon packs as themes, which Theme Park makes of a pack's icons ([keepsOldPack]). */
    fun themesPacks(ctx: Context): Boolean = home(ctx) == SAMSUNG && readsPacks(ctx, SAMSUNG)

    /**
     * Whether the module in home app [home] draws an updated pack's icons again by itself, which the home app alone
     * wouldn't ([keepsOldPack]).
     */
    @WorkerThread
    fun redrawsPacks(ctx: Context, home: String): Boolean {
        if (!Edition.MODULE || current(ctx) != home) return false
        // (Loaded, this version of it, and not paused.)
        val loaded = Xposed.status()?.target?.state == HookedTarget.State.UP_TO_DATE && LauncherBridge.query(ctx)?.installed != false
        return redrawsPacks(home, loaded, Store.config.launcherPack.isNotEmpty())
    }

    /** ([loaded]: the module works there.) One UI: only the pack chosen in HomeTint ([chosen]), not a Theme Park theme made of one. */
    internal fun redrawsPacks(home: String, loaded: Boolean, chosen: Boolean): Boolean = loaded && (home != SAMSUNG || chosen)

    /**
     * Whether One UI's icons are in a theme made in Theme Park (package com.samsung.android.themedesigner_<time>); one
     * from the store or the stock icons (no theme) hold nothing of a pack. True when the setting can't be read.
     */
    private fun themeParkThemeUsed(ctx: Context): Boolean = runCatching {
        android.provider.Settings.System.getString(ctx.contentResolver, SAMSUNG_THEME_SETTING).orEmpty().startsWith(THEME_PARK)
    }.getOrDefault(true)

    /**
     * Whether [pack] is the icon pack ColorOS' theme editor has chosen. ColorOS doesn't forget the choice when the pack
     * is uninstalled (vivo's launcher does): its icon style would stay set to a pack that is gone.
     */
    fun chosenOnColorOs(ctx: Context, pack: String): Boolean =
        home(ctx) == Keys.LAUNCHER && runCatching { chosenPack(ctx, Keys.LAUNCHER) }.getOrNull() == pack && readsPacks(ctx, Keys.LAUNCHER)

    /** The screen where home app [home] chooses its icon pack, or null when it has none. */
    fun packChooser(ctx: Context, home: String): Intent? = packScreen(ctx, home)?.first?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The icon pack home app [home] (vivo's or ColorOS') has chosen; null when none is. */
    private fun chosenPack(ctx: Context, home: String): String? = when (home) {
        VIVO -> android.provider.Settings.Secure.getString(ctx.contentResolver, moe.shiomi.hometint.app.data.PackShape.VIVO_PACK_SETTING)
        else -> android.provider.Settings.System.getString(ctx.contentResolver, COLOROS_PACK_SETTING)
    }?.takeIf { it.isNotEmpty() }

    /**
     * Whether the installer's [message] says Samsung's Auto Blocker stopped an install: it stops apps that didn't come
     * from a store from installing anything (Settings › Security and privacy › Auto Blocker). The system then answers
     * as if the user had cancelled (STATUS_FAILURE_ABORTED), with "User rejected installing unknown source package" or,
     * for an app updating itself, "Self update is blocked by unknown source package" (One UI 8.5 and 9:
     * PackageInstallerSession). Its setting, rampart_blocked_unknown_apps, can't be read by apps.
     */
    fun autoBlocked(message: String): Boolean = message.contains("unknown source package")

    /** Whether the module draws colour icons in the launcher here. (Not in HyperOS' own: there they go into its theme.) */
    fun drawsColor(): Boolean = current() in Keys.NO_ICON_PACKS + Keys.PACK_LAUNCHERS || isOplus()

    /** Whether home app [pkg] can show an icon pack (see packScreen). */
    fun readsPacks(ctx: Context, pkg: String): Boolean = packScreen(ctx, pkg) != null

    /**
     * The launchers here that apply icon packs, the default home app first, as a pack's page lists them (see
     * packScreen).
     */
    fun forPacks(ctx: Context): List<PackLauncher> {
        val pm = ctx.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val current = runCatching { pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }.getOrNull()
        val out = ArrayList<PackLauncher>()
        val seen = HashSet<String>()
        for (r in runCatching { pm.queryIntentActivities(home, 0) }.getOrDefault(emptyList())) {
            val p = r.activityInfo.packageName
            // (Settings' FallbackHome answers HOME as well.)
            if (!seen.add(p) || p == "com.android.settings" || p == ctx.packageName) continue
            val (open, appPkg, appLabel) = packScreen(ctx, p) ?: continue
            val label = r.loadLabel(pm).toString()
            val l = PackLauncher(p, label, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), applyScreen(ctx, p), appPkg, appLabel ?: label)
            if (p == current) out.add(0, l) else out += l
        }
        return out
    }

    /** The ColorOS launcher, with the features only it has. (Not HyperOS or another maker's, whose launcher [current] doesn't know: it says ColorOS' there.) */
    fun isOplus(ctx: Context? = app): Boolean =
        ctx != null && current(ctx) == Keys.LAUNCHER && !HyperOsIcons.supported && installed(ctx, Keys.LAUNCHER)

    /**
     * The system's style picker (Pixel: Wallpaper & style), where themed icons are turned on; null when there is none.
     * The one the launcher itself opens from its menu (Launcher3's wallpaper_picker_package) when it names one: a phone
     * can have more than one (the Pixel emulator has AOSP's ThemePicker too, which closes at once when started).
     */
    @android.annotation.SuppressLint("DiscouragedApi")
    fun stylePicker(ctx: Context? = app): Intent? {
        val c = ctx ?: return null
        val pm = c.packageManager
        val launcher = current(c)
        val named = runCatching {
            val res = pm.getResourcesForApplication(launcher)
            res.getIdentifier("wallpaper_picker_package", "string", launcher).takeIf { it != 0 }?.let(res::getString)
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        val pick = Intent(Intent.ACTION_SET_WALLPAPER)
        val pickers = runCatching { pm.queryIntentActivities(pick, 0) }.getOrNull().orEmpty()
            .filter { it.activityInfo.name.endsWith(".CustomizationPickerActivity") }
        val found = pickers.firstOrNull { it.activityInfo.packageName == named } ?: pickers.firstOrNull() ?: return null
        return pick.setClassName(found.activityInfo.packageName, found.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
