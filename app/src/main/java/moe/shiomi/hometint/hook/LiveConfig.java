// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.InputStream;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import android.graphics.Rect;
import android.graphics.Paint;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import moe.shiomi.hometint.core.ColorLook;
import moe.shiomi.hometint.core.Keys;
import moe.shiomi.hometint.core.Resolver;
import moe.shiomi.hometint.core.Rules;

/**
 * Configuration as published by the settings app through LSPosed (remote preferences + remote files).
 * Edits arrive live: the icon cache is rebuilt in place, the launcher keeps running.
 */
final class LiveConfig {
    private LiveConfig() {}

    private static final long REFRESH_DELAY_MS = 400;
    private static volatile SharedPreferences prefs;
    private static volatile Rules rules = Rules.DEFAULT;
    private static volatile ClassLoader launcherCl;
    private static ModuleMain module;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Runnable refresh = LiveConfig::refreshLauncher;
    /**
     * Decoded uploads by file id, up to 12 MB (a whole rebuild reads every mask; with 4 MB, about 20 masks, nearly all
     * were read again). Ids are content hashes, so entries stay valid across config changes; only "missing" is
     * forgotten then (the file may have been uploaded since).
     */
    static final android.util.LruCache<String, Object> files = new android.util.LruCache<String, Object>(12 << 20) {
        @Override
        protected int sizeOf(String key, Object value) {
            return value instanceof Bitmap ? ((Bitmap) value).getAllocationByteCount() : 1;
        }
    };

    /** A remote file couldn't be read for the icon being built on this thread (see MonoLayer.attach). */
    private static final ThreadLocal<boolean[]> fileFailed = ThreadLocal.withInitial(() -> new boolean[1]);

    /** The settings the icon being built on this thread began with. */
    private static final ThreadLocal<moe.shiomi.hometint.core.IconStamps> begunWith = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> begunAtNight = new ThreadLocal<>();

    static void beginIcon() {
        fileFailed.get()[0] = false;
        begunWith.set(stamps);
        begunAtNight.set(night);
    }

    /** Whether the icon isn't the one its app is to have: a file missing, or new settings read while it was made. */
    static boolean iconFileFailed() {
        return fileFailed.get()[0] || begunWith.get() != stamps;
    }

    /**
     * The apps whose icon was made without a file that couldn't be read (a framework not answering yet): their icon state
     * says so until the launcher starts again, so an icon it stored is then made anew.
     */
    static final java.util.Set<String> incomplete = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** In the icon state of the apps in [incomplete]; with a number that goes up with each new setting, so they are made anew then too. */
    static final String UNREAD = "-u";
    private static volatile int reloads;

    /**
     * Launcher3: the app whose icon was last made on this thread, and what it was made with. The launcher asks for the
     * app's state next, and stores the icon with that: settings read in between are not the ones it was made with.
     */
    private static final ThreadLocal<Object[]> last = new ThreadLocal<>();

    /** Whether app [pkg]'s icon, just made on this thread, was made with other settings, or for the other mode, than there are now. */
    static boolean outdated(String pkg) {
        Object[] made = last.get();
        if (made == null || !made[0].equals(pkg)) return false;
        last.remove();
        return made[1] != stamps || (Boolean) made[2] != night;
    }

    /** The icon being built on this thread (beginIcon) is done: app [pkg]'s. */
    static void endIcon(String pkg) {
        last.set(new Object[]{pkg, begunWith.get(), begunAtNight.get()});
        if (!iconFileFailed()) incomplete.remove(pkg);
        else if (incomplete.add(pkg)) PackLaunchers.notDrawn();
    }
    private static final Object MISSING = new Object();

    private static volatile long guardReset;
    private static volatile long restart;

    /** Config keys written together arrive one by one; this long after the last one, the config is read once. */
    private static final long RELOAD_DELAY_MS = 50;

    /** The icon pack chosen in HomeTint (Keys.ICON_PACK) at the last reload. */
    private static volatile String iconPack = "";

    private static final Runnable reloadSoon = () -> {
        long before = rules.stamp;
        String packBefore = iconPack;
        reload();
        if (rules.stamp != before || !iconPack.equals(packBefore)) {
            ModuleMain.log("config changed (stamp " + rules.stamp + "), refreshing icons");
            refreshSoon();
        }
    };

    /** Kept strongly: SharedPreferences holds listeners weakly. */
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener = (p, key) -> {
        if (Keys.RESTART.equals(key)) {
            long before = restart;
            restart = readLong(Keys.RESTART);
            if (restart > before) restartSoon();
            return;
        }
        if (Keys.GUARD_RESET.equals(key)) {
            long before = guardReset;
            guardReset = readGuardReset();
            ModuleMain m = module;
            if (guardReset > before && m != null) {
                Thread t = new Thread(() -> m.install(true), "HomeTintRearm");
                t.setDaemon(true);
                t.start();
            }
            return;
        }
        // A publish writes every config key at once, and each one is told here: one reload after the last of them.
        main.removeCallbacks(reloadSoon);
        main.postDelayed(reloadSoon, RELOAD_DELAY_MS);
    };


