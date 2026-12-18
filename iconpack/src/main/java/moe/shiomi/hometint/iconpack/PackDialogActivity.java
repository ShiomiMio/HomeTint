// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 汐見未央 (ShiomiMio). HomeTint's icon pack template, under its own licence (see iconpack/LICENSE).
package moe.shiomi.hometint.iconpack;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import androidx.annotation.Nullable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

/**
 * The pack's screen when it was made without a page: a Material 3 Expressive dialog with its name, how many icons it
 * holds, the switch that hides its launcher entry, and a way back to HomeTint.
 */
public final class PackDialogActivity extends Activity {
    @Override
    protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        // Asked for an icon (the launcher entry opens this screen in a pack without a page): the icons to choose from,
        // which answer the app that asked.
        if (Pack.picking(getIntent())) {
            startActivity(new Intent(getIntent()).setClass(this, PackActivity.class).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT));
            finish();
            return;
        }
        View content = getLayoutInflater().inflate(R.layout.pack_dialog, null);
        MaterialSwitch hide = content.findViewById(R.id.hide);
        hide.setChecked(!Pack.shown(this));
        hide.setOnCheckedChangeListener((v, on) -> Pack.setHidden(this, on));

        int icons = Pack.integer(this, "hometint_icon_count");
        MaterialAlertDialogBuilder d = new MaterialAlertDialogBuilder(this)
                .setTitle(getApplicationInfo().loadLabel(getPackageManager()))
                .setMessage(getResources().getQuantityString(R.plurals.hometint_summary, icons, icons))
                .setView(content)
                .setPositiveButton(android.R.string.ok, null)
                .setOnDismissListener(x -> finish());
        Intent open = Pack.manage(this);
        if (open != null) {
            d.setNeutralButton(R.string.hometint_manage, (x, w) -> {
                try {
                    startActivity(open);
                } catch (RuntimeException ignored) {
                    // HomeTint removed meanwhile
                }
            });
        }
        Pack.wordBreaks(d.show().getWindow().getDecorView());
    }
}
