// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.content.pm.LauncherApps;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.UserHandle;
import moe.shiomi.hometint.core.Keys;

/**
 * An app just installed has no icon from HomeTint yet: the launcher is only given those of the apps there were. So the
 * settings app is told, and publishes again with the ones it has for it (StatusProvider). Where the system doesn't let the
 * launcher start it (ColorOS may not), a job of its own is started by the system (Keys.NEW_APPS_URI).
 */
final class NewApps {
    private NewApps() {}

    /** Apps restored or installed together are told of once. */
    private static final long TOGETHER_MS = 3_000;

    static void watch(Context ctx) {
        try {
            // (A LauncherApps of its own: PackLaunchers tells the launcher's listeners in the launcher's.)
            Context own = ctx.createConfigurationContext(ctx.getResources().getConfiguration());
            LauncherApps apps = own.getSystemService(LauncherApps.class);
            if (apps == null) return;
            HandlerThread thread = new HandlerThread("HomeTint-apps");
            thread.start();
            Handler h = new Handler(thread.getLooper());
            Runnable tell = () -> tell(ctx);
            apps.registerCallback(new Added() {
                @Override
                public void onPackageAdded(String pkg, UserHandle user) {
                    // (It has one already: installed again, or in another profile.)
                    if (!LiveConfig.stamps().appPart(pkg).isEmpty()) return;
                    h.removeCallbacks(tell);
                    h.postDelayed(tell, TOGETHER_MS);
                }
            }, h);
        } catch (RuntimeException e) {
            ModuleMain.log("new apps get their icons once HomeTint looks: " + e);
        }
    }

    private static void tell(Context ctx) {
        try {
            ctx.getContentResolver().call(Uri.parse("content://" + Keys.STATUS_AUTHORITY), Keys.ASK_PUBLISH, null, null);
        } catch (RuntimeException e) {
            // (Not started for it: by the system then.)
            try {
                ctx.getContentResolver().notifyChange(Uri.parse(Keys.NEW_APPS_URI), null);
            } catch (RuntimeException gone) {
                ModuleMain.log("HomeTint not told of a new app: " + gone);
            }
        }
    }

    private abstract static class Added extends LauncherApps.Callback {
        @Override
        public void onPackageRemoved(String pkg, UserHandle user) {}

        @Override
        public void onPackageChanged(String pkg, UserHandle user) {}

        @Override
        public void onPackagesAvailable(String[] pkgs, UserHandle user, boolean replacing) {}

        @Override
        public void onPackagesUnavailable(String[] pkgs, UserHandle user, boolean replacing) {}
    }
}
