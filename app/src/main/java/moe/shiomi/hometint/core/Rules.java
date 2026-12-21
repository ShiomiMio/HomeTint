// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parsed, immutable configuration.
 *
 * <p>Rule line: {@code target = source [scale]}
 * <ul>
 *   <li>target: {@code package} or {@code package/Activity} ({@code .Foo} expands to {@code package.Foo})</li>
 *   <li>source: {@code auto} (follow the stage order; useful with a scale), {@code native}, {@code system},
 *       {@code generated[:auto|alpha|luma|luma_inverse]}, {@code none} (keep the ART+ icon),
 *       {@code pkg:<package>[/<Activity>]} (another app's own layer), {@code redraw:<package>}
 *       (another package's system redraw), {@code file:<id>} (an uploaded mask)</li>
 *   <li>scale: optional glyph size factor between {@link Keys#MIN_SCALE} and {@link Keys#MAX_SCALE}</li>
 * </ul>
 * A rule whose source yields nothing falls back to the stage order.
 */
public final class Rules {
    /** (String.split compiles a regular expression on every call; a rule line is parsed per config read.) */
    private static final java.util.regex.Pattern WHITESPACE = java.util.regex.Pattern.compile("\\s+");

    public enum Kind { AUTO, NATIVE, SYSTEM, GENERATED, NONE, PKG, REDRAW, FILE }

    /** Stages of the default order; an app without a rule takes the first stage that yields a glyph. */
    public enum Stage {
        LIBRARY("library"), NATIVE("native"), SYSTEM("system"), GENERATED("generated");

        public final String id;

        Stage(String id) {
            this.id = id;
        }

        @Nullable
        public static Stage of(@Nullable String id) {
            for (Stage s : values()) if (s.id.equals(id)) return s;
            return null;
        }
    }

    public static final class Rule {
        public final Kind kind;
        /** PKG / REDRAW: the source package; PKG may also name an activity. */
        public final String pkg;
        public final String act;
        /** FILE: remote file id. */
        public final String file;
        /** GENERATED: null = the global mode. */
        public final GenMode mode;
        public final float scale;

        public Rule(@NonNull Kind kind, @Nullable String pkg, @Nullable String act, @Nullable String file, @Nullable GenMode mode,
                    float scale) {
            this.kind = kind;
            this.pkg = pkg;
            this.act = act;
            this.file = file;
            this.mode = mode;
            this.scale = scale;
        }

        /** Cache key of the glyph this rule produces (independent of the target). */
        @NonNull
        public String sourceKey() {
            switch (kind) {
                case PKG: return "pkg:" + pkg + "/" + act;
                case REDRAW: return "redraw:" + pkg;
                case FILE: return "file:" + file;
                default: return kind.name();
            }
        }

        /** The source part of a rule line, without scale. */
        @NonNull
        public String format() {
            switch (kind) {
                case PKG: return "pkg:" + pkg + (act != null ? "/" + act : "");
                case REDRAW: return "redraw:" + pkg;
                case FILE: return "file:" + file;
                case GENERATED: return mode == null ? "generated" : "generated:" + mode.id;
                default: return kind.name().toLowerCase(Locale.ROOT);
            }
        }

        @NonNull
        public String formatWithScale() {
            return scale == 1f ? format() : format() + " " + formatScale(scale);
        }
    }

    public final Map<String, Rule> rules;
    public final Map<String, String> library;
    public final List<Stage> chain;
    public final float scale;
    public final GenMode genMode;
    public final boolean debug;
    public final long stamp;

    private Rules(Map<String, Rule> rules, Map<String, String> library, List<Stage> chain, float scale,
                  GenMode genMode, boolean debug, long stamp) {
        this.rules = rules;
        this.library = library;
        this.chain = chain;
        this.scale = scale;
        this.genMode = genMode;
        this.debug = debug;
        this.stamp = stamp;
    }

    public static final Rules DEFAULT = parse("", "", Keys.DEFAULT_CHAIN, 1f, GenMode.AUTO.id, false, 0);

    @NonNull
    public static Rules from(@Nullable SharedPreferences p) {
        if (p == null) return DEFAULT;
        return parse(p.getString(Keys.RULES, ""), p.getString(Keys.LIBRARY, ""),
                p.getString(Keys.CHAIN, Keys.DEFAULT_CHAIN), p.getFloat(Keys.SCALE, 1f),
                p.getString(Keys.GEN_MODE, GenMode.AUTO.id), p.getBoolean(Keys.DEBUG, false), p.getLong(Keys.STAMP, 0));
    }

    @NonNull
    public static Rules parse(@Nullable String rulesText, @Nullable String libraryText, @Nullable String chain, float scale,
                              @Nullable String genMode, boolean debug, long stamp) {
        Map<String, Rule> rules = new HashMap<>();
        for (String line : lines(rulesText)) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String target = normalizeTarget(line.substring(0, eq).trim());
            Rule r = parseRule(line.substring(eq + 1));
            if (r != null && !target.isEmpty()) rules.put(target, r);
        }
        Map<String, String> library = new HashMap<>();
        for (String line : lines(libraryText)) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String id = line.substring(eq + 1).trim();
            if (Keys.isFileId(id)) library.put(normalizeTarget(line.substring(0, eq).trim()), id);
        }
        List<Stage> stages = new ArrayList<>();
        if (chain != null) {
            for (String s : chain.split(",")) {
                Stage st = Stage.of(s.trim());
                if (st != null && !stages.contains(st)) stages.add(st);
            }
        }
        return new Rules(rules, library, Collections.unmodifiableList(stages), clampScale(scale), GenMode.of(genMode),
                debug, stamp);
    }

    @Nullable
    public Rule find(@Nullable String pkg, @Nullable String act) {
        if (pkg == null) return null;
        if (act != null) {
            Rule r = rules.get(pkg + "/" + act);
            if (r != null) return r;
        }
        return rules.get(pkg);
    }

    /**
     * The same with the glyph file of each target of [files] (target -> file id) put in: its library match, and its
     * own file rule's file (a library calendar's picture for today); itself when [files] is empty.
     */
    @NonNull
    public Rules withFiles(@NonNull Map<String, String> files) {
        if (files.isEmpty()) return this;
        Map<String, String> lib = new HashMap<>(library);
        Map<String, Rule> rs = new HashMap<>(rules);
        for (Map.Entry<String, String> e : files.entrySet()) {
            String t = normalizeTarget(e.getKey());
            Rule r = rs.get(t);
            if (r != null && r.kind == Kind.FILE) rs.put(t, new Rule(Kind.FILE, null, null, e.getValue(), null, r.scale));
            else lib.put(t, e.getValue());
        }
        return new Rules(rs, lib, chain, scale, genMode, debug, stamp);
    }

    @Nullable
    public String libraryFile(@Nullable String pkg, @Nullable String act) {
        if (pkg == null || library.isEmpty()) return null;
        if (act != null) {
            String id = library.get(pkg + "/" + act);
            if (id != null) return id;
        }
        return library.get(pkg);
    }

    @NonNull
    public static String normalizeTarget(@NonNull String t) {
        int slash = t.indexOf('/');
        if (slash < 0) return t;
        String pkg = t.substring(0, slash).trim();
        String act = t.substring(slash + 1).trim();
        if (act.startsWith(".")) act = pkg + act;
        return pkg + "/" + act;
    }

    /** "source [scale]", e.g. "native 0.85" or "redraw:com.foo 1.1"; null when malformed. */
    @Nullable
    public static Rule parseRule(@NonNull String value) {
        String[] parts = WHITESPACE.split(value.trim());
        if (parts.length == 0 || parts[0].isEmpty()) return null;
        float scale = 1f;
        if (parts.length > 1) {
            try {
                scale = clampScale(Float.parseFloat(parts[1]));
            } catch (NumberFormatException ignored) {
            }
        }
        String v = parts[0];
        String low = v.toLowerCase(Locale.ROOT);
        switch (low) {
            case "auto": return new Rule(Kind.AUTO, null, null, null, null, scale);
            case "native": return new Rule(Kind.NATIVE, null, null, null, null, scale);
            case "system": return new Rule(Kind.SYSTEM, null, null, null, null, scale);
            case "none": return new Rule(Kind.NONE, null, null, null, null, scale);
            case "generated": return new Rule(Kind.GENERATED, null, null, null, null, scale);
            default: break;
        }
        if (low.startsWith("generated:")) {
            return new Rule(Kind.GENERATED, null, null, null, GenMode.of(low.substring(10)), scale);
        }
        if (low.startsWith("pkg:")) {
            String t = normalizeTarget(v.substring(4));
            int slash = t.indexOf('/');
            String pkg = slash < 0 ? t : t.substring(0, slash);
            String act = slash < 0 ? null : t.substring(slash + 1);
            return pkg.isEmpty() ? null : new Rule(Kind.PKG, pkg, act, null, null, scale);
        }
        if (low.startsWith("redraw:")) {
            String pkg = v.substring(7);
            return pkg.isEmpty() || pkg.contains("/") ? null : new Rule(Kind.REDRAW, pkg, null, null, null, scale);
        }
        if (low.startsWith("file:")) {
            String id = v.substring(5);
            return Keys.isFileId(id) ? new Rule(Kind.FILE, null, null, id, null, scale) : null;
        }
        return null;
    }

    public static float clampScale(float s) {
        if (Float.isNaN(s)) return 1f;
        return Math.max(Keys.MIN_SCALE, Math.min(Keys.MAX_SCALE, s));
    }

    @NonNull
    public static String formatScale(float s) {
        String t = String.format(Locale.ROOT, "%.3f", s);
        while (t.endsWith("0")) t = t.substring(0, t.length() - 1);
        return t.endsWith(".") ? t.substring(0, t.length() - 1) : t;
    }

    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        for (String raw : text.split("\n")) {
            int hash = raw.indexOf('#');
            String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
            if (!line.isEmpty()) out.add(line);
        }
        return out;
    }
}
