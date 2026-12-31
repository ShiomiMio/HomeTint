// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

/**
 * vivo's launcher cuts every icon it shows to an outline of its own, one of several in its settings, after the
 * framework has drawn it nearly square. An icon smaller than usual isn't reached by that cut: it gets the outline here.
 */
final class VivoShape {
    private VivoShape() {}

    /** The launcher's cut: (icon, four sizes and styles, titles shown, its app for the log, in the dock) -> the icon in its outline. */
    private static final Class<?>[] CUT = {Bitmap.class, int.class, int.class, int.class, int.class, boolean.class, String.class, boolean.class};
    private static Method cut;
    /** What it was last given for an icon: the styles set now. */
    private static volatile Object[] last;

    static void install(XposedInterface x, ClassLoader cl) {
        cut = find(cl);
        if (cut == null) {
            ModuleMain.log("vivo's own icon outline isn't known: smaller icons have the framework's");
            return;
        }
        x.hook(cut).intercept(chain -> {
            Object[] a = chain.getArgs().toArray();
            a[0] = a[6] = null;
            a[7] = false;
            Object[] before = last;
            if (!Arrays.equals(a, before)) {
                last = a;
                // (Another style chosen in its settings: it cuts the pictures it has again, without asking for new ones.)
                if (before != null) PackLaunchers.refresh();
            }
            return chain.proceed();
        });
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

    /** Takes from [c], a white square of [size] px, what the launcher cuts from an icon; nothing before it has shown one. */
    static void cut(Canvas c, int size) {
        Object[] a = last;
        if (a == null) return;
        try {
            Bitmap white = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            white.eraseColor(Color.WHITE);
            a = a.clone();
            a[0] = white;
            if (!(cut.invoke(null, a) instanceof Bitmap b)) return;
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            c.drawBitmap(b, null, new Rect(0, 0, size, size), p);
        } catch (ReflectiveOperationException | RuntimeException e) {
            ModuleMain.log("vivo's own icon outline can't be drawn: " + e);
        }
    }
}
