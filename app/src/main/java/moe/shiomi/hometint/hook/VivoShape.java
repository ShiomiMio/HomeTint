// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import io.github.libxposed.api.XposedInterface;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * vivo's launcher cuts every icon it shows to an outline of its own, one of several in its settings, after the
 * framework has drawn it nearly square. An icon smaller than usual isn't reached by that cut: it gets the outline here.
 */
final class VivoShape {
    private VivoShape() {}

    /** The launcher's cut: (icon, grid, icon size, style, corners, titles shown, its app for the log, in the dock) -> the icon in its outline. */
    private static final Class<?>[] CUT = {Bitmap.class, int.class, int.class, int.class, int.class, boolean.class, String.class, boolean.class};
    private static final int STYLE = 3, CORNER = 4;
    /** Where the launcher keeps the outline chosen. */
    private static final String[] CHOSEN = {"explore_theme_icons_radius_style", "explore_launcher_icons_radius_style",
            "theme_icons_radius_explore", "theme_icons_style", "current_desktop_type"};
    private static final long SETTLED_MS = 500;
    /** It writes that a moment after the first icons are cut. */
    private static final long WRITTEN_MS = 3_000;
    /** How many other corners count under one choice: some on the way to it, in case, but not one for each place for ever. */
    private static final int ON_THE_WAY = 3;
    private static final String FILE = "icon_outline";
    private static Method cut;
    /** What it was given for an icon under the outline [chosen], and for the newest one. */
    private static volatile Object[] last, latest;
    private static volatile String chosen;
    /** An icon was drawn before any outline was known. */
    private static volatile boolean missed;
    /** Whether the outline kept was looked at. */
    private static volatile boolean looked;
    private static final AtomicBoolean asked = new AtomicBoolean();
    /** Set while the cut is HomeTint's own call: that says nothing of the outline the launcher uses. */
    private static final ThreadLocal<Boolean> own = new ThreadLocal<>();
    /** On the main thread alone. */
    private static int onTheWay;

    static void install(XposedInterface x, ClassLoader cl) {
        cut = find(cl);
        if (cut == null) {
            ModuleMain.log("vivo's own icon outline isn't known: smaller icons have the framework's");
            return;
        }
        x.hook(cut).intercept(chain -> {
            if (own.get() != null) return chain.proceed();
            Object[] a = chain.getArgs().toArray();
            a[0] = a[6] = null;
            a[7] = false;
            latest = a;
            Object[] before = known();
            if (before == null) {
                String is = chosen();
                chosen = is;
                last = a;
                boolean again = missed;
                PackLaunchers.later(() -> {
                    keep(a, is);
                    if (!again) return;
                    PackLaunchers.forgetDrawn();
                    PackLaunchers.refresh();
                });
            } else if (!Arrays.equals(a, before) && asked.compareAndSet(false, true)) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> changed(false), SETTLED_MS);
            }
            return chain.proceed();
        });
    }

    /**
     * Another outline chosen in its settings: the launcher cuts the pictures it has again, without asking for new ones.
     * It also gives other numbers for some places (the app list has a grid of its own), all the time: that isn't one.
     */
    private static void changed(boolean again) {
        Object[] now = latest, before = last;
        String is = chosen();
        boolean other = !is.equals(chosen), corners = !now[CORNER].equals(before[CORNER]);
        if (corners && !other && !again) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> changed(true), WRITTEN_MS);
            return;
        }
        asked.set(false);
        // (The same still: not cut with the new one yet.)
        if (!corners && !(other && !now[STYLE].equals(before[STYLE]))) return;
        if (other) onTheWay = 0;
        else if (++onTheWay > ON_THE_WAY) return;
        chosen = is;
        last = now;
        PackLaunchers.later(() -> keep(now, is));
        PackLaunchers.refresh();
    }

    /** What the last start knew, as long as the same outline is chosen: the first icons are drawn before any is cut. */
    private static Object[] known() {
        // (Read again: it may have come in between.)
        return last != null || looked ? last : stored();
    }

    private static synchronized Object[] stored() {
        if (last != null || looked) return last;
        String is = chosen();
        if (is.isEmpty()) return null;
        File f = new File(CrashGuard.dir(), FILE);
        if (f.isFile()) try {
            List<String> l = Files.readAllLines(f.toPath());
            if (l.size() == 6 && l.get(0).equals(is)) {
                Object[] a = {null, Integer.valueOf(l.get(1)), Integer.valueOf(l.get(2)), Integer.valueOf(l.get(3)), Integer.valueOf(l.get(4)),
                        Boolean.valueOf(l.get(5)), null, false};
                chosen = is;
                last = a;
            }
        } catch (IOException | RuntimeException e) {
            ModuleMain.log("vivo's own icon outline is asked for again: " + e);
        }
        looked = true;
        return last;
    }

    private static void keep(Object[] a, String is) {
        try {
            CrashGuard.replace(new File(CrashGuard.dir(), FILE), is + "\n" + a[1] + "\n" + a[2] + "\n" + a[STYLE] + "\n" + a[CORNER] + "\n" + a[5] + "\n");
        } catch (IOException | RuntimeException e) {
            ModuleMain.log("vivo's own icon outline isn't kept: " + e);
        }
    }

    private static String chosen() {
        Context ctx = PackLaunchers.context();
        if (ctx == null) return "";
        StringBuilder b = new StringBuilder();
        for (String name : CHOSEN) b.append(Settings.System.getString(ctx.getContentResolver(), name)).append('|');
        return b.append(Settings.Secure.getString(ctx.getContentResolver(), "launcher_icon_corner_follow_system")).toString();
    }

    /** Its class has another short name in each version. */
    private static Method find(ClassLoader cl) {
        for (char c = 'a'; c <= 'z'; c++) {
            for (Method m : Ref.methods(Ref.find("com.bbk.launcher2.util." + c, cl))) {
                if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != Bitmap.class || !Arrays.equals(m.getParameterTypes(), CUT)) continue;
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    /** Takes from [c], a white square of [size] px, what the launcher cuts from an icon; nothing while no outline is known. */
    static void cut(Canvas c, int size) {
        if (cut == null) return;
        Object[] a = known();
        if (a == null) {
            missed = true;
            // (Known by now: whoever found it may have asked before for what was missed.)
            a = last;
            if (a == null) return;
        }
        try {
            Bitmap white = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            white.eraseColor(Color.WHITE);
            a = a.clone();
            a[0] = white;
            own.set(true);
            Object done;
            try {
                done = cut.invoke(null, a);
            } finally {
                own.remove();
            }
            if (!(done instanceof Bitmap b)) return;
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            c.drawBitmap(b, null, new Rect(0, 0, size, size), p);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("vivo's own icon outline can't be drawn: " + e);
        }
    }
}
