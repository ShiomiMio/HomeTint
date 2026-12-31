// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RotateDrawable;
import android.os.Build;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import moe.shiomi.hometint.core.ColorLook;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Keys;
import moe.shiomi.hometint.core.Resolver;
import moe.shiomi.hometint.core.Rules;

/**
 * Libraries' live icons for the apps whose icon is a library's, as the settings app publishes them (Keys.LIVE), when
 * the module applies libraries itself: a calendar shows today's picture (a colour one through LiveConfig.colorFor, a
 * Monet one through today's file in the rules, LiveConfig.rules), and a clock turns its hands: Launcher3's own live
 * clock made of the library's layers (Pixel / AOSP Launcher3: icon; ColorOS: applyBitmap, colour clocks).
 */
final class LibraryLive {
    private LibraryLive() {}

    /**
     * A clock's layers (roles as LibraryZip.ClockRole ids, files, and their files in dark mode: null for none) first to
     * last, and the time ([hour] 0–11) they show.
     */
    static final class Clock {
        final int hour;
        final int minute;
        final String[] roles;
        final String[] files;
        final String[] dark;

        Clock(int hour, int minute, String[] roles, String[] files, String[] dark) {
            this.hour = hour;
            this.minute = minute;
            this.roles = roles;
            this.files = files;
            this.dark = dark;
        }
    }

    private static final String HOUR = "hour";
    private static final String MINUTE = "minute";
    private static final String SECOND = "second";
    private static final String BACKGROUND = "background";
    /** Share of the 108 dp layers outside the 72 dp viewport, on each side (colour pictures fill the viewport). */
    private static final float OUTSIDE = 1f / 6f;

    private static volatile Map<String, Clock> colorClocks = Collections.emptyMap();
    private static volatile Map<String, Clock> monoClocks = Collections.emptyMap();
    private static volatile Map<String, String[]> colorDays = Collections.emptyMap();
    private static volatile Map<String, String[]> monoDays = Collections.emptyMap();
    /** Colour calendars' days in dark mode, for those that have them. */
    private static volatile Map<String, String[]> darkDays = Collections.emptyMap();
    /** The packages with a colour clock or calendar that looks different in dark mode (LiveConfig.darkPackages). */
    private static volatile Set<String> darkPackages = Collections.emptySet();
    /** What each package's icon state adds for its lines (a change draws its icon again). */
    private static volatile Map<String, String> parts = Collections.emptyMap();
    /** Packages with a calendar (their icon state has the day). */
    private static volatile Set<String> calendarPackages = Collections.emptySet();
    /** The packages with a colour clock or calendar (the launcher's own live icon stays out: ColorOS). */
    private static volatile Set<String> colorPackages = Collections.emptySet();

