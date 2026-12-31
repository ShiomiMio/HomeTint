// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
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
import android.os.UserHandle;
import android.util.Log;
import java.io.File;
import java.lang.reflect.Method;
import moe.shiomi.hometint.core.Keys;

/**
 * NewApps for HyperOS, whose launcher no module gets into: in system_server, where ThemeGuard is, an app just installed is
 * told of by Keys.NEW_APPS_URI, and the system starts the job that draws its icon into the theme (app.data.PackRefreshJob).
 * Without it the app kept its own icon among HomeTint's until HomeTint was opened or looked by itself, up to a day later.
 *
 * Only new apps, not updated ones: a job is one of few HomeTint may run in a day, and new icons have the launcher draw all
 * of its own again.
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
                    if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false) || !iconsInPlace() || !onHomeScreen(ctx, intent)) return;
                    h.removeCallbacks(tell);
                    h.postDelayed(tell, TOGETHER_MS);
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

    /** Whether the app told of in [intent] has an entry in the launcher, for the phone's user or in a profile of theirs. */
    static boolean onHomeScreen(Context ctx, Intent intent) {
        Uri data = intent.getData();
        LauncherApps apps = ctx.getSystemService(LauncherApps.class);
        if (data == null || apps == null) return false;
        UserHandle user = UserHandle.getUserHandleForUid(intent.getIntExtra(Intent.EXTRA_UID, 0));
        if (!apps.getProfiles().contains(user)) return false;
        for (LauncherActivityInfo a : apps.getActivityList(data.getSchemeSpecificPart(), user)) {
            // (Android's stand-in for an app without an entry of its own.)
            if (!"android.app.AppDetailsActivity".equals(a.getName())) return true;
        }
        return false;
    }

    private static void tell(Context ctx) {
        try {
            ctx.getContentResolver().notifyChange(Uri.parse(Keys.NEW_APPS_URI), null);
        } catch (Throwable t) {
            ModuleMain.log("HomeTint not told of a new app: " + t);
        }
    }
}
