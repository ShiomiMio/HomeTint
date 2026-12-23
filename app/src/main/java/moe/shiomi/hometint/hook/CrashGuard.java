// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import moe.shiomi.hometint.BuildConfig;
import moe.shiomi.hometint.core.Keys;

/**
 * Stops the module from loading after the launcher crashed repeatedly with it, so a bad hook can never put the
 * launcher (and, via ColorOS' crash rescue, the whole phone) into a restart loop.
 *
 * <p>Only real crashes count: the previous run's ApplicationExitInfo says REASON_CRASH / REASON_CRASH_NATIVE, or it
 * died right after an uncaught exception (marker). Force-stops, updates, low-memory kills and reboots don't count.
 * The module disables itself after MAX_STREAK crashes with no successful start in between (a start succeeds when the
 * launcher has bound its workspace, or has stayed up for ALIVE_MS: with a third-party home app the system launcher
 * only hosts recents and never binds), or MAX_RECENT crashes within RECENT_MS. It stays off until the settings app
 * re-arms it (remote preference guard_reset) or a new module version is installed.
 */
final class CrashGuard {
    private CrashGuard() {}

    private static final int MAX_STREAK = 2;
    private static final int MAX_RECENT = 3;
    private static final long RECENT_MS = 10 * 60_000;
    private static final long ALIVE_MS = 60_000;
    private static final long MARK_TO_EXIT_MS = 10_000;
    private static final int REASON_CRASH = 4; // ApplicationExitInfo.REASON_CRASH
    private static final int REASON_CRASH_NATIVE = 5; // ApplicationExitInfo.REASON_CRASH_NATIVE

    private static volatile File dir;
    private static volatile boolean startupDone;
    private static boolean aliveTimerStarted;
    private static boolean markerHooked;

    /** Contents of crash_guard (key=value lines). */
    private static final class State {
        boolean disabled;
        int streak;
        final List<Long> crashes = new ArrayList<>();
        /** The last run that loaded the module, and whether it finished starting. */
        int pid;
        long start;
        boolean started;
        /** How often the phone had been started by then (Settings.Global.BOOT_COUNT); 0: not known. */
        int boot;
        /** Module version and settings-app reset stamp this state belongs to; either changing re-arms the guard. */
        long version;
        long reset;

        State() {}

        static State read(File f) {
            State s = new State();
            try {
                for (String line : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
                    int eq = line.indexOf('=');
                    if (eq < 0) continue;
                    String v = line.substring(eq + 1).trim();
                    switch (line.substring(0, eq).trim()) {
                        case "disabled": s.disabled = v.equals("1"); break;
                        case "streak": s.streak = Integer.parseInt(v); break;
                        case "crashes":
                            for (String t : v.split(",")) if (!t.isEmpty()) s.crashes.add(Long.parseLong(t));
                            break;
                        case "pid": s.pid = Integer.parseInt(v); break;
                        case "start": s.start = Long.parseLong(v); break;
                        case "started": s.started = v.equals("1"); break;
                        case "boot": s.boot = Integer.parseInt(v); break;
                        case "version": s.version = Long.parseLong(v); break;
                        case "reset": s.reset = Long.parseLong(v); break;
                        default: break;
                    }
                }
            } catch (NoSuchFileException ignored) {
                s.version = BuildConfig.VERSION_CODE;
            } catch (Throwable t) {
                ModuleMain.log("crash guard read failed: " + t);
            }
            return s;
        }

        void write(File f) {
            StringBuilder b = new StringBuilder();
            if (disabled) b.append("disabled=1\n");
            b.append("streak=").append(streak).append("\ncrashes=");
            for (int i = 0; i < crashes.size(); i++) b.append(i > 0 ? "," : "").append(crashes.get(i));
            b.append("\npid=").append(pid).append("\nstart=").append(start)
                    .append("\nstarted=").append(started ? 1 : 0)
                    .append("\nboot=").append(boot)
                    .append("\nversion=").append(version).append("\nreset=").append(reset).append('\n');
            try {
                replace(f, b.toString());
            } catch (Throwable t) {
                ModuleMain.log("crash guard write failed: " + t);
            }
        }
    }

