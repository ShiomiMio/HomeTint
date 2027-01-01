// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import moe.shiomi.hometint.app.Root
import moe.shiomi.hometint.core.Rules
import moe.shiomi.hometint.format.Safe
import org.json.JSONObject
import java.io.File

/**
 * Icons chosen app by app in another launcher, moved over as HomeTint's own per-app settings: Lawnchair's (and Neo
 * Launcher's, its fork's: database NeoLauncher.db, same table) icon overrides and Kvaesitso's custom icons. They keep
 * them in their private database (Room), so it is read through root from a copy
 * in HomeTint's cache; nothing of theirs is changed. What can't be said in HomeTint (calendar icons that change by the
 * day, text icons, another user's apps) is counted as left out.
 *
 * Formats, from the launchers' sources (checked 2026-11):
 * - Lawnchair `databases/preferences`, table `IconOverride(target, packPackageName, drawableName, label, type)`:
 *   target = ComponentKey ("pkg/Activity#user"), type "Normal" or "Calendar" (drawableName + day of month); an empty
 *   pack is the system's icons, where drawableName is the ComponentKey of the app whose icon was picked.
 * - Kvaesitso `databases/room`, table `CustomAttributes(key, type, value)`: key "app://pkg:Activity[:userSerial]",
 *   type "icon", value a JSON object whose "type" says the kind (custom_icon_pack_icon2, custom_icon_pack_icon,
 *   custom_themed_icon, force_themed_icon, default_icon, …).
 */
object LauncherOverrides {
    private const val TAG = "HomeTint"
    private const val MAX_ROWS = 5000
    private const val MAX_DB_BYTES = 64L * 1024 * 1024

    /** How a launcher keeps its overrides: Lawnchair's IconOverride table (Neo Launcher, a fork, has the same), Kvaesitso's. */
    enum class Kind(val database: String) { LAWNCHAIR("preferences"), NEO("NeoLauncher.db"), KVAESITSO("room") }

    /** The launchers read, by package: Lawnchair's builds and Kvaesitso's. */
    private val PACKAGES = linkedMapOf(
        "app.lawnchair" to Kind.LAWNCHAIR,
        "app.lawnchair.play" to Kind.LAWNCHAIR,
        "app.lawnchair.nightly" to Kind.LAWNCHAIR,
        "com.saggitt.omega" to Kind.NEO,
        "com.saggitt.omega.neo" to Kind.NEO,
        "com.saggitt.omega.alpha" to Kind.NEO,
        "de.mm20.launcher2.release" to Kind.KVAESITSO,
        "de.mm20.launcher2.nightly" to Kind.KVAESITSO,
    )

    data class Launcher(val pkg: String, val label: String, val kind: Kind)

    /** What one app's icon was set to. */
    sealed interface Icon {
        /** A drawable of icon pack [pack]. */
        data class Pack(val pack: String, val drawable: String) : Icon

        /** Another app's own icon ([target]: "pkg" or "pkg/Activity"): its Monet layer is borrowed. */
        data class App(val target: String) : Icon

        /** A Monet icon generated from the app's own icon. */
        data object Generated : Icon

        /** The app's own icon, not themed. */
        data object Original : Icon
    }

    /** App [target] ("pkg/Activity") shows [icon]. */
    data class Override(val target: String, val icon: Icon)

    /** The overrides read, and how many rows could not be moved over. */
    data class Read(val overrides: List<Override>, val skipped: Int)

    /** The installed launchers there is something to read from. */
    @WorkerThread
    fun installed(ctx: Context): List<Launcher> = PACKAGES.mapNotNull { (pkg, kind) ->
        runCatching {
            val info = ctx.packageManager.getApplicationInfo(pkg, 0)
            Launcher(pkg, info.loadLabel(ctx.packageManager).toString(), kind)
        }.getOrNull()
    }

    /** The installed launchers not read yet: the home page says they can be moved over until then. */
    @WorkerThread
    fun unread(ctx: Context): List<Launcher> {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return installed(ctx).filter { !p.getBoolean("read:" + it.pkg, false) }
    }

    private const val PREFS = "migrate"

    /** Whether [launcher]'s icons were read once (then it is offered from the libraries page's menu, not as a row). */
    fun isRead(ctx: Context, launcher: Launcher): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("read:" + launcher.pkg, false)

    sealed interface Outcome {
        data class Done(val read: Read) : Outcome
        data object NoRoot : Outcome
        data object Failed : Outcome
    }

