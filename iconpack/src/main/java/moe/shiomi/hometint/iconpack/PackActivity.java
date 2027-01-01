// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 汐見未央 (ShiomiMio). HomeTint's icon pack template, under its own licence (see iconpack/LICENSE).
package moe.shiomi.hometint.iconpack;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.Layout;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import android.annotation.SuppressLint;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.listitem.ListItemLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.search.SearchBar;
import com.google.android.material.search.SearchView;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An exported icon pack's page (Material 3 Expressive, MDC components): the pack and what it holds; the launchers on
 * this phone it can be chosen in (each opens the launcher's settings); its settings (the switch that hides its launcher
 * entry, which the pack does itself, and a way back to HomeTint); and, as chosen when it was made, who made it, how to
 * use it, and every icon in it (by day or at night, under each app's name in the phone's language; on wide windows in
 * a pane of their own), with the apps it has no icon for, and a search of them from the app bar. Launchers find the
 * pack through this activity's icon-pack intent filters.
 */
public final class PackActivity extends AppCompatActivity {
    private static final int SECTION = 0;
    private static final int ROW = 1;
    private static final int ICON = 2;
    private static final int CHOICE = 3;
    private static final int GAP = 4;

    /**
     * Launchers that read no icon packs, not offered (as HomeTint's Launchers.packScreen): Pixel's and AOSP's
     * (core/Keys.NO_ICON_PACKS), Huawei's and Honor's (they take themes: format/HwtTheme.LAUNCHERS), Xiaomi's (it reads
     * Xiaomi themes only), Fossify's.
     */
    private static final List<String> NO_ICON_PACKS = List.of("com.google.android.apps.nexuslauncher", "com.android.launcher3",
            "com.huawei.android.launcher", "com.hihonor.android.launcher", "com.miui.home", "org.fossify.home");
    /** vivo's launcher: it lists icon packs since its December 2026 update (version code), in Icon style (an action). */
    private static final String VIVO_LAUNCHER = "com.bbk.launcher2";
    private static final long VIVO_LISTS_PACKS = 170000454L;
    private static final String VIVO_ICON_SETTINGS = "com.bbk.launcher2.action.ICON_SETTINGS_ACTIVITY";
    /** One UI Home reads no icon packs: Good Lock's Theme Park makes a theme of one (opened through Good Lock without an entry of its own). */
    private static final String SAMSUNG_LAUNCHER = "com.sec.android.app.launcher";
    private static final String THEME_PARK = "com.samsung.android.themedesigner";
    private static final String GOOD_LOCK = "com.samsung.android.goodlock";
    /** ColorOS' launcher, whose icon packs are applied in the theme editor (Home screen › Icons) rather than its settings. */
    private static final String COLOROS_LAUNCHER = "com.android.launcher";
    private static final String COLOROS_THEME_EDIT = "com.oplus.wallpapers.action.THEME_EDIT";

    /** One line of the page: a group's header, a list item (with its place in its group), a choice, an icon. */
    private static final class Item {
        final int type;
        CharSequence label;
        CharSequence supporting;
        Drawable image;
        /** The image is an app's icon (40 dp, as a list item's avatar) rather than the pack's (56 dp). */
        boolean appImage;
        Boolean toggle;
        /** An item that opens more lines under it: whether it has. */
        Boolean expanded;
        View.OnClickListener click;
        int position;
        int count;
        /** ICON: a drawable of the pack, or 0 for the app's own icon (an app the pack has none for). */
        int drawable;
        ComponentName component;
        /** ICON: the name HomeTint wrote, for an app that is not on this phone. */
        String name;
        /** A search result: the icon cell it shows (its image, the app's name and package). */
        Item source;
        /** ROW: the title of the dialog that shows the whole supporting text when it is cut (else the label). */
        CharSequence title;

        Item(int type) {
            this.type = type;
        }
    }

    /** The pack, the launchers, its settings, about and guide; and its icons (with their header and the rest). */
    private final List<Item> info = new ArrayList<>();
    private final List<Item> icons = new ArrayList<>();
    /** The pack's icon cells, and those of the apps it has none for (once found). */
    private final List<Item> packCells = new ArrayList<>();
    private List<Item> missingCells = List.of();
    /** The search's results (headers and rows). */
    final List<Item> results = new ArrayList<>();
    private final List<Adapter> adapters = new ArrayList<>();
    /** Apps' names in the phone's language, read once. */
    private final Map<ComponentName, CharSequence> labels = new ConcurrentHashMap<>();
    /** Work that reads other apps (names, the apps the pack has no icon for), off the main thread. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean monet;
    /**
     * The shape vivo gives this pack's icons (HomeTint's "hometint_vivo_shape": a path on a 100 × 100 canvas), on a
     * phone that draws icon packs as vivo's OriginOS 7 does; else null. Read once (vivoShape()).
     */
    private android.graphics.Path vivoShape;
    private boolean vivoShapeRead;
    /** Lawnchair is installed (launchers() notes it). */
    private boolean lawnchair;
    /** Another app asked for one of the icons (Pack.picking): only the icons, and a tap answers it. */
    private boolean picking;
    /** The preview shows the icons as at night. */
    boolean night;
    private Context dayContext;
    private Context nightContext;

    @Override
    protected void onCreate(@Nullable Bundle state) {
        // Edge to edge, with status and navigation bar icons that suit the light or dark page.
        EdgeToEdge.enable(this);
        super.onCreate(state);
        setContentView(R.layout.pack_page);
        Pack.wordBreaks(findViewById(android.R.id.content));
        CharSequence name = getApplicationInfo().loadLabel(getPackageManager());
        CollapsingToolbarLayout collapsing = findViewById(R.id.collapsing);
        collapsing.setTitle(name);
        // m3: 12 dp below the expanded title's text; MDC measures a lone title's bottom margin to its baseline, so the
        // descent of the title's type (display small, at the phone's font size) is added (see layout/pack_page.xml).
        TypedValue appearance = new TypedValue();
        getTheme().resolveAttribute(com.google.android.material.R.attr.textAppearanceDisplaySmall, appearance, true);
        TextView probe = new TextView(this);
        probe.setTextAppearance(appearance.resourceId);
        collapsing.setExpandedTitleMarginBottom(Math.round(12 * getResources().getDisplayMetrics().density + probe.getPaint().descent()));
        picking = Pack.picking(getIntent());
        setUpBack();

        // The icons by day and at night, whatever the phone shows now (Monet icons take the theme's colours).
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        night = state != null ? state.getBoolean("night", mode == Configuration.UI_MODE_NIGHT_YES) : mode == Configuration.UI_MODE_NIGHT_YES;
        dayContext = themed(Configuration.UI_MODE_NIGHT_NO);
        nightContext = themed(Configuration.UI_MODE_NIGHT_YES);

        build();
        RecyclerView list = findViewById(R.id.list);
        // On wide windows (layout-w840dp) the icons have a pane of their own beside the pack's.
        RecyclerView side = findViewById(R.id.icons);
        View sidePane = findViewById(R.id.icons_pane);
        if (side != null && picking) {
            // Only the icons: their pane (with its search bar) takes the width.
            list.setVisibility(View.GONE);
            int margin = getResources().getDimensionPixelSize(R.dimen.pack_margin);
            side.setPaddingRelative(margin, side.getPaddingTop(), side.getPaddingEnd(), side.getPaddingBottom());
            ViewGroup.MarginLayoutParams bar = (ViewGroup.MarginLayoutParams) findViewById(R.id.search_bar).getLayoutParams();
            bar.setMarginStart(margin);
            show(side, icons);
        } else if (side != null && !icons.isEmpty()) {
            show(list, info);
            show(side, icons);
        } else {
            if (side != null) {
                // Nothing to show beside it: the pack's pane takes the width.
                sidePane.setVisibility(View.GONE);
                LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) list.getLayoutParams();
                p.width = 0;
                p.weight = 1;
                list.setLayoutParams(p);
                list.setPaddingRelative(list.getPaddingStart(), list.getPaddingTop(),
                        getResources().getDimensionPixelSize(R.dimen.pack_margin), list.getPaddingBottom());
            }
            List<Item> all = new ArrayList<>(info);
            all.addAll(icons);
            show(list, all);
        }
        if (!packCells.isEmpty()) setUpSearch();

