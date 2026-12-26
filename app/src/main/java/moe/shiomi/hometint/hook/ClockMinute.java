// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;
import java.util.Calendar;
import java.util.TimeZone;

/**
 * Launcher3's live clock turns its hands at each full minute since the phone started, not at the clock's: up to a minute
 * late, also after the home screen comes back. It is woken at the clock's minute instead, and at once when it is shown;
 * and it shows the time zone set now, not the one it was made in.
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
                    Object clockPart = chain.getThisObject();
                    inZone(clockPart);
                    boolean drawn = content && Launcher3Hooks.drawOutlined(clockPart, chain.getArgs());
                    Object r = drawn ? null : chain.proceed();
                    plan(clockPart, shown);
                    return r;
                });
                hooked++;
            }
            if (hooked == 0) ModuleMain.log("live clocks turn at the launcher's own time: not in this launcher version");
        } catch (Throwable t) {
            ModuleMain.log("live clocks turn at the launcher's own time: " + t);
        }
    }

    /** The drawable that wakes [clock]: itself, or the one it is part of. */
    private static Object host(Object clock) {
        return clock instanceof Drawable ? clock : Ref.get(clock, "host");
    }

    private static void plan(Object clock, boolean now) {
        if (!(host(clock) instanceof Drawable d) || !(clock instanceof Runnable turn) || !d.isVisible()) return;
        // (Behind another app it is left to the launcher, which stops until it is drawn again.)
        if (d.getCallback() instanceof View v && v.getWindowVisibility() != View.VISIBLE) return;
        // (In place of the turn the launcher has just planned; or, drawn by HomeTint, did not drop.)
        d.unscheduleSelf(turn);
        d.scheduleSelf(turn, SystemClock.uptimeMillis() + (now ? 0 : untilNext(System.currentTimeMillis())));
    }

    /** The clock keeps one Calendar for as long as it lives, and that its time zone. */
    private static void inZone(Object clock) {
        Object time = Ref.get(clock, "time");
        if (time == null) time = Ref.get(clock, "mTime");
        if (time instanceof Calendar c) setZone(c, TimeZone.getDefault());
    }

    /** Puts [time] in [zone] where it is in another one. */
    static void setZone(Calendar time, TimeZone zone) {
        if (!zone.equals(time.getTimeZone())) time.setTimeZone(zone);
    }

    /** Milliseconds from [now] to the next full minute. */
    static long untilNext(long now) {
        return MINUTE_MS - Math.floorMod(now, MINUTE_MS);
    }
}
