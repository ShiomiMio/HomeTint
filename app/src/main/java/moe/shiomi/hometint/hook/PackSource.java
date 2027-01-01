// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.Xml;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import moe.shiomi.hometint.core.OwnIcon;
import moe.shiomi.hometint.core.PackKeywords;
import org.xmlpull.v1.XmlPullParser;

/**
 * An installed icon pack (ADW / Nova format) as the hook reads it inside the launcher: its icon map (appfilter) and its
 * resources. Everything the format defines is kept: items, calendars (`<calendar prefix>`: the day is added), clocks
 * (`<dynamic-clock>`), launchers' keywords (`:BROWSER`…) and what it draws for apps it has no icon for (iconback,
 * iconmask, iconupon, scale). Read once per pack version; never throws (callers run inside the launcher's icon code).
 */
final class PackSource {
    /** A pack's clock: its drawable, the foreground layers of its hands (-1: none) and the time its pictures show. */
    static final class Clock {
        final int hourLayer;
        final int minuteLayer;
        final int secondLayer;
        final int hour;
        final int minute;
        final int second;

        Clock(int hourLayer, int minuteLayer, int secondLayer, int hour, int minute, int second) {
            this.hourLayer = hourLayer;
            this.minuteLayer = minuteLayer;
            this.secondLayer = secondLayer;
            this.hour = hour;
            this.minute = minute;
            this.second = second;
        }
    }

    /** Which copy of the icon map a launcher reads first. */
    enum Order {
        /** assets/appfilter.xml, then res/xml (ColorOS, OriginOS). */
        ASSETS_FIRST,
        /** res/xml, then res/raw, then assets (Nova, Launcher3-based launchers). */
        XML_FIRST
    }

    final String pkg;
    /** Package and version, for the icon state the launcher stores with each icon (a pack update rebuilds them). */
    final String stamp;
    /** The pack's resources in the launcher's configuration (configurationChanged). */
    private volatile Resources res;
    private final Map<String, String> items;
    private final Map<String, String> calendars;
    final Map<String, Clock> clocks;
    /** Keyword (":BROWSER") -> drawable name. */
    final Map<String, String> keywords;
    final List<String> backs;
    final String mask;
    final String upon;
    final float scale;
    /** Whether the icon map comes from the pack's assets (the only place vivo's framework reads it from). */
    final boolean inAssets;
    /** Whether it is a HomeTint pack made to show uncut (PackShape.OPEN): each icon in its own outline, clocks too. */
    final boolean open;
    /** Packages with a clock among their entries (any activity's: ColorOS' own live clock then stays out). */
    private final java.util.Set<String> clockPackages;
    /** The icons a package's activities have beside its own ([items]), for the few with more than one. */
    private final Map<String, java.util.Set<String>> others;

    private PackSource(String pkg, String stamp, Resources res, Map<String, String> items, Map<String, String> calendars,
            Map<String, Clock> clocks, Map<String, String> keywords, List<String> backs, String mask, String upon, float scale,
            boolean inAssets, boolean open) {
        this.pkg = pkg;
        this.stamp = stamp;
        this.res = res;
        this.items = items;
        this.calendars = calendars;
        this.clocks = clocks;
        this.keywords = keywords;
        this.backs = backs;
        this.mask = mask;
        this.upon = upon;
        this.scale = scale;
        this.inAssets = inAssets;
        this.open = open;
        java.util.Set<String> withClock = new java.util.HashSet<>();
        Map<String, java.util.Set<String>> more = new HashMap<>();
        for (Map.Entry<String, String> e : items.entrySet()) {
            int slash = e.getKey().indexOf('/');
            String of = slash < 0 ? e.getKey() : e.getKey().substring(0, slash);
            if (clocks.containsKey(e.getValue())) withClock.add(of);
            if (slash >= 0 && !e.getValue().equals(items.get(of))) more.computeIfAbsent(of, k -> new java.util.HashSet<>()).add(e.getValue());
        }
        this.clockPackages = withClock;
        this.others = more;
    }

    /** Most entries read from one icon map (large packs have about 30 000). */
    private static final int MAX_ENTRIES = 100_000;
    /** A pack's version is looked up again at most this often (a binder call). */
    private static final long CHECK_MS = 3_000;

    private static final class Cached {
        final PackSource source;
        /** Of the pack [source] was read from, also where it couldn't be ([NONE]): it is read again once that changes. */
        final String stamp;
        final long checked;

