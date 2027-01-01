// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 汐見未央 (ShiomiMio). HomeTint's icon pack template, under its own licence (see iconpack/LICENSE).
package moe.shiomi.hometint.iconpack;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.text.LineBreakConfig;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.xmlpull.v1.XmlPullParser;

/**
 * What an exported pack knows about itself: the values HomeTint wrote into its resources (by name, since each pack's
 * own resources are added after the template's), its launcher entry, and the way back to HomeTint.
 */
final class Pack {
    private Pack() {}

    /** The HomeTint that made packs older than "hometint_maker" (its LSPosed edition). */
    static final String HOMETINT = "moe.shiomi.hometint";
    /** Opens HomeTint's icon pack page (an extra of HomeTint's settings activity). */
    private static final String EXTRA_OPEN = HOMETINT + ".extra.OPEN";

    /** An app asks for one of the pack's icons: ADW's action, or Nova's picker category (which Lawnchair sends too). */
    static final String ACTION_PICK_ICON = "org.adw.launcher.icons.ACTION_PICK_ICON";
    static final String NOVA_THEME = "com.novalauncher.THEME";
    static final String NOVA_PICKER = "com.novalauncher.category.CUSTOM_ICON_PICKER";

    /**
     * Korean breaks lines between words (at spaces), not inside them: phrase-based line breaking for every text view in
     * [view] (Android 13+; other languages and older versions keep the default).
     */
    static void wordBreaks(View view) {
        if (view == null || Build.VERSION.SDK_INT < 33) return;
        if (!"ko".equals(view.getResources().getConfiguration().getLocales().get(0).getLanguage())) return;
        if (view instanceof TextView) {
            ((TextView) view).setLineBreakWordStyle(LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) wordBreaks(group.getChildAt(i));
        }
    }

    static boolean picking(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        return ACTION_PICK_ICON.equals(action) || (NOVA_THEME.equals(action) && intent.hasCategory(NOVA_PICKER));
    }

    /** One icon of the pack: its drawable, the app (activity) it is for and the name HomeTint wrote with it. */
    static final class Icon {
        final int drawable;
        final ComponentName component;
        final String name;

        Icon(int drawable, ComponentName component, String name) {
            this.drawable = drawable;
            this.component = component;
            this.name = name;
        }
    }

    @SuppressLint("DiscouragedApi")
    static int id(Context ctx, String name, String type) {
        return ctx.getResources().getIdentifier(name, type, ctx.getPackageName());
    }

    static String string(Context ctx, String name) {
        int id = id(ctx, name, "string");
        return id == 0 ? "" : ctx.getString(id);
    }

    static boolean flag(Context ctx, String name, boolean fallback) {
        int id = id(ctx, name, "bool");
        return id == 0 ? fallback : ctx.getResources().getBoolean(id);
    }

    static int integer(Context ctx, String name) {
        int id = id(ctx, name, "integer");
        return id == 0 ? 0 : ctx.getResources().getInteger(id);
    }

    /**
     * The attribute of an icon map's item holding its drawable's resource id (a reference, "@drawable/…"), which HomeTint
     * writes beside the drawable's name: the pack finds its icons by id, without looking each name up. Launchers read the
     * name ("drawable") and leave this one alone.
     */
    static final String DRAWABLE_ID = "ht_drawable";

    /** How the drawables of apps' own icons begin, which HomeTint draws into a pack it installs for apps it has no icon for. */
    private static final String OWN_ICON = "ht_o_";

    /** [icons] as first read (a pack's resources don't change while it runs: an update starts a new process). */
    private static volatile List<Icon> icons;

    /**
     * The pack's icons, one per app (activity), in the order of its icon map (xml/appfilter); read once, then kept. Each
     * drawable by the id written with it ([DRAWABLE_ID]); a pack made before it was written, by name, each name looked up
     * once (Resources.getIdentifier searches the pack's names one by one: a few thousand icons sharing a few thousand
     * drawables would otherwise take seconds).
     */
    static List<Icon> icons(Context ctx) {
        List<Icon> known = icons;
        if (known != null) return known;
        synchronized (Pack.class) {
            if (icons == null) icons = Collections.unmodifiableList(readIcons(ctx.getApplicationContext()));
            return icons;
        }
    }

    private static List<Icon> readIcons(Context ctx) {
        Map<ComponentName, Icon> byApp = new LinkedHashMap<>();
        Map<String, Integer> byName = new HashMap<>();
        int xml = id(ctx, "appfilter", "xml");
        if (xml != 0) {
            Resources res = ctx.getResources();
            try (XmlResourceParser p = res.getXml(xml)) {
                for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                    if (ev != XmlPullParser.START_TAG || !"item".equals(p.getName())) continue;
                    ComponentName c = component(p.getAttributeValue(null, "component"));
                    String drawable = p.getAttributeValue(null, "drawable");
                    // (An app's own icon drawn in the pack's shape is none of the pack's.)
                    if (c == null || drawable == null || drawable.startsWith(OWN_ICON) || byApp.containsKey(c)) continue;
                    // (Only an id of the pack's own: 0x7f… .)
                    int id = p.getAttributeResourceValue(null, DRAWABLE_ID, 0);
                    if ((id >>> 24) != 0x7f) {
                        Integer found = byName.get(drawable);
                        if (found == null) {
                            found = id(ctx, drawable, "drawable");
                            byName.put(drawable, found);
                        }
                        id = found;
                    }
                    String name = p.getAttributeValue(null, "name");
                    if (id != 0) byApp.put(c, new Icon(id, c, name == null ? "" : name));
                }
            } catch (Exception ignored) {
                // a broken map: no preview
            }
        }
        return new ArrayList<>(byApp.values());
    }

    /** "ComponentInfo{package/class}", as icon packs write it; null when it is not one. */
    static ComponentName component(String s) {
        if (s == null || !s.startsWith("ComponentInfo{") || !s.endsWith("}")) return null;
        return ComponentName.unflattenFromString(s.substring("ComponentInfo{".length(), s.length() - 1));
    }

    /** The launcher entry the pack switches itself ("&lt;package&gt;.Launcher"). */
    static ComponentName entry(Context ctx) {
        return new ComponentName(ctx, ctx.getPackageName() + ".Launcher");
    }

    /** Whether the launcher entry is on: as set at run time, else as the manifest declares it. */
    static boolean shown(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        ComponentName c = entry(ctx);
        int s = pm.getComponentEnabledSetting(c);
        if (s != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        try {
            return pm.getActivityInfo(c, PackageManager.MATCH_DISABLED_COMPONENTS).enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static void setHidden(Context ctx, boolean hidden) {
        ctx.getPackageManager().setComponentEnabledSetting(entry(ctx),
                hidden ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED : PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP);
    }

    /**
     * The icon pack page of the HomeTint that made the pack, if it is installed (null otherwise). Also when HomeTint is open already: without
     * CLEAR_TOP and SINGLE_TOP its task would only come to the front, and the extra would not reach it.
     */
    static Intent manage(Context ctx) {
        // (Each edition of HomeTint has its own package; the class names are the same.)
        String maker = string(ctx, "hometint_maker");
        if (maker.isEmpty()) maker = HOMETINT;
        Intent open = new Intent(Intent.ACTION_MAIN).setClassName(maker, HOMETINT + ".app.ui.MainActivity")
                .putExtra(EXTRA_OPEN, "icon_packs")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return ctx.getPackageManager().resolveActivity(open, 0) != null ? open : null;
    }
}
