// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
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
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.IntFunction;
import moe.shiomi.hometint.core.Keys;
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

    /** Whether this launcher turns a Launcher3 clock's hands (One UI's and vivo's don't: the pack's clock as drawn). */
    static volatile boolean liveClocks = true;

    /** Drawable [d] (a library's live clock) drawn as made, as pack pictures are. */
    static void drawAsIs(Drawable d) {
        if (d != null) asIs.add(d);
    }

    static boolean drawnAsIs(Drawable d) {
        return d != null && asIs.contains(d);
    }

    // ------------------------------------------------------------------------------------------------- which pack

    /** Whether this launcher applies an icon pack itself (the framework of ColorOS and OriginOS), in part. */
    static boolean systemReadsPacks() {
        return ModuleMain.oplus() || Keys.VIVO_LAUNCHER.equals(ModuleMain.launcher);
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
        if (ModuleMain.oplus()) {
            if (oplusIconStyle() != OPLUS_STYLE_ICON_PACK) return null;
            return nonEmpty(Settings.System.getString(ctx.getContentResolver(), "icon_pack_name"));
        }
        if (Keys.VIVO_LAUNCHER.equals(ModuleMain.launcher)) {
            return nonEmpty(Settings.Secure.getString(ctx.getContentResolver(), "third_icon_pack_package"));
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
     * Monet glyph, MonoLayer), and for an app whose icon it gives here the day for a calendar, dark mode (packs may
     * have pictures for it) and the role icon it has as a default app; "" without a pack.
     */
    static String statePart(String pkg) {
        Context ctx = context;
        if (pkg == null || ctx == null) return "";
        PackSource p = active(ctx);
        if (p == null) return "";
        String s = "-p" + Integer.toHexString(p.stamp.hashCode());
        boolean calendar = p.hasCalendar(pkg);
        String keyword = p.keywordFor(ctx, pkg);
        boolean ours = !systemReadsPacks() || calendar || p.hasClock(pkg) || keyword != null;
        if (!ours) return s;
        s += LiveConfig.night ? "N" : "L";
        // (The role icon moves with the default app: the old one's and the new one's icons are drawn again.)
        if (keyword != null) s += "k" + Integer.toHexString(keyword.hashCode());
        return calendar ? s + "d" + Resolver.day() : s;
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
        PackSource p = active(context);
        return p != null && (p.hasCalendar(pkg) || p.hasClock(pkg));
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
        String item = p.itemFor(cn);
        PackSource.Clock k = item == null || !liveClocks ? null : p.clocks.get(item);
        if (k != null) {
            Drawable clock = clock(p, item, k, density);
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
        if (d == null && appIcon != null) d = composed(ctx, p, cn.getPackageName(), appIcon);
        // Pack pictures and pack clocks (live subclasses) are drawn as made: not on a plate, not full bleed on black.
        if (d != null && d.getClass() != AdaptiveIconDrawable.class) asIs.add(d);
        return d;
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

    /** An app the pack has no icon for, drawn as the pack says (ADW's iconback, iconmask, iconupon and scale). */
    private static Drawable composed(Context ctx, PackSource p, String pkg, Drawable icon) {
        if (p.backs.isEmpty() && p.mask == null && p.upon == null && p.scale == 1f) return null;
        try {
            int size = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
            int density = density(ctx);
            Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            if (!p.backs.isEmpty()) {
                // (The same plate for an app every time, as HomeTint's own pack page shows it.)
                Drawable back = p.drawable(p.backs.get(Math.floorMod(pkg.hashCode(), p.backs.size())), density);
                if (back != null) {
                    back.setBounds(0, 0, size, size);
                    back.draw(canvas);
                }
            }
            // The app's icon on a layer of its own, so the mask cuts it alone, not the back plate.
            Bitmap layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas lc = new Canvas(layer);
            int side = Math.max(1, Math.round(size * p.scale));
            int at = (size - side) / 2;
            Drawable own = icon.getConstantState() != null ? icon.getConstantState().newDrawable().mutate() : icon;
            own.setBounds(at, at, at + side, at + side);
            own.draw(lc);
            Drawable mask = p.mask == null ? null : p.drawable(p.mask, density);
            if (mask != null) {
                Bitmap mb = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                mask.setBounds(0, 0, size, size);
                mask.draw(new Canvas(mb));
                Paint cut = new Paint();
                cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
                lc.drawBitmap(mb, 0f, 0f, cut);
                mb.recycle();
            }
            canvas.drawBitmap(layer, 0f, 0f, null);
            layer.recycle();
            Drawable upon = p.upon == null ? null : p.drawable(p.upon, density);
            if (upon != null) {
                upon.setBounds(0, 0, size, size);
                upon.draw(canvas);
            }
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
     * icon it replaces is painted. [info] itself when nothing applies.
     */
    static Object applyBitmap(Context ctx, android.content.pm.LauncherActivityInfo lai, Object info) {
        try {
            attach(ctx, null);
            PackSource p = active(ctx);
            if (p == null || info == null) return info;
            ComponentName cn = lai.getComponentName();
            Drawable d = extras(ctx, p, cn);
            if (d == null) return info;
            Bitmap icon = (Bitmap) Ref.get(info, "icon");
            if (icon == null || icon.getWidth() != icon.getHeight()) return info;
            if (d instanceof AdaptiveIconDrawable && d.getClass() != AdaptiveIconDrawable.class) {
                // A live clock: the launcher's own icon factory makes its entry (ClockBitmapInfo, never stored).
                Object live = launcherBitmap(ctx, d);
                if (live != null) {
                    for (String f : new String[]{"flags", "badgeInfo", "mUserHandle"}) Ref.set(live, f, Ref.get(info, f));
                    // Without a monochrome layer of the pack's own, the app's Monet icon as on its old entry (MonoLayer).
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ((AdaptiveIconDrawable) d).getMonochrome() == null) {
                        MonoLayer.attach(ctx, lai, live);
                    }
                    return live;
                }
            }
            int size = icon.getWidth();
            Bitmap own = icon.getConfig() == Bitmap.Config.HARDWARE ? icon.copy(Bitmap.Config.ARGB_8888, false) : icon;
            Bitmap pic = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(pic));
            Bitmap out = moe.shiomi.hometint.core.IconRender.renderColor(ctx, pic, size, false, ColorLayer.contentOf(own), null);
            if (out == null) return info;
            Object r = ColorLayer.withIcon(info, out);
            return r != null ? r : info;
        } catch (Throwable t) {
            ModuleMain.log("pack extras failed for " + lai.getComponentName() + ": " + t);
            return info;
        }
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
        return liveClock(name, id, res -> adaptiveClock(p.drawable(res, density), k), k);
    }

    /**
     * Launcher3's own live clock for the clock drawable [load] gives for [id] (an adaptive icon whose foreground layers
     * [k]'s hands are; a monochrome layer list's same layers turn too, for themed icons); null where the launcher has
     * none or the drawable doesn't fit. [name] is for the log.
     */
    static Drawable liveClock(String name, int id, IntFunction<Drawable> load, PackSource.Clock k) {
        Method make = clockFactory();
        if (make == null) return clockByParts(name, load.apply(id), k);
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
            Object d = params.length == 3 ? make.invoke(null, Build.VERSION.SDK_INT, b, load) : make.invoke(null, b, load);
            return d instanceof Drawable ? (Drawable) d : null;
        } catch (Throwable t) {
            ModuleMain.log("pack clock " + name + " not live: " + t);
            return null;
        }
    }

    /**
     * [d] as Launcher3's clock takes it: an adaptive icon whose foreground is a layer list. A pack's plain layer list
     * (Nova's format, drawn to the icon's edges) becomes the foreground, each layer inset to the visible part (levels
     * reach the hands through the insets), over a clear background.
     */
    private static Drawable adaptiveClock(Drawable d, PackSource.Clock k) {
        if (d instanceof AdaptiveIconDrawable) return filled((AdaptiveIconDrawable) d, k);
        if (!(d instanceof LayerDrawable)) return d;
        LayerDrawable src = (LayerDrawable) d;
        Drawable[] layers = new Drawable[src.getNumberOfLayers()];
        float inset = AdaptiveIconDrawable.getExtraInsetFraction() / (1 + 2 * AdaptiveIconDrawable.getExtraInsetFraction());
        for (int i = 0; i < layers.length; i++) layers[i] = new InsetDrawable(src.getDrawable(i), inset);
        return filled(new AdaptiveIconDrawable(new ColorDrawable(0), new LayerDrawable(layers)), k);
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
     * their place on it. [a] itself where its face already fills the icon or can't be measured.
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
            // (A face already filling the icon is a full-bleed one: left as it is.)
            float fill = (shown / 2) / reach;
            float scale = fill * FILL_OVERSHOOT;
            if (fill < 1.005f || scale > MAX_FILL) return a;
            float grow = (1 - scale) / 2;
            Drawable[] layers = new Drawable[fg.getNumberOfLayers()];
            for (int i = 0; i < layers.length; i++) {
                Drawable l = fg.getDrawable(i);
                layers[i] = l == null ? null : new InsetDrawable(l, grow);
            }
            LayerDrawable big = new LayerDrawable(layers);
            big.setPaddingMode(fg.getPaddingMode());
            Drawable b = back == null ? null : new InsetDrawable(back, grow);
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
            ModuleMain.log("pack clock " + name + " not live: " + t);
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
