// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.concurrent.atomic.AtomicLong;
import moe.shiomi.hometint.core.ColorLook;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Resolver;

/**
 * Colour icons from the libraries the user applied: the launcher's full-colour icon (drawer, search, and the home screen
 * where an app has no Monet icon) is replaced in the cache entry the launcher just built; recents has icons of its own
 * (RecentsIcons). Drawn as the library's author made it, at the size of the app's own icon, or cut to the system's icon
 * shape (chosen per library).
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
            if (c == null) return filled(ctx, lai, bitmapInfo);
            Bitmap icon = (Bitmap) Ref.get(bitmapInfo, "icon");
            Bitmap color = icon == null ? null : c.bitmap(icon.getWidth());
            if (color == null || icon == null || icon.getWidth() != icon.getHeight()) return bitmapInfo;
            Bitmap own = icon.getConfig() == Bitmap.Config.HARDWARE ? icon.copy(Bitmap.Config.ARGB_8888, false) : icon;
            Bitmap plate = MonoLayer.plate(icon.getWidth());
            Bitmap shape = c.shaped ? plate : null;
            Bitmap out = render(ctx, color, icon.getWidth(), c.shaped, plate, plate == null ? contentOf(own) : null);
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
     * With "Fill the icon shape", cache entry [info] of an app without a colour icon whose own icon ColorOS put on a white
     * field: with its plate filling the shape instead. [info] itself for any other, one ColorOS has an icon of its own for
     * included, and where an icon pack is used (PackLayer.applyBitmap).
     */
    private static Object filled(Context ctx, LauncherActivityInfo lai, Object info) throws Exception {
        ComponentName cn = lai.getComponentName();
        if (!LiveConfig.fillShape() || LiveConfig.colorSet(cn.getPackageName(), cn.getClassName()) || PackLayer.active(ctx) != null) return info;
        if (!(Ref.get(info, "icon") instanceof Bitmap icon) || icon.getWidth() != icon.getHeight()) return info;
        Bitmap shape = MonoLayer.plate(icon.getWidth());
        Bitmap own = icon.getConfig() == Bitmap.Config.HARDWARE ? icon.copy(Bitmap.Config.ARGB_8888, false) : icon;
        if (shape == null || own == null || !onField(own, IconRender.alphaBounds(shape, 128))) return info;
        Bitmap art = FilledIcon.ownPlate(Resolver.rawIcon(ctx.getPackageManager(), lai.getActivityInfo()), icon.getWidth());
        Bitmap out = art == null ? null : render(ctx, art, icon.getWidth(), false, shape, null);
        Object result = out == null ? null : withIcon(info, out);
        return result != null ? result : info;
    }

    /** The white ColorOS puts icons with see-through edges on. */
    private static final int FIELD = 0xFFFBFBFB;

    /** Whether all round, between its edge and the picture in the middle, icon [b] in [place] is the white of ColorOS's field. */
    private static boolean onField(Bitmap b, Rect place) {
        float x = place.exactCenterX(), y = place.exactCenterY(), far = Math.min(place.width(), place.height()) * 0.41f;
        for (int i = -4; i <= 4; i++) {
            float along = far * i / 8;
            if (b.getPixel((int) (x + along), (int) (y - far)) != FIELD || b.getPixel((int) (x + along), (int) (y + far)) != FIELD
                    || b.getPixel((int) (x - far), (int) (y + along)) != FIELD || b.getPixel((int) (x + far), (int) (y + along)) != FIELD) return false;
        }
        return true;
    }

    /** A copy of cache entry [info] with the colour icon a library gives activity [cn]; null when none does. */
    static Object copy(Context ctx, ComponentName cn, Object info) throws Exception {
        LiveConfig.ColorIcon c = LiveConfig.colorFor(cn.getPackageName(), cn.getClassName());
        int size = c != null && Ref.get(info, "icon") instanceof Bitmap icon ? icon.getWidth() : 0;
        Bitmap color = size <= 1 ? null : c.bitmap(size);
        Bitmap out = color == null ? null : render(ctx, color, size, c.shaped, MonoLayer.plate(size), null);
        return out == null ? null : copyWith(info, out);
    }

    /**
     * Colour icon [color] at [size], [shaped]: cut to [plate], the one the Monet icons use, so both have the system's shape
     * at the same size. One kept as made is as large as that plate (the icon it replaces may be an icon pack's picture of
     * any size); with "Fill the icon shape" it is cut to it too when it is on a plate of its own, else put on a white one.
     * [content]: the place of one kept as made when there is no plate.
     */
    static Bitmap render(Context ctx, Bitmap color, int size, boolean shaped, Bitmap plate, Rect content) {
        boolean cut = shaped;
        if (!shaped && plate != null && LiveConfig.fillShape()) {
            if (!IconRender.isPlate(color)) return IconRender.fitOnPlate(color, plate);
            cut = true;
        }
        Rect place = cut ? null : plate != null ? IconRender.alphaBounds(plate, 128) : content;
        return IconRender.renderColor(ctx, color, size, cut, place, cut ? plate : null);
    }

    /** The launcher's icon shape in one colour, [size] px a side with the room it keeps around icons; null when it can't be told. */
    static Bitmap iconShape(Context ctx, int size) {
        // (Pixel Launcher and AOSP Launcher3 have an icon shape setting of their own.)
        Bitmap plate = Launcher3Hooks.active() ? Launcher3Hooks.shape(ctx, size) : null;
        if (plate == null) plate = PackLaunchers.plate(size);
        return plate != null ? plate : MonoLayer.plate(size);
    }

    /** That shape without the room, about [size] px a side: for a picture that is put where the room begins (ColorLook). */
    static Bitmap trimmedShape(int size) {
        Context ctx = StatusReport.application();
        Bitmap plate = ctx == null ? null : iconShape(ctx, size);
        return plate == null ? null : ColorLook.trimmed(plate);
    }

    /** Tells the launcher's icon shape as it is now from another one: vivo's has a setting for it. For what is kept cut to it. */
    static int shapeMark() {
        Bitmap b = trimmedShape(64);
        if (b == null) return 0;
        int[] px = new int[b.getWidth() * b.getHeight()];
        b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        return java.util.Arrays.hashCode(px);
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
}
