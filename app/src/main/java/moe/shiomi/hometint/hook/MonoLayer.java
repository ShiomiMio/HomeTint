// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Resolver;
import moe.shiomi.hometint.core.Rules;

/**
 * Adds the two masks the launcher's themed drawable paints to its BitmapInfo: the glyph (from {@link Resolver})
 * and the ART+-shaped plate.
 */
final class MonoLayer {
    private MonoLayer() {}

    private static volatile Context appContext;
    /** Plates by icon size, for the system icon config in platesConfig. Guarded by itself. */
    private static final Map<Integer, Bitmap> plates = new HashMap<>();
    private static long platesConfig;
    private static volatile int shapeDumps;

    private static final java.util.concurrent.atomic.AtomicLong builds = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong buildNanos = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong resolveNanos = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong renderNanos = new java.util.concurrent.atomic.AtomicLong();

    /** Mono layers built since the launcher started and the time spent on them, for the log export. */
    static String stats() {
        long n = builds.get();
        long ms = buildNanos.get() / 1_000_000;
        return n + " built, " + ms + " ms" + (n > 0 ? String.format(java.util.Locale.ROOT, " (%.1f ms each)", ms / (float) n) : "")
                + "; resolve " + resolveNanos.get() / 1_000_000 + " ms, render " + renderNanos.get() / 1_000_000 + " ms";
    }

    /** BitmapInfos rendered with a passing fallback (see Hooks.guardCacheWrite); weak, so dropped infos go. */
    private static final java.util.Set<Object> degradedInfos =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    static void markDegraded(Object bitmapInfo) {
        degradedInfos.add(bitmapInfo);
    }

    /** [to] replaces [from] (a rebuilt cache entry): it keeps the mark. */
    static void carryDegraded(Object from, Object to) {
        if (degradedInfos.remove(from)) degradedInfos.add(to);
    }

    /** True once for an info that was rendered with a passing fallback. */
    static boolean takeDegraded(Object bitmapInfo) {
        return degradedInfos.remove(bitmapInfo);
    }

    static void attach(Context ctx, LauncherActivityInfo lai, Object bitmapInfo) {
        long t0 = System.nanoTime();
        if (attachInner(ctx, lai, bitmapInfo)) {
            builds.incrementAndGet();
            buildNanos.addAndGet(System.nanoTime() - t0);
        }
    }

    /** True when a glyph was resolved and rendered (counted in the stats). */
    private static boolean attachInner(Context ctx, LauncherActivityInfo lai, Object bitmapInfo) {
        try {
            // (The application context: an Activity kept in this static field would outlive the launcher's screen.)
            Context app = ctx.getApplicationContext();
            appContext = app != null ? app : ctx;
            Method lowRes = Ref.method(bitmapInfo.getClass(), "isLowRes");
            if (lowRes != null && (Boolean) lowRes.invoke(bitmapInfo)) return false;
            Bitmap icon = (Bitmap) Ref.get(bitmapInfo, "icon");
            if (icon == null) return false;
            int size = icon.getWidth();
            if (icon.getHeight() != size) return false;
            Rules rules = LiveConfig.rules();
            if (rules.debug) dumpShapes(ctx, lai, icon, size);
            long tr = System.nanoTime();
            // The app's rule, then its library icon, own layer or system redraw; then the monochrome layer of the icon
            // pack in use (at the icon size set for every icon and for the app), before a generated glyph.
            android.content.ComponentName cn = lai.getComponentName();
            android.content.pm.ActivityInfo info = lai.getActivityInfo();
            // (An archived app has no icon of its own any more: its glyph is made from the launcher's picture of it.)
            android.graphics.drawable.Drawable picture = android.os.Build.VERSION.SDK_INT >= 35 && info.isArchived
                    ? new android.graphics.drawable.BitmapDrawable(ctx.getResources(), ThemedComposite.software(icon)) : null;
            Resolver.Result r = Resolver.resolve(ctx, cn, info, rules, picture, LiveConfig.FILES);
            android.graphics.drawable.Drawable g = r.glyph;
            boolean pack = false;
            if (packFirst(r)) {
                android.graphics.drawable.Drawable packMono = PackLayer.mono(ctx, cn);
                if (packMono != null) {
                    g = Resolver.scaled(packMono, r.scale);
                    pack = true;
                }
            }
            resolveNanos.addAndGet(System.nanoTime() - tr);
            if (rules.debug) ModuleMain.debug(cn.flattenToShortString() + " -> " + (pack ? "icon pack" : r.source));
            if (g == null) return false;
            long tg = System.nanoTime();
            Bitmap glyph = IconRender.renderAlpha(ctx, g, size);
            renderNanos.addAndGet(System.nanoTime() - tg);
            Bitmap plate = plate(size);
            if (glyph != null && plate != null && IconRender.persistable(glyph)) {
                Method set = Ref.method(bitmapInfo.getClass(), "setMonoIcon", Bitmap.class, Bitmap.class);
                if (set != null) set.invoke(bitmapInfo, glyph, plate);
            }
            return true;
        } catch (Throwable t) {
            ModuleMain.log("mono layer failed for " + lai.getComponentName() + ": " + t);
            return false;
        }
    }

