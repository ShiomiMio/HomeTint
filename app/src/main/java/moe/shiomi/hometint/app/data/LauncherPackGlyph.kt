// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.annotation.WorkerThread
import java.util.concurrent.ConcurrentHashMap
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Launchers
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.core.Resolver
import moe.shiomi.hometint.core.Rules

/**
 * The monochrome layer of the icon pack ColorOS' launcher draws with (One UI Home's: the one chosen in HomeTint, with
 * Monet icons on), which the module gives an app that has no rule
 * of its own and nothing but a generated glyph (or none) before it (hook/MonoLayer): for previews to show what the
 * launcher does. Today's icon for a calendar the pack has day icons for; launchers' keywords aren't looked up.
 */
object LauncherPackGlyph {
    private class Pack(
        val pkg: String, val stamp: Long, val res: Resources, val index: IconPacks.Index,
        /** Calendar targets ("<package>" or "<package>/<class>") -> the prefix of their day drawables. */
        val calendars: Map<String, String>,
        /** Drawables that are no glyph here: One UI's clocks (hook/MonetPictures: their hands would stand still). */
        val left: Set<String>,
    ) {
        /** Drawable names -> whether the drawable has a monochrome layer. */
        val mono = ConcurrentHashMap<String, Boolean>()
    }

    @Volatile private var cached: Pack? = null

    /** ColorOS' setting naming the icon pack chosen, and its icon style for a pack (as hook/PackLayer reads them). */
    private const val PACK_SETTING = "icon_pack_name"
    private const val STYLE_ICON_PACK = 5

    /** The package of the icon pack these are taken from, and when it was last installed; null where there is none. */
    @WorkerThread
    internal fun chosen(ctx: Context): Pair<String, Long>? = runCatching {
        if (!Edition.MODULE || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val pkg = when (Launchers.home(ctx)) {
            Keys.LAUNCHER -> if (iconStyle() == STYLE_ICON_PACK) android.provider.Settings.System.getString(ctx.contentResolver, PACK_SETTING) else null
            Keys.SAMSUNG_LAUNCHER -> Store.config.takeIf { it.monetPictures }?.launcherPack
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        pkg to ctx.packageManager.getPackageInfo(pkg, 0).lastUpdateTime
    }.getOrNull()

    @WorkerThread
    private fun pack(ctx: Context): Pack? = runCatching {
        val (pkg, stamp) = chosen(ctx) ?: return null
        cached?.takeIf { it.pkg == pkg && it.stamp == stamp }?.let { return it }
        val samsung = Launchers.home(ctx) == Keys.SAMSUNG_LAUNCHER
        val res = ctx.packageManager.getResourcesForApplication(pkg)
        val contents = IconPacks.contents(res, pkg)
        val calendars = HashMap<String, String>()
        for (c in contents.calendars) for (cn in c.components) {
            val inner = cn.trim().removePrefix("ComponentInfo{").removeSuffix("}")
            val t = if (inner.substringAfter('/', "").isEmpty()) inner.substringBefore('/') else inner
            calendars.putIfAbsent(t, c.drawable)
        }
        Pack(pkg, stamp, res, IconPacks.Index(contents.items), calendars, if (samsung) contents.clocks.mapTo(HashSet()) { it.drawable } else emptySet()).also { cached = it }
    }.getOrNull()

    /** ColorOS' icon style (one of its kinds; an icon pack is 5), or the pack style when it can't be read. */
    private fun iconStyle(): Int = runCatching {
        val config: Any = Resources.getSystem().configuration
        val x = config.javaClass.getMethod("getOplusExtraConfiguration").invoke(config) ?: return STYLE_ICON_PACK
        val v = x.javaClass.getField("mUxIconConfig").getLong(x)
        if (v == -1L) -1 else ((v shr 4) and 15).toInt()
    }.getOrDefault(STYLE_ICON_PACK)

    /** The pack's drawable name for [entry] today: its day's icon, else its icon. */
    private fun nameFor(p: Pack, entry: AppEntry): String? =
        (p.calendars[entry.activityTarget] ?: p.calendars[entry.pkg])?.let { it + Resolver.day() }
            ?: p.index.item(entry.pkg, entry.component.className)?.drawable?.takeIf { it !in p.left }

    @SuppressLint("DiscouragedApi", "UseCompatLoadingForDrawables")
    private fun monoOf(p: Pack, name: String): Drawable? = runCatching {
        val id = p.res.getIdentifier(name, "drawable", p.pkg).takeIf { it != 0 } ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        (p.res.getDrawable(id, null) as? AdaptiveIconDrawable)?.monochrome?.mutate()
    }.getOrNull()

    /**
     * Whether the module gives [entry] the pack's monochrome layer, its glyph from [rules] being [source] ([ownRule]
     * false: as if the app had no rule, for what Auto gives).
     */
    @WorkerThread
    fun applies(ctx: Context, entry: AppEntry, rules: Rules, source: Resolver.Source, ownRule: Boolean = true): Boolean {
        if (source != Resolver.Source.GENERATED && source != Resolver.Source.ORIGINAL) return false
        if (ownRule && rules.find(entry.pkg, entry.component.className)?.kind.let { it != null && it != Rules.Kind.AUTO }) return false
        val p = pack(ctx) ?: return false
        val name = nameFor(p, entry) ?: return false
        return p.mono.getOrPut(name) { monoOf(p, name) != null }
    }

    /** The pack's monochrome layer for [entry], at the glyph size [scale], when the module gives it ([applies]). */
    @WorkerThread
    fun glyph(ctx: Context, entry: AppEntry, rules: Rules, source: Resolver.Source, scale: Float): Drawable? {
        if (!applies(ctx, entry, rules, source)) return null
        val p = pack(ctx) ?: return null
        return nameFor(p, entry)?.let { monoOf(p, it) }?.let { Resolver.scaled(it, scale) }
    }
}
