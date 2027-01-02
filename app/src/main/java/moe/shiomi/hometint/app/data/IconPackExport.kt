// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import moe.shiomi.hometint.apk.ResConfig
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.OtherMakers
import moe.shiomi.hometint.format.Safe
import java.util.concurrent.CancellationException
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Calendar
import javax.security.auth.x500.X500Principal
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONArray
import org.json.JSONObject

/**
 * Icon packs made from HomeTint's icons: a small app of their own (an ADW / Nova icon pack), which launchers that use
 * icon packs (Lawnchair, Nova and many others) apply on any phone, without root or LSPosed.
 *
 * A pack holds, for each app on this phone, what HomeTint shows for it: its Monet icon as an adaptive icon in the
 * system's theme colours (resource references, so the launcher's next icon load follows the wallpaper and dark mode)
 * with the glyph as its monochrome layer, or its colour icon. It is HomeTint's template (iconpack/: one Material 3
 * Expressive dialog whose switch hides the pack's launcher entry) with its own manifest, the template's resource table
 * renamed to the pack's package plus the icons and icon map, signed with a key kept in this phone's Android Keystore, and
 * installed with the system installer (the first time the user confirms; later versions update it). A pack is a
 * snapshot: after its icons change, or an app is installed that it would have an icon for and hasn't, it is made again
 * ([match]).
 */
object IconPackExport {
    /** Every exported pack's package starts with this ("…iconpack.p" + random hex). */
    const val PACKAGE_PREFIX = "moe.shiomi.hometint.iconpack."
    internal const val TAG = "HomeTint"
    /** The template's APK (iconpack/): its code and resources go into every pack. */
    internal const val TEMPLATE = "iconpack/template.apk"
    internal const val THEME = "Theme.HomeTintPack"
    internal const val PAGE_THEME = "Theme.HomeTintPackPage"
    /** The pack's page (iconpack/), and the dialog it opens instead when it was made without one. */
    const val ACTIVITY = "moe.shiomi.hometint.iconpack.PackActivity"
    const val DIALOG_ACTIVITY = "moe.shiomi.hometint.iconpack.PackDialogActivity"
    internal const val MIN_SDK = 31

    /**
     * The languages a pack's name and description can be given in besides its own (BCP 47, language or language-region),
     * written as the pack's resources for that locale: launchers show the name in the phone's language.
     */
    val LANGUAGES = listOf(
        "en", "zh-CN", "zh-TW", "zh-HK", "ja", "ko", "de", "es", "fr", "it", "nl", "pl", "pt-BR", "ru", "uk", "tr", "ar",
        "hi", "th", "vi", "id",
    )

    /** A pack's name and description in one more language (either may be empty: the pack's own is shown then). */
    data class Text(val name: String, val description: String)

    /** The resource configuration for [tag]: Android looks resources up with the old ISO codes (in = Indonesian). */
    internal fun configOf(tag: String): ResConfig {
        val parts = tag.split('-')
        val language = when (parts[0]) { "id" -> "in"; "he" -> "iw"; "yi" -> "ji"; else -> parts[0] }
        return ResConfig(language, parts.getOrElse(1) { "" })
    }

    /** What a pack holds for an app: its Monet icon (its colour icon where it has none), or its colour icon only. */
    enum class Style(val id: String) {
        MONET("monet"), COLOR("color");

        companion object {
            fun of(s: String?) = entries.firstOrNull { it.id == s } ?: MONET
        }
    }

    /**
     * Which apps' icons a pack has: every one its libraries have one for, those but for the system apps of other
     * makers' phones ([OtherMakers]), or only those on this phone.
     */
    enum class Range(val id: String) {
        ALL("all"), USABLE("usable"), INSTALLED("installed");

        /** Whether a pack has the icons for package [pkg], which isn't on this phone. */
        fun has(pkg: String): Boolean = when (this) {
            ALL -> true
            USABLE -> !OtherMakers.only(pkg, SystemThemes.makers)
            INSTALLED -> false
        }

        companion object {
            fun of(s: String?) = entries.firstOrNull { it.id == s } ?: ALL
        }
    }

    /** A pack made here; [stamp] says what it was made from, to notice when it no longer matches ([match]). */
    data class Record(
        val pkg: String,
        val name: String,
        val versionCode: Long,
        val style: Style,
        val hidden: Boolean,
        val icons: Int,
        val stamp: String,
        val at: Long,
        /** Made again by itself when HomeTint's icons change (see [startAuto]). */
        val auto: Boolean = true,
        /** Shown on the pack's page (with [about]): who made it and what it is. */
        val author: String = "",
        val description: String = "",
        val homepage: String? = null,
        /** The pack opens its page ([preview]: the icons, [about]: author and such, [guide]: how to use it), else a dialog. */
        val page: Boolean = true,
        val preview: Boolean = true,
        val about: Boolean = true,
        val guide: Boolean = true,
        /** Name and description in other languages (tag from [LANGUAGES] -> text). */
        val translations: Map<String, Text> = emptyMap(),
        /** Where icon requests go (an e-mail address); null: the pack takes none. */
        val request: String? = null,
        /** Ways to support the author, shown on the pack's page (none: no such row). */
        val support: List<PackSupport.Entry> = emptyList(),
        /** The version name the author gives it ("1.2.0"); null: its version code. */
        val versionName: String? = null,
        /** SHA-256 of the certificate it is signed with (PackKeys); null: this phone's key (packs from before). */
        val signer: String? = null,
        /** Apps on this phone it had no icon for when it was made (their launcher entries). */
        val missing: Int = 0,
        /**
         * The icon library it is made of (its id here), alone: none of HomeTint's other settings, whether the library is
         * applied or not (LibraryPacks). Null: HomeTint's icons as they are.
         */
        val library: String? = null,
        /** The highest version saved to a file here without installing it (Task.save); what is made later is numbered above it. */
        val savedVersion: Long = 0,
        /** How to reach the author, shown on the pack's page (none: no such group). */
        val contacts: List<Contacts.Entry> = emptyList(),
        /** The shape OriginOS cuts its icons to (PackShape). */
        val shape: PackShape = PackShape.SYSTEM,
        /** Its colour icons are cut to [shape] themselves, for every launcher (PackLook). */
        val cut: Boolean = false,
        /** The size of its icons, beside HomeTint's own setting for Monet icons (1: as they are). */
        val size: Float = 1f,
        /** Which apps' icons it has. */
        val range: Range = Range.ALL,
        /** The colours of its Monet icons (PackColors); null: the wallpaper's. */
        val tint: Int? = null,
        /** Its first install was cancelled or refused: kept with what was typed for it, to install or edit. */
        val neverInstalled: Boolean = false,
        /**
         * Android's developer verification blocks the key it is signed with: each new version would be refused too, so it
         * isn't made again by itself, only when asked for.
         */
        val refused: Boolean = false,
        /** Of a pack just made: what it holds for the apps here. (Kept beside the records, by version: PackState.) */
        internal val state: PackState? = null,
    )

    // ---- records -----------------------------------------------------------------------------------------------

    private fun file(ctx: Context) = File(ctx.filesDir, "icon_packs.json")

    /** Bumped whenever the records change (Compose reads it to count packs again). */
    val recordsTick = mutableIntStateOf(0)

    /**
     * The records file is there but can't be read (nor its previous copy): no pack is listed, and nothing is saved over
     * it (making, installing or forgetting a pack fails) so the packs' records aren't lost. Compose reads it.
     */
    var recordsUnreadable by mutableStateOf(false)
        private set

    /** The records file's content ({} when there is none yet), or null when it can't be read. */
    private fun load(ctx: Context): JSONObject? {
        val r = Durable.read(file(ctx)) { JSONObject(String(it, Charsets.UTF_8)) }
        val bad = r is Durable.Read.Unreadable
        if (recordsUnreadable != bad) recordsUnreadable = bad
        return when (r) {
            is Durable.Read.Ok -> r.value
            Durable.Read.Missing -> JSONObject()
            Durable.Read.Unreadable -> null
        }
    }

    /** The packs made here, as installed (or never installed: [Record.neverInstalled]). */
    @Synchronized
    fun records(ctx: Context): List<Record> = read(ctx, "packs")

    /** Packs made but not installed yet (the system is installing them or waits for the user). */
    @Synchronized
    fun pending(ctx: Context): List<Record> = read(ctx, "pending")

