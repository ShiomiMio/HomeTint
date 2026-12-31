// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.os.Build;
import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.File;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.xmlpull.v1.XmlPullParser;

/**
 * Picks the monochrome glyph for a launcher activity: its rule first, then the stage order
 * (default: app's own layer &gt; system redraw &gt; generated). Shared by the launcher hook and the settings
 * app's previews, so both always agree.
 */
public final class Resolver {
    private Resolver() {}

    /** Where uploaded masks come from (remote files in the launcher, local files in the app). */
    public interface Files {
        @Nullable
        Bitmap load(@NonNull String id);
    }

    /** What produced a glyph; {@link #ORIGINAL} means the ART+ icon stays. */
    public enum Source { RULE_FILE, RULE_PKG, RULE_REDRAW, LIBRARY, NATIVE, SYSTEM, GENERATED, ORIGINAL }

    public static final class Result {
        public final Drawable glyph;
        public final Source source;
        /** The rule applied, or null. */
        public final Rules.Rule rule;
        public final float scale;

        Result(Drawable glyph, Source source, Rules.Rule rule, float scale) {
            this.glyph = glyph;
            this.source = source;
            this.rule = rule;
            this.scale = scale;
        }
    }

    public static final String[] REDRAW_DIRS = {"/data/oplus/uxicons/", "/my_product/media/theme/uxicons/hdpi/"};
    private static final Object MISSING = new Object();
    /** Foreign layers and uploaded masks by source key; cleared when the config changes. */
    private static final ConcurrentHashMap<String, Object> cache = new ConcurrentHashMap<>();
    private static volatile Field roundIconRes;
    private static volatile boolean roundFieldBlocked;
    private static final AppIds manifestRound = new AppIds();

    public static void clearCache() {
        cache.clear();
    }

    @NonNull
    public static Result resolve(@NonNull Context ctx, @NonNull ComponentName cn, @NonNull ActivityInfo info,
                                 @NonNull Rules rules, @NonNull Files files) {
        return resolve(ctx, cn, info, rules, null, files);
    }

    /**
     * As above, with the app's icon already loaded ([raw], for instance the one the launcher just loaded; a copy, as
     * stages may set its bounds): it isn't loaded again.
     */
    @NonNull
    public static Result resolve(@NonNull Context ctx, @NonNull ComponentName cn, @NonNull ActivityInfo info,
                                 @NonNull Rules rules, @Nullable Drawable preloaded, @NonNull Files files) {
        return resolve(ctx, cn, info, rules, preloaded, false, files);
    }

    /** As the first one, for a glyph kept beyond today (an icon pack's): a calendar's is of its {@link #fixedIcon}. */
    @NonNull
    public static Result resolveFixed(@NonNull Context ctx, @NonNull ComponentName cn, @NonNull ActivityInfo info,
                                      @NonNull Rules rules, @NonNull Files files) {
        return resolve(ctx, cn, info, rules, null, true, files);
    }

