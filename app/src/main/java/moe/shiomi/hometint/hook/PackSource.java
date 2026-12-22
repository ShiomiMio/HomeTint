// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Xml;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
    /** Packages with a clock among their entries (any activity's: ColorOS' own live clock then stays out). */
    private final java.util.Set<String> clockPackages;

    private PackSource(String pkg, String stamp, Resources res, Map<String, String> items, Map<String, String> calendars,
            Map<String, Clock> clocks, Map<String, String> keywords, List<String> backs, String mask, String upon, float scale, boolean inAssets) {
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
        java.util.Set<String> withClock = new java.util.HashSet<>();
        if (!clocks.isEmpty()) for (Map.Entry<String, String> e : items.entrySet()) {
            if (clocks.containsKey(e.getValue())) {
                int slash = e.getKey().indexOf('/');
                withClock.add(slash < 0 ? e.getKey() : e.getKey().substring(0, slash));
            }
        }
        this.clockPackages = withClock;
    }

    /** Most entries read from one icon map (large packs have about 30 000). */
    private static final int MAX_ENTRIES = 100_000;
    /** A pack's version is looked up again at most this often (a binder call). */
    private static final long CHECK_MS = 3_000;

    private static final class Cached {
        final PackSource source;
        final long checked;

        Cached(PackSource source, long checked) {
            this.source = source;
            this.checked = checked;
        }
    }

    private static final ConcurrentHashMap<String, Cached> cache = new ConcurrentHashMap<>();
    private static final PackSource NONE = new PackSource("", "", null, Collections.emptyMap(), Collections.emptyMap(),
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(), null, null, 1f, false);

    static void clearCache() {
        cache.clear();
        keywordApps.clear();
    }

    /**
     * The launcher's configuration changed (dark mode): the packs' pictures come from resources read again in it. (From
     * Android 16 QPR2 on, those a launcher already holds for another app keep the configuration they were made with.)
     */
    static void configurationChanged(Context ctx) {
        for (Cached c : cache.values()) {
            PackSource s = c.source;
            if (s == NONE) continue;
            try {
                s.res = ctx.getPackageManager().getResourcesForApplication(s.pkg);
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
            cache.put(key, new Cached(NONE, now));
            return null;
        }
        if (c != null && c.source.stamp.equals(stamp)) {
            cache.put(key, new Cached(c.source, now));
            return c.source;
        }
        PackSource s;
        try {
            s = read(pm.getResourcesForApplication(pkg), pkg, stamp, order);
        } catch (Throwable t) {
            ModuleMain.log("icon pack " + pkg + " unreadable: " + t);
            s = null;
        }
        cache.put(key, new Cached(s == null ? NONE : s, now));
        if (s != null) {
            ModuleMain.log("icon pack " + stamp + ": " + s.items.size() + " entries, " + s.calendars.size() + " calendars, "
                    + s.clocks.size() + " clocks, " + s.keywords.size() + " keywords, " + s.backs.size() + " back plates");
        }
        return s;
    }

    @SuppressLint("DiscouragedApi")
    private static PackSource read(Resources res, String pkg, String stamp, Order order) throws Exception {
        int xmlId = res.getIdentifier("appfilter", "xml", pkg);
        int rawId = res.getIdentifier("appfilter", "raw", pkg);
        Reader r = new Reader(pkg);
        boolean done = false;
        boolean inAssets = false;
        if (order == Order.ASSETS_FIRST) done = inAssets = readAsset(res, r);
        if (!done && xmlId != 0) {
            try (android.content.res.XmlResourceParser p = res.getXml(xmlId)) {
                r.read(p);
                done = true;
            }
        }
        if (!done && rawId != 0) {
            try (InputStream in = res.openRawResource(rawId)) {
                XmlPullParser p = Xml.newPullParser();
                p.setInput(in, null);
                r.read(p);
                done = true;
            }
        }
        if (!done && order == Order.XML_FIRST) done = inAssets = readAsset(res, r);
        if (!done) return null;
        return new PackSource(pkg, stamp, res, r.items, r.calendars, r.clocks, r.keywords, r.backs, r.mask, r.upon, r.scale, inAssets);
    }

    private static boolean readAsset(Resources res, Reader r) {
        try (InputStream in = res.getAssets().open("appfilter.xml")) {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(in, null);
            r.read(p);
            return true;
        } catch (java.io.FileNotFoundException e) {
            return false;
        } catch (Throwable t) {
            ModuleMain.log("icon pack " + r.pkg + ": assets icon map unreadable: " + t);
            return false;
        }
    }

    /** Collects one icon map's entries. */
    private static final class Reader {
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
                        putTarget(items, component, drawable);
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

    /** Whether one of package [pkg]'s icons in this pack (its own or an activity's) is a clock. */
    boolean hasClock(String pkg) {
        return pkg != null && clockPackages.contains(pkg);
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

    /**
     * The apps launchers' keywords stand for, as the default handler of each: Nova's list (and the names other icon
     * maps use for the same roles). A keyword's icon goes to that app when the pack has no icon of its own for it.
     */
    private static Intent keywordIntent(String keyword) {
        switch (keyword) {
            case ":BROWSER":
                return new Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")).addCategory(Intent.CATEGORY_BROWSABLE);
            case ":PHONE":
            case ":DIALER":
                return new Intent(Intent.ACTION_DIAL);
            case ":SMS":
            case ":MESSAGING":
                return new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"));
            case ":EMAIL":
                return new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"));
            case ":CAMERA":
                return new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
            case ":CLOCK":
                return new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS);
            case ":CALENDAR":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR);
            case ":CONTACTS":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS);
            case ":GALLERY":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY);
            case ":MUSIC":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC);
            case ":CALCULATOR":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR);
            case ":MAPS":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS);
            case ":MARKET":
            case ":STORE":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MARKET);
            case ":FILES":
                return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_FILES);
            default:
                return null;
        }
    }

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
        String pkg = "";
        Intent i = keywordIntent(keyword);
        if (i != null) {
            try {
                ResolveInfo ri = ctx.getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
                // (No default chosen: the system's chooser answers, which stands for no app.)
                if (ri != null && ri.activityInfo != null && !"android".equals(ri.activityInfo.packageName)) pkg = ri.activityInfo.packageName;
            } catch (Throwable ignored) {
                // none
            }
        }
        keywordApps.put(keyword, new Handler(pkg, now));
        // Another default app chosen since: the icons of the old and the new one are drawn again.
        if (known != null && !known.pkg.equals(pkg)) LiveConfig.refreshSoon();
        return pkg;
    }
}
