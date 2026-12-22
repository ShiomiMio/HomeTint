// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.core;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * The apps launchers' keywords in an icon pack's map (":BROWSER"…) stand for, as the default handler of each: Nova's
 * list (and the names other icon maps use for the same roles). A keyword's icon goes to that app when the pack has no
 * icon of its own for it.
 */
public final class PackKeywords {
    private PackKeywords() {}

    /** The package handling [keyword] by default, "" when there is none. */
    @NonNull
    public static String defaultApp(@NonNull PackageManager pm, @NonNull String keyword) {
        Intent i = intent(keyword);
        if (i == null) return "";
        try {
            ResolveInfo ri = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            // (No default chosen: the system's chooser answers, which stands for no app.)
            if (ri != null && ri.activityInfo != null && !"android".equals(ri.activityInfo.packageName)) return ri.activityInfo.packageName;
        } catch (RuntimeException ignored) {
            // none
        }
        return "";
    }

    @Nullable
    private static Intent intent(String keyword) {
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
}