        Cached(PackSource source, String stamp, long checked) {
            this.source = source;
            this.stamp = stamp;
            this.checked = checked;
        }
    }

    private static final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();
    private static final PackSource NONE = new PackSource("", "", null, Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(), null, null, 1f, false, false);

    static void clearCache() {
        cache.clear();
        settingsChanged();
    }

    /** HomeTint's settings changed: what was made with them goes, the packs read (long for a large one) stay. */
    static void settingsChanged() {
        // (One that couldn't be read is tried again.)
        cache.values().removeIf(c -> c.source == NONE);
        PackLayer.forgetClocks();
        keywordApps.clear();
    }

    /**
     * The launcher's configuration changed (dark mode): the packs' pictures come from resources read again in it. (From
     * Android 16 QPR2 on, those a launcher already holds for another app keep the configuration they were made with.)
     */
    static void configurationChanged(Context ctx) {
        PackLayer.forgetClocks();
        for (Cached c : cache.values()) {
            PackSource s = c.source;
            if (s == NONE) continue;
            try {
                s.res = ctx.getPackageManager().getResourcesForApplication(s.pkg);
                s.forgetLook();
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                ModuleMain.log("icon pack " + s.pkg + ": resources not read again: " + e);
            }
        }
    }

    /** Pack [pkg] read in [order]; null when it isn't installed or has no icon map. */
    static PackSource get(Context ctx, String pkg, Order order) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return null;
        String key = order.name() + ":" + pkg;
        long now = SystemClock.uptimeMillis();
        Cached c = cache.get(key);
        if (c != null && now - c.checked < CHECK_MS) return c.source == NONE ? null : c.source;
        // (At the launcher's start several threads ask at once: one reads it, the others wait for that.)
        synchronized (cache) {
            return load(ctx, pkg, order, key);
        }
    }

    private static PackSource load(Context ctx, String pkg, Order order, String key) {
        long now = SystemClock.uptimeMillis();
        Cached c = cache.get(key);
        if (c != null && now - c.checked < CHECK_MS) return c.source == NONE ? null : c.source;
        PackageManager pm = ctx.getPackageManager();
        String stamp;
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            stamp = pkg + "@" + pi.getLongVersionCode() + "." + pi.lastUpdateTime;
        } catch (Throwable t) {
            cache.put(key, new Cached(NONE, "", now));
            return null;
        }
        if (c != null && c.stamp.equals(stamp)) {
            cache.put(key, new Cached(c.source, stamp, now));
            return c.source == NONE ? null : c.source;
        }
        PackSource s;
        try {
            s = read(pm.getResourcesForApplication(pkg), pkg, stamp, order);
        } catch (Throwable t) {
            ModuleMain.log("icon pack " + pkg + " unreadable: " + t);
            s = null;
        }
        cache.put(key, new Cached(s == null ? NONE : s, stamp, now));
        if (s != null) {
            ModuleMain.log("icon pack " + stamp + ": " + s.items.size() + " entries, " + s.calendars.size() + " calendars, "
                    + s.clocks.size() + " clocks, " + s.keywords.size() + " keywords, " + s.backs.size() + " back plates");
        }
        return s;
    }

    @SuppressLint("DiscouragedApi")
    private static PackSource read(Resources res, String pkg, String stamp, Order order) throws Exception {
        Reader r = null;
        boolean inAssets = false;
        for (Copy copy : order == Order.ASSETS_FIRST ? new Copy[]{Copy.ASSETS, Copy.XML, Copy.RAW} : new Copy[]{Copy.XML, Copy.RAW, Copy.ASSETS}) {
            Reader next = new Reader(pkg);
            boolean whole = readCopy(res, copy, next);
            // (One that breaks off, by a stray "&" or a cut file, counts as far as it goes, where none is whole.)
            if (next.cut != null) ModuleMain.log("icon pack " + pkg + ": a copy of its icon map breaks off " + next.cut);
            if (whole || r == null && next.any()) {
                r = next;
                inAssets = whole && copy == Copy.ASSETS;
            }
            if (whole) break;
        }
        if (r == null) return null;
        boolean open = order == Order.ASSETS_FIRST && res.getIdentifier("hometint_vivo_open", "bool", pkg) != 0;
        if (open) r.moving();
        // (Made in a shape for vivo's launcher, which reads the first back plate of this copy and no picture on top: the
        // others are for launchers that read it otherwise.)
        if (order == Order.ASSETS_FIRST && res.getIdentifier("hometint_vivo_shape", "string", pkg) != 0) r.firstPlateOnly();
        return new PackSource(pkg, stamp, res, r.items, r.calendars, r.clocks, r.keywords, r.backs, r.mask, r.upon, r.scale, inAssets, open);
    }

    /** Where a pack keeps its icon map: many have it in more than one place. */
    private enum Copy { ASSETS, XML, RAW }

    /** Whether the pack has this [copy] of its icon map, and it could be read to its end. */
    @SuppressLint("DiscouragedApi")
    private static boolean readCopy(Resources res, Copy copy, Reader r) {
        int id = copy == Copy.ASSETS ? 0 : res.getIdentifier("appfilter", copy == Copy.XML ? "xml" : "raw", r.pkg);
        if (id == 0 && copy != Copy.ASSETS) return false;
        if (copy == Copy.XML) {
            try (android.content.res.XmlResourceParser p = res.getXml(id)) {
                return r.readAll(p);
            }
        }
        try (InputStream in = copy == Copy.RAW ? res.openRawResource(id) : res.getAssets().open("appfilter.xml")) {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, null);
            return r.readAll(p);
        } catch (java.io.FileNotFoundException e) {
            return false;
        } catch (Exception e) {
            ModuleMain.log("icon pack " + r.pkg + ": icon map in " + copy + " unreadable: " + e);
            return false;
        }
    }

    /** Collects one icon map's entries. */
    static final class Reader {
        final String pkg;
        final HashMap<String, String> items = new HashMap<>();
        final HashMap<String, String> calendars = new HashMap<>();
        final HashMap<String, Clock> clocks = new HashMap<>();
        final HashMap<String, String> keywords = new HashMap<>();
        final ArrayList<String> backs = new ArrayList<>();
        String mask;
        String upon;
        float scale = 1f;
        int count;

        Reader(String pkg) {
            this.pkg = pkg;
        }

        /** What reading stopped at, when the map broke off. */
        String cut;

        /** Reads the map of [p]; false when it breaks off ([cut]): what came before stays. */
        boolean readAll(XmlPullParser p) {
            try {
                read(p);
                return true;
            } catch (Exception e) {
                cut = "after entry " + count + ": " + e;
                return false;
            }
        }

        boolean any() {
            return !items.isEmpty() || !keywords.isEmpty();
        }

        /**
         * A HomeTint pack made for vivo's launcher to show uncut names pictures in this copy of its map for its clocks,
         * "ht_w_k_…" for "ht_k_…" (IconPackBuild.WHOLE): here the clocks, which move.
         */
        void moving() {
            items.replaceAll((target, name) -> name.startsWith("ht_w_k_") ? "ht_" + name.substring("ht_w_".length()) : name);
        }

        void firstPlateOnly() {
            if (backs.size() > 1) backs.subList(1, backs.size()).clear();
            upon = null;
        }

        void read(XmlPullParser p) throws Exception {
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT && count < MAX_ENTRIES; ev = p.next()) {
                if (ev != XmlPullParser.START_TAG) continue;
                count++;
                switch (p.getName()) {
                    case "item": {
                        String component = p.getAttributeValue(null, "component");
                        String drawable = p.getAttributeValue(null, "drawable");
                        if (component == null || drawable == null || drawable.isEmpty()) break;
                        if (component.startsWith(":")) {
                            keywords.putIfAbsent(component.trim(), drawable);
                            break;
                        }
                        // (An app's own icon drawn into the pack (OwnIcon): none of the pack's; drawn here as the app has it now.)
                        if (!drawable.startsWith(OwnIcon.DRAWABLE)) putTarget(items, component, drawable);
                        break;
                    }
                    case "calendar": {
                        String component = p.getAttributeValue(null, "component");
                        String prefix = p.getAttributeValue(null, "prefix");
                        if (component != null && prefix != null && !prefix.isEmpty()) putTarget(calendars, component, prefix);
                        break;
                    }
                    case "dynamic-clock": {
                        String drawable = p.getAttributeValue(null, "drawable");
                        if (drawable == null || drawable.isEmpty()) break;
                        clocks.put(drawable, new Clock(num(p, "hourLayerIndex", -1), num(p, "minuteLayerIndex", -1),
                                num(p, "secondLayerIndex", -1), num(p, "defaultHour", 0), num(p, "defaultMinute", 0),
                                num(p, "defaultSecond", 0)));
                        break;
                    }
                    case "iconback":
                        for (int i = 0; i < p.getAttributeCount() && backs.size() < 64; i++) {
                            String v = p.getAttributeValue(i);
                            if (p.getAttributeName(i).startsWith("img") && v != null && !v.isEmpty()) backs.add(v);
                        }
                        break;
                    case "iconmask":
                        if (mask == null) mask = p.getAttributeValue(null, "img1");
                        break;
                    case "iconupon":
                        if (upon == null) upon = p.getAttributeValue(null, "img1");
                        break;
                    case "scale":
                        try {
                            float f = Float.parseFloat(p.getAttributeValue(null, "factor"));
                            if (f > 0.05f && f <= 4f) scale = f;
                        } catch (Throwable ignored) {
                            // keeps 1
                        }
                        break;
                    default:
                        break;
                }
            }
        }

        /** "ComponentInfo{pkg/cls}" (".Cls" short for pkg + ".Cls") under "pkg/cls", and its package's first under "pkg". */
        private void putTarget(HashMap<String, String> m, String component, String value) {
            String inner = component.trim();
            if (inner.startsWith("ComponentInfo{")) inner = inner.substring("ComponentInfo{".length());
            if (inner.endsWith("}")) inner = inner.substring(0, inner.length() - 1);
            int slash = inner.indexOf('/');
            String p = slash < 0 ? inner : inner.substring(0, slash);
            if (p.isEmpty()) return;
            if (slash >= 0) {
                String cls = inner.substring(slash + 1);
                if (cls.startsWith(".")) cls = p + cls;
                if (!cls.isEmpty()) m.putIfAbsent(p + "/" + cls, value);
            }
            m.putIfAbsent(p, value);
        }

        private static int num(XmlPullParser p, String name, int def) {
            try {
                String v = p.getAttributeValue(null, name);
                return v == null ? def : Integer.parseInt(v.trim());
            } catch (Throwable t) {
                return def;
            }
        }
    }

    /** The drawable name the pack gives activity [cn] (its own entry, else its package's first); null when none. */
    String itemFor(ComponentName cn) {
        String d = items.get(cn.getPackageName() + "/" + cn.getClassName());
        return d != null ? d : items.get(cn.getPackageName());
    }

    /** Whether package [pkg]'s icon may look different in dark mode, by package (hasNight). */
    private final ConcurrentHashMap<String, Boolean> nightly = new ConcurrentHashMap<>();
    /** The pack's resources by day and by night, to compare (hasNight). */
    private Resources[] modes;

    /**
     * Whether package [pkg]'s icon, its calendar and that of its role included, may look different in dark mode: the pack
     * has another file for it, or what it is put together from is another in it.
     */
    boolean hasNight(Context ctx, String pkg) {
        java.util.Set<String> names = new java.util.HashSet<>(others.getOrDefault(pkg, Collections.emptySet()));
        if (items.containsKey(pkg)) names.add(items.get(pkg));
        if (calendars.containsKey(pkg)) names.add(calendars.get(pkg) + moe.shiomi.hometint.core.Resolver.day());
        String role = keywordFor(ctx, pkg);
        if (role != null) names.add(role);
        if (names.isEmpty()) {
            // (Drawn on the pack's plate.)
            names.addAll(backs);
            if (mask != null) names.add(mask);
            if (upon != null) names.add(upon);
        }
        for (String name : names) if (nightly.computeIfAbsent(name, n -> differs(ctx, n))) return true;
        return false;
    }

    private boolean differs(Context ctx, String name) {
        int id = id(name);
        if (id == 0) return false;
        try {
            return differs(modes(ctx), id, 0);
        } catch (Exception e) {
            return true;
        }
    }

    /** How deep the files of an icon that name each other are looked at. */
    private static final int DEEP = 4;

    /** Whether resource [id] is another in dark mode ([modes]' second), or names one that is. */
    private static boolean differs(Resources[] modes, int id, int depth) throws Exception {
        android.util.TypedValue day = new android.util.TypedValue();
        android.util.TypedValue night = new android.util.TypedValue();
        modes[0].getValue(id, day, true);
        modes[1].getValue(id, night, true);
        if (day.type != night.type) return true;
        // (A string's number is its place in its own table.)
        if (day.type != android.util.TypedValue.TYPE_STRING) return day.data != night.data;
        String file = String.valueOf(day.string);
        if (!file.equals(String.valueOf(night.string))) return true;
        if (!file.endsWith(".xml")) return false;
        if (depth == DEEP) return true;
        try (android.content.res.XmlResourceParser x = modes[0].getXml(id)) {
            for (int t = x.next(); t != XmlPullParser.END_DOCUMENT; t = x.next()) {
                if (t != XmlPullParser.START_TAG) continue;
                for (int i = 0; i < x.getAttributeCount(); i++) {
                    String value = x.getAttributeValue(i);
                    // (A theme's: which one it is drawn with isn't known.)
                    if (value != null && value.startsWith("?")) return true;
                    int named = x.getAttributeResourceValue(i, 0);
                    if (named != 0 && differs(modes, named, depth + 1)) return true;
                }
            }
        }
        return false;
    }

    private static String file(Resources res, int id) {
        android.util.TypedValue v = new android.util.TypedValue();
        res.getValue(id, v, true);
        return String.valueOf(v.string);
    }

    private synchronized Resources[] modes(Context ctx) throws PackageManager.NameNotFoundException {
        if (modes != null) return modes;
        Context own = ctx.createPackageContext(pkg, 0);
        Resources[] m = new Resources[2];
        for (int i = 0; i < 2; i++) {
            android.content.res.Configuration c = new android.content.res.Configuration(own.getResources().getConfiguration());
            c.uiMode = c.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK
                    | (i == 0 ? android.content.res.Configuration.UI_MODE_NIGHT_NO : android.content.res.Configuration.UI_MODE_NIGHT_YES);
            m[i] = own.createConfigurationContext(c).getResources();
        }
        return modes = m;
    }

    /** Icons looked at, and drawn, for [look]. */
    private static final int LOOKED_AT = 64;
    private static final int DRAWN = 8;
    private static final int LOOK_PX = 24;
    private Integer look;

    /**
     * Some of its drawn icons (not plain pictures) as a number, 0 without any: another one once the system's colours,
     * which they may be made of, have changed.
     */
    synchronized int look(Context ctx) {
        if (look != null) return look;
        int h = 0;
        int seen = 0;
        int drawn = 0;
        Bitmap b = Bitmap.createBitmap(LOOK_PX, LOOK_PX, Bitmap.Config.ARGB_8888);
        int[] px = new int[LOOK_PX * LOOK_PX];
        for (String name : items.values()) {
            if (++seen > LOOKED_AT || drawn == DRAWN) break;
            try {
                int id = id(name);
                // (By day whatever the mode: that is a state of its own, hasNight.)
                Resources day = modes(ctx)[0];
                if (id == 0 || !file(day, id).endsWith(".xml")) continue;
                Drawable d = day.getDrawable(id, null);
                drawn++;
                b.eraseColor(0);
                d.setBounds(0, 0, LOOK_PX, LOOK_PX);
                d.draw(new Canvas(b));
                b.getPixels(px, 0, LOOK_PX, 0, 0, LOOK_PX, LOOK_PX);
                h = 31 * h + java.util.Arrays.hashCode(px);
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                // (One the launcher can't draw either.)
            }
        }
        b.recycle();
        return look = h;
    }

    private synchronized void forgetLook() {
        look = null;
        modes = null;
    }

    /** Whether the pack names package [pkg] at all. */
    boolean covers(String pkg) {
        return items.containsKey(pkg);
    }

    /** The calendar prefix for [cn] (the day 1–31 is added to it); null when the pack has none for it. */
    String calendarFor(ComponentName cn) {
        String d = calendars.get(cn.getPackageName() + "/" + cn.getClassName());
        return d != null ? d : calendars.get(cn.getPackageName());
    }

    /** Whether package [pkg] has a calendar in this pack (its icons change with the date). */
    boolean hasCalendar(String pkg) {
        return calendars.containsKey(pkg);
    }

    boolean hasAnyCalendar() {
        return !calendars.isEmpty();
    }

    /** Whether one of package [pkg]'s icons in this pack (its own, an activity's, the one of its role) is a clock. */
    boolean hasClock(Context ctx, String pkg) {
        if (pkg == null || clocks.isEmpty()) return false;
        if (clockPackages.contains(pkg)) return true;
        String role = keywordFor(ctx, pkg);
        return role != null && clocks.containsKey(role);
    }

    /** The name of the clock [cn] shows, its own entry or that of its role (":CLOCK"); null when it shows none. */
    String clockFor(Context ctx, ComponentName cn) {
        if (clocks.isEmpty()) return null;
        String name = itemFor(cn);
        if (name == null) name = keywordFor(ctx, cn.getPackageName());
        return name != null && clocks.containsKey(name) ? name : null;
    }

    /** Drawable [name]'s resource id (drawable, else mipmap); 0 when missing. */
    @SuppressLint("DiscouragedApi")
    int id(String name) {
        if (name == null || res == null) return 0;
        int id = res.getIdentifier(name, "drawable", pkg);
        return id != 0 ? id : res.getIdentifier(name, "mipmap", pkg);
    }

    /** Drawable [name] for [density] dpi (0: the pack's default), null when missing or unreadable. */
    Drawable drawable(String name, int density) {
        int id = id(name);
        return id == 0 ? null : drawable(id, density);
    }

    Drawable drawable(int id, int density) {
        try {
            return density > 0 ? res.getDrawableForDensity(id, density, null) : res.getDrawable(id, null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Today's calendar drawable for [cn] (prefix + day of the month), null when none. */
    Drawable calendar(ComponentName cn, int day, int density) {
        String prefix = calendarFor(cn);
        return prefix == null ? null : drawable(prefix + day, density);
    }

    // ----------------------------------------------------------------------------------------------------- keywords

    /** A keyword's default app is looked up again after this long (the user may choose another one). */
    private static final long HANDLER_MS = 10_000;

    /** Keyword -> the package handling it by default ("" none) and when it was looked up. */
    private static final ConcurrentHashMap<String, Handler> keywordApps = new ConcurrentHashMap<>();

    private static final class Handler {
        final String pkg;
        final long at;

        Handler(String pkg, long at) {
            this.pkg = pkg;
            this.at = at;
        }
    }

    /** The side of the square the pack's mask leaves clear (OwnIcon.hole); below 0: not looked at yet. */
    private volatile float hole = -1;

    /** The side of the square the pack's mask leaves clear, as a share of the icon's; 0 for a pack without one or without a plate (OwnIcon.hole). */
    float hole(int density) {
        float known = hole;
        if (known >= 0) return known;
        return hole = OwnIcon.hole(picture(backs.isEmpty() ? null : backs.get(0), density, HOLE_SIDE), picture(mask, density, HOLE_SIDE));
    }

    /** Drawable [name] as a picture of [size]; null without one. */
    Bitmap picture(String name, int density, int size) {
        Drawable d = name == null ? null : drawable(name, density);
        if (d == null) return null;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, size, size);
        d.draw(new Canvas(b));
        return b;
    }

    /** The side a mask is looked at (px). */
    private static final int HOLE_SIDE = 432;

    /** Whether the pack means an app without an icon in it to fill its shape (OwnIcon.fills). */
    boolean fills(int density) {
        return OwnIcon.fills(hole(density), scale);
    }

    /** The keyword icon for package [app] when the pack has no icon of its own for it; null otherwise. */
    String keywordFor(Context ctx, String app) {
        if (keywords.isEmpty() || covers(app)) return null;
        for (Map.Entry<String, String> e : keywords.entrySet()) {
            if (app.equals(handler(ctx, e.getKey()))) return e.getValue();
        }
        return null;
    }

    /** Each keyword's default app looked up again (a new one draws the icons of both apps again). */
    void checkKeywords(Context ctx) {
        for (String k : keywords.keySet()) handler(ctx, k, 0);
    }

    private static String handler(Context ctx, String keyword) {
        return handler(ctx, keyword, HANDLER_MS);
    }

    /** The default app for [keyword], as looked up at most [age] ms ago. */
    private static String handler(Context ctx, String keyword, long age) {
        long now = SystemClock.uptimeMillis();
        Handler known = keywordApps.get(keyword);
        if (known != null && now - known.at < age) return known.pkg;
        String pkg = PackKeywords.defaultApp(ctx.getPackageManager(), keyword);
        keywordApps.put(keyword, new Handler(pkg, now));
        // Another default app chosen since: the icons of the old and the new one are drawn again.
        if (known != null && !known.pkg.equals(pkg)) LiveConfig.refreshSoon();
        return pkg;
    }
}
