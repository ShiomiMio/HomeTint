// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Whether the launcher is on screen, and what is to be done when it comes back. */
final class Screens implements Application.ActivityLifecycleCallbacks {
    private Screens() {}

    /** The launcher's activities on screen; it counts as shown until the first one stops (they started before this). */
    private static final Set<Activity> started = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile boolean shown = true;
    private static final List<Runnable> back = new CopyOnWriteArrayList<>();
    private static boolean watched;

    static boolean shown() {
        return shown;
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