    /** Whether the icon pack's monochrome layer, where it has one, comes before [r]. */
    static boolean packFirst(Resolver.Result r) {
        // (A rule that only sizes the icon, AUTO, takes the order as an app without one.)
        boolean auto = r.rule == null || r.rule.kind == Rules.Kind.AUTO;
        return auto && (r.glyph == null || r.source == Resolver.Source.GENERATED);
    }

    /** The size [lai]'s Monet icon has where it is the icon pack's own monochrome layer (attachInner); 0 where it isn't. */
    static float packMonoScale(Context ctx, LauncherActivityInfo lai) {
        android.content.ComponentName cn = lai.getComponentName();
        Resolver.Result r = Resolver.resolve(ctx, cn, lai.getActivityInfo(), LiveConfig.rules(), LiveConfig.FILES);
        return packFirst(r) && PackLayer.mono(ctx, cn) != null ? r.scale : 0f;
    }

    /**
     * ART+-shaped plate for the given icon size; cached per size until the system icon config changes. Never throws
     * (null instead): the setMonoIcon hook calls it inside the launcher's own icon-cache code.
     */
    static Bitmap plate(int size) {
        try {
            Context ctx = context();
            if (ctx == null) return null;
            long config = iconConfig(ctx.getResources());
            // The usual case, the size asked for last (one per launcher): no lock, no boxed key.
            Slot last = slot;
            if (last != null && last.size == size && last.config == config) return last.plate;
            synchronized (plates) {
                if (config != platesConfig) {
                    plates.clear();
                    platesConfig = config;
                }
                Bitmap b = plates.get(size);
                if (b == null) {
                    boolean before = IconRender.degraded();
                    IconRender.clearDegraded();
                    b = IconRender.renderAlpha(ctx, null, size);
                    // (Drawn pixel for pixel: it stays in memory when the display size changes.)
                    if (b != null) b.setDensity(Bitmap.DENSITY_NONE);
                    // A plate drawn before the framework was ready is the plain shape: used now, not kept.
                    if (b != null && !IconRender.degraded()) plates.put(size, b);
                    if (before) IconRender.setDegraded();
                }
                if (b != null && plates.get(size) == b) {
                    slot = new Slot(size, config, b);
                    rememberSize(size);
                }
                return b;
            }
        } catch (Throwable t) {
            ModuleMain.log("plate unavailable: " + t);
            return null;
        }
    }

