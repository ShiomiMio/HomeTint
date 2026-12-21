// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app;

import android.annotation.SuppressLint;
import androidx.annotation.NonNull;
import java.lang.reflect.Method;

/**
 * Run as root with app_process (app.data.HyperOsIcons), not in the app: after the applied theme's icons changed on
 * HyperOS, what Xiaomi's theme manager does after applying icons (miui framework): the customized icons dropped
 * (IconCustomizer.clearCustomizedIcons), the theme's icons read again (ThemeResourcesSystem.resetIcons) and a theme
 * change for the icons part sent to every app (MiuiConfiguration.sendThemeConfigurationChangeMsg, flag 8). Prints
 * {@link #DONE} when the last of these went through.
 */
public final class ThemeRefresh {
    private ThemeRefresh() {}

    /** The line the script looks for. */
    public static final String DONE = "HOMETINT_THEME_REFRESHED";

    /** ThemeManagerConstants' flag for the icons part of a theme. */
    private static final long ICONS = 0x8L;

    // (Xiaomi's own framework classes, run as root outside any app: what the theme manager itself calls.)
    @SuppressLint("PrivateApi")
    public static void main(@NonNull String[] args) throws Exception {
        Class<?> customizer = Class.forName("miui.content.res.IconCustomizer");
        customizer.getMethod("clearCustomizedIcons", String.class).invoke(null, (Object) null);
        // (The icons read again: ThemeResourcesSystem holds them; older versions answer through ThemeResources.)
        for (String name : new String[]{"miui.content.res.ThemeResourcesSystem", "miui.content.res.ThemeResources"}) {
            try {
                Object system = Class.forName(name).getMethod("getSystem").invoke(null);
                if (system == null) continue;
                Method reset = system.getClass().getMethod("resetIcons");
                reset.invoke(system);
                break;
            } catch (ReflectiveOperationException | LinkageError e) {
                // The next one; the configuration change below still makes apps draw their icons again.
            }
        }
        Class.forName("android.content.res.MiuiConfiguration")
                .getMethod("sendThemeConfigurationChangeMsg", long.class)
                .invoke(null, ICONS);
        System.out.println(DONE);
    }
}
