// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.os.SystemClock;
import android.util.Log;
import androidx.annotation.NonNull;
import io.github.libxposed.api.XposedModule;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.Keys;

/** libxposed API 102 entry; scope: the system launcher's main process. */
public final class ModuleMain extends XposedModule {
    static final String TAG = "HomeTint";
    static volatile ModuleMain self;
    private volatile String process;
    private ClassLoader launcherCl;
    private volatile boolean installed;
    private volatile boolean guardDisabled;
    private volatile String installError;

    @Override
    public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
        self = this;
        process = param.getProcessName();
    }

    /**
     * system_server (scope "system", asked for only on HyperOS): keeps the icons HomeTint writes as a theme from being
     * reverted (ThemeGuard) and tells it of new apps (SystemNewApps); nothing on other systems.
     */
    @Override
    public void onSystemServerStarting(@NonNull SystemServerStartingParam param) {
        try {
            if (ThemeGuard.install(this, param.getClassLoader())) SystemNewApps.watch();
        } catch (Throwable t) {
            log(Log.ERROR, "system server: " + t, t);
        }
    }

    @Override
    public void onPackageReady(@NonNull PackageReadyParam param) {
        String pkg = param.getPackageName();
        if (!(Keys.LAUNCHERS.contains(pkg) || Keys.PACK_LAUNCHERS.contains(pkg)) || !param.isFirstPackage()) return;
        if (process != null && !process.equals(pkg)) return;
        launcher = pkg;
        launcherApk = param.getApplicationInfo().sourceDir;
        long t0 = SystemClock.elapsedRealtimeNanos();
        CrashGuard.init(param.getApplicationInfo());
        synchronized (this) {
            launcherCl = param.getClassLoader();
        }
        LiveConfig.init(this);
        // Status for the settings app, also (especially) while the crash guard keeps the icon hooks out.
        Bridge.install(this);
        install(false);
        startupMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f;
    }

    /** The launcher package this process runs (one of Keys.LAUNCHERS or Keys.PACK_LAUNCHERS). */
    static volatile String launcher = Keys.LAUNCHER;
    /** The launcher's file; null until it is known. */
    static volatile String launcherApk;

    /** OplusLauncher (ColorOS): the full hooks; any other launcher is Launcher3-based. */
    static boolean oplus() {
        return Keys.LAUNCHER.equals(launcher);
    }

    /** Time the module added to the launcher's start (crash guard, bridge, hooks), for the log export. */
    static volatile float startupMs;

    boolean isInstalled() {
        return installed;
    }

    boolean isGuardDisabled() {
        return guardDisabled;
    }

    String installError() {
        return installError;
    }

    /**
     * Installs the hooks unless the crash guard says no. Runs at launcher start and again (live) when the settings
     * app re-arms a guard that switched the module off; a live install then rebuilds the icons in place.
     */
    synchronized void install(boolean live) {
        if (installed || launcherCl == null) return;
        if (!CrashGuard.enter(LiveConfig.guardReset())) {
            guardDisabled = true;
            if (!live) log("disabled: the launcher crashed repeatedly with the module; re-arm it in the settings app");
            return;
        }
        guardDisabled = false;
        try {
            if (oplus()) {
                Hooks.install(this, launcherCl);
                MonoLayer.warmUp();
            }
            else if (Keys.PACK_LAUNCHERS.contains(launcher)) PackLaunchers.install(this, launcherCl);
            else Launcher3Hooks.install(this, launcherCl);
            LauncherMenu.install(this, launcherCl);
            installed = true;
            installError = null;
            log("hooks installed" + (live ? " (re-armed)" : "") + " for " + launcher + ", v" + BuildConfig.VERSION_NAME
                    + " (" + BuildConfig.VERSION_CODE + "; API "
                    + getApiVersion() + ", " + getFrameworkName() + " " + getFrameworkVersion() + ")");
            if (live) LiveConfig.refreshSoon();
        } catch (Throwable t) {
            installError = String.valueOf(t.getMessage());
            log(Log.ERROR, "install failed: " + t, t);
        }
    }

    static void log(String msg) {
        log(Log.INFO, msg, (Throwable) null);
    }

    static void log(int priority, String msg, Throwable t) {
        LogBuffer.add(priority, msg, t);
        ModuleMain m = self;
        if (m == null) {
            Log.println(priority, TAG, msg);
            return;
        }
        if (t == null) m.log(priority, TAG, msg);
        else m.log(priority, TAG, msg, t);
    }

    static void debug(String msg) {
        if (LiveConfig.rules().debug) log(Log.DEBUG, msg, (Throwable) null);
    }
}
