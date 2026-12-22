// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.PackageItemInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.os.Handler;
import io.github.libxposed.api.XposedInterface;
import moe.shiomi.hometint.core.IconRender;
import moe.shiomi.hometint.core.Resolver;
import moe.shiomi.hometint.core.Rules;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Hooks for Launcher3-based launchers (Pixel Launcher, AOSP Launcher3 and its forks). These launchers already theme
 * icons from an app's monochrome layer when the system's themed-icon switch is on, so HomeTint hands them its glyph as
 * that layer, and its colour icon as the icon itself, where the launcher asks the icon provider for an activity's icon.
 * Where the Monet icons show is the launcher's choice (the system switch); system icon files are ColorOS only.
 *
 * <ul>
 *   <li>IconProvider.getIcon: the app's icon gets HomeTint's glyph as its monochrome layer (rule, then the stage
 *       order; an app's own layer is left as it is), or becomes the colour icon (with the glyph too). The icon itself
 *       is not rebuilt for a glyph: AdaptiveIconDrawable.getMonochrome answers with it for that one drawable, so the
 *       launcher keeps treating the icon exactly as before (a rebuilt one lost its full-bleed rendering).</li>
 *   <li>IconProvider.getStateForApp (Android 16 and later; getSystemStateForPackage before): the config stamp joins
 *       the state the icon cache stores with each icon, so icons made under another config are rebuilt by
 *       themselves.</li>
 *   <li>A config change clears the icon cache's memory and reloads the model (see {@link #refresh}).</li>
 * </ul>
 */
final class Launcher3Hooks {
    private Launcher3Hooks() {}

    private static volatile boolean active;
    private static volatile ClassLoader classLoader;
    /** The launcher's application context (lives as long as the launcher process), for refreshes. */
    @android.annotation.SuppressLint("StaticFieldLeak")
    private static volatile Context context;
    /** Drawables this class made or gave a glyph, so a nested getIcon call doesn't decorate twice. */
    private static final Set<Drawable> made = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    /** HomeTint's glyph for the launcher's own icon drawables (by identity, held weakly). */
    private static final Map<Drawable, Drawable> glyphs = Collections.synchronizedMap(new WeakHashMap<>());
    private static final String STATE = "hometint:";
    /** Share of the 108 dp layers outside the 72 dp viewport, on each side. */
    static final float OUTSIDE = 1f / 6f;

    static boolean active() {
        return active;
    }

    static void install(XposedInterface x, ClassLoader cl) {
        // Monochrome layers (AdaptiveIconDrawable.getMonochrome) came with Android 13; Android 12's Pixel Launcher
        // themes icons from its own resource list, which this doesn't feed. ("launcher has no …": the settings app
        // shows these as an unsupported launcher version, as Hooks.require.)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) throw new IllegalStateException("launcher has no monochrome icons before Android 13");
        LiveConfig.attach(cl);
        PackLayer.attach(null, cl);
        classLoader = cl;
        Class<?> provider = Ref.find("com.android.launcher3.icons.IconProvider", cl);
        if (provider == null) throw new IllegalStateException("launcher has no IconProvider");
        // getIcon by version: Android 16 and later (PackageItemInfo, ApplicationInfo, int) and (ComponentInfo);
        // before, (LauncherActivityInfo, int) for the icon cache plus (ActivityInfo) and on some builds
        // (ActivityInfo, int). A nested call is decorated once (made).
        java.util.List<Method> icons = new java.util.ArrayList<>();
        for (Method m : new Method[]{
                Ref.declared(provider, "getIcon", PackageItemInfo.class, ApplicationInfo.class, int.class),
                Ref.declared(provider, "getIcon", ComponentInfo.class),
                Ref.declared(provider, "getIcon", LauncherActivityInfo.class, int.class),
                Ref.declared(provider, "getIcon", ActivityInfo.class),
                Ref.declared(provider, "getIcon", ActivityInfo.class, int.class)}) {
            if (m != null) icons.add(m);
        }
        if (icons.isEmpty()) throw new IllegalStateException("launcher has no IconProvider.getIcon");
        // The state stored with each cached icon: getStateForApp (Android 16 a String, 17 a PersistedItemState),
        // before getSystemStateForPackage(systemState, packageName).
        Method state = Ref.declared(provider, "getStateForApp", ApplicationInfo.class);
        Method systemState = state != null ? null : Ref.declared(provider, "getSystemStateForPackage", String.class, String.class);

        XposedInterface.Hooker icon = chain -> {
            Object r = chain.proceed();
            Object arg = chain.getArg(0);
            ActivityInfo info = arg instanceof ActivityInfo ? (ActivityInfo) arg
                    : arg instanceof LauncherActivityInfo ? ((LauncherActivityInfo) arg).getActivityInfo() : null;
            if (!(r instanceof Drawable) || info == null || made.contains(r)) return r;
            try {
                Context ctx = remember(chain.getThisObject());
                Context use = ctx != null ? ctx : context != null ? context : StatusReport.application();
                // (A library's live clock first: its icon is the library's, over an icon pack's.)
                Drawable lib = LibraryLive.icon(use, info, (Drawable) r);
                Drawable d = lib != null ? lib : decorate(use, info, withPack(use, info, (Drawable) r));
                made.add(d);
                return d;
            } catch (Throwable t) {
                ModuleMain.log("icon for " + info.packageName + " left as it is: " + t);
                return r;
            }
        };
        Method monochrome = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Ref.declared(AdaptiveIconDrawable.class, "getMonochrome") : null;
        java.util.List<XposedInterface.HookHandle> done = new java.util.ArrayList<>();
        try {
            // (Needed: without it no app without a layer of its own gets HomeTint's glyph.)
            if (monochrome != null) done.add(x.hook(monochrome).intercept(chain -> {
                Drawable g = glyphs.isEmpty() ? null : glyphs.get(chain.getThisObject());
                return g != null ? g : chain.proceed();
            }));
            for (Method m : icons) done.add(x.hook(m).intercept(icon));
        } catch (Throwable t) {
            for (XposedInterface.HookHandle h : done) h.unhook();
            throw t;
        }
        // Optional from here: one that can't be hooked is left out, the icons above stay.
        try {
            if (state != null) x.hook(state).intercept(chain -> {
                Object s = chain.proceed();
                Object app = chain.getArg(0);
                remember(chain.getThisObject());
                return s == null ? null : withStamp(s, app instanceof ApplicationInfo ? ((ApplicationInfo) app).packageName : null);
            });
            else if (systemState != null) x.hook(systemState).intercept(chain -> {
                Object s = chain.proceed();
                Object pkg = chain.getArg(1);
                remember(chain.getThisObject());
                return s == null ? null : withStamp(s, pkg instanceof String ? (String) pkg : null);
            });
            else ModuleMain.log("icon state not found: changes apply after the launcher's icons are rebuilt");
        } catch (Throwable t) {
            ModuleMain.log("icon state not hooked: changes apply after the launcher's icons are rebuilt: " + t);
        }
        ClockMinute.install(x, cl);
        try {
            hookNoWrap(x, cl);
        } catch (Throwable t) {
            ModuleMain.log("icon pack pictures stay on the launcher's plate: " + t);
        }
        active = true;
    }

    /** IconOptions' switch for wrapping a non-adaptive icon on a plate, by Launcher3 version (Android 16 and later first). */
    private static final String[] WRAP_FIELDS = {"wrapNonAdaptiveIcon", "mWrapNonAdaptiveIcon", "shrinkNonAdaptiveIcons", "mShrinkNonAdaptiveIcons"};

    /**
     * BaseIconFactory.createBadgedIconBitmap(Drawable, IconOptions): an icon-pack picture (PackLayer.drawnAsIs) is drawn
     * as the pack made it, its own shape at the full icon size, instead of shrunk onto the plate Launcher3 puts a legacy
     * icon on (IconOptions' wrap switch off for that call). Optional: without it pack pictures show on the plate.
     */
    private static void hookNoWrap(XposedInterface x, ClassLoader cl) {
        Class<?> factory = Ref.find("com.android.launcher3.icons.BaseIconFactory", cl);
        Method badged = null;
        for (Method m : Ref.methods(factory)) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getName().equals("createBadgedIconBitmap") && p.length == 2 && p[0] == Drawable.class
                    && p[1].getName().endsWith("$IconOptions")) badged = m;
        }
        String field = null;
        if (badged != null) for (String f : WRAP_FIELDS) {
            if (Ref.field(badged.getParameterTypes()[1], f) != null) {
                field = f;
                break;
            }
        }
        if (badged == null) {
            ModuleMain.log("icon pack pictures stay on the launcher's plate: no icon factory");
            return;
        }
        if (field == null) {
            hookWrapped(x, factory, badged);
            return;
        }
        final String wrap = field;
        x.hook(badged).intercept(chain -> {
            Object options = chain.getArg(1);
            Object d = chain.getArg(0);
            if (options == null || !(d instanceof Drawable) || !PackLayer.drawnAsIs((Drawable) d)) return chain.proceed();
            Object was = Ref.get(options, wrap);
            // Android 16 and later draw icons full bleed (on black, cut to the shape where shown): not a pack picture.
            Object bleed = Ref.get(options, "drawFullBleed");
            Ref.set(options, wrap, false);
            Ref.set(options, "drawFullBleed", Boolean.FALSE);
            try {
                Object info = chain.proceed();
                if (d instanceof AdaptiveIconDrawable && d.getClass() != AdaptiveIconDrawable.class)
                    clearClockBack(info, (AdaptiveIconDrawable) d, Ref.getInt(chain.getThisObject(), "iconBitmapSize", 0));
                return info;
            } finally {
                if (was != null) Ref.set(options, wrap, was);
                Ref.set(options, "drawFullBleed", bleed);
            }
        });
    }

    /**
     * Android 15 and 16's icon factory has no such switch: it puts every icon that isn't adaptive on the launcher's
     * plate. It lets an adaptive one draw itself, though, so a pack picture goes in as one that draws it whole
     * (WholePicture), without the shadow of the icon shape behind it.
     */
    private static void hookWrapped(XposedInterface x, Class<?> factory, Method badged) {
        x.hook(badged).intercept(chain -> {
            Object options = chain.getArg(1);
            Object d = chain.getArg(0);
            if (!(d instanceof Drawable) || !PackLayer.drawnAsIs((Drawable) d)) return chain.proceed();
            if (d instanceof AdaptiveIconDrawable) {
                Object info = chain.proceed();
                if (d.getClass() != AdaptiveIconDrawable.class) clearClockBack(info, (AdaptiveIconDrawable) d, 0);
                return info;
            }
            Object[] args = {new WholePicture((Drawable) d), options};
            int mode = options == null ? 0 : Ref.getInt(options, "mGenerationMode", 0);
            // (2 and 4: a bitmap and a hardware one with a shadow; 0 and 3: without.)
            int flat = mode == 2 ? 0 : mode == 4 ? 3 : mode;
            if (flat == mode) return chain.proceed(args);
            Ref.set(options, "mGenerationMode", flat);
            try {
                return chain.proceed(args);
            } finally {
                Ref.set(options, "mGenerationMode", mode);
            }
        });
        // The same where the launcher wraps an icon on its own (opening an app, dragging its icon).
        for (Method m : Ref.methods(factory)) {
            Class<?>[] p = m.getParameterTypes();
            if (!m.getName().equals("wrapToAdaptiveIcon") || p.length == 0 || p[0] != Drawable.class
                    || m.getReturnType() != AdaptiveIconDrawable.class) continue;
            x.hook(m).intercept(chain -> {
                Object d = chain.getArg(0);
                return d instanceof Drawable && !(d instanceof AdaptiveIconDrawable) && PackLayer.drawnAsIs((Drawable) d)
                        ? new WholePicture((Drawable) d) : chain.proceed();
            });
        }
    }

    /**
     * A pack's flat picture as an adaptive icon: drawn whole, past the icon shape. Its layers (for a launcher that takes
     * those apart) are nothing behind and the picture at the size the shape has.
     */
    private static final class WholePicture extends AdaptiveIconDrawable {
        private final Drawable picture;

        WholePicture(Drawable picture) {
            super(new ColorDrawable(Color.TRANSPARENT),
                    new InsetDrawable(picture, getExtraInsetFraction() / (1 + 2 * getExtraInsetFraction())));
            this.picture = picture;
        }

        @Override
        public void draw(android.graphics.Canvas canvas) {
            Rect at = getBounds();
            Rect was = picture.copyBounds();
            int w = picture.getIntrinsicWidth();
            int h = picture.getIntrinsicHeight();
            float k = w > 0 && h > 0 ? Math.min(at.width() / (float) w, at.height() / (float) h) : 0;
            int pw = k > 0 ? Math.round(w * k) : at.width();
            int ph = k > 0 ? Math.round(h * k) : at.height();
            int left = at.left + (at.width() - pw) / 2;
            int top = at.top + (at.height() - ph) / 2;
            picture.setBounds(left, top, left + pw, top + ph);
            picture.draw(canvas);
            picture.setBounds(was);
        }
    }

    /**
     * Android 17's live clock entry [info] for a pack clock [clock]: the launcher fills its icon shape with the clock's
     * background drawn on black (its own clock's background is opaque), so a pack dial with a clear rim showed black
     * around it. The fill is drawn again here from the background alone, on clear. Android 13 to 16 hold the background
     * as a picture instead (clearFlatBack), black in the same places.
     */
    private static void clearClockBack(Object info, AdaptiveIconDrawable clock, int size) {
        if (info == null) return;
        try {
            Object flat = Ref.get(info, "mFlattenedBackground");
            if (flat instanceof Bitmap) {
                clearFlatBack(info, clock, ((Bitmap) flat).getWidth());
                return;
            }
            if (size <= 0) return;
            Object anim = null;
            for (Class<?> c = info.getClass(); c != null && anim == null; c = c.getSuperclass()) {
                // (Held as the delegate factory it is, by the field's type an interface.)
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType().isPrimitive() || java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object v = f.get(info);
                    if (v != null && v.getClass().getName().endsWith("$ClockAnimationInfo")) {
                        anim = v;
                        break;
                    }
                }
            }
            if (anim == null || !(Ref.get(anim, "shader") instanceof android.graphics.Shader)) return;
            Drawable.ConstantState back = clock.getBackground() == null ? null : clock.getBackground().getConstantState();
            if (back == null) return;
            AdaptiveIconDrawable shaped = new AdaptiveIconDrawable(back.newDrawable(), new ColorDrawable(0));
            shaped.setBounds(0, 0, size, size);
            Bitmap fill = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Drawable b = shaped.getBackground();
            if (b != null) b.draw(new android.graphics.Canvas(fill));
            Ref.set(anim, "shader", new android.graphics.BitmapShader(fill, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP));
        } catch (Throwable t) {
            ModuleMain.log("pack clock background left as the launcher drew it: " + t);
        }
    }

    /**
     * The launcher's stored icon state for app [pkg] plus what HomeTint's config holds for that app (its build, the
     * global settings, the app's own lines: IconStamps), so a change rebuilds only the icons it touches: added with
     * PersistedItemState.withAdditionalValues (Android 17), or after a space to a String state (before; the launcher
     * only compares it with the stored one).
     */
    private static Object withStamp(Object state, String pkg) {
        try {
            if (state instanceof String) {
                watch();
                return state + " " + STATE + LiveConfig.forPackage(pkg);
            }
            Method add = Ref.method(state.getClass(), "withAdditionalValues", String[].class);
            if (add == null) return state;
            watch();
            return add.invoke(state, (Object) new String[]{STATE + LiveConfig.forPackage(pkg)});
        } catch (Throwable t) {
            return state;
        }
    }

    private static void watch() {
        Context ctx = context;
        if (ctx != null) LiveConfig.watchDate(ctx);
        else LiveConfig.ensureWatched();
    }

    /**
     * Android 13 to 16's live clock entry [info]: its background picture, [size] px wide, drawn again from [clock]'s
     * background alone where that isn't opaque (an adaptive icon draws itself on black).
     */
    private static void clearFlatBack(Object info, AdaptiveIconDrawable clock, int size) {
        Drawable.ConstantState back = clock.getBackground() == null ? null : clock.getBackground().getConstantState();
        float offset = Ref.get(info, "boundsOffset") instanceof Float o ? o : 0f;
        int at = Math.round(offset * size);
        int n = size - 2 * at;
        if (back == null || n <= 0) return;
        AdaptiveIconDrawable shaped = new AdaptiveIconDrawable(back.newDrawable(), new ColorDrawable(Color.TRANSPARENT));
        shaped.setBounds(0, 0, n, n);
        Drawable b = shaped.getBackground();
        if (b == null) return;
        Bitmap fill = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        b.draw(new android.graphics.Canvas(fill));
        // (Opaque all over: the launcher's own picture is right, with the icon shape's shadow.)
        boolean opaque = true;
        for (int y = 0; y < 16 && opaque; y++) for (int x = 0; x < 16 && opaque; x++)
            opaque = Color.alpha(fill.getPixel((2 * x + 1) * n / 32, (2 * y + 1) * n / 32)) == 255;
        if (opaque) return;
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        c.translate(at, at);
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new android.graphics.BitmapShader(fill, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP));
        c.drawPath(shaped.getIconMask(), paint);
        Ref.set(info, "mFlattenedBackground", out);
    }

    /** The launcher's application context from its IconProvider (kept for refreshes), or null. */
    private static Context remember(Object provider) {
        Context ctx = (Context) Ref.get(provider, "mContext");
        if (ctx != null && context == null) context = ctx.getApplicationContext();
        return ctx;
    }

    /**
     * The launcher's icon [d] for [ai], or the icon pack chosen in HomeTint's (this launcher reads none): every feature
     * of the format, as PackLayer.full draws it. A colour icon from a library comes first (decorate).
     */
    static Drawable withPack(Context ctx, ActivityInfo ai, Drawable d) {
        if (ctx == null || LiveConfig.colorSet(ai.packageName, ai.name)) return d;
        PackSource p = PackLayer.active(ctx);
        if (p == null) return d;
        Drawable packed = PackLayer.full(ctx, p, new ComponentName(ai.packageName, ai.name), d);
        return packed != null ? packed : d;
    }

    /**
     * [d] (the launcher's icon for [ai]) with HomeTint's glyph as its monochrome layer, or HomeTint's colour icon in
     * its place; [d] itself when HomeTint has nothing for it.
     */
    static Drawable decorate(Context ctx, ActivityInfo ai, Drawable d) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || PackLayer.drawnAsIs(d)) return d;
        // Live icons (clock hands, calendar date) are subclasses: kept, as a launcher draws them itself.
        boolean plain = d.getClass() == AdaptiveIconDrawable.class || d instanceof BitmapDrawable;
        LiveConfig.ColorIcon color = LiveConfig.colorFor(ai.packageName, ai.name);
        // (Decoded for 64 dp, above any launcher icon's size: the drawable is drawn at the launcher's icon size later.)
        Bitmap colorBitmap = color == null ? null
                : color.bitmap(Math.round(64 * ctx.getResources().getDisplayMetrics().density));
        // (A live icon other than an adaptive one has no monochrome layer to give a glyph to.)
        if (!plain && colorBitmap == null && !(d instanceof AdaptiveIconDrawable)) return d;
        Rules rules = LiveConfig.rules();
        // The app's own monochrome layer comes first and it has one, at its own size (no rule, icon size 100 %): that
        // is what the launcher uses anyway, so nothing is resolved (the result would be left unused, below).
        if (colorBitmap == null && d instanceof AdaptiveIconDrawable && !rules.chain.isEmpty()
                && rules.chain.get(0) == Rules.Stage.NATIVE && rules.find(ai.packageName, ai.name) == null
                && rules.scale == 1f && ((AdaptiveIconDrawable) d).getMonochrome() != null) return d;
        LiveConfig.beginIcon();
        // The icon the launcher just loaded serves as the app's icon (a copy: stages set bounds on it).
        Drawable.ConstantState state = d.getConstantState();
        Drawable raw = state != null ? state.newDrawable(ctx.getResources()) : null;
        Resolver.Result r = Resolver.resolve(ctx, new ComponentName(ai.packageName, ai.name), ai, rules, raw, LiveConfig.FILES);
        // The app's own layer is what the launcher uses anyway, unless the icon size changes it.
        Drawable glyph = r.glyph != null && (r.source != Resolver.Source.NATIVE || r.scale != 1f) ? r.glyph : null;
        if (glyph == null && colorBitmap == null) return d;
        Drawable own = d instanceof AdaptiveIconDrawable ? ((AdaptiveIconDrawable) d).getMonochrome() : null;
        Drawable mono = glyph != null ? glyph : own;
        if (colorBitmap != null) {
            // Fill setting (kept as made): a picture on a plate of its own is placed as a cut one, its plate taking the
            // launcher's shape; any other is scaled by its outline, its farthest point at 72 % of the shape's circle.
            boolean plate = color.shaped || LiveConfig.fillShape() && IconRender.isPlate(colorBitmap);
            if (!plate && LiveConfig.fillShape()) {
                float far = IconRender.farRadius(colorBitmap);
                if (far > 0) {
                    // (In the 108 dp layer: the circle's radius is 36 dp, the picture's side W * 36 * 0.72 / far dp.)
                    float side = colorBitmap.getWidth() * 36f * 0.72f / far;
                    float fit = (108f - side) / 2f / 108f;
                    BitmapDrawable whole = new BitmapDrawable(ctx.getResources(), colorBitmap);
                    return new AdaptiveIconDrawable(new ColorDrawable(Color.WHITE), new InsetDrawable(whole, fit), mono);
                }
            }
            Rect c = plate ? ColorLayer.contentOf(colorBitmap) : new Rect(0, 0, colorBitmap.getWidth(), colorBitmap.getHeight());
            Bitmap art = Bitmap.createBitmap(colorBitmap, Math.max(0, c.left), Math.max(0, c.top),
                    Math.min(c.width(), colorBitmap.getWidth() - Math.max(0, c.left)), Math.min(c.height(), colorBitmap.getHeight() - Math.max(0, c.top)));
            BitmapDrawable fg = new BitmapDrawable(ctx.getResources(), art);
            // Cut to the shape: the painted part fills the 72 dp viewport. Kept as made: the whole picture fits in the
            // circle the shapes share. Either way on an opaque plate, so the launcher renders it full bleed in its own
            // shape: white as launchers wrap legacy icons, or, cut, the colour along its edge (IconRender.cutToShape).
            float inset = plate ? OUTSIDE : OUTSIDE + (1 - 2 * OUTSIDE) * (1 - 0.7071f) / 2;
            int back = plate ? IconRender.edgeColor(colorBitmap, c) : Color.WHITE;
            return new AdaptiveIconDrawable(new ColorDrawable(back), new InsetDrawable(fg, inset), mono);
        }
        // (A live icon, a clock's or a calendar's, too: it keeps turning, with the glyph as its monochrome layer.)
        if (d instanceof AdaptiveIconDrawable) {
            glyphs.put(d, mono);
            return d;
        }
        // A legacy (non-adaptive) icon: on a white plate, as launchers wrap them, so it can carry the glyph.
        return new AdaptiveIconDrawable(new ColorDrawable(Color.WHITE), new InsetDrawable(d, OUTSIDE + 0.08f), mono);
    }

    /**
     * After a config change: the icon cache forgets what it holds in memory (on its own thread) and the model reloads,
     * so every icon is looked up again: from the cache's database where its stored state still matches, rebuilt only
     * for the apps whose state the change touched.
     */
    static void refresh() {
        try {
            Context ctx = context != null ? context : StatusReport.application();
            ClassLoader cl = classLoader;
            if (ctx == null || cl == null) return;
            Class<?> cApp = Ref.find("com.android.launcher3.LauncherAppState", cl);
            Object app = appState(cApp, ctx);
            if (app == null) return;
            Object cache = Ref.get(app, "iconCache");
            if (cache == null) cache = Ref.get(app, "mIconCache");
            if (cache == null) cache = Ref.call(app, "getIconCache");
            Object model = Ref.get(app, "model");
            if (model == null) model = Ref.get(app, "mModel");
            if (model == null) model = Ref.call(app, "getModel");
            final Object m = model;
            // (Android 16 and later name them cache and workerHandler, earlier mCache and mWorkerHandler.)
            Object named = Ref.get(cache, "cache");
            final Object memory = named != null ? named : Ref.get(cache, "mCache");
            Object handler = Ref.get(cache, "workerHandler");
            if (handler == null) handler = Ref.get(cache, "mWorkerHandler");
            Handler worker = handler instanceof Handler ? (Handler) handler : null;
            Runnable reload = () -> {
                try {
                    if (memory instanceof Map) ((Map<?, ?>) memory).clear();
                    Method force = Ref.method(m.getClass(), "forceReload", String.class);
                    if (force != null) force.invoke(m, "hometint");
                    else Ref.call(m, "forceReload");
                } catch (Throwable t) {
                    ModuleMain.log("icon refresh failed, changes apply after the launcher restarts: " + t);
                }
            };
            if (worker != null) worker.post(reload);
            else reload.run();
        } catch (Throwable t) {
            ModuleMain.log("icon refresh failed, changes apply after the launcher restarts: " + t);
        }
    }

    /** The launcher's LauncherAppState: INSTANCE.get(context) (newer), or getInstance / getInstanceNoCreate. */
    private static Object appState(Class<?> cApp, Context ctx) throws ReflectiveOperationException {
        if (cApp == null) return null;
        Object holder = null;
        try {
            java.lang.reflect.Field f = cApp.getDeclaredField("INSTANCE");
            f.setAccessible(true);
            holder = f.get(null);
        } catch (NoSuchFieldException ignored) {
            // older launchers
        }
        if (holder != null) {
            Method get = Ref.method(holder.getClass(), "get", Context.class);
            if (get != null) return get.invoke(holder, ctx);
        }
        Method byContext = Ref.method(cApp, "getInstance", Context.class);
        if (byContext != null) return byContext.invoke(null, ctx);
        Method noCreate = Ref.method(cApp, "getInstanceNoCreate");
        return noCreate == null ? null : noCreate.invoke(null);
    }
}
