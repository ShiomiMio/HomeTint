// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntFunction;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Keys;
import moe.shiomi.hometint.core.OwnIcon;
import moe.shiomi.hometint.core.Resolver;

/**
 * Every feature of the icon-pack format on launchers that read only part of it, or none.
 *
 * <ul>
 *   <li>ColorOS / OxygenOS and OriginOS apply the pack chosen in their own settings in the framework, which reads its
 *       items, back plates, mask and scale. Added here: calendars (today's picture), clocks whose hands turn, launchers'
 *       keywords (the default browser, camera… where the pack has no icon of its own for that app), the pack's
 *       monochrome layers as the Monet icons' glyphs, and a redraw when the date or dark mode changes.</li>
 *   <li>Pixel Launcher, AOSP Launcher3 and One UI read no icon packs: the pack chosen in HomeTint (Keys.ICON_PACK)
 *       gives every icon, as a launcher with full support would draw it.</li>
 * </ul>
 * Never throws: everything here runs inside the launcher's icon code.
 */
final class PackLayer {
    private PackLayer() {}

    /** ColorOS' icon style for an icon pack (OplusExtraConfiguration.mUxIconConfig, bits 4–7), as its launcher checks. */
    private static final int OPLUS_STYLE_ICON_PACK = 5;

    /** The launcher's application context, once an icon was loaded. */
    @SuppressLint("StaticFieldLeak")
    private static volatile Context context;
    private static volatile ClassLoader launcherCl;

    /** Drawables made here that are the pack's own icons: drawn as they are (not on the launcher's white plate). */
    private static final Set<Drawable> asIs = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    static void attach(Context ctx, ClassLoader cl) {
        if (ctx != null && context == null) context = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (cl != null) launcherCl = cl;
    }

    /** How this launcher shows a clock. */
    enum Clocks {
        /** Turns the hands of a Launcher3 clock. */
        LIVE,
        /** As a picture, drawn again each minute (PackClocks). */
        PICTURE,
        /** As a picture kept as it is: the pack's own drawing. */
        AS_DRAWN
    }

    static volatile Clocks clocks = Clocks.LIVE;

    /** Drawable [d] (a library's live clock) drawn as made, as pack pictures are. */
    static void drawAsIs(Drawable d) {
        if (d != null) asIs.add(d);
    }

    static boolean drawnAsIs(Drawable d) {
        return d != null && asIs.contains(d);
    }

    /** [again], pack clock [clock] made anew, drawn as that one: as the pack made it, with an outline of its own or not. */
    static Drawable asMade(Drawable clock, Drawable again) {
        if (drawnAsIs(clock)) drawAsIs(again);
        if (ownOutline(clock)) outlined.add(again);
        return again;
    }

    // ------------------------------------------------------------------------------------------------- which pack

    /** Whether this launcher applies an icon pack itself (the framework of ColorOS and OriginOS), in part. */
    static boolean systemReadsPacks() {
        return ModuleMain.oplus() || Keys.VIVO_LAUNCHER.equals(ModuleMain.launcher);
    }

    /** Most parts an icon map is read in (ColorOS takes some hundred entries at a time). */
    private static final int MAX_PARTS = 10_000;

