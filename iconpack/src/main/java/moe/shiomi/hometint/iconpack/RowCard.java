// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 汐見未央 (ShiomiMio). HomeTint's icon pack template, under its own licence (see iconpack/LICENSE).
package moe.shiomi.hometint.iconpack;

import android.content.Context;
import android.util.AttributeSet;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Switch;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import com.google.android.material.listitem.ListItemCardView;

/**
 * The stock list item card, which reads as a switch (with its state) when its row is one: MaterialCardView writes its
 * own class and checked state after any accessibility delegate, so this is said here, after it. Looks the same.
 */
public final class RowCard extends ListItemCardView {
    /** The row's switch, or null when the row is no switch. */
    Boolean switchOn;

    public RowCard(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public RowCard(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(@NonNull AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (switchOn == null) return;
        AccessibilityNodeInfoCompat compat = AccessibilityNodeInfoCompat.wrap(info);
        compat.setClassName(Switch.class.getName());
        compat.setCheckable(true);
        compat.setChecked(switchOn);
    }
}
