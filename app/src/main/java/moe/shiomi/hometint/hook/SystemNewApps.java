// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.Keys;

/**
 * NewApps for HyperOS, whose launcher no module gets into: in system_server, where ThemeGuard is, an app just installed is
 * told of by Keys.NEW_APPS_URI, and the system starts the job that draws its icon into the theme (app.data.PackRefreshJob).
 * Without it the app kept its own icon among HomeTint's until HomeTint was opened or looked by itself, up to a day later.
 *
 * Only apps the icons in place weren't made for ({@link #APPS}): not updated ones, nor one cloned, added to a work profile or
 * installed again. A job is one of few HomeTint may run in a day, and new icons have the launcher draw all of its own
 * again: with app after app installed HomeTint is told at growing intervals ({@link Pace}).
 *
 * It runs in system_server: on a thread of its own, from when the phone has started, and nothing it throws gets out.
 */
final class SystemNewApps {
    private SystemNewApps() {}

    /** The start of the phone is left alone: the first look whether it is through, each further one after twice the time. */
    private static final long FIRST_LOOK_MS = 30_000;
    private static final int LOOKS = 6;

    /** Apps restored or installed together are told of once. */
    private static final long TOGETHER_MS = 5_000;

    /** The apps HomeTint looked at for the icons in place, a package a line (app.data.HyperOsIcons writes it with them). */
    private static final String APPS = new File(ThemeGuard.RECORD).getParent() + "/apps";

    /** The apps HomeTint is still to be told of, and whose they are. (On the handler's thread alone, as {@link #pace}.) */
    static final Map<String, UserHandle> waiting = new HashMap<>();
    static final Pace pace = new Pace();

    static void watch() {
        HandlerThread thread = new HandlerThread("HomeTint-apps", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        look(new Handler(thread.getLooper()), 0);
    }

    private static void look(Handler h, int looked) {
        h.postDelayed(() -> {
            String why = "the phone is still starting";
            try {
                Context ctx = StatusReport.application();
                if (ctx != null && started()) {
                    listen(ctx, h);
                    ModuleMain.log("new apps: told of from now on");
                    return;
                }
            } catch (Throwable t) {
                why = t.toString();
            }
            if (looked + 1 < LOOKS) look(h, looked + 1);
            else ModuleMain.log(Log.WARN, "new apps get their icons once HomeTint looks: " + why, (Throwable) null);
        }, FIRST_LOOK_MS << looked);
    }

    /** Whether the phone's start is through. */
    @SuppressLint("PrivateApi")
    private static boolean started() throws ReflectiveOperationException {
        Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "sys.boot_completed");
        return "1".equals(v);
    }

    private static void listen(Context ctx, Handler h) throws ReflectiveOperationException {
        Runnable tell = () -> tell(ctx);
        BroadcastReceiver added = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                try {
                    Uri data = intent.getData();
                    if (data == null || intent.getBooleanExtra(Intent.EXTRA_REPLACING, false) || !iconsInPlace()) return;
                    String pkg = data.getSchemeSpecificPart();
                    UserHandle user = UserHandle.getUserHandleForUid(intent.getIntExtra(Intent.EXTRA_UID, 0));
                    if (known().contains(pkg) || !onHomeScreen(ctx, pkg, user)) return;
                    waiting.put(pkg, user);
                    h.removeCallbacks(tell);
                    // (While the phone sleeps the time stands still: longer then, but a run of HomeTint's for something
                    // else draws the app meanwhile.)
                    h.postDelayed(tell, Math.max(TOGETHER_MS, pace.left(SystemClock.elapsedRealtime(), bucket(ctx))));
                } catch (Throwable t) {
                    ModuleMain.log("new app not looked at: " + t);
                }
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        filter.addDataScheme("package");
        // (Of every user: an app installed in a work profile is told of there alone.)
        Method all = Ref.method(ctx.getClass(), "registerReceiverForAllUsers", BroadcastReceiver.class, IntentFilter.class, String.class, Handler.class);
        if (all == null) throw new NoSuchMethodException("registerReceiverForAllUsers");
        all.invoke(ctx, added, filter, null, h);
    }

    /** Whether HomeTint's icons are in the theme: with the switch off nothing waits for an app. */
    static boolean iconsInPlace() {
        return new File(ThemeGuard.RECORD).isFile();
    }