    private static Result resolve(Context ctx, ComponentName cn, ActivityInfo info, Rules rules, Drawable preloaded,
                                  boolean fixed, Files files) {
        String pkg = cn.getPackageName();
        String act = cn.getClassName();
        Rules.Rule rule = rules.find(pkg, act);
        float scale = rules.scale * (rule != null ? rule.scale : 1f);
        PackageManager pm = ctx.getPackageManager();
        Resources res = ctx.getResources();
        Drawable raw = preloaded;
        boolean rawLoaded = preloaded != null;
        if (rule != null) {
            Drawable d = null;
            Source src = null;
            switch (rule.kind) {
                case NONE:
                    return new Result(null, Source.ORIGINAL, rule, scale);
                case NATIVE:
                    raw = fixed ? fixedIcon(pm, info) : rawIcon(pm, info);
                    rawLoaded = true;
                    d = nativeMono(pm, info, raw);
                    src = Source.NATIVE;
                    break;
                case SYSTEM:
                    d = systemRedraw(res, pkg, act);
                    src = Source.SYSTEM;
                    break;
                case GENERATED:
                    raw = fixed ? fixedIcon(pm, info) : rawIcon(pm, info);
                    rawLoaded = true;
                    d = generated(res, raw, rule.mode != null ? rule.mode : rules.genMode);
                    src = Source.GENERATED;
                    break;
                case PKG:
                    d = cached(rule.sourceKey(), res, () -> foreignMono(pm, rule.pkg, rule.act));
                    src = Source.RULE_PKG;
                    break;
                case REDRAW:
                    d = systemRedraw(res, rule.pkg, null);
                    src = Source.RULE_REDRAW;
                    break;
                case FILE:
                    d = bitmap(res, files.load(rule.file));
                    src = Source.RULE_FILE;
                    break;
                default:
                    break;
            }
            if (d != null) return new Result(scaled(d, scale), src, rule, scale);
            if (rule.kind == Rules.Kind.PKG || rule.kind == Rules.Kind.REDRAW) {
                // The borrowed icon is gone (app removed, redraw set changed): use the copy the settings app saved
                // into an icon library when the rule was made.
                String id = rules.libraryFile(pkg, act);
                d = id == null ? null : bitmap(res, files.load(id));
                if (d != null) return new Result(scaled(d, scale), Source.LIBRARY, rule, scale);
            }
        }
        for (Rules.Stage stage : rules.chain) {
            Drawable d;
            switch (stage) {
                case LIBRARY: {
                    String id = rules.libraryFile(pkg, act);
                    d = id == null ? null : bitmap(res, files.load(id));
                    break;
                }
                case NATIVE:
                    // The same icon feeds the generated stage if the app has no monochrome layer: load it once.
                    if (!rawLoaded) {
                        raw = fixed ? fixedIcon(pm, info) : rawIcon(pm, info);
                        rawLoaded = true;
                    }
                    d = nativeMono(pm, info, raw);
                    break;
                case SYSTEM:
                    d = systemRedraw(res, pkg, act);
                    break;
                default:
                    if (!rawLoaded) {
                        raw = fixed ? fixedIcon(pm, info) : rawIcon(pm, info);
                        rawLoaded = true;
                    }
                    d = generated(res, raw, rules.genMode);
                    break;
            }
            if (d != null) return new Result(scaled(d, scale), sourceOf(stage), rule, scale);
        }
        return new Result(null, Source.ORIGINAL, rule, scale);
    }

    private static Source sourceOf(Rules.Stage s) {
        switch (s) {
            case LIBRARY: return Source.LIBRARY;
            case NATIVE: return Source.NATIVE;
            case SYSTEM: return Source.SYSTEM;
            default: return Source.GENERATED;
        }
    }

    /** Scales the glyph around its centre; &gt; 1 enlarges (negative inset). */
    @NonNull
    public static Drawable scaled(@NonNull Drawable d, float scale) {
        return scale == 1f ? d : new InsetDrawable(d, (1f - scale) / 2f);
    }

    private interface Loader {
        Drawable load() throws Exception;
    }

    /**
     * Loaded drawables by key, for icon packs, redraws and other apps' layers. Masks from files aren't kept here:
     * the {@link Files} loader caches them, bounded, on each side (a library can hold hundreds).
     */
    private static Drawable cached(String key, Resources res, Loader loader) {
        Object v = cache.get(key);
        if (v == null) {
            Drawable d = null;
            try {
                d = loader.load();
            } catch (Throwable ignored) {
            }
            Drawable.ConstantState cs = d == null ? null : d.getConstantState();
            v = cs != null ? cs : MISSING;
            cache.put(key, v);
        }
        return v == MISSING ? null : ((Drawable.ConstantState) v).newDrawable(res).mutate();
    }

    /** The app's own monochrome layer: from its icon, else from its roundIcon (e.g. Claude only has it there). */
    @Nullable
    public static Drawable nativeMono(@NonNull PackageManager pm, @NonNull ActivityInfo info) {
        return nativeMono(pm, info, rawIcon(pm, info));
    }

