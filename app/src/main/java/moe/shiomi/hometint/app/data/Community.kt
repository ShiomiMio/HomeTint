// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import androidx.core.graphics.scale
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.LibraryInfo
import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.format.Limits
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Support
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bestEffort
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str
import java.io.File
import java.io.IOException
import java.lang.ref.SoftReference
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The community libraries (docs/COMMUNITY.md): catalogs on community servers ("sources"), downloading, and signing in
 * with GitHub to upload, delete and report. Not used while switched off in Settings (CommunityFeature.enabled).
 *
 * Everything from a server is untrusted: https only (http only to this device, for a local test server), limited sizes,
 * cleaned text, and a zip must match the size and SHA-256 its catalog states before it reaches the import preview,
 * which then checks it like any other zip. The session a server gives is kept encrypted with a key in the Android
 * Keystore; HomeTint never sees a GitHub password or token.
 */
object Community {
    const val FORMAT = 1
    private const val MAX_CATALOG_BYTES = 4 shl 20
    private const val MAX_PREVIEW_BYTES = 512 shl 10
    private const val PREVIEW_RETRY_MS = 1500L
    private const val MAX_ZIP_BYTES = LibraryZip.MAX_PICTURE_BYTES
    /** An answer of the server's (an account with many libraries, or its export, is a few hundred KB). */
    private const val MAX_RESPONSE_BYTES = 4 shl 20
    private const val MAX_ENTRIES = 5000
    private const val MAX_SOURCES = 20
    private const val MAX_REDIRECTS = 5
    private const val TIMEOUT_MS = 20_000
    private const val KEEP_MS = 7L * 24 * 3600 * 1000
    private const val PREFS = "community"
    private const val KEY_ALIAS = "hometint-community"

    private val SHA256 = Regex("[0-9a-f]{64}")
    /** Longest name shown for a user. */
    const val NAME_MAX = 40

    /** How long an upload may be "Only you" in all, in days, where the server hasn't said (its own default, docs/COMMUNITY.md). */
    const val PRIVATE_DAYS = 30
    /** Longest support page taken from a server. */
    private const val LINK_MAX = 300
    /** A payment code's picture: at most this many bytes downloaded, this many px a side sent. */
    private const val MAX_CODE_BYTES = 4 shl 20
    private const val CODE_SIDE = 1024
    /** An upload's socket send buffer: what has been written is then close to what has left the phone. */
    private const val SEND_BUFFER = 128 shl 10
    private val LOGIN = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?")
    /** A sign-in request's id and GitHub's one-time code as the server makes them (24 random bytes, base64url). */
    private val REQUEST = Regex("[A-Za-z0-9_-]{16,100}")
    private val CODE = Regex("[A-Za-z0-9_-]{16,100}")
    /** The sign-in under way: its source, request, secret and deadline (encrypted). */
    private const val PENDING = "pending_login"

    fun isId(s: String?): Boolean = Safe.communityId(s) != null

    // ---- model -----------------------------------------------------------------------------------------------------

    /** A library in a catalog; every field checked and cleaned. [hidden]: only in the owner's own list. */
    data class Entry(
        val id: String,
        val name: String,
        val author: String,
        val description: String,
        val translations: Map<String, LocalText>,
        val license: String,
        val homepage: String?,
        val version: String,
        val mono: Int,
        val color: Int,
        val size: Long,
        val sha256: String,
        val url: String,
        val previews: List<String>,
        val owner: String?,
        val hidden: Boolean,
        /** How many users like it (only the count is public). */
        val likes: Int = 0,
        /** How its uploader can be supported, if they said: a code's value is its picture's id ([codeUrl]). */
        val support: List<PackSupport.Entry> = emptyList(),
        /** When it was last updated (ms), for sorting. */
        val updated: Long = 0,
        /** Only its uploader sees it (in their own list), until [expires] (ms). */
        val private: Boolean = false,
        val expires: Long = 0,
        /** What each of [previews] is: "cover", "color" or "mono" (a Monet icon: a white glyph). */
        val previewKinds: List<String> = emptyList(),
        /** The name its uploader chose to be shown by, if any. */
        val ownerName: String? = null,
        /** Its uploader is a GitHub user (false: a local account the server's operator added). */
        val github: Boolean = true,
        /** How many people downloaded it (each once a day). */
        val downloads: Long = 0,
        /** The GitHub repository it is published from (in its uploader's own list only). */
        val repo: Repo? = null,
        /** Its uploader's picture, as shown to others ([avatar]); null: their initial is shown. */
        val ownerAvatar: String? = null,
        /** How many recommend it, and how many don't ([Reviews]). */
        val ratingUp: Int = 0,
        val ratingDown: Int = 0,
        /** Its uploader's title ([ROLES]), if any. */
        val ownerRole: String? = null,
        /** It takes wishes ([Wishes]); null at a server without them. */
        val wishes: Boolean? = null,
        /** It takes feedback ([Feedbacks]); null at a server without it. */
        val feedback: Boolean? = null,
        /** How many wished-for apps the version just uploaded may have brought (in the answer to an upload only). */
        val toConfirm: Int = 0,
        /** The same for feedback it may have dealt with. */
        val toFix: Int = 0,
    ) {
        /** Who uploaded it, as shown: the name they chose, else "@" and their GitHub user name. */
        val who: String? get() = ownerName ?: owner?.let { "@$it" }

        fun title(locale: Locale): String = local(locale)?.name ?: name

        fun about(locale: Locale): String = local(locale)?.description ?: description

        private fun local(locale: Locale) = Safe.pickLanguage(translations.keys, locale, "$name $description")?.let { translations[it] }
    }

    /** A library's GitHub repository: "owner/name", the release last taken, when last asked, why the last try failed ("" : it didn't). */
    data class Repo(val name: String, val tag: String, val checked: Long, val error: String)

    /** An author in the authors' list: their counts, their newest library's cover, their picture ([avatar]; null: none shown). */
    data class Author(
        val login: String, val name: String?, val github: Boolean, val libraries: Int, val likes: Int, val downloads: Long,
        val week: Int, val followers: Int, val updated: Long, val cover: String?, val coverKind: String, val avatar: String? = null,
        /** Their title ([ROLES]), if any. */
        val role: String? = null,
    ) {
        val who: String get() = name ?: "@$login"
    }

    /**
     * The signed-in user's profile picture (docs/COMMUNITY.md): [shown] to others (null: none, their initial instead);
     * [choice] "github", "custom" or "none"; the server's copy of their [github] picture and the one they uploaded
     * ([custom]); [locked]: an administrator removed it (no picture, no upload, until allowed again); [hidden] after
     * reports until an administrator looks. Pictures are ids: see [avatar].
     */
    data class Avatar(
        val shown: String? = null, val choice: String = "github", val github: String? = null, val custom: String? = null,
        val locked: Boolean = false, val hidden: Boolean = false,
    ) {
        /** The picture they chose, as they see it themselves (shown to others unless [locked] or [hidden]). */
        val chosen: String? get() = if (locked) null else when (choice) {
            "custom" -> custom
            "none" -> null
            else -> github
        }
    }

    /** The choices of picture a user has ([Avatar.choice]). */
    private val AVATAR_CHOICES = listOf("github", "custom", "none")

    /** An author's page: [author], their bio and contacts, whether the user follows them, their libraries. */
    class AuthorPage(
        val author: Author, val bio: String, val contacts: List<Contacts.Entry>, val following: Boolean, val reportable: Boolean,
        val joined: Long, val entries: List<Entry>, val support: List<PackSupport.Entry>,
    )

    /**
     * [stale]: the server could not be reached, or answered with an error ([refused]); this is the copy from the last
     * visit. [newer]: a later format. [notice]: the server's announcement in this device's language (a change to its
     * privacy policy told in advance, say).
     */
    class Catalog(
        val name: String, val entries: List<Entry>, val stale: Boolean, val newer: Boolean, val privacy: String? = null, val notice: String? = null,
        val refused: ApiException? = null,
    )

    /**
     * Who runs a server and where it keeps data (a country code), told before signing in. [policies]: the version of
     * its policies in force ("" from servers before versions). [available]: false where the service is not offered (the
     * visitor's country or region).
     */
    class Info(val operator: String, val contact: String, val location: String, val policies: String = "", val available: Boolean = true)

    /** [source]'s [Info]; null from servers before it. Thrown when it can't be reached. */
    @WorkerThread
    fun info(source: String): Info? {
        val o = try {
            call(source, "GET", "api/v1/info", null, null)
        } catch (e: ApiException) {
            if (e.status == 404) return null
            throw e
        }
        return Info(Safe.text(o.str("operator"), NAME_MAX), Safe.text(o.str("contact"), 200),
            o.str("location").uppercase().takeIf { it.matches(Regex("[A-Z]{2}")) }.orEmpty(), version(o.str("policies")), o["available"] != false)
    }

