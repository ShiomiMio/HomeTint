// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import io.github.libxposed.api.XposedInterface;
import moe.shiomi.hometint.core.Keys;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Icon packs on launchers HomeTint draws no Monet icons on (Keys.PACK_LAUNCHERS), through the icons they ask the
 * framework for, and colour icons set in HomeTint in the pack's place. Their own clocks and calendars are theirs to
 * animate: a pack's clock shows as drawn there.
 *
 * <ul>
 *   <li>One UI Home (reads no icon packs): the pack chosen in HomeTint's settings, with all of its format, where it
 *       asks for an app's icon (LauncherActivityInfoWrapper.semGetBadgedIconForIconTray); a change reloads its icons
 *       (IconSource.reload, as it does when dark mode changes).</li>
 *   <li>vivo's launcher (its framework applies the pack chosen in its settings, without calendars and role icons):
 *       those added where it asks for an app's icon (LauncherActivityInfo.getIcon); a change redraws the apps they
 *       are for (IconManager.updateIconDrawable).</li>
 * </ul>
 */
final class PackLaunchers {
    private PackLaunchers() {}

    private static volatile boolean active;
    private static volatile ClassLoader classLoader;
    /** Drawables made here, so a nested lookup doesn't draw the pack twice. */
    private static final Set<Drawable> made = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** Time after the launcher starts before its icons are drawn again (its cached ones may be from another pack). */
    private static final long START_REFRESH_MS = 5000;

    static boolean active() {
        return active;
    }

    private static boolean samsung() {
        return Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher);
    }

    static void install(XposedInterface x, ClassLoader cl) {
        LiveConfig.attach(cl);
        PackLayer.attach(null, cl);
        // (Neither launcher turns a Launcher3 clock's hands.)
        PackLayer.liveClocks = false;
        classLoader = cl;
        Method lookup;
        if (samsung()) {
            Class<?> wrapper = Ref.find("com.honeyspace.common.wrapper.LauncherActivityInfoWrapper", cl);
            lookup = Ref.declared(wrapper, "semGetBadgedIconForIconTray", LauncherActivityInfo.class, int.class);
            if (lookup == null) throw new IllegalStateException("launcher has no LauncherActivityInfoWrapper.semGetBadgedIconForIconTray");
        } else {
            lookup = Ref.declared(LauncherActivityInfo.class, "getIcon", int.class);
            if (lookup == null) throw new IllegalStateException("framework has no LauncherActivityInfo.getIcon");
        }
        final boolean full = samsung();
        x.hook(lookup).intercept(chain -> {
            Object r = chain.proceed();
            Object arg = full ? chain.getArg(0) : chain.getThisObject();
            if (!(r instanceof Drawable) || !(arg instanceof LauncherActivityInfo) || made.contains(r)) return r;
            LauncherActivityInfo lai = (LauncherActivityInfo) arg;
            try {
                Drawable d = icon(lai, (Drawable) r, full);
                if (d == null) return r;
                made.add(d);
                return d;
            } catch (Throwable t) {
                ModuleMain.log("icon for " + lai.getComponentName().getPackageName() + " left as it is: " + t);
                return r;
            }
        });
        active = true;
        new Handler(Looper.getMainLooper()).postDelayed(PackLaunchers::startRefresh, START_REFRESH_MS);
    }

    /** The pack's icon for [lai] in place of the launcher's [own] ([full]: everything, else what the framework leaves out). */
    private static Drawable icon(LauncherActivityInfo lai, Drawable own, boolean full) {
        Context ctx = context();
        if (ctx == null) return null;
        PackSource p = PackLayer.active(ctx);
        if (p == null) return null;
        ComponentName cn = lai.getComponentName();
        // A colour icon set in HomeTint shows in the pack's place; the system's own icon ("-") leaves the app's alone.
        LiveConfig.ColorIcon color = LiveConfig.colorFor(cn.getPackageName(), cn.getClassName());
        android.graphics.Bitmap picture = color == null ? null
                : color.bitmap(Math.round(64 * ctx.getResources().getDisplayMetrics().density));
        if (picture != null) return badged(ctx, new android.graphics.drawable.BitmapDrawable(ctx.getResources(), picture), lai.getUser());
        if (LiveConfig.colorSet(cn.getPackageName(), cn.getClassName())) return null;
        Drawable d = full ? PackLayer.full(ctx, p, cn, own) : PackLayer.extras(ctx, p, cn);
        return d == null ? null : badged(ctx, d, lai.getUser());
    }

    /** [d] for an app of [user]: a work profile's keeps its badge. */
    private static Drawable badged(Context ctx, Drawable d, UserHandle user) {
        return Process.myUserHandle().equals(user) ? d : ctx.getPackageManager().getUserBadgedIcon(d, user);
    }

    private static Context context() {
        return StatusReport.application();
    }

    /** At start: the icons the launcher kept from before may be another pack's (it was changed while it was away). */
    private static void startRefresh() {
        Context ctx = context();
        if (ctx != null) LiveConfig.watchDate(ctx);
        refresh();
    }

    /** After a config change (or a new day, for a calendar): the launcher draws the pack's icons again. */
    static void refresh() {
        Context ctx = context();
        ClassLoader cl = classLoader;
        if (ctx == null || cl == null) return;
        try {
            if (samsung()) {
                // Hilt's singleton entry point, as the launcher's own code reaches its sources.
                Object component = Ref.call(ctx, "generatedComponent");
                Class<?> entry = Ref.find("com.honeyspace.common.di.SingletonEntryPoint", cl);
                Class<?> system = Ref.find("com.honeyspace.sdk.HoneySystemSource", cl);
                Class<?> icons = Ref.find("com.honeyspace.sdk.source.IconSource", cl);
                if (entry == null || system == null || icons == null || !entry.isInstance(component)) {
                    ModuleMain.log("icon pack applies after the launcher restarts: no icon source");
                    return;
                }
                Object sys = entry.getMethod("getHoneySystemSource").invoke(component);
                Object source = sys == null ? null : system.getMethod("getIconSource").invoke(sys);
                if (source != null) icons.getMethod("reload", String.class).invoke(source, "HomeTint icon pack");
                return;
            }
            // vivo: only the apps the pack adds an icon for (their calendar, role icon) or with a colour icon are drawn
            // again (one whose colour icon was removed shows the pack's after the launcher restarts).
            Class<?> manager = Ref.find("com.bbk.launcher2.data.iconcache.IconManager", cl);
            Object m = manager == null ? null : Ref.callStatic(manager, "getInstance");
            Method update = manager == null ? null : Ref.method(manager, "updateIconDrawable", LauncherActivityInfo.class);
            PackSource p = PackLayer.active(ctx);
            if (m == null || update == null) return;
            LauncherApps apps = ctx.getSystemService(LauncherApps.class);
            if (apps == null) return;
            for (LauncherActivityInfo lai : apps.getActivityList(null, Process.myUserHandle())) {
                ComponentName cn = lai.getComponentName();
                String pkg = cn.getPackageName();
                if (LiveConfig.colorSet(pkg, cn.getClassName()) || p != null && (p.hasCalendar(pkg) || p.keywordFor(ctx, pkg) != null)) {
                    update.invoke(m, lai);
                }
            }
        } catch (Throwable t) {
            ModuleMain.log("icon pack applies after the launcher restarts: " + t);
        }
    }
}