    /** {@link #APPS}; none where it can't be read (icons of an earlier HomeTint). */
    static Set<String> known() {
        try {
            return new HashSet<>(Arrays.asList(new String(Files.readAllBytes(new File(APPS).toPath()), StandardCharsets.UTF_8).split("\n")));
        } catch (IOException | RuntimeException e) {
            return Set.of();
        }
    }

    /** Whether app [pkg] of [user] has an entry in the launcher, for the phone's user or in a profile of theirs. */
    static boolean onHomeScreen(Context ctx, String pkg, UserHandle user) {
        LauncherApps apps = ctx.getSystemService(LauncherApps.class);
        if (apps == null || !apps.getProfiles().contains(user)) return false;
        for (LauncherActivityInfo a : apps.getActivityList(pkg, user)) {
            // (Android's stand-in for an app without an entry of its own.)
            if (!"android.app.AppDetailsActivity".equals(a.getName())) return true;
        }
        return false;
    }

    /** How lately HomeTint was used, by which Android gives an app its jobs (UsageStatsManager's standby buckets). */
    static int bucket(Context ctx) {
        try {
            UsageStatsManager stats = ctx.getSystemService(UsageStatsManager.class);
            Method of = Ref.method(UsageStatsManager.class, "getAppStandbyBucket", String.class);
            if (stats != null && of != null) return (int) of.invoke(stats, BuildConfig.APPLICATION_ID);
        } catch (Throwable ignored) {
        }
        return UsageStatsManager.STANDBY_BUCKET_FREQUENT;
    }

    /** HomeTint told of the apps that wait, unless its icons were made for them since, or they are gone again. */
    private static void tell(Context ctx) {
        try {
            Set<String> known = known();
            waiting.entrySet().removeIf(a -> known.contains(a.getKey()) || !onHomeScreen(ctx, a.getKey(), a.getValue()));
            int apps = waiting.size();
            waiting.clear();
            if (apps == 0 || !iconsInPlace()) return;
            pace.told(SystemClock.elapsedRealtime(), bucket(ctx));
            ctx.getContentResolver().notifyChange(Uri.parse(Keys.NEW_APPS_URI), null);
            ModuleMain.log("new apps: HomeTint told of " + apps);
        } catch (Throwable t) {
            ModuleMain.log("HomeTint not told of a new app: " + t);
        }
    }

    /**
     * When HomeTint may be told of new apps again. The first is told of at once; with more after it the pauses double, up
     * to a longest one, and start over after a while without any. How long they are goes by how many jobs Android lets
     * HomeTint run (JobScheduler's quota, HyperOS 4), by the standby bucket it is in: 10 in 2 hours, 8 in as many hours
     * after a day it wasn't opened, 3 in a day after two. That few are needed to follow dark mode: one is left for new
     * apps, in place of the day's own run (PackRefreshJob).
     */
    static final class Pace {
        private static final long MINUTE = 60_000;
        private static final long HOUR = 60 * MINUTE;

        /** When HomeTint was last told, and the pause after it. */
        private long last;
        private long pause;

        /** Milliseconds from [now] until HomeTint may be told, in standby [bucket]. */
        long left(long now, int bucket) {
            return pause == 0 ? 0 : Math.max(0, last + Math.min(pause, longest(bucket)) - now);
        }

        /** HomeTint is told [now]. */
        void told(long now, int bucket) {
            boolean again = pause != 0 && now - last < window(bucket);
            pause = Math.min(longest(bucket), again ? Math.max(2 * pause, first(bucket)) : first(bucket));
            last = now;
        }

        private static long first(int bucket) {
            return bucket <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET ? MINUTE
                    : bucket <= UsageStatsManager.STANDBY_BUCKET_FREQUENT ? 10 * MINUTE : 24 * HOUR;
        }

        private static long longest(int bucket) {
            return bucket <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET ? 30 * MINUTE
                    : bucket <= UsageStatsManager.STANDBY_BUCKET_FREQUENT ? 4 * HOUR : 24 * HOUR;
        }

        /** The time the jobs are counted over. */
        private static long window(int bucket) {
            return bucket <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET ? 2 * HOUR
                    : bucket <= UsageStatsManager.STANDBY_BUCKET_FREQUENT ? 8 * HOUR : 24 * HOUR;
        }
    }
}