    /** As above, with the app's icon already loaded ([raw], may be null). */
    private static Drawable nativeMono(PackageManager pm, ActivityInfo info, Drawable raw) {
        try {
            Drawable m = mono(raw);
            if (m == null) m = mono(roundIcon(pm, info));
            return m == null ? null : m.mutate();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Resource ids read from apps, by package. An update of an app can give its resources other ids while this process
     * goes on (a launcher runs for weeks): one counts for the install it was read from only (ApplicationInfo.sourceDir).
     */
    static final class AppIds {
        private static final class Id {
            final String dir;
            final int id;

            Id(String dir, int id) {
                this.dir = dir;
                this.id = id;
            }
        }

        private final ConcurrentHashMap<String, Id> ids = new ConcurrentHashMap<>();

        /** Package [pkg]'s id, when it was read from the install at [dir]; else null. */
        @Nullable
        Integer of(@NonNull String pkg, @Nullable String dir) {
            Id known = ids.get(pkg);
            return known != null && java.util.Objects.equals(known.dir, dir) ? known.id : null;
        }

        /** The last id read for package [pkg], from whichever install; null when none was. */
        @Nullable
        Integer last(@NonNull String pkg) {
            Id known = ids.get(pkg);
            return known == null ? null : known.id;
        }

        void put(@NonNull String pkg, @Nullable String dir, int id) {
            ids.put(pkg, new Id(dir, id));
        }

        /** Whether some app has one (0 is none). */
        boolean any() {
            for (Id v : ids.values()) if (v.id != 0) return true;
            return false;
        }
    }

    /**
     * Calendar apps with an icon per day of the month: package -> the array of the 31 icons (0: none). Launchers read
     * them from the meta-data "&lt;package&gt;.dynamic_icons" on the app's launcher activity (Google Calendar has it).
     */
    private static final AppIds dayIcons = new AppIds();
    private static volatile PackageManager lastPm;

    /** The package manager to ask about calendars before any icon was loaded (the launcher's). */
    public static void usePackageManager(@Nullable PackageManager pm) {
        if (lastPm == null && pm != null) lastPm = pm;
    }

    /** Today's day of the month (1..31). */
    public static int day() {
        return java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH);
    }

    /** App [info]'s array of icons per day, or 0 (read once per install; only packages named like a calendar are asked). */
    public static int dayIconsArray(@NonNull PackageManager pm, @NonNull ActivityInfo info) {
        String dir = info.applicationInfo == null ? null : info.applicationInfo.sourceDir;
        Integer known = dayIcons.of(info.packageName, dir);
        if (known != null) return known;
        int arr = 0;
        try {
            android.os.Bundle md = info.metaData;
            if (md == null && info.packageName.contains("calendar")) {
                md = pm.getActivityInfo(new ComponentName(info.packageName, info.name), PackageManager.GET_META_DATA).metaData;
            }
            if (md != null) arr = md.getInt(info.packageName + ".dynamic_icons", 0);
        } catch (Throwable ignored) {
        }
        dayIcons.put(info.packageName, dir, arr);
        return arr;
    }

    /** App [info]'s icon for day [day] (1..31) when it has one per day, else null. */
    @Nullable
    public static Drawable dayIcon(@NonNull PackageManager pm, @NonNull ActivityInfo info, int day) {
        int arr = dayIconsArray(pm, info);
        if (arr == 0) return null;
        try {
            Resources res = pm.getResourcesForApplication(info.applicationInfo);
            android.content.res.TypedArray a = res.obtainTypedArray(arr);
            try {
                int id = a.length() >= day ? a.getResourceId(day - 1, 0) : 0;
                return id == 0 ? null : appDrawable(pm, info.applicationInfo, id);
            } finally {
                a.recycle();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * What app [pkg]'s icon state adds for the date: "-d" and the day for a calendar with an icon per day (a new day
     * draws it again), else "".
     */
    @NonNull
    public static String dayPart(@Nullable String pkg) {
        if (pkg == null) return "";
        Integer known = dayIcons.last(pkg);
        if (known == null && pkg.contains("calendar")) {
            // (Asked before its icon was loaded in this process: its launcher activity's meta-data.)
            PackageManager pm = lastPm;
            if (pm != null) {
                try {
                    Intent launch = pm.getLaunchIntentForPackage(pkg);
                    ComponentName cn = launch == null ? null : launch.getComponent();
                    if (cn != null) known = dayIconsArray(pm, pm.getActivityInfo(cn, PackageManager.GET_META_DATA));
                } catch (Throwable ignored) {
                }
            }
        }
        return known != null && known != 0 ? "-d" + day() : "";
    }

    /** Whether some app's icon changes with the date (then a date change is worth a refresh). */
    public static boolean anyDayIcons() {
        return dayIcons.any();
    }

    /**
     * The icon exactly as declared by the app, bypassing the system's icon processing (ART+, themes); for a calendar
     * with an icon per day, today's (as launchers draw it). Null when the system only hands out its themed copy.
     */
    @Nullable
    public static Drawable rawIcon(@NonNull PackageManager pm, @NonNull ActivityInfo info) {
        lastPm = pm;
        Drawable today = dayIcon(pm, info, day());
        return today != null ? today : declaredIcon(pm, info);
    }

    /**
     * As {@link #rawIcon}, the same every day: a calendar's icon as declared, not today's. One whose declared icon has no
     * monochrome layer while its days have gives its last day's, so that its glyph is of the same kind as theirs.
     */
    @Nullable
    public static Drawable fixedIcon(@NonNull PackageManager pm, @NonNull ActivityInfo info) {
        Drawable declared = declaredIcon(pm, info);
        if (dayIconsArray(pm, info) == 0 || nativeMono(pm, info, declared) != null) return declared;
        Drawable last = dayIcon(pm, info, 31);
        return last != null && (declared == null || mono(last) != null) ? last : declared;
    }

    @Nullable
    private static Drawable declaredIcon(PackageManager pm, ActivityInfo info) {
        try {
            // (The fields, not getIconResource(): on Huawei/Honor that call marks the icon for theming.)
            int id = info.icon != 0 ? info.icon : info.applicationInfo.icon;
            if (id == 0) return null;
            return appDrawable(pm, info.applicationInfo, id);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Drawable roundIcon(PackageManager pm, ActivityInfo info) throws Exception {
        ApplicationInfo ai = info.applicationInfo;
        if (info.icon != 0 && info.icon != ai.icon) return null;
        int round = roundIconRes(pm, ai);
        return round == 0 ? null : appDrawable(pm, ai, round);
    }

    /**
     * Huawei's and Honor's theme engine: every drawable id once asked for as an icon (getIconResource, loadIcon,
     * LauncherActivityInfo.getIcon) is themed on each later load in the process (flattened onto the theme's plate,
     * no monochrome layer), through any Resources object, and the result stays in that ResourcesImpl's cache.
     */
    private static final Class<?> HW_THEME = hwTheme();
    private static volatile java.lang.reflect.Method hwForget;

    /** (A vendor class, not Android's: present only on Huawei/Honor firmware, where its methods are SDK-listed.) */
    @SuppressLint("PrivateApi")
    @Nullable
    private static Class<?> hwTheme() {
        try {
            return Class.forName("android.hwtheme.HwThemeManager");
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Drawable [id] of app [ai] as the app declares it. On Huawei/Honor the icon mark is taken off first and the
     * drawable is loaded through resources of its own (no cache of themed copies); a bitmap where the app declares
     * an XML drawable is still the theme's, and gives null.
     */
    @Nullable
    static Drawable appDrawable(@NonNull PackageManager pm, @NonNull ApplicationInfo ai, int id) throws Exception {
        Resources res = pm.getResourcesForApplication(ai);
        if (HW_THEME == null) return res.getDrawable(id, null);
        forgetThemed(ai.packageName, id, ai.icon);
        Resources own = ownResources(res);
        Drawable d = own.getDrawable(id, null);
        if (d instanceof BitmapDrawable && !declaresBitmap(own, id)) return null;
        return d;
    }

    /** Whether drawable [id] is a picture or an XML &lt;bitmap&gt;/&lt;nine-patch&gt;: then a BitmapDrawable is the app's own. */
    private static boolean declaresBitmap(Resources res, int id) {
        try {
            android.util.TypedValue v = new android.util.TypedValue();
            res.getValue(id, v, true);
            if (v.string == null || !v.string.toString().endsWith(".xml")) return true;
            try (XmlResourceParser p = res.getXml(id)) {
                int ev = p.next();
                while (ev != XmlPullParser.START_TAG && ev != XmlPullParser.END_DOCUMENT) ev = p.next();
                return ev == XmlPullParser.START_TAG && ("bitmap".equals(p.getName()) || "nine-patch".equals(p.getName()));
            }
        } catch (Throwable t) {
            return true;
        }
    }

    /** HwThemeManager.removeIconCache(name, package, id, app icon id): SDK-listed on both brands' firmware. */
    private static void forgetThemed(String pkg, int id, int appIcon) {
        try {
            java.lang.reflect.Method m = hwForget;
            if (m == null) {
                m = HW_THEME.getMethod("removeIconCache", String.class, String.class, int.class, int.class);
                hwForget = m;
            }
            m.invoke(null, null, pkg, id, appIcon);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Resources with a ResourcesImpl of their own, so none of the themed copies cached for the app's shared one.
     * (The constructor is deprecated for apps building their own resources; this is the one way to get a fresh cache.)
     */
    @SuppressWarnings("deprecation")
    private static Resources ownResources(Resources res) {
        return new Resources(res.getAssets(), res.getDisplayMetrics(), res.getConfiguration());
    }

    /**
     * ApplicationInfo.roundIconRes is hidden: readable in the launcher, blocked for the settings app (target SDK 37),
     * which reads the attribute from the app's manifest instead.
     */
    @SuppressLint({"BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi"})
    private static int roundIconRes(PackageManager pm, ApplicationInfo ai) {
        if (!roundFieldBlocked) {
            try {
                Field f = roundIconRes;
                if (f == null) {
                    f = ApplicationInfo.class.getDeclaredField("roundIconRes");
                    f.setAccessible(true);
                    roundIconRes = f;
                }
                return f.getInt(ai);
            } catch (Throwable t) {
                roundFieldBlocked = true;
            }
        }
        Integer cached = manifestRound.of(ai.packageName, ai.sourceDir);
        if (cached != null) return cached;
        int id = 0;
        try (XmlResourceParser p = pm.getResourcesForApplication(ai).getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            for (int ev = p.next(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                if (ev != XmlPullParser.START_TAG || !"application".equals(p.getName())) continue;
                for (int i = 0; i < p.getAttributeCount(); i++) {
                    if (p.getAttributeNameResource(i) == android.R.attr.roundIcon) id = p.getAttributeResourceValue(i, 0);
                }
                break;
            }
        } catch (Throwable ignored) {
        }
        manifestRound.put(ai.packageName, ai.sourceDir, id);
        return id;
    }

    /** The monochrome layer of app [info]'s icon for day [day] (a calendar with an icon per day), else null. */
    @Nullable
    public static Drawable dayMono(@NonNull PackageManager pm, @NonNull ActivityInfo info, int day) {
        Drawable d = dayIcon(pm, info, day);
        Drawable m = d == null ? null : mono(d);
        return m == null ? null : m.mutate();
    }

    /** The monochrome layer of an adaptive icon (Android 13 and later; before that there is none). */
    private static Drawable mono(Drawable d) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null;
        return d instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) d).getMonochrome() : null;
    }

    /** Another app's own monochrome layer (activity [act], or the package's launcher activity / app icon). */
    @Nullable
    public static Drawable foreignMono(@NonNull PackageManager pm, @NonNull String pkg, @Nullable String act) throws Exception {
        ActivityInfo info = null;
        if (act != null) {
            info = pm.getActivityInfo(new ComponentName(pkg, act), 0);
        } else {
            List<ResolveInfo> list = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0);
            if (list != null && !list.isEmpty()) info = list.get(0).activityInfo;
        }
        if (info != null) return nativeMono(pm, info);
        ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
        return ai.icon == 0 ? null : mono(appDrawable(pm, ai, ai.icon));
    }

    private static Drawable generated(Resources res, Drawable raw, GenMode mode) {
        try {
            return bitmap(res, MonoGenerator.fromDrawable(raw, mode));
        } catch (Throwable t) {
            return null;
        }
    }

    /** System redraw from the uxicon dirs; same file names the framework uses for the monochrome theme. */
    @Nullable
    public static Drawable systemRedraw(@NonNull Resources res, @NonNull String pkg, @Nullable String act) {
        File f = systemRedrawFile(pkg, act);
        return f == null ? null : bitmap(res, redrawBitmap(f));
    }

    /**
     * The glyph of redraw file [f]: as it is when it has transparent parts; a grey picture of the whole icon (ColorOS
     * downloads some, e.g. Kindle's) is turned into one by {@link MonoGenerator#fromOpaquePicture}.
     */
    @Nullable
    public static Bitmap redrawBitmap(@NonNull File f) {
        Bitmap b = BitmapFactory.decodeFile(f.getPath());
        if (b == null || isGlyphFile(f)) return b;
        Bitmap glyph = MonoGenerator.fromOpaquePicture(b);
        if (glyph != b) b.recycle();
        return glyph;
    }

    /** Whether redraw file [f] is a glyph, by path -> "length:modified:answer". */
    private static final ConcurrentHashMap<String, String> glyphFiles = new ConcurrentHashMap<>();

    /**
     * Whether picture [f] is a glyph as it is: it has transparent parts. ColorOS also downloads redraws that are a
     * grey copy of the whole icon (Kindle's: an opaque greyscale PNG), which {@link #redrawBitmap} converts. Read from
     * the PNG header: alpha channel, or a tRNS chunk before the image data; other formats are left to the decoder.
     */
    static boolean isGlyphFile(@NonNull File f) {
        String stamp = f.length() + ":" + f.lastModified() + ":";
        String known = glyphFiles.get(f.getPath());
        if (known != null && known.startsWith(stamp)) return known.endsWith("1");
        boolean glyph = pngHasTransparency(f) && !mostlyOpaque(f);
        glyphFiles.put(f.getPath(), stamp + (glyph ? "1" : "0"));
        return glyph;
    }

    /** Whether picture [f] is opaque nearly everywhere (an alpha channel kept full): a picture, not a glyph. */
    private static boolean mostlyOpaque(@NonNull File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int side = Math.max(o.outWidth, o.outHeight);
            if (side <= 0) return false;
            o.inJustDecodeBounds = false;
            o.inSampleSize = Math.max(1, Integer.highestOneBit(side / 48));
            Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
            if (b == null) return false;
            int w = b.getWidth();
            int h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            b.recycle();
            int opaque = 0;
            for (int c : px) if ((c >>> 24) > 128) opaque++;
            return opaque > px.length * 0.95f;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean pngHasTransparency(@NonNull File f) {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f), 512))) {
            if (in.readLong() != 0x89504E470D0A1A0AL) return true;
            for (int chunk = 0; chunk < 64; chunk++) {
                int len = in.readInt();
                int type = in.readInt();
                if (len < 0) return true;
                if (type == 0x49484452) { // IHDR
                    if (len < 13) return true;
                    in.skipBytes(9);
                    int colour = in.readUnsignedByte();
                    if (colour == 4 || colour == 6) return true;
                    in.skipBytes(len - 10 + 4);
                    continue;
                }
                if (type == 0x74524E53) return true; // tRNS
                if (type == 0x49444154 || type == 0x49454E44) return false; // IDAT, IEND
                if (in.skipBytes(len + 4) < len + 4) return true;
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    /** The names of the redraws for activity [act] of package [pkg], the first one before the others. */
    private static String[] redrawNames(String pkg, String act) {
        return act == null ? new String[]{"monochrome.png"}
                : "com.android.contacts".equals(pkg) && act.contains("Dialtacts")
                ? new String[]{act + "_monochrome.png", "dialer_monochrome.png", "monochrome.png"}
                : new String[]{act + "_monochrome.png", "monochrome.png"};
    }

    /**
     * The redraws there are for activity [act] of package [pkg], with their sizes and times (none: ""): another text once
     * {@link #systemRedraw} may give another glyph. The files aren't read.
     */
    @NonNull
    public static String redrawStamp(@NonNull String pkg, @Nullable String act) {
        StringBuilder out = new StringBuilder();
        for (String name : redrawNames(pkg, act)) {
            for (String dir : REDRAW_DIRS) {
                File f = new File(dir + pkg, name);
                long size = f.length();
                if (size > 0) out.append(f.getPath()).append(':').append(size).append(':').append(f.lastModified()).append(';');
            }
        }
        return out.toString();
    }

    @Nullable
    public static File systemRedrawFile(@NonNull String pkg, @Nullable String act) {
        String[] names = redrawNames(pkg, act);
        // A glyph first, wherever it is: a grey picture of the whole icon (converted, with some loss) only when there
        // is no glyph.
        File picture = null;
        for (String name : names) {
            for (String dir : REDRAW_DIRS) {
                File f = new File(dir + pkg, name);
                if (!f.isFile()) continue;
                if (isGlyphFile(f)) return f;
                if (picture == null) picture = f;
            }
        }
        return picture;
    }

    private static Drawable bitmap(Resources res, Bitmap b) {
        return b == null ? null : new BitmapDrawable(res, b);
    }
}
