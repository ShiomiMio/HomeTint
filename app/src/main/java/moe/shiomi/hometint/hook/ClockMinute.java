// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;

/**
 * Launcher3's live clock turns its hands at each full minute since the phone started, not at the clock's: up to a minute
 * late, also after the home screen comes back. It is woken at the clock's minute too, and at once when it is shown.
 *
 * <p>The clock is a drawable of its own (ClockIconDrawable); from Android 17 on, a part of one (ClockDrawableDelegate,
 * its host the drawable).
 */
final class ClockMinute {
    private ClockMinute() {}

    private static final long MINUTE_MS = 60_000;

    static void install(XposedInterface x, ClassLoader cl) {
        try {
            Class<?> clock = Ref.find("com.android.launcher3.icons.ClockDrawableWrapper$ClockIconDrawable", cl);
            if (clock == null) clock = Ref.find("com.android.launcher3.icons.ClockDrawableWrapper$ClockDrawableDelegate", cl);
            int hooked = 0;
            for (Method m : Ref.methods(clock)) {
                boolean shown = "setVisible".equals(m.getName()) || "onVisibilityChanged".equals(m.getName());
                boolean content = "drawContent".equals(m.getName());
                boolean turned = "run".equals(m.getName()) || "drawInternal".equals(m.getName()) || content;
                if (m.isBridge() || !shown && !turned) continue;
                // (Each of these plans the next turn, and drops what was planned before.)
                x.hook(m).intercept(chain -> {
                    Object r = content && Launcher3Hooks.drawOutlined(chain.getThisObject(), chain.getArgs()) ? null : chain.proceed();
                    plan(chain.getThisObject(), shown);
                    return r;
                });
                hooked++;
            }
            if (hooked == 0) ModuleMain.log("live clocks turn at the launcher's own time: not in this launcher version");
        } catch (Throwable t) {
            ModuleMain.log("live clocks turn at the launcher's own time: " + t);
        }
    }

    private static void plan(Object clock, boolean now) {
        Object d = clock instanceof Drawable ? clock : Ref.get(clock, "host");
        if (!(d instanceof Drawable) || !(clock instanceof Runnable) || !((Drawable) d).isVisible()) return;
        ((Drawable) d).scheduleSelf((Runnable) clock, SystemClock.uptimeMillis() + (now ? 0 : untilNext(System.currentTimeMillis())));
    }

    /** Milliseconds from [now] to the next full minute. */
    static long untilNext(long now) {
        return MINUTE_MS - Math.floorMod(now, MINUTE_MS);
    }
}