    private fun read(ctx: Context, key: String): List<Record> = runCatching {
        val a = load(ctx)?.optJSONArray(key) ?: return emptyList()
        (0 until minOf(a.length(), 50)).mapNotNull { i -> a.optJSONObject(i)?.let { record(ctx, it) } }
    }.getOrElse { emptyList() }

    /** The record [o] is ([json]), everything in it checked again; null when it names no pack. */
    internal fun record(ctx: Context, o: JSONObject): Record? {
        val pkg = o.optString("pkg").takeIf(PackNames::valid) ?: return null
        return Record(pkg, Safe.text(o.optString("name"), LibraryRef.NAME_MAX).ifEmpty { pkg }, o.optLong("vc").coerceAtLeast(1),
            Style.of(o.optString("style")), o.optBoolean("hidden", true), o.optInt("icons").coerceAtLeast(0),
            o.optString("stamp"), o.optLong("at"), o.optBoolean("auto", true),
            Safe.text(o.optString("author"), LibraryRef.AUTHOR_MAX), Safe.text(o.optString("desc"), LibraryRef.DESCRIPTION_MAX, multiline = true),
            Safe.https(o.optString("home")), o.optBoolean("page", true), o.optBoolean("preview", true), o.optBoolean("about", true),
            o.optBoolean("guide", true), translations(o.optJSONObject("tr")),
            PackSupport.email(o.optString("req").ifEmpty { null }), support(ctx, o.optJSONArray("sup")),
            PackNames.version(o.optString("vn").ifEmpty { null }), o.optString("sg").takeIf(PackKeys::isFingerprint),
            o.optInt("miss").coerceAtLeast(0), o.optString("lib").takeIf(Config::isLibraryId), o.optLong("svc").coerceAtLeast(0),
            contacts(o.optJSONArray("con")),
            // (Records from before each pack had its own: the shape then chosen for every pack in Settings.)
            if (o.has("shape")) PackShape.of(o.optString("shape")) else Store.config.packShape,
            o.optBoolean("cut"), moe.shiomi.hometint.core.Rules.clampScale(o.optDouble("size", 1.0).toFloat()),
            Range.of(o.optString("range")), if (o.has("tint")) PackColors.clean(o.optInt("tint", Int.MIN_VALUE)) else null,
            o.optBoolean("new"), o.optBoolean("refused"))
    }

    /** Stored support entries, each checked again (a payment code only while its image is here). */
    private fun support(ctx: Context, a: JSONArray?): List<PackSupport.Entry> {
        if (a == null) return emptyList()
        // (Each checked first, then the first few kept: a bad entry takes no place; the work is bounded either way.)
        return (0 until minOf(a.length(), 64)).mapNotNull { i ->
            val e = a.optJSONObject(i) ?: return@mapNotNull null
            val kind = PackSupport.Kind.of(e.optString("k")) ?: return@mapNotNull null
            PackSupport.clean(ctx, PackSupport.Entry(kind, e.optString("l"), e.optString("v")))
        }.take(PackSupport.MAX_ENTRIES)
    }

    /** Stored contacts, each checked again. */
    private fun contacts(a: JSONArray?): List<Contacts.Entry> {
        if (a == null) return emptyList()
        return (0 until minOf(a.length(), 64)).mapNotNull { i ->
            a.optJSONObject(i)?.let { Contacts.entry(it.optString("k"), it.optString("l"), it.optString("v")) }
        }.take(Contacts.MAX_ENTRIES)
    }

