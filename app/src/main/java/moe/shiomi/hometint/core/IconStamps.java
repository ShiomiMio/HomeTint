// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the config holds for each app's icon, as the state a launcher's icon cache stores with the icon: a global part
 * (HomeTint's build, the stage order, size, generation mode, where Monet icons show) for every app, and for an app that
 * rules, libraries or colour icons name, a hash of those lines. A config change then makes the cache rebuild only the
 * icons whose state changed (the launcher compares the stored state per package), not every icon.
 */
public final class IconStamps {
    /** The part every app's state has. */
    public final String global;
    private final Map<String, String> apps;

    private IconStamps(String global, Map<String, String> apps) {
        this.global = global;
        this.apps = apps;
    }

    public static final IconStamps EMPTY = new IconStamps("", Collections.emptyMap());

    /**
     * From the config as the settings app writes it: [rules], [library] and [colors] are "target=value" lines, a target
     * "package" or "package/activity".
     */
    @NonNull
    public static IconStamps of(int version, @Nullable String rules, @Nullable String library, @Nullable String colors,
                                @Nullable String chain, float scale, @Nullable String genMode, @Nullable String scope,
                                boolean debug) {
        return of(version, rules, library, colors, chain, scale, genMode, scope, debug, 0);
    }

    /** [rebuild]: Keys.REBUILD, raised to draw every icon again. */
    @NonNull
    public static IconStamps of(int version, @Nullable String rules, @Nullable String library, @Nullable String colors,
                                @Nullable String chain, float scale, @Nullable String genMode, @Nullable String scope,
                                boolean debug, long rebuild) {
        String global = "v" + version + "-" + Long.toHexString(hash(
                String.valueOf(chain) + '|' + scale + '|' + genMode + '|' + scope + '|' + debug + '|' + rebuild));
        Map<String, List<String>> lines = new HashMap<>();
        collect(lines, 'r', rules);
        collect(lines, 'l', library);
        collect(lines, 'c', colors);
        Map<String, String> apps = new HashMap<>(lines.size() * 2);
        for (Map.Entry<String, List<String>> e : lines.entrySet()) {
            List<String> l = e.getValue();
            // (Sorted: the order lines are written in doesn't change an icon.)
            Collections.sort(l);
            apps.put(e.getKey(), "-" + Long.toHexString(hash(String.join("\n", l))));
        }
        return new IconStamps(global, apps);
    }

    /** What app [pkg]'s state adds to the global part: empty when the config names it nowhere. */
    @NonNull
    public String appPart(@Nullable String pkg) {
        String s = pkg == null ? null : apps.get(pkg);
        return s != null ? s : "";
    }

    /** App [pkg]'s whole state. */
    @NonNull
    public String forPackage(@Nullable String pkg) {
        return global + appPart(pkg);
    }

    private static void collect(Map<String, List<String>> out, char kind, String text) {
        if (text == null || text.isEmpty()) return;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String target = Rules.normalizeTarget(line.substring(0, eq).trim());
            int slash = target.indexOf('/');
            String pkg = slash < 0 ? target : target.substring(0, slash);
            if (pkg.isEmpty()) continue;
            out.computeIfAbsent(pkg, k -> new ArrayList<>()).add(kind + target + '=' + line.substring(eq + 1).trim());
        }
    }

    /** 64-bit FNV-1a of the UTF-8 bytes (the same in every process, unlike String.hashCode spreads). */
    static long hash(String s) {
        long h = 0xcbf29ce484222325L;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= (b & 0xff);
            h *= 0x100000001b3L;
        }
        return h;
    }
}