    static void refreshSoon() {
        main.removeCallbacks(refresh);
        main.postDelayed(refresh, REFRESH_DELAY_MS);
    }

    static long guardReset() {
        return guardReset;
    }

    private static long readGuardReset() {
        return readLong(Keys.GUARD_RESET);
    }

    private static long readLong(String key) {
        try {
            SharedPreferences p = prefs;
            return p == null ? 0 : p.getLong(key, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Restarts the launcher (see restartLauncher) after the current binder call or preference change has been answered. */
    static void restartSoon() {
        main.postDelayed(LiveConfig::restartLauncher, 300);
    }

    /**
     * Requested from the settings app: end the process; the system restarts the launcher (an exit by signal, which
     * the crash guard doesn't count as a crash). The icon cache stays: its entries carry the config stamp, so stale
     * ones rebuild by themselves, while deleting it would make the launcher rebuild every ART+ icon at once. (vivo's
     * entries have no stamp: PackLaunchers writes down what its database may not have yet.)
     */
    private static void restartLauncher() {
        ModuleMain.log("restart requested by the settings app");
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    static final Resolver.Files FILES = id -> {
        Object v = files.get(id);
        if (v == null) {
            if (module == null) return null;
            try {
                byte[] bytes = remoteFile(id);
                Bitmap b = bytes == null ? null : decodeMask(bytes);
                v = b != null ? b : MISSING;
                if (bytes == null) ModuleMain.log("icon file " + id + " missing");
            } catch (Throwable t) {
                // e.g. the framework not answering yet: not remembered, and the icon is rebuilt on the next start.
                fileFailed.get()[0] = true;
                ModuleMain.log("icon file " + id + " unavailable: " + t);
                return null;
            }
            files.put(id, v);
            forAWhile();
        }
        return v == MISSING ? null : (Bitmap) v;
    };

    /** The names of the files HomeTint has published, as last asked for (null: no answer), and when that was. */
    private static java.util.Set<String> published;
    private static long publishedAt;
    /** A rebuild reads hundreds of files: whether one is there isn't asked for each. */
    private static final long LIST_MS = 2_000;

    /**
     * Published file [id]; null when it isn't there. The framework says that also while it can't answer (it was stopped, or
     * is starting): then this throws, and the icon is made again later. Its list of files tells the two apart.
     */
    private static byte[] remoteFile(String id) throws IOException {
        ParcelFileDescriptor d = null;
        try {
            d = module.openRemoteFile(id);
        } catch (java.io.FileNotFoundException e) {
            // (Told apart below.)
        }
        if (d != null) try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(d)) {
            return readLimited(in);
        }
        java.util.Set<String> all = published();
        if (all == null || all.contains(id)) throw new IOException("the framework doesn't answer");
        return null;
    }

    private static synchronized java.util.Set<String> published() {
        long now = android.os.SystemClock.uptimeMillis();
        if (publishedAt != 0 && now - publishedAt < LIST_MS) return published;
        try {
            String[] names = module.listRemoteFiles();
            published = names == null ? null : new java.util.HashSet<>(java.util.Arrays.asList(names));
        } catch (Throwable t) {
            // (An error of the framework's own when it is gone.)
            published = null;
        }
        publishedAt = now;
        return published;
    }

    private static final int MAX_FILE_BYTES = 8 << 20;

    private static byte[] readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        for (int n; (n = in.read(buf)) >= 0; ) {
            if (out.size() + n > MAX_FILE_BYTES) throw new IOException("mask file too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /**
     * A mask as the glyph needs it: only its alpha counts (it is drawn white, SRC_IN), at most Keys.MASK_MAX pixels.
     * Decoded masks stay cached for every icon that uses them, so a full-size image (older uploads, any size) would
     * otherwise cost width*height*4 bytes each inside the launcher; this keeps one byte per pixel at a bounded size.
     */
    static Bitmap decodeMask(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        int big = Math.max(bounds.outWidth, bounds.outHeight);
        if (big <= 0) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 1;
        while (big / (o.inSampleSize * 2) >= Keys.MASK_MAX) o.inSampleSize *= 2;
        Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        float k = Math.min(1f, Keys.MASK_MAX / (float) Math.max(w, h));
        int tw = Math.max(1, Math.round(w * k)), th = Math.max(1, Math.round(h * k));
        Bitmap alpha = Bitmap.createBitmap(tw, th, Bitmap.Config.ALPHA_8);
        new Canvas(alpha).drawBitmap(b, null, new Rect(0, 0, tw, th), new Paint(Paint.FILTER_BITMAP_FLAG));
        b.recycle();
        return alpha;
    }

    static void init(ModuleMain m) {
        module = m;
        try {
            SharedPreferences p = m.getRemotePreferences(Keys.GROUP);
            p.registerOnSharedPreferenceChangeListener(listener);
            prefs = p;
        } catch (Throwable t) {
            ModuleMain.log("remote preferences unavailable, using defaults: " + t);
        }
        guardReset = readGuardReset();
        restart = readLong(Keys.RESTART);
        reload();
    }

    static void attach(ClassLoader cl) {
        launcherCl = cl;
    }

    /** The rules, with library Monet calendars' pictures for today (LibraryLive.today). */
    static Rules rules() {
        return LibraryLive.today(rules);
    }

    static SharedPreferences prefs() {
        return prefs;
    }

    /**
     * A colour icon for one target: its remote file, its picture for dark mode (null: none), whether it is cut to the
     * system's shape, and its adaptive icon's two layers (null: none).
     */
    static final class ColorIcon {
        // (Package-private, not private: no synthetic accessors. Draw with bitmap(), which picks by mode.)
        final String file;
        final String dark;
        /** Its library has it cut to the system's icon shape. */
        final boolean cut;
        /** The launcher has to cut it: not one with a look (Keys.COLOR_LOOK), which bitmap() gives its outline. */
        final boolean shaped;
        final String foreground;
        final String background;

        ColorIcon(String file, String dark, boolean cut, String foreground, String background) {
            this.file = file;
            this.dark = dark;
            this.cut = cut;
            this.shaped = cut && look == null;
            this.foreground = foreground;
            this.background = background;
        }

        ColorIcon(String file, String dark, boolean cut) {
            this(file, dark, cut, null, null);
        }

        /**
         * The foreground and background (108 dp layers) to draw instead of the picture, for an icon [size] px a side; null
         * when it has none, they can't be read, or it shows its picture for dark mode, which has no layers; with a look it is
         * one picture.
         */
        Bitmap[] layers(int size) {
            if (look != null || foreground == null || background == null || dark != null && night && colorFile(dark, size) != null) return null;
            int side = size * 3 / 2;
            Bitmap front = colorFile(foreground, side), back = colorFile(background, side);
            return front == null || back == null ? null : new Bitmap[]{front, back};
        }

        /**
         * The picture to draw now, [size] px a side at most: the one for dark mode while the launcher is in dark mode,
         * when there is one and it can be read, else the icon's (null when that can't be read). In the shape and at the size
         * set for every colour icon (Keys.COLOR_LOOK).
         */
        Bitmap bitmap(int size) {
            Bitmap b = picture(size);
            ColorLook l = look;
            if (b == null || l == null) return b;
            int side = Math.max(size, Math.max(b.getWidth(), b.getHeight()));
            Bitmap out = l.draw(b, side, cut, () -> ColorLayer.trimmedShape(side));
            // (As the file's own: drawn pixel for pixel.)
            if (out != b) out.setDensity(Bitmap.DENSITY_NONE);
            return out;
        }

        /** That picture as its library has it. */
        Bitmap picture(int size) {
            Bitmap b = dark != null && night ? colorFile(dark, size) : null;
            return b != null ? b : colorFile(file, size);
        }

        /** Whether there is one, without reading it again: for launchers that ask while they draw. */
        boolean readable(int size) {
            return colorRead.contains(file) || dark != null && night && colorRead.contains(dark) || picture(size) != null;
        }
    }

    private static volatile java.util.Map<String, ColorIcon> colors = java.util.Collections.emptyMap();

    /** Packages with a colour icon, clock or calendar that has pictures for dark mode: their icons are drawn again when the mode changes. */
    static volatile java.util.Set<String> darkPackages = java.util.Collections.emptySet();

    /** Whether the launcher is in dark mode (watchDate keeps it current). */
    static volatile boolean night;

    /** The colour icon for an activity (its own entry, else its package's); null when none applies. */
    static ColorIcon colorFor(String pkg, String act) {
        java.util.Map<String, ColorIcon> m = colors;
        if (m.isEmpty()) return null;
        ColorIcon c = m.get(pkg + "/" + act);
        if (c == null) c = m.get(pkg);
        // (No file: the system's own icon, set for this entry point or package.)
        if (c == null || c.file == null) return null;
        // (A library calendar: today's picture, in dark mode today's dark one, or the same without: the icon's own
        // picture for it shows one fixed date.)
        String day = LibraryLive.colorDay(pkg, act);
        return day == null ? c : new ColorIcon(day, LibraryLive.darkDay(pkg, act), c.cut);
    }

    /**
     * Whether a colour icon is set for an activity (its own entry, else its package's), the system's own icon ("-")
     * included: an icon pack leaves such an app's icon alone.
     */
    static boolean colorSet(String pkg, String act) {
        java.util.Map<String, ColorIcon> m = colors;
        return !m.isEmpty() && (m.containsKey(pkg + "/" + act) || m.containsKey(pkg));
    }

    /**
     * Whether the app shows a library's colour icon ([size] pixels) or its own ("system icon") instead of the icon
     * pack's. Not with a colour icon whose file can't be read: the pack's shows then.
     */
    static boolean overPack(String pkg, String act, int size) {
        if (!colorSet(pkg, act)) return false;
        ColorIcon c = colorFor(pkg, act);
        return c == null || c.picture(size) != null;
    }

    /** The packages of [colors] with a picture for one of their targets, and those the system's own icon ("-") is set for one of. */
    private static volatile java.util.Set<String> pictured = java.util.Collections.emptySet();
    private static volatile java.util.Set<String> systemIcons = java.util.Collections.emptySet();

    /** Whether package [pkg] or one of its activities has a colour icon with a picture (not the system's own icon). */
    static boolean anyColorPicture(String pkg) {
        return pkg != null && pictured.contains(pkg);
    }

    /** Whether the system's own icon ("-") is set for package [pkg] or one of its activities. */
    static boolean systemIconSet(String pkg) {
        return pkg != null && systemIcons.contains(pkg);
    }

    private static void setColors(java.util.Map<String, ColorIcon> m) {
        pictured = packages(m, c -> c.file != null);
        systemIcons = packages(m, c -> c.file == null);
        colors = m;
    }

    /** The packages of [m]'s targets whose colour icon is [like]. */
    private static java.util.Set<String> packages(java.util.Map<String, ColorIcon> m, java.util.function.Predicate<ColorIcon> like) {
        java.util.HashSet<String> out = new java.util.HashSet<>();
        for (java.util.Map.Entry<String, ColorIcon> e : m.entrySet()) if (like.test(e.getValue())) out.add(packageOf(e.getKey()));
        return out;
    }

    /** The package of a target ("package" or "package/activity"). */
    private static String packageOf(String target) {
        int slash = target.indexOf('/');
        return slash < 0 ? target : target.substring(0, slash);
    }

    /**
     * Decoded colour icons by id (content hashes, valid across config changes), up to 8 MB; a missing file is
     * remembered until the next config change, so it isn't asked for (and logged) at every icon build.
     */
    static final android.util.LruCache<String, Object> colorFiles = new android.util.LruCache<String, Object>(8 << 20) {
        @Override
        protected int sizeOf(String key, Object value) {
            return value instanceof Bitmap ? ((Bitmap) value).getAllocationByteCount() : 1;
        }
    };

    /** The files of these that were read since the last change of the settings: they are there. */
    private static final java.util.Set<String> colorRead = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** How long the pictures in [files] and [colorFiles] are kept after the last one was read. */
    private static final long KEPT_MS = 20_000;
    private static volatile long readAt;
    private static final java.util.concurrent.atomic.AtomicBoolean waiting = new java.util.concurrent.atomic.AtomicBoolean();

    /** A picture was read: many icons are made one after the other, and a while after the last nobody asks for them again. */
    private static void forAWhile() {
        readAt = android.os.SystemClock.uptimeMillis();
        if (waiting.compareAndSet(false, true)) main.postDelayed(LiveConfig::letGo, KEPT_MS);
    }

    private static void letGo() {
        long left = readAt + KEPT_MS - android.os.SystemClock.uptimeMillis();
        if (left > 0) {
            main.postDelayed(LiveConfig::letGo, left);
            return;
        }
        waiting.set(false);
        ThemedComposite.tidy();
        // (What is missing stays known.)
        for (java.util.Map.Entry<String, Object> e : files.snapshot().entrySet()) if (e.getValue() != MISSING) files.remove(e.getKey());
        for (java.util.Map.Entry<String, Object> e : colorFiles.snapshot().entrySet()) if (e.getValue() != MISSING) colorFiles.remove(e.getKey());
    }

    /**
     * Colour icon [id] decoded for icons [size] px wide: sampled down by powers of two while it stays at least that
     * big (a 512 px file for a 192 px icon decodes at 256 px, a quarter of the memory in the cache), at most 512 px.
     */
    static Bitmap colorFile(String id, int size) {
        int target = Math.max(64, Math.min(512, size));
        String key = id + ":" + target;
        Object cached = colorFiles.get(key);
        if (cached == MISSING) return null;
        if (cached != null) return (Bitmap) cached;
        if (module == null) return null;
        try {
            byte[] bytes = remoteFile(id);
            if (bytes == null) {
                colorFiles.put(key, MISSING);
                ModuleMain.log("colour file " + id + " missing");
                return null;
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 1;
            int big = Math.max(bounds.outWidth, bounds.outHeight);
            while (big / (o.inSampleSize * 2) >= target) o.inSampleSize *= 2;
            Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
            if (b == null) return null;
            // (Drawn pixel for pixel: it stays in memory when the display size changes.)
            b.setDensity(Bitmap.DENSITY_NONE);
            colorFiles.put(key, b);
            colorRead.add(id);
            forAWhile();
            return b;
        } catch (Throwable t) {
            // (As in FILES: the icon is made again on the next start.)
            fileFailed.get()[0] = true;
            ModuleMain.log("colour file " + id + " unavailable: " + t);
            return null;
        }
    }

    private static java.util.Map<String, ColorIcon> parseColors(String text) {
        if (text == null || text.isEmpty()) return java.util.Collections.emptyMap();
        java.util.HashMap<String, ColorIcon> m = new java.util.HashMap<>();
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String value = line.substring(eq + 1).trim();
            if ("-".equals(value)) {
                m.put(line.substring(0, eq).trim(), new ColorIcon(null, null, false));
                continue;
            }
            String[] v = value.split(":");
            if (v.length == 0 || v[0].isEmpty()) continue;
            String dark = v.length > 2 && !v[2].trim().isEmpty() ? v[2].trim() : null;
            boolean layered = v.length > 4 && !v[3].trim().isEmpty() && !v[4].trim().isEmpty();
            m.put(line.substring(0, eq).trim(), new ColorIcon(v[0].trim(), dark, v.length > 1 && "system".equals(v[1].trim()),
                    layered ? v[3].trim() : null, layered ? v[4].trim() : null));
        }
        return m;
    }

    /** Each app's icon state for the launcher's icon cache (see IconStamps). */
    private static volatile moe.shiomi.hometint.core.IconStamps stamps = moe.shiomi.hometint.core.IconStamps.EMPTY;

    static moe.shiomi.hometint.core.IconStamps stamps() {
        return stamps;
    }

    /**
     * App [pkg]'s part of its icon state: its config lines, the day for a calendar with an icon per day, and dark mode
     * for an app whose colour icon has a picture for it.
     */
    static String appPart(String pkg) {
        // (The launcher asks for states before it loads its first icon: without its context, the icon pack, dark mode and
        // the apps rules take glyphs from were missing from them, and every start drew those icons again.)
        ensureWatched();
        String part = stamps.appPart(pkg) + sourcesPart(pkg) + Resolver.dayPart(pkg) + PackLayer.statePart(pkg)
                + LibraryLive.statePart(pkg);
        if (pkg != null && incomplete.contains(pkg)) part += UNREAD + reloads;
        return darkPackages.contains(pkg) ? part + (night ? "N" : "L") : part;
    }

    /** App [pkg]'s whole icon state. */
    static String forPackage(String pkg) {
        return stamps.global + appPart(pkg);
    }

    /** The launcher's package manager, for the apps rules take glyphs from (watchDate sets it). */
    private static volatile android.content.pm.PackageManager packages;
    /** Those apps' last update times by package (-1: not installed); cleared when a package changes. */
    static final java.util.concurrent.ConcurrentHashMap<String, Long> sourceVersions = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The versions of the apps app [pkg]'s rules take its glyph from (pkg: rules), so its icon is drawn again when one
     * of them is updated; "" when none.
     */
    private static String sourcesPart(String pkg) {
        android.content.pm.PackageManager pm = packages;
        java.util.List<String> sources = pkg == null || pm == null ? null : borrowed.get(pkg);
        if (sources == null) return "";
        StringBuilder b = new StringBuilder();
        for (String from : sources) {
            long v = sourceVersions.computeIfAbsent(from, source -> {
                try {
                    return pm.getPackageInfo(source, 0).lastUpdateTime;
                } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException x) {
                    return -1L;
                }
            });
            b.append("-s").append(Long.toHexString(v));
        }
        return b.toString();
    }

    /** The apps the rules take glyphs from, by the package that shows them (in the rules' order: the state has theirs). */
    private static volatile java.util.Map<String, java.util.List<String>> borrowed = java.util.Collections.emptyMap();

    private static void setRules(Rules r) {
        java.util.HashMap<String, java.util.List<String>> m = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, Rules.Rule> e : r.rules.entrySet()) {
            Rules.Rule rule = e.getValue();
            if (rule.kind == Rules.Kind.PKG && rule.pkg != null) {
                m.computeIfAbsent(packageOf(e.getKey()), k -> new java.util.ArrayList<>()).add(rule.pkg);
            }
        }
        borrowed = m;
        rules = r;
    }

    /** Whether a rule takes a glyph from package [source]. */
    static boolean isSource(String source) {
        for (java.util.List<String> sources : borrowed.values()) if (sources.contains(source)) return true;
        return false;
    }

    private static volatile boolean dateWatched;

    /** [watchDate] with the launcher's application, for code that runs before the launcher hands over a context. */
    static void ensureWatched() {
        if (!dateWatched) watchDate(StatusReport.application());
    }

    private static synchronized boolean watchNow() {
        if (dateWatched) return false;
        dateWatched = true;
        return true;
    }

    /**
     * Once, with the launcher's context: a date, time or time zone change refreshes the icons when an app's icon changes
     * with the date (only those apps' icons are drawn again: their state has the day in it).
     */
    static void watchDate(Context ctx) {
        if (ctx != null) {
            Resolver.usePackageManager(ctx.getPackageManager());
            packages = ctx.getPackageManager();
        }
        PackLayer.attach(ctx, null);
        // (Before it counts as watched: another thread may ask at once.)
        if (ctx != null && !dateWatched) night = isNight(ctx.getResources().getConfiguration());
        if (ctx == null || !watchNow()) return;
        try {
            android.content.IntentFilter f = new android.content.IntentFilter();
            f.addAction(android.content.Intent.ACTION_DATE_CHANGED);
            f.addAction(android.content.Intent.ACTION_TIME_CHANGED);
            f.addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED);
            // (Before the first unlock most default apps can't be asked for.)
            f.addAction(android.content.Intent.ACTION_USER_UNLOCKED);
            android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, android.content.Intent i) {
                    if (android.content.Intent.ACTION_USER_UNLOCKED.equals(i.getAction())) {
                        checkKeywords();
                        if (PackLaunchers.active()) PackLaunchers.refresh();
                        return;
                    }
                    // (The clock is often set by a second or two: no icon changes by that.)
                    int today = Resolver.day();
                    if (today == day) return;
                    day = today;
                    if (Resolver.anyDayIcons() || PackLayer.anyCalendars() || LibraryLive.anyCalendars()) refreshSoon();
                }
            };
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            day = Resolver.day();
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(r, f);
            // (Each minute: a default app chosen since moves an icon pack's keyword icon; no broadcast tells of it.)
            if (app instanceof android.app.Application a) {
                Screens.eachMinute(a, new android.os.Handler(android.os.Looper.getMainLooper()),
                        () -> Screens.shown() && PackLayer.packChosen(), LiveConfig::checkKeywords);
            }
            NewApps.watch(app);
        } catch (Throwable t) {
            ModuleMain.log("date changes not watched: " + t);
        }
        // An app a rule takes a glyph from, or the icon pack in use, is updated or removed: the apps using it are drawn
        // again.
        try {
            android.content.IntentFilter f = new android.content.IntentFilter();
            f.addAction(android.content.Intent.ACTION_PACKAGE_ADDED);
            f.addAction(android.content.Intent.ACTION_PACKAGE_REPLACED);
            f.addAction(android.content.Intent.ACTION_PACKAGE_REMOVED);
            f.addDataScheme("package");
            android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(Context c, android.content.Intent i) {
                    String changed = i.getData() == null ? null : i.getData().getSchemeSpecificPart();
                    if (changed == null) return;
                    // (An update removes the old version first: drawn again once the new one is there.)
                    if (android.content.Intent.ACTION_PACKAGE_REMOVED.equals(i.getAction())
                            && i.getBooleanExtra(android.content.Intent.EXTRA_REPLACING, false)) return;
                    sourceVersions.remove(changed);
                    boolean pack = PackLayer.isPack(changed);
                    if (pack) {
                        PackLaunchers.packReplaced();
                        PackSource.clearCache();
                    }
                    if (!pack && !isSource(changed)) return;
                    // (Its glyph, kept by source, is read again.)
                    Resolver.clearCache();
                    refreshSoon();
                }
            };
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(r, f);
        } catch (Throwable t) {
            ModuleMain.log("package changes not watched: " + t);
        }
        // Dark mode, for colour icons with a picture for it, and the system's colours, which an icon pack's icons may be made
        // of: a change draws those apps' icons again.
        try {
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            night = isNight(app.getResources().getConfiguration());
            palette = palette(app);
            app.registerComponentCallbacks(new android.content.ComponentCallbacks2() {
                @Override
                public void onConfigurationChanged(android.content.res.Configuration c) {
                    boolean n = isNight(c);
                    int p = palette(app);
                    if (n == night && p == palette) return;
                    boolean turned = n != night;
                    night = n;
                    palette = p;
                    PackSource.configurationChanged(app);
                    if (turned && !darkPackages.isEmpty() || PackLayer.inUse() || MonetPictures.on()) refreshSoon();
                }

                // (Read for a rebuild of all icons, and seldom again: another app's memory while the launcher isn't shown.)
                @Override
                public void onTrimMemory(int level) {
                    if (level < TRIM_MEMORY_UI_HIDDEN) return;
                    files.trimToSize(1 << 20);
                    colorFiles.trimToSize(2 << 20);
                    VivoIcons.letGo();
                }

                // (Required by the interface on every Android version this runs on; nothing to do.)
                @SuppressWarnings("deprecation")
                @Override
                public void onLowMemory() {
                }
            });
        } catch (Throwable t) {
            ModuleMain.log("dark mode not watched: " + t);
        }
    }

    /** The day of the month the icons were last drawn for, once dates are watched. */
    static volatile int day;

    /** When the pack's keywords were last looked up. */
    private static volatile long keywordsAt;

    /**
     * Each minute while the launcher is shown, and when it comes back: a default app chosen since moves an icon pack's
     * keyword icon.
     */
    static void checkKeywords() {
        long now = android.os.SystemClock.uptimeMillis();
        if (keywordsAt != 0 && now - keywordsAt < 30_000 || !PackLayer.packChosen()) return;
        keywordsAt = now;
        // (A lookup for each keyword: not on the thread the launcher draws on.)
        new Thread(PackLayer::checkKeywords, "HomeTint-keywords").start();
    }

    static volatile int palette;

    /** The system's colours, from the wallpaper or chosen, as one number. */
    static int palette(Context ctx) {
        int h = 0;
        for (int id : new int[]{android.R.color.system_accent1_500, android.R.color.system_accent2_500, android.R.color.system_accent3_500,
                android.R.color.system_neutral1_500, android.R.color.system_neutral2_500}) h = 31 * h + ctx.getColor(id);
        // (Moves with the contrast as well.)
        return android.os.Build.VERSION.SDK_INT >= 34 ? 31 * h + ctx.getColor(android.R.color.system_primary_light) : h;
    }

    static boolean isNight(android.content.res.Configuration c) {
        return (c.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /** Monet icons where the system's themed-icon switch puts them, not only on the home screen. */
    private static volatile boolean followSystem;

    static boolean followSystem() {
        return followSystem;
    }

    /** Colour icons kept as made fill the icon shape when on a plate of their own (Keys.FILL_SHAPE). */
    private static volatile boolean fillShape;

    /** Whether the launcher has to do so. (With a look, a colour icon comes in its outline: ColorIcon.bitmap.) */
    static boolean fillShape() {
        return fillShape && look == null;
    }

    /** The shape and size of every colour icon (Keys.COLOR_LOOK); null: as their libraries say. */
    static volatile ColorLook look;

    /** Monet icons on One UI Home and vivo's launcher (Keys.MONET). */
    private static volatile boolean monet;

    static boolean monet() {
        return monet;
    }

    /** HomeTint's entry in the touch-and-hold menu (Keys.LAUNCHER_MENU). */
    private static volatile boolean launcherMenu;

    static boolean launcherMenu() {
        return launcherMenu;
    }

    /** The launcher shows its own icons again, none from here (Keys.OWN_ICONS). */
    private static volatile boolean ownIcons;

    static boolean ownIcons() {
        return ownIcons;
    }

    private static void reload() {
        reloads++;
        SharedPreferences from = prefs;
        String packBefore = iconPack;
        try {
            ownIcons = Keys.PACK_LAUNCHERS.contains(ModuleMain.launcher) && from != null && from.getBoolean(Keys.OWN_ICONS, false);
        } catch (Throwable t) {
            ownIcons = false;
        }
        // (As if nothing was set.)
        if (ownIcons) from = null;
        try {
            setRules(Rules.from(from));
        } catch (Throwable t) {
            ModuleMain.log("config unreadable, using defaults: " + t);
            setRules(Rules.DEFAULT);
        }
        try {
            SharedPreferences p = from;
            followSystem = p != null && "system".equals(p.getString(Keys.SCOPE, "home"));
            iconPack = p == null ? "" : p.getString(Keys.ICON_PACK, "");
            fillShape = p != null && p.getBoolean(Keys.FILL_SHAPE, false);
            String lookText = p == null ? "" : p.getString(Keys.COLOR_LOOK, "");
            // (Before the icons are read: they are cut here or by the launcher.)
            look = ColorLook.parse(lookText, fillShape);
            launcherMenu = p != null && p.getBoolean(Keys.LAUNCHER_MENU, false);
            monet = p != null && p.getBoolean(Keys.MONET, false);
            String colorText = p == null ? null : p.getString(Keys.COLORS, "");
            setColors(parseColors(colorText));
            LibraryLive.load(p == null ? null : p.getString(Keys.LIVE, ""));
            java.util.Set<String> dark = packages(colors, c -> c.dark != null);
            dark.addAll(LibraryLive.darkPackages());
            darkPackages = dark;
            stamps = p == null ? moe.shiomi.hometint.core.IconStamps.EMPTY : moe.shiomi.hometint.core.IconStamps.of(
                    moe.shiomi.hometint.BuildConfig.VERSION_CODE, p.getString(Keys.RULES, ""), p.getString(Keys.LIBRARY, ""),
                    colorText, p.getString(Keys.CHAIN, Keys.DEFAULT_CHAIN), p.getFloat(Keys.SCALE, 1f),
                    p.getString(Keys.GEN_MODE, ""),
                    // (These change every colour icon: part of the global state, with the scope.)
                    p.getString(Keys.SCOPE, "home") + (fillShape ? "|fill" : "") + (look == null ? "" : "|" + lookText), p.getBoolean(Keys.DEBUG, false),
                    p.getLong(Keys.REBUILD, 0));
        } catch (Throwable t) {
            followSystem = false;
            fillShape = false;
            look = null;
            launcherMenu = false;
            monet = false;
            setColors(java.util.Collections.emptyMap());
            LibraryLive.load(null);
            darkPackages = java.util.Collections.emptySet();
            stamps = moe.shiomi.hometint.core.IconStamps.EMPTY;
        }
        // (Content-addressed: only the remembered misses go.)
        for (java.util.Map.Entry<String, Object> e : files.snapshot().entrySet()) if (e.getValue() == MISSING) files.remove(e.getKey());
        for (java.util.Map.Entry<String, Object> e : colorFiles.snapshot().entrySet()) if (e.getValue() == MISSING) colorFiles.remove(e.getKey());
        colorRead.clear();
        Resolver.clearCache();
        if (iconPack.equals(packBefore)) PackSource.settingsChanged();
        else PackSource.clearCache();
    }

    /** Same path the launcher takes when the icon theme changes: drop cached icons, reload the model. */
    private static void refreshLauncher() {
        if (Launcher3Hooks.active()) {
            Launcher3Hooks.refresh();
            return;
        }
        if (PackLaunchers.active()) {
            PackLaunchers.refresh();
            return;
        }
        try {
            ClassLoader cl = launcherCl;
            Class<?> cApp = Ref.find("com.android.launcher3.LauncherAppState", cl);
            if (cApp == null) return;
            Method noCreate = Ref.method(cApp, "getInstanceNoCreate");
            Object app = noCreate == null ? null : noCreate.invoke(null);
            if (app == null) return;
            // The framework's own cache of loaded app icons, by process (ColorOS clears it so when its icon style changes):
            // widgets' and apps' entries would be drawn again from a system icon file HomeTint has since put back.
            Method forget = Ref.method(Ref.find("android.app.ApplicationPackageManager", cl), "configurationChanged");
            if (forget != null) forget.invoke(null);
            Object cache = Ref.call(app, "getIconCache");
            Method state = Ref.method(cache.getClass(), "updateSystemState");
            if (state != null) state.invoke(cache);
            if (Ref.get(cache, "mWorkerHandler") instanceof Handler worker && Ref.get(cache, "mContext") instanceof Context ctx) {
                worker.post(() -> {
                    StoredIcons.forget(ctx, cache);
                    main.post(() -> loadAgain(cApp, app, cache));
                });
            } else {
                loadAgain(cApp, app, cache);
            }
        } catch (Throwable t) {
            ModuleMain.log("icon refresh failed, changes apply after the launcher restarts: " + t);
        }
    }

    /** ColorOS: the launcher ([app], its LauncherAppState [cApp]) loads its home screen and apps again. */
    private static void loadAgain(Class<?> cApp, Object app, Object cache) {
        try {
            Method compat = Ref.method(cApp, "refreshAndReloadLauncherCompat", int.class);
            if (compat != null) {
                compat.invoke(app, 1);
                return;
            }
            Class<?> icons = Ref.find("com.android.launcher3.icons.LauncherIcons", cApp.getClassLoader());
            Method clearPool = Ref.method(icons, "clearPool");
            if (clearPool != null) clearPool.invoke(null);
            Object idp = Ref.call(app, "getInvariantDeviceProfile");
            Method params = Ref.method(cache.getClass(), "updateIconParams", int.class, int.class);
            if (params != null) {
                params.invoke(cache, Ref.getInt(idp, "fillResIconDpi", 0), Ref.getInt(idp, "iconBitmapSize", 0));
            }
            Ref.call(Ref.call(app, "getModel"), "forceReload");
        } catch (Throwable t) {
            ModuleMain.log("icon refresh failed, changes apply after the launcher restarts: " + t);
        }
    }
}