        // On its side, the camera or the navigation buttons are beside the page: the app bar and what is below it (both
        // panes) keep clear of them. (The search bar's own page does by itself, its results: see setUpSearch.)
        View bar = findViewById(R.id.app_bar);
        View content = side == null ? list : (View) list.getParent();
        int left = content.getPaddingLeft();
        int right = content.getPaddingRight();
        ViewCompat.setOnApplyWindowInsetsListener((View) bar.getParent(), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            bar.setPadding(bars.left, bar.getPaddingTop(), bars.right, bar.getPaddingBottom());
            content.setPadding(left + bars.left, content.getPaddingTop(), right + bars.right, content.getPaddingBottom());
            return insets;
        });
    }

    SearchView search;
    private OnBackPressedCallback closeSearch;
    private Adapter resultsAdapter;
    private TextView noResults;

    /**
     * HomeTint's back button (a round filled icon button in neutral colours, its 40 dp container from the content edge,
     * the collapsed title 8 dp after it) when another app opened the page; none when it was opened from its launcher
     * entry.
     */
    private void setUpBack() {
        if (getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) return;
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        View back = findViewById(R.id.back);
        back.setVisibility(View.VISIBLE);
        back.setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        // (The small icon button is 48 dp with its 40 dp container inset 4 dp all round.)
        int inset = Math.round(4 * getResources().getDisplayMetrics().density);
        toolbar.setContentInsetsRelative(getResources().getDimensionPixelSize(R.dimen.pack_margin) - inset,
                toolbar.getContentInsetEnd());
        toolbar.setTitleMarginStart(inset);
    }

    /** The search bar and the search it opens (the icons by app name or package). */
    private void setUpSearch() {
        SearchBar bar = findViewById(R.id.search_bar);
        search = findViewById(R.id.search);
        bar.setVisibility(View.VISIBLE);
        search.setupWithSearchBar(bar);
        RecyclerView list = findViewById(R.id.results);
        noResults = findViewById(R.id.no_results);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.addItemDecoration(new SegmentedGap());
        // (Results change with each letter typed: no item animations.)
        list.setItemAnimator(null);
        int bottom = list.getPaddingBottom();
        // (The same on both sides.)
        int side = list.getPaddingLeft();
        int text = noResults.getPaddingLeft();
        ViewCompat.setOnApplyWindowInsetsListener(list, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            v.setPadding(side + bars.left, v.getPaddingTop(), side + bars.right, bottom + bars.bottom);
            noResults.setPadding(text + bars.left, noResults.getPaddingTop(), text + bars.right, noResults.getPaddingBottom());
            return insets;
        });
        resultsAdapter = new Adapter(results);
        adapters.add(resultsAdapter);
        list.setAdapter(resultsAdapter);
        search.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                filter(s.toString());
            }
        });
        // Back closes the search (MDC's SearchView handles back itself only with the platform's back callbacks).
        closeSearch = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                search.hide();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, closeSearch);
        search.addTransitionListener((v, before, now) -> closeSearch.setEnabled(
                now == SearchView.TransitionState.SHOWING || now == SearchView.TransitionState.SHOWN));
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle state) {
        super.onRestoreInstanceState(state);
        // (The search comes back open after a configuration change, without a transition.)
        if (search != null) closeSearch.setEnabled(search.isShowing());
    }

    /**
     * The apps whose name (the phone's, or HomeTint's) holds [query], or whose package does when it is one (with a dot:
     * otherwise "go" would find every com.google app): the pack's, then the others.
     */
    void filter(String query) {
        String q = query.trim();
        int before = results.size();
        results.clear();
        resultsAdapter.notifyItemRangeRemoved(0, before);
        if (!q.isEmpty()) {
            List<Item> in = new ArrayList<>();
            for (Item cell : packCells) if (matches(cell, q)) in.add(result(cell));
            List<Item> out = new ArrayList<>();
            for (Item cell : missingCells) if (matches(cell, q)) out.add(result(cell));
            group(results, getString(R.string.hometint_icons), in);
            group(results, getString(R.string.hometint_not_in_pack), out);
        }
        resultsAdapter.notifyItemRangeInserted(0, results.size());
        noResults.setVisibility(!q.isEmpty() && results.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /**
     * Whether [text] holds [q] in either case, letter by letter: in lower case by the phone's language, "Instagram" is
     * "ınstagram" in Turkish, which "instagram" doesn't find.
     */
    static boolean holds(String text, String q) {
        for (int i = 0; i + q.length() <= text.length(); i++) if (text.regionMatches(true, i, q, 0, q.length())) return true;
        return false;
    }

    private boolean matches(Item cell, String q) {
        return holds(label(cell).toString(), q) || (cell.name != null && holds(cell.name, q))
                || (q.indexOf('.') >= 0 && holds(cell.component.getPackageName(), q));
    }

    private Item result(Item cell) {
        Item r = row(label(cell), cell.component.getPackageName());
        r.source = cell;
        r.click = cell.click;
        return r;
    }

    /**
     * The icon [cell] chosen: answered as a resource of the pack (Intent.EXTRA_SHORTCUT_ICON_RESOURCE, what Nova and
     * Lawnchair read: Monet icons keep following the wallpaper) and as a picture ("icon", what ADW-style apps read).
     */
    private void pick(Item cell) {
        Intent result = new Intent();
        // (The extra's name, Intent.EXTRA_SHORTCUT_ICON_RESOURCE: deprecated with launcher shortcuts, still what pickers answer with.)
        result.putExtra("android.intent.extra.shortcut.ICON_RESOURCE", Intent.ShortcutIconResource.fromContext(this, cell.drawable));
        Drawable d = image(cell);
        if (d != null) {
            int size = Math.round(PICKED_DP * getResources().getDisplayMetrics().density);
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(b));
            result.putExtra("icon", b);
        }
        setResult(RESULT_OK, result);
        finish();
    }

    /** The picture answered with: a launcher icon's size (48 dp) at the phone's density, small enough to pass back. */
    private static final int PICKED_DP = 48;

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("night", night);
    }

    private Context themed(int nightMode) {
        Configuration c = new Configuration(getResources().getConfiguration());
        c.uiMode = (c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | nightMode;
        return createConfigurationContext(c);
    }

    /** One pane's list: its lines, icons as a grid, the navigation bar's inset under the last line (edge to edge). */
    private void show(RecyclerView list, List<Item> lines) {
        int bottom = list.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(list, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom + bars.bottom);
            return insets;
        });
        GridLayoutManager grid = new GridLayoutManager(this, 4);
        grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return lines.get(position).type == ICON ? 1 : grid.getSpanCount();
            }
        });
        // As many icon cells as the pane's width holds (88 dp each at least: a 56 dp icon and its label).
        float cell = 88 * getResources().getDisplayMetrics().density;
        list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int columns = Math.max(4, (int) ((v.getWidth() - v.getPaddingLeft() - v.getPaddingRight()) / cell));
            if (columns != grid.getSpanCount()) v.post(() -> grid.setSpanCount(columns));
        });
        list.setLayoutManager(grid);
        list.addItemDecoration(new SegmentedGap());
        Adapter adapter = new Adapter(lines);
        adapters.add(adapter);
        list.setAdapter(adapter);
    }

    /** The page's lines, as chosen when the pack was made. */
    private void build() {
        if (picking) {
            buildPicker();
            return;
        }
        String author = Pack.string(this, "hometint_author");
        String description = Pack.string(this, "hometint_description");
        String homepage = Pack.string(this, "hometint_homepage");
        boolean about = Pack.flag(this, "hometint_show_about", true);
        boolean guide = Pack.flag(this, "hometint_show_guide", true);
        boolean preview = Pack.flag(this, "hometint_show_preview", true);
        monet = Pack.flag(this, "hometint_monet", false);

        // The pack (its name is the page's title): its icon, how many apps it has icons for, and what it is, when shown;
        // then how it covers the apps on this phone (their launcher entries, as icon maps name them).
        List<Pack.Icon> all = Pack.icons(this);
        Set<ComponentName> covered = new HashSet<>();
        for (Pack.Icon i : all) covered.add(i.component);
        int count = all.isEmpty() ? Pack.integer(this, "hometint_icon_count") : covered.size();
        List<Item> head = new ArrayList<>();
        Item card = row(getResources().getQuantityString(R.plurals.hometint_apps, count, count),
                about && !description.isEmpty() ? description : null);
        card.image = getApplicationInfo().loadIcon(getPackageManager());
        card.title = getApplicationInfo().loadLabel(getPackageManager());
        head.add(card);
        List<Item> devices = new ArrayList<>();
        int here = 0;
        int without = 0;
        String own = getPackageName();
        Set<ComponentName> onDevice = new HashSet<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : getPackageManager().queryIntentActivities(launcher, 0)) {
            ComponentName c = new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
            if (c.getPackageName().equals(own)) continue;
            onDevice.add(c);
            if (covered.contains(c)) here++;
            else without++;
        }
        if (here + without > 0) {
            String detail = without == 0
                    ? getResources().getQuantityString(R.plurals.hometint_device_all, here, here)
                    : getString(R.string.hometint_value_detail,
                            getResources().getQuantityString(R.plurals.hometint_device_covered, here, here),
                            getResources().getQuantityString(R.plurals.hometint_device_missing, without, without));
            Item device = row(getString(R.string.hometint_on_device), detail);
            // (The apps without an icon are listed after the icons: a tap opens that list and goes to it.)
            if (preview && without > 0 && !all.isEmpty()) device.click = v -> openMissing();
            devices.add(device);
        }
        group(info, null, head);
        // (Without a picture, so in a group of its own: the texts of a group line up.)
        group(info, null, devices);

        List<Item> launchers = launchers();
        group(info, getString(R.string.hometint_use_in), launchers);

        List<Item> settings = new ArrayList<>();
        // (Lawnchair opens a pack to pick an icon through its launcher entry: hidden, it can't.)
        Item hide = row(getString(R.string.hometint_hide_icon), lawnchair ? getString(R.string.hometint_hide_icon_lawnchair) : null);
        hide.toggle = !Pack.shown(this);
        hide.click = v -> {
            hide.toggle = !hide.toggle;
            Pack.setHidden(this, hide.toggle);
            notifyItem(hide);
        };
        settings.add(hide);
        Intent manage = Pack.manage(this);
        if (manage != null) {
            Item open = row(getString(R.string.hometint_manage), null);
            open.click = v -> start(manage);
            settings.add(open);
        }
        // Icons asked of the author (when they take requests): the apps here the pack has none for, picked and e-mailed.
        String requestTo = Pack.string(this, "hometint_request_email");
        if (requestTo.contains("@")) {
            Item request = row(getString(R.string.hometint_request), getString(R.string.hometint_request_summary));
            request.click = v -> request(requestTo);
            settings.add(request);
        }
        group(info, getString(R.string.hometint_settings), settings);

        // About: who made it and with what (when shown), and always the template's notice and licence, which travel
        // with every pack (Apache License 2.0).
        List<Item> rows = new ArrayList<>();
        if (about) {
            if (!author.isEmpty()) rows.add(row(getString(R.string.hometint_label_author), author));
            if (homepage.startsWith("https://")) {
                Item site = row(getString(R.string.hometint_label_homepage), homepage);
                site.click = v -> start(new Intent(Intent.ACTION_VIEW, Uri.parse(homepage)));
                rows.add(site);
            }
            String madeWith = Pack.string(this, "hometint_made_with");
            if (!madeWith.isEmpty()) rows.add(row(getString(R.string.hometint_label_made_with), madeWith));
            String madeAt = Pack.string(this, "hometint_made_at");
            if (!madeAt.isEmpty()) rows.add(row(getString(R.string.hometint_label_made_at), madeAt));
        }
        Item licences = row(getString(R.string.hometint_licenses), "Apache License 2.0");
        licences.click = v -> showNotice();
        rows.add(licences);
        group(info, getString(R.string.hometint_about), rows);

        // Where its icons come from: each icon library, its author and licence, its page (https only, opened on a tap).
        List<Item> sources = new ArrayList<>();
        int sourceCount = Math.min(Pack.integer(this, "hometint_source_count"), 64);
        for (int i = 0; i < sourceCount; i++) {
            String name = Pack.string(this, "hometint_source_" + i + "_name");
            if (name.isEmpty()) continue;
            String by = Pack.string(this, "hometint_source_" + i + "_author");
            String license = Pack.string(this, "hometint_source_" + i + "_license");
            String home = Pack.string(this, "hometint_source_" + i + "_home");
            String detail = by.isEmpty() ? license : license.isEmpty() ? by : getString(R.string.hometint_value_detail, by, license);
            Item r = row(name, detail.isEmpty() ? null : detail);
            if (home.startsWith("https://")) r.click = v -> start(new Intent(Intent.ACTION_VIEW, Uri.parse(home)));
            sources.add(r);
        }
        group(info, getString(R.string.hometint_sources), sources);

        // How to reach the author: a user name opens its page, an address the mail app; an ID or a line of text is copied.
        group(info, getString(R.string.hometint_contacts), contacts());

        // Ways to support the author, as they gave them: a payment code (shown large, to scan or save), an address on a
        // chain (copied), a page (opened in the browser). Nothing is done without a tap, and all of it is shown first.
        // (Those with a picture first, those without in a group of their own: the texts of a group line up.)
        List<Item> codes = new ArrayList<>();
        List<Item> addresses = new ArrayList<>();
        for (Item i : support()) (i.image != null ? codes : addresses).add(i);
        group(info, getString(R.string.hometint_support), codes);
        group(info, codes.isEmpty() ? getString(R.string.hometint_support) : null, addresses);

        if (guide) {
            // How to use it, and what the pack is (written by the template, in each language HomeTint has): one list
            // item each, with no more than m3's three lines of supporting text.
            List<Item> g = new ArrayList<>();
            // (One UI Home shows a pack through Theme Park, which makes pictures of its icons once.)
            boolean park = SAMSUNG_LAUNCHER.equals(currentLauncher(getPackageManager()));
            g.add(row(getString(R.string.hometint_guide_apply_title), getString(park ? R.string.hometint_guide_apply_samsung : R.string.hometint_guide_apply)));
            // (Colours of its own don't change: HomeTint's PackColors.)
            if (monet && Pack.string(this, "hometint_colors").isEmpty()) g.add(row(getString(R.string.hometint_guide_monet_title), getString(park ? R.string.hometint_guide_monet_samsung : R.string.hometint_guide_monet)));
            g.add(row(getString(R.string.hometint_guide_made_title), park ? getString(R.string.hometint_guide_made) + "\n" + getString(R.string.hometint_guide_made_samsung)
                    : getString(R.string.hometint_guide_made)));
            group(info, getString(R.string.hometint_guide_header), g);
        }

        if (preview) {
            if (!all.isEmpty()) {
                Item header = new Item(SECTION);
                header.label = getString(R.string.hometint_icons);
                icons.add(header);
                if (monet) {
                    // (HomeTint's choice row: the title, the choices under it as a connected button group.)
                    Item choice = new Item(CHOICE);
                    choice.label = getString(R.string.hometint_preview);
                    choice.count = 1;
                    icons.add(choice);
                }
                // The icons of the apps on this phone first, then (under their own header, when there are both) those of apps
                // it doesn't have: a pack someone shared shows one's own apps at once. Each part keeps the pack's order.
                List<Pack.Icon> mine = new ArrayList<>();
                List<Pack.Icon> others = new ArrayList<>();
                for (Pack.Icon i : all) (onDevice.contains(i.component) ? mine : others).add(i);
                for (List<Pack.Icon> part : List.of(mine, others)) {
                    if (part == others && !mine.isEmpty() && !others.isEmpty()) {
                        Item h = new Item(SECTION);
                        h.label = getString(R.string.hometint_not_on_device);
                        icons.add(h);
                    }
                    for (Pack.Icon i : part) {
                        Item cell = new Item(ICON);
                        cell.drawable = i.drawable;
                        cell.component = i.component;
                        cell.name = i.name;
                        icons.add(cell);
                        packCells.add(cell);
                    }
                }
                missing(covered);
            }
        }
    }

    /** The page when another app asked for an icon: each of the pack's icons once, by the app it was made for. */
    private void buildPicker() {
        monet = Pack.flag(this, "hometint_monet", false);
        Item header = new Item(SECTION);
        header.label = getString(R.string.hometint_pick_icon);
        icons.add(header);
        Set<Integer> seen = new HashSet<>();
        for (Pack.Icon i : Pack.icons(this)) {
            if (!seen.add(i.drawable)) continue;
            Item cell = new Item(ICON);
            cell.drawable = i.drawable;
            cell.component = i.component;
            cell.name = i.name;
            cell.click = v -> pick(cell);
            icons.add(cell);
            packCells.add(cell);
        }
        // (The apps' names, read off the main thread before the grid needs them.)
        List<Item> cells = new ArrayList<>(packCells);
        worker.execute(() -> {
            for (Item cell : cells) label(cell);
        });
    }

    /**
     * The launchers on this phone the pack can be chosen in: those with a settings screen (where icon packs are
     * chosen), and ColorOS' through its theme editor, except the ones without icon pack support; the default one first.
     */
    private List<Item> launchers() {
        PackageManager pm = getPackageManager();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        String currentPackage = currentLauncher(pm);
        List<Item> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(home, 0)) {
            String p = r.activityInfo.packageName;
            // (Settings' FallbackHome answers HOME as well.)
            if (!seen.add(p) || NO_ICON_PACKS.contains(p) || p.equals(getPackageName()) || p.equals("com.android.settings")) continue;
            if (p.startsWith("app.lawnchair")) lawnchair = true;
            Intent open;
            // (The app the pack is chosen in, when not the launcher: One UI's Theme Park.)
            android.content.pm.ApplicationInfo chooser = r.activityInfo.applicationInfo;
            if (p.equals(COLOROS_LAUNCHER)) {
                ResolveInfo edit = pm.resolveActivity(new Intent(COLOROS_THEME_EDIT), 0);
                if (edit == null) continue;
                open = new Intent(COLOROS_THEME_EDIT).setClassName(edit.activityInfo.packageName, edit.activityInfo.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } else if (p.equals(VIVO_LAUNCHER)) {
                if (!vivoListsPacks(pm)) continue;
                ResolveInfo s = pm.resolveActivity(new Intent(VIVO_ICON_SETTINGS).setPackage(p), 0);
                if (s == null) continue;
                open = new Intent(VIVO_ICON_SETTINGS).setClassName(p, s.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } else if (p.equals(SAMSUNG_LAUNCHER)) {
                try {
                    chooser = pm.getApplicationInfo(THEME_PARK, 0);
                } catch (PackageManager.NameNotFoundException e) {
                    continue;
                }
                Intent park = pm.getLaunchIntentForPackage(THEME_PARK);
                if (park == null) park = pm.getLaunchIntentForPackage(GOOD_LOCK);
                if (park == null) continue;
                open = park.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            } else {
                // (Asked for all of them: with several, as Microsoft Launcher has, "the" one is the system's own chooser.)
                List<ResolveInfo> screens = pm.queryIntentActivities(new Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(p), 0);
                if (screens.isEmpty()) continue;
                ResolveInfo s = screens.get(0);
                for (ResolveInfo i : screens) if (i.activityInfo.exported) { s = i; break; }
                Intent apply = applying(p);
                ResolveInfo a = apply == null ? null : pm.resolveActivity(apply, 0);
                // (Screens only the launcher itself may open are found all the same: Niagara's and Action Launcher's
                // settings. Then the launcher, whose menu has them.)
                if (a != null && a.activityInfo.exported) open = apply.setClassName(p, a.activityInfo.name);
                else if (s.activityInfo.exported) open = new Intent(Intent.ACTION_APPLICATION_PREFERENCES).setClassName(p, s.activityInfo.name);
                else open = pm.getLaunchIntentForPackage(p);
                if (open == null) continue;
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            Item item = row(chooser == r.activityInfo.applicationInfo ? r.loadLabel(pm) : chooser.loadLabel(pm),
                    // (Another app's name above: whose home screen it is for.)
                    chooser != r.activityInfo.applicationInfo ? r.loadLabel(pm).toString()
                            : p.equals(currentPackage) ? getString(R.string.hometint_current_launcher) : null);
            item.image = chooser.loadIcon(pm);
            item.appImage = true;
            Intent there = open;
            item.click = v -> start(there);
            if (p.equals(currentPackage)) out.add(0, item);
            else out.add(item);
        }
        return out;
    }

    /** The home app's package; null when the system asks which one. */
    @Nullable
    private static String currentLauncher(PackageManager pm) {
        ResolveInfo current = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return current != null ? current.activityInfo.packageName : null;
    }

    /** Asks launcher [p] to apply this pack, when it can be asked (HomeTint's Launchers.applying); null when not. */
    @Nullable
    private Intent applying(String p) {
        if (p.equals("bitpit.launcher")) return new Intent("bitpit.launcher.APPLY_ICONS").setPackage(p).putExtra("packageName", getPackageName());
        if (p.startsWith("app.lawnchair")) return new Intent("app.lawnchair.APPLY_ICONS").setPackage(p).putExtra("packageName", getPackageName());
        if (p.equals("com.teslacoilsw.launcher")) return new Intent("com.teslacoilsw.launcher.APPLY_ICON_THEME").setPackage(p)
                .putExtra("com.teslacoilsw.launcher.extra.ICON_THEME_TYPE", "GO")
                .putExtra("com.teslacoilsw.launcher.extra.ICON_THEME_PACKAGE", getPackageName());
        if (p.equals("com.ss.squarehome2")) return new Intent("com.ss.squarehome2.ACTION_APPLY_ICONPACK").setPackage(p)
                .putExtra("com.ss.squarehome2.EXTRA_ICONPACK", getPackageName());
        return null;
    }

    /** Whether vivo's launcher lists icon packs: the framework draws them, and the launcher is new enough to list them. */
    private static boolean vivoListsPacks(PackageManager pm) {
        try {
            Class.forName("com.vivo.content.iconsplit.ThirdPartyIconPackHelper", false, null);
            return androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pm.getPackageInfo(VIVO_LAUNCHER, 0)) >= VIVO_LISTS_PACKS;
        } catch (ClassNotFoundException | PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * The apps on this phone the pack has no icon for, found off the main thread (with hundreds of apps, reading and
     * sorting their names takes a while): then a line saying how many, which shows them (as they are).
     */
    private void missing(Set<ComponentName> covered) {
        PackageManager pm = getPackageManager();
        String own = getPackageName();
        List<Item> pack = new ArrayList<>(packCells);
        worker.execute(() -> {
            // The pack's apps' names first (the grid and the search show them).
            for (Item cell : pack) label(cell);
            List<Item> cells = new ArrayList<>();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
                ComponentName c = new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
                if (covered.contains(c) || c.getPackageName().equals(own)) continue;
                Item cell = new Item(ICON);
                cell.component = c;
                cell.name = "";
                cells.add(cell);
            }
            if (cells.isEmpty()) return;
            Map<Item, String> names = new HashMap<>();
            for (Item cell : cells) names.put(cell, label(cell).toString());
            Collator collator = Collator.getInstance();
            cells.sort((a, b) -> collator.compare(names.get(a), names.get(b)));
            runOnUiThread(() -> {
                if (!isDestroyed()) showMissing(cells);
            });
        });
    }

    /** The line that lists the apps the pack has no icon for (once they are found), and whether it was asked for before. */
    private Item missingRow;
    private boolean openMissingWhenFound;

    /** The list of the apps the pack has no icon for, opened and scrolled to the top (the app bar collapsed). */
    private void openMissing() {
        if (missingRow == null) {
            openMissingWhenFound = true;
            return;
        }
        if (!Boolean.TRUE.equals(missingRow.expanded)) missingRow.click.onClick(null);
        AppBarLayout bar = findViewById(R.id.app_bar);
        bar.setExpanded(false, true);
        for (int id : new int[]{R.id.list, R.id.icons}) {
            RecyclerView list = findViewById(id);
            if (list == null || list.getVisibility() != View.VISIBLE || !(list.getAdapter() instanceof Adapter)) continue;
            int at = ((Adapter) list.getAdapter()).lines.indexOf(missingRow);
            if (at >= 0) ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(at, 0);
        }
    }

    /** The line for the apps the pack has no icon for, after the icons (the last lines of their list). */
    private void showMissing(List<Item> cells) {
        missingCells = cells;
        if (search != null && search.isShowing()) filter(search.getText().toString());
        Item gap = new Item(GAP);
        Item row = row(getResources().getQuantityString(R.plurals.hometint_not_included, cells.size(), cells.size()), null);
        row.expanded = false;
        row.count = 1;
        row.click = v -> {
            for (Adapter a : adapters) {
                int at = a.lines.indexOf(row);
                if (at < 0) continue;
                if (row.expanded) {
                    a.lines.subList(at + 1, at + 1 + cells.size()).clear();
                    a.notifyItemRangeRemoved(at + 1, cells.size());
                } else {
                    a.lines.addAll(at + 1, cells);
                    a.notifyItemRangeInserted(at + 1, cells.size());
                }
                row.expanded = !row.expanded;
                a.notifyItemChanged(at);
            }
        };
        int iconsAt = icons.size();
        icons.add(gap);
        icons.add(row);
        for (Adapter a : adapters) {
            if (a.lines == icons) {
                a.notifyItemRangeInserted(iconsAt, 2);
            } else if (!icons.isEmpty() && a.lines.contains(icons.get(0))) {
                int at = a.lines.size();
                a.lines.add(gap);
                a.lines.add(row);
                a.notifyItemRangeInserted(at, 2);
            }
        }
        missingRow = row;
        if (openMissingWhenFound) {
            openMissingWhenFound = false;
            findViewById(R.id.list).post(this::openMissing);
        }
    }

    /** An app's name in the phone's language (the one HomeTint wrote when the app is not here). */
    CharSequence label(Item cell) {
        CharSequence known = labels.get(cell.component);
        if (known != null) return known;
        PackageManager pm = getPackageManager();
        CharSequence l;
        try {
            l = pm.getActivityInfo(cell.component, 0).loadLabel(pm);
        } catch (PackageManager.NameNotFoundException e) {
            try {
                l = pm.getApplicationInfo(cell.component.getPackageName(), 0).loadLabel(pm);
            } catch (PackageManager.NameNotFoundException gone) {
                l = cell.name;
            }
        }
        labels.put(cell.component, l);
        return l;
    }

    private void start(Intent intent) {
        try {
            startActivity(intent);
        } catch (RuntimeException ignored) {
            // gone meanwhile, or nothing to open it (no browser)
        }
    }

    /** The template's notice and the Apache License 2.0, as the pack carries them. */
    private void showNotice() {
        String text;
        try (InputStream in = getResources().openRawResource(R.raw.hometint_notice)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            text = out.toString("UTF-8");
        } catch (java.io.IOException e) {
            return;
        }
        Pack.wordBreaks(new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.hometint_licenses)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .show().getWindow().getDecorView());
    }

    /**
     * How to reach the author (numbered resources the pack was made with), one row each, read as HomeTint keeps them
     * (moe.shiomi.hometint.format.Contacts): each value checked again, as its kind allows, before it is shown or opened.
     */
    private List<Item> contacts() {
        List<Item> rows = new ArrayList<>();
        int count = Math.min(Pack.integer(this, "hometint_contact_count"), 8);
        for (int i = 0; i < count; i++) {
            String kind = Pack.string(this, "hometint_contact_" + i + "_kind");
            String label = Pack.string(this, "hometint_contact_" + i + "_label");
            String value = Pack.string(this, "hometint_contact_" + i + "_value");
            if (value.isEmpty() || value.length() > 300) continue;
            String title;
            String shown = value;
            String link = null;
            switch (kind) {
                case "telegram":
                    if (!value.matches("[A-Za-z][A-Za-z0-9_]{4,31}")) continue;
                    title = "Telegram";
                    shown = "@" + value;
                    link = "https://t.me/" + value;
                    break;
                case "x":
                    if (!value.matches("[A-Za-z0-9_]{1,15}")) continue;
                    title = "X";
                    shown = "@" + value;
                    link = "https://x.com/" + value;
                    break;
                case "wechat":
                    if (!value.matches("[A-Za-z0-9_-]{5,20}")) continue;
                    title = getString(R.string.hometint_contact_wechat);
                    break;
                case "qq":
                    if (!value.matches("[1-9][0-9]{4,10}")) continue;
                    title = "QQ";
                    break;
                case "coolapk":
                    if (!value.matches("[1-9][0-9]{0,11}")) continue;
                    title = getString(R.string.hometint_contact_coolapk);
                    link = "https://www.coolapk.com/u/" + value;
                    break;
                case "email":
                    if (value.length() > 254 || value.contains("..") || !value.matches(EMAIL)) continue;
                    title = getString(R.string.hometint_contact_email);
                    link = "mailto:" + value;
                    break;
                case "link":
                    if (!value.startsWith("https://") || value.matches(".*\\s.*")) continue;
                    title = label.isEmpty() ? getString(R.string.hometint_contact_link) : label;
                    shown = value.substring("https://".length());
                    if (shown.endsWith("/")) shown = shown.substring(0, shown.length() - 1);
                    link = value;
                    break;
                case "text":
                    if (label.isEmpty()) continue;
                    title = label;
                    break;
                default:
                    continue;
            }
            Item r = row(title, shown);
            String open = link;
            String name = title;
            r.click = open != null ? v -> start(new Intent(Intent.ACTION_VIEW, Uri.parse(open))) : v -> copy(name, value);
            rows.add(r);
        }
        return rows;
    }

    /** An e-mail address as HomeTint takes one. */
    private static final String EMAIL = "[A-Za-z0-9._+-]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+";

    /** The author's ways to support them (numbered resources the pack was made with), one row each. */
    private List<Item> support() {
        List<Item> rows = new ArrayList<>();
        int count = Math.min(Pack.integer(this, "hometint_support_count"), 8);
        for (int i = 0; i < count; i++) {
            String kind = Pack.string(this, "hometint_support_" + i + "_kind");
            String label = Pack.string(this, "hometint_support_" + i + "_label");
            String value = Pack.string(this, "hometint_support_" + i + "_value");
            if (label.isEmpty()) continue;
            if (kind.equals("code")) {
                int image = Pack.id(this, "ht_support_" + i, "drawable");
                if (image == 0) continue;
                Item r = row(label, getString(R.string.hometint_support_code));
                r.image = AppCompatResources.getDrawable(this, image);
                r.click = v -> showCode(label, image);
                rows.add(r);
            } else if (kind.equals("address") && !value.isEmpty()) {
                Item r = row(label, value);
                r.click = v -> copy(label, value);
                rows.add(r);
            } else if (kind.equals("page") && value.startsWith("https://")) {
                Item r = row(label, value);
                r.click = v -> start(new Intent(Intent.ACTION_VIEW, Uri.parse(value)));
                rows.add(r);
            }
        }
        return rows;
    }

    /** A payment code, large enough to scan from another phone, and saved to the gallery for a payment app here. */
    private void showCode(String label, int image) {
        ImageView view = new ImageView(this);
        view.setImageResource(image);
        view.setAdjustViewBounds(true);
        view.setContentDescription(label);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        view.setPadding(pad, pad / 3, pad, 0);
        Pack.wordBreaks(new MaterialAlertDialogBuilder(this)
                .setTitle(label)
                .setView(view)
                .setPositiveButton(R.string.hometint_save_image, (d, w) -> saveImage(label, image))
                .setNegativeButton(android.R.string.cancel, null)
                .show().getWindow().getDecorView());
    }

    /** Writes payment code [image] (the pack's PNG as it is) to Pictures through the media store: no permission needed. */
    private void saveImage(String label, int image) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, label.replaceAll("[^\\p{L}\\p{N} ._-]", "_") + ".png");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
        boolean ok = false;
        try {
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                try (InputStream in = getResources().openRawResource(image);
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out != null) {
                        byte[] buf = new byte[16 * 1024];
                        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                        ok = true;
                    }
                }
                if (!ok) getContentResolver().delete(uri, null, null);
            }
        } catch (Exception ignored) {
            // no space, or the media store refused
        }
        Toast.makeText(this, ok ? R.string.hometint_saved : R.string.hometint_save_failed, Toast.LENGTH_SHORT).show();
    }

    /** Copies an address (Android 13 and later say so themselves). */
    private void copy(String label, String value) {
        ClipboardManager clip = getSystemService(ClipboardManager.class);
        if (clip == null) return;
        clip.setPrimaryClip(ClipData.newPlainText(label, value));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.hometint_copied, Toast.LENGTH_SHORT).show();
    }

    /**
     * Icon requests: the apps on this phone the pack has no icon for, to pick from, then an e-mail to the author (the
     * user's mail app shows it before it goes) with each app's name and the component an icon pack maps.
     */
    private void request(String to) {
        PackageManager pm = getPackageManager();
        String own = getPackageName();
        worker.execute(() -> {
            Set<ComponentName> covered = new HashSet<>();
            for (Pack.Icon i : Pack.icons(this)) covered.add(i.component);
            List<ComponentName> apps = new ArrayList<>();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
                ComponentName c = new ComponentName(r.activityInfo.packageName, r.activityInfo.name);
                if (!covered.contains(c) && !c.getPackageName().equals(own)) apps.add(c);
            }
            Map<ComponentName, String> names = new HashMap<>();
            for (ComponentName c : apps) {
                Item cell = new Item(ICON);
                cell.component = c;
                cell.name = "";
                names.put(c, label(cell).toString());
            }
            Collator collator = Collator.getInstance();
            apps.sort((a, b) -> collator.compare(names.get(a), names.get(b)));
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (apps.isEmpty()) {
                    Toast.makeText(this, R.string.hometint_request_none, Toast.LENGTH_SHORT).show();
                    return;
                }
                CharSequence[] labels = new CharSequence[apps.size()];
                boolean[] checked = new boolean[apps.size()];
                for (int i = 0; i < labels.length; i++) labels[i] = names.get(apps.get(i));
                AlertDialog d = new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.hometint_request_title)
                        .setMultiChoiceItems(labels, checked, (x, which, on) -> {
                            checked[which] = on;
                            boolean any = false;
                            for (boolean c : checked) any |= c;
                            ((AlertDialog) x).getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(any);
                        })
                        .setPositiveButton(R.string.hometint_request_send, (x, w) -> {
                            StringBuilder body = new StringBuilder(getString(R.string.hometint_request_body)).append("\n\n");
                            for (int i = 0; i < labels.length; i++) {
                                if (checked[i]) body.append(labels[i]).append('\n').append(apps.get(i).flattenToShortString()).append("\n\n");
                            }
                            mail(to, getString(R.string.hometint_request_subject, getTitle()), body.toString().trim());
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .create();
                // (Sent only with at least one app picked.)
                d.setOnShowListener(x -> d.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(false));
                d.show();
                Pack.wordBreaks(d.getWindow().getDecorView());
            });
        });
    }

    /** An e-mail in the user's mail app (else whatever app they pick to send it with). */
    private void mail(String to, String subject, String body) {
        Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                .putExtra(Intent.EXTRA_EMAIL, new String[]{to})
                .putExtra(Intent.EXTRA_SUBJECT, subject)
                .putExtra(Intent.EXTRA_TEXT, body);
        try {
            startActivity(mail);
        } catch (RuntimeException e) {
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_EMAIL, new String[]{to})
                    .putExtra(Intent.EXTRA_SUBJECT, subject)
                    .putExtra(Intent.EXTRA_TEXT, body);
            start(Intent.createChooser(send, subject));
        }
    }

    private static Item row(CharSequence label, CharSequence supporting) {
        Item i = new Item(ROW);
        i.label = label;
        i.supporting = supporting;
        return i;
    }

    /**
     * A group: its header, or the space before it (16 dp, HomeTint's gap between groups), then its rows, each knowing its
     * place for the segmented shapes.
     */
    private static void group(List<Item> lines, CharSequence header, List<Item> rows) {
        if (rows.isEmpty()) return;
        Item h = new Item(header != null ? SECTION : GAP);
        h.label = header;
        lines.add(h);
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).position = i;
            rows.get(i).count = rows.size();
            lines.add(rows.get(i));
        }
    }

    private void notifyItem(Item item) {
        for (Adapter a : adapters) {
            int i = a.lines.indexOf(item);
            if (i >= 0) a.notifyItemChanged(i);
        }
    }

    /** The preview changed between day and night: the icon cells again. */
    void showNight(boolean on) {
        if (on == night) return;
        night = on;
        for (Adapter a : adapters) {
            for (int i = 0; i < a.lines.size(); i++) {
                Item item = a.lines.get(i);
                if (item.type == ICON || item.source != null) a.notifyItemChanged(i);
            }
        }
    }

    /**
     * The 2 dp between the items of a segmented group (Compose's ListItemDefaults.SegmentedGap, MDC's catalog
     * cat_list_item_margin): under every item but a group's last.
     */
    final class SegmentedGap extends RecyclerView.ItemDecoration {
        private final int gap = Math.round(2 * getResources().getDisplayMetrics().density);

        @Override
        public void getItemOffsets(@NonNull android.graphics.Rect out, @NonNull View view, @NonNull RecyclerView parent,
                                   @NonNull RecyclerView.State state) {
            int at = parent.getChildAdapterPosition(view);
            if (at == RecyclerView.NO_POSITION || !(parent.getAdapter() instanceof Adapter a) || at >= a.lines.size()) return;
            Item item = a.lines.get(at);
            if ((item.type == ROW || item.type == CHOICE) && item.position < item.count - 1) out.bottom = gap;
        }
    }

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        final List<Item> lines;

        Adapter(List<Item> lines) {
            this.lines = lines;
        }

        @Override
        public int getItemViewType(int position) {
            return lines.get(position).type;
        }

        @Override
        public int getItemCount() {
            return lines.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            int layout = switch (type) {
                case SECTION -> R.layout.pack_section;
                case ICON -> R.layout.pack_icon;
                case CHOICE -> R.layout.pack_choice;
                case GAP -> R.layout.pack_gap;
                default -> R.layout.pack_row;
            };
            View view = inflater.inflate(layout, parent, false);
            Pack.wordBreaks(view);
            return new RecyclerView.ViewHolder(view) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Item item = lines.get(position);
            View v = holder.itemView;
            switch (item.type) {
                case SECTION -> {
                    // (The search results start with one, right under the search bar: 8 dp there, 24 dp elsewhere.)
                    float dp = getResources().getDisplayMetrics().density;
                    int top = Math.round((lines == results && position == 0 ? 8 : 24) * dp);
                    // One line as tall as label large's line height, the text centred in it, as Compose sets text (a
                    // TextView's single line is only as tall as its font): HomeTint's group headers have that height.
                    TextView t = (TextView) v;
                    android.graphics.Paint.FontMetrics fm = t.getPaint().getFontMetrics();
                    float line = labelLargeLineHeight();
                    int extra = Math.max(0, Math.round(line - (fm.descent - fm.ascent)));
                    v.setPaddingRelative(v.getPaddingStart(), top + extra / 2, v.getPaddingEnd(), Math.round(8 * dp) + extra - extra / 2);
                    t.setText(item.label);
                }
                case ICON -> bindIcon(v, item);
                case CHOICE -> bindChoice(v, item);
                case ROW -> bindRow(v, item);
                default -> { }
            }
        }

        private void bindIcon(View v, Item item) {
            ((ImageView) v.findViewById(R.id.icon)).setImageDrawable(image(item));
            CharSequence name = label(item);
            ((TextView) v.findViewById(R.id.name)).setText(name);
            v.setContentDescription(name);
            // (Tappable only when choosing: then with the theme's ripple.)
            v.setOnClickListener(item.click);
            v.setClickable(item.click != null);
            v.setFocusable(item.click != null);
            if (item.click != null) {
                TypedValue ripple = new TypedValue();
                v.getContext().getTheme().resolveAttribute(androidx.appcompat.R.attr.selectableItemBackground, ripple, true);
                v.setBackgroundResource(ripple.resourceId);
            } else {
                v.setBackground(null);
            }
        }

        private void bindChoice(View v, Item item) {
            ((ListItemLayout) v).updateAppearance(item.position, item.count);
            ((TextView) v.findViewById(R.id.label)).setText(item.label);
            MaterialButtonToggleGroup group = v.findViewById(R.id.group);
            group.clearOnButtonCheckedListeners();
            group.check(night ? R.id.night : R.id.day);
            group.addOnButtonCheckedListener((g, id, checked) -> {
                if (checked) showNight(id == R.id.night);
            });
        }

        private void bindRow(View v, Item item) {
            ((ListItemLayout) v).updateAppearance(item.position, item.count);
            RowCard card = v.findViewById(R.id.card);
            float dp = getResources().getDisplayMetrics().density;
            ImageView image = v.findViewById(R.id.image);
            Drawable picture = item.source != null ? image(item.source) : item.image;
            image.setVisibility(picture != null ? View.VISIBLE : View.GONE);
            if (picture != null) {
                image.setImageDrawable(picture);
                ViewGroup.LayoutParams p = image.getLayoutParams();
                p.width = p.height = Math.round((item.appImage ? 40 : 56) * dp);
                image.setLayoutParams(p);
            }
            ((TextView) v.findViewById(R.id.label)).setText(item.label);
            TextView supporting = v.findViewById(R.id.supporting);
            supporting.setVisibility(item.supporting != null ? View.VISIBLE : View.GONE);
            supporting.setText(item.supporting);
            // A search result: a plain list item on the search's own surface (m3 Search: results in a list), its package
            // on one line, shortened in the middle.
            if (item.source != null) {
                card.setCardBackgroundColor(Color.TRANSPARENT);
                supporting.setMaxLines(1);
                supporting.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            }
            MaterialSwitch toggle = v.findViewById(R.id.toggle);
            toggle.setVisibility(item.toggle != null ? View.VISIBLE : View.GONE);
            if (item.toggle != null) toggle.setChecked(item.toggle);
            ImageView trailing = v.findViewById(R.id.trailing);
            trailing.setVisibility(item.expanded != null ? View.VISIBLE : View.GONE);
            if (item.expanded != null) {
                trailing.setImageResource(item.expanded ? R.drawable.pack_ic_expand_less : R.drawable.pack_ic_expand_more);
                trailing.setBackgroundColor(MaterialColors.getColor(trailing, item.expanded
                        ? com.google.android.material.R.attr.colorSurfaceContainer : com.google.android.material.R.attr.colorSurface));
            }
            // m3 list item heights: 56 dp with one line, 72 dp with two (taller when the text needs it).
            card.setMinimumHeight(Math.round((item.supporting != null ? 72 : 56) * dp));
            card.setOnClickListener(item.click);
            card.setClickable(item.click != null);
            card.setFocusable(item.click != null);
            card.setStateDescription(item.expanded == null ? null
                    : getString(item.expanded ? R.string.hometint_expanded : R.string.hometint_collapsed));
            // A switch row reads as a switch, with its state.
            card.switchOn = item.toggle;
            // Supporting text cut at three lines (a long description): the row shows all of it in a dialog.
            card.setTag(item);
            if (item.click == null && item.supporting != null) {
                supporting.post(() -> {
                    Layout l = supporting.getLayout();
                    if (card.getTag() != item || l == null || l.getLineCount() == 0 || l.getEllipsisCount(l.getLineCount() - 1) == 0) return;
                    card.setOnClickListener(x -> Pack.wordBreaks(new MaterialAlertDialogBuilder(PackActivity.this)
                            .setTitle(item.title != null ? item.title : item.label)
                            .setMessage(item.supporting)
                            .setPositiveButton(android.R.string.ok, null)
                            .show().getWindow().getDecorView()));
                    card.setFocusable(true);
                });
            }
        }
    }

    private float labelLine = -1;

    /** Label large's line height, from the theme's text appearance (m3: 20 sp). */
    float labelLargeLineHeight() {
        if (labelLine < 0) {
            TypedValue appearance = new TypedValue();
            getTheme().resolveAttribute(com.google.android.material.R.attr.textAppearanceLabelLarge, appearance, true);
            android.content.res.TypedArray a = obtainStyledAttributes(appearance.resourceId, new int[]{android.R.attr.lineHeight});
            labelLine = a.getDimension(0, 0);
            a.recycle();
        }
        return labelLine;
    }

    /**
     * An icon cell's image: the pack's drawable (Monet ones as by day or at night, the preview's choice), else the app's
     * own icon; cut to vivo's shape for this pack where it has one, as vivo cuts them (pictures from the pack it shows
     * as they are).
     */
    Drawable image(Item cell) {
        Drawable d;
        if (cell.drawable != 0) {
            Context from = monet ? (night ? nightContext : dayContext) : this;
            d = AppCompatResources.getDrawable(from, cell.drawable);
            if (d instanceof android.graphics.drawable.BitmapDrawable) return d;
            Drawable whole = wholePicture(cell.drawable);
            if (whole != null) return whole;
        } else {
            try {
                d = getPackageManager().getActivityIcon(cell.component);
            } catch (PackageManager.NameNotFoundException e) {
                return null;
            }
        }
        android.graphics.Path shape = vivoShape();
        return d == null || shape == null ? d : new Shaped(d, shape);
    }

    /**
     * The picture vivo shows for the drawn icon [drawable] in a pack made to be shown uncut there (HomeTint's
     * "hometint_vivo_open": "ht_w_…" for "ht_…"); null elsewhere, or when it has none.
     */
    @Nullable
    @SuppressLint("DiscouragedApi")
    private Drawable wholePicture(int drawable) {
        if (!Pack.flag(this, "hometint_vivo_open", false) || !vivoDrawsPacks()) return null;
        String name = getResources().getResourceEntryName(drawable);
        if (!name.startsWith("ht_")) return null;
        int id = getResources().getIdentifier("ht_w_" + name.substring("ht_".length()), "drawable", getPackageName());
        return id == 0 ? null : AppCompatResources.getDrawable(this, id);
    }

    /** Whether this phone draws icon packs as vivo's OriginOS 7 does. */
    private static boolean vivoDrawsPacks() {
        try {
            Class.forName("com.vivo.content.iconsplit.ThirdPartyIconPackHelper", false, null);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private android.graphics.Path vivoShape() {
        if (!vivoShapeRead) {
            vivoShapeRead = true;
            String data = Pack.string(this, "hometint_vivo_shape");
            if (!data.isEmpty() && vivoDrawsPacks()) {
                try {
                    vivoShape = androidx.core.graphics.PathParser.createPathFromPathData(data);
                } catch (RuntimeException ignored) {
                    // (A path this can't read: icons as they are.)
                }
            }
        }
        return vivoShape;
    }

    /** [d] cut to [shape] (on a 100 × 100 canvas) stretched over its bounds. */
    private static final class Shaped extends android.graphics.drawable.DrawableWrapper {
        private final android.graphics.Path shape;
        private final android.graphics.Path scaled = new android.graphics.Path();
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();

        Shaped(Drawable d, android.graphics.Path shape) {
            super(d);
            this.shape = shape;
        }

        @Override
        protected void onBoundsChange(@NonNull android.graphics.Rect bounds) {
            super.onBoundsChange(bounds);
            matrix.setScale(bounds.width() / 100f, bounds.height() / 100f);
            matrix.postTranslate(bounds.left, bounds.top);
            shape.transform(matrix, scaled);
        }

        @Override
        public void draw(@NonNull android.graphics.Canvas canvas) {
            int saved = canvas.save();
            canvas.clipPath(scaled);
            super.draw(canvas);
            canvas.restoreToCount(saved);
        }
    }
}
