// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.app.data.WorkJob
import moe.shiomi.hometint.format.Versions
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Newer versions of HomeTint (docs/PRIVACY.md §2 item 7): the releases from GitHub's API and the edition's APK from the
 * release on GitHub; what changed from the changelogs on shiomi.moe, one file per language. Nothing is sent but the
 * requests themselves. Stable versions are releases GitHub doesn't mark as pre-releases and whose version has no suffix ("0.7.0",
 * not "0.7.0-beta.1"); with test versions chosen, the newest release of either kind. A downloaded APK is installed only
 * when it is this app (same package, a higher version code, signed with the same key).
 */
object AppUpdates {
    /**
     * A release to update to: its [version] (the tag without a leading "v"), [tag], whether it is a [test] version, the
     * edition's APK ([apk], [size] bytes), when it was [published] and its [page] on GitHub.
     */
    data class Release(
        val version: String, val tag: String, val test: Boolean, val apk: String, val size: Long, val published: Long, val page: String,
    )

    /** One version's entries in a changelog. */
    data class Changes(val version: String, val items: List<String>)

    enum class Result { UP_TO_DATE, NEWER, FAILED }

    /** The APK isn't this app, or not a newer version of it. */
    private class NotAnUpdateException : IOException("not an update of this app")

    /**
     * Whether this build checks for updates at all: not a build for a store (hometint.selfUpdate=false), nor one an app
     * store installed (F-Droid's apps, Obtainium and the like bring its updates; the APK is the same as GitHub's).
     */
    val available get() = BuildConfig.SELF_UPDATE && repo != null && !byStore

    /** Whether one of [STORES] installed this app (read in [load]). */
    private var byStore = false

    /** Apps that install HomeTint and keep it up to date themselves. */
    private val STORES = setOf(
        "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.machiav3lli.fdroid", "eu.bubu1.fdroidclassic",
        "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid", "app.accrescent.client", "com.android.vending",
    )

    private val repo get() = Contributors.repoPath(BuildConfig.REPO_URL)

    /** A newer version found by the last check (shown on the start page and in Settings), or null. */
    var found by mutableStateOf<Release?>(null)
        private set
    var auto by mutableStateOf(true)
        private set
    var test by mutableStateOf(false)
        private set
    /** When GitHub was last asked (0: never) and what it said. */
    var checked by mutableLongStateOf(0L)
        private set
    var last by mutableStateOf<Result?>(null)
        private set
    var checking by mutableStateOf(false)
        private set

    /** How far the download of the update is (0..1) while it runs, else null. */
    var progress by mutableStateOf<Float?>(null)
        private set
    /** Why the last download failed, or null. */
    var failed by mutableStateOf<Failure?>(null)
        private set
    /** The system's confirmation for the install (started by the update page while in front), or null. */
    var confirm by mutableStateOf<Intent?>(null)
    /** Why the last install failed (the installer's message), or null. */
    var installFailed by mutableStateOf<String?>(null)

    /** Whether [installFailed] is Samsung's Auto Blocker having stopped the update (Launchers.autoBlocked). */
    var autoBlocked by mutableStateOf(false)

    enum class Failure { DOWNLOAD, NOT_AN_UPDATE }

    private const val API = "https://api.github.com"
    private val API_HOSTS = setOf("api.github.com")
    private val CHANGELOG_HOSTS = setOf("shiomi.moe")
    /** A release's file is on github.com, which sends the download on to GitHub's file hosts. */
    private val DOWNLOAD_HOSTS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

    /** Tags HomeTint releases are named by: an optional "v", numbers with dots, an optional suffix. */
    private val TAG = Regex("[vV]?\\d{1,9}(\\.\\d{1,9}){0,3}(-[0-9A-Za-z.]{1,20})?")