    /**
     * Reading and applying a launcher's icons, outside any screen (as Libraries.Task): leaving or rotating the page
     * doesn't lose the outcome or its Undo. One at a time.
     */
    object Job {
        /** The launcher being read. */
        var running by mutableStateOf<String?>(null)
            private set

        /** What reading [launcher] gave ([applied]: null when it couldn't be applied), until the page has said it. */
        class Finished(val launcher: Launcher, val outcome: Outcome, val applied: Applied?)

        var finished by mutableStateOf<Finished?>(null)

        private val main = Handler(Looper.getMainLooper())

        fun start(ctx: Context, launcher: Launcher) {
            if (running != null) return
            running = launcher.pkg
            val app = ctx.applicationContext
            Thread({
                val o = read(app, launcher)
                val applied = (o as? Outcome.Done)?.let { runCatching { apply(app, it.read) }.getOrNull() }
                // (Offered until its icons were read and applied; root refused or a failure is offered again.)
                if (applied != null) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("read:" + launcher.pkg, true) }
                main.post {
                    running = null
                    finished = Finished(launcher, o, applied)
                }
            }, "HomeTintMoveOver").start()
        }
    }

    private val readLock = Any()

    /** Reads [launcher]'s per-app icons (root: its database is private). */
    @WorkerThread
    fun read(ctx: Context, launcher: Launcher): Outcome = synchronized(readLock) { readDatabase(ctx, launcher) }

    private fun readDatabase(ctx: Context, launcher: Launcher): Outcome {
        val pkg = launcher.pkg
        if (PACKAGES[pkg] != launcher.kind) return Outcome.Failed
        val name = launcher.kind.database
        // (A folder of its own for each read.)
        val dir = File(ctx.cacheDir, "overrides-" + System.nanoTime()).apply { mkdirs() }
        // Made here first, so the copies are HomeTint's own files (owner and SELinux label); root only fills them.
        val db = File(dir, "db").apply { createNewFile() }
        val wal = File(dir, "db-wal").apply { createNewFile() }
        try {
            // The launcher's folder as the root shell sees it: the normal path in the global mount namespace, the
            // data mirror where the shell shares an app's namespace (per-app data isolation hides other apps there).
            val user = Process.myUserHandle().hashCode()
            // Links are not followed (the folder is the other app's to arrange), the sizes are those of the files
            // themselves, and no more than the limit is copied whatever they say.
            val script = """
                for d in /data/user/$user/$pkg /data_mirror/data_ce/null/$user/$pkg /data/data/$pkg; do
                  f="${'$'}d/databases/$name"
                  [ -L "${'$'}d/databases" ] && continue
                  [ -f "${'$'}f" ] || continue
                  { [ -L "${'$'}f" ] || [ -L "${'$'}f-wal" ]; } && { echo "link"; exit 0; }
                  s=${'$'}(stat -L -c %s "${'$'}f" 2>/dev/null || echo 0)
                  w=0; [ -f "${'$'}f-wal" ] && w=${'$'}(stat -L -c %s "${'$'}f-wal" 2>/dev/null || echo 0)
                  [ ${'$'}((s + w)) -le $MAX_DB_BYTES ] || { echo "large"; exit 0; }
                  head -c $MAX_DB_BYTES "${'$'}f" > '${db.path}' || exit 3
                  if [ -f "${'$'}f-wal" ]; then head -c $MAX_DB_BYTES "${'$'}f-wal" > '${wal.path}' || exit 3; fi
                  echo "found"; exit 0
                done
                echo "none"
            """.trimIndent()
            val r = Root.run(script, timeoutMs = 30_000)
            val out = r.output ?: return if (r.denied) Outcome.NoRoot else Outcome.Failed
            when (out.lineSequence().firstOrNull()?.trim()) {
                "found" -> Unit
                // No database yet: the launcher was never opened, so nothing was set in it.
                "none" -> return Outcome.Done(Read(emptyList(), 0))
                else -> return Outcome.Failed
            }
            // Opened read-write: it is a copy, and a WAL database needs its index file, which SQLite makes here.
            val read = SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE).use { sql ->
                when (launcher.kind) {
                    Kind.LAWNCHAIR, Kind.NEO -> lawnchair(sql)
                    Kind.KVAESITSO -> kvaesitso(sql)
                }
            }
            return Outcome.Done(read)
        } catch (t: Throwable) {
            Log.w(TAG, "overrides: reading $pkg failed", t)
            return Outcome.Failed
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun lawnchair(sql: SQLiteDatabase): Read {
        val user = Process.myUserHandle().hashCode()
        val out = ArrayList<Override>()
        var skipped = 0
        if (!hasTable(sql, "IconOverride")) return Read(out, 0)
        sql.rawQuery("SELECT target, packPackageName, drawableName, type FROM IconOverride LIMIT $MAX_ROWS", null).use { c ->
            while (c.moveToNext()) {
                val o = Parse.lawnchair(c.getString(0), c.getString(1), c.getString(2), c.getString(3), user)
                if (o != null) out += o else skipped++
            }
        }
        return Read(out, skipped)
    }

    private fun kvaesitso(sql: SQLiteDatabase): Read {
        val out = ArrayList<Override>()
        var skipped = 0
        if (!hasTable(sql, "CustomAttributes")) return Read(out, 0)
        sql.rawQuery("SELECT key, value FROM CustomAttributes WHERE type = 'icon' LIMIT $MAX_ROWS", null).use { c ->
            while (c.moveToNext()) {
                val o = runCatching {
                    val v = JSONObject(c.getString(1) ?: "")
                    Parse.kvaesitso(c.getString(0), v.optString("type")) { k -> if (v.has(k) && !v.isNull(k)) v.optString(k) else null }
                }.getOrNull()
                if (o != null) out += o else skipped++
            }
        }
        return Read(out, skipped)
    }

    private fun hasTable(sql: SQLiteDatabase, name: String): Boolean =
        sql.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(name)).use { it.moveToFirst() }

    /**
     * The rows as their launchers store them, to overrides HomeTint can apply, or null for one it can't (or one
     * malformed: everything in them is checked, they come from another app). No Android types: unit-tested.
     */
    internal object Parse {
        private val DRAWABLE = Regex("^[A-Za-z0-9_.]{1,200}$")

        /** Lawnchair: [target] "pkg/Activity#user" for this [user], from pack [pack] (empty: the system's icons). */
        fun lawnchair(target: String?, pack: String?, drawable: String?, type: String?, user: Int): Override? {
            val app = componentKey(target, user) ?: return null
            // (A calendar icon changes by the day; HomeTint draws one picture.)
            if (type != "Normal") return null
            if (pack.isNullOrEmpty()) return componentKey(drawable, user)?.let { Override(app, Icon.App(it)) }
            if (!Safe.isPackage(pack) || drawable == null || !DRAWABLE.matches(drawable)) return null
            return Override(app, Icon.Pack(pack, drawable))
        }

        /** Kvaesitso: [key] "app://pkg:Activity" (main profile only), icon kind [type], [field] of its JSON. */
        fun kvaesitso(key: String?, type: String?, field: (String) -> String?): Override? {
            val app = appKey(key) ?: return null
            val icon = when (type) {
                "custom_icon_pack_icon2" -> {
                    val pack = field("icon_pack")?.takeIf(Safe::isPackage) ?: return null
                    // "app" and "clock" name one drawable; "calendar" a list, one per day.
                    if (field("icon_type") != "app" && field("icon_type") != "clock") return null
                    val drawable = field("drawable")?.takeIf { DRAWABLE.matches(it) } ?: return null
                    Icon.Pack(pack, drawable)
                }
                // The older form names the pack and the app it was mapped to; the drawable is found in the pack's list.
                "custom_icon_pack_icon" -> {
                    val pack = field("icon_pack")?.takeIf(Safe::isPackage) ?: return null
                    val legacy = field("icon")?.let { Safe.target(it) }
                    val pkg = field("package")?.takeIf(Safe::isPackage)
                    val from = legacy ?: pkg?.let { p -> field("activity")?.let { Safe.target("$p/$it") } ?: p } ?: return null
                    Icon.Pack(pack, LEGACY + from)
                }
                "custom_themed_icon" -> Icon.App(field("icon")?.takeIf(Safe::isPackage) ?: return null)
                "force_themed_icon" -> Icon.Generated
                "default_icon" -> Icon.Original
                else -> return null
            }
            return Override(app, icon)
        }

        /** Marks a Pack drawable still to be found in the pack's appfilter for app "pkg[/Activity]" (Kvaesitso's old form). */
        const val LEGACY = "@app:"

        private fun componentKey(s: String?, user: Int): String? {
            if (s == null) return null
            val hash = s.lastIndexOf('#')
            if (hash >= 0 && s.substring(hash + 1) != user.toString()) return null
            return Safe.target(if (hash >= 0) s.substring(0, hash) else s)?.takeIf { '/' in it }
        }

        private fun appKey(s: String?): String? {
            if (s == null || !s.startsWith("app://")) return null
            val parts = s.removePrefix("app://").split(':')
            // A third part is another profile's serial number.
            if (parts.size != 2) return null
            return Safe.target(parts[0] + "/" + parts[1])
        }
    }

    // ---- applying ---------------------------------------------------------------------------------------------------

    /** The settings an import replaced, for Undo. */
    class Before(val rules: Map<String, AppRule?>, val colors: Map<String, ColorRule?>)

    /** What an import did: [applied] apps set, [skipped] rows left out, and how to undo it. */
    class Applied(val applied: Int, val skipped: Int, val before: Before)

    /**
     * Sets each app's icon from [read]: an icon pack's drawable becomes the app's Monet icon (and, from a colour pack,
     * its colour icon too), another app's icon borrows that app's Monet layer. Rows naming an app, pack or drawable
     * that isn't on this phone are left out.
     */
    @WorkerThread
    fun apply(ctx: Context, read: Read): Applied {
        val apps = Apps.load(ctx)
        val c = Store.config
        val rules = LinkedHashMap<String, AppRule>()
        val colors = LinkedHashMap<String, ColorRule>()
        // (The app of each: its settings may still be under its other name, see withOwn.)
        val entries = HashMap<String, AppEntry>()
        val mono = HashMap<String, Boolean>()
        val items = HashMap<String, List<IconPacks.Item>>()
        var skipped = read.skipped
        for (o in read.overrides) {
            val pkg = o.target.substringBefore('/')
            val entry = apps.firstOrNull { it.activityTarget == o.target }
                // (The launcher may have kept an activity the app has renamed since.)
                ?: apps.filter { it.pkg == pkg }.singleOrNull()
            if (entry == null) {
                skipped++
                continue
            }
            val target = Apps.targetOf(entry)
            entries[target] = entry
            val scale = (c.rules[entry.activityTarget] ?: c.rules[entry.pkg])?.scale ?: 1f
            var set = false
            when (val icon = o.icon) {
                is Icon.Pack -> {
                    val drawable = if (icon.drawable.startsWith(Parse.LEGACY)) {
                        val from = icon.drawable.removePrefix(Parse.LEGACY)
                        val list = items.getOrPut(icon.pack) { runCatching { IconPacks.items(ctx, icon.pack) }.getOrDefault(emptyList()) }
                        list.firstOrNull { IconPacks.matches(it, from.substringBefore('/'), from.substringAfter('/', "").ifEmpty { null }) }?.drawable
                    } else icon.drawable
                    if (drawable != null) {
                        IconPacks.monetRule(ctx, icon.pack, drawable, c.genMode, scale)?.let { rules[target] = it; set = true }
                        val isMono = mono.getOrPut(icon.pack) { IconPacks.meta(ctx, icon.pack)?.mono == true }
                        if (!isMono && set) IconPacks.colorRule(ctx, icon.pack, drawable, ColorShape.KEEP)?.let { colors[target] = it }
                    }
                }
                is Icon.App -> {
                    val from = apps.firstOrNull { it.activityTarget == icon.target }
                        ?: apps.firstOrNull { it.pkg == icon.target.substringBefore('/') }
                    if (from != null && Sources.hasNative(ctx, from)) {
                        rules[target] = AppRule(Rules.Kind.PKG, from.activityTarget, scale = scale)
                        set = true
                    }
                }
                Icon.Generated -> {
                    rules[target] = AppRule(Rules.Kind.GENERATED, scale = scale)
                    set = true
                }
                Icon.Original -> {
                    rules[target] = AppRule(Rules.Kind.NONE, scale = scale)
                    set = true
                }
            }
            if (!set) skipped++
        }
        val touched = rules.keys + colors.keys
        fun names(targets: Set<String>) = targets.flatMap { t -> entries.getValue(t).let { listOf(it.pkg, it.activityTarget) } }
        fun <V : Any> own(all: Map<String, V>, made: Map<String, V>) =
            made.entries.fold(all) { m, (t, v) -> entries.getValue(t).let { withOwn(m, it.pkg, it.activityTarget, t, v) } }
        val before = Before(names(rules.keys).associateWith { c.rules[it] }, names(colors.keys).associateWith { c.colorRules[it] })
        if (touched.isNotEmpty()) {
            Store.keepFilesForUndo()
            Store.update { cfg ->
                cfg.copy(rules = own(cfg.rules, rules), colorRules = own(cfg.colorRules, colors))
            }
        }
        return Applied(touched.size, skipped, before)
    }

    fun undo(before: Before) {
        Store.keepFilesForUndo()
        Store.update { c ->
            c.copy(
                rules = LinkedHashMap(c.rules).apply { before.rules.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } },
                colorRules = LinkedHashMap(c.colorRules).apply { before.colors.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) } },
            )
        }
    }
}
