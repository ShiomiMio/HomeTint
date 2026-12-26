// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Process
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import moe.shiomi.hometint.app.Edition
import moe.shiomi.hometint.app.Root
import moe.shiomi.hometint.core.IconRender
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Colour icons outside the launcher, through ColorOS' own icon files: /data/oplus/uxicons/<package>/ holds the
 * layers its icon loader draws for an app in every process it serves (Settings, the share sheet, notifications…),
 * always cut to the user's icon shape. Written as root, for the apps whose colour icon comes from HomeTint (applied
 * libraries and per-app choices, the same map the launcher gets).
 *
 * Files are the Rectangle style's (the loader requires the foreground): recbg = the image's edge colour, recfg = the
 * image, rec_night = what the loader draws over its own dark plate in dark mode (the library's picture for dark mode,
 * PackExtras.darks, or the image). Other styles' single images (mat, peb, day) are moved aside
 * while ours are there, so those styles fall back to the same layers; Night shadow doesn't (without its own image, nsd,
 * it draws the app's icon), so it gets the image on its plate. A launcher activity with an icon of its own
 * reads "<Activity>_" files (Contacts' dialer: "dialer_"), the app itself the plain names.
 *
 * Nothing of the system's is lost: a file that was there is copied to /data/adb/hometint/uxicons/backup first and put
 * back when HomeTint no longer needs the place; files and folders HomeTint made are deleted. What was done is kept in
 * a manifest plus a journal appended step by step, so an interrupted run is still undone right. ColorOS downloads icons
 * for apps by itself (com.oplus.uxdesign: a package's whole folder replaced or deleted), so each run first compares what
 * is there with the checksums of what HomeTint wrote ([reconcile]): a file that isn't HomeTint's any more is the
 * system's and stays, or goes to the backup anew, and the older copy is dropped. The system's own
 * theme folders (/my_product…) win over these files for preinstalled apps that come with icons there.
 */
object SystemIcons {
    private const val TAG = "HomeTint"
    private const val UX = "/data/oplus/uxicons"
    private const val HOME = "/data/adb/hometint/uxicons"
    private const val CONTACTS = "com.android.contacts"
    private const val SIZE = 432
    private const val PREFS = "system_icons"

    /** An image's picture for dark mode beside its bg.png and fg.png (the run's [script] reads it for rec_night). */
    private const val NIGHT = "night.png"

    /** An image on its plate as one picture, beside them, for the style that takes no layers. */
    private const val FLAT = "flat.png"

    /** The hex digits of a SHA-256 kept in the records: files are told apart by it, nothing is trusted because of it. */
    private const val SUM = 16

    /** How often [syncDaily] looks whether ColorOS replaced files (its own check for new icons runs once a day). */
    private const val CHECK_MS = 24 * 3600_000L

    private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val ACTIVITY = Regex("^[A-Za-z0-9_.$]+$")
    private val NAME = Regex("^[A-Za-z0-9_.$]+\\.png$")

    enum class Problem { NO_ROOT, ART_PLUS_OFF, THEME, STYLE, FAILED }

    /** After the last run: null when it went through and the files are in use. */
    var problem by mutableStateOf<Problem?>(null)
        private set

    /**
     * One place to fill: [prefix] "" (the app) or "<Activity>_", with colour file [file] and its picture for dark
     * mode [dark], when its library has one.
     */
    internal data class Slot(val pkg: String, val prefix: String, val file: String, val dark: String? = null)

    private val exec = Executors.newSingleThreadExecutor { Thread(it, "HomeTintSystemIcons").apply { priority = Thread.MIN_PRIORITY } }
    private val pending = AtomicReference<List<Slot>?>()
    @Volatile private var lastDone: List<Slot>? = null

    /**
     * Brings the files in line with [c] (after a publish): nothing when they already are, and no root at all while
     * the feature is off and nothing of HomeTint's is there. Nothing on a system without such files either: HyperOS'
     * icons go by the same switch (HyperOsIcons).
     */
    fun request(ctx: Context, c: Config) {
        if (SystemThemes.os != SystemThemes.Os.COLOROS) {
            problem = if (c.systemIcons) Problem.FAILED else null
            return
        }
        // (Settings or libraries that can't be read name no icons: the files there stay until they can be again.)
        if (Store.configUnreadable || c.systemIcons && Store.cannotRead()) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!c.systemIcons && !prefs.getBoolean("written", false)) {
            problem = null
            return
        }
        val slots = runCatching { if (c.systemIcons) slots(ctx, c) else emptyList() }.getOrElse {
            Log.w(TAG, "system icons: no slots", it)
            return
        }
        if (slots == lastDone) return
        // (With the feature on, root's own record decides what is undone: "written" is the app's, and its data may have
        // been cleared or restored from a backup while HomeTint's files stayed in place.)
        if (slots.isEmpty() && !c.systemIcons && !prefs.getBoolean("written", false)) {
            problem = null
            lastDone = slots
            return
        }
        pending.set(slots)
        exec.execute {
            val s = pending.getAndSet(null) ?: return@execute
            if (sync(ctx, s)) lastDone = s
        }
    }

    /** Whether files of HomeTint's are in the system's icon folders. */
    internal fun written(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("written", false)

    /**
     * From the background job: the files compared with what is there about once a day, as ColorOS may have downloaded
     * its own icons for an app over them (nothing while the feature is off).
     */
    @WorkerThread
    fun syncDaily(ctx: Context) {
        val c = Store.config
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!Edition.MODULE || !c.systemIcons || !prefs.getBoolean("written", false)) return
        // (A time in the future: the clock was set back since.)
        if (System.currentTimeMillis() - prefs.getLong("checked", 0) in 0 until CHECK_MS) return
        lastDone = null
        request(ctx, c)
        exec.submit { }.get() // (the job ends when the run has)
    }

    // ---- what goes where ------------------------------------------------------------------------------------------

    @WorkerThread
    private fun slots(ctx: Context, c: Config): List<Slot> {
        // target -> "file:shape", or "-" for the system's own icon (the launcher's map, before installed filtering).
        val map = Store.colorMap(c, null)
        if (map.isEmpty()) return emptyList()
        val la = ctx.getSystemService(LauncherApps::class.java)
        val pm = ctx.packageManager
        val user = Process.myUserHandle()
        val out = LinkedHashMap<String, Slot>()
        val decided = HashSet<String>()
        for (pkg in map.keys.mapTo(LinkedHashSet()) { it.substringBefore('/') }) {
            if (!PKG.matches(pkg)) continue
            val appIcon = runCatching { pm.getApplicationInfo(pkg, 0).icon }.getOrNull() ?: continue
            // ("file:shape[:dark]".)
            fun slot(prefix: String, value: String?): Slot? {
                val parts = value?.takeIf { it != "-" }?.split(':') ?: return null
                val file = parts[0].takeIf(Config::isColorId) ?: return null
                return Slot(pkg, prefix, file, parts.getOrNull(2)?.takeIf(Config::isColorId))
            }
            // The loader asks for "<Activity>_" files when the activity's icon isn't the app's.
            for (a in runCatching { la.getActivityList(pkg, user) }.getOrNull().orEmpty()) {
                val name = a.componentName.className
                if (!ACTIVITY.matches(name)) continue
                val res = a.activityInfo.iconResource
                val prefix = if (res == appIcon) "" else if (pkg == CONTACTS) "dialer_" else name + "_"
                val key = "$pkg|$prefix"
                if (!decided.add(key)) continue
                val value = map["$pkg/$name"] ?: map[pkg]
                slot(prefix, value)?.let { out[key] = it }
            }
            // The app itself, where no launcher activity decided it.
            if (decided.add("$pkg|")) slot("", map[pkg])?.let { out["$pkg|"] = it }
        }
        return out.values.toList()
    }

    // ---- the run ----------------------------------------------------------------------------------------------------

    @WorkerThread
    private fun sync(ctx: Context, slots: List<Slot>): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // 1. What HomeTint did so far, and the system's icon settings.
        val read = Root.run(
            $$"""
            [ -d $$UX ] || { echo "noux"; exit 0; }
            echo "cfg=$(settings get system key_ux_icon_config 2>/dev/null)"
            echo "flag=$(getprop persist.sys.themeflag)"
            echo "flag=$(getprop persist.sys.themeflag.0)"
            echo "--manifest--"
            cat $$HOME/manifest 2>/dev/null
            echo "--journal--"
            cat $$HOME/journal 2>/dev/null
            echo "--files--"
            cat $$HOME/manifest $$HOME/journal 2>/dev/null | cut -d'|' -f2 | sort -u | while read -r p; do
              if [ -z "$p" ] || [ ! -d "$$UX/$p" ] || [ -L "$$UX/$p" ]; then continue; fi
              for f in "$$UX/$p"/*.png; do
                if [ -L "$f" ]; then
                  echo "link|$p|${f##*/}"
                elif [ -f "$f" ]; then
                  s=$(sha256sum "$f")
                  echo "${s%% *}|$p|${f##*/}"
                fi
              done
            done
            echo "--end--"
            """.trimIndent(),
            timeoutMs = 60_000,
        )
        val text = read.output ?: run {
            problem = if (read.denied) Problem.NO_ROOT else Problem.FAILED
            return false
        }
        if (text.lineSequence().firstOrNull() == "noux") {
            problem = Problem.FAILED
            return false
        }
        if (text.lineSequence().none { it == "--end--" }) { // (Cut short: nothing is decided on half a record.)
            problem = Problem.FAILED
            return false
        }
        val present = present(text)
        val (tracked, stale) = reconcile(fold(text), present)
        val settingsProblem = settingsProblem(text)

        // 2. The images, once per colour file (and its picture for dark mode: a file has one at most, Store.colorMap).
        val dir = File(ctx.cacheDir, "uxicons").apply { deleteRecursively(); mkdirs() }
        val sources = HashMap<String, File>()
        val nights = HashSet<String>()
        val sums = HashMap<String, String>()
        fun write(f: File, png: ByteArray) {
            f.writeBytes(png)
            sums[f.path] = sum(png)
        }
        for (s in slots.distinctBy { it.file }) {
            val b = Store.color(s.file) ?: continue
            val d = File(dir, s.file).apply { mkdirs() }
            val fg = square(b)
            val bg = IconRender.behind(fg, IconRender.edgeColor(fg))
            write(File(d, "fg.png"), Store.png(fg))
            write(File(d, "bg.png"), Store.png(bg))
            write(File(d, FLAT), Store.png(flat(fg, bg)))
            Store.color(s.dark)?.let { write(File(d, NIGHT), Store.png(square(it))); nights += s.file }
            sources[s.file] = d
        }
        // (A picture for dark mode that can't be read: the image in dark mode too.)
        val ready = slots.filter { it.file in sources }.map { if (it.dark != null && it.file !in nights) it.copy(dark = null) else it }

        // 3. One script: keep the manifest compact, then each step, journalled as it is done.
        val script = script(tracked, ready, stale, present, sums) { sources.getValue(it).path }
        // (Marked before the run: one that stops half-way still gets cleaned up when the feature is turned off.)
        if (ready.isNotEmpty()) prefs.edit(commit = true) { putBoolean("written", true) }
        val r = Root.run(script, timeoutMs = 60_000)
        dir.deleteRecursively()
        if (r.output?.lineSequence()?.any { it == "done" } != true) {
            Log.w(TAG, "system icons: run failed: ${r.problem}")
            problem = if (r.denied) Problem.NO_ROOT else Problem.FAILED
            return false
        }
        prefs.edit {
            putBoolean("written", ready.isNotEmpty() || r.output.contains("warn"))
            putLong("checked", System.currentTimeMillis())
        }
        problem = if (ready.isEmpty()) null else settingsProblem
        // An app given back the system's files: the launcher drew it from ours just before (the publish this run follows
        // came first), and keeps that picture until its icons are rebuilt.
        if (gaveBack(script)) Store.refreshLauncher()
        return true
    }

    /** Whether [script] gives a place back to the system (a call, not the function's definition in [PRELUDE]). */
    internal fun gaveBack(script: String): Boolean = UNDO.containsMatchIn(script)

    private val UNDO = Regex("(?m)^undo_(new|bak|dir) '")

    /**
     * The run's script for [ready] places, given what is [tracked] ([source]: the folder with an image's bg/fg.png;
     * [sums]: those files' checksums), what was but is the system's again ([stale]) and what is there ([present]):
     * a place that holds its file already is left as it is.
     */
    internal fun script(
        tracked: Tracked,
        ready: List<Slot>,
        stale: Tracked = Tracked(LinkedHashMap(), LinkedHashSet()),
        present: Map<String, String> = emptyMap(),
        sums: Map<String, String> = emptyMap(),
        source: (String) -> String,
    ): String {
        val wanted = LinkedHashMap<String, String>() // "pkg|name" -> source file
        val hide = LinkedHashSet<String>()
        for (s in ready) {
            val d = source(s.file)
            wanted["${s.pkg}|${s.prefix}recbg.png"] = "$d/bg.png"
            wanted["${s.pkg}|${s.prefix}recfg.png"] = "$d/fg.png"
            wanted["${s.pkg}|${s.prefix}rec_night.png"] = if (s.dark != null) "$d/$NIGHT" else "$d/fg.png"
            wanted["${s.pkg}|${s.prefix}nsd.png"] = "$d/$FLAT"
            for (other in listOf("mat.png", "peb.png", "day.png")) hide += "${s.pkg}|${s.prefix}$other"
        }
        val script = StringBuilder()
        script.append(PRELUDE)
        script.append("cat > \"\$H/manifest.t\" <<'HT_EOF'\n")
        for (t in listOf(tracked, stale)) for ((k, st) in t.files) {
            script.append("$st|$k${t.sums[k].orEmpty().joinToString("") { "|$it" }}\n")
        }
        tracked.dirs.forEach { script.append("dir|$it\n") }
        script.append("HT_EOF\nmv -f \"\$H/manifest.t\" \"\$H/manifest\"\n: > \"\$J\"\n")
        var steps = 0
        // Places the system took back since: the copy kept of what was there before is out of date.
        for (k in stale.files.keys) {
            val (p, f) = k.split('|')
            script.append("forget '$p' '$f'\n")
        }
        // Undo first: places no longer wanted get the system's file back (or lose ours).
        for ((k, st) in tracked.files) {
            if (k in wanted || k in hide) continue
            val (p, f) = k.split('|')
            script.append(if (st == "new") "undo_new '$p' '$f'\n" else "undo_bak '$p' '$f'\n")
            steps++
        }
        val wantedPkgs = ready.mapTo(LinkedHashSet()) { it.pkg }
        for (p in tracked.dirs) if (p !in wantedPkgs) script.append("undo_dir '$p'\n")
        // Then our files.
        for (p in wantedPkgs) script.append("folder '$p' || continue_pkg '$p'\n")
        for ((k, src) in wanted) {
            val (p, f) = k.split('|')
            if (!NAME.matches(f)) continue
            val sum = sums[src].orEmpty()
            if (sum.isNotEmpty() && k in tracked.files && present[k] == sum) {
                // (Written before checksums were kept: on record from now on, or a later file of the system's would pass for it.)
                if (tracked.sums[k].isNullOrEmpty()) script.append("echo '+sum|$k|$sum' >> \"\$J\"\n")
                continue
            }
            script.append("put '$p' '$f' '$src' '${tracked.files[k].orEmpty()}' '$sum'\n")
            steps++
        }
        for (k in hide) {
            val (p, f) = k.split('|')
            if (NAME.matches(f)) script.append("hide '$p' '$f'\n")
        }
        // (The share sheet keeps its process, and in it the icons it drew.)
        if (steps > 0) script.append("am force-stop com.android.intentresolver >/dev/null 2>&1 || true\n")
        script.append("echo done\n")
        return script.toString()
    }

    /**
     * Shell part. Folders and files take the owner, mode and SELinux label of ColorOS' own (a sibling folder and a
     * file in it); new files are prepared in HomeTint's private folder and renamed into place, so a link someone put
     * in the (world-writable) folder is replaced, never followed.
     */
    private val PRELUDE = $$"""
        set -e
        U=$$UX
        H=$$HOME
        J=$H/journal
        umask 077
        mkdir -p "$H/backup" "$H/tmp"
        chmod 700 /data/adb/hometint "$H" 2>/dev/null || true
        RD=""
        for d in "$U"/*; do
          if [ -d "$d" ] && [ ! -L "$d" ] && [ "$d" != "$U/choose" ]; then RD="$d"; break; fi
        done
        RF=""
        if [ -n "$RD" ]; then
          for f in "$RD"/*.png; do if [ -f "$f" ] && [ ! -L "$f" ]; then RF="$f"; break; fi; done
        fi
        label() { stat -c %C "$1" 2>/dev/null || ls -Zd "$1" | cut -d' ' -f1; }
        same() { # reference target
          chown "$(stat -c %u:%g "$1")" "$2"
          chmod "$(stat -c %a "$1")" "$2"
          chcon "$(label "$1")" "$2" 2>/dev/null || restorecon "$2"
        }
        dattrs() { if [ -n "$RD" ]; then same "$RD" "$1"; else chmod 755 "$1"; restorecon "$1"; fi; }
        fattrs() { if [ -n "$RF" ]; then same "$RF" "$1"; else chmod 644 "$1"; chcon "$(label "$U")" "$1" 2>/dev/null || true; fi; }
        SKIP=" "
        continue_pkg() { SKIP="$SKIP$1 "; echo "warn skip $1"; }
        skipped() { case "$SKIP" in *" $1 "*) return 0;; esac; return 1; }
        folder() { # pkg
          d="$U/$1"
          [ -L "$d" ] && return 1
          if [ ! -d "$d" ]; then
            mkdir "$d" || return 1
            echo "+dir|$1" >> "$J"
            dattrs "$d" || return 1
          fi
          return 0
        }
        keep_attr() { # file -> file.attr: owner, mode and label of what was there (a link has none of its own)
          [ -L "$1" ] && return 0
          echo "$(stat -c '%u:%g %a' "$1") $(label "$1")" > "$2.attr"
        }
        put_attr() { # file attrfile
          [ -f "$2" ] || return 0
          if [ ! -L "$1" ]; then
            read -r o m c < "$2"
            chown "$o" "$1" 2>/dev/null || true
            chmod "$m" "$1" 2>/dev/null || true
            chcon "$c" "$1" 2>/dev/null || true
          fi
          rm -f "$2"
        }
        put() { # pkg name source state sum
          skipped "$1" && return 0
          t="$U/$1/$2"
          if [ -z "$4" ]; then
            if [ -e "$t" ] || [ -L "$t" ]; then
              mkdir -p "$H/backup/$1"
              cp -P "$t" "$H/backup/$1/$2"
              keep_attr "$t" "$H/backup/$1/$2"
              echo "+bak|$1|$2" >> "$J"
            else
              echo "+new|$1|$2" >> "$J"
            fi
          fi
          n="$H/tmp/n.png"
          rm -f "$n"
          cp "$3" "$n"
          fattrs "$n"
          # (Before the file: a run stopped in between leaves the former one, whose checksum is on record too.)
          [ -z "$5" ] || echo "+sum|$1|$2|$5" >> "$J"
          mv -f "$n" "$t"
        }
        hide() { # pkg name
          skipped "$1" && return 0
          t="$U/$1/$2"
          if [ -e "$t" ] || [ -L "$t" ]; then
            mkdir -p "$H/backup/$1"
            keep_attr "$t" "$H/backup/$1/$2"
            # (Before the move: a file still there next time is the system's, and hidden then.)
            echo "+hid|$1|$2" >> "$J"
            mv -f "$t" "$H/backup/$1/$2"
          fi
        }
        forget() { # pkg name
          rm -f "$H/backup/$1/$2" "$H/backup/$1/$2.attr"
          echo "-|$1|$2" >> "$J"
        }
        undo_new() { rm -f "$U/$1/$2" 2>/dev/null || echo "warn rm $1/$2"; echo "-|$1|$2" >> "$J"; }
        undo_bak() {
          b="$H/backup/$1/$2"
          t="$U/$1/$2"
          if [ -e "$b" ] || [ -L "$b" ]; then
            if mv -f "$b" "$t" 2>/dev/null; then put_attr "$t" "$b.attr"; else echo "warn restore $1/$2"; fi
          else
            rm -f "$t" 2>/dev/null || true
          fi
          rm -f "$b.attr"
          echo "-|$1|$2" >> "$J"
        }
        undo_dir() { [ -L "$U/$1" ] || rmdir "$U/$1" 2>/dev/null || true; echo "-dir|$1" >> "$J"; }

    """.trimIndent() + "\n"

    // ---- manifest -----------------------------------------------------------------------------------------------------

    /**
     * What HomeTint has in the system's folders: "pkg|name" -> new/bak/hid, and the folders it made; [sums]: the
     * checksums of what it wrote in a place (none from versions before 1.1.0-beta.4).
     */
    internal class Tracked(
        val files: LinkedHashMap<String, String>,
        val dirs: LinkedHashSet<String>,
        val sums: Map<String, Set<String>> = emptyMap(),
    )

    /** What is in the tracked folders now (the read step's last part): "pkg|name" -> checksum, or "link". */
    internal fun present(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (line in text.lineSequence().dropWhile { it != "--files--" }.drop(1)) {
            val parts = line.split('|')
            if (parts.size == 3) out["${parts[1]}|${parts[2]}"] = parts[0].take(SUM)
        }
        return out
    }

    /**
     * [t] split into what still is as HomeTint left it, and what the system took back since (it replaced or deleted a
     * package's folder, or a file in it): a file of HomeTint's that is gone or holds something else, a hidden one that
     * is there again, and every hidden one of a package none of whose files are HomeTint's any more. A file written
     * before checksums were kept counts as HomeTint's while it is there.
     */
    internal fun reconcile(t: Tracked, present: Map<String, String>): Pair<Tracked, Tracked> {
        fun ours(k: String): Boolean {
            val now = present[k] ?: return false
            val sums = t.sums[k].orEmpty()
            return sums.isEmpty() || now in sums
        }
        val kept = LinkedHashMap<String, String>()
        val stale = LinkedHashMap<String, String>()
        for ((_, entries) in t.files.entries.groupBy { it.key.substringBefore('|') }) {
            val written = entries.filter { it.value != "hid" }
            val replaced = written.isNotEmpty() && written.none { ours(it.key) }
            for ((k, st) in entries) {
                val still = if (st == "hid") !replaced && k !in present else ours(k)
                (if (still) kept else stale)[k] = st
            }
        }
        // (What is there is known now: only that checksum is carried on.)
        val sums = kept.keys.filter { !t.sums[it].isNullOrEmpty() }.associateWith { setOf(present.getValue(it)) }
        return Tracked(kept, t.dirs, sums) to Tracked(stale, LinkedHashSet(), t.sums)
    }

    private fun sum(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(SUM)

    /** The manifest with the journal of the last run applied (the first record of a place says what was there). */
    internal fun fold(text: String): Tracked {
        val files = LinkedHashMap<String, String>()
        val dirs = LinkedHashSet<String>()
        val sums = HashMap<String, MutableSet<String>>()
        var section = ""
        fun valid(p: String, f: String?) = PKG.matches(p) && (f == null || NAME.matches(f))
        for (line in text.lineSequence()) {
            if (line.startsWith("--")) {
                section = line
                continue
            }
            val parts = line.trim().split('|')
            when (section) {
                "--manifest--" -> when {
                    parts.size == 2 && parts[0] == "dir" && valid(parts[1], null) -> dirs += parts[1]
                    parts.size >= 3 && parts[0] in STATES && valid(parts[1], parts[2]) -> {
                        val k = "${parts[1]}|${parts[2]}"
                        files.putIfAbsent(k, parts[0])
                        parts.drop(3).filter(SHORT::matches).forEach { sums.getOrPut(k) { LinkedHashSet() } += it }
                    }
                }
                "--journal--" -> when {
                    parts.size == 2 && parts[0] == "+dir" && valid(parts[1], null) -> dirs += parts[1]
                    parts.size == 2 && parts[0] == "-dir" -> dirs -= parts[1]
                    parts.size == 3 && parts[0] == "-" -> "${parts[1]}|${parts[2]}".let { files -= it; sums -= it }
                    parts.size == 4 && parts[0] == "+sum" && valid(parts[1], parts[2]) && SHORT.matches(parts[3]) ->
                        sums.getOrPut("${parts[1]}|${parts[2]}") { LinkedHashSet() } += parts[3]
                    parts.size == 3 && parts[0].removePrefix("+") in STATES && valid(parts[1], parts[2]) ->
                        files.putIfAbsent("${parts[1]}|${parts[2]}", parts[0].removePrefix("+"))
                }
            }
        }
        return Tracked(files, dirs, sums)
    }

    private val STATES = setOf("new", "bak", "hid")
    private val SHORT = Regex("^[0-9a-f]{$SUM}$")

    /**
     * Why the files would be ignored (decoded as ColorOS' parser does): ART+ off, the icon-pack theme (4–7 = 5), the
     * custom style (3: it tints an app's one-colour image), or a third-party theme (theme flag 0x10).
     */
    internal fun settingsProblem(text: String): Problem? {
        val cfg = text.lineSequence().firstOrNull { it.startsWith("cfg=") }?.removePrefix("cfg=")?.trim()?.toLongOrNull()
        val flags = text.lineSequence().filter { it.startsWith("flag=") }.mapNotNull { it.removePrefix("flag=").trim().toLongOrNull() }
        if (flags.any { it and 0x10L != 0L }) return Problem.THEME
        if (cfg == null) return null
        if ((cfg shr 4) and 0xF == 5L) return Problem.THEME
        if ((cfg shr 4) and 0xF == 3L) return Problem.STYLE
        if ((cfg shr 8) and 0x3 != 1L) return Problem.ART_PLUS_OFF
        return null
    }

    // ---- images -----------------------------------------------------------------------------------------------------

    /**
     * The image's opaque part on a square canvas of at most [SIZE] px: ColorOS stretches the layers over the icon and
     * cuts them to its shape, so transparent margins would only show as the plate colour around a smaller image (the
     * launcher cuts colour icons the same way, IconRender.cutToShape).
     */
    private fun square(b: Bitmap): Bitmap {
        val src = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        val content = IconRender.opaqueSquare(src)
        val side = minOf(SIZE, content.width())
        val out = createBitmap(side, side)
        Canvas(out).drawBitmap(src, content, Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** [b] on its plate [behind]: the picture a style without layers shows. */
    private fun flat(b: Bitmap, behind: Bitmap): Bitmap =
        createBitmap(b.width, b.height).also { Canvas(it).apply { drawBitmap(behind, 0f, 0f, null); drawBitmap(b, 0f, 0f, null) } }
}
