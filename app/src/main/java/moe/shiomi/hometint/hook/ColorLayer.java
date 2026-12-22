// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import java.util.concurrent.atomic.AtomicLong;
import moe.shiomi.hometint.core.IconRender;

/**
 * Colour icons from the libraries the user applied: the launcher's full-colour icon (drawer, search, recents, and the
 * home screen where an app has no Monet icon) is replaced in the cache entry the launcher just built. Drawn as the
 * library's author made it, at the size of the app's own icon, or cut to the system's icon shape (chosen per library).
 */
final class ColorLayer {
    private ColorLayer() {}

    private static final AtomicLong applied = new AtomicLong();

    static long applied() {
        return applied.get();
    }

    /** LiveConfig.overPack at the size of this launcher's icon of [lai] ([bitmapInfo]). */
    static boolean overPack(LauncherActivityInfo lai, Object bitmapInfo) {
        ComponentName cn = lai.getComponentName();
        Bitmap icon = (Bitmap) Ref.get(bitmapInfo, "icon");
        return LiveConfig.overPack(cn.getPackageName(), cn.getClassName(), icon == null ? 0 : icon.getWidth());
    }

    private static volatile boolean announced;
    private static volatile boolean dumped;

    /**
     * The cache entry to hand back: [bitmapInfo] itself, or a copy carrying the colour icon. BitmapInfo.icon is final
     * (launcher 17.5); ART on the phone still lets reflection write it, but should a later one refuse, the colour icon
     * goes into a new BitmapInfo with the original's other state. Never throws: called inside the launcher's icon cache.
     */
    static Object apply(Context ctx, LauncherActivityInfo lai, Object bitmapInfo) {
        try {
            ComponentName cn = lai.getComponentName();
            LiveConfig.ColorIcon c = LiveConfig.colorFor(cn.getPackageName(), cn.getClassName());
            if (c == null) return bitmapInfo;
            Bitmap icon = (Bitmap) Ref.get(bitmapInfo, "icon");
            Bitmap color = icon == null ? null : c.bitmap(icon.getWidth());
            if (color == null || icon == null || icon.getWidth() != icon.getHeight()) return bitmapInfo;
            Bitmap own = icon.getConfig() == Bitmap.Config.HARDWARE ? icon.copy(Bitmap.Config.ARGB_8888, false) : icon;
            // (Cut to the plate the Monet icons use, so both have the system's shape at the same size. One kept as made is
            // as large as that plate: the icon it replaces may be an icon pack's picture of any size.)
            Bitmap plate = MonoLayer.plate(icon.getWidth());
            Bitmap shape = c.shaped ? plate : null;
            Rect content = c.shaped ? null : plate != null ? IconRender.alphaBounds(plate, 128) : contentOf(own);
            Bitmap out = IconRender.renderColor(ctx, color, icon.getWidth(), c.shaped, content, shape);
            if (c.shaped && LiveConfig.rules().debug && !dumped) {
                dumped = true;
                ModuleMain.log("colour shape: icon " + icon.getWidth() + "x" + icon.getHeight() + " " + icon.getConfig()
                        + ", plate " + (shape == null ? "null" : shape.getWidth() + "x" + shape.getHeight() + " " + shape.getConfig()
                        + " corner alpha " + (shape.getPixel(0, 0) >>> 24) + " centre alpha "
                        + (shape.getPixel(shape.getWidth() / 2, shape.getHeight() / 2) >>> 24)));
                MonoLayer.dump(shape, "colour_shape.png");
                MonoLayer.dump(out, "colour_out.png");
                MonoLayer.dump(own, "colour_own.png");
            }
            if (out == null) return bitmapInfo;
            Object result = withIcon(bitmapInfo, out);
            if (result == null) {
                ModuleMain.log("colour icon not applied for " + cn.flattenToShortString() + ": BitmapInfo can't be rebuilt");
                return bitmapInfo;
            }
            applied.incrementAndGet();
            if (!announced) {
                announced = true;
                ModuleMain.log("colour icons active (" + (result == bitmapInfo ? "in place" : "as rebuilt cache entries") + ")");
            }
            return result;
        } catch (Throwable t) {
            ModuleMain.log("colour icon failed for " + lai.getComponentName() + ": " + t);
            return bitmapInfo;
        }
    }

    /**
     * [info] with [icon] as its picture: itself, or a rebuilt copy where the field can't be written (null: neither). A
     * live entry (ColorOS' clock: ClockBitmapInfo draws its own face and hands, not the picture) always becomes a plain
     * copy, so the picture shows.
     */
    static Object withIcon(Object info, Bitmap icon) throws Exception {
        Class<?> base = baseClass(info.getClass());
        if (base != null && base != info.getClass()) return copyWith(info, icon);
        return Ref.set(info, "icon", icon) ? info : copyWith(info, icon);
    }

    /**
     * A BitmapInfo with [icon] and the original's other state (flags, badge, user, Monet layer and plate), its
     * dominant colour taken again by the launcher's own extractor; null when the class can't be built that way.
     */
    private static Object copyWith(Object info, Bitmap icon) throws Exception {
        Class<?> base = baseClass(info.getClass());
        if (base == null) return null;
        java.lang.reflect.Constructor<?> make = base.getDeclaredConstructor(Bitmap.class, int.class);
        make.setAccessible(true);
        Object copy = make.newInstance(icon, dominantColor(base, icon, Ref.getInt(info, "color", 0)));
        for (String f : new String[]{"flags", "badgeInfo", "mUserHandle", "mMono", "mWhiteShadowLayer"}) {
            Ref.set(copy, f, Ref.get(info, f));
        }
        MonoLayer.carryDegraded(info, copy);
        return copy;
    }

    /** com.android.launcher3.icons.BitmapInfo itself (a subclass, like the clock's, becomes a plain one). */
    private static Class<?> baseClass(Class<?> c) {
        for (; c != null; c = c.getSuperclass()) {
            if (c.getName().equals("com.android.launcher3.icons.BitmapInfo")) return c;
        }
        return null;
    }

    // The launcher's own colour extractor (its class, from inside its process), so the dot and animation colours match.
    @android.annotation.SuppressLint("PrivateApi")
    private static int dominantColor(Class<?> bitmapInfo, Bitmap icon, int fallback) {
        try {
            Class<?> extractor = Class.forName("com.android.launcher3.icons.ColorExtractor", false, bitmapInfo.getClassLoader());
            Object e = extractor.getDeclaredConstructor().newInstance();
            return (Integer) extractor.getMethod("findDominantColorByHue", Bitmap.class).invoke(e, icon);
        } catch (Throwable t) {
            return fallback;
        }
    }

    /**
     * Where the app's own icon is painted in its bitmap (the launcher leaves room for faint shadows around it): a square
     * around the middle of what is painted (icons are square), which may reach past the bitmap's edges.
     */
    static Rect contentOf(Bitmap b) {
        return IconRender.opaqueSquare(b);
    }

    /** What is painted in [b] on its own, see-through where its square ([contentOf]: [c]) reaches past the edges. */
    static Bitmap painted(Bitmap b, Rect c) {
        Bitmap own = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        Bitmap out = Bitmap.createBitmap(c.width(), c.height(), Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(own, -c.left, -c.top, null);
        return out;
    }
}