    /**
     * Renders the plate on a thread of its own as soon as the launcher's Application exists, at the icon size of the
     * last start: otherwise the first one is rendered on the UI thread while the home screen binds (17.5 inlines
     * setMonoIcon, so the first caller is the newIcon hook there).
     */
    static void warmUp() {
        int size = rememberedSize();
        if (size <= 0) return;
        Thread t = new Thread(() -> {
            long t0 = android.os.SystemClock.uptimeMillis();
            while (context() == null) {
                if (android.os.SystemClock.uptimeMillis() - t0 > 10_000) return;
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
            }
            long r0 = android.os.SystemClock.uptimeMillis();
            Bitmap b = plate(size);
            ModuleMain.debug("plate warmed up at " + size + " px in " + (android.os.SystemClock.uptimeMillis() - r0) + " ms" + (b == null ? " (none)" : ""));
        }, "HomeTint-plate");
        t.setDaemon(true);
        t.start();
    }

    private static volatile int remembered = -1;

    private static int rememberedSize() {
        try {
            byte[] b = java.nio.file.Files.readAllBytes(new java.io.File(CrashGuard.dir(), "plate_size").toPath());
            return remembered = Integer.parseInt(new String(b, java.nio.charset.StandardCharsets.US_ASCII).trim());
        } catch (Throwable t) {
            return remembered = 0;
        }
    }

    private static volatile boolean sizeSaved;

    /**
     * The icon size of this launcher, for the next start's warm-up: the first plate's size, written at most once per
     * launcher process and only when it differs.
     */
    private static void rememberSize(int size) {
        if (sizeSaved) return;
        sizeSaved = true;
        if (size == remembered) return;
        remembered = size;
        try {
            java.nio.file.Files.write(new java.io.File(CrashGuard.dir(), "plate_size").toPath(),
                    Integer.toString(size).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (Throwable t) {
            ModuleMain.debug("plate size not saved: " + t);
        }
    }

    /** The plate last handed out, for the lock-free path of {@link #plate}. */
    private static final class Slot {
        final int size;
        final long config;
        final Bitmap plate;

        Slot(int size, long config, Bitmap plate) {
            this.size = size;
            this.config = config;
            this.plate = plate;
        }
    }

    private static volatile Slot slot;

    /** The size of this launcher's icons: the last plate's, before one was made that of the last start; 0 when unknown. */
    static int iconSize() {
        Slot last = slot;
        return last != null ? last.size : Math.max(0, remembered);
    }

    // The launcher's Application, from inside its process (hook code has no Context of its own).
    @SuppressLint("PrivateApi")
    static Context context() {
        Context c = appContext;
        if (c != null) return c;
        try {
            Object app = Ref.callStatic(Class.forName("android.app.ActivityThread"), "currentApplication");
            if (app != null) appContext = c = (Context) app;
        } catch (Throwable ignored) {
        }
        return c;
    }

    private static long iconConfig(Resources res) {
        try {
            Object extra = Ref.call(res.getConfiguration(), "getOplusExtraConfiguration");
            return Ref.getLong(extra, "mUxIconConfig", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Debug only: writes the plate and a few real ART+ icons next to the crash guard state for comparison. */
    private static void dumpShapes(Context ctx, LauncherActivityInfo lai, Bitmap icon, int size) {
        int n;
        synchronized (MonoLayer.class) {
            n = shapeDumps++;
        }
        if (n >= 8) return;
        if (n == 0) dump(IconRender.render(ctx, null, size), "shape_plate.png");
        dump(icon, "shape_art_" + lai.getComponentName().getPackageName() + ".png");
    }

    static void dump(Bitmap b, String name) {
        if (b == null) return;
        try {
            Bitmap src = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
            Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
            new Canvas(out).drawBitmap(src, 0, 0, null);
            try (FileOutputStream f = new FileOutputStream(new File(CrashGuard.dir(), name))) {
                out.compress(Bitmap.CompressFormat.PNG, 100, f);
            }
        } catch (Throwable t) {
            ModuleMain.log("shape dump failed: " + t);
        }
    }
}
