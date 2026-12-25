// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import java.util.WeakHashMap;
import moe.shiomi.hometint.core.IconRender;

/**
 * The themed drawable paints plate + glyph in draw(), but keeps the plain ART+ bitmap in mBitmap. ColorOS'
 * open/close animation (IconDrawableLoader) and other code read mBitmap directly, so they would show the old icon.
 * A pre-rendered themed bitmap goes into mBitmap; normal drawing is unchanged.
 */
final class ThemedComposite {
    private ThemedComposite() {}

    /** One composite: built once on the worker, then put into every drawable of that icon that asked for it. */
    private static final class Entry {
        final int bg;
        final int fg;
        final Bitmap plate;
        /** (Weak: the mask is this entry's key in the cache, which a strong reference would keep forever.) */
        final java.lang.ref.WeakReference<Bitmap> mono;
        final java.util.concurrent.FutureTask<Bitmap> task;
        /** Drawables still showing the plain bitmap; filled in on the UI thread once the task is done. */
        final java.util.ArrayList<java.lang.ref.WeakReference<Object>> waiting = new java.util.ArrayList<>();

        Entry(int bg, int fg, Bitmap plate, Bitmap mono) {
            this.bg = bg;
            this.fg = fg;
            this.plate = plate;
            this.mono = new java.lang.ref.WeakReference<>(mono);
            // (The task lets go of its callable, and with it the mask, once it has run.)
            this.task = new java.util.concurrent.FutureTask<Bitmap>(() -> {
                long t0 = System.nanoTime();
                Bitmap b = IconRender.compose(software(plate), softMask(mono), bg, fg);
                // Uploaded to the GPU now, not in the frame that first draws it (the app open/close animations).
                b.prepareToDraw();
                composeNanos.addAndGet(System.nanoTime() - t0);
                composed.incrementAndGet();
                return b;
            }) {
                @Override
                protected void done() {
                    // (Replaced by one with other colours: nothing to fill in.)
                    if (!isCancelled()) main.post(() -> fillWaiting(Entry.this));
                }
            };
        }
    }

    /** Keyed by the mono mask, which is shared by all drawables of one cached icon. */
    private static final WeakHashMap<Bitmap, Entry> cache = new WeakHashMap<>();
    static final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    /** Composites are built here, not on the thread that binds the icons (the UI thread at start). */
    private static final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HomeTint-themed");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static volatile boolean announced;
    /** Composites built and the time they took (on the worker), logged once ~20 s after the first. */
    static final java.util.concurrent.atomic.AtomicLong composeNanos = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicInteger composed = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile boolean plateDumped;

    /**
     * Gives the drawable its themed mBitmap: at once when it is built already or [now] (a constant state is being
     * taken from it, so it must be there), otherwise as soon as the worker has built it.
     */
    static void apply(Object themedDrawable, boolean now) throws Exception {
        Bitmap plate = (Bitmap) Ref.get(themedDrawable, "mBgBitmap");
        Bitmap mono = (Bitmap) Ref.get(themedDrawable, "mMonoIcon");
        if (plate == null || mono == null) return;
        plate = usePlate(themedDrawable, plate, mono);
        int bg = Ref.getInt(themedDrawable, "mColorBg", 0);
        int fg = Ref.getInt(themedDrawable, "mColorFg", 0);
        Entry e;
        boolean start = false;
        synchronized (cache) {
            e = cache.get(mono);
            if (e == null || e.bg != bg || e.fg != fg || e.plate != plate) {
                Entry old = e;
                e = new Entry(bg, fg, plate, mono);
                cache.put(mono, e);
                start = true;
                // The colours changed (wallpaper, dark mode): the old composite would be built for nothing.
                if (old != null) old.task.cancel(false);
            }
            if (!now && !e.task.isDone()) e.waiting.add(new java.lang.ref.WeakReference<>(themedDrawable));
        }
        if (start && !now) worker.execute(e.task);
        if (now) {
            // (Runs it here unless the worker has it already; then waits for the worker.)
            e.task.run();
            Ref.set(themedDrawable, "mBitmap", e.task.get());
        } else if (e.task.isDone()) {
            Ref.set(themedDrawable, "mBitmap", e.task.get());
        }
        if (!announced) {
            announced = true;
            ModuleMain.log("themed bitmaps active for animations");
            main.postDelayed(() -> ModuleMain.log(
                    "themed bitmaps: " + composed.get() + " built in " + composeNanos.get() / 1_000_000 + " ms"), 20_000);
        }
    }