    /** Stored translations, only of the offered languages and within the usual lengths. */
    private fun translations(o: JSONObject?): Map<String, Text> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, Text>()
        for (tag in LANGUAGES) {
            val t = o.optJSONObject(tag) ?: continue
            val text = Text(Safe.text(t.optString("name"), LibraryRef.NAME_MAX),
                Safe.text(t.optString("desc"), LibraryRef.DESCRIPTION_MAX, multiline = true))
            if (text.name.isNotEmpty() || text.description.isNotEmpty()) out[tag] = text
        }
        return out
    }

    /** [r] as it is saved ([record] reads it back). */
    internal fun json(r: Record): JSONObject = JSONObject().put("pkg", r.pkg).put("name", r.name).put("vc", r.versionCode).put("style", r.style.id)
        .put("hidden", r.hidden).put("icons", r.icons).put("stamp", r.stamp).put("at", r.at).put("auto", r.auto)
        .put("author", r.author).put("desc", r.description).put("page", r.page).put("preview", r.preview)
        .put("about", r.about).put("guide", r.guide).put("miss", r.missing).apply {
            r.homepage?.let { h -> put("home", h) }
            if (r.translations.isNotEmpty()) put("tr", JSONObject().apply {
                r.translations.forEach { (tag, t) -> put(tag, JSONObject().put("name", t.name).put("desc", t.description)) }
            })
            r.request?.let { e -> put("req", e) }
            r.versionName?.let { v -> put("vn", v) }
            r.signer?.let { f -> put("sg", f) }
            r.library?.let { l -> put("lib", l) }
            if (r.savedVersion > 0) put("svc", r.savedVersion)
            put("shape", r.shape.id)
            if (r.cut) put("cut", true)
            if (r.size != 1f) put("size", r.size.toDouble())
            if (r.range != Range.ALL) put("range", r.range.id)
            r.tint?.let { put("tint", it) }
            if (r.neverInstalled) put("new", true)
            if (r.refused) put("refused", true)
            if (r.support.isNotEmpty()) put("sup", JSONArray().apply {
                r.support.forEach { s -> put(JSONObject().put("k", s.kind.id).put("l", s.label).put("v", s.value)) }
            })
            if (r.contacts.isNotEmpty()) put("con", JSONArray().apply {
                r.contacts.forEach { c -> put(JSONObject().put("k", c.kind.id).put("l", c.label).put("v", c.value)) }
            })
        }

    /** Saves the records; throws when that fails, or when the file there can't be read (its records would be lost). */
    @Synchronized
    private fun save(ctx: Context, packs: List<Record>, pending: List<Record>) {
        // (The lists were read as empty then: written, they would take every record with them.)
        if (load(ctx) == null) throw IOException("icon pack records can't be read")
        fun json(list: List<Record>) = JSONArray().apply { list.forEach { put(json(it)) } }
        Durable.writeKeepingPrevious(file(ctx), JSONObject().put("packs", json(packs)).put("pending", json(pending)).toString().toByteArray())
        Drafts.prune(ctx, packs + pending)
        // (Payment codes no pack shows any more, nor one still to be made or a draft has.)
        PackSupport.prune(ctx, (packs + pending + Task.drafts.toMap().values).flatMap { it.support }.filter { it.kind == PackSupport.Kind.CODE }
            .mapTo(HashSet()) { it.value } + Drafts.codes(ctx))
        PackState.prune(ctx, packs + pending)
        // (The job ends itself while no pack updates by itself: PackRefreshJob.)
        autos = (packs + pending).any { it.auto }
        if (autos) PackRefreshJob.schedule(ctx)
        main.post { recordsTick.intValue++ }
    }

    /** Pack [r] is being installed: kept aside, so a cancelled or failed install leaves its record as it was. */
    @Synchronized
    internal fun savePending(ctx: Context, r: Record) {
        r.state?.let { PackState.write(ctx, r, known(ctx, r, it)) }
        save(ctx, records(ctx), pending(ctx).filter { it.pkg != r.pkg } + r)
    }

    /**
     * [state] of [r], about to be installed, as far as the home app will know it. vivo's framework goes on with the version
     * of the pack it has read, and nothing says to choose the pack again when no icon of an app here changed: an app that
     * version has no icon for, or another one, stays new to the pack, so it is made again and that is said.
     */
    private fun known(ctx: Context, r: Record, state: PackState): PackState {
        val stays = moe.shiomi.hometint.app.Launchers.run { home(ctx) == VIVO && keepsOldPack(ctx, r.pkg, applied = false) }
        if (!stays || state.others.isEmpty()) return state
        val before = records(ctx).firstOrNull { it.pkg == r.pkg }?.let { PackState.read(ctx, it) }
        return if (before == null || PackState.iconsChanged(before, state)) state else state.knownFrom(before)
    }

    /**
     * Keeps [r], about to be made for the first time, as a pack not installed yet ([Record.neverInstalled]): what was typed
     * for it is nowhere else, should HomeTint end or the pack not come out. True when it had no record, so a cancelled one
     * is forgotten again.
     */
    @Synchronized
    internal fun keepNew(ctx: Context, r: Record): Boolean {
        if ((records(ctx) + pending(ctx)).any { it.pkg == r.pkg } || installed(ctx, r.pkg) != null) return false
        return saving { save(ctx, records(ctx) + r.copy(neverInstalled = true), pending(ctx)) }
    }

    /**
     * Whether the pending version of pack [pkg] is installed, whatever the installer answered: a maker's own installer may
     * put it in place and call HomeTint's session given up.
     */
    @WorkerThread
    internal fun arrived(ctx: Context, pkg: String): Boolean {
        val p = pending(ctx).firstOrNull { it.pkg == pkg } ?: return false
        return installed(ctx, pkg)?.let { it.ours && it.versionCode == p.versionCode } == true
    }

    /** Pack [pkg] was installed: its pending record becomes its record. False when that couldn't be saved. */
    @Synchronized
    fun commitPending(ctx: Context, pkg: String): Boolean = saving {
        val p = pending(ctx).firstOrNull { it.pkg == pkg }?.copy(neverInstalled = false, refused = false) ?: return@saving
        // (In its place in the list: rows don't move when a pack is updated.)
        val records = records(ctx)
        val next = if (records.any { it.pkg == pkg }) records.map { if (it.pkg == pkg) p else it } else records + p
        save(ctx, next, pending(ctx).filter { it.pkg != pkg })
        tried.remove(pkg)
    }

    /**
     * Pack [pkg] wasn't installed: its record stays as it was. One never installed before keeps the pending one as its
     * record ([Record.neverInstalled]): what was typed for it is nowhere else. [refused]: see [Record.refused]. False when
     * that couldn't be saved.
     */
    @Synchronized
    fun dropPending(ctx: Context, pkg: String, refused: Boolean = false): Boolean = saving {
        val records = records(ctx)
        val p = pending(ctx).firstOrNull { it.pkg == pkg }?.copy(neverInstalled = true)
        val next = when {
            p == null -> records
            records.none { it.pkg == pkg } -> records + p
            else -> records.map { if (it.pkg == pkg && it.neverInstalled) p else it }
        }
        save(ctx, next.map { if (refused && it.pkg == pkg) it.copy(refused = true) else it }, pending(ctx).filter { it.pkg != pkg })
    }

    /** Whether the pending version of pack [pkg], installed now, changes an icon of an app here (PackState.iconsChanged). */
    @Synchronized
    internal fun iconsChanged(ctx: Context, pkg: String): Boolean {
        // (Installed again after it was removed: its icons were gone meanwhile.)
        val now = runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.getOrNull()
        if (now != null && now.firstInstallTime == now.lastUpdateTime) return true
        fun state(list: List<Record>) = list.firstOrNull { it.pkg == pkg }?.let { stateOf(ctx, it) }
        return PackState.iconsChanged(state(records(ctx)), state(pending(ctx)))
    }

    /** Version [vc] of pack [pkg] was saved to a file: later versions are numbered above it. False when that couldn't be saved. */
    @Synchronized
    fun noteSaved(ctx: Context, pkg: String, vc: Long): Boolean = saving {
        fun raise(list: List<Record>) = list.map { if (it.pkg == pkg && it.savedVersion < vc) it.copy(savedVersion = vc) else it }
        save(ctx, raise(records(ctx)), raise(pending(ctx)))
    }

    /** The highest version of pack [pkg] saved to a file here; 0: none. */
    @Synchronized
    internal fun savedVersion(ctx: Context, pkg: String): Long =
        (records(ctx) + pending(ctx)).filter { it.pkg == pkg }.maxOfOrNull { it.savedVersion } ?: 0

    /** Keeps [r] (PackAdoption) as the record of an installed pack that has none; throws when it can't be saved. */
    @Synchronized
    internal fun adopt(ctx: Context, r: Record) {
        if (records(ctx).none { it.pkg == r.pkg }) save(ctx, records(ctx) + r, pending(ctx))
    }

    /** False when that couldn't be saved. */
    @Synchronized
    fun forget(ctx: Context, pkg: String): Boolean =
        saving { save(ctx, records(ctx).filter { it.pkg != pkg }, pending(ctx).filter { it.pkg != pkg }) }

    /** [block] (which saves the records), never throwing: false when it failed (logged). */
    private inline fun saving(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (t: Throwable) {
        Log.w(TAG, "icon pack records not saved", t)
        false
    }

    fun newPackage(): String = PACKAGE_PREFIX + "p" + ByteArray(4).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    // ---- state --------------------------------------------------------------------------------------------------

    /** The pack being made (its package) and how many icons are done; null when idle. */
    object Task {
        var running by mutableStateOf<String?>(null)
            private set
        var progress by mutableIntStateOf(0)
            private set

        /** How many icons there are to look at (0: not known yet). */
        var total by mutableIntStateOf(0)
            private set

        /** The pack being made is given up (see [cancel]). */
        @Volatile
        private var cancelled = false

        /** Packs being made by themselves: what goes wrong with them is said on the start page (Failures). */
        val byItself: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Gives up the pack being made: nothing of it is kept, the version installed stays. */
        fun cancel() {
            if (running != null) cancelled = true
        }

        private fun begin(pkg: String) {
            running = pkg
            progress = 0
            total = 0
            cancelled = false
            states[pkg] = State.Building
        }

        /** [IconPackBuild]'s progress; ends the build once it is [cancelled]. */
        private fun step(n: Int, all: Int) {
            if (cancelled) throw CancellationException()
            main.post {
                progress = n
                total = all
            }
        }

        /** Package -> how its last make-and-install went (shown on its row until the page is left). */
        val states = mutableStateMapOf<String, State>()

        /**
         * New packs being made, before they have a record or a pending one: their row meanwhile (the page lists only
         * packs it has a record of). Left when the pack is pending, or when making it failed.
         */
        val drafts = mutableStateMapOf<String, Record>()

        /**
         * Sessions of new packs given up at start ([startAuto]): their "aborted" isn't the user's, so their pending records
         * stay, and the icon pack page makes them again when it is in front ([orphans]).
         */
        val interrupted: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /**
         * New packs whose install an earlier run of HomeTint left unfinished: pending, and nothing here works on them. One
         * that was installed after all (HomeTint was gone when the system answered) only gets its record.
         */
        @WorkerThread
        fun orphans(ctx: Context): List<Record> {
            val made = records(ctx).filter { !it.neverInstalled }.map { it.pkg }.toSet()
            return pending(ctx).filter { it.pkg !in made }.filterNot { p -> arrived(ctx, p.pkg) && commitPending(ctx, p.pkg) }
        }

        /**
         * A pack that couldn't be made or installed when asked for, until a page has said it. [row]: the list of packs has
         * a row for it, which says it there. [autoBlocker]: Samsung's Auto Blocker stopped the install
         * (Launchers.autoBlocked).
         */
        class Failure(val pkg: String, val why: String, val row: Boolean, val autoBlocker: Boolean = false)

        /** See [Failure]. */
        var failed by mutableStateOf<Failure?>(null)

        /** Packs asked to be made while another was (main thread): each waits once, see [export]. */
        private val waiting = HashSet<String>()
        private val queued = HashMap<String, Record>()

        private val main = Handler(Looper.getMainLooper())

        /**
         * Makes pack [r] (a new one, or the next version of one) and installs it. [auto]: by itself, see [byItself].
         * [ended]: told on the main thread, once it is made or not, whether a record holds what was typed for it. Returns
         * whether it is being made or waits its turn: one to be made by itself doesn't wait.
         */
        fun export(ctx: Context, r: Record, auto: Boolean = false, ended: (Boolean) -> Unit = {}): Boolean {
            val app = ctx.applicationContext
            // (By itself: looked at again once that one is made, which may have been this pack, asked for.)
            if (auto && (running != null || r.pkg in waiting || busy(r.pkg))) {
                scheduleAuto()
                return false
            }
            // (Another pack is being made: this one waits for it, as [save] does, rather than being dropped.)
            if (running != null) {
                // (Asked again while it waits: it is made once, with what is asked last.)
                queued[r.pkg] = r
                if (waiting.add(r.pkg)) {
                    if (running != r.pkg) states[r.pkg] = State.Building
                    drafts[r.pkg] = r
                    main.postDelayed({ waiting.remove(r.pkg); queued.remove(r.pkg)?.let { export(app, it, ended = ended) } }, 500)
                }
                return true
            }
            begin(r.pkg)
            if (auto) byItself += r.pkg else byItself -= r.pkg
            drafts[r.pkg] = r
            keptRunning(app, "HomeTintPack") {
                var created = false
                // (Whatever fails, the task ends and the row says so: nothing may leave it running.)
                val apk = try {
                    // (By itself: edited or turned off since it was found out of date, as it is now or not at all.)
                    val now = (if (auto) current(app, r) else r) ?: throw CancellationException()
                    // (Above the installed version, whichever way that was installed: a lower one wouldn't install. Above
                    // a version saved to a file, too: the pack made now must update it.)
                    val inst = installed(app, r.pkg)
                    val saved = savedVersion(app, r.pkg)
                    val floor = maxOf(inst?.versionCode ?: 0, saved)
                    val next = (if (now.versionCode <= floor) now.copy(versionCode = floor + 1) else now)
                        .let { if (it.savedVersion < saved) it.copy(savedVersion = saved) else it }
                    if (!auto) created = keepNew(app, next)
                    val (file, made) = build(app, next, forHere = true) { n, all -> step(n, all) }
                    try {
                        // (Given up after the last icon: before anything is installed.)
                        if (cancelled) throw CancellationException()
                        savePending(app, made)
                    } catch (e: Throwable) {
                        file.parentFile?.deleteRecursively()
                        throw e
                    }
                    file
                } catch (_: CancellationException) {
                    if (created) forget(app, r.pkg)
                    byItself -= r.pkg
                    main.post {
                        running = null
                        states.remove(r.pkg)
                        drafts.remove(r.pkg)
                        ended(false)
                        if (auto) scheduleAuto()
                    }
                    return@keptRunning
                } catch (e: Throwable) {
                    Log.w(TAG, "icon pack: build failed", e)
                    val itself = byItself.remove(r.pkg)
                    if (itself) Failures.background(app, Failures.Job.PACK, r.pkg, r.name, e.said())
                    val message = if (e is Libraries.NoIconsException) app.getString(moe.shiomi.hometint.R.string.no_matching_icons) else e.message ?: e.toString()
                    val known = runCatching { (records(app) + pending(app)).any { it.pkg == r.pkg } }.getOrDefault(false)
                    main.post {
                        running = null
                        states[r.pkg] = State.Failed(message, false, version = r.versionCode)
                        drafts.remove(r.pkg)
                        ended(known)
                        // (Another pack may be waiting for its automatic update.)
                        if (!itself) failed = Failure(r.pkg, message, row = known) else scheduleAuto()
                    }
                    return@keptRunning
                }
                main.post {
                    running = null
                    states[r.pkg] = State.Installing
                    drafts.remove(r.pkg)
                    ended(true)
                }
                try {
                    Installer.install(app, apk, r.pkg, r.versionCode)
                } catch (e: Throwable) {
                    Log.w(TAG, "icon pack: install failed", e)
                    val itself = byItself.remove(r.pkg)
                    if (itself) Failures.background(app, Failures.Job.PACK, r.pkg, r.name, e.said())
                    val message = e.message ?: e.toString()
                    dropPending(app, r.pkg)
                    main.post {
                        states[r.pkg] = State.Failed(message, false, version = r.versionCode)
                        if (!itself) failed = Failure(r.pkg, message, row = true) else scheduleAuto()
                    }
                }
            }
            return true
        }

        /** Whether a version of pack [pkg] is being made, or waits to be installed. */
        fun busy(pkg: String): Boolean = states[pkg].let { it != null && it !is State.Done && it !is State.Failed }

        /** [work] on a thread of its own named [name], with HomeTint kept running until it is done (WorkJob). */
        private fun keptRunning(app: Context, name: String, work: () -> Unit) {
            WorkJob.begin(app)
            Thread({
                try {
                    work()
                } finally {
                    WorkJob.end(app)
                }
            }, name).start()
        }

        /** The last [save]'s outcome: the file written (true) or not (false), until a page has said it. */
        var saved by mutableStateOf<Boolean?>(null)

        /**
         * Makes pack [r] into document [uri] (picked in the system's file picker) without installing it, as its next
         * version: above every version made here, installed, being installed or saved. Waits while another pack is being
         * made. When it can't be made the row says so (as for [export]); a document just made goes again when the pack
         * isn't in it, an existing file chosen to be written over stays.
         */
        fun save(ctx: Context, r: Record, uri: Uri) {
            val app = ctx.applicationContext
            if (running != null) {
                main.postDelayed({ save(app, r, uri) }, 500)
                return
            }
            begin(r.pkg)
            keptRunning(app, "HomeTintPackSave") {
                val made = try {
                    val known = (records(app) + pending(app)).filter { it.pkg == r.pkg }.map { maxOf(it.versionCode, it.savedVersion) }
                    val floor = (known + r.versionCode + (installed(app, r.pkg)?.versionCode ?: 0)).max()
                    build(app, r.copy(versionCode = floor + 1), forHere = false) { n, all -> step(n, all) }
                } catch (_: CancellationException) {
                    Convert.deleteIfEmpty(app, uri)
                    main.post {
                        running = null
                        states.remove(r.pkg)
                    }
                    return@keptRunning
                } catch (e: Throwable) {
                    Log.w(TAG, "icon pack: build failed", e)
                    Convert.deleteIfEmpty(app, uri)
                    main.post {
                        running = null
                        states[r.pkg] = State.Failed(e.message ?: e.toString(), false)
                    }
                    return@keptRunning
                }
                val (file, record) = made
                val ok = try {
                    // (Written to in part, the document is gone when this fails.)
                    Exports.document(app, uri, file.length()) { out -> file.inputStream().use { it.copyTo(out) } }
                    noteSaved(app, r.pkg, record.versionCode)
                    true
                } catch (e: Throwable) {
                    Log.w(TAG, "icon pack: save failed", e)
                    false
                } finally {
                    file.parentFile?.deleteRecursively()
                }
                main.post {
                    running = null
                    states.remove(r.pkg)
                    saved = ok
                }
            }
        }

        /**
         * Makes installed pack [r] without the icons only this phone's has ([forHere]), as a file to share; [done] gets it on
         * the main thread, null when it is given up or can't be made (the row says why, as for [save]). Numbered as [save]
         * numbers it: whoever installs it gets a version of its own.
         */
        fun share(ctx: Context, r: Record, done: (Uri?) -> Unit) {
            val app = ctx.applicationContext
            if (running != null) {
                main.postDelayed({ share(app, r, done) }, 500)
                return
            }
            begin(r.pkg)
            keptRunning(app, "HomeTintPackShare") {
                var state: State? = null
                val uri = try {
                    val known = (records(app) + pending(app)).filter { it.pkg == r.pkg }.map { maxOf(it.versionCode, it.savedVersion) }
                    val floor = (known + r.versionCode + (installed(app, r.pkg)?.versionCode ?: 0)).max()
                    val (file, made) = build(app, r.copy(versionCode = floor + 1), forHere = false) { n, all -> step(n, all) }
                    try {
                        shared(app, file, made).also { noteSaved(app, r.pkg, made.versionCode) }
                    } finally {
                        file.parentFile?.deleteRecursively()
                    }
                } catch (_: CancellationException) {
                    null
                } catch (e: Throwable) {
                    Log.w(TAG, "icon pack: build failed", e)
                    state = State.Failed(e.message ?: e.toString(), false)
                    null
                }
                main.post {
                    running = null
                    state?.let { states[r.pkg] = it } ?: states.remove(r.pkg)
                    done(uri)
                }
            }
        }
    }

    sealed interface State {
        data object Building : State
        data object Installing : State
        /** The system asks the user first: [intent] is its confirmation, shown when the page is in front. */
        data class Confirm(val intent: Intent) : State
        data object Done : State
        /**
         * [conflict]: a package of that name signed with another key is installed (it must be removed first). [explain]: the
         * system's own screen about it, shown when the page is in front, as [Confirm]. [version]: the version that failed;
         * once it is installed after all, the failure no longer counts.
         */
        data class Failed(val message: String, val conflict: Boolean, val autoBlocker: Boolean = false, val explain: Intent? = null,
                          val version: Long = Long.MAX_VALUE) : State
    }

    // ---- automatic updates ------------------------------------------------------------------------------------------

    /** Changes come in bursts (several settings in a row): a pack is made again this long after the last one. */
    private const val AUTO_DELAY_MS = 10_000L
    private val main = Handler(Looper.getMainLooper())
    @Volatile
    private var appContext: Context? = null
    private val autoTask = Runnable { autoRun() }

    /** Whether a pack here updates by itself. */
    @Volatile
    private var autos = false

    /** HomeTint is kept running (WorkJob) for a change its packs are still to follow: taken once, however many changes. */
    private var held = false

    /** Counts HomeTint's own changes, so one made while the packs are looked at isn't taken for followed ([DUE]). */
    private val changes = java.util.concurrent.atomic.AtomicInteger()

    /** Preference: a change of HomeTint's own that its packs haven't followed yet; PackRefreshJob makes up for it. */
    private const val DUE = "due"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("icon_packs", Context.MODE_PRIVATE)

    /**
     * Keeps packs set to update automatically in step with HomeTint's icons: after configuration changes, and once at
     * start (apps installed or updated meanwhile). Only packs HomeTint installed itself and signed with this phone's key
     * are made again, since only those update without the system asking; the others say that their icons changed.
     */
    fun startAuto(ctx: Context) {
        appContext = ctx.applicationContext
        // Install sessions left by an earlier run of HomeTint wait for a confirmation nothing will show any more: given
        // up (a pack that still needs installing is made again; a new one by the icon pack page, see [Task.interrupted]).
        bestEffort {
            val installer = ctx.packageManager.packageInstaller
            autos = (records(ctx) + pending(ctx)).any { it.auto }
            val new = Task.orphans(ctx).map { it.pkg }.toSet()
            installer.mySessions.forEach {
                if (it.appPackageName in new) Task.interrupted += it.sessionId
                bestEffort { installer.abandonSession(it.sessionId) }
            }
        }
        Store.observe {
            if (autos) {
                changes.incrementAndGet()
                prefs(ctx).edit { putBoolean(DUE, true) }
                if (!held) {
                    held = true
                    WorkJob.begin(ctx)
                }
            }
            scheduleAuto()
        }
        scheduleAuto()
    }

    /** The packs follow the last change, or one is being made (which keeps HomeTint running itself). */
    private fun release(ctx: Context) {
        if (!held || main.hasCallbacks(autoTask)) return
        held = false
        WorkJob.end(ctx)
    }

    fun scheduleAuto() {
        main.removeCallbacks(autoTask)
        main.postDelayed(autoTask, AUTO_DELAY_MS)
    }

    /**
     * When HomeTint last handed a pack to the installer. Android lets an installer update without asking at most once
     * every 30 seconds (its silent-update throttle; a second one in that time waits for the user), so packs that update
     * by themselves go one after the other with this much between them.
     */
    @Volatile
    private var lastCommit = 0L
    private const val SILENT_GAP_MS = 31_000L

    private fun silentWait(): Long = lastCommit + SILENT_GAP_MS - android.os.SystemClock.uptimeMillis()

    /**
     * The packs that were last made by themselves, from what ([stamp]) and when, until they are installed: one that can't
     * be made or installed isn't tried over and over, and the others get their turn.
     */
    private val tried = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    private const val RETRY_MS = 24 * 3_600_000L

    private fun failedBefore(r: Record): Boolean = tried[r.pkg]?.let { (stamp, at) ->
        android.os.SystemClock.elapsedRealtime() - at < RETRY_MS && stamp == stamp(r)
    } ?: false

    /**
     * The record of pack [found] ([nextStale]) as it is now, about to be made by itself: null when it no longer updates by
     * itself or follows by now. Noted as [tried].
     */
    @WorkerThread
    internal fun current(ctx: Context, found: Record): Record? {
        val now = records(ctx).firstOrNull { it.pkg == found.pkg }?.copy(versionCode = found.versionCode) ?: return null
        if (!now.auto) return null
        if (now != found && !match(ctx, now).changed) return null
        tried[now.pkg] = stamp(now) to android.os.SystemClock.elapsedRealtime()
        return now
    }

    private fun autoRun() {
        val ctx = appContext ?: return
        if (Task.running != null) {
            scheduleAuto()
            return
        }
        val wait = silentWait()
        if (lastCommit > 0 && wait > 0) {
            main.removeCallbacks(autoTask)
            main.postDelayed(autoTask, wait)
            return
        }
        Thread({
            val next = nextStale(ctx)
            // (The next stale pack, if any, follows once this one is installed or failed: see PackInstallReceiver.)
            main.post {
                if (next != null) Task.export(ctx, next, auto = true)
                release(ctx)
            }
        }, "HomeTintPackAuto").start()
    }

    /**
     * The first pack that updates by itself whose icons no longer match HomeTint's (or its library's), as its next
     * version; or null. (A pack whose library was removed stays as it is, as does one made of settings or libraries that
     * can't be read now: made again, it would lose their icons; one of [skip]; and one the system refused, or that failed before,
     * unless [asked].)
     */
    @WorkerThread
    private fun nextStale(ctx: Context, asked: Boolean = false, skip: Set<String> = emptySet()): Record? = runCatching {
        val seen = changes.get()
        var left = false
        val records = records(ctx)
        val next = records.firstNotNullOfOrNull { r ->
            if (!r.auto || r.pkg in skip || (r.refused && !asked) || Task.busy(r.pkg)) return@firstNotNullOfOrNull null
            if (r.library != null && Store.config.libraries.none { it.id == r.library }) return@firstNotNullOfOrNull null
            if (Store.cannotRead(r.library)) return@firstNotNullOfOrNull null
            val inst = installed(ctx, r.pkg) ?: return@firstNotNullOfOrNull null
            if (!inst.ours || !installedByUs(ctx, r.pkg) || !match(ctx, r).changed) null
            else if (!asked && failedBefore(r)) null.also { left = true }
            else r.copy(versionCode = maxOf(r.versionCode, inst.versionCode) + 1)
        }
        // (Not while what a pack is made of can't be read: whether it follows isn't known.)
        if (next == null && !left && skip.isEmpty() && !recordsUnreadable && records.none { it.auto && Store.cannotRead(it.library) } && seen == changes.get())
            prefs(ctx).let { if (it.contains(DUE)) it.edit { remove(DUE) } }
        next
    }.getOrNull()

    /**
     * PackRefreshJob's work while HomeTint isn't open: when an app was installed, updated or removed since the last run
     * (the system's changed-packages sequence), the packs that update by themselves are brought in step one after the
     * other, as when HomeTint is open; waits for each to be made and handed to the installer.
     */
    @WorkerThread
    fun refreshInBackground(ctx: Context) {
        appContext = appContext ?: ctx.applicationContext
        if (records(ctx).none { it.auto }) return
        val prefs = prefs(ctx)
        val boot = android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        val seq = changedSince(prefs.getInt("changed_seq", -1), prefs.getInt("changed_boot", Int.MIN_VALUE), boot)
        val changed = ctx.packageManager.getChangedPackages(maxOf(seq, 0))
        // (Nothing installed or removed since the last run, and HomeTint's own changes followed while it was open: the
        // packs still match.)
        if (changed == null && seq >= 0 && !prefs.getBoolean(DUE, false)) return
        updateStale(ctx, asked = false)
        // (Kept only once the packs are in step: a run stopped halfway is made again. The number from before the
        // packs were made: their own installs show up next time, which finds them in step.)
        prefs.edit {
            putInt("changed_seq", changed?.sequenceNumber ?: maxOf(seq, 0))
            putInt("changed_boot", boot)
        }
    }

    /**
     * The changed-packages sequence number to ask from: [stored] when it was kept during this boot ([storedBoot] is
     * [boot]), else -1 (the system counts from 0 again after each start, so a number from before means nothing).
     */
    internal fun changedSince(stored: Int, storedBoot: Int, boot: Int): Int = if (boot >= 0 && storedBoot == boot) stored else -1

    /**
     * Every pack that updates by itself and no longer matches what it is made of, made again and handed to the installer
     * one after the other (at most eight minutes); waits for each. For background work: PackRefreshJob, and
     * LibraryUpdateJob after libraries updated by themselves; and to try again when [asked] to (Record.refused).
     */
    @WorkerThread
    fun updateStale(ctx: Context, asked: Boolean = true) {
        appContext = appContext ?: ctx.applicationContext
        val end = android.os.SystemClock.uptimeMillis() + java.util.concurrent.TimeUnit.MINUTES.toMillis(8)
        val done = HashSet<String>()
        while (android.os.SystemClock.uptimeMillis() < end) {
            // (One being made, such as one asked for, comes first: this one wouldn't wait for it, see Task.export.)
            if (Task.running != null) {
                Thread.sleep(500)
                continue
            }
            val next = nextStale(ctx, asked, done) ?: return
            // (One silent update every 30 seconds at most: see lastCommit.)
            silentWait().takeIf { lastCommit > 0 && it > 0 }?.let { Thread.sleep(it) }
            val started = java.util.concurrent.CountDownLatch(1)
            main.post {
                if (Task.export(ctx, next, auto = true)) done += next.pkg
                started.countDown()
            }
            started.await()
            while (Task.running != null && android.os.SystemClock.uptimeMillis() < end) Thread.sleep(500)
            // (The installer's answer comes to PackInstallReceiver; a moment for it before the next one.)
            Thread.sleep(3000)
        }
    }

    /** HomeTint is the pack's installer of record (so a new version installs without asking). */
    private fun installedByUs(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getInstallSourceInfo(pkg).installingPackageName == ctx.packageName }.getOrDefault(false)

    // ---- what is installed ----------------------------------------------------------------------------------------

    /**
     * An installed pack: its version, whether it is signed with this phone's pack key (so it can be updated), and the
     * app that installed it.
     */
    data class Installed(val versionCode: Long, val ours: Boolean, val label: String, val installer: String? = null)

    @WorkerThread
    fun installed(ctx: Context, pkg: String): Installed? = runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        // (Ours: signed with this phone's key or the author's.)
        val mine = listOfNotNull(Keys.certificate()?.encoded, PackKeys.author(ctx)?.cert?.encoded)
        val signers = pi.signingInfo?.apkContentsSigners.orEmpty()
        Installed(pi.longVersionCode, signers.any { s -> mine.any { it.contentEquals(s.toByteArray()) } },
            pi.applicationInfo?.loadLabel(pm)?.toString().orEmpty(),
            runCatching { pm.getInstallSourceInfo(pkg).installingPackageName }.getOrNull())
    }.getOrNull()

    /**
     * Installed pack [pkg] as a file to share (its APK as installed, in the folder FileProvider shares), checked by
     * PackGuard again first: what leaves HomeTint is a HomeTint pack, however the file got there.
     */
    @WorkerThread
    fun shareFile(ctx: Context, pkg: String): Uri {
        check(!forHere(ctx, pkg)) { "made for this phone" }
        val pm = ctx.packageManager
        val info = pm.getPackageInfo(pkg, 0)
        val app = info.applicationInfo ?: error("no application info")
        val dir = File(ctx.cacheDir, "shared/packs").apply { deleteRecursively(); mkdirs() }
        val label = records(ctx).firstOrNull { it.pkg == pkg }?.name ?: app.loadLabel(pm).toString()
        val file = File(dir, apkName(label, info.versionName ?: info.longVersionCode.toString()))
        File(app.sourceDir).copyTo(file, overwrite = true)
        try {
            PackGuard.check(ctx, file, pkg)
        } catch (e: Throwable) {
            // (One HomeTint signed here is what HomeTint made, with the template of the version that made it.)
            if (e !is PackGuard.Refused || !e.template || installed(ctx, pkg)?.ours != true) {
                dir.deleteRecursively()
                throw e
            }
        }
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    }

    /** Whether installed pack [pkg] has icons drawn for the apps of this phone, or its home app's scale (OwnIcons): one made without them is passed on (Task.share). */
    @SuppressLint("DiscouragedApi")
    @WorkerThread
    fun forHere(ctx: Context, pkg: String): Boolean = runCatching {
        ctx.packageManager.getResourcesForApplication(pkg).getIdentifier(IconPackBuild.FOR_HERE, "bool", pkg) != 0
    }.getOrDefault(false)

    /** [file], a pack just made, in the folder FileProvider shares, named as [r] says. */
    internal fun shared(ctx: Context, file: File, r: Record): Uri {
        val dir = File(ctx.cacheDir, "shared/packs").apply { deleteRecursively(); mkdirs() }
        val copy = File(dir, apkName(r.name, r.versionName ?: r.versionCode.toString()))
        file.copyTo(copy, overwrite = true)
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", copy)
    }

    /** A pack's file name: its name and version, in characters every file system takes. */
    fun apkName(name: String, version: String): String {
        fun safe(s: String) = s.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").trim('_').take(60).ifEmpty { "pack" }
        return safe(name) + "-" + safe(version) + ".apk"
    }

    /**
     * Libraries whose icons may not be shared or sold as they are: no licence given, or one that forbids commercial use or
     * changes (CC NC / ND). Of those pack [r] holds icons of: the applied ones, and those icons were picked from app by
     * app. Said before a pack is shared; the author decides.
     */
    fun licenceWarnings(r: Record? = null): List<String> = (r?.let(::configFor) ?: Store.config)
        .let { c -> if (r?.library != null) c.libraries.filter { it.id == r.library } else Store.creditedLibraries(c, null) }
        .filter { lib ->
            val l = lib.license.uppercase()
            l.isBlank() || Regex("(^|[^A-Z])(NC|ND)([^A-Z]|$)").containsMatchIn(l)
        }.map { it.name }

    /** Packs from HomeTint installed here that it has no record of, nor a pending one (made before its data was cleared, or elsewhere). */
    @WorkerThread
    fun unmanaged(ctx: Context): List<String> {
        val known = (records(ctx) + pending(ctx)).mapTo(HashSet()) { it.pkg }
        // (Whatever their names: a HomeTint pack is one with the template's page or dialog.)
        return ctx.packageManager.queryIntentActivities(Intent("org.adw.launcher.THEMES"), 0)
            .filter { it.activityInfo.name == ACTIVITY || it.activityInfo.name == DIALOG_ACTIVITY }
            .map { it.activityInfo.packageName }.distinct().filter { it !in known }
    }

    /** The packages of the packs made here, whatever their names (an author may choose one). */
    internal fun madeHere(ctx: Context): Set<String> = (records(ctx) + pending(ctx)).mapTo(HashSet()) { it.pkg }

    /** How a pack matches HomeTint's icons and the apps here now: whether it is out of date, and the apps without an icon in it. */
    class Match(val changed: Boolean, val missing: Int)

    /**
     * What pack [r] holds ([PackState]), as far as the home app shows it: One UI's icons are a theme Theme Park made of a
     * pack, which may have none for an app installed since, whatever the pack has for it.
     */
    private fun stateOf(ctx: Context, r: Record): PackState? = PackState.read(ctx, r)?.let {
        if (it.others.isNotEmpty() && moe.shiomi.hometint.app.Launchers.themesPacks(ctx)) it.copy(others = emptyMap()) else it
    }

    /**
     * Whether pack [r] would come out otherwise made now: other settings ([stamp]), an app here since that it would have an
     * icon for and hasn't, or an app updated since with another icon of its own (in a pack of HomeTint's own Monet icons, or
     * a colour pack with such icons: OwnIcons). Apps gone don't count, nor new ones without an icon, nor those a colour pack has the icon of already
     * (PackState.others): the pack's icons stay the same.
     */
    @WorkerThread
    fun match(ctx: Context, r: Record): Match {
        val c = configFor(r) ?: return Match(true, r.missing)
        val all = Apps.load(ctx)
        // (Not the packs made here: each has a launcher entry, so installing one would make it out of date at once.)
        val packs = madeHere(ctx)
        if (!r.stamp.startsWith(STAMP)) {
            return Match(oldStamp(c, r, all.filter { it.pkg !in packs }) != r.stamp, r.missing)
        }
        // (Lost: the next version has one.)
        val state = stateOf(ctx, r) ?: return Match(true, r.missing)
        val apps = all.filter { !it.pkg.startsWith(PACKAGE_PREFIX) && it.pkg !in packs }
        val here = apps.map { it.activityTarget }
        val colors = Store.colorMap(c, null)
        val covered = covers(c, r.style, colors)
        val changed = state.stale || stamp(r) != r.stamp || state.lacks(here, covered) { markOf(colors, it) } ||
            (if (r.style == Style.MONET) r.library == null && otherIcon(ctx, c, r, state, all, apps) else otherOwnIcon(ctx, c, r, state, all, apps.filter { !covered(it.activityTarget) }))
        return Match(changed, state.missing(here, covered))
    }

    /** The list of apps (as loaded) each pack was last looked at with in [otherIcon], by package and version. */
    private val lookedAt = java.util.concurrent.ConcurrentHashMap<String, List<AppEntry>>()

    /**
     * Whether an app of [apps] updated since [state] has another icon of its own than pack [r], as the pack would hold it.
     * What was found is kept, so an updated app is looked at once: only the ones updated after it from then on.
     */
    private fun otherIcon(ctx: Context, c: Config, r: Record, state: PackState, all: List<AppEntry>, apps: List<AppEntry>): Boolean {
        val key = "${r.pkg}-${r.versionCode}"
        // (The same list: no app was installed or updated since the last time, Apps.load.)
        if (lookedAt[key] === all) return false
        val now = System.currentTimeMillis()
        val updated = updatedSince(ctx, state, apps.filter { state.mayChange(it.activityTarget) })
        val rules = Store.previewRules(c)
        // (One without an icon of its own now, or that can't be read: the pack keeps what it has.)
        val other = updated.any { e -> IconPackBuild.fixedGlyph(ctx, e, rules)?.let { (mask, source) -> IconPackBuild.glyphMark(mask, source) }
            ?.let { it != state.icons[e.activityTarget] } ?: false }
        if (updated.isNotEmpty()) bestEffort { PackState.write(ctx, r, if (other) state.copy(stale = true) else state.copy(since = now)) }
        if (!other) lookedAt[key] = all
        return other
    }

    /** Those of [apps] updated since pack state [state]. */
    private fun updatedSince(ctx: Context, state: PackState, apps: List<AppEntry>): List<AppEntry> = apps.groupBy { it.pkg }
        .filterKeys { pkg -> runCatching { ctx.packageManager.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L) > state.since }.values.flatten()

    /**
     * Whether colour pack [r] made now would have another icon drawn into it for one of the apps it has none for ([bare]),
     * new or updated since [state] (OwnIcons), or was made for a home app that wants them otherwise. As [otherIcon], an app is looked at once.
     */
    private fun otherOwnIcon(ctx: Context, c: Config, r: Record, state: PackState, all: List<AppEntry>, bare: List<AppEntry>): Boolean {
        if (!moe.shiomi.hometint.app.Launchers.wantsOwnIcons(ctx)) return state.hasOwn
        val key = "${r.pkg}-${r.versionCode}"
        // (Xiaomi's launcher shows no icon packs.)
        if (lookedAt[key] === all || moe.shiomi.hometint.app.Launchers.ignoresPacks(ctx)) return false
        if (state.withoutOwn) return true
        val now = System.currentTimeMillis()
        val (known, new) = bare.partition { it.activityTarget in state.own }
        val look = new + updatedSince(ctx, state, known)
        if (look.isNotEmpty()) {
            val own = IconPackBuild.fallbackOf(c, r, c.libraries.filter { it.enabled }.mapNotNull { l -> Store.packExtras(l.id)?.let { l.id to it } }.toMap())
                ?.let(OwnIcons::of)
            val marks = look.associate { e -> e.activityTarget to own?.of(ctx, e)?.let(IconPackBuild::ownMark).orEmpty() }
            val other = marks.any { (t, mark) -> mark != state.own[t].orEmpty() }
            bestEffort { PackState.write(ctx, r, if (other) state.copy(stale = true) else state.copy(since = now, own = state.own + marks)) }
            if (other) return true
        }
        lookedAt[key] = all
        return false
    }

    /**
     * Which app entries ("package/class") a pack of [style] made from [c] has an icon for: with colour icons, the ones the
     * settings and libraries give one ([colors]); with Monet icons every app, unless only libraries (and rules) are a source
     * of them.
     */
    internal fun covers(c: Config, style: Style, colors: Map<String, String> = Store.colorMap(c, null)): (String) -> Boolean {
        val colour = { t: String -> of(colors, t).let { it != null && it != "-" } }
        if (style == Style.COLOR) return colour
        val sources = c.chain.filter { it.enabled }.map { it.stage }
        if (sources.any { it != moe.shiomi.hometint.core.Rules.Stage.LIBRARY }) return { true }
        val masks = if (sources.isEmpty()) emptyMap() else Store.libraryMap(c, null)
        return { t ->
            val rule = of(c.rules, t)?.kind
            of(masks, t) != null || colour(t) || (rule != null && rule != moe.shiomi.hometint.core.Rules.Kind.AUTO && rule != moe.shiomi.hometint.core.Rules.Kind.NONE)
        }
    }

    /** [map]'s value for app entry [t], or for its package. */
    private fun <V> of(map: Map<String, V>, t: String): V? = map[t] ?: map[t.substringBefore('/')]

    /** What PackState keeps of the colour icon [colors] (Store.colorMap) gives app entry [t]; null when it gives none. */
    internal fun markOf(colors: Map<String, String>, t: String): String? = of(colors, t)?.let { IconPackBuild.colorMark(it) }

    /** What stamps start with since a pack's apps are kept apart from them (PackState): older ones are 40 hex digits. */
    private const val STAMP = "2:"

    /**
     * What pack [r] made now would be made from, the apps here aside: the icon settings and the icons they and the libraries
     * give, the style, the shape and size of its icons and HomeTint's version (a pack carries its page template, text and languages, so
     * an update of HomeTint makes the packs that update by themselves again). A pack whose stamp differs no longer matches
     * what HomeTint makes (for the rest see [match]). Empty for a pack of a library that was removed: it is made of nothing
     * any more, and matches nothing.
     */
    @WorkerThread
    fun stamp(r: Record): String = configFor(r)?.let { stamp(r, it) }.orEmpty()

    /** [stamp] of [r] made from [c]. */
    internal fun stamp(r: Record, c: Config): String {
        val lib = r.library?.let { id -> c.libraries.firstOrNull { it.id == id } }
        return settingsOf(c, r.style, r.shape, moe.shiomi.hometint.BuildConfig.VERSION_CODE, lib, PackLook.of(r), r.range, r.tint)
    }

    /**
     * [stamp] of a pack made from [c]. (All a library has goes into a pack, for apps not here too: its maps count whole,
     * whatever apps are here.) A pack of library [lib] adds what its credits and page say about it, one that changes its
     * icons ([look]) how, one that leaves apps out ([range]) that, one with colours of its own ([tint]) which; without any the stamp is the one such a pack always had.
     */
    internal fun settingsOf(c: Config, style: Style, shape: PackShape, version: Int, lib: LibraryRef? = null, look: PackLook? = null, range: Range = Range.ALL, tint: Int? = null): String = STAMP + hash(listOf(
        c.rulesText(), Store.libraryMap(c, null), c.chainText(), c.scale, c.genMode.id, Store.colorMap(c, null), kept(c), style.id, shape.id, version,
        lib?.let { listOf(it.name, it.author, it.license, it.homepage, it.version, it.description, it.translations) },
    ) + listOfNotNull(look?.id, range.id.takeIf { range != Range.ALL }, tint?.let { "tint $it" }))

    /** What the look of a pack's icons depends on besides the pictures PackState names: what libraries keep beside them, their shape and size, HomeTint's version. */
    internal fun lookOf(c: Config, r: Record): String =
        hash(listOf(kept(c), r.shape.id, moe.shiomi.hometint.BuildConfig.VERSION_CODE) + listOfNotNull(PackLook.of(r)?.id, r.tint?.let { "tint $it" }))

    /** What the applied libraries keep of icon packs, as hashes that are the same in every process (an enum's, a clock layer's role, isn't). */
    private fun kept(c: Config): List<Any> = c.libraries.filter { it.enabled }.mapNotNull { l ->
        Store.packExtras(l.id)?.let { x -> listOf(l.id, x.copy(clocks = emptyMap()).hashCode(), x.clocks.mapValues { it.value.toString() }.hashCode()) }
    }

    private fun hash(what: List<Any?>): String =
        MessageDigest.getInstance("SHA-1").digest(what.toString().toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * The stamp pack [r] would have as HomeTint wrote them before [STAMP], to tell whether one made then still matches: it
     * is made again once, for a change or HomeTint's update, and has the new kind from then on.
     */
    private fun oldStamp(c: Config, r: Record, apps: List<AppEntry>): String {
        val lib = r.library?.let { id -> c.libraries.firstOrNull { it.id == id } }
        val s = stampOf(c, apps.mapTo(HashSet()) { it.pkg }, apps.map { it.activityTarget }, r.style, moe.shiomi.hometint.BuildConfig.VERSION_CODE, lib)
        // (A pack carries its OriginOS shape, a library's too; packs without one keep the stamps they had.)
        return if (r.shape == PackShape.SYSTEM) s else MessageDigest.getInstance("SHA-1").digest("$s/${r.shape.id}".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * The older stamp ([oldStamp]) of a pack made from [c] for the apps [installed] (packages) and [targets] (their entry
     * points): its settings and the icons they give, [style] and HomeTint's [version]. A pack of library [lib] adds what
     * its credits and page say about it. (Never changed: records from before are compared with it.)
     */
    internal fun stampOf(c: Config, installed: Set<String>, targets: List<String>, style: Style, version: Int, lib: LibraryRef? = null): String {
        // (The libraries' icons for apps not here and what they keep of icon packs go into a pack too: counted when there
        // are any, so the stamp of a pack without them stays as it was. As hashes: a whole pack's entry points run into
        // the tens of thousands.)
        val notHere = { t: String -> t.substringBefore('/') !in installed }
        val outside = listOf(Store.libraryMap(c, null).filterKeys(notHere), Store.colorMap(c, null).filterKeys(notHere))
            .filter { it.isNotEmpty() }.map { it.hashCode() }.joinToString(",")
        val extras = c.libraries.filter { it.enabled }.mapNotNull { l -> Store.packExtras(l.id)?.let { l.id to it.hashCode() } }
        val text = listOf(
            c.rulesText(), Store.libraryMap(c, installed).toString(), c.chainText(), c.scale, c.genMode.id,
            Store.colorMap(c, installed).toString(), targets.sorted(), style.id, version,
        ) + listOfNotNull(lib?.let { listOf(it.name, it.author, it.license, it.homepage, it.version, it.description, it.translations).toString() }) +
            listOfNotNull((outside + extras).takeIf { outside.isNotEmpty() || extras.isNotEmpty() })
        return MessageDigest.getInstance("SHA-1").digest(text.toString().toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /**
     * What a pack of library [lib] alone is made from: that library, applied (whether it is here or not), its Monet icons
     * the only source, at their own size; no per-app settings, no other library, nothing generated; system apps of
     * the same kind as HomeTint's setting says (Config.sameKind).
     */
    fun libraryConfig(lib: LibraryRef): Config = Config(
        chain = Config.DEFAULT_CHAIN.map { StageEntry(it.stage, it.stage == moe.shiomi.hometint.core.Rules.Stage.LIBRARY) },
        scale = 1f,
        libraries = listOf(lib.copy(enabled = true)),
        sameKind = Store.config.sameKind,
    )

    /**
     * What pack [r] is made from now: its library alone, or HomeTint's configuration; null when its library was removed.
     * A Monet pack's own size is the glyphs', beside the one set for all of HomeTint.
     */
    fun configFor(r: Record): Config? =
        (if (r.library == null) Store.config else Store.config.libraries.firstOrNull { it.id == r.library }?.let(::libraryConfig))
            ?.let { if (r.style == Style.MONET && r.size != 1f) sized(it, r.size) else it }

    /** [c] with its Monet icons at [size] of what they are. */
    internal fun sized(c: Config, size: Float): Config = c.copy(scale = moe.shiomi.hometint.core.Rules.clampScale(c.scale * size))

    // ---- making a pack (IconPackBuild.kt) ------------------------------------------------------------------

    /**
     * Makes pack [r]: the APK file and the record as made (IconPackBuild); it passes PackGuard (HomeTint's template and
     * data only) or nothing comes out. [config]: what it is made from, when not [configFor] (a library never added). [forHere]:
     * see IconPackBuild.build.
     */
    fun build(ctx: Context, r: Record, forHere: Boolean, config: Config? = null, progress: (Int, Int) -> Unit): Pair<File, Record> =
        IconPackBuild.build(ctx, r, forHere, progress, config = config).also { (apk, made) ->
            try {
                PackGuard.check(ctx, apk, made.pkg)
            } catch (e: Throwable) {
                apk.parentFile?.deleteRecursively()
                throw e
            }
        }

    internal fun drawableName(prefix: String, target: String, used: MutableSet<String>): String =
        IconPackBuild.drawableName(prefix, target, used)

    // ---- signing key --------------------------------------------------------------------------------------------

    /**
     * The key every pack from this phone is signed with: an EC key made in the Android Keystore on first use (it never
     * leaves it), with its self-signed certificate. Packs signed with it update one another; it goes with HomeTint's
     * data, after which installed packs must be removed before new ones install.
     */
    object Keys {
        private const val ALIAS = "hometint_icon_pack"

        @Synchronized
        fun get(): Pair<PrivateKey, X509Certificate> {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(ALIAS)) {
                val end = Calendar.getInstance().apply { add(Calendar.YEAR, 50) }.time
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                    initialize(
                        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                            .setDigests(KeyProperties.DIGEST_SHA256)
                            .setCertificateSubject(X500Principal("CN=HomeTint icon pack"))
                            .setCertificateSerialNumber(BigInteger.ONE)
                            .setCertificateNotAfter(end)
                            .build(),
                    )
                }.generateKeyPair()
            }
            return (ks.getKey(ALIAS, null) as PrivateKey) to (ks.getCertificate(ALIAS) as X509Certificate)
        }

        /** The certificate, if the key exists (made by [get]). */
        fun certificate(): X509Certificate? = runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getCertificate(ALIAS) as? X509Certificate
        }.getOrNull()
    }

    // ---- installing -----------------------------------------------------------------------------------------------

    object Installer {
        const val EXTRA_PACKAGE = "moe.shiomi.hometint.extra.PACK"
        const val EXTRA_VERSION = "moe.shiomi.hometint.extra.PACK_VERSION"

        /** The system asks for every install (see [install]). Xiaomi, Redmi and POCO phones all name Xiaomi. */
        private val confirmsEach = android.os.Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

        /**
         * Hands [apk] to the system installer. The first install asks the user (and, once, to allow HomeTint to install
         * apps); a later version of a pack HomeTint installed goes through without asking (Android 12+), except on
         * Xiaomi's phones, whose system refuses an install no one confirmed from an installer of its own list
         * (HyperOS 4's PackageManagerServiceImpl.assertValidApkAndInstaller): there each one asks.
         */
        @WorkerThread
        fun install(ctx: Context, apk: File, pkg: String, version: Long) {
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(pkg)
                setRequireUserAction(
                    if (confirmsEach) PackageInstaller.SessionParams.USER_ACTION_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED,
                )
            }
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { s ->
                    s.openWrite("base.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    // (Mutable: the installer adds the result; the target is our own receiver.)
                    val intent = Intent(ctx, PackInstallReceiver::class.java).putExtra(EXTRA_PACKAGE, pkg).putExtra(EXTRA_VERSION, version)
                    val pi = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    s.commit(pi.intentSender)
                    lastCommit = android.os.SystemClock.uptimeMillis()
                }
            } catch (t: Throwable) {
                bestEffort { installer.abandonSession(id) }
                throw t
            } finally {
                // (The session holds its own copy.)
                apk.parentFile?.deleteRecursively()
            }
        }

        /** Asks the system to remove pack [pkg] (the user confirms). */
        fun uninstall(ctx: Context, pkg: String) {
            if (!PackNames.isHomeTintPack(ctx, pkg)) return
            bestEffort { ctx.startActivity(Intent(Intent.ACTION_DELETE, "package:$pkg".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }

        /** Opens pack [pkg]'s own screen (its page, or its dialog when it has none). */
        fun open(ctx: Context, pkg: String) {
            if (!PackNames.isHomeTintPack(ctx, pkg)) return
            for (activity in listOf(ACTIVITY, DIALOG_ACTIVITY)) {
                if (runCatching { ctx.startActivity(Intent(Intent.ACTION_MAIN).setClassName(pkg, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
            }
        }
    }
}
