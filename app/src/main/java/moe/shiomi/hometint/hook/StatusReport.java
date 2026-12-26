// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.RequiresApi;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.BridgeBroadcast;
import moe.shiomi.hometint.core.Keys;

/**
 * The launcher's application context, and the bridge's answers by broadcast. (Pushing reports from here to the settings
 * app doesn't work on ColorOS — the launcher may not start the app's process — and one kept there could be an old one,
 * so the app pulls its status through {@link Bridge} instead.)
 */
final class StatusReport {
    private StatusReport() {}

    // The launcher's Application, from inside its process (hook code has no Context of its own).
    @SuppressLint("PrivateApi")
    static Context application() {
        try {
            return (Context) Ref.callStatic(Class.forName("android.app.ActivityThread"), "currentApplication");
        } catch (Throwable t) {
            return null;
        }
    }

    /** The bridge's answer to a method and its argument; null for none. */
    interface Answers {
        Bundle to(String method, String arg);
    }

    /**
     * Answers the settings app by broadcast where the launcher's provider lets no app ask ({@link BridgeBroadcast}). As the
     * bridge itself, also while the crash guard keeps the icon hooks out or they failed to install.
     */
    static void listen(Answers answers) {
        // (Before Android 14 a receiver can't tell who asks; no launcher there closes its provider.)
        if (Build.VERSION.SDK_INT < 34) return;
        // (The launcher has its Application once its main thread gets to this.)
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            @RequiresApi(34)
            public void run() {
                register(answers);
            }
        });
    }

    @RequiresApi(34)
    private static void register(Answers answers) {
        try {
            Context ctx = application();
            if (ctx == null) throw new IllegalStateException("no application");
            // (The launcher may start before the first unlock, when the system leaves out providers that can't run yet.)
            ProviderInfo provider = ctx.getPackageManager().resolveContentProvider(Keys.bridgeAuthority(ModuleMain.launcher),
                    PackageManager.MATCH_DIRECT_BOOT_AWARE | PackageManager.MATCH_DIRECT_BOOT_UNAWARE);
            if (BridgeBroadcast.needed(provider)) {
                ctx.registerReceiver(new Asked(answers), new IntentFilter(BridgeBroadcast.ACTION), Context.RECEIVER_EXPORTED);
            }
        } catch (Throwable t) {
            ModuleMain.log("status bridge unavailable: " + t);
        }
    }

    @RequiresApi(34)
    private static final class Asked extends BroadcastReceiver {
        private final Answers answers;

        Asked(Answers answers) {
            this.answers = answers;
        }

        @Override
        public void onReceive(Context ctx, Intent asked) {
            // (Only the settings app, which has the system say who it is.)
            if (!BuildConfig.APPLICATION_ID.equals(getSentFromPackage())) return;
            PendingResult result = goAsync();
            // (A plate to draw or a database to read: not on the launcher's main thread, as a provider's calls aren't.)
            new Thread(() -> {
                try {
                    Bundle b = answers.to(asked.getStringExtra(BridgeBroadcast.METHOD), asked.getStringExtra(BridgeBroadcast.ARG));
                    if (b != null) result.setResult(Activity.RESULT_OK, null, b);
                } catch (Throwable t) {
                    ModuleMain.log("status bridge: " + t);
                } finally {
                    result.finish();
                }
            }, "HomeTint-bridge").start();
        }
    }
}
