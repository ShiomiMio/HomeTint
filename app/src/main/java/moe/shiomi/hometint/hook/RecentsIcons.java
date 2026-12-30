// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Process;
import android.view.accessibility.AccessibilityManager;
import java.lang.reflect.Field;
import java.util.List;

/**
 * ColorOS: a library's colour icons in recents. The launcher asks its icon provider for these icons by activity and keeps
 * them in a cache of their own, not in the icon cache whose entries ColorLayer changes. (The recent apps in the dock and
 * the icon over a window that shrinks to picture-in-picture come the same way.)
 */
final class RecentsIcons {
    private RecentsIcons() {}

    private static Class<?> cProvider;
    private static volatile boolean failed;

    static void install(Hooks.Plan plan, Class<?> provider, ClassLoader cl) {
        boolean hooked = Hooks.optional(plan, Ref.declared(provider, "getIcon", ActivityInfo.class), chain -> {
            ActivityInfo info = (ActivityInfo) chain.getArg(0);
            Drawable d = info == null ? null : icon(info.packageName, info.name);
            return d != null ? d : chain.proceed();
        }, "IconProvider.getIcon(ActivityInfo)");
        if (hooked) cProvider = provider;
        // Two apps in split screen, in recents or put on the home screen: each half is the app's icon from the system.
        Hooks.optional(plan, Ref.declared(Ref.find("com.android.common.util.IconUtils", cl), "getSplitIconBitmap",
                Context.class, PackageManager.class, String.class, int.class), chain -> {
            Bitmap half = half((Context) chain.getArg(0), (String) chain.getArg(2), (Integer) chain.getArg(3));
            return half != null ? half : chain.proceed();
        }, "IconUtils.getSplitIconBitmap");
    }

    /** The colour icon a library gives app [pkg], [size] pixels wide, for its half of a pair's icon; null when none does. */
    private static Bitmap half(Context ctx, String pkg, int size) {
        if (ctx == null || size <= 0 || !LiveConfig.anyColorPicture(pkg)) return null;
        try {
            // (An archived app has one too.)
            LauncherApps apps = ctx.getSystemService(LauncherApps.class);
            List<LauncherActivityInfo> all = apps == null ? List.of() : apps.getActivityList(pkg, Process.myUserHandle());
            Drawable d = all.isEmpty() || Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                    && all.get(0).getActivityInfo().isArchived ? null : icon(pkg, all.get(0).getName());
            if (d == null) return null;
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(out));
            return out;
        } catch (RuntimeException e) {
            ModuleMain.log("a pair keeps the system's icon of " + pkg + ": " + e);
            return null;
        }
    }

    /** The colour icon a library gives activity [name] of [pkg], drawn as in the app drawer; null when none does or it can't be drawn. */
    static Drawable icon(String pkg, String name) {
        try {
            LiveConfig.ColorIcon c = LiveConfig.colorFor(pkg, name);
            Context ctx = c == null ? null : MonoLayer.context();
            int size = MonoLayer.iconSize();
            if (ctx == null || size <= 0) return null;
            Bitmap color = c.bitmap(size);
            Bitmap out = color == null ? null : ColorLayer.render(ctx, color, size, c.shaped, MonoLayer.plate(size), null);
            return out == null ? null : new BitmapDrawable(ctx.getResources(), out);
        } catch (Throwable t) {
            ModuleMain.log("colour icon failed for " + pkg + "/" + name + ": " + t);
            return null;
        }
    }

    /**
     * The icons changed, or may have: recents makes its own again. The class of its cache has a new name in each launcher
     * version, so it is found by what it is: a listener for display changes, and for accessibility, that holds an icon
     * provider. It empties itself when accessibility is turned on or off, so it is told so. [cache]: the launcher's icon cache.
     */
    static void changed(Object cache) {
        if (cProvider == null || failed) return;
        try {
            Class<?> displays = Ref.find("com.android.launcher3.util.DisplayController", cProvider.getClassLoader());
            Field instance = displays == null ? null : Ref.field(displays, "INSTANCE");
            if (instance == null) throw new NoSuchFieldException("DisplayController.INSTANCE");
            // (Not there yet when the launcher starts, and then recents has no icons to make again.)
            Object display = Ref.get(instance.get(null), "mValue");
            if (display == null || !(Ref.get(cache, "mContext") instanceof Context ctx)) return;
            if (!(Ref.get(display, "mListeners") instanceof Iterable<?> listeners)) throw new NoSuchFieldException("mListeners");
            AccessibilityManager am = ctx.getSystemService(AccessibilityManager.class);
            for (Object l : listeners) {
                if (l instanceof AccessibilityManager.AccessibilityStateChangeListener a && holdsProvider(l.getClass())) {
                    a.onAccessibilityStateChanged(am != null && am.isEnabled());
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            failed = true;
            ModuleMain.log("recents keeps its icons until the launcher restarts: " + e);
        }
    }

    private static boolean holdsProvider(Class<?> c) {
        for (; c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) if (f.getType() == cProvider) return true;
        }
        return false;
    }
}
