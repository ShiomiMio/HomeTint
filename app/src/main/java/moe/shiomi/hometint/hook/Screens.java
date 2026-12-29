// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/** Whether the launcher is on screen, and what is to be done when it comes back. */
final class Screens implements Application.ActivityLifecycleCallbacks {
    private Screens() {}

    /** The launcher's activities on screen; it counts as shown until the first one stops (they started before this). */
    private static final Set<Activity> started = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile boolean shown = true;
    private static final List<Runnable> back = new CopyOnWriteArrayList<>();
    /** As [back], when it goes from the screen. */
    private static final List<Runnable> away = new CopyOnWriteArrayList<>();
    private static boolean watched;

    static boolean shown() {
        return shown;
    }

    /** Whether this process has no activity at all, seen or not (unknown: false). */
    @SuppressLint("PrivateApi")
    private static boolean noActivity() {
        try {
            Object thread = Ref.callStatic(Class.forName("android.app.ActivityThread"), "currentActivityThread");
            return thread != null && Ref.get(thread, "mActivities") instanceof Map<?, ?> all && all.isEmpty();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** From now on [run] is called (on the main thread) each time one of the launcher's activities starts. */
    static void onBack(Context ctx, Runnable run) {
        if (!(ctx.getApplicationContext() instanceof Application app)) return;
        back.add(run);
        synchronized (started) {
            if (watched) return;
            watched = true;
        }
        app.registerActivityLifecycleCallbacks(new Screens());
        // (Started behind another app, or not the home app: no activity yet, so none that stops.)
        if (noActivity()) shown = false;
        // (One started on the main thread meanwhile.)
        if (!started.isEmpty()) shown = true;
    }

    /**
     * [run] on [on]'s thread each minute while [wanted] (asked again as the launcher comes and goes and as the screen
     * changes), and at once when that begins. Meanwhile no broadcast comes: a launcher behind other apps is left asleep.
     */
    static void eachMinute(Application app, Handler on, BooleanSupplier wanted, Runnable run) {
        BroadcastReceiver tick = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                run.run();
            }
        };
        IntentFilter minute = new IntentFilter(Intent.ACTION_TIME_TICK);
        boolean[] registered = {false};
        Runnable follow = () -> {
            boolean want = wanted.getAsBoolean();
            if (want == registered[0]) return;
            try {
                if (!want) app.unregisterReceiver(tick);
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(tick, minute, null, on, Context.RECEIVER_NOT_EXPORTED);
                } else app.registerReceiver(tick, minute, null, on);
                registered[0] = want;
            } catch (RuntimeException e) {
                ModuleMain.log("minutes not followed: " + e);
            }
            if (want) run.run();
        };
        onBack(app, () -> on.post(follow));
        away.add(() -> on.post(follow));
        app.registerComponentCallbacks(new ComponentCallbacks() {
            @Override
            public void onConfigurationChanged(Configuration c) {
                on.post(follow);
            }

            // (Required by the interface on every Android version this runs on; nothing to do.)
            @SuppressWarnings("deprecation")
            @Override
            public void onLowMemory() {
            }
        });
        on.post(follow);
    }

    private static void told() {
        for (Runnable r : back) r.run();
    }

    @Override
    public void onActivityStarted(Activity a) {
        started.add(a);
        shown = true;
        told();
    }

    @Override
    public void onActivityStopped(Activity a) {
        started.remove(a);
        shown = !started.isEmpty();
        if (!shown) for (Runnable r : away) r.run();
    }

    @Override
    public void onActivityCreated(Activity a, Bundle b) {}

    @Override
    public void onActivityResumed(Activity a) {
        // (One that started before this, or stayed on screen under another one that stopped.)
        if (started.add(a) && !shown) {
            shown = true;
            told();
        }
    }

    @Override
    public void onActivityPaused(Activity a) {}

    @Override
    public void onActivitySaveInstanceState(Activity a, Bundle b) {}

    @Override
    public void onActivityDestroyed(Activity a) {}
}
