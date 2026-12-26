// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.content.pm.ProviderInfo;
import androidx.annotation.Nullable;

/**
 * The status bridge's second way into the launcher, where no app may call the provider it answers on
 * ({@link Keys#bridgeAuthority}): Android 16.0's Pixel Launcher and AOSP Launcher3 ask callers of theirs for
 * BIND_WALLPAPER (from 16 QPR2 on they check callers in their own code, which the bridge answers before). There the
 * module listens for an ordered broadcast to the launcher and answers in its result: RESULT_OK with the same fields.
 */
public final class BridgeBroadcast {
    private BridgeBroadcast() {}

    public static final String ACTION = Keys.BRIDGE_PREFIX + "ask";
    /** The method asked for (Keys.BRIDGE_STATUS and the others) and its argument. */
    public static final String METHOD = "method";
    public static final String ARG = "arg";

    /** Whether the bridge's [provider] is closed to apps: the system lets in who may either read or write. */
    public static boolean needed(@Nullable ProviderInfo provider) {
        return provider != null && provider.readPermission != null && provider.writePermission != null;
    }
}