    /** The changelogs' languages (their file names on shiomi.moe). */
    private val CHANGELOG_LANGUAGES = setOf("en", "zh-Hans", "zh-Hant", "ja", "ko", "de", "es", "fr", "pt-BR", "ru", "tr", "ar", "vi", "id")

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val LIST_MAX_BYTES = 1 shl 20
    private const val CHANGELOG_MAX_BYTES = 512 * 1024
    private const val APK_MAX_BYTES = 128L shl 20
    private const val MAX_REDIRECTS = 3
    private const val TIMEOUT_MS = 15_000
    private const val PREFS = "updates"

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        byStore = runCatching { ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName in STORES }.getOrDefault(false)
        val p = p(ctx)
        auto = p.getBoolean("auto", true)
        test = p.getBoolean("test", false)
        checked = p.getLong("checked", 0)
        last = Result.entries.firstOrNull { it.name == p.getString("last", null) }
        // (Installed meanwhile, or the test versions no longer wanted: not shown any more.)
        found = p.getString("found", null)?.let(::decode)?.takeIf { available && newer(it.version) && (test || !it.test) }
    }

    fun setAuto(ctx: Context, on: Boolean) {
        auto = on
        p(ctx).edit { putBoolean("auto", on) }
    }

    fun setTest(ctx: Context, on: Boolean) {
        test = on
        // (Stable chosen: a test version found before is not offered.)
        if (!on && found?.test == true) keepFound(ctx, null)
        // (Checked again soon, for the other channel: the last answer was for this one, so it is not shown any more.)
        p(ctx).edit { putBoolean("test", on).putLong("checked", 0).remove("last") }
        checked = 0
        last = null
        // (Now, where the start page asks by itself: beside this page, on a wide screen, it doesn't come to the front
        // again.)
        checkIfDue(ctx)
    }

    /** Whether the start page asks GitHub now: checking by itself is on and a day has passed (or the clock went back). */
    fun due(now: Long = System.currentTimeMillis()): Boolean = available && auto && (now < checked || now - checked >= DAY_MS)

    /**
     * [checkNow] when it is [due] and there is a network to ask on: without one (flight mode, no signal, a Wi-Fi whose
     * sign-in page hasn't been answered) nothing is asked, so the day's check is still to come.
     */
    fun checkIfDue(ctx: Context) {
        if (due() && online(ctx)) checkNow(ctx)
    }

    private fun online(ctx: Context): Boolean {
        val networks = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
        // (Not NET_CAPABILITY_VALIDATED: where Google's test address can't be reached, a network that works lacks it.)
        val c = networks.getNetworkCapabilities(networks.activeNetwork ?: return false) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
    }

    private fun newer(version: String) = (compare(version, BuildConfig.VERSION_NAME) ?: -1) > 0

    /** A suffix's parts: its numbers, and the text between them. */
    private val SUFFIX_PARTS = Regex("\\d+|[^\\d.]+")

    /**
     * [Versions.compare] for HomeTint's own versions, whose suffixes count up: numbers in them compare as numbers
     * ("1.1.0-beta.10" is newer than "1.1.0-beta.9"). As text, the way library versions compare (part of the library
     * format), the tenth test version would be older than the second and never offered.
     */
    internal fun compare(a: String, b: String): Int? {
        val c = Versions.compare(a, b) ?: return null
        val x = a.substringAfter('-', "")
        val y = b.substringAfter('-', "")
        // (The numbers before the suffix differ, or only one has a suffix.)
        if (x.isEmpty() || y.isEmpty() || Versions.compare(a.substringBefore('-'), b.substringBefore('-')) != 0) return c
        val p = SUFFIX_PARTS.findAll(x).map { it.value }.toList()
        val q = SUFFIX_PARTS.findAll(y).map { it.value }.toList()
        for (i in 0 until minOf(p.size, q.size)) {
            val m = p[i].toBigIntegerOrNull()
            val n = q[i].toBigIntegerOrNull()
            // (A number is older than a word, as in semantic versions.)
            val d = if (m != null && n != null) m.compareTo(n) else if (m != null) -1 else if (n != null) 1 else p[i].compareTo(q[i])
            if (d != 0) return d.coerceIn(-1, 1)
        }
        return p.size.compareTo(q.size)
    }

    /** The name of [version]'s APK for this edition (as distApk names them). */
    fun assetName(version: String, noroot: Boolean = !Edition.MODULE) = "HomeTint-v$version" + (if (noroot) "-noroot" else "") + ".apk"

    /** GitHub's releases answer as releases this edition can update to (drafts, odd tags and releases without its APK left out). */
    fun parse(json: String, repo: String, noroot: Boolean = !Edition.MODULE): List<Release> {
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Release>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val tag = o.optString("tag_name")
            if (o.optBoolean("draft") || !TAG.matches(tag)) continue
            val version = tag.removePrefix("v").removePrefix("V")
            val name = assetName(version, noroot)
            val assets = o.optJSONArray("assets") ?: continue
            val asset = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                .firstOrNull { it.optString("name") == name && it.optString("state", "uploaded") == "uploaded" } ?: continue
            // (Only the address GitHub gives a release's file in this repository.)
            val apk = asset.optString("browser_download_url")
            if (apk != "https://github.com/$repo/releases/download/$tag/$name") continue
            val size = asset.optLong("size", -1)
            if (size <= 0 || size > APK_MAX_BYTES) continue
            val published = runCatching { java.time.Instant.parse(o.optString("published_at")).toEpochMilli() }.getOrDefault(0L)
            val page = o.optString("html_url").takeIf { it == "https://github.com/$repo/releases/tag/$tag" }.orEmpty()
            out += Release(version, tag, o.optBoolean("prerelease") || '-' in version, apk, size, published, page)
        }
        return out
    }

    /** The newest of [releases] newer than [current], test versions only when [test]. */
    fun pick(releases: List<Release>, current: String, test: Boolean): Release? = releases
        .filter { (test || !it.test) && (compare(it.version, current) ?: -1) > 0 }
        .maxWithOrNull { a, b -> compare(a.version, b.version) ?: 0 }

    /**
     * Asks GitHub for the releases: the newest one to update to becomes [found]. [Result.FAILED] when no answer came or
     * the repository can't be read (what was found before stays). Never throws.
     */
    @WorkerThread
    fun check(ctx: Context, now: Long = System.currentTimeMillis()): Result {
        val r = repo ?: return Result.FAILED
        main { checking = true }
        val tests = test
        val result = runCatching {
            val answer = get(URL("$API/repos/$r/releases?per_page=30"), LIST_MAX_BYTES, API_HOSTS)
            if (answer == null) Result.FAILED
            else {
                val release = pick(parse(answer.toString(Charsets.UTF_8), r), BuildConfig.VERSION_NAME, tests)
                if (tests == test) keepFound(ctx, release)
                if (release != null) Result.NEWER else Result.UP_TO_DATE
            }
        }.getOrDefault(Result.FAILED)
        main {
            checking = false
            // (The other channel was chosen meanwhile: this answer isn't about it.)
            if (tests != test) return@main checkNow(ctx)
            p(ctx).edit { putLong("checked", now).putString("last", result.name) }
            checked = now
            last = result
        }
        return result
    }

    private fun keepFound(ctx: Context, release: Release?) {
        p(ctx).edit { if (release == null) remove("found") else putString("found", encode(release)) }
        main { found = release }
    }

    private fun main(block: () -> Unit) {
        android.os.Handler(android.os.Looper.getMainLooper()).post(block)
    }

    /** Checks in the background (not while a check runs). */
    fun checkNow(ctx: Context) {
        if (!available || checking) return
        checking = true
        val app = ctx.applicationContext
        Thread({ check(app) }, "HomeTintUpdateCheck").start()
    }

    /**
     * Downloads [release] and hands it to the system installer, in the background ([progress], then [confirm] or
     * [failed] / [installFailed]); not while a download runs.
     */
    fun start(ctx: Context, release: Release) {
        if (progress != null) return
        progress = 0f
        failed = null
        installFailed = null
        val app = ctx.applicationContext
        Thread({
            try {
                // (Kept running after the app leaves the screen: a download cut off starts again from nothing.)
                WorkJob.during(app) { install(app, download(app, release) { p -> main { if (progress != null) progress = p } }) }
            } catch (_: NotAnUpdateException) {
                main { failed = Failure.NOT_AN_UPDATE }
            } catch (t: Throwable) {
                android.util.Log.w("HomeTint", "update: download failed", t)
                main { failed = Failure.DOWNLOAD }
            } finally {
                main { progress = null }
            }
        }, "HomeTintUpdate").start()
    }

    // ---- what changed -----------------------------------------------------------------------------------------------

    /** The changelog's language for [locale] (English when there is none in its language). */
    fun changelogLanguage(locale: Locale): String {
        val language = locale.language
        val tag = when (language) {
            "zh" -> if (locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))) "zh-Hant" else "zh-Hans"
            "pt" -> "pt-BR"
            "in" -> "id"
            else -> language
        }
        return if (tag in CHANGELOG_LANGUAGES) tag else "en"
    }

    /**
     * The full changelog on GitHub for [locale] (in Simplified Chinese for any Chinese, else in English): the update page
     * shows each version's short notes and links to it. Null without a repository.
     */
    fun fullChangelogUrl(locale: Locale): String? {
        val base = BuildConfig.REPO_URL.trimEnd('/').takeIf { repo != null } ?: return null
        return "$base/blob/main/CHANGELOG" + (if (locale.language == "zh") ".zh-Hans" else "") + ".md"
    }

    /** Where the changelog in [language] (one of [changelogLanguage]'s) is. */
    fun changelogUrl(language: String): String = "https://shiomi.moe/hometint/changelog/$language.md"

    /**
     * The versions in changelog [markdown] after [after] up to [upTo], newest first as the file lists them: each "## "
     * heading starting with a version, its entries ("- " items, their indented lines joined; other paragraphs as entries
     * of their own) as plain text (code marks, emphasis and link targets dropped).
     */
    fun changes(markdown: String, after: String, upTo: String): List<Changes> {
        val out = ArrayList<Changes>()
        var version: String? = null
        val items = ArrayList<String>()
        val item = StringBuilder()
        fun endItem() {
            if (item.isNotBlank()) items += plain(item.toString().trim())
            item.setLength(0)
        }
        fun endSection() {
            endItem()
            val v = version
            if (v != null && items.isNotEmpty() && (compare(v, after) ?: -1) > 0 && (compare(v, upTo) ?: 1) <= 0) {
                out += Changes(v, items.toList())
            }
            items.clear()
        }
        for (raw in markdown.lineSequence()) {
            val line = raw.trimEnd()
            when {
                line.startsWith("## ") -> {
                    endSection()
                    version = line.removePrefix("## ").trim().substringBefore(' ').takeIf { Versions.compare(it, it) != null }
                }
                line.startsWith("# ") -> {
                    endSection()
                    version = null
                }
                // (Smaller headings inside a version: their entries go on.)
                line.startsWith("#") -> endItem()
                version == null -> Unit
                line.isBlank() -> endItem()
                line.startsWith("- ") || line.startsWith("* ") -> {
                    endItem()
                    item.append(line.drop(2).trim())
                }
                else -> {
                    val next = line.trim()
                    // (Wrapped lines joined: with a space, except between Chinese or Japanese text.)
                    if (item.isNotEmpty() && !(cjk(item.last()) || cjk(next.first()))) item.append(' ')
                    item.append(next)
                }
            }
        }
        endSection()
        return out
    }

    private val LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")

    /** Chinese and Japanese characters and their punctuation, written without spaces between them. */
    private fun cjk(c: Char) = c in '\u3000'..'\u9fff' || c in '\uf900'..'\ufaff' || c in '\uff00'..'\uffef'

    /** Markdown inline marks dropped: links keep their text, code and emphasis marks go. */
    internal fun plain(text: String): String = LINK.replace(text) { it.groupValues[1] }
        .replace("**", "").replace("__", "").replace("`", "")

    /**
     * What changed from this version up to [release], in [locale]'s language when there is a changelog in it with that
     * version, else in English; null when neither could be read, or has anything since this version (the changelog can come
     * online after the release).
     */
    @WorkerThread
    fun changes(release: Release, locale: Locale): List<Changes>? {
        val key = release.tag + "|" + changelogLanguage(locale)
        lastChanges?.let { (k, v) -> if (k == key) return v }
        // (Without the release itself it is read again the next time.)
        return readChanges(release, locale)?.also { c -> if (c.any { it.version == release.version }) lastChanges = key to c }
    }

    /** The last changelog read: the update page made again (turned, opened again) doesn't download it again. */
    @Volatile private var lastChanges: Pair<String, List<Changes>>? = null

    private fun readChanges(release: Release, locale: Locale): List<Changes>? {
        fun read(language: String): List<Changes>? = runCatching {
            get(URL(changelogUrl(language)), CHANGELOG_MAX_BYTES, CHANGELOG_HOSTS)
                ?.let { changes(it.toString(Charsets.UTF_8), BuildConfig.VERSION_NAME, release.version) }
        }.getOrNull()
        val language = changelogLanguage(locale)
        return newestOf(if (language != "en") read(language) else null, release.version) { read("en") }
    }

    /** [own] when it has [version], else [english], else [own] all the same; null when there is nothing in either. */
    internal fun newestOf(own: List<Changes>?, version: String, english: () -> List<Changes>?): List<Changes>? {
        if (own != null && own.any { it.version == version }) return own
        return english()?.ifEmpty { null } ?: own?.ifEmpty { null }
    }

    // ---- downloading and installing ---------------------------------------------------------------------------------

    /**
     * Downloads [release]'s APK into the cache, reporting [progress] (0..1), and checks it is an update of this app.
     * Throws IOException when it can't be had, [NotAnUpdateException] when it isn't one.
     */
    @WorkerThread
    fun download(ctx: Context, release: Release, progress: (Float) -> Unit): File {
        val dir = File(ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "update.apk")
        var url = URL(release.apk)
        repeat(MAX_REDIRECTS + 1) {
            if (!allowed(url, DOWNLOAD_HOSTS)) throw IOException("address not allowed: ${url.host}")
            val c = open(url)
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    url = URL(url, c.getHeaderField("Location") ?: throw IOException("redirect without a location"))
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
                c.inputStream.use { input -> file.outputStream().use { copy(input, it, release.size, progress) } }
            } finally {
                c.disconnect()
            }
            if (file.length() != release.size) throw IOException("size ${file.length()}, expected ${release.size}")
            if (!isUpdate(ctx, file)) {
                file.delete()
                throw NotAnUpdateException()
            }
            return file
        }
        throw IOException("too many redirects")
    }

    private fun copy(input: InputStream, out: java.io.OutputStream, size: Long, progress: (Float) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        var shown = -1
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > size) throw IOException("larger than the release says")
            out.write(buffer, 0, n)
            val percent = (total * 100 / size).toInt()
            if (percent != shown) {
                shown = percent
                progress(percent / 100f)
            }
        }
    }

    /** Whether [apk] is this app: the same package, a higher version code, signed with the key this one is signed with. */
    @WorkerThread
    fun isUpdate(ctx: Context, apk: File): Boolean {
        val pm = ctx.packageManager
        val theirs = archiveInfo(pm, apk) ?: return false
        val mine = runCatching { installedInfo(pm, ctx.packageName) }.getOrNull() ?: return false
        if (theirs.packageName != ctx.packageName || theirs.longVersionCode <= mine.longVersionCode) return false
        val ours = mine.signingInfo?.apkContentsSigners?.map { it.toByteArray().toList() }?.toSet() ?: return false
        val signing = theirs.signingInfo ?: return false
        // (A key rotated since: ours is in the new key's history.)
        val signers = (if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory)
            ?.map { it.toByteArray().toList() }?.toSet().orEmpty()
        return ours.isNotEmpty() && if (signing.hasMultipleSigners()) signers == ours else ours.all { it in signers }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        else pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)

    @Suppress("DEPRECATION")
    private fun installedInfo(pm: PackageManager, pkg: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        else pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)

    /** Hands [apk] to the system installer (it asks the user to confirm: [confirm]; the result comes to AppUpdateReceiver). */
    @WorkerThread
    fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                // (Mutable: the installer adds the result; the target is our own receiver.)
                val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, AppUpdateReceiver::class.java),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                s.commit(pi.intentSender)
            }
        } catch (t: Throwable) {
            bestEffort { installer.abandonSession(id) }
            throw t
        } finally {
            // (The session holds its own copy.)
            apk.parentFile?.deleteRecursively()
        }
    }

    // ---- network ----------------------------------------------------------------------------------------------------

    private fun allowed(u: URL, hosts: Set<String>) =
        u.protocol == "https" && u.host.lowercase() in hosts && u.userInfo == null && (u.port == -1 || u.port == 443) && u.ref == null

    private fun open(url: URL) = (url.openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        useCaches = false
        // Identifies the app, nothing about the user.
        setRequestProperty("User-Agent", "HomeTint/${BuildConfig.VERSION_NAME}")
        if (url.host in API_HOSTS) setRequestProperty("Accept", "application/vnd.github+json")
    }

    /** [start]'s body when it answers 200 (following up to three redirects on [hosts]), at most [maxBytes]; else null. */
    private fun get(start: URL, maxBytes: Int, hosts: Set<String>): ByteArray? {
        var url = start
        repeat(MAX_REDIRECTS + 1) {
            if (!allowed(url, hosts)) return null
            val c = open(url)
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    url = URL(url, c.getHeaderField("Location") ?: return null)
                    return@repeat
                }
                if (code != HttpURLConnection.HTTP_OK) return null
                return c.inputStream.use { readLimited(it, maxBytes) }
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    private fun readLimited(input: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buffer, 0, n)
        }
    }

    // ---- saved ------------------------------------------------------------------------------------------------------

    internal fun encode(r: Release): String = JSONObject()
        .put("version", r.version).put("tag", r.tag).put("test", r.test).put("apk", r.apk).put("size", r.size)
        .put("published", r.published).put("page", r.page).toString()

    /** A saved release, checked again as GitHub's answer is (else null). */
    internal fun decode(text: String): Release? = runCatching {
        val o = JSONObject(text)
        val r = repo ?: return null
        val tag = o.getString("tag")
        if (!TAG.matches(tag)) return null
        val version = tag.removePrefix("v").removePrefix("V")
        val apk = o.getString("apk")
        if (version != o.getString("version") || apk != "https://github.com/$r/releases/download/$tag/${assetName(version)}") return null
        val size = o.getLong("size").takeIf { it in 1..APK_MAX_BYTES } ?: return null
        val page = o.optString("page").takeIf { it == "https://github.com/$r/releases/tag/$tag" }.orEmpty()
        Release(version, tag, o.optBoolean("test"), apk, size, o.optLong("published"), page)
    }.getOrNull()
}