    /**
     * Gives a file in {@link #dir} a new text, all of it or none: the launcher may be stopped at any moment. With the
     * storage full there is no room for a second file, but what the old one takes up can still be written over.
     */
    static void replace(File f, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        File tmp = new File(f.getPath() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(b);
                out.getFD().sync();
            }
            if (!tmp.renameTo(f)) throw new IOException("rename failed");
        } catch (IOException e) {
            tmp.delete();
            if (!f.isFile()) throw e;
            try (RandomAccessFile out = new RandomAccessFile(f, "rw")) {
                out.write(b);
                out.setLength(b.length);
                out.getFD().sync();
            }
        }
    }

    /** The launcher's device-protected files dir (readable before the user unlocks). */
    static void init(ApplicationInfo info) {
        String base = info != null && info.deviceProtectedDataDir != null
                ? info.deviceProtectedDataDir
                : "/data/user_de/" + android.os.Process.myUid() / 100000 + "/" + ModuleMain.launcher;
        dir = new File(base, "files/hometint");
    }

    static File dir() {
        File d = dir;
        if (d == null) {
            init(null);
            d = dir;
        }
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    /**
     * Called before any hook is installed, once per launcher start and again when the settings app asks to re-arm;
     * false means the module must stay out.
     */
    static synchronized boolean enter(long resetStamp) {
        File f = file("crash_guard");
        State s = State.read(f);
        int me = android.os.Process.myPid();
        long now = System.currentTimeMillis();
        // (Read again: this start writes over the other one.)
        if (s.pid != me) last = State.read(f);
        if (s.version != BuildConfig.VERSION_CODE || resetStamp > s.reset) {
            if (s.disabled || s.streak > 0) {
                ModuleMain.log(s.version != BuildConfig.VERSION_CODE ? "new module version, crash guard re-armed"
                        : "crash guard re-armed from the settings app");
            }
            s.disabled = false;
            s.streak = 0;
            s.crashes.clear();
            s.version = BuildConfig.VERSION_CODE;
            s.reset = Math.max(s.reset, resetStamp);
            if (s.pid == me) s.pid = 0;
        }
        if (s.disabled) {
            s.write(f);
            PackLaunchers.forgetDrawn();
            return false;
        }
        if (s.pid > 0 && s.pid != me) {
            long crashedAt = crashTime(s.pid, s.start);
            if (crashedAt > 0) {
                s.streak++;
                s.crashes.add(crashedAt);
                ModuleMain.log("crash counted: launcher pid " + s.pid + " crashed " + (s.started ? "after" : "before")
                        + " it finished starting; streak " + s.streak);
            }
        }
        file("crash_mark").delete();
        s.crashes.removeIf(t -> now - t > RECENT_MS);
        if (s.streak >= MAX_STREAK || s.crashes.size() >= MAX_RECENT) {
            s.disabled = true;
            s.pid = 0;
            s.write(f);
            PackLaunchers.forgetDrawn();
            notice();
            return false;
        }
        s.pid = me;
        s.start = now;
        s.started = false;
        s.write(f);
        markUncaughtCrashes(me);
        if (!aliveTimerStarted) {
            aliveTimerStarted = true;
            Thread alive = new Thread(() -> {
                try {
                    Thread.sleep(ALIVE_MS);
                } catch (InterruptedException ignored) {
                }
                finish("launcher up for " + ALIVE_MS / 1000 + " s");
            }, "HomeTintCrashGuard");
            alive.setDaemon(true);
            alive.start();
        }
        return true;
    }

    /** The state the last run left, before this one changed it. */
    private static State last = new State();

    /**
     * Whether the launcher ran without the module after its last run with it (switched off in LSPosed for a while): what
     * it drew then is its own.
     */
    static boolean ranWithout(Context ctx) {
        int pid;
        long start;
        int boot;
        synchronized (CrashGuard.class) {
            pid = last.pid;
            start = last.start;
            boot = last.boot;
        }
        android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
        if (pid <= 0 || am == null) return false;
        long now = System.currentTimeMillis();
        List<Integer> ended = new ArrayList<>();
        for (android.app.ApplicationExitInfo e : am.getHistoricalProcessExitReasons(null, 0, 0)) {
            // (Not one from a time the clock was ahead: it would count at every start until then.)
            if (ModuleMain.launcher.equals(e.getProcessName()) && e.getTimestamp() >= start && e.getTimestamp() <= now) ended.add(e.getPid());
        }
        return ranWithout(pid, ended, boot > 0 ? bootCount(ctx) - boot : 0);
    }

    /**
     * The same from the run with the module, [pid], the runs that [ended] since it began and how often the phone was
     * started since. (A run that ends as the phone shuts down leaves no record: one that has a record was followed by
     * another before the phone was started again.)
     */
    static boolean ranWithout(int pid, List<Integer> ended, int boots) {
        for (int e : ended) if (e != pid) return true;
        return boots > 1 || boots == 1 && !ended.isEmpty();
    }

    private static int bootCount(Context ctx) {
        return android.provider.Settings.Global.getInt(ctx.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 0);
    }

    /** The launcher finished binding its workspace: this start succeeded, so earlier crashes no longer chain. */
    static void startupFinished() {
        if (startupDone) return;
        Thread t = new Thread(() -> finish("launcher started"), "HomeTintCrashGuard");
        t.setDaemon(true);
        t.start();
    }

    private static synchronized void finish(String why) {
        if (startupDone) return;
        File f = file("crash_guard");
        State s = State.read(f);
        if (s.pid != android.os.Process.myPid() || s.disabled) return;
        startupDone = true;
        s.streak = 0;
        s.started = true;
        Context ctx = StatusReport.application();
        if (ctx != null) s.boot = bootCount(ctx);
        s.write(f);
        ModuleMain.log(why + ", crash streak cleared");
    }

    /** When the given earlier run crashed, or 0 if it ended any other way (or nothing is known about it). */
    private static long crashTime(int pid, long start) {
        File mark = file("crash_mark");
        long marked = readInt(mark) == pid ? mark.lastModified() : 0;
        long exited = 0;
        try {
            Class<?> cAm = Class.forName("android.app.ActivityManager");
            Object am = Ref.callStatic(cAm, "getService");
            Method m = Ref.method(am.getClass(), "getHistoricalProcessExitReasons",
                    String.class, int.class, int.class, int.class);
            Object slice = m.invoke(am, ModuleMain.launcher, pid, 0, android.os.Process.myUid() / 100000);
            for (Object info : (List<?>) Ref.call(slice, "getList")) {
                int reason = (Integer) Ref.call(info, "getReason");
                long when = (Long) Ref.call(info, "getTimestamp");
                if (when < start) continue;
                if (reason == REASON_CRASH || reason == REASON_CRASH_NATIVE) {
                    ModuleMain.log("launcher pid " + pid + " crashed (" + (reason == REASON_CRASH ? "java" : "native")
                            + (marked > 0 ? ", uncaught-exception marker present" : "") + ")");
                    return when;
                }
                exited = when;
            }
        } catch (Throwable t) {
            ModuleMain.log("exit reason lookup failed: " + t);
        }
        // Some handlers kill the process themselves, so the system may not call it a crash; an exception the
        // process survived for a while (and then was stopped) doesn't count.
        if (marked > 0 && (exited == 0 || exited - marked < MARK_TO_EXIT_MS)) {
            ModuleMain.log("launcher pid " + pid + " died of an uncaught exception");
            return marked;
        }
        return 0;
    }

    /**
     * Leaves a marker for the next start when a thread of this process dies of an uncaught exception, plus its stack
     * trace for the log export. Hooked at Thread.dispatchUncaughtException because the launcher installs its own
     * handlers, which skip the default one.
     */
    // Hooked through LSPosed inside the launcher, whose own target SDK applies there (and LSPosed lifts the hidden-API
    // checks for modules), not this app's.
    @SuppressLint({"SoonBlockedPrivateApi", "DiscouragedPrivateApi"})
    private static void markUncaughtCrashes(int pid) {
        if (markerHooked) return;
        markerHooked = true;
        try {
            Method m = Thread.class.getDeclaredMethod("dispatchUncaughtException", Throwable.class);
            byte[] mark = Integer.toString(pid).getBytes(StandardCharsets.UTF_8);
            ModuleMain.self.hook(m).intercept(chain -> {
                try (FileOutputStream out = new FileOutputStream(file("crash_mark"))) {
                    out.write(mark);
                } catch (Throwable ignored) {
                }
                try (FileOutputStream out = new FileOutputStream(file("last_crash"))) {
                    String trace = "pid " + pid + ", thread " + Thread.currentThread().getName() + "\n"
                            + android.util.Log.getStackTraceString((Throwable) chain.getArg(0));
                    if (trace.length() > MAX_TRACE) trace = trace.substring(0, MAX_TRACE) + "…";
                    out.write(trace.getBytes(StandardCharsets.UTF_8));
                } catch (Throwable ignored) {
                }
                return chain.proceed();
            });
        } catch (Throwable t) {
            ModuleMain.log("uncaught-exception marker unavailable: " + t);
        }
    }

    private static final int MAX_TRACE = 32 * 1024;
    private static final String[] EXIT_REASONS = {"unknown", "exit self", "signaled", "low memory", "crash",
            "native crash", "ANR", "initialization failure", "permission change", "excessive resource usage",
            "user requested", "user stopped", "dependency died", "other", "freezer", "package state change",
            "package updated"};

    /** Guard state, the last uncaught crash and the launcher's recent exit reasons, for the log export. */
    static String report(Context ctx) {
        StringBuilder b = new StringBuilder();
        b.append("crash guard: ").append(readText(file("crash_guard")).trim().replace('\n', ' ')).append('\n');
        File crash = file("last_crash");
        if (crash.isFile()) {
            b.append(String.format(Locale.ROOT, "last uncaught exception (%tF %<tT):%n", crash.lastModified()))
                    .append(readText(crash)).append('\n');
        }
        try {
            android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
            b.append("recent launcher exits:\n");
            for (android.app.ApplicationExitInfo e : am.getHistoricalProcessExitReasons(null, 0, 6)) {
                int r = e.getReason();
                b.append(String.format(Locale.ROOT, "  %tF %<tT pid %d: %s, status %d%s%n", e.getTimestamp(), e.getPid(),
                        r >= 0 && r < EXIT_REASONS.length ? EXIT_REASONS[r] : "reason " + r, e.getStatus(),
                        e.getDescription() != null ? ", " + e.getDescription() : ""));
            }
        } catch (Throwable t) {
            b.append("exit reasons unavailable: ").append(t).append('\n');
        }
        return b.toString();
    }

    private static String readText(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    /** Toast once the launcher is up (this runs before Application.onCreate), and tell the settings app. */
    private static void notice() {
        ModuleMain.log("disabled after repeated launcher crashes");
        try {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    Context ctx = StatusReport.application();
                    if (ctx == null) return;
                    Toast.makeText(ctx, noticeText(Locale.getDefault()), Toast.LENGTH_LONG).show();
                } catch (Throwable t) {
                    ModuleMain.log("crash guard notice failed: " + t);
                }
            }, 5000);
        } catch (Throwable t) {
            ModuleMain.log("crash guard notice failed: " + t);
        }
    }

    /** The module's resources aren't available inside the launcher, so the notice carries its own translations. */
    private static String noticeText(Locale l) {
        String lang = l.getLanguage();
        if (lang.equals("ja")) {
            return "HomeTint：ランチャーが繰り返しクラッシュしたため、モジュールを停止しました。モジュールのアプリから再度有効にできます。";
        }
        if (lang.equals("zh")) {
            boolean hant = "Hant".equals(l.getScript()) || "TW".equals(l.getCountry()) || "HK".equals(l.getCountry())
                    || "MO".equals(l.getCountry());
            return hant ? "HomeTint：桌面一再停止運作，模組已自動停用。開啟模組應用程式可重新啟用。"
                    : "HomeTint：桌面反复崩溃，模块已自动停用。打开模块应用可重新启用。";
        }
        return "HomeTint: the launcher kept crashing, so the module turned itself off. Open the module app to turn it back on.";
    }

    private static File file(String name) {
        return new File(dir(), name);
    }

    private static int readInt(File f) {
        try {
            return Integer.parseInt(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim());
        } catch (Throwable t) {
            return 0;
        }
    }
}