    /**
     * ColorOS reads a pack that was updated or installed again a part at a time, on another thread, while icons are already
     * being looked up: those not reached yet came out as without a pack, and two threads asking at once could
     * leave it at that for good (its "being read" mark stayed). Here such a pack is read whole before the first icon,
     * and its pictures follow dark mode.
     */
    static void readUpdatedPacks(Hooks.Plan plan, ClassLoader cl) {
        Class<?> delegate = Ref.find("android.app.uxicons.OplusIconPackDelegate", cl);
        Class<?> reader = Ref.find("android.app.OplusIconPackUtil", cl);
        Method open = Ref.declared(delegate, "parseIconPack", String.class, android.content.res.Resources.class);
        Method read = Ref.method(reader, "getIconResMapFromXml");
        Method more = Ref.method(reader, "loadResourcesFromXmlParserIfNeeded");
        Method done = Ref.method(reader, "isParsingCompleted");
        Constructor<?> make;
        try {
            make = reader == null ? null : reader.getDeclaredConstructor(String.class, android.content.res.Resources.class);
        } catch (NoSuchMethodException e) {
            make = null;
        }
        if (open == null || read == null || more == null || done == null || make == null) return;
        make.setAccessible(true);
        Constructor<?> maker = make;
        plan.add(open, chain -> {
            Object self = chain.getThisObject();
            Object lock = Ref.get(self, "mXmlParseLock");
            Object current = Ref.get(self, "mIconPackUtil");
            if (lock == null) return chain.proceed();
            // (Those it opened the pack with keep the mode of that time: no pictures for dark mode after a change.)
            Object resources = chain.getArg(1);
            if (current != null && resources != null && Ref.get(current, "mIconPackResource") != resources) Ref.set(current, "mIconPackResource", resources);
            synchronized (lock) {
                if (Ref.get(self, "mIconPackUtil") != null && !Boolean.TRUE.equals(Ref.get(self, "mNeedUpdateIconMap"))) return chain.proceed();
                Object pack;
                try {
                    pack = maker.newInstance(chain.getArg(0), chain.getArg(1));
                    read.invoke(pack);
                    int parts = 0;
                    while (!Boolean.TRUE.equals(done.invoke(pack)) && Ref.get(pack, "mParser") != null) {
                        if (++parts > MAX_PARTS) throw new IllegalStateException("its icon map has no end");
                        more.invoke(pack);
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    ModuleMain.log("icon pack left to the system to read: " + e);
                    return chain.proceed();
                }
                Ref.set(self, "mIconPackUtil", pack);
                Ref.set(self, "mIsParsingXml", false);
                Ref.set(self, "mNeedUpdateIconMap", false);
            }
            return null;
        }, "OplusIconPackDelegate.parseIconPack");
    }

    /** The pack in use on this launcher, or null. */
    static PackSource active(Context ctx) {
        if (ctx == null) return null;
        try {
            String pkg = activePackage(ctx);
            return pkg == null ? null : PackSource.get(ctx, pkg, systemReadsPacks() ? PackSource.Order.ASSETS_FIRST : PackSource.Order.XML_FIRST);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Whether [pkg] is the icon pack chosen for this launcher, installed or not (it was just updated or removed). */
    static boolean isPack(String pkg) {
        Context ctx = context;
        try {
            return ctx != null && pkg != null && pkg.equals(activePackage(ctx));
        } catch (Throwable t) {
            return false;
        }
    }

    private static String activePackage(Context ctx) {
        if (LiveConfig.ownIcons()) return null;
        if (ModuleMain.oplus()) {
            if (oplusIconStyle() != OPLUS_STYLE_ICON_PACK) return null;
            return nonEmpty(Settings.System.getString(ctx.getContentResolver(), "icon_pack_name"));
        }
        if (Keys.VIVO_LAUNCHER.equals(ModuleMain.launcher)) {
            return Keys.vivoPack(Settings.Secure.getString(ctx.getContentResolver(), "third_icon_pack_package"));
        }
        android.content.SharedPreferences p = LiveConfig.prefs();
        return p == null ? null : nonEmpty(p.getString(Keys.ICON_PACK, ""));
    }

    private static String nonEmpty(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }

    /**
     * ColorOS' icon style ((mUxIconConfig >> 4) & 15, 5: an icon pack), -1 when it can't be read; on a framework
     * without it the pack name alone decides (OPLUS_STYLE_ICON_PACK).
     */
    private static int oplusIconStyle() {
        try {
            Object config = android.content.res.Resources.getSystem().getConfiguration();
            Method extra = Ref.method(config.getClass(), "getOplusExtraConfiguration");
            Object x = extra == null ? null : extra.invoke(config);
            if (x == null) return OPLUS_STYLE_ICON_PACK;
            java.lang.reflect.Field f = Ref.field(x.getClass(), "mUxIconConfig");
            if (f == null) return OPLUS_STYLE_ICON_PACK;
            long v = f.getLong(x);
            return v == -1 ? -1 : (int) ((v >> 4) & 15);
        } catch (Throwable t) {
            return OPLUS_STYLE_ICON_PACK;
        }
    }

    // --------------------------------------------------------------------------------------------- icon state part

    /**
     * What app [pkg]'s icon state adds for the pack: the pack and its version (its monochrome layers may be the app's
     * Monet glyph, MonoLayer), dark mode for an app whose icon in it may look different then, and for an app whose icon it
     * gives here the system's colours where its icons are made of them, the day for a calendar and the role icon it has as
     * a default app; "" without a pack.
     */
    static String statePart(String pkg) {
        Context ctx = context;
        if (pkg == null || ctx == null) return "";
        PackSource p = active(ctx);
        if (p == null) return "";
        String s = "-p" + Integer.toHexString(p.stamp.hashCode());
        boolean calendar = p.hasCalendar(pkg);
        String keyword = p.keywordFor(ctx, pkg);
        boolean ours = !systemReadsPacks() || calendar || p.hasClock(ctx, pkg) || keyword != null;
        // (A plate is the same in dark mode.)
        if (!ours && !p.covers(pkg)) return s;
        int look = ours ? p.look(ctx) : 0;
        if (look != 0) s += "c" + Integer.toHexString(look);
        // (One UI keeps pictures for both modes; with Monet icons on, a change of mode would draw every icon again for nothing.)
        boolean apart = MonetPictures.on() && Keys.SAMSUNG_LAUNCHER.equals(ModuleMain.launcher);
        if (!apart && p.hasNight(ctx, pkg)) s += LiveConfig.night ? "N" : "L";
        // (The role icon moves with the default app: the old one's and the new one's icons are drawn again.)
        if (keyword != null) s += "k" + Integer.toHexString(keyword.hashCode());
        return calendar ? s + "d" + Resolver.day() : s;
    }

    /** vivo: whether package [pkg]'s icon comes from here for pack [p] (extras, rest). */
    static boolean gives(Context ctx, PackSource p, String pkg) {
        return p.covers(pkg) || p.hasCalendar(pkg) || p.keywordFor(ctx, pkg) != null || composes(ctx, p);
    }

    /** Whether an icon pack is chosen for this launcher, installed or not. */
    static boolean packChosen() {
        Context ctx = context;
        try {
            return ctx != null && activePackage(ctx) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The pack's keywords' default apps looked up again, when it has keywords (PackSource.checkKeywords). */
    static void checkKeywords() {
        Context ctx = context;
        PackSource p = ctx == null ? null : active(ctx);
        if (p != null && !p.keywords.isEmpty()) p.checkKeywords(ctx);
    }

    /** Whether a pack with calendars is in use (a new day draws them again). */
    static boolean anyCalendars() {
        PackSource p = active(context);
        return p != null && p.hasAnyCalendar();
    }

    /** Whether the pack in use draws package [pkg]'s calendar or clock (the launcher's own live one then stays out). */
    static boolean ownsLiveIcon(String pkg) {
        if (pkg == null) return false;
        Context ctx = context;
        PackSource p = active(ctx);
        return p != null && (p.hasCalendar(pkg) || p.hasClock(ctx, pkg));
    }

    /** Whether a pack is in use (dark mode changes draw its icons again). */
    static boolean inUse() {
        return active(context) != null;
    }

    // -------------------------------------------------------------------------------------------- drawables

    /** The pack's density for icons: the launcher's, a step up (icons are drawn larger than their nominal 48 dp). */
    private static int density(Context ctx) {
        int d = ctx.getResources().getDisplayMetrics().densityDpi;
        return d >= 480 ? 640 : d >= 320 ? 480 : d >= 240 ? 320 : 240;
    }

    /**
     * What a launcher that reads items itself leaves out for [cn]: today's calendar, a clock (live where the launcher can
     * turn its hands: a ClockDrawableWrapper), the keyword icon for a default app; null when none of them applies.
     */
    static Drawable extras(Context ctx, PackSource p, ComponentName cn) {
        int density = density(ctx);
        String name = clocks == Clocks.AS_DRAWN ? null : p.clockFor(ctx, cn);
        PackSource.Clock k = name == null ? null : p.clocks.get(name);
        if (k != null) {
            Drawable clock = clock(p, name, k, density);
            if (clock != null) return clock;
        }
        Drawable cal = p.calendar(cn, Resolver.day(), density);
        if (cal != null) return cal;
        String kw = p.keywordFor(ctx, cn.getPackageName());
        return kw == null ? null : p.drawable(kw, density);
    }

    /**
     * The pack's icon for [cn] on a launcher that reads no packs: as extras, else its item, else [appIcon] on the pack's
     * back plate, cut by its mask, under its picture on top, at its scale; null when the pack has nothing for it.
     */
    static Drawable full(Context ctx, PackSource p, ComponentName cn, Drawable appIcon) {
        Drawable d = extras(ctx, p, cn);
        if (d == null) {
            String item = p.itemFor(cn);
            d = item == null ? null : p.drawable(item, density(ctx));
        }
        if (d == null && appIcon != null) {
            d = composedClock(ctx, p, cn.getPackageName(), appIcon);
            if (d == null) d = composed(ctx, p, cn.getPackageName(), appIcon, false);
        }
        // Pack pictures and pack clocks (live subclasses) are drawn as made: not on a plate, not full bleed on black.
        if (d != null && d.getClass() != AdaptiveIconDrawable.class) asIs.add(d);
        return d;
    }

    /**
     * vivo: what its framework leaves out of the pack for [cn]. Beside extras: the pack's picture (vivo reads a pack's map
     * from its assets only, and keeps the pictures through an update and dark mode), and an app without an icon of its own drawn as the pack says where vivo's
     * way falls short of it (it knows one back plate and no picture on top, and puts round icons and logos on the plate smaller than the shape).
     */
    static Drawable rest(Context ctx, PackSource p, ComponentName cn, Drawable appIcon) {
        Drawable d = extras(ctx, p, cn);
        if (d != null) return d;
        String item = p.itemFor(cn);
        d = item == null ? null : p.drawable(item, density(ctx));
        return d != null || !composes(ctx, p) || appIcon == null ? d : composed(ctx, p, cn.getPackageName(), appIcon, false);
    }

    /** vivo: whether apps without an icon in [p] are drawn here (rest). */
    private static boolean composes(Context ctx, PackSource p) {
        return !p.inAssets || p.upon != null || p.backs.size() > 1 || p.fills(density(ctx));
    }

    /** The monochrome layer of the pack's icon for [cn] (its calendar's today), for Monet icons; null when none. */
    static Drawable mono(Context ctx, ComponentName cn) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null;
        PackSource p = active(ctx);
        if (p == null) return null;
        int density = density(ctx);
        Drawable d = p.calendar(cn, Resolver.day(), density);
        if (d == null) {
            String item = p.itemFor(cn);
            if (item == null) item = p.keywordFor(ctx, cn.getPackageName());
            d = item == null ? null : p.drawable(item, density);
        }
        Drawable m = d instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) d).getMonochrome() : null;
        return m == null ? null : m.mutate();
    }

    /** Whether the pack says how to draw an app it has no icon for. */
    private static boolean hasPlate(PackSource p) {
        return !p.backs.isEmpty() || p.mask != null || p.upon != null || p.scale != 1f;
    }

    /** Live clocks with an outline of their own, not the launcher's icon shape (composedClock). */
    private static final Set<Drawable> outlined = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** Live clock [clock] (its face in its background, LibraryLive.faceToBack) is drawn in its own outline. */
    static void keepOutline(Drawable clock) {
        outlined.add(clock);
    }

    static boolean ownOutline(Drawable clock) {
        return outlined.contains(clock);
    }

    /**
     * Launcher3's live clock [icon] (an app's own) as composed draws an app's icon, still turning: that picture of its
     * face as the background, drawn with its own outline (ownOutline), under the hands at the pack's scale. Null for any
     * other icon.
     */
    private static Drawable composedClock(Context ctx, PackSource p, String pkg, Drawable icon) {
        LibraryLive.Face face = hasPlate(p) ? LibraryLive.ownFace(icon) : null;
        if (face == null) return null;
        int under = face.layers.size();
        for (int hand : new int[]{face.hour, face.minute, face.second}) if (hand >= 0) under = Math.min(under, hand);
        if (under == face.layers.size()) return null;
        Drawable plate = composed(ctx, p, pkg, new AdaptiveIconDrawable(face.back, stacked(face.layers.subList(0, under).toArray(new Drawable[0]))), true);
        if (plate == null) return null;
        face.back = new InsetDrawable(plate, Launcher3Hooks.OUTSIDE);
        face.layers.subList(0, under).clear();
        float shown = OwnIcon.shown(p.hole(density(ctx)), p.scale);
        face.layers.replaceAll(l -> new InsetDrawable(l, (1 - shown) / 2));
        if (face.hour >= 0) face.hour -= under;
        if (face.minute >= 0) face.minute -= under;
        if (face.second >= 0) face.second -= under;
        Drawable clock = LibraryLive.make(pkg, face, null, false);
        if (clock != null) outlined.add(clock);
        return clock;
    }

    /** The pack's back plate for package [pkg]: the same one every time, as HomeTint's own pack page shows it. */
    private static Bitmap back(PackSource p, String pkg, int density, int size) {
        return p.backs.isEmpty() ? null : p.picture(p.backs.get(Math.floorMod(pkg.hashCode(), p.backs.size())), density, size);
    }

    /** What the pack draws package [pkg]'s own icon in, when it means it to fill its shape; else null. */
    private static OwnIcon.Frame frame(Context ctx, PackSource p, String pkg) {
        int density = density(ctx), size = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
        return p.fills(density) ? OwnIcon.Frame.of(back(p, pkg, density, size), p.picture(p.mask, density, size), p.picture(p.upon, density, size), p.scale) : null;
    }

    /**
     * An app the pack has no icon for, drawn as the pack says (ADW's iconback, iconmask, iconupon and scale): filling the
     * pack's shape where it means it to (OwnIcon). [live]: the face of a clock whose hands come over it.
     */
    private static Drawable composed(Context ctx, PackSource p, String pkg, Drawable icon, boolean live) {
        if (!hasPlate(p)) return null;
        try {
            int size = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
            int density = density(ctx);
            Bitmap back = back(p, pkg, density, size);
            Drawable own = icon.getConstantState() != null ? icon.getConstantState().newDrawable().mutate() : icon;
            OwnIcon.Frame frame = frame(ctx, p, pkg);
            if (frame != null) return new BitmapDrawable(ctx.getResources(), OwnIcon.draw(own, frame, live));
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            if (back != null) canvas.drawBitmap(back, 0f, 0f, null);
            // The app's icon on a layer of its own, so the mask cuts it alone, not the back plate.
            Bitmap layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas lc = new Canvas(layer);
            int side = Math.max(1, Math.round(size * p.scale));
            int at = (size - side) / 2;
            own.setBounds(at, at, at + side, at + side);
            own.draw(lc);
            Bitmap mb = p.picture(p.mask, density, size);
            if (mb != null) {
                Paint cut = new Paint();
                cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
                lc.drawBitmap(mb, 0f, 0f, cut);
                mb.recycle();
            }
            canvas.drawBitmap(layer, 0f, 0f, null);
            layer.recycle();
            Bitmap upon = p.picture(p.upon, density, size);
            if (upon != null) canvas.drawBitmap(upon, 0f, 0f, null);
            return new BitmapDrawable(ctx.getResources(), out);
        } catch (Throwable t) {
            ModuleMain.log("pack back plate failed for " + pkg + ": " + t);
            return null;
        }
    }

    // ------------------------------------------------------------------------------- launchers' cached bitmaps

    /**
     * ColorOS / OriginOS: the launcher's cache entry [info] for [lai] with what its framework left out of the pack (see
     * extras): a clock becomes the launcher's own live clock entry, a calendar or keyword picture is drawn where the
     * framework draws the pack's other pictures (packBox), and so is an app the pack has no icon for whose own one would
     * leave the plate around it. [info] itself when nothing applies.
     */
    static Object applyBitmap(Context ctx, android.content.pm.LauncherActivityInfo lai, Object info) {
        try {
            attach(ctx, null);
            PackSource p = active(ctx);
            if (p == null || info == null) return info;
            ComponentName cn = lai.getComponentName();
            Drawable d = extras(ctx, p, cn);
            if (d == null) d = shortOfPlate(ctx, p, lai);
            if (d == null) return info;
            Bitmap icon = (Bitmap) Ref.get(info, "icon");
            if (icon == null || icon.getWidth() != icon.getHeight()) return info;
            if (d instanceof AdaptiveIconDrawable && d.getClass() != AdaptiveIconDrawable.class) {
                // A live clock: the launcher's own icon factory makes its entry (ClockBitmapInfo, never stored).
                Object live = launcherBitmap(ctx, d);
                if (live != null) {
                    fit(live, (AdaptiveIconDrawable) d, packBox(ctx, icon.getWidth()), null);
                    carry(info, live);
                    // The app's Monet icon as on its old entry, turning where it is the pack's own.
                    MonoLayer.attach(ctx, lai, live);
                    float glyph = MonoLayer.packMonoScale(ctx, lai);
                    if (glyph > 0) theme(live, LibraryLive.monet(d, glyph * clockGlyphScale(ctx, live)));
                    return live;
                }
            }
            int size = icon.getWidth();
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(packBox(ctx, size));
            d.draw(new Canvas(out));
            Object r = ColorLayer.withIcon(info, out);
            return r != null ? r : info;
        } catch (Throwable t) {
            ModuleMain.log("pack extras failed for " + lai.getComponentName() + ": " + t);
            return info;
        }
    }

    /**
     * App [lai]'s own icon as the pack draws it (composed), where the framework, which knows the scale alone, leaves the
     * pack's plate around it or puts one of its own behind it; null for any other app.
     */
    private static Drawable shortOfPlate(Context ctx, PackSource p, android.content.pm.LauncherActivityInfo lai) {
        int density = density(ctx);
        ComponentName cn = lai.getComponentName();
        android.content.pm.ActivityInfo app = lai.getActivityInfo();
        if (p.itemFor(cn) != null || !p.fills(density) || Resolver.dayIconsArray(ctx.getPackageManager(), app) != 0) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && app.isArchived) return null;
        Drawable raw = Resolver.rawIcon(ctx.getPackageManager(), app);
        OwnIcon.Frame frame = raw == null ? null : frame(ctx, p, cn.getPackageName());
        return frame != null && (!OwnIcon.covers(p.hole(density), p.scale) || OwnIcon.fallsShort(raw, frame)) ? composed(ctx, p, cn.getPackageName(), raw, false) : null;
    }

    /**
     * ColorOS: where its framework paints an icon pack's picture in an icon of [size] px: the user's icon size within
     * the largest one, and the foreground size within that (OplusUXIconLoaderImpl.buildAdaptiveIconDrawableForIconPack,
     * AdaptiveIconDrawableExtImpl.updateBounds). The whole icon where that can't be read.
     */
    static Rect packBox(Context ctx, int size) {
        float scale = 1f;
        try {
            Class<?> loader = Ref.find("android.app.OplusUXIconLoaderImpl", launcherCl);
            Class<?> screen = Ref.find("com.oplus.util.UxScreenUtil", launcherCl);
            Method most = screen == null ? null : Ref.method(screen, "getMaxIconSize", Resources.class);
            Object config = loader == null ? null : Ref.call(Ref.callStatic(loader, "getLoader"), "getIconConfig");
            if (config != null && most != null) {
                // (The config's sizes are hundredths of a dp.)
                float max = 100f * (Integer) most.invoke(null, ctx.getResources()) / ctx.getResources().getDisplayMetrics().density;
                float s = (Integer) Ref.call(config, "getIconSize") / max * ((Integer) Ref.call(config, "getForegroundSize") / max);
                if (s > 0.3f && s <= 1.01f) scale = Math.min(s, 1f);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("icon size not read: " + e);
        }
        int side = Math.min(size, (int) Math.ceil(size * scale));
        int at = (size - side) / 2;
        return new Rect(at, at, at + side, at + side);
    }

    /**
     * ColorOS: live clock entry [live] of [d] (launcherBitmap) as large as the icons around it: the launcher's icon
     * factory keeps an edge free around an adaptive icon, which ColorOS's own icons don't have. Its face goes to [box],
     * cut to [shape] (an alpha picture of the icon's size) when given; one with an outline of its own isn't cut.
     */
    static void fit(Object live, AdaptiveIconDrawable d, Rect box, Bitmap shape) {
        Bitmap icon = (Bitmap) Ref.get(live, "icon");
        Bitmap old = (Bitmap) Ref.get(live, "mFlattenedBackground");
        Drawable back = d.getBackground();
        if (icon == null || old == null || back == null || back.getConstantState() == null) return;
        int size = icon.getWidth();
        Bitmap face = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(face);
        // (At the origin: an adaptive icon's shape is measured from there. Its background alone: the whole icon is black
        // where that is clear. A pixel larger all round: a picture inset to the visible part ends a pixel short of it on
        // the right and at the bottom, where its place is rounded.)
        Bitmap fill = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888);
        AdaptiveIconDrawable b = new AdaptiveIconDrawable(back.getConstantState().newDrawable().mutate(), new ColorDrawable(0));
        b.setBounds(0, 0, box.width() + 2, box.height() + 2);
        Canvas larger = new Canvas(fill);
        larger.translate(-1, -1);
        b.getBackground().draw(larger);
        b.setBounds(0, 0, box.width(), box.height());
        if (ownOutline(d)) {
            c.drawBitmap(fill, box.left, box.top, null);
        } else if (shape == null) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new BitmapShader(fill, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            c.translate(box.left, box.top);
            c.drawPath(b.getIconMask(), p);
        } else {
            // (The shape first, as IconRender.cutToShape: an alpha picture drawn with DST_IN cuts nothing.)
            IconRender.drawAt(c, shape, 0, 0, null);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            c.drawBitmap(fill, box.left, box.top, p);
        }
        fill.recycle();
        // Both or neither: the face and its hands are of one size.
        float offset = box.left / (float) size;
        Object before = Ref.get(live, "boundsOffset");
        if (Ref.set(live, "boundsOffset", offset) && !Ref.set(live, "mFlattenedBackground", face)) Ref.set(live, "boundsOffset", before);
    }

    /** ColorOS: whether cache entry [info] is a live clock's (ClockBitmapInfo). */
    static boolean isClockEntry(Object info) {
        return Ref.get(info, "animInfo") != null;
    }

    /** ColorOS: cache entry [from]'s badge, user and flags on [to]. */
    static void carry(Object from, Object to) {
        for (String f : new String[]{"flags", "badgeInfo", "mUserHandle"}) Ref.set(to, f, Ref.get(from, f));
    }

    /**
     * ColorOS: live clock entry [entry] shows [live]'s monochrome layers, turning, as its Monet icon, on the plate every
     * Monet icon is on (the launcher's factory leaves them out: ColorOS never turns its own themed icons on).
     */
    static void theme(Object entry, Drawable live) {
        Object theme = live == null ? null : Ref.get(live, "mThemeInfo");
        Object icon = Ref.get(entry, "icon");
        Bitmap plate = theme != null && icon instanceof Bitmap b ? MonoLayer.plate(b.getWidth()) : null;
        if (plate != null && Ref.set(entry, "themeBackground", plate)) Ref.set(entry, "themeData", theme);
    }

    /** ColorOS: the size a clock's Monet layers need to be as large as other Monet glyphs (the framework draws those smaller). */
    static float clockGlyphScale(Context ctx, Object entry) {
        Object icon = Ref.get(entry, "icon");
        Object offset = Ref.get(entry, "boundsOffset");
        if (!(icon instanceof Bitmap) || !(offset instanceof Float)) return 1f;
        float glyph = IconRender.measureGlyphScale(ctx, ((Bitmap) icon).getWidth());
        return glyph <= 0f ? 1f : glyph / (1f - 2f * (Float) offset);
    }

    /** Plain entries for clock entries whose Monet icon doesn't turn (monoEntry). */
    private static final Map<Object, Object> stills = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * ColorOS: the entry to draw where clock [entry] is to show as a Monet icon: itself when it has Monet layers, else a
     * plain one with the app's Monet icon (a clock entry without them would show its colours); null when it has neither.
     */
    static Object monoEntry(Object entry) {
        if (Ref.get(entry, "themeData") != null) return entry;
        if (Ref.get(entry, "mMono") == null) return null;
        Object still = stills.get(entry);
        if (still == null) {
            try {
                still = ColorLayer.withIcon(entry, (Bitmap) Ref.get(entry, "icon"));
            } catch (Exception e) {
                ModuleMain.log("clock's Monet icon left out: " + e);
            }
            if (still != null) stills.put(entry, still);
        }
        return still;
    }

    /** The launcher's cache entry for drawable [d], made by its own icon factory (LauncherIcons); null when it can't. */
    static Object launcherBitmap(Context ctx, Drawable d) {
        Object factory = null;
        try {
            Class<?> icons = Ref.find("com.android.launcher3.icons.LauncherIcons", launcherCl);
            Method obtain = icons == null ? null : Ref.method(icons, "obtain", Context.class);
            factory = obtain == null ? null : obtain.invoke(null, ctx);
            Method make = factory == null ? null : Ref.method(factory.getClass(), "createBadgedIconBitmap", Drawable.class);
            return make == null ? null : make.invoke(factory, d);
        } catch (Throwable t) {
            ModuleMain.log("pack clock entry failed: " + t);
            return null;
        } finally {
            if (factory != null) {
                try {
                    Method recycle = Ref.method(factory.getClass(), "recycle");
                    if (recycle != null) recycle.invoke(factory);
                    else Ref.call(factory, "close");
                } catch (Throwable ignored) {
                    // nothing held
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ clocks

    private static volatile Method clockFactory;
    private static volatile boolean clockFactoryLooked;

    /**
     * Launcher3's own live clock (ClockDrawableWrapper, which turns the hands of an adaptive icon's foreground layers by
     * level) for the pack's clock drawable [name]; null where the launcher has none or the drawable doesn't fit.
     */
    private static Drawable clock(PackSource p, String name, PackSource.Clock k, int density) {
        int id = p.id(name);
        if (id == 0) return null;
        if (clocks == Clocks.PICTURE) {
            // (Its face is the same each minute.)
            Ready face = ready.computeIfAbsent(p.stamp + "/" + name + "/" + density + (LiveConfig.night ? "N" : "L"), key -> {
                Drawable d = p.drawable(id, density);
                AdaptiveIconDrawable own = ownFace(p, d);
                return new Ready(own != null ? own : adaptiveClock(d, k), k, own != null);
            });
            return atNow(face);
        }
        AdaptiveIconDrawable own = ownFace(p, p.drawable(id, density));
        if (own != null) {
            Drawable clock = ownClock(name, own, k);
            if (clock != null) return clock;
        }
        return liveClock(name, id, res -> adaptiveClock(p.drawable(res, density), k), k);
    }

    /**
     * Clock [d] of [p] where it has an outline of its own, as the pack's other icons there (no part of an icon cut to the
     * launcher's shape), as layers with nothing behind them: a layer list drawn to the icon's edges, or a clock of a
     * HomeTint pack made to show uncut, without the colour put behind it for launchers that cut it
     * (IconPackBuild.clockIcon). Null for any other.
     */
    private static AdaptiveIconDrawable ownFace(PackSource p, Drawable d) {
        if (d instanceof LayerDrawable flat) return onLayers(flat);
        if (!p.open || !(d instanceof AdaptiveIconDrawable a) || !(a.getForeground() instanceof LayerDrawable fg)) return null;
        Drawable back = a.getBackground();
        if (back instanceof ColorDrawable) {
            back = new ColorDrawable(0);
        } else if (back instanceof LayerDrawable l && l.getNumberOfLayers() > 1 && l.getDrawable(0) instanceof ColorDrawable) {
            back = l.mutate();
            ((LayerDrawable) back).setDrawable(0, new ColorDrawable(0));
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && a.getMonochrome() != null
                ? new AdaptiveIconDrawable(back, fg, a.getMonochrome()) : new AdaptiveIconDrawable(back, fg);
    }

    /**
     * Clock [src] (ownFace) as Launcher3's live clock in its own outline; null when it can't be one. (The layers under its
     * hands go to its background, which that outline is drawn from; each hand stays at its place among the layers, the
     * one its monochrome layer has it at.)
     */
    private static Drawable ownClock(String name, AdaptiveIconDrawable src, PackSource.Clock k) {
        LayerDrawable fg = (LayerDrawable) src.getForeground();
        LibraryLive.Face f = new LibraryLive.Face();
        int hand = fg.getNumberOfLayers();
        for (int i : new int[]{k.hourLayer, k.minuteLayer, k.secondLayer}) if (i >= 0) hand = Math.min(hand, i);
        java.util.ArrayList<Drawable> under = new java.util.ArrayList<>();
        if (src.getBackground() != null) under.add(src.getBackground());
        for (int i = 0; i < fg.getNumberOfLayers(); i++) {
            Drawable l = fg.getDrawable(i) == null ? new ColorDrawable(0) : fg.getDrawable(i);
            boolean face = hand < fg.getNumberOfLayers() && i < hand;
            if (face) under.add(l);
            f.layers.add(face ? new ColorDrawable(0) : l);
        }
        f.back = stacked(under.toArray(new Drawable[0]));
        f.hour = k.hourLayer;
        f.minute = k.minuteLayer;
        f.second = k.secondLayer;
        f.defaultHour = k.hour;
        f.defaultMinute = k.minute;
        f.defaultSecond = k.second;
        Drawable mono = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? src.getMonochrome() : null;
        Drawable clock = LibraryLive.make(name, f, mono, false);
        if (clock != null) keepOutline(clock);
        return clock;
    }

    /** A clock drawn as a picture: its layers, its hands among them, and whether it is in its own outline whatever it is (else see atNow). */
    record Ready(Drawable layers, PackSource.Clock hands, boolean own) {}

    /** The clocks drawn as pictures (Clocks.PICTURE), ready to have their hands turned, by what they are made of. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Ready> ready = new java.util.concurrent.ConcurrentHashMap<>();

    /** The packs, the configuration or the libraries' files are read again: so are the clocks. */
    static void forgetClocks() {
        ready.clear();
    }

    /** The clock known as [key], made by [make] the first time, as a picture at the time; null when it can't be made. */
    static Drawable pictureClock(String key, java.util.function.Supplier<Ready> make) {
        if (clocks != Clocks.PICTURE) return null;
        Ready r = ready.get(key);
        if (r == null) {
            r = make.get();
            if (r == null) return null;
            ready.put(key, r);
        }
        return atNow(r);
    }

    /**
     * Launcher3's own live clock for the clock drawable [load] gives for [id] (an adaptive icon whose foreground layers
     * [k]'s hands are; a monochrome layer list's same layers turn too, for themed icons); null where the launcher has
     * none or the drawable doesn't fit. [name] is for the log.
     */
    static Drawable liveClock(String name, int id, IntFunction<Drawable> load, PackSource.Clock k) {
        if (clocks != Clocks.LIVE) return clocks == Clocks.PICTURE ? atNow(new Ready(load.apply(id), k, false)) : null;
        IntFunction<Drawable> ready = i -> {
            Drawable face = load.apply(i);
            return face instanceof AdaptiveIconDrawable a ? turnable(a, k) : face;
        };
        Method make = clockFactory();
        if (make == null) return clockByParts(name, ready.apply(id), k);
        try {
            // The clock app meta-data keys (the launcher's, not classes in it).
            String key = "com.android.launcher3.";
            Bundle b = new Bundle();
            b.putInt(key + "LEVEL_PER_TICK_ICON_ROUND", id);
            b.putInt(key + "HOUR_LAYER_INDEX", k.hourLayer);
            b.putInt(key + "MINUTE_LAYER_INDEX", k.minuteLayer);
            b.putInt(key + "SECOND_LAYER_INDEX", k.secondLayer);
            b.putInt(key + "DEFAULT_HOUR", k.hour);
            b.putInt(key + "DEFAULT_MINUTE", k.minute);
            b.putInt(key + "DEFAULT_SECOND", k.second);
            Class<?>[] params = make.getParameterTypes();
            Object d = params.length == 3 ? make.invoke(null, Build.VERSION.SDK_INT, b, ready) : make.invoke(null, b, ready);
            return d instanceof Drawable ? (Drawable) d : null;
        } catch (Throwable t) {
            ModuleMain.log("pack clock " + name + " not live: " + (t.getCause() != null ? t.getCause() : t));
            return null;
        }
    }

    /**
     * Clock [face] as a picture at the time: its hands turned as Launcher3 turns them, without the second hand (it would
     * stand still); null when it isn't one Launcher3 would turn.
     */
    private static Drawable atNow(Ready face) {
        Context ctx = context;
        if (ctx == null || !(face.layers() instanceof AdaptiveIconDrawable a) || !(a.getForeground() instanceof LayerDrawable fg)) return null;
        // (Kept from one minute to the next, and asked for by several threads.)
        synchronized (a) {
            return atNow(ctx, a, fg, face.own(), face.hands());
        }
    }

    private static Drawable atNow(Context ctx, AdaptiveIconDrawable a, LayerDrawable fg, boolean own, PackSource.Clock k) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        int hour = now.get(java.util.Calendar.HOUR);
        int minute = now.get(java.util.Calendar.MINUTE);
        turn(fg, k.hourLayer, Math.floorMod(hour - k.hour, 12) * 60 + minute);
        turn(fg, k.minuteLayer, hour * 60 + Math.floorMod(minute - k.minute, 60));
        if (k.secondLayer >= 0 && k.secondLayer < fg.getNumberOfLayers()) fg.setDrawable(k.secondLayer, null);
        int size = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
        Bitmap picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(picture);
        for (Drawable l : new Drawable[]{a.getBackground(), fg}) {
            if (l == null) continue;
            l.setBounds(0, 0, size, size);
            l.draw(canvas);
        }
        // One with see-through room in it (a clock's own outline) stays the picture it is, as the pack's others: an
        // adaptive icon draws itself on black.
        int edge = Math.round(size * Launcher3Hooks.OUTSIDE);
        int side = size - 2 * edge;
        for (int i = 0; i < 256; i++) {
            if (own || Color.alpha(picture.getPixel(edge + (i % 16 * 2 + 1) * side / 32, edge + (i / 16 * 2 + 1) * side / 32)) < 255) {
                return new BitmapDrawable(ctx.getResources(), Bitmap.createBitmap(picture, edge, edge, side, side));
            }
        }
        return new AdaptiveIconDrawable(new ColorDrawable(0), new BitmapDrawable(ctx.getResources(), picture));
    }

    private static void turn(LayerDrawable fg, int layer, int level) {
        Drawable hand = layer >= 0 && layer < fg.getNumberOfLayers() ? fg.getDrawable(layer) : null;
        if (hand != null) hand.setLevel(level);
    }

    /**
     * [d] as Launcher3's clock takes it: an adaptive icon whose foreground is a layer list. A pack's plain layer list
     * (Nova's format, drawn to the icon's edges) becomes the foreground, each layer inset to the visible part (levels
     * reach the hands through the insets), over a clear background.
     */
    private static Drawable adaptiveClock(Drawable d, PackSource.Clock k) {
        if (d instanceof AdaptiveIconDrawable) return filled((AdaptiveIconDrawable) d, k);
        return d instanceof LayerDrawable flat ? filled(onLayers(flat), k) : d;
    }

    /** Layer list [src], drawn to the icon's edges, as the layers of an adaptive icon over nothing. */
    private static AdaptiveIconDrawable onLayers(LayerDrawable src) {
        Drawable[] layers = new Drawable[src.getNumberOfLayers()];
        for (int i = 0; i < layers.length; i++) {
            Drawable l = src.getDrawable(i);
            layers[i] = l == null ? new ColorDrawable(0) : new InsetDrawable(l, Launcher3Hooks.OUTSIDE);
        }
        return new AdaptiveIconDrawable(new ColorDrawable(0), stacked(layers));
    }

    /**
     * [layers] as a layer list, each over the whole of it. (A list's default nests them: an inset one, whose insets count
     * as its padding, makes the ones after it smaller.)
     */
    static LayerDrawable stacked(Drawable... layers) {
        LayerDrawable l = new LayerDrawable(layers);
        l.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
        return l;
    }

    /**
     * Clock [a] with a monochrome layer the launcher can turn: a layer list with the layers of [k]'s hands (Launcher3 of
     * Android 13 to 16 takes any other one for such a list, and stops). A still one goes on a layer no hand is at.
     * The second hand, which the launcher takes out of the face, goes from here too.
     */
    static AdaptiveIconDrawable turnable(AdaptiveIconDrawable a, PackSource.Clock k) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return a;
        Drawable mono = a.getMonochrome();
        if (mono == null) return a;
        int hands = Math.max(k.hourLayer, k.minuteLayer) + 1;
        if (mono instanceof LayerDrawable l && l.getNumberOfLayers() >= hands) {
            if (k.secondLayer >= 0 && k.secondLayer < l.getNumberOfLayers()) {
                ((LayerDrawable) l.mutate()).setDrawable(k.secondLayer, new ColorDrawable(0));
            }
            return a;
        }
        Drawable[] slots = new Drawable[hands + 1];
        for (int i = 0; i < hands; i++) slots[i] = new ColorDrawable(0);
        slots[hands] = mono;
        return new AdaptiveIconDrawable(a.getBackground(), a.getForeground(), stacked(slots));
    }

    /** Largest enlargement of a clock face (a face a third of the icon is left as it is: drawn so on purpose). */
    private static final float MAX_FILL = 1.5f;
    /**
     * How far the face's opaque part is taken past the icon's edge, so the launcher's shape cuts it all round (its
     * soft rim and the shape's anti-aliased edge otherwise leave flat sides inside a round shape).
     */
    private static final float FILL_OVERSHOOT = 1.04f;

    /**
     * Clock [a] with its face filling the icon, as Launcher3 fills the icon with any other picture before cutting it to
     * its shape: a face drawn as a whole picture (its own outline, clear around it, as a pack made from a theme's
     * picture has it) is otherwise cut nowhere and shows its own outline, unlike the icons around it. The face is what
     * the background and the layers other than [k]'s hands draw; every layer is enlarged alike, so the hands keep
     * their place on it. Room a round face leaves in the corners takes the colour along its edge, as behind any other
     * picture cut to the shape (IconRender.cutToShape). [a] itself where its face already fills the icon or can't be
     * measured.
     */
    static AdaptiveIconDrawable filled(AdaptiveIconDrawable a, PackSource.Clock k) {
        if (!(a.getForeground() instanceof LayerDrawable)) return a;
        LayerDrawable fg = (LayerDrawable) a.getForeground();
        int size = 216;
        Bitmap face = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(face);
            Drawable back = a.getBackground();
            if (back != null && back.getConstantState() != null) {
                Drawable b = back.getConstantState().newDrawable();
                b.setBounds(0, 0, size, size);
                b.draw(c);
            }
            for (int i = 0; i < fg.getNumberOfLayers(); i++) {
                Drawable l = fg.getDrawable(i);
                if (l == null || i == k.hourLayer || i == k.minuteLayer || i == k.secondLayer || l.getConstantState() == null) continue;
                Drawable m = l.getConstantState().newDrawable();
                m.setBounds(0, 0, size, size);
                m.draw(c);
            }
            // Farthest drawn point from the middle, side by side, within the part of the layers shown as the icon.
            float shown = size / (1 + 2 * AdaptiveIconDrawable.getExtraInsetFraction());
            int lo = Math.round((size - shown) / 2), hi = size - lo;
            int[] px = new int[size * size];
            face.getPixels(px, 0, size, 0, 0, size, size);
            int left = hi, top = hi, right = lo - 1, bottom = lo - 1;
            for (int y = lo; y < hi; y++) for (int x = lo; x < hi; x++) {
                // (The opaque face: its soft rim is not what fills the shape.)
                if ((px[y * size + x] >>> 24) < 250) continue;
                if (x < left) left = x;
                if (x > right) right = x;
                if (y < top) top = y;
                if (y > bottom) bottom = y;
            }
            if (right < left || bottom < top) return a;
            float mid = size / 2f;
            float reach = Math.max(Math.max(mid - left, right + 1 - mid), Math.max(mid - top, bottom + 1 - mid));
            float fill = (shown / 2) / reach;
            if (fill * FILL_OVERSHOOT > MAX_FILL) return a;
            boolean open = false;
            for (int y = top; y <= bottom && !open; y++) for (int x = left; x <= right && !open; x++) open = (px[y * size + x] >>> 24) < 250;
            boolean corners = open && IconRender.isPlate(face);
            // (A face already filling the icon is a full-bleed one: left as it is. One with an outline of its own is taken
            // to the edge, not past it.)
            float scale = fill < 1.005f ? 1f : open && !corners ? fill : fill * FILL_OVERSHOOT;
            if (scale == 1f && !corners) return a;
            float grow = (1 - scale) / 2;
            Drawable[] layers = new Drawable[fg.getNumberOfLayers()];
            for (int i = 0; i < layers.length; i++) {
                Drawable l = fg.getDrawable(i);
                layers[i] = l == null ? null : new InsetDrawable(l, grow);
            }
            LayerDrawable big = stacked(layers);
            Drawable b = back == null ? null : new InsetDrawable(back, grow);
            if (corners) {
                int color = IconRender.edgeColor(face, new android.graphics.Rect(left, top, right + 1, bottom + 1));
                Drawable edge = new InsetDrawable(new BitmapDrawable(null, IconRender.behind(face, color)), grow);
                b = b == null ? edge : stacked(edge, b);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && a.getMonochrome() != null) {
                return new AdaptiveIconDrawable(b, big, a.getMonochrome());
            }
            return new AdaptiveIconDrawable(b, big);
        } catch (RuntimeException e) {
            return a;
        } finally {
            face.recycle();
        }
    }

    private static volatile Constructor<?> clockInfo;
    private static volatile boolean clockPartsLooked;

    /**
     * Launcher3 of Android 17, which builds its clock only from the clock app's own meta-data (loadClockDrawableUnsafe)
     * and has no constructor left for it: the ClockDrawableWrapper made as that loader makes it, from clock drawable
     * [d] with [k]'s layers and default time (an AdaptiveIconDrawable built as the wrapper, its
     * ClockAnimationInfo set; seconds left out, as the launcher leaves them out). Null where the parts aren't there.
     */
    private static Drawable clockByParts(String name, Drawable d, PackSource.Clock k) {
        Class<?> wrapper = Ref.find("com.android.launcher3.icons.ClockDrawableWrapper", launcherCl);
        Constructor<?> make = clockInfo(wrapper);
        ModuleMain x = ModuleMain.self;
        if (make == null || x == null) return null;
        try {
            if (!(d instanceof AdaptiveIconDrawable)) return null;
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d.mutate();
            if (!(a.getForeground() instanceof LayerDrawable)) return null;
            LayerDrawable fg = (LayerDrawable) a.getForeground();
            int n = fg.getNumberOfLayers();
            int hour = k.hourLayer >= 0 && k.hourLayer < n ? k.hourLayer : -1;
            int minute = k.minuteLayer >= 0 && k.minuteLayer < n ? k.minuteLayer : -1;
            Object[] args = new Object[make.getParameterCount()];
            Object[] given = {hour, minute, -1, k.hour, k.minute, k.second, a.getConstantState()};
            System.arraycopy(given, 0, args, 0, given.length);
            Class<?>[] t = make.getParameterTypes();
            for (int i = given.length; i < args.length; i++) args[i] = t[i] == int.class ? 0 : null;
            Object info = make.newInstance(args);
            if (k.secondLayer >= 0 && k.secondLayer < n) fg.setDrawable(k.secondLayer, null);
            Method apply = Ref.method(info.getClass(), "applyTime", java.util.Calendar.class, LayerDrawable.class);
            if (apply != null) apply.invoke(info, java.util.Calendar.getInstance(), fg);
            Constructor<AdaptiveIconDrawable> base = AdaptiveIconDrawable.class.getConstructor(Drawable.class, Drawable.class);
            Object w = x.getInvoker(base).newInstanceSpecial(wrapper, a.getBackground(), fg);
            if (!Ref.set(w, "animationInfo", info) && !Ref.set(w, "mAnimationInfo", info)) return null;
            return (Drawable) w;
        } catch (Throwable t) {
            ModuleMain.log("pack clock " + name + " not live: " + (t.getCause() != null ? t.getCause() : t));
            return null;
        }
    }

    /** ClockAnimationInfo's constructor (hour, minute, second layer, default hour, minute, second, base state, …). */
    private static Constructor<?> clockInfo(Class<?> wrapper) {
        if (clockPartsLooked) return clockInfo;
        Constructor<?> found = null;
        Class<?> c = wrapper == null ? null : Ref.find(wrapper.getName() + "$ClockAnimationInfo", launcherCl);
        for (Constructor<?> m : constructors(c)) {
            Class<?>[] t = m.getParameterTypes();
            boolean fits = t.length >= 7 && t[6] == Drawable.ConstantState.class;
            for (int i = 0; fits && i < 6; i++) fits = t[i] == int.class;
            if (fits) {
                m.setAccessible(true);
                found = m;
                break;
            }
        }
        clockInfo = found;
        clockPartsLooked = true;
        if (found == null) ModuleMain.log("launcher has no live clock: pack clocks show as drawn");
        return found;
    }

    /** The constructors [c] declares; none when it is null or can't be listed (Ref.methods). */
    private static Constructor<?>[] constructors(Class<?> c) {
        try {
            return c == null ? new Constructor<?>[0] : c.getDeclaredConstructors();
        } catch (LinkageError | RuntimeException e) {
            return new Constructor<?>[0];
        }
    }

    /** ClockDrawableWrapper's factory: forExtras(Bundle, IntFunction) (Android 14 on), forMeta(int, Bundle, IntFunction) before. */
    private static Method clockFactory() {
        if (clockFactoryLooked) return clockFactory;
        Class<?> c = Ref.find("com.android.launcher3.icons.ClockDrawableWrapper", launcherCl);
        Method found = null;
        for (Method m : Ref.methods(c)) {
            if (!Modifier.isStatic(m.getModifiers()) || !c.isAssignableFrom(m.getReturnType())) continue;
            Class<?>[] t = m.getParameterTypes();
            boolean two = t.length == 2 && t[0] == Bundle.class && t[1] == IntFunction.class;
            boolean three = t.length == 3 && t[0] == int.class && t[1] == Bundle.class && t[2] == IntFunction.class;
            if (two || three) {
                m.setAccessible(true);
                found = m;
                break;
            }
        }
        clockFactory = found;
        clockFactoryLooked = true;
        return found;
    }
}
