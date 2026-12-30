// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageItemInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * ColorOS: a library's colour icons on enlarged icons. For an app ColorOS has no large design for, the launcher puts the
 * app's own icon on a plate in its colour, and asks the package manager for that icon, not its cache. While it makes one,
 * the answer is the library's icon. vivo's launcher does the same while no icon pack is chosen (installVivo).
 */
final class LargerIcons {
    private LargerIcons() {}

    /** The activity whose enlarged icon is being made on this thread; null otherwise. */
    private static final ThreadLocal<ComponentName> making = new ThreadLocal<>();

    static void install(Hooks.Plan plan, ClassLoader cl) {
        Class<?> utils = Ref.find("com.android.common.util.IconUtils", cl);
        boolean any = false;
        for (Method m : Ref.methods(utils)) {
            // (The second: one with the app's shortcuts beside it.)
            if (!m.getName().equals("getMorphIconDrawable") && !m.getName().equals("getClusterIconDrawable")) continue;
            any |= plan.add(m, chain -> {
                ComponentName before = making.get();
                making.set(component(chain));
                try {
                    return chain.proceed();
                } finally {
                    if (before == null) making.remove();
                    else making.set(before);
                }
            }, "IconUtils." + m.getName());
        }
        if (!any) {
            ModuleMain.log("skip enlarged icons: not in this launcher version");
            return;
        }
        Hooks.optional(plan, Ref.declared(Ref.find("android.app.ApplicationPackageManager", cl), "getActivityIcon", ComponentName.class),
                chain -> {
                    ComponentName app = making.get();
                    Drawable d = app != null && app.equals(chain.getArg(0))
                            ? RecentsIcons.icon(app.getPackageName(), app.getClassName()) : null;
                    return d != null ? d : chain.proceed();
                }, "ApplicationPackageManager.getActivityIcon");
    }

    /**
     * vivo's launcher, while no pack is chosen, makes an enlarged icon of the app's own one, too: it asks the package
     * manager for the activity (with these flags, which it asks with for nothing else) and that for its icon, on a
     * plate in a colour of the icon. (With a pack, and at the usual size, it asks where PackLaunchers answers. Its dark
     * mode pictures of apps outside its theme, which it stores for the whole system, stay made of the app's own.)
     */
    private static final int VIVO_ENLARGES = PackageManager.GET_META_DATA | PackageManager.MATCH_DIRECT_BOOT_AWARE
            | PackageManager.MATCH_DIRECT_BOOT_UNAWARE;

    /** The activity vivo's launcher asked for last on this thread to enlarge its icon; null otherwise. */
    private static final ThreadLocal<ActivityInfo> enlarging = new ThreadLocal<>();

    /**
     * What vivo's launcher is to make the plate of the icon it was given last on this thread of; null otherwise. It takes
     * the colour there is most of along lines across the icon, which may be one of the picture on it: while it reads the
     * pixels of an icon with this colour in its corners, they all have it.
     */
    static final ThreadLocal<Integer> plate = new ThreadLocal<>();

    static void installVivo(XposedInterface x, ClassLoader cl) {
        Class<?> manager = Ref.find("android.app.ApplicationPackageManager", cl);
        Method activity = Ref.declared(manager, "getActivityInfo", ComponentName.class, int.class);
        Method icon = Ref.declared(manager, "loadUnbadgedItemIcon", PackageItemInfo.class, ApplicationInfo.class);
        Method read = Ref.declared(Bitmap.class, "getPixels", int[].class, int.class, int.class, int.class, int.class, int.class, int.class);
        if (activity == null || icon == null || read == null) {
            ModuleMain.log("skip enlarged icons: not in this framework");
            return;
        }
        x.hook(activity).intercept(chain -> {
            Object r = chain.proceed();
            if (Integer.valueOf(VIVO_ENLARGES).equals(chain.getArg(1)) && r instanceof ActivityInfo a) enlarging.set(a);
            else if (enlarging.get() != null) enlarging.remove();
            return r;
        });
        x.hook(read).intercept(chain -> {
            Object r = chain.proceed();
            Integer color = plate.get();
            if (color == null || !(chain.getThisObject() instanceof Bitmap b) || !(chain.getArg(0) instanceof int[] pixels)) return r;
            int right = b.getWidth() - 1, bottom = b.getHeight() - 1;
            if (b.getPixel(0, 0) != color || b.getPixel(right, 0) != color || b.getPixel(0, bottom) != color || b.getPixel(right, bottom) != color) return r;
            int at = (Integer) chain.getArg(1), width = (Integer) chain.getArg(5);
            for (int rows = (Integer) chain.getArg(6); rows > 0; rows--, at += (Integer) chain.getArg(2)) Arrays.fill(pixels, at, at + width, color);
            return r;
        });
        x.hook(icon).intercept(chain -> {
            Object r = chain.proceed();
            ActivityInfo a = enlarging.get();
            if (a == null || chain.getArg(0) != a || !(r instanceof Drawable own)) return r;
            enlarging.remove();
            plate.remove();
            try {
                Drawable d = PackLaunchers.enlarged(a, own);
                return d != null ? d : r;
            } catch (LinkageError | RuntimeException e) {
                ModuleMain.log("enlarged icon of " + a.packageName + " left as it is: " + e);
                return r;
            }
        });
    }

    /** The activity the call is for: an argument, or a field of the last one, whose class has an obfuscated name. */
    private static ComponentName component(XposedInterface.Chain chain) {
        Object last = null;
        for (Object a : chain.getArgs()) {
            if (a instanceof ComponentName c) return c;
            last = a;
        }
        if (last == null || last instanceof Context) return null;
        try {
            for (Field f : last.getClass().getDeclaredFields()) {
                if (f.getType() == ComponentName.class) return (ComponentName) Ref.get(last, f.getName());
            }
        } catch (LinkageError | RuntimeException e) {
            ModuleMain.debug("enlarged icon left to the launcher: " + e);
        }
        return null;
    }
}