    /** Reads the published lines ([text], Keys.LIVE). */
    static void load(String text) {
        Map<String, Clock> cc = new HashMap<>();
        Map<String, Clock> mc = new HashMap<>();
        Map<String, String[]> cd = new HashMap<>();
        Map<String, String[]> md = new HashMap<>();
        Map<String, String[]> clocksDark = new HashMap<>();
        Map<String, String[]> daysDark = new HashMap<>();
        Map<String, List<String>> lines = new HashMap<>();
        Set<String> cal = new HashSet<>();
        Set<String> col = new HashSet<>();
        if (text != null) for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0 || line.length() < eq + 3 || line.charAt(eq + 2) != '|') continue;
            String target = Rules.normalizeTarget(line.substring(0, eq).trim());
            char kind = line.charAt(eq + 1);
            String body = line.substring(eq + 3);
            boolean color = kind == 'K' || kind == 'D';
            boolean read;
            if (kind == 'K' || kind == 'k') {
                Clock k = clock(body, color);
                if (k != null) (color ? cc : mc).put(target, k);
                read = k != null;
            } else if (kind == 'D' || kind == 'd') {
                String[] days = body.split(";");
                read = days.length == 31 && allFiles(days, color);
                if (read) (color ? cd : md).put(target, days);
            } else if (kind == 'N' || kind == 'E') {
                String[] files = body.split(";");
                read = allFiles(files, true) && (kind == 'N' || files.length == 31);
                if (read) (kind == 'N' ? clocksDark : daysDark).put(target, files);
            } else {
                read = false;
            }
            if (!read) continue;
            String pkg = packageOf(target);
            lines.computeIfAbsent(pkg, p -> new ArrayList<>()).add(line);
            if (kind == 'D' || kind == 'd') cal.add(pkg);
            if (color) col.add(pkg);
        }
        // (Dark pictures of a clock or calendar that is here, a clock's as many as it has layers.)
        clocksDark.forEach((t, files) -> cc.computeIfPresent(t, (k, c) ->
                files.length == c.files.length ? new Clock(c.hour, c.minute, c.roles, c.files, files) : c));
        daysDark.keySet().retainAll(cd.keySet());
        Set<String> dark = new HashSet<>();
        for (Map.Entry<String, Clock> e : cc.entrySet()) if (e.getValue().dark != null) dark.add(packageOf(e.getKey()));
        for (String t : daysDark.keySet()) dark.add(packageOf(t));
        Map<String, String> ps = new HashMap<>();
        for (Map.Entry<String, List<String>> e : lines.entrySet()) {
            List<String> l = e.getValue();
            Collections.sort(l);
            ps.put(e.getKey(), "-L" + Integer.toHexString(String.join("\n", l).hashCode()));
        }
        colorClocks = cc;
        monoClocks = mc;
        colorDays = cd;
        monoDays = md;
        darkDays = daysDark;
        darkPackages = dark;
        parts = ps;
        calendarPackages = cal;
        colorPackages = col;
        todayBase = null;
    }

    /** "hour,minute,second|role:file;…" ([color]: colour files, else masks); null when malformed. */
    private static Clock clock(String body, boolean color) {
        int bar = body.indexOf('|');
        if (bar <= 0) return null;
        String[] time = body.substring(0, bar).split(",");
        String[] layers = body.substring(bar + 1).split(";");
        if (time.length != 3 || layers.length == 0) return null;
        String[] roles = new String[layers.length];
        String[] files = new String[layers.length];
        for (int i = 0; i < layers.length; i++) {
            int colon = layers[i].indexOf(':');
            if (colon <= 0) return null;
            roles[i] = layers[i].substring(0, colon);
            files[i] = layers[i].substring(colon + 1);
        }
        if (!allFiles(files, color)) return null;
        try {
            int hour = Integer.parseInt(time[0].trim());
            int minute = Integer.parseInt(time[1].trim());
            if (hour < 0 || hour > 11 || minute < 0 || minute > 59) return null;
            return new Clock(hour, minute, roles, files, null);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Whether every one of [ids] is a remote file's name: colour files ("c" + hex) when [color], else masks. */
    private static boolean allFiles(String[] ids, boolean color) {
        for (String id : ids) {
            if (color ? !isColorId(id) : !Keys.isFileId(id)) return false;
        }
        return true;
    }

    private static boolean isColorId(String s) {
        if (s == null || s.length() < 2 || s.length() > 64 || s.charAt(0) != 'c') return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }

    private static String packageOf(String target) {
        int slash = target.indexOf('/');
        return slash < 0 ? target : target.substring(0, slash);
    }

    private static <T> T find(Map<String, T> m, String pkg, String act) {
        if (m.isEmpty() || pkg == null) return null;
        T v = act == null ? null : m.get(pkg + "/" + act);
        return v != null ? v : m.get(pkg);
    }

    // ------------------------------------------------------------------------------------------------- state

    /** What app [pkg]'s icon state adds: its live icons' lines, and the day for a calendar; "" when it has none. */
    static String statePart(String pkg) {
        if (pkg == null) return "";
        String s = parts.get(pkg);
        if (s == null) return "";
        return calendarPackages.contains(pkg) ? s + "d" + Resolver.day() : s;
    }

    /** The packages with a colour clock or calendar that looks different in dark mode. */
    static Set<String> darkPackages() {
        return darkPackages;
    }

    /** Whether a library calendar is in use (a new day draws it again). */
    static boolean anyCalendars() {
        return !calendarPackages.isEmpty();
    }

    /** Whether a library gives package [pkg] a colour clock or calendar (the launcher's own live one then stays out). */
    static boolean ownsLiveIcon(String pkg) {
        return pkg != null && colorPackages.contains(pkg);
    }

    // ----------------------------------------------------------------------------------------------- calendars

    /** Today's colour file of the library calendar for [pkg] / [act]; null when it has none. */
    static String colorDay(String pkg, String act) {
        String[] days = find(colorDays, pkg, act);
        return days == null ? null : days[Resolver.day() - 1];
    }

    /** Its colour file for today in dark mode; null when that calendar has none (it stays as it is). */
    static String darkDay(String pkg, String act) {
        // (Of the calendar colorDay takes: an entry point's own without dark days doesn't take the package's.)
        String target = colorDays.containsKey(pkg + "/" + act) ? pkg + "/" + act : pkg;
        String[] days = darkDays.get(target);
        return days == null ? null : days[Resolver.day() - 1];
    }

    private static volatile Rules todayBase;
    private static volatile int todayDay;
    private static volatile Rules today;

    /** [base] with each library Monet calendar's picture for today in place of its icon. */
    static Rules today(Rules base) {
        Map<String, String[]> days = monoDays;
        if (days.isEmpty()) return base;
        int day = Resolver.day();
        Rules t = today;
        if (todayBase == base && todayDay == day && t != null) return t;
        Map<String, String> files = new HashMap<>();
        for (Map.Entry<String, String[]> e : days.entrySet()) files.put(e.getKey(), e.getValue()[day - 1]);
        t = base.withFiles(files);
        today = t;
        todayDay = day;
        todayBase = base;
        return t;
    }

    // -------------------------------------------------------------------------------------------------- clocks

    /** A clock face: its background, its foreground layers, the hands' layers (-1: none) and the time they show. */
    static final class Face {
        Drawable back;
        final List<Drawable> layers = new ArrayList<>();
        int hour = -1;
        int minute = -1;
        int second = -1;
        int defaultHour;
        int defaultMinute;
        int defaultSecond;
    }

    /**
     * Pixel / AOSP Launcher3: app [ai]'s live clock from a library ([d]: the launcher's icon for it), or null when no
     * library gives it one (the icon is then made as for any app). A colour clock is the face, drawn as made, as an
     * icon pack's; else the app's icon as it would show (a live clock of its own keeps turning). A Monet clock's layers
     * become the monochrome layer, at the same layer indexes so its hands turn with the face's, at the app's glyph
     * size; without one, the app's glyph is.
     */
    static Drawable icon(Context ctx, ActivityInfo ai, Drawable d) {
        if (ctx == null || ai == null || d == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null;
        String pkg = ai.packageName;
        String act = ai.name;
        Clock color = find(colorClocks, pkg, act);
        // ("System icon": the app's own.)
        if (color != null && LiveConfig.colorSet(pkg, act) && LiveConfig.colorFor(pkg, act) == null) color = null;
        Clock mono = find(monoClocks, pkg, act);
        if (color == null && mono == null) return null;
        try {
            Rules rules = LiveConfig.rules();
            // The app's own monochrome layer comes before libraries and it has one (a live clock's copy, below, loses
            // it): that one, as for any app (Launcher3Hooks.decorate).
            int own = rules.chain.indexOf(Rules.Stage.NATIVE);
            int lib = rules.chain.indexOf(Rules.Stage.LIBRARY);
            Drawable ownMono = own >= 0 && (lib < 0 || own < lib) && rules.find(pkg, act) == null && rules.scale == 1f
                    && d instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) d).getMonochrome() : null;
            if (ownMono != null) mono = null;
            if (color == null && mono == null) return null;
            Drawable raw = copy(ctx, d);
            Resolver.Result r = Resolver.resolve(ctx, new ComponentName(pkg, act), ai, rules, raw, LiveConfig.FILES);
            // (The app's Monet icon is the library's only when the library stage or a library icon picked by hand gives it.)
            if (mono != null && r.source != Resolver.Source.LIBRARY && r.source != Resolver.Source.RULE_FILE) mono = null;
            if (color == null && mono == null) return null;
            int px = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
            Face face = null;
            boolean asIs = false;
            // (In its own outline, as the library's other icons kept as made.)
            boolean whole = false;
            if (color != null) {
                face = colorFace(ctx, color, px, cut(pkg, act));
                asIs = face != null;
                whole = asIs && keptAsMade(pkg, act) && !LiveConfig.fillShape();
                if (whole) faceToBack(face);
            }
            if (face == null) {
                if (mono == null) return null;
                Drawable shown = Launcher3Hooks.decorated(ctx, ai, d);
                asIs = PackLayer.drawnAsIs(shown);
                face = faceOf(shown, mono);
                whole = asIs && Launcher3Hooks.flat(shown) != null || PackLayer.ownOutline(shown);
            }
            if (face == null) return null;
            Drawable glyph = mono != null ? monoLayers(ctx, mono, face, r.scale) : null;
            // (The app's own turning layers, each at the layer the library's face has that hand on.)
            if (glyph == null && (ownMono != null || r.glyph == null || r.source == Resolver.Source.NATIVE)) glyph = ownMonet(d, face, r.scale);
            if (glyph == null) glyph = ownMono;
            if (glyph == null) {
                glyph = r.glyph != null ? r.glyph : d instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) d).getMonochrome() : null;
            }
            Drawable live = make(pkg, face, glyph, color != null && asIs && !whole);
            if (live != null && asIs) PackLayer.drawAsIs(live);
            if (live != null && whole) PackLayer.keepOutline(live);
            return live;
        } catch (Throwable t) {
            ModuleMain.log("library clock for " + pkg + " left out: " + t);
            return null;
        }
    }

    /**
     * ColorOS: the launcher's cache entry [info] for [lai] as the library's clock, made by the launcher's own icon factory
     * (a live clock entry): its colour clock, its Monet clock (PackLayer.theme) or both; [info] itself when no library
     * gives it one.
     */
    static Object applyBitmap(Context ctx, LauncherActivityInfo lai, Object info) {
        if (ctx == null || lai == null || info == null) return info;
        ComponentName cn = lai.getComponentName();
        String pkg = cn.getPackageName();
        Clock color = find(colorClocks, pkg, cn.getClassName());
        // ("System icon": the app's own.)
        if (color != null && LiveConfig.colorSet(pkg, cn.getClassName()) && LiveConfig.colorFor(pkg, cn.getClassName()) == null) color = null;
        Clock mono = find(monoClocks, pkg, cn.getClassName());
        if (color == null && mono == null) return info;
        try {
            Object entry = color == null ? null : colorEntry(ctx, pkg, color, lai, info);
            if (mono == null) return entry != null ? entry : info;
            // (The app's Monet icon is the library's only when the library stage or a library icon picked by hand gives it.)
            Resolver.Result r = Resolver.resolve(ctx, cn, lai.getActivityInfo(), LiveConfig.rules(), LiveConfig.FILES);
            if (r.source != Resolver.Source.LIBRARY && r.source != Resolver.Source.RULE_FILE) return entry != null ? entry : info;
            // (An icon pack's clock, already an entry of that kind, keeps its colours.)
            if (entry == null) entry = PackLayer.isClockEntry(info) ? info : stillEntry(ctx, pkg, lai, info);
            if (entry == null) return info;
            Face f = blank(mono);
            Drawable glyph = monoLayers(ctx, mono, f, r.scale * PackLayer.clockGlyphScale(ctx, entry));
            Drawable live = glyph == null ? null : make(pkg, f, glyph, false);
            if (live != null) PackLayer.theme(entry, live);
            return entry;
        } catch (Throwable t) {
            ModuleMain.log("library clock for " + pkg + " left out: " + t);
            return info;
        }
    }

    /** ColorOS: the entry of colour clock [color], as large as the app icons around it and of their shape; null when it can't be made. */
    private static Object colorEntry(Context ctx, String pkg, Clock color, LauncherActivityInfo lai, Object info) {
        String act = lai.getComponentName().getClassName();
        Face face = colorFace(ctx, color, Math.round(108 * ctx.getResources().getDisplayMetrics().density), cut(pkg, act));
        if (face == null) return null;
        faceToBack(face);
        boolean whole = keptAsMade(pkg, act) && !LiveConfig.fillShape();
        Drawable live = make(pkg, face, null, !whole);
        if (live != null && whole) PackLayer.keepOutline(live);
        Object entry = live == null ? null : PackLayer.launcherBitmap(ctx, live);
        if (entry == null) return null;
        // (The plate the Monet icons are on has both their size and their shape.)
        Object icon = Ref.get(entry, "icon");
        Bitmap plate = icon instanceof Bitmap b ? MonoLayer.plate(b.getWidth()) : null;
        if (plate != null && live instanceof AdaptiveIconDrawable a) PackLayer.fit(entry, a, IconRender.alphaBounds(plate, 128), plate);
        PackLayer.carry(info, entry);
        MonoLayer.attach(ctx, lai, entry);
        return entry;
    }

    /** ColorOS: a clock entry that shows app icon [info] as it is, for a Monet clock to go with; null when it can't be made. */
    private static Object stillEntry(Context ctx, String pkg, LauncherActivityInfo lai, Object info) {
        Object icon = Ref.get(info, "icon");
        Bitmap plate = icon instanceof Bitmap b ? MonoLayer.plate(b.getWidth()) : null;
        if (plate == null) return null;
        Face none = new Face();
        none.layers.add(new ColorDrawable(0));
        none.layers.add(new ColorDrawable(0));
        none.hour = 0;
        none.minute = 1;
        Drawable live = make(pkg, none, null, false);
        Object entry = live == null ? null : PackLayer.launcherBitmap(ctx, live);
        if (entry == null || !Ref.set(entry, "icon", icon) || !Ref.set(entry, "mFlattenedBackground", icon)) return null;
        Ref.set(entry, "color", Ref.get(info, "color"));
        Ref.set(entry, "boundsOffset", IconRender.alphaBounds(plate, 128).left / (float) plate.getWidth());
        PackLayer.carry(info, entry);
        MonoLayer.attach(ctx, lai, entry);
        return entry;
    }

    /** A face with only room for [mono]'s hands. */
    private static Face blank(Clock mono) {
        Face f = new Face();
        f.defaultHour = mono.hour;
        f.defaultMinute = mono.minute;
        f.layers.add(new ColorDrawable(0));
        for (String role : mono.roles) {
            if (HOUR.equals(role) && f.hour < 0) {
                f.hour = f.layers.size();
                f.layers.add(new ColorDrawable(0));
            } else if (MINUTE.equals(role) && f.minute < 0) {
                f.minute = f.layers.size();
                f.layers.add(new ColorDrawable(0));
            }
        }
        return f;
    }

    /**
     * [f] with the layers under its hands in its background: ColorOS's clock cuts only that to a shape of ours
     * (PackLayer.fit), and one with an outline of its own is drawn from it (PackLayer.ownOutline).
     */
    static void faceToBack(Face f) {
        int first = f.layers.size();
        for (int hand : new int[]{f.hour, f.minute, f.second}) if (hand >= 0) first = Math.min(first, hand);
        if (first == 0 || first == f.layers.size()) return;
        List<Drawable> under = new ArrayList<>(f.layers.subList(0, first));
        if (f.back != null) under.add(0, f.back);
        f.back = PackLayer.stacked(under.toArray(new Drawable[0]));
        f.layers.subList(0, first).clear();
        if (f.hour >= 0) f.hour -= first;
        if (f.minute >= 0) f.minute -= first;
        if (f.second >= 0) f.second -= first;
    }

    /** Whether the colour icon of activity [act] of [pkg] is drawn in its own outline, not cut to the system's shape by the launcher. */
    private static boolean keptAsMade(String pkg, String act) {
        LiveConfig.ColorIcon icon = LiveConfig.colorFor(pkg, act);
        return icon != null && !icon.shaped;
    }

    /** Whether its library has the colour icon of activity [act] of [pkg] cut to the system's shape. */
    private static boolean cut(String pkg, String act) {
        LiveConfig.ColorIcon icon = LiveConfig.colorFor(pkg, act);
        return icon != null && icon.cut;
    }

    static boolean hasColorClock(ComponentName cn) {
        return find(colorClocks, cn.getPackageName(), cn.getClassName()) != null;
    }

    static boolean hasMonetClock(ComponentName cn) {
        return find(monoClocks, cn.getPackageName(), cn.getClassName()) != null;
    }

    /**
     * One UI Home, vivo's launcher: the library's Monet clock for [cn] at the time, its glyph at size [scale] in [fg] on
     * [bg]; null when it gives none.
     */
    static Drawable monetClock(Context ctx, ComponentName cn, int bg, int fg, float scale) {
        String pkg = cn.getPackageName();
        Clock mono = find(monoClocks, pkg, cn.getClassName());
        if (mono == null) return null;
        try {
            String key = "monet:" + String.join(";", mono.files) + "|" + String.join(";", mono.roles) + "|" + mono.hour + ":" + mono.minute
                    + "|" + bg + "," + fg + "," + scale;
            return PackLayer.pictureClock(key, () -> {
                Face f = blank(mono);
                Drawable glyph = monoLayers(ctx, mono, f, scale);
                if (glyph == null) return null;
                glyph.setTint(fg);
                return new PackLayer.Ready(new AdaptiveIconDrawable(new ColorDrawable(bg), glyph), hands(f), false);
            });
        } catch (Throwable t) {
            ModuleMain.log("library clock for " + pkg + " left out: " + t);
            return null;
        }
    }

    /** One UI Home, vivo's launcher: the library's colour clock for [cn] (PackLayer.liveClock); null when it gives none. */
    static Drawable colorClock(Context ctx, ComponentName cn) {
        String pkg = cn.getPackageName();
        Clock color = find(colorClocks, pkg, cn.getClassName());
        if (color == null) return null;
        try {
            // (As its other icons there: whole where kept as made, else cut to the shape.)
            boolean whole = keptAsMade(pkg, cn.getClassName()) && !LiveConfig.fillShape();
            int px = Math.round(108 * ctx.getResources().getDisplayMetrics().density);
            boolean cut = cut(pkg, cn.getClassName());
            Drawable dark = color.dark != null && LiveConfig.night ? colorClock(ctx, color, color.dark, px, whole, cut) : null;
            return dark != null ? dark : colorClock(ctx, color, color.files, px, whole, cut);
        } catch (Throwable t) {
            ModuleMain.log("library clock for " + pkg + " left out: " + t);
            return null;
        }
    }

    /**
     * Clock [k] of pictures [files], its own or those for dark mode; null when one can't be read. (Kept by the pictures it
     * is made of: one made while the mode changes is never taken for the other mode's.)
     */
    private static Drawable colorClock(Context ctx, Clock k, String[] files, int px, boolean whole, boolean cut) {
        ColorLook look = LiveConfig.look;
        String key = String.join(";", files) + "|" + String.join(";", k.roles) + "|" + k.hour + ":" + k.minute + "|" + px + whole + cut
                + ColorLook.text(look) + (look != null && look.shape == null && (cut || look.fill) ? "|" + ColorLayer.shapeMark() : "");
        return PackLayer.pictureClock(key, () -> {
            Face face = colorFace(ctx, k, files, px, cut);
            return face == null ? null : new PackLayer.Ready(layers(face, null, !whole), hands(face), whole);
        });
    }

    /** Launcher3's live clock of [face] with [glyph] as its monochrome layer ([fill]: the face drawn to fill the icon). */
    static Drawable make(String pkg, Face face, Drawable glyph, boolean fill) {
        AdaptiveIconDrawable clock = layers(face, glyph, fill);
        // (Any id: the drawable comes from here.)
        return PackLayer.liveClock("library clock for " + pkg, 1, id -> clock, hands(face));
    }

    private static PackSource.Clock hands(Face face) {
        return new PackSource.Clock(face.hour, face.minute, face.second, face.defaultHour, face.defaultMinute, face.defaultSecond);
    }

    /** [face] with [glyph] as its monochrome layer, as an adaptive icon ([fill]: the face drawn to fill it). */
    private static AdaptiveIconDrawable layers(Face face, Drawable glyph, boolean fill) {
        LayerDrawable fg = PackLayer.stacked(face.layers.toArray(new Drawable[0]));
        Drawable back = face.back != null ? face.back : new ColorDrawable(0);
        AdaptiveIconDrawable base = glyph != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? new AdaptiveIconDrawable(back, fg, glyph) : new AdaptiveIconDrawable(back, fg);
        return fill ? PackLayer.filled(base, hands(face)) : base;
    }

    /**
     * A library colour clock's face: its layers' pictures filling the icon's visible part, in dark mode those for it
     * where the clock has them and they can be read; null when one can't be read. [cut]: its library has it cut to the
     * system's icon shape (for a look, Keys.COLOR_LOOK; else the launcher does that).
     */
    private static Face colorFace(Context ctx, Clock k, int px, boolean cut) {
        Face dark = k.dark != null && LiveConfig.night ? colorFace(ctx, k, k.dark, px, cut) : null;
        return dark != null ? dark : colorFace(ctx, k, k.files, px, cut);
    }

    private static Face colorFace(Context ctx, Clock k, String[] files, int px, boolean cut) {
        List<String> roles = new ArrayList<>();
        List<Bitmap> pictures = new ArrayList<>();
        for (int i = 0; i < files.length; i++) {
            // (Launcher3 turns no second hand.)
            if (SECOND.equals(k.roles[i])) continue;
            Bitmap b = LiveConfig.colorFile(files[i], px);
            if (b == null) return null;
            roles.add(k.roles[i]);
            pictures.add(b);
        }
        ColorLook look = LiveConfig.look;
        if (look != null) dress(look, roles, pictures, cut);
        Face f = new Face();
        f.defaultHour = k.hour;
        f.defaultMinute = k.minute;
        for (int i = 0; i < pictures.size(); i++) {
            String role = roles.get(i);
            Drawable picture = new BitmapDrawable(ctx.getResources(), pictures.get(i));
            if (BACKGROUND.equals(role) && f.back == null) {
                f.back = new InsetDrawable(picture, Launcher3Hooks.BLEED);
                continue;
            }
            if (HOUR.equals(role) && f.hour < 0) f.hour = f.layers.size();
            else if (MINUTE.equals(role) && f.minute < 0) f.minute = f.layers.size();
            else role = "";
            f.layers.add(new InsetDrawable(turned(picture, role, k, f), OUTSIDE));
        }
        return f.layers.isEmpty() ? null : f;
    }

    /**
     * A clock's layers in [look]: those under its hands as one picture in the shape and at the size of every other colour
     * icon, the hands and what is above them where that puts them.
     */
    private static void dress(ColorLook look, List<String> roles, List<Bitmap> pictures, boolean cut) {
        int most = 1;
        for (Bitmap b : pictures) most = Math.max(most, Math.max(b.getWidth(), b.getHeight()));
        int side = most, under = 0;
        while (under < roles.size() && !HOUR.equals(roles.get(under)) && !MINUTE.equals(roles.get(under))) under++;
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        Bitmap face = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(face);
        for (Bitmap b : pictures.subList(0, under)) c.drawBitmap(b, null, new RectF(0, 0, side, side), p);
        ColorLook.Drawn drawn = look.placed(face, side, cut, () -> ColorLayer.trimmedShape(side));
        RectF at = drawn.place(side, side);
        if (Math.abs(at.centerX() - side / 2f) > 0.5f || Math.abs(at.centerY() - side / 2f) > 0.5f) {
            // (The hands turn about the icon's middle: a face off the picture's middle, over a shadow, fills the shape
            // only as far as it reaches on every side of it.)
            Rect r = IconRender.opaqueSquare(face);
            int half = Math.min(Math.min(side / 2 - r.left, r.right - side / 2), Math.min(side / 2 - r.top, r.bottom - side / 2));
            if (half > r.width() * 0.4f) {
                Bitmap middle = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
                Rect part = new Rect(side / 2 - half, side / 2 - half, side / 2 + half, side / 2 + half);
                new Canvas(middle).drawBitmap(face, part, part, null);
                drawn = look.placed(middle, side, cut, () -> ColorLayer.trimmedShape(side));
            }
        }
        for (int i = under; i < pictures.size(); i++) {
            Bitmap moved = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
            new Canvas(moved).drawBitmap(pictures.get(i), null, drawn.place(side, side), p);
            pictures.set(i, moved);
        }
        roles.subList(0, under).clear();
        pictures.subList(0, under).clear();
        // (A layer, not the background: that is drawn a little past the edge, for the launcher to cut.)
        roles.add(0, "");
        pictures.add(0, drawn.picture);
    }

    /**
     * The face of icon [shown] (the app's as it would show) for a Monet clock [mono]: a live clock's own layers and
     * hands (Launcher3's ClockDrawableWrapper), else the icon as a picture with room for [mono]'s hands.
     */
    private static Face faceOf(Drawable shown, Clock mono) {
        Face f = ownFace(shown);
        if (f == null) {
            f = new Face();
            f.defaultHour = mono.hour;
            f.defaultMinute = mono.minute;
            Drawable flat = PackLayer.drawnAsIs(shown) ? Launcher3Hooks.flat(shown) : null;
            if (flat != null) {
                f.back = new InsetDrawable(flat, OUTSIDE);
                f.layers.add(new ColorDrawable(0));
            } else if (shown instanceof AdaptiveIconDrawable) {
                f.back = ((AdaptiveIconDrawable) shown).getBackground();
                Drawable fg = ((AdaptiveIconDrawable) shown).getForeground();
                f.layers.add(fg != null ? fg : new ColorDrawable(0));
            } else {
                // (A legacy icon on a white plate, as launchers wrap them.)
                f.back = new ColorDrawable(Color.WHITE);
                f.layers.add(Launcher3Hooks.onPlate(shown));
            }
        }
        // Room for the Monet clock's hands where the face has none of that kind.
        for (String role : mono.roles) {
            if (HOUR.equals(role) && (f.hour < 0 || f.hour >= f.layers.size())) {
                f.hour = f.layers.size();
                f.layers.add(new ColorDrawable(0));
            } else if (MINUTE.equals(role) && (f.minute < 0 || f.minute >= f.layers.size())) {
                f.minute = f.layers.size();
                f.layers.add(new ColorDrawable(0));
            }
        }
        return f;
    }

    /** Launcher3's clock animation info of [d] where it is a live clock, else null. */
    private static Object liveInfo(Drawable d) {
        return d instanceof AdaptiveIconDrawable && d.getClass() != AdaptiveIconDrawable.class ? animationInfo(d) : null;
    }

    /**
     * A copy of [d], an icon the launcher just loaded, to take apart; of a live clock the icon it was made from: on Android
     * 13 to 16 the clock itself has no monochrome layer to copy. Null when [d] can't be copied.
     */
    static Drawable copy(Context ctx, Drawable d) {
        Object info = liveInfo(d);
        Drawable.ConstantState state = info != null && Ref.get(info, "baseDrawableState") instanceof Drawable.ConstantState base ? base : d.getConstantState();
        return state == null ? null : state.newDrawable(ctx.getResources());
    }

    /** The face of [shown] where it is Launcher3's live clock (ClockDrawableWrapper): its layers, hands and default time; else null. */
    static Face ownFace(Drawable shown) {
        Object info = liveInfo(shown);
        Object base = info == null ? null : Ref.get(info, "baseDrawableState");
        Drawable made = base instanceof Drawable.ConstantState ? ((Drawable.ConstantState) base).newDrawable() : null;
        if (!(made instanceof AdaptiveIconDrawable) || !(((AdaptiveIconDrawable) made).getForeground() instanceof LayerDrawable)) return null;
        AdaptiveIconDrawable a = (AdaptiveIconDrawable) made;
        LayerDrawable fg = (LayerDrawable) a.getForeground();
        Face f = new Face();
        f.back = a.getBackground();
        for (int i = 0; i < fg.getNumberOfLayers(); i++) {
            Drawable l = fg.getDrawable(i);
            f.layers.add(l != null ? l : new ColorDrawable(0));
        }
        f.hour = Ref.getInt(info, "hourLayerIndex", -1);
        f.minute = Ref.getInt(info, "minuteLayerIndex", -1);
        f.second = Ref.getInt(info, "secondLayerIndex", -1);
        f.defaultHour = Ref.getInt(info, "defaultHour", 0);
        f.defaultMinute = Ref.getInt(info, "defaultMinute", 0);
        f.defaultSecond = Ref.getInt(info, "defaultSecond", 0);
        return f;
    }

    /**
     * Live clock [live]'s own monochrome layers for [face], at glyph size [scale]: each hand at [face]'s layer of that
     * hand, turned from its default time, the rest together at a layer no hand is at; null when it has none that turn.
     */
    private static Drawable ownMonet(Drawable live, Face face, float scale) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null;
        Object info = liveInfo(live);
        if (info == null || !(((AdaptiveIconDrawable) live).getMonochrome() instanceof LayerDrawable own)) return null;
        int hour = Ref.getInt(info, "hourLayerIndex", -1), minute = Ref.getInt(info, "minuteLayerIndex", -1);
        float hourTurn = 30f * (face.defaultHour - Ref.getInt(info, "defaultHour", 0));
        float minuteTurn = 6f * (face.defaultMinute - Ref.getInt(info, "defaultMinute", 0));
        int n = Math.max(face.layers.size(), Math.max(face.hour, face.minute) + 1);
        Drawable[] slots = new Drawable[n + 1];
        List<Drawable> rest = new ArrayList<>();
        for (int i = 0; i < own.getNumberOfLayers(); i++) {
            Drawable l = own.getDrawable(i);
            if (l == null) continue;
            int at = i == hour ? face.hour : i == minute ? face.minute : -1;
            if (at >= 0) slots[at] = Resolver.scaled(turnedBy(l, i == hour ? hourTurn : minuteTurn), scale);
            else rest.add(l);
        }
        for (int i = 0; i < n; i++) if (slots[i] == null) slots[i] = new ColorDrawable(0);
        slots[n] = Resolver.scaled(PackLayer.stacked(rest.toArray(new Drawable[0])), scale);
        return PackLayer.stacked(slots);
    }

    /**
     * A hand of a live clock's own, which Launcher3 turns by level from its default time, in a clock with another one:
     * turned by the [turn] degrees between the two.
     */
    private static Drawable turnedBy(Drawable hand, float turn) {
        if (turn == 0f) return hand;
        RotateDrawable r = new RotateDrawable();
        r.setDrawable(hand);
        r.setFromDegrees(turn);
        r.setToDegrees(turn);
        return started(r);
    }

    /** ColorOS: live clock [live] with nothing but its own monochrome layers, at glyph size [scale] (PackLayer.theme); null when it has none. */
    static Drawable monet(Drawable live, float scale) {
        Face own = ownFace(live);
        if (own == null) return null;
        for (int i = 0; i < own.layers.size(); i++) own.layers.set(i, new ColorDrawable(0));
        own.back = null;
        Drawable glyph = ownMonet(live, own, scale);
        if (glyph == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Drawable still = ((AdaptiveIconDrawable) live).getMonochrome();
            glyph = still == null ? null : Resolver.scaled(still, scale);
        }
        return glyph == null ? null : make("the icon pack", own, glyph, false);
    }

    /**
     * Launcher3's live clock [d] with another monochrome layer: those of the app's own clock [of] (or [d] itself) at glyph
     * size [scale] ([own]), or still [glyph]; null when [d] is no live clock.
     */
    static Drawable withGlyph(Drawable d, Drawable of, String pkg, boolean own, float scale, Drawable glyph) {
        Face face = ownFace(d);
        if (face == null) return null;
        Drawable layers = own ? ownMonet(of, face, scale) : null;
        return make(pkg, face, layers != null ? layers : glyph, false);
    }

    /** Launcher3's clock animation info held by live clock [d] (its field's name by version); null when none. */
    private static Object animationInfo(Drawable d) {
        Object info = Ref.get(d, "animationInfo");
        return info != null ? info : Ref.get(d, "mAnimationInfo");
    }

    /**
     * Monet clock [k]'s layers as a monochrome layer list for [face]: each hand at the face's layer of that hand (turned
     * from the face's time), the rest together at its first other layer, each at glyph size [scale]; null when a mask
     * can't be read.
     */
    private static Drawable monoLayers(Context ctx, Clock k, Face face, float scale) {
        Drawable[] slots = new Drawable[face.layers.size()];
        List<Drawable> statics = new ArrayList<>();
        for (int i = 0; i < k.files.length; i++) {
            String role = k.roles[i];
            if (SECOND.equals(role)) continue;
            Bitmap b = LiveConfig.FILES.load(k.files[i]);
            if (b == null) return null;
            Drawable mask = new BitmapDrawable(ctx.getResources(), b);
            int at = HOUR.equals(role) ? face.hour : MINUTE.equals(role) ? face.minute : -1;
            if (at >= 0 && at < slots.length && slots[at] == null) slots[at] = Resolver.scaled(turned(mask, role, k, face), scale);
            else statics.add(mask);
        }
        if (!statics.isEmpty()) {
            Drawable s = Resolver.scaled(statics.size() == 1 ? statics.get(0) : PackLayer.stacked(statics.toArray(new Drawable[0])), scale);
            int free = -1;
            for (int i = 0; i < slots.length && free < 0; i++) {
                if (i != face.hour && i != face.minute && i != face.second && slots[i] == null) free = i;
            }
            if (free >= 0) {
                slots[free] = s;
            } else {
                Drawable[] more = new Drawable[slots.length + 1];
                System.arraycopy(slots, 0, more, 0, slots.length);
                more[slots.length] = s;
                slots = more;
            }
        }
        for (int i = 0; i < slots.length; i++) if (slots[i] == null) slots[i] = new ColorDrawable(0);
        return PackLayer.stacked(slots);
    }

    /**
     * Picture [d] of a hand of [role] drawn at [pic]'s time, turned by the level Launcher3 gives that layer for the
     * time from [face]'s default time (ClockDrawableWrapper: the hour hand's level is hours since that time × 60 + the
     * minute, the minute hand's that × 60 + minutes since it); [d] itself for a layer that doesn't turn.
     */
    private static Drawable turned(Drawable d, String role, Clock pic, Face face) {
        float from;
        float span;
        if (HOUR.equals(role)) {
            from = 30f * (face.defaultHour - pic.hour) - pic.minute / 2f;
            span = 5000f;
        } else if (MINUTE.equals(role)) {
            from = 6f * (face.defaultMinute - pic.minute);
            span = 60000f;
        } else {
            return d;
        }
        RotateDrawable r = new RotateDrawable();
        r.setDrawable(d);
        r.setFromDegrees(from);
        r.setToDegrees(from + span);
        return started(r);
    }

    /** [r] turned as its level 0 says (it takes its angle from a change of level alone: a clock at level 0 showed none). */
    private static Drawable started(RotateDrawable r) {
        r.setLevel(1);
        r.setLevel(0);
        return r;
    }
}