    /** Reports the display name of [login] (see [report]). */
    @WorkerThread
    fun reportUser(ctx: Context, source: String, login: String, reason: String, note: String = "") {
        val body = mapOf("reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true))
        authed(ctx, source, "POST", "api/v1/users/$login/report", Json.write(body).toByteArray())
    }

    /**
     * A moderation decision about the user: [kind] "library" ([library], named [name], taken down), "account" (banned),
     * "name", "review" or "reply" (removed); [rule] the rule broken (a report reason, or "repeated"); [note] the admin's
     * note; [appeal] and its [answer] with [status] ("" none yet, "pending", "upheld" (final) or "overturned");
     * [canAppeal] until [appealUntil].
     */
    class Decision(
        val id: String, val kind: String, val library: String, val name: String, val rule: String, val note: String, val at: Long,
        val appealUntil: Long, val canAppeal: Boolean, val status: String, val appeal: String, val answer: String,
    ) {
        /** Not reversed. */
        val standing get() = status != "overturned"
    }

    /**
     * The signed-in user's view: own libraries (hidden ones too), space used, limits. [liked] / [favorites]: the user's
     * likes and kept libraries; [support]: how people can support them; [deleteAt]: when the account is to be deleted
     * (0: not asked); [deleteDays]: how long the server waits before it deletes one. [decisions] about the user;
     * [banned]: their account is; [warned]: a further violation may cost the account.
     */
    class Me(
        val login: String, val admin: Boolean, val used: Long, val quota: Long, val maxSize: Long, val libraries: List<Entry>,
        val liked: Set<String> = emptySet(), val favorites: Set<String> = emptySet(), val support: List<PackSupport.Entry> = emptyList(),
        val deleteAt: Long = 0, val deleteDays: Int = 14, val privateDays: Int = PRIVATE_DAYS,
        /** The name they chose to be shown by ("" when none: their GitHub user name is shown). */
        val name: String = "",
        val decisions: List<Decision> = emptyList(), val banned: Boolean = false, val warned: Boolean = false,
        /** Their display name was reported by enough people: not shown to others until an admin looked. */
        val nameHidden: Boolean = false,
        /** A few lines about them, and how to reach them (public, on their author page). */
        val bio: String = "",
        val contacts: List<Contacts.Entry> = emptyList(),
        /** The authors they follow (user names, lowercase). */
        val following: Set<String> = emptySet(),
        /** The version of the server's policies in force ("" from servers before versions). */
        val policies: String = "",
        val avatar: Avatar = Avatar(),
        /** Their title ([ROLES]), if any. */
        val role: String? = null,
        /** When the site owner asked them to be an admin, waiting for their answer (0: not asked). */
        val adminInvite: Long = 0,
        /** Reviews of their libraries written since they last looked. */
        val newReviews: Int = 0,
        /** Answers from library authors to the user's reviews since they last looked. */
        val newReplies: Int = 0,
        /** What is new of the wishes they made and received; null at a server without wishes. */
        val wishes: Wishes.News? = null,
        /** What is new of the feedback they wrote and received; null at a server without feedback. */
        val feedback: Feedbacks.News? = null,
    )

    /** Where an upload is: making the zip ([progress] over its pictures), sending it, then waiting for the server's checks. */
    enum class UploadStage { PREPARING, SENDING, CHECKING }

    class LoginStart(val request: String, val url: String, val interval: Long, val expiresAt: Long)

    /** The server answered with an error ([code] as in docs/COMMUNITY.md §4, e.g. "no_license", "signed_out"). */
    class ApiException(val code: String, val status: Int) : IOException("$status $code")

    /** The server could not be reached, or did not answer as a community server does. */
    private class UnavailableException(cause: Throwable) : IOException(cause)

    /** A download differs from what the catalog says (size or SHA-256): it is thrown away. */
    class MismatchException : IOException("download does not match the catalog")

    // ---- sources ---------------------------------------------------------------------------------------------------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The address a user typed as a source: https (http only to this device), no user info, ending in "/"; else null. */
    fun normalize(s: String): String? {
        val t = s.trim().let { if (it.endsWith("/")) it else "$it/" }
        val u = runCatching { URL(t) }.getOrNull() ?: return null
        if (u.userInfo != null || u.query != null || u.ref != null || u.host.isNullOrEmpty()) return null
        if (!(u.protocol == "https" || (u.protocol == "http" && u.host == "127.0.0.1"))) return null
        if (t.length > 200 || t.any { it.isWhitespace() || it.isISOControl() }) return null
        return t
    }

    /** The sources: the build's own (if any) first, then the ones the user added. */
    fun sources(ctx: Context): List<String> {
        val added = prefs(ctx).getString("sources", "").orEmpty().split('\n').mapNotNull { normalize(it) }
        return (listOfNotNull(normalize(BuildConfig.COMMUNITY_SERVER)) + added).distinct()
    }

    fun addSource(ctx: Context, address: String): String? {
        val url = normalize(address) ?: return null
        val added = prefs(ctx).getString("sources", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        if (url !in added && added.size < MAX_SOURCES) prefs(ctx).edit { putString("sources", (added + url).joinToString("\n")) }
        return url
    }

    fun removeSource(ctx: Context, url: String) {
        val added = prefs(ctx).getString("sources", "").orEmpty().split('\n').filter { it.isNotEmpty() && it != url }
        prefs(ctx).edit {
            putString("sources", added.joinToString("\n"))
            remove("session:" + key(url))
            remove("login:" + key(url))
        }
    }

    /** The source last chosen, else the first one; null when there is none. */
    fun current(ctx: Context): String? {
        val all = sources(ctx)
        return prefs(ctx).getString("current", null)?.takeIf { it in all } ?: all.firstOrNull()
    }

    fun setCurrent(ctx: Context, url: String) = prefs(ctx).edit { putString("current", url) }

    private fun key(url: String) = hex(MessageDigest.getInstance("SHA-256").digest(url.toByteArray())).take(24)

    private fun dir(ctx: Context, source: String? = null) =
        File(File(ctx.cacheDir, "community"), source?.let(::key) ?: "files").apply { mkdirs() }

    // ---- catalog and downloads -------------------------------------------------------------------------------------

    /** [source]'s catalog: fetched (only re-sent when it changed), else the copy from the last visit, else an error. */
    @WorkerThread
    fun catalog(ctx: Context, source: String): Catalog {
        cleanup(ctx)
        val cached = File(dir(ctx, source), "catalog.json")
        var read: Catalog? = null
        val fresh = runCatching { refreshed(source, "catalog", cached, MAX_CATALOG_BYTES) { read = parse(source, it) } }
        fresh.getOrNull()?.let { return read ?: parse(source, it) }
        val why = fresh.exceptionOrNull()
        if (cached.isFile) bestEffort { return parse(source, cached.readBytes(), stale = true, refused = why as? ApiException) }
        throw why as? ApiException ?: UnavailableException(why ?: IOException("unavailable"))
    }

    /** What `api/v1/`[path] says now: fetched into [cached] when it changed since (and passed [check]), else what is there. */
    private fun refreshed(source: String, path: String, cached: File, max: Int, check: (ByteArray) -> Unit): ByteArray {
        val tag = File(cached.path.removeSuffix(".json") + ".etag")
        val c = open(source, source + "api/v1/$path", etag = tag.takeIf { it.isFile && cached.isFile }?.readText())
        try {
            return when (c.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> cached.readBytes()
                HttpURLConnection.HTTP_OK -> {
                    val b = c.inputStream.use { LibraryZip.readLimited(it, max) } ?: throw IOException("$path too large")
                    check(b)
                    keep(cached, b)
                    val etag = c.getHeaderField("ETag")?.takeIf { it.length <= 100 && it.none(Char::isISOControl) }
                    if (etag != null) keep(tag, etag.toByteArray()) else tag.delete()
                    b
                }
                // (Reached, and refused: the server says why, "region_unsupported" for example.)
                else -> {
                    answer(c)
                    throw IOException("HTTP ${c.responseCode}")
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /**
     * How many of the apps on this device each library of [source]'s catalog has icons for, by its zip's SHA-256 (the apps
     * are matched here: which ones are installed is never sent). Empty at a server that doesn't say.
     */
    @WorkerThread
    fun usable(ctx: Context, source: String): Map<String, Int> {
        val cached = File(dir(ctx, source), "apps.json")
        val bytes = runCatching { refreshed(source, "apps", cached, MAX_CATALOG_BYTES) { Json.obj(it) ?: throw IOException("bad answer") } }
            .getOrElse { if (cached.isFile) runCatching { cached.readBytes() }.getOrNull() else null } ?: return emptyMap()
        val o = Json.obj(bytes) ?: return emptyMap()
        val here = Apps.load(ctx).mapTo(HashSet()) { it.pkg }
        val packages = o.list("packages").map { it in here }
        return o.obj("libraries").orEmpty().entries.take(MAX_ENTRIES).associate { (sha, apps) ->
            sha to (apps as? List<*>).orEmpty().mapNotNullTo(HashSet()) { (it as? Number)?.toInt() }.count { packages.getOrNull(it) == true }
        }
    }

    /** Library [id] as [source]'s catalog had it at the last visit (nothing is fetched). */
    @WorkerThread
    fun remembered(ctx: Context, source: String, id: String): Entry? = remembered(ctx, source)?.firstOrNull { it.id == id }

    /** [source]'s libraries as at the last visit (nothing is fetched); null when it was never visited. */
    @WorkerThread
    fun remembered(ctx: Context, source: String): List<Entry>? {
        val file = File(dir(ctx, source), "catalog.json")
        val version = listOf(file.path, file.lastModified(), file.length())
        lastRead?.get()?.takeIf { it.first == version }?.let { return it.second }
        return runCatching { parse(source, file.readBytes(), stale = true).entries }.getOrNull()?.also { lastRead = SoftReference(version to it) }
    }

    /** The catalog [remembered] read last, by its file as it was then: several pages ask for it one after the other. */
    @Volatile private var lastRead: SoftReference<Pair<List<Any>, List<Entry>>>? = null

    /**
     * Libraries installed from a catalog whose copy from the last visit (nothing is fetched) lists a newer version:
     * library id -> its source and catalog entry. Only the source a library came from counts: an entry's id is public,
     * so any other source could list it with files of its own.
     */
    @WorkerThread
    fun cachedUpdates(ctx: Context, libraries: List<LibraryRef>): Map<String, Pair<String, Entry>> {
        val mine = libraries.filter { it.community != null }
        if (mine.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Pair<String, Entry>>()
        for (source in sources(ctx)) {
            for (e in remembered(ctx, source) ?: continue) {
                if (e.hidden) continue
                for (lib in mine) {
                    if (lib.community != e.id || lib.id in out || cameFrom(ctx, lib) != source) continue
                    val c = moe.shiomi.hometint.format.Versions.compare(e.version, lib.version)
                    if (if (c != null) c > 0 else e.version != lib.version) out[lib.id] = source to e
                }
            }
        }
        return out
    }

    /**
     * The source community library [lib] was installed from: the build's own unless another was kept with it (the first
     * one, in a build without its own).
     */
    fun cameFrom(ctx: Context, lib: LibraryRef): String? = lib.communitySource ?: sources(ctx).firstOrNull()

    /** The sources (of those still here) that [libraries] installed from a catalog came from. */
    fun sourcesFor(ctx: Context, libraries: List<LibraryRef>): List<String> {
        val from = libraries.filter { it.community != null }.mapNotNullTo(HashSet()) { cameFrom(ctx, it) }
        return sources(ctx).filter { it in from }
    }

    /** The last zips downloaded, newest first: "<entry id> <source>" a line. */
    private const val GOT = "got"
    private const val GOT_MAX = 20

    /** Entry [id]'s zip was got from [source]: the library installed from it keeps that ([downloadedFrom]). */
    @Synchronized
    private fun got(ctx: Context, id: String, source: String) {
        val others = prefs(ctx).getString(GOT, "").orEmpty().split('\n').filter { it.isNotEmpty() && !it.startsWith("$id ") }
        prefs(ctx).edit { putString(GOT, (listOf("$id $source") + others).take(GOT_MAX).joinToString("\n")) }
    }

    /**
     * Where entry [id]'s zip was last downloaded from, as a library installed from it keeps it
     * ([LibraryRef.communitySource]): null for the build's own source.
     */
    fun downloadedFrom(ctx: Context, id: String): String? =
        prefs(ctx).getString(GOT, "").orEmpty().split('\n').firstOrNull { it.startsWith("$id ") }?.substringAfter(' ')
            ?.takeIf { it != normalize(BuildConfig.COMMUNITY_SERVER) }

    internal fun parse(source: String, bytes: ByteArray, stale: Boolean = false, refused: ApiException? = null): Catalog {
        val o = Json.obj(bytes) ?: throw IOException("not a catalog")
        val format = o.int("format")
        if (format < 1) throw IOException("not a HomeTint community catalog")
        val seen = HashSet<String>()
        val entries = o.list("libraries").take(MAX_ENTRIES).mapNotNull { entry(source, it.asObject()) }.filter { seen.add(it.id) }
        val name = Safe.text(o.str("name"), Limits.NAME_MAX).ifEmpty { URL(source).host }
        return Catalog(name, entries, stale, format > FORMAT, fileUrl(source, o.str("privacy")), notice(o["notice"].asObject()), refused)
    }

    /** The announcement's text in this device's language (its own, its language, English, then any), while it lasts. */
    private fun notice(o: Map<String, Any?>?): String? {
        if (o == null || o.long("until") < System.currentTimeMillis()) return null
        val text = (o["text"] as? Map<*, *>)?.entries?.mapNotNull { (k, v) -> (k as? String)?.let { key -> (v as? String)?.let { key to it } } }?.toMap().orEmpty()
        val locale = java.util.Locale.getDefault()
        val tag = locale.toLanguageTag()
        // (Chinese by script: zh-TW, zh-HK and zh-MO read Traditional.)
        val script = if (locale.language == "zh") (if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-Hant" else "zh-CN") else null
        val pick = text[tag] ?: script?.let { text[it] } ?: text[locale.language] ?: text["en"] ?: text.values.firstOrNull()
        return pick?.let { Safe.text(it, 500, multiline = true) }?.ifEmpty { null }
    }

    private fun entry(source: String, e: Map<String, Any?>?): Entry? {
        if (e == null) return null
        val id = e.str("id").takeIf(::isId) ?: return null
        val name = Safe.text(e.str("name"), Limits.NAME_MAX).ifEmpty { return null }
        val sha = e.str("sha256").lowercase(Locale.ROOT).takeIf { SHA256.matches(it) } ?: return null
        val size = e.long("size", -1).takeIf { it in 1..MAX_ZIP_BYTES } ?: return null
        val url = fileUrl(source, e.str("url")) ?: return null
        return Entry(
            id = id,
            name = name,
            author = Safe.text(e.str("author"), Limits.AUTHOR_MAX),
            description = Safe.text(e.str("description"), Limits.DESCRIPTION_MAX, multiline = true),
            translations = LibraryInfo.translations(e["translations"].asObject()),
            license = Safe.text(e.str("license"), Limits.LICENSE_MAX),
            homepage = Safe.https(e.str("homepage")),
            version = Safe.text(e.str("version"), Limits.VERSION_MAX),
            mono = e.int("mono").coerceIn(0, Config.MAX_LIBRARY_ICONS),
            color = e.int("color").coerceIn(0, Config.MAX_LIBRARY_ICONS),
            size = size,
            sha256 = sha,
            url = url,
            previews = e.list("previews").take(4).mapNotNull { fileUrl(source, it as? String) },
            owner = e.str("owner").takeIf { LOGIN.matches(it) },
            likes = e.long("likes").coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            support = support(e),
            updated = e.long("updated").coerceAtLeast(0),
            hidden = e.bool("hidden"),
            private = e.bool("private"),
            expires = e.long("expires").coerceAtLeast(0),
            previewKinds = e.list("previewKinds").take(4).map { k -> (k as? String)?.takeIf { it in setOf("cover", "color", "mono") } ?: "color" },
            ownerName = Safe.text(e.str("ownerName"), NAME_MAX).ifEmpty { null },
            github = e["github"] != false,
            downloads = e.long("downloads").coerceAtLeast(0),
            repo = e["repo"].asObject()?.let { r ->
                val name = r.str("name").takeIf { it.length <= 140 && REPO.matches(it) } ?: return@let null
                Repo(name, Safe.text(r.str("tag"), 100), r.long("checked").coerceAtLeast(0), r.str("error").takeIf { it.length <= 40 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' } }.orEmpty())
            },
            ownerAvatar = avatarId(source, e.str("ownerAvatar")),
            ratingUp = e["ratings"].asObject()?.int("up")?.coerceAtLeast(0) ?: 0,
            ratingDown = e["ratings"].asObject()?.int("down")?.coerceAtLeast(0) ?: 0,
            ownerRole = e.str("ownerRole").takeIf { it in ROLES },
            wishes = e["wishes"] as? Boolean,
            feedback = e["feedback"] as? Boolean,
        )
    }

    /** A contact as the server sent it, checked as where it is typed in; null if it isn't one. */
    private fun contact(o: Map<String, Any?>?): Contacts.Entry? = o?.let { Contacts.entry(it.str("kind"), it.str("label"), it.str("value")) }

    internal fun author(source: String, o: Map<String, Any?>?): Author? {
        if (o == null) return null
        val login = o.str("login").takeIf { LOGIN.matches(it) } ?: return null
        return Author(
            login = login, name = Safe.text(o.str("name"), NAME_MAX).ifEmpty { null }, github = o["github"] != false,
            libraries = o.int("libraries").coerceAtLeast(0), likes = o.long("likes").coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            downloads = o.long("downloads").coerceAtLeast(0), week = o.int("week").coerceAtLeast(0),
            followers = o.int("followers").coerceAtLeast(0), updated = o.long("updated").coerceAtLeast(0),
            cover = fileUrl(source, o.str("cover").ifEmpty { null }),
            coverKind = o.str("coverKind").takeIf { it in setOf("cover", "color", "mono") } ?: "color",
            avatar = avatarId(source, o.str("avatar")),
            role = o.str("role").takeIf { it in ROLES },
        )
    }

    /**
     * The authors at [source], ranked by [sort] ("popular", "likes", "downloads", "followers", "libraries", "new"), up to
     * [AUTHORS_MAX]: searched here, on the device (what is typed never leaves it, as with the catalog).
     */
    @WorkerThread
    fun authors(ctx: Context, source: String, sort: String): List<Author> {
        require(sort.all { it in 'a'..'z' })
        val out = ArrayList<Author>()
        while (out.size < AUTHORS_MAX) {
            val o = call(source, "GET", "api/v1/authors?sort=$sort&limit=100&offset=${out.size}", null, session(ctx, source))
            val page = o.list("authors").take(100).mapNotNull { author(source, it.asObject()) }
            out += page
            if (page.size < 100 || out.size >= o.int("total")) break
        }
        return out.distinctBy { it.login.lowercase() }
    }

    /** Authors read for the list at most. */
    private const val AUTHORS_MAX = 2000

    /** Author [login]'s page at [source]. */
    @WorkerThread
    fun author(ctx: Context, source: String, login: String): AuthorPage {
        require(LOGIN.matches(login))
        val o = call(source, "GET", "api/v1/authors/$login", null, session(ctx, source))
        val a = author(source, o) ?: throw IOException("not an author")
        return AuthorPage(
            author = a, bio = Safe.text(o.str("bio"), BIO_MAX, multiline = true),
            contacts = o.list("contacts").take(CONTACTS_MAX).mapNotNull { contact(it.asObject()) },
            following = o.bool("following"), reportable = o.bool("reportable"), joined = o.long("joined").coerceAtLeast(0),
            entries = o.list("entries").take(MAX_ENTRIES).mapNotNull { entry(source, it.asObject()) }.distinctBy { it.id },
            support = support(o),
        )
    }

    /** Follows (or stops following) author [login]; how many follow them now. */
    @WorkerThread
    fun follow(ctx: Context, source: String, login: String, on: Boolean): Int {
        require(LOGIN.matches(login))
        return authed(ctx, source, if (on) "PUT" else "DELETE", "api/v1/authors/$login/follow", if (on) ByteArray(0) else null).int("followers")
    }

    /** Sets the user's bio and contacts (public, on their author page); as the server now has them. */
    @WorkerThread
    fun setProfile(ctx: Context, source: String, bio: String, contacts: List<Contacts.Entry>): Pair<String, List<Contacts.Entry>> {
        val body = mapOf("bio" to Safe.text(bio, BIO_MAX, multiline = true),
            "contacts" to contacts.take(CONTACTS_MAX).map { mapOf("kind" to it.kind.id, "label" to it.label, "value" to it.value) })
        val o = authed(ctx, source, "PUT", "api/v1/me/profile", Json.write(body).toByteArray())
        return Safe.text(o.str("bio"), BIO_MAX, multiline = true) to o.list("contacts").take(CONTACTS_MAX).mapNotNull { contact(it.asObject()) }
    }

    /** "owner/name" from what was typed (or the repository's github.com address); null if it is neither. */
    private fun repoName(s: String): String? {
        val t = s.trim().removePrefix("https://").removePrefix("github.com/").removeSuffix("/").removeSuffix(".git")
        return t.takeIf { it.length <= 140 && REPO.matches(it) && !it.endsWith("/.") && !it.endsWith("/..") }
    }

    /** One of the user's own public GitHub repositories: "owner/name", whether it is a fork, the library it feeds (if linked). */
    data class GithubRepo(val name: String, val fork: Boolean, val library: String?)

    /** The signed-in user's own public GitHub repositories, last pushed first, to choose one to link. */
    @WorkerThread
    fun myRepos(ctx: Context, source: String): List<GithubRepo> =
        authed(ctx, source, "GET", "api/v1/me/repos", null).list("repos").take(100).mapNotNull { it.asObject() }.mapNotNull { r ->
            val name = r.str("name").takeIf { it.length <= 140 && REPO.matches(it) } ?: return@mapNotNull null
            GithubRepo(name, r.bool("fork"), r.str("library").takeIf(::isId))
        }

    /** Publishes a new library from GitHub repository [repo]'s latest release, kept up to date from it. */
    @WorkerThread
    fun publishRepo(ctx: Context, source: String, repo: String, private: Boolean): Entry {
        val o = authed(ctx, source, "POST", "api/v1/repos", Json.write(mapOf("repo" to repo, "private" to private)).toByteArray())
        return entry(source, o["library"].asObject()) ?: throw IOException("bad answer")
    }

    /** Library [id] comes from GitHub repository [repo] from now on (its latest release taken at once). */
    @WorkerThread
    fun linkRepo(ctx: Context, source: String, id: String, repo: String): Entry {
        require(isId(id))
        val o = authed(ctx, source, "PUT", "api/v1/libraries/$id/repo", Json.write(mapOf("repo" to repo)).toByteArray())
        return entry(source, o["library"].asObject()) ?: throw IOException("bad answer")
    }

    @WorkerThread
    fun unlinkRepo(ctx: Context, source: String, id: String) {
        require(isId(id))
        authed(ctx, source, "DELETE", "api/v1/libraries/$id/repo", null)
    }

    /** Asks library [id]'s repository for a new release now; whether one was taken. */
    @WorkerThread
    fun syncRepo(ctx: Context, source: String, id: String): Boolean {
        require(isId(id))
        return authed(ctx, source, "POST", "api/v1/libraries/$id/repo/sync", ByteArray(0)).bool("updated")
    }

    /** A bio's length, and contacts, at most (as the server keeps them). */
    const val BIO_MAX = 300
    const val CONTACTS_MAX = Contacts.MAX_ENTRIES
    private val REPO = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?/[A-Za-z0-9._-]{1,100}")

    /**
     * The ways to support someone a server gave ("support"), each checked as where they are typed in; from a server
     * before them, its one "tip" link as a page named after its host.
     */
    private fun support(o: Map<String, Any?>): List<PackSupport.Entry> {
        val list = o.list("support").take(Support.MAX_ENTRIES).mapNotNull { v ->
            val m = v.asObject() ?: return@mapNotNull null
            val kind = PackSupport.Kind.of(m.str("kind")) ?: return@mapNotNull null
            val label = Support.label(m.str("label")).ifEmpty { return@mapNotNull null }
            val value = when (kind) {
                PackSupport.Kind.CODE -> m.str("value").takeIf { SHA256.matches(it) }
                PackSupport.Kind.ADDRESS -> Support.address(m.str("value"))
                PackSupport.Kind.PAGE -> Safe.https(m.str("value"))?.takeIf { it.length <= LINK_MAX }
                PackSupport.Kind.QR -> Support.qr(m.str("value"))
            } ?: return@mapNotNull null
            PackSupport.Entry(kind, label, value)
        }
        if (list.isNotEmpty() || o.containsKey("support")) return list
        val tip = Safe.https(o.str("tip"))?.takeIf { it.length <= LINK_MAX } ?: return emptyList()
        val host = runCatching { URL(tip).host }.getOrNull()?.removePrefix("www.").orEmpty()
        return listOf(PackSupport.Entry(PackSupport.Kind.PAGE, Support.label(host).ifEmpty { "Link" }, tip))
    }

    /**
     * The picture [e] is shown with, [px] square: its cover; else up to four of its previews in a 2 × 2 grid, Monet ones
     * drawn in the app's colours (as installed libraries' pictures are made). Null when none can be had. [mine]: one of
     * the user's own uploads, whose previews are asked for with their session (a private or hidden library's are theirs
     * alone); others' are asked for without one, as anyone may.
     */
    @WorkerThread
    fun picture(ctx: Context, source: String, e: Entry, px: Int, mine: Boolean = false): Bitmap? {
        if (e.previews.isEmpty()) return null
        val session = if (mine) session(ctx, source) else null
        if (e.previewKinds.firstOrNull() == "cover") return preview(ctx, source, e.previews[0], px, session)
        val pictures = e.previews.take(4).mapIndexedNotNull { i, url ->
            val mono = e.previewKinds.getOrNull(i) == "mono"
            previewPicture(ctx, source, url, mono, session)?.let { it to mono }
        }
        return Covers.forPictures(ctx, pictures, px)
    }

    /** One preview as a PNG of our own (kept a week): a colour picture, or a Monet icon's mask. */
    @WorkerThread
    private fun previewPicture(ctx: Context, source: String, url: String, mono: Boolean, session: String? = null): Bitmap? {
        val f = File(dir(ctx), "preview-" + (if (mono) "m-" else "") + hex(MessageDigest.getInstance("SHA-256").digest(url.toByteArray())).take(32) + ".png")
        if (!f.isFile) {
            val bytes = previewBytes(source, url, session) ?: return null
            val png = (if (mono) Libraries.normalize(bytes) else Libraries.normalizeColor(bytes)) ?: return null
            if (!keep(f, png)) return BitmapFactory.decodeByteArray(png, 0, png.size)
        }
        return BitmapFactory.decodeFile(f.path)
    }

    /**
     * The picture at [url]; null when it fails. Asked for once more where the server had too many requests at once (503):
     * a moment later rather than after its Retry-After, as pictures are sent in moments.
     */
    @WorkerThread
    private fun previewBytes(source: String, url: String, session: String?): ByteArray? = runCatching {
        repeat(2) { n ->
            if (n > 0) Thread.sleep(PREVIEW_RETRY_MS)
            val c = open(source, url, session = session)
            try {
                if (c.responseCode == HttpURLConnection.HTTP_OK) return c.inputStream.use { LibraryZip.readLimited(it, MAX_PREVIEW_BYTES) }
                if (c.responseCode != HttpURLConnection.HTTP_UNAVAILABLE) return null
            } finally {
                c.disconnect()
            }
        }
        null
    }.getOrNull()

    /** One icon of a library as its page shows it ([url], [mono]: a Monet one, drawn in the app's colours), [px] square. */
    @WorkerThread
    fun icon(ctx: Context, source: String, url: String, mono: Boolean, px: Int): Bitmap? =
        previewPicture(ctx, source, url, mono)?.let { Covers.forPictures(ctx, listOf(it to mono), px) }

    /**
     * [bytes] as cache file [f], whole: written to a file of its own (several pages may fetch the same picture at once)
     * and moved into place in one step. False when it couldn't be kept (the caller uses the bytes it has).
     */
    private fun keep(f: File, bytes: ByteArray): Boolean {
        val tmp = runCatching { File.createTempFile(f.name + ".", ".tmp", f.parentFile) }.getOrNull() ?: return false
        return try {
            tmp.writeBytes(bytes)
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Exception) {
            false
        } finally {
            tmp.delete()
        }
    }

    /** Where payment code [id]'s picture is at [source] (named by its SHA-256, docs/COMMUNITY.md §4). */
    fun codeUrl(source: String, id: String): String = source + "files/code-$id.png"

    /**
     * Payment code [id] from [source], at most [max] px a side: downloaded once (its SHA-256 must be its id, so it is
     * the very picture its owner gave) and kept a week; null if it can't be had.
     */
    @WorkerThread
    fun code(ctx: Context, source: String, id: String, max: Int = CODE_SIDE): Bitmap? {
        if (!SHA256.matches(id)) return null
        val f = File(dir(ctx), "code-$id.png")
        // (The copy kept here when there is one; else downloaded, and decoded from what came even if it can't be kept.)
        val bytes = runCatching { f.takeIf { it.isFile }?.readBytes() }.getOrNull()?.takeIf { hex(MessageDigest.getInstance("SHA-256").digest(it)) == id }
            ?: run {
                val got = runCatching {
                    val c = open(source, codeUrl(source, id))
                    try {
                        if (c.responseCode == HttpURLConnection.HTTP_OK) c.inputStream.use { LibraryZip.readLimited(it, MAX_CODE_BYTES) } else null
                    } finally {
                        c.disconnect()
                    }
                }.getOrNull() ?: return null
                if (hex(MessageDigest.getInstance("SHA-256").digest(got)) != id) return null
                keep(f, got)
                got
            }
        return runCatching { Libraries.decodeSampled(bytes, max) }.getOrNull()
    }

    /** Where profile picture [id] is at [source] (named by its SHA-256, docs/COMMUNITY.md §4). */
    fun avatarUrl(source: String, id: String): String = source + "files/avatar-$id.png"

    private val AVATAR_PATH = Regex(".*/files/avatar-([0-9a-f]{64})\\.png")

    /**
     * A profile picture's address as a server gives it, as the picture's id (its SHA-256), or null: only an address a
     * catalog may name ([fileUrl]) of an avatar file. Only the id is kept: the picture is always fetched from the source
     * in use ([avatarUrl]) and checked against it.
     */
    internal fun avatarId(source: String, s: String?): String? {
        val url = fileUrl(source, s) ?: return null
        val path = runCatching { URL(url).path }.getOrNull() ?: return null
        return AVATAR_PATH.matchEntire(path)?.groupValues?.get(1)
    }

    /** The profile picture fields of an answer about the user themselves ("me", and the answers to changing it). */
    internal fun avatarOf(source: String, o: Map<String, Any?>): Avatar = Avatar(
        shown = avatarId(source, o.str("avatar")),
        choice = o.str("avatarChoice").takeIf { it in AVATAR_CHOICES } ?: "github",
        github = avatarId(source, o.str("githubAvatar")),
        custom = avatarId(source, o.str("customAvatar")),
        locked = o.bool("avatarLocked"),
        hidden = o.bool("avatarHidden"),
    )

    /**
     * Profile picture [id]'s file from [source]: downloaded once (its SHA-256 must be its id: the very picture the
     * server drew) and kept a week after it was last used; null if it can't be had.
     */
    @WorkerThread
    private fun avatarFile(ctx: Context, source: String, id: String): File? {
        if (!SHA256.matches(id)) return null
        val f = File(dir(ctx), "avatar-$id.png")
        if (f.isFile) return f.also { it.setLastModified(System.currentTimeMillis()) }
        val bytes = runCatching {
            val c = open(source, avatarUrl(source, id))
            try {
                if (c.responseCode == HttpURLConnection.HTTP_OK) c.inputStream.use { LibraryZip.readLimited(it, MAX_PREVIEW_BYTES) } else null
            } finally {
                c.disconnect()
            }
        }.getOrNull() ?: return null
        if (hex(MessageDigest.getInstance("SHA-256").digest(bytes)) != id) return null
        return f.takeIf { keep(it, bytes) }
    }

    /** Profile picture [id] from [source], [px] square (its middle square, if it isn't one); null if it can't be had. */
    @WorkerThread
    fun avatar(ctx: Context, source: String, id: String, px: Int): Bitmap? {
        val f = avatarFile(ctx, source, id) ?: return null
        val b = Libraries.decodeSampled(f.readBytes(), px) ?: return null
        val (x, y, side) = AvatarPicture.middleSquare(b.width, b.height)
        val square = if (side == b.width && side == b.height) b else Bitmap.createBitmap(b, x, y, side, side)
        return if (side == px) square else square.scale(px, px)
    }

    /** Profile picture [id]'s PNG as the server keeps it (to upload it again: Undo after deleting it); null if it can't be had. */
    @WorkerThread
    fun avatarBytes(ctx: Context, source: String, id: String): ByteArray? = avatarFile(ctx, source, id)?.readBytes()

    /** A file the catalog names: https anywhere (a server may use a CDN), or on the source itself; else null. */
    internal fun fileUrl(source: String, s: String?): String? {
        if (s.isNullOrEmpty() || s.length > 500) return null
        val u = runCatching { URL(s) }.getOrNull() ?: return null
        if (u.userInfo != null || s.any { it.isWhitespace() || it.isISOControl() }) return null
        return s.takeIf { u.protocol == "https" || sameOrigin(URL(source), u) }
    }

    private fun sameOrigin(a: URL, b: URL) = a.protocol == b.protocol && a.host.equals(b.host, true) && a.port == b.port

    /** A library larger than this is asked about before it is downloaded over a metered network ([asksFirst]). */
    internal const val LARGE_BYTES = 64L shl 20

    /**
     * Whether downloading [e] is asked about first: it is large, its zip isn't here yet and the network is [metered]
     * (mobile data, a hotspot).
     */
    fun asksFirst(ctx: Context, e: Entry, metered: () -> Boolean = { LibraryUpdates.isMetered(ctx, offline = false) }): Boolean =
        e.size > LARGE_BYTES && File(dir(ctx), "${e.sha256}.zip").length() != e.size && metered()

    /**
     * [e]'s zip in the cache: downloaded unless a checked copy is already there. Its size and SHA-256 must be the
     * catalog's, or it is thrown away ([MismatchException]). [progress] gets 0..1.
     */
    @WorkerThread
    fun download(ctx: Context, source: String, e: Entry, progress: (Float) -> Unit): File {
        val dir = dir(ctx)
        val f = File(dir, "${e.sha256}.zip")
        if (f.isFile && f.length() == e.size && sha256(f) == e.sha256) {
            got(ctx, e.id, source)
            return f.also { it.setLastModified(System.currentTimeMillis()) }
        }
        // (A file of its own for each download: two at once of the same library each hash what they themselves wrote.)
        val part = File.createTempFile("${e.sha256}.", ".part", dir)
        try {
            // (Public libraries need no sign-in; a session, when there is one, goes along, to the source itself only:
            // the user's own private libraries, and more downloads a day.)
            val session = session(ctx, source)
            val c = try {
                open(source, e.url, session = session)
            } catch (x: IOException) {
                if (x is ApiException) throw x
                throw UnavailableException(x)
            }
            try {
                if (c.responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    // (Signed in: the session ended. Signed out: the day's allowance without an account is used up.)
                    if (session != null) forget(ctx, source)
                    throw ApiException("signed_out", 401)
                }
                if (c.responseCode == 429) throw ApiException("rate_limited", 429)
                if (c.responseCode != HttpURLConnection.HTTP_OK) {
                    // (What the server says first: a library taken down meanwhile isn't a lost connection.)
                    answer(c)
                    throw UnavailableException(IOException("HTTP ${c.responseCode}"))
                }
                if (c.contentLengthLong > e.size) throw MismatchException()
                val md = MessageDigest.getInstance("SHA-256")
                var total = 0L
                try {
                    c.inputStream.use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > e.size) throw MismatchException()
                                md.update(buf, 0, n)
                                out.write(buf, 0, n)
                                progress(total.toFloat() / e.size)
                            }
                        }
                    }
                } catch (x: MismatchException) {
                    throw x
                } catch (x: IOException) {
                    throw UnavailableException(x)
                }
                if (total != e.size || hex(md.digest()) != e.sha256) throw MismatchException()
            } finally {
                c.disconnect()
            }
            try {
                java.nio.file.Files.move(part.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            } catch (x: Exception) {
                throw IOException("could not keep the download", x)
            }
            got(ctx, e.id, source)
            return f
        } finally {
            part.delete()
        }
    }

    /** The address the import preview reads [file] from (the app's own file provider). */
    fun uriOf(ctx: Context, file: File): android.net.Uri =
        androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)

    /** A preview image at [px], drawn again as a PNG of our own (kept a week); null when it fails. [mono]: a mask. */
    @WorkerThread
    fun preview(ctx: Context, source: String, url: String, px: Int, session: String? = null): Bitmap? {
        val f = File(dir(ctx), "preview-" + hex(MessageDigest.getInstance("SHA-256").digest(url.toByteArray())).take(32) + ".png")
        if (!f.isFile) {
            val bytes = previewBytes(source, url, session) ?: return null
            val png = Libraries.normalizeColor(bytes) ?: return null
            if (!keep(f, png)) return BitmapFactory.decodeByteArray(png, 0, png.size)?.let { if (it.width == px) it else it.scale(px, px) }
        }
        return BitmapFactory.decodeFile(f.path)?.let { if (it.width == px) it else it.scale(px, px) }
    }

    private fun cleanup(ctx: Context) {
        val now = System.currentTimeMillis()
        dir(ctx).listFiles()?.forEach { if (now - it.lastModified() > KEEP_MS) it.delete() }
    }

    // ---- signing in ------------------------------------------------------------------------------------------------

    /** Who is signed in at [source] (the GitHub user name), or null. */
    fun login(ctx: Context, source: String): String? =
        prefs(ctx).getString("login:" + key(source), null)?.takeIf { session(ctx, source) != null }

    private fun session(ctx: Context, source: String): String? =
        prefs(ctx).getString("session:" + key(source), null)?.let { runCatching { decrypt(it) }.getOrNull() }

    /**
     * Starts signing in at [source] (docs/COMMUNITY.md §3): a secret made here and kept here (encrypted), only its hash
     * sent (PKCE, RFC 7636), with this app's link scheme for the way back. Returns the page to open in the browser.
     * The session comes from [finishLogin] when the browser hands back GitHub's one-time code, with the secret.
     */
    @WorkerThread
    fun startLogin(ctx: Context, source: String): LoginStart {
        val verifier = Base64.encodeToString(ByteArray(48).also(SecureRandom()::nextBytes), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val o = call(source, "POST", "api/v1/login", Json.write(mapOf("challenge" to challenge, "app" to ctx.packageName)).toByteArray(), null)
        val request = o.str("request").takeIf { REQUEST.matches(it) } ?: throw IOException("bad answer")
        val url = o.str("url").takeIf { it == source + "login/" + request } ?: throw IOException("bad answer")
        val interval = o.long("interval", 2).coerceIn(1, 10)
        val until = System.currentTimeMillis() + o.long("expires", 600).coerceIn(60, 1800) * 1000
        // One sign-in at a time: a new one replaces any left over.
        prefs(ctx).edit {
            putString(PENDING, encrypt(Json.write(mapOf("source" to source, "request" to request, "verifier" to verifier, "until" to until))))
        }
        return LoginStart(request, url, interval * 1000, until)
    }

    /** How the sign-in [request] is going: [LoginState.CONFIRMED] once GitHub said yes (the app is about to come back). */
    @WorkerThread
    fun pollLogin(source: String, request: String): LoginState {
        val c = open(source, source + "api/v1/login/$request", "POST", ByteArray(0))
        try {
            if (c.responseCode == HttpURLConnection.HTTP_ACCEPTED) {
                val o = runCatching { answer(c) }.getOrDefault(emptyMap())
                return if (o.bool("confirmed")) LoginState.CONFIRMED else LoginState.PENDING
            }
            answer(c)
            return LoginState.PENDING
        } finally {
            c.disconnect()
        }
    }

    enum class LoginState { PENDING, CONFIRMED }

    /** A sign-in [request] finished (or failed) by the link back from the browser: for the page that waits on it. */
    class LoginResult(val source: String, val request: String, val login: String?, val error: Throwable?)

    /**
     * The last result of this app's own sign-in (the return link runs in its own activity; the waiting page collects
     * this). Refused links never land here, so they can't replace a result the page hasn't collected yet.
     */
    val loginResults = kotlinx.coroutines.flow.MutableStateFlow<LoginResult?>(null)

    private val loginLock = Any()

    /**
     * The browser came back with [request] and GitHub's one-time [code]: they are traded, with the secret kept at
     * [startLogin], for a session. A link for a sign-in this app didn't start (someone else's link) is refused
     * ("elsewhere") and the code is never sent anywhere.
     */
    @WorkerThread
    fun finishLogin(ctx: Context, request: String, code: String): LoginResult {
        // The sign-in is taken out before its code is traded, under one lock: a second delivery of the same link (the
        // return page made again, the link opened twice) finds nothing and is refused instead of redeeming twice.
        val (pending, ours) = synchronized(loginLock) {
            val p = prefs(ctx).getString(PENDING, null)?.let { runCatching { Json.obj(decrypt(it).toByteArray()) }.getOrNull() }
            val ours = p != null && p.str("request") == request && REQUEST.matches(request) && CODE.matches(code)
            if (ours) prefs(ctx).edit(commit = true) { remove(PENDING) }
            p to ours
        }
        val source = pending?.str("source").orEmpty()
        // (A refused link leaves this app's own sign-in, if one is under way, as it was, and isn't posted.)
        if (pending == null || !ours) return LoginResult(source, request, null, ApiException("elsewhere", 0))
        val result = if (System.currentTimeMillis() > pending.long("until", 0)) LoginResult(source, request, null, ApiException("expired", 410))
        else try {
            val body = Json.write(mapOf("code" to code, "verifier" to pending.str("verifier"))).toByteArray()
            // (Just back from the browser the app may still be cut off the network (ColorOS does that): tried a few times
            // before the sign-in, which GitHub has confirmed already, is given up.)
            val o = retrying(REDEEM_WAITS) { call(source, "POST", "api/v1/login/$request/redeem", body, null) }
            val login = o.str("login").takeIf { LOGIN.matches(it) } ?: throw IOException("bad answer")
            val session = o.str("session").takeIf { it.length in 16..200 } ?: throw IOException("bad answer")
            prefs(ctx).edit {
                putString("session:" + key(source), encrypt(session))
                putString("login:" + key(source), login)
            }
            LoginResult(source, request, login, null)
        } catch (e: IOException) {
            LoginResult(source, request, null, e)
        }
        loginResults.value = result
        return result
    }

    /** How long to wait before each further try at trading the code (ms). */
    private val REDEEM_WAITS = listOf(1000L, 2000L, 4000L)

    /** No further try once this much time has gone by (ns): each may take until its timeout, and the user is waiting. */
    private const val RETRY_FOR = 15_000_000_000L

    /** [block], tried again after each of [waits] while the server isn't reached (what it answers is final). */
    internal fun <T> retrying(waits: List<Long>, block: () -> T): T {
        val from = System.nanoTime()
        for (wait in waits) {
            try {
                return block()
            } catch (e: IOException) {
                if (e is ApiException || System.nanoTime() - from > RETRY_FOR) throw e
                Thread.sleep(wait)
            }
        }
        return block()
    }

    @WorkerThread
    fun logout(ctx: Context, source: String) {
        session(ctx, source)?.let { s -> bestEffort { call(source, "POST", "api/v1/logout", ByteArray(0), s) } }
        forget(ctx, source)
    }

    private fun forget(ctx: Context, source: String) = prefs(ctx).edit {
        remove("session:" + key(source))
        remove("login:" + key(source))
    }

    /** The signed-in user's own view; signed out ([ApiException] "signed_out") forgets the session. */
    @WorkerThread
    fun me(ctx: Context, source: String): Me {
        val o = authed(ctx, source, "GET", "api/v1/me", null)
        return Me(
            login = o.str("login"), admin = o.bool("admin"), used = o.long("used"), quota = o.long("quota"),
            maxSize = o.long("maxSize"), libraries = o.list("libraries").take(MAX_ENTRIES).mapNotNull { entry(source, it.asObject()) }.distinctBy { it.id },
            liked = o.list("liked").filterIsInstance<String>().filter(::isId).toSet(),
            favorites = o.list("favorites").filterIsInstance<String>().filter(::isId).toSet(),
            support = support(o), deleteAt = o.long("deleteAt").coerceAtLeast(0),
            deleteDays = o.int("deleteDays").takeIf { it in 1..365 } ?: 14,
            privateDays = o.int("privateDays").takeIf { it in 1..365 } ?: PRIVATE_DAYS,
            name = Safe.text(o.str("name"), NAME_MAX),
            decisions = o.list("decisions").take(200).mapNotNull { decision(it.asObject()) }.distinctBy { it.id },
            banned = o.bool("banned"), warned = o.bool("warned"), nameHidden = o.bool("nameHidden"), policies = version(o.str("policies")),
            bio = Safe.text(o.str("bio"), BIO_MAX, multiline = true),
            contacts = o.list("contacts").take(CONTACTS_MAX).mapNotNull { contact(it.asObject()) },
            following = o.list("following").filterIsInstance<String>().filter { LOGIN.matches(it) }.map { it.lowercase() }.toSet(),
            avatar = avatarOf(source, o),
            role = o.str("role").takeIf { it in ROLES },
            adminInvite = o["adminInvite"].asObject()?.long("invited")?.coerceAtLeast(1) ?: 0,
            newReviews = o.int("newReviews").coerceAtLeast(0),
            newReplies = o.int("newReplies").coerceAtLeast(0),
            wishes = Wishes.news(o["wishes"].asObject()),
            feedback = Feedbacks.news(o["feedback"].asObject()),
        )
    }

    /** A policies version as servers give it (a date or a short label), or "". */
    private fun version(s: String) = s.takeIf { it.length <= 32 && it.matches(Regex("[0-9A-Za-z._-]+")) }.orEmpty()

    private val RULES = setOf("copyright", "inappropriate", "broken", "other", "repeated", "spam")
    private val STATUSES = setOf("", "pending", "upheld", "overturned")
    private val DECISIONS = setOf("library", "account", "name", "review", "reply")

    /** A decision as the server sent it (its texts cleaned; unknown kinds left out). */
    internal fun decision(d: Map<String, Any?>?): Decision? {
        if (d == null) return null
        val kind = d.str("kind").takeIf { it in DECISIONS } ?: return null
        val id = d.str("id").takeIf(::isId) ?: return null
        return Decision(
            id = id, kind = kind, library = d.str("library").takeIf(::isId).orEmpty(), name = Safe.text(d.str("name"), Limits.NAME_MAX),
            rule = d.str("rule").takeIf { it in RULES } ?: "other", note = Safe.text(d.str("note"), APPEAL_MAX, multiline = true),
            at = d.long("at"), appealUntil = d.long("appealUntil"), canAppeal = d.bool("canAppeal"),
            status = d.str("status").takeIf { it in STATUSES }.orEmpty(),
            appeal = Safe.text(d.str("appeal"), APPEAL_MAX, multiline = true), answer = Safe.text(d.str("answer"), APPEAL_MAX, multiline = true),
        )
    }

    /** Appeals decision [id]: once; the answer that follows is final. */
    @WorkerThread
    fun appeal(ctx: Context, source: String, id: String, text: String) {
        authed(ctx, source, "POST", "api/v1/decisions/$id/appeal", Json.write(mapOf("text" to Safe.text(text, APPEAL_MAX, multiline = true))).toByteArray())
    }

    /** Longest appeal. */
    const val APPEAL_MAX = 2000

    // ---- likes, favourites, ways to support, the account (docs/PRIVACY.md) ----------------------------------------

    /** Likes (or stops liking) [id]; the library's new count. */
    @WorkerThread
    fun like(ctx: Context, source: String, id: String, on: Boolean): Int {
        require(isId(id))
        return authed(ctx, source, if (on) "PUT" else "DELETE", "api/v1/libraries/$id/like", if (on) ByteArray(0) else null).int("likes")
    }

    @WorkerThread
    fun favorite(ctx: Context, source: String, id: String, on: Boolean) {
        require(isId(id))
        authed(ctx, source, if (on) "PUT" else "DELETE", "api/v1/libraries/$id/favorite", if (on) ByteArray(0) else null)
    }

    /**
     * Sets how people can support the user, shown with their libraries in this order (empty: none). A code is a
     * picture stored here ([PackSupport.codeFile]) until [uploadCode] sends it; one already at the server keeps its id.
     * Returns the entries as the server now has them.
     */
    @WorkerThread
    fun setSupport(ctx: Context, source: String, entries: List<PackSupport.Entry>): List<PackSupport.Entry> {
        val sent = entries.map { e ->
            if (e.kind == PackSupport.Kind.CODE && !SHA256.matches(e.value)) e.copy(value = uploadCode(ctx, source, PackSupport.codeFile(ctx, e.value)))
            else e
        }
        val body = Json.write(mapOf("support" to sent.map { mapOf("kind" to it.kind.id, "label" to it.label, "value" to it.value) }))
        return support(authed(ctx, source, "PUT", "api/v1/me/profile", body.toByteArray()))
    }

    /** Sets the name shown for the user (empty: their GitHub user name); the name the server keeps. */
    @WorkerThread
    fun setName(ctx: Context, source: String, name: String): String {
        val o = authed(ctx, source, "PUT", "api/v1/me/profile", Json.write(mapOf("name" to Safe.text(name, NAME_MAX))).toByteArray())
        return Safe.text(o.str("name"), NAME_MAX)
    }

    /** Chooses the user's picture: [choice] one of [AVATAR_CHOICES] ("custom" needs an uploaded one); as the server now has it. */
    @WorkerThread
    fun setAvatar(ctx: Context, source: String, choice: String): Avatar {
        require(choice in AVATAR_CHOICES)
        return avatarOf(source, authed(ctx, source, "PUT", "api/v1/me/profile", Json.write(mapOf("avatar" to choice)).toByteArray()))
    }

    /** Uploads [png] (a square of 64..512 px, at most 1 MB: [AvatarPicture]) as the user's picture, which it then is. */
    @WorkerThread
    fun uploadAvatar(ctx: Context, source: String, png: ByteArray): Avatar {
        require(png.size <= AvatarPicture.MAX_BYTES)
        return avatarOf(source, authed(ctx, source, "POST", "api/v1/me/avatar", Body(png, "image/png")))
    }

    /** Deletes the picture the user uploaded (their GitHub one is shown instead if the uploaded one was). */
    @WorkerThread
    fun deleteAvatar(ctx: Context, source: String): Avatar = avatarOf(source, authed(ctx, source, "DELETE", "api/v1/me/avatar", null))

    /** Sends a payment code picture (at most [CODE_SIDE] px a side, as a PNG); its id at the server. */
    @WorkerThread
    private fun uploadCode(ctx: Context, source: String, file: File): String {
        val b = Libraries.decodeSampled(file.readBytes(), CODE_SIDE) ?: throw IOException("not a picture")
        val scale = minOf(1f, CODE_SIDE.toFloat() / maxOf(b.width, b.height))
        val fitted = if (scale < 1f) b.scale((b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1)) else b
        val o = authed(ctx, source, "POST", "api/v1/me/codes", Body(Store.png(fitted), "image/png"))
        return o.str("id").takeIf { SHA256.matches(it) } ?: throw IOException("bad answer")
    }

    /** Asks the server to delete the account; when it will be deleted (the session stays, to take it back). */
    @WorkerThread
    fun deleteAccount(ctx: Context, source: String): Long = authed(ctx, source, "DELETE", "api/v1/me", null).long("deleteAt")

    @WorkerThread
    fun restoreAccount(ctx: Context, source: String) {
        authed(ctx, source, "POST", "api/v1/me/restore", ByteArray(0))
    }

    /** Everything the server keeps about the user, as it sends it (JSON). */
    @WorkerThread
    fun export(ctx: Context, source: String): ByteArray = Json.write(authed(ctx, source, "GET", "api/v1/me/export", null)).toByteArray()

    /**
     * Whether the user agreed at [source] to its policies in [version] ("" for servers before versions: agreed at all).
     * An agreement to an older version doesn't count: people agree again after a change.
     */
    fun consented(ctx: Context, source: String, version: String = ""): Boolean {
        val p = prefs(ctx)
        if (p.getLong("consent:" + key(source), 0) <= 0) return false
        return version.isEmpty() || p.getString("consentVersion:" + key(source), "") == version
    }

    /** The user agreed to [source]'s privacy terms before signing in there (asked once per source). */
    fun consent(ctx: Context, source: String, version: String = "") = prefs(ctx).edit {
        putLong("consent:" + key(source), System.currentTimeMillis())
        putString("consentVersion:" + key(source), version)
    }

    /**
     * Uploads [lib] (as the zip HomeTint exports) to [source], replacing the user's own library [replace] if given.
     * [maxSize]: the largest zip the server takes ([Me.maxSize]; 0: not known); a larger one isn't sent at all.
     * [progress] follows it: the zip made (0..1 over its pictures), sent (0..1 over its bytes), then the server's checks.
     */
    @WorkerThread
    fun upload(
        ctx: Context, source: String, lib: LibraryRef, replace: String?, private: Boolean?, maxSize: Long,
        progress: (UploadStage, Float) -> Unit,
    ): Entry {
        // (A file of its own: two uploads at once don't write into one another's.)
        val f = File.createTempFile("upload", ".zip", dir(ctx))
        try {
            progress(UploadStage.PREPARING, 0f)
            f.outputStream().use { out -> Libraries.writeZip(lib, out) { done, total -> progress(UploadStage.PREPARING, done.toFloat() / total) } }
            val query = listOfNotNull(replace?.takeIf(::isId)?.let { "replace=$it" }, private?.let { if (it) "private=1" else "private=0" })
            val path = "api/v1/libraries" + if (query.isEmpty()) "" else query.joinToString("&", "?")
            if (maxSize > 0 && f.length() > maxSize) throw ApiException("too_large", 413)
            progress(UploadStage.SENDING, 0f)
            val o = authed(ctx, source, "POST", path, f) { p -> progress(if (p >= 1f) UploadStage.CHECKING else UploadStage.SENDING, p) }
            val e = entry(source, o["library"].asObject()) ?: throw IOException("bad answer")
            remember(ctx, lib.id, source, e.id)
            return e.copy(toConfirm = o.int("wishes").coerceAtLeast(0), toFix = o.int("feedback").coerceAtLeast(0))
        } finally {
            f.delete()
        }
    }

    /** Makes the user's library [id] theirs alone (kept for the server's days, then deleted) or public again. */
    @WorkerThread
    fun setPrivate(ctx: Context, source: String, id: String, private: Boolean): Entry {
        require(isId(id))
        val o = authed(ctx, source, "PUT", "api/v1/libraries/$id/visibility", Json.write(mapOf("private" to private)).toByteArray())
        return entry(source, o["library"].asObject()) ?: throw IOException("bad answer")
    }

    /** As an admin: takes someone else's library [id] out of the catalog ([hide]) or puts it back. */
    @WorkerThread
    fun adminHide(ctx: Context, source: String, id: String, hide: Boolean) {
        require(isId(id))
        authed(ctx, source, "POST", "api/v1/admin/libraries/$id", Json.write(mapOf("action" to if (hide) "hide" else "show")).toByteArray())
    }

    @WorkerThread
    fun delete(ctx: Context, source: String, id: String) {
        authed(ctx, source, "DELETE", "api/v1/libraries/$id", null)
    }

    /** Reports [id]; [reason] one of copyright, inappropriate, broken, other. */
    @WorkerThread
    fun report(ctx: Context, source: String, id: String, reason: String, note: String = "") {
        val body = mapOf("reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true))
        authed(ctx, source, "POST", "api/v1/libraries/$id/report", Json.write(body).toByteArray())
    }

    /** The library a local library was uploaded as at [source] (so uploading again updates it), if any. */
    fun uploaded(ctx: Context, libraryId: String, source: String): String? =
        prefs(ctx).getString("uploaded:" + key(source) + ":" + libraryId, null)?.takeIf(::isId)

    private fun remember(ctx: Context, libraryId: String, source: String, id: String) =
        prefs(ctx).edit { putString("uploaded:" + key(source) + ":" + libraryId, id) }

    internal fun authed(ctx: Context, source: String, method: String, path: String, body: Any?, progress: (Float) -> Unit = {}): Map<String, Any?> {
        val s = session(ctx, source) ?: throw ApiException("signed_out", 401)
        try {
            return call(source, method, path, body, s, progress)
        } catch (e: ApiException) {
            if (e.code == "signed_out") forget(ctx, source)
            throw e
        }
    }

    // ---- ratings and reviews, an author's own figures, admins (docs/COMMUNITY.md) ------------------------------------

    /** The titles shown with a name: the site owner's, an admin's. */
    val ROLES = setOf("owner", "admin")

    /**
     * A review of [library]: [up] recommends it; [text] may be empty (a rating alone); [anonymous]: shown without a name
     * (no [login], [name], [avatar] or [role], except to its writer); [mine]: the user wrote it; [hidden] after reports until
     * an admin looked, or [removed] by one (only its writer is told); [libraryName] in lists across libraries; [new] to the
     * author since they last looked. [reply]: the library author's answer; [canReply]: the user wrote the library and may
     * answer; [newReply]: the answer is new to the review's writer.
     */
    class Review(
        val id: String, val library: String, val up: Boolean, val text: String, val anonymous: Boolean, val at: Long, val edited: Long,
        val version: String, val login: String?, val name: String?, val avatar: String?, val role: String?, val mine: Boolean,
        val hidden: Boolean, val removed: Boolean, val libraryName: String?, val new: Boolean,
        val reply: Reply? = null, val canReply: Boolean = false, val newReply: Boolean = false,
    ) {
        /** Who wrote it, as shown (null: anonymous). */
        val who: String? get() = name ?: login?.let { "@$it" }
    }

    /**
     * The library author's one answer to a review, written [at] (written anew [edited]); [hidden] after reports, or [removed]
     * by an admin (only the author is told).
     */
    class Reply(val text: String, val at: Long, val edited: Long, val hidden: Boolean, val removed: Boolean)

    /**
     * A library's reviews: its ratings ([up], [down]), a page of the reviews with words ([total] in all, for the filter
     * asked), how many have words in all and for each rating ([withWords], [upWithWords], [downWithWords]), the user's own,
     * whether they may write one and if not [why] (a server error code: "signed_out", "own_library", "not_downloaded"…),
     * whether they wrote the library ([author]: they may answer reviews).
     */
    class Reviews(
        val up: Int, val down: Int, val total: Int, val items: List<Review>, val mine: Review?, val canReview: Boolean, val why: String?,
        val maxLength: Int, val maxLines: Int, val withWords: Int = total, val upWithWords: Int = 0, val downWithWords: Int = 0,
        val author: Boolean = false,
    )

    /** Longest review, in characters and lines (the server says its own; these when it doesn't). */
    const val REVIEW_MAX = 500
    const val REVIEW_LINES = 10

    private fun review(source: String, o: Map<String, Any?>?): Review? {
        if (o == null) return null
        val id = o.str("id").takeIf(::isId) ?: return null
        val login = o.str("login").takeIf { LOGIN.matches(it) }
        return Review(
            id = id, library = o.str("library").takeIf(::isId).orEmpty(), up = o.bool("up"),
            text = Safe.text(o.str("text"), REVIEW_MAX, multiline = true), anonymous = o.bool("anonymous"),
            at = o.long("at").coerceAtLeast(0), edited = o.long("edited").coerceAtLeast(0), version = Safe.text(o.str("version"), Limits.VERSION_MAX),
            login = login, name = login?.let { Safe.text(o.str("name"), NAME_MAX).ifEmpty { null } }, avatar = login?.let { avatarId(source, o.str("avatar")) },
            role = o.str("role").takeIf { it in ROLES }, mine = o.bool("mine"), hidden = o.bool("hidden"), removed = o.bool("removed"),
            libraryName = Safe.text(o.str("libraryName"), Limits.NAME_MAX).ifEmpty { null }, new = o.bool("new"),
            reply = o["reply"].asObject()?.let { r ->
                Safe.text(r.str("text"), REVIEW_MAX, multiline = true).takeIf { it.isNotBlank() }?.let {
                    Reply(it, r.long("at").coerceAtLeast(0), r.long("edited").coerceAtLeast(0), r.bool("hidden"), r.bool("removed"))
                }
            },
            canReply = o.bool("canReply"), newReply = o.bool("newReply"),
        )
    }

    /** Library [id] at [source] as the catalog lists it (its uploader: also while it isn't public). */
    @WorkerThread
    fun library(ctx: Context, source: String, id: String): Entry {
        require(isId(id))
        return entry(source, call(source, "GET", "api/v1/libraries/$id", null, session(ctx, source))) ?: throw IOException("not a library")
    }

    /**
     * Downloads library [e] again, signed in, keeping nothing: how the server learns that the user has a library installed
     * before the server kept who downloaded what (it takes reviews only from people who have the library).
     */
    @WorkerThread
    fun register(ctx: Context, source: String, e: Entry) {
        val s = session(ctx, source) ?: throw ApiException("signed_out", 401)
        val c = open(source, e.url, "GET", null, s)
        try {
            when (val code = c.responseCode) {
                401 -> {
                    forget(ctx, source)
                    throw ApiException("signed_out", 401)
                }
                429 -> throw ApiException("rate_limited", 429)
                in 400..599 -> throw ApiException("server_error", code)
            }
            c.inputStream.use { input ->
                val buf = ByteArray(64 shl 10)
                var read = 0L
                while (read <= e.size) {
                    val n = input.read(buf)
                    if (n < 0) break
                    read += n
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /** The source community library [communityId], installed here, came from; the current one when that one is gone. */
    @WorkerThread
    fun sourceOf(ctx: Context, communityId: String): String? =
        sourcesFor(ctx, Store.config.libraries.filter { it.community == communityId }).firstOrNull() ?: current(ctx)

    /**
     * Library [id]'s reviews from [offset], as the user (signed in or not) may see them; [up]: only those recommending it
     * (true) or not (false).
     */
    @WorkerThread
    fun reviews(ctx: Context, source: String, id: String, offset: Int = 0, up: Boolean? = null): Reviews {
        require(isId(id) && offset >= 0)
        val filter = when (up) { true -> "&filter=up"; false -> "&filter=down"; null -> "" }
        val o = call(source, "GET", "api/v1/libraries/$id/reviews?offset=$offset$filter", null, session(ctx, source))
        val ratings = o["ratings"].asObject()
        val counts = o["counts"].asObject()
        return Reviews(
            up = ratings?.int("up")?.coerceAtLeast(0) ?: 0, down = ratings?.int("down")?.coerceAtLeast(0) ?: 0, total = o.int("total").coerceAtLeast(0),
            items = o.list("reviews").take(REVIEWS_PAGE).mapNotNull { review(source, it.asObject()) }.distinctBy { it.id },
            mine = review(source, o["mine"].asObject()), canReview = o.bool("canReview"),
            why = o.str("why").takeIf { it.length <= 40 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' } }?.ifEmpty { null },
            maxLength = o.int("maxLength").takeIf { it in 1..REVIEW_MAX } ?: REVIEW_MAX, maxLines = o.int("maxLines").takeIf { it in 1..REVIEW_LINES } ?: REVIEW_LINES,
            withWords = counts?.int("all")?.coerceAtLeast(0) ?: o.int("total").coerceAtLeast(0),
            upWithWords = counts?.int("up")?.coerceAtLeast(0) ?: 0, downWithWords = counts?.int("down")?.coerceAtLeast(0) ?: 0,
            author = o.bool("author"),
        )
    }

    /** Writes the user's review of library [id] (or writes it anew); the review as the server keeps it. */
    @WorkerThread
    fun writeReview(ctx: Context, source: String, id: String, up: Boolean, text: String, anonymous: Boolean): Review {
        require(isId(id))
        val body = mapOf("up" to up, "text" to Safe.text(text, REVIEW_MAX, multiline = true).trim(), "anonymous" to anonymous)
        val o = authed(ctx, source, "PUT", "api/v1/libraries/$id/review", Json.write(body).toByteArray())
        return review(source, o["review"].asObject()) ?: throw IOException("no review")
    }

    @WorkerThread
    fun deleteReview(ctx: Context, source: String, id: String) {
        require(isId(id))
        authed(ctx, source, "DELETE", "api/v1/libraries/$id/review", null)
    }

    /** Reports review [id], or the library author's answer to it ([reply]); [reason] one of spam, inappropriate, other. */
    @WorkerThread
    fun reportReview(ctx: Context, source: String, id: String, reason: String, note: String = "", reply: Boolean = false) {
        require(isId(id))
        val body = mapOf("reason" to reason, "note" to Safe.text(note, Limits.DESCRIPTION_MAX, multiline = true)) +
            (if (reply) mapOf("part" to "reply") else emptyMap())
        authed(ctx, source, "POST", "api/v1/reviews/$id/report", Json.write(body).toByteArray())
    }

    /** As the library's author, answers review [id] (or writes the answer anew); the review as the server keeps it. */
    @WorkerThread
    fun reply(ctx: Context, source: String, id: String, text: String): Review {
        require(isId(id))
        val body = mapOf("text" to Safe.text(text, REVIEW_MAX, multiline = true).trim())
        val o = authed(ctx, source, "PUT", "api/v1/reviews/$id/reply", Json.write(body).toByteArray())
        return review(source, o["review"].asObject()) ?: throw IOException("no review")
    }

    @WorkerThread
    fun deleteReply(ctx: Context, source: String, id: String) {
        require(isId(id))
        authed(ctx, source, "DELETE", "api/v1/reviews/$id/reply", null)
    }

    /** The user has read the answers to their reviews: none is new until the next. */
    @WorkerThread
    fun repliesSeen(ctx: Context, source: String) {
        authed(ctx, source, "POST", "api/v1/me/replies/seen", ByteArray(0))
    }

    /** The reviews of the user's own libraries: [total], how many are [new] since they last looked, a page of them. */
    class Received(val total: Int, val new: Int, val items: List<Review>)

    @WorkerThread
    fun receivedReviews(ctx: Context, source: String, offset: Int = 0): Received {
        require(offset >= 0)
        val o = authed(ctx, source, "GET", "api/v1/me/reviews?offset=$offset", null)
        return Received(o.int("total").coerceAtLeast(0), o.int("new").coerceAtLeast(0),
            o.list("reviews").take(REVIEWS_PAGE).mapNotNull { review(source, it.asObject()) }.distinctBy { it.id })
    }

    /** The user has read the reviews of their libraries: none is new until the next. */
    @WorkerThread
    fun reviewsSeen(ctx: Context, source: String) {
        authed(ctx, source, "POST", "api/v1/me/reviews/seen", ByteArray(0))
    }

    /** The reviews the user wrote, newest first. */
    @WorkerThread
    fun writtenReviews(ctx: Context, source: String): List<Review> =
        authed(ctx, source, "GET", "api/v1/me/written", null).list("reviews").take(MAX_ENTRIES).mapNotNull { review(source, it.asObject()) }

    /** One library's figures in [Stats]. */
    class LibraryStats(
        val id: String, val name: String, val private: Boolean, val hidden: Boolean, val downloads: Long, val likes: Int, val keeps: Int,
        val up: Int, val down: Int, val reviews: Int, val downloadsByDay: List<Int>, val likesByDay: List<Int>,
    )

    /**
     * The user's own figures: totals, and a figure a day ("ByDay", oldest first, one for each of [days]) for downloads, likes
     * (less those taken back) and new followers (less those who stopped). Counts only: never who.
     */
    class Stats(
        val days: Int, val followers: Int, val followersByDay: List<Int>, val downloads: Long, val downloadsByDay: List<Int>, val likes: Int,
        val likesByDay: List<Int>, val keeps: Int, val up: Int, val down: Int, val reviews: Int, val libraries: List<LibraryStats>,
    )

    @WorkerThread
    fun stats(ctx: Context, source: String): Stats {
        val o = authed(ctx, source, "GET", "api/v1/me/stats", null)
        val days = o.list("days").size.coerceIn(0, 366)
        fun series(m: Map<String, Any?>, key: String) = m.list(key).take(days).map { (it as? Number)?.toInt() ?: 0 }.let { it + List(days - it.size) { 0 } }
        return Stats(
            days = days, followers = o.int("followers").coerceAtLeast(0), followersByDay = series(o, "followersByDay"),
            downloads = o.long("downloads").coerceAtLeast(0), downloadsByDay = series(o, "downloadsByDay"),
            likes = o.int("likes").coerceAtLeast(0), likesByDay = series(o, "likesByDay"), keeps = o.int("keeps").coerceAtLeast(0),
            up = o.int("up").coerceAtLeast(0), down = o.int("down").coerceAtLeast(0), reviews = o.int("reviews").coerceAtLeast(0),
            libraries = o.list("libraries").take(MAX_ENTRIES).mapNotNull { it.asObject() }.mapNotNull { l ->
                val id = l.str("id").takeIf(::isId) ?: return@mapNotNull null
                LibraryStats(id, Safe.text(l.str("name"), Limits.NAME_MAX), l.bool("private"), l.bool("hidden"), l.long("downloads").coerceAtLeast(0),
                    l.int("likes").coerceAtLeast(0), l.int("keeps").coerceAtLeast(0), l.int("up").coerceAtLeast(0), l.int("down").coerceAtLeast(0),
                    l.int("reviews").coerceAtLeast(0), series(l, "downloadsByDay"), series(l, "likesByDay"))
            },
        )
    }

    /** The user answers the site owner's invitation to be an admin ("accept", "decline"), or steps down ("resign"). */
    @WorkerThread
    fun answerAppointment(ctx: Context, source: String, action: String) {
        require(action in setOf("accept", "decline", "resign"))
        authed(ctx, source, "POST", "api/v1/me/admin", Json.write(mapOf("action" to action)).toByteArray())
    }

    /** An admin: [role] "owner" or "admin"; [appointed] by the site owner ([accepted] 0: not agreed yet). */
    class Admin(val login: String, val role: String, val appointed: Boolean, val invited: Long, val accepted: Long)

    /** The admins, and whether the user may appoint (is the site owner). */
    @WorkerThread
    fun admins(ctx: Context, source: String): Pair<Boolean, List<Admin>> {
        val o = authed(ctx, source, "GET", "api/v1/admin/admins", null)
        return o.bool("canAppoint") to o.list("admins").take(200).mapNotNull { it.asObject() }.mapNotNull { a ->
            val login = a.str("login").takeIf { LOGIN.matches(it) } ?: return@mapNotNull null
            Admin(login, a.str("role").takeIf { it in ROLES } ?: "admin", a.bool("appointed"), a.long("invited"), a.long("accepted"))
        }.distinctBy { it.login.lowercase() }
    }

    /** The site owner asks [login] to be an admin ("invite"), or withdraws it or ends it ("revoke"). */
    @WorkerThread
    fun appoint(ctx: Context, source: String, login: String, action: String) {
        val name = login.trim().removePrefix("@")
        require(LOGIN.matches(name) && action in setOf("invite", "revoke"))
        authed(ctx, source, "POST", "api/v1/admin/admins", Json.write(mapOf("login" to name, "action" to action)).toByteArray())
    }

    private const val REVIEWS_PAGE = 50

    // ---- HTTP ------------------------------------------------------------------------------------------------------

    /** A request body other than JSON or a zip: [bytes] of type [type]. */
    private class Body(val bytes: ByteArray, val type: String)

    /** One API call; [body] is a ByteArray (JSON), a [Body], a File (a zip) or null. Errors as [ApiException]. */
    private fun call(source: String, method: String, path: String, body: Any?, session: String?, progress: (Float) -> Unit = {}): Map<String, Any?> {
        val c = open(source, source + path, method, body, session, progress)
        try {
            return answer(c)
        } finally {
            c.disconnect()
        }
    }

    private fun answer(c: HttpURLConnection): Map<String, Any?> {
        val code = c.responseCode
        val stream = if (code >= 400) c.errorStream else c.inputStream
        val bytes = stream?.use {
            // (Too long is not empty: a list would look like nothing there. An error says what it is by its status.)
            LibraryZip.readLimited(it, MAX_RESPONSE_BYTES) ?: if (code >= 400) null else throw IOException("answer too large")
        } ?: ByteArray(0)
        val o = if (bytes.isEmpty()) emptyMap() else Json.obj(bytes) ?: throw IOException("not JSON")
        if (code >= 400) {
            val err = o.str("error").takeIf { it.length in 1..40 && it.all { ch -> ch.isLetterOrDigit() || ch == '_' } }
                // (A proxy in front of the server refuses a body over its own limit without a word.)
                ?: if (code == 413) "too_large" else "server_error"
            throw ApiException(err, code)
        }
        return o
    }

    /**
     * Opens [address] (with [body] sent), following at most [MAX_REDIRECTS] redirects, each one checked: https, or the
     * source itself. [etag]: asks for the file only if it changed (answer 304 otherwise).
     */
    private fun open(source: String, address: String, method: String = "GET", body: Any? = null, session: String? = null,
                     progress: (Float) -> Unit = {}, etag: String? = null): HttpURLConnection {
        val origin = URL(source)
        var u = URL(address)
        repeat(MAX_REDIRECTS + 1) {
            if (u.userInfo != null || !(u.protocol == "https" || sameOrigin(origin, u))) throw IOException("address not allowed: ${u.host}")
            // A session goes to the source only, never to wherever a redirect leads.
            val toSource = sameOrigin(origin, u)
            val c = (u.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                useCaches = false
                requestMethod = method
                // Identifies the app, nothing about the user.
                setRequestProperty("User-Agent", "HomeTint/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "application/json")
                if (session != null && toSource) setRequestProperty("Authorization", "Bearer $session")
                if (etag != null) setRequestProperty("If-None-Match", etag)
            }
            // (Sending the body or reading the status can fail: the connection is closed here then, since no caller has it yet.)
            try {
                when (body) {
                    is ByteArray -> {
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/json")
                        c.setFixedLengthStreamingMode(body.size)
                        c.outputStream.use { it.write(body) }
                    }
                    is Body -> {
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", body.type)
                        c.setFixedLengthStreamingMode(body.bytes.size)
                        sending(c) { c.outputStream.use { it.write(body.bytes) } }
                    }
                    is File -> {
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/zip")
                        // (Otherwise the whole of a small zip fits in the socket's buffer at once: the bar would be full
                        // long before the zip has left the phone.)
                        if (c is HttpsURLConnection) c.sslSocketFactory = SmallSendBuffer(c.sslSocketFactory, SEND_BUFFER)
                        val total = body.length()
                        c.setFixedLengthStreamingMode(total)
                        sending(c) {
                            c.outputStream.use { out ->
                                body.inputStream().use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    var sent = 0L
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        sent += n
                                        progress(sent.toFloat() / total)
                                    }
                                }
                            }
                        }
                    }
                }
                val code = c.responseCode
                if (code in 300..399 && code != HttpURLConnection.HTTP_NOT_MODIFIED && body == null) {
                    val next = c.getHeaderField("Location")
                    c.disconnect()
                    u = URL(u, next ?: throw IOException("redirect without an address"))
                    return@repeat
                }
                return c
            } catch (t: Throwable) {
                c.disconnect()
                throw t
            }
        }
        throw IOException("too many redirects")
    }

    /**
     * Runs [write], which sends [c]'s body. A server that refuses an upload from its headers (too large, the day's limit)
     * answers and closes before the body is through, so writing fails: its answer, if it came, is what went wrong.
     */
    private inline fun sending(c: HttpURLConnection, write: () -> Unit) {
        try {
            write()
        } catch (e: IOException) {
            if (runCatching { c.responseCode }.getOrDefault(0) < 400) throw e
        }
    }

    /** TLS sockets as [base] makes them, their send buffer [bytes] at most. */
    private class SmallSendBuffer(private val base: SSLSocketFactory, private val bytes: Int) : SSLSocketFactory() {
        private fun Socket.small(): Socket = apply { bestEffort { sendBufferSize = bytes } }
        override fun getDefaultCipherSuites(): Array<String> = base.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = base.supportedCipherSuites
        override fun createSocket(s: Socket, host: String?, port: Int, autoClose: Boolean): Socket = base.createSocket(s.small(), host, port, autoClose).small()
        override fun createSocket(): Socket = base.createSocket().small()
        override fun createSocket(host: String?, port: Int): Socket = base.createSocket(host, port).small()
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket = base.createSocket(host, port, localHost, localPort).small()
        override fun createSocket(host: InetAddress?, port: Int): Socket = base.createSocket(host, port).small()
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            base.createSocket(address, port, localAddress, localPort).small()
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    // ---- session encryption (Android Keystore) ---------------------------------------------------------------------

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secretKey())
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val b = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12))
    }
}