    /** UI thread: the drawables that asked before the composite was ready get it, unless they show another icon now. */
    static void fillWaiting(Entry e) {
        java.util.ArrayList<java.lang.ref.WeakReference<Object>> list;
        synchronized (cache) {
            list = new java.util.ArrayList<>(e.waiting);
            e.waiting.clear();
        }
        Bitmap mono = e.mono.get();
        if (list.isEmpty() || mono == null) return;
        Bitmap b;
        try {
            b = e.task.get();
        } catch (Throwable t) {
            ModuleMain.log("themed bitmap failed: " + t);
            return;
        }
        for (java.lang.ref.WeakReference<Object> r : list) {
            Object d = r.get();
            if (d == null || Ref.get(d, "mMonoIcon") != mono || Ref.get(d, "mBgBitmap") != e.plate) continue;
            if (Ref.getInt(d, "mColorBg", 0) != e.bg || Ref.getInt(d, "mColorFg", 0) != e.fg) continue;
            Ref.set(d, "mBitmap", b);
        }
    }

    /**
     * Puts the ART+-shaped plate into the drawable and its BitmapInfo (constant states rebuild drawables from it).
     * Icons restored from app_icons.db get the launcher's own rounded-square plate in updateTitleAndIconLocked,
     * where the system-compiled launcher 17.5 inlines setMonoIcon, so the hook on it no longer sees that call.
     */
    private static Bitmap usePlate(Object themedDrawable, Bitmap plate, Bitmap mono) {
        Bitmap ours = MonoLayer.plate(mono.getWidth());
        if (LiveConfig.rules().debug && !plateDumped) {
            plateDumped = true;
            MonoLayer.dump(plate, "shape_used_before.png");
            MonoLayer.dump(ours, "shape_used_after.png");
        }
        if (ours == null || ours == plate) return plate;
        Ref.set(themedDrawable, "mBgBitmap", ours);
        Object info = Ref.get(themedDrawable, "mBitmapInfo");
        if (info != null) Ref.set(info, "mWhiteShadowLayer", ours);
        return ours;
    }

    /**
     * The colour filter set on themed drawable [d] shows on its plate and glyph, as on any other icon: their colours are
     * tinted by it. (Without a filter, or for a disabled icon, the launcher has just set its own.)
     */
    static void applyFilter(Drawable d) {
        ColorFilter f = d.getColorFilter();
        if (f == null || Boolean.TRUE.equals(Ref.get(d, "mIsDisabled"))) return;
        if (!(Ref.get(d, "mBgPaint") instanceof Paint plate) || !(Ref.get(d, "mMonoPaint") instanceof Paint glyph)) return;
        plate.setColorFilter(new BlendModeColorFilter(filtered(Ref.getInt(d, "mColorBg", 0), f), BlendMode.SRC_IN));
        glyph.setColorFilter(new BlendModeColorFilter(filtered(Ref.getInt(d, "mColorFg", 0), f), BlendMode.SRC_IN));
    }

    /** One pixel, to see what a filter makes of a colour. Guarded by itself. */
    private static final Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);

    private static int filtered(int color, ColorFilter f) {
        Paint p = new Paint();
        p.setColor(color);
        p.setColorFilter(f);
        synchronized (pixel) {
            pixel.eraseColor(0);
            new Canvas(pixel).drawPaint(p);
            return pixel.getPixel(0, 0);
        }
    }

    /** Masks restored from app_icons.db are HARDWARE bitmaps, which a software Canvas cannot draw. */
    static Bitmap software(Bitmap b) {
        return b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
    }

    /**
     * A drawable software copy of a mask, kept as long as the mask: reading a HARDWARE mask back takes the render
     * thread, so it is done once per mask, not again when the colours change. Alpha only (compose draws masks through
     * colour filters), a quarter of an ARGB copy.
     */
    static Bitmap softMask(Bitmap mono) {
        if (mono.getConfig() != Bitmap.Config.HARDWARE) return mono;
        synchronized (softMasks) {
            Bitmap s = softMasks.get(mono);
            if (s != null) return s;
        }
        Bitmap s = mono.copy(Bitmap.Config.ALPHA_8, false);
        if (s == null) return software(mono);
        synchronized (softMasks) {
            softMasks.put(mono, s);
        }
        return s;
    }

    private static final WeakHashMap<Bitmap, Bitmap> softMasks = new WeakHashMap<>();
}
