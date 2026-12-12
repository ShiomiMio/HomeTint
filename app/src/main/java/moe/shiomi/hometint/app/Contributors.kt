// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.WorkerThread
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.format.bestEffort
import org.json.JSONArray
import org.json.JSONObject

/**
 * The people who worked on the app's repository, as GitHub lists them (its contributors, most contributions first): About
 * shows their avatars. Loaded from GitHub at most once a week into the app's cache, shown from there in between. Nothing is sent but the requests themselves (no token, nothing about the
 * user: docs/PRIVACY.md), and nothing at all while the copy is fresh. The author (on About's own card) and bots are left
 * out; whatever goes wrong leaves what was cached.
 */
object Contributors {
    /** A contributor: GitHub [login] and user [id], their [avatar] address as GitHub gives it (checked), its ETag once loaded. */
    data class Person(val login: String, val id: Long, val avatar: String, val etag: String? = null) {
        /** Their GitHub profile, made from the checked login (never an address taken from the answer). */
        val profile get() = "https://github.com/$login"
    }

    /** What is cached: the repository ("owner/name"), when GitHub was last asked about it, the list's ETag and the list. */
    data class Cached(val repo: String, val checked: Long, val etag: String?, val people: List<Person>)

    /** One answer from GitHub: status, ETag, Location, and the body of a 200 (null past the size limit). */
    class Answer(val code: Int, val etag: String?, val location: String?, val body: ByteArray?)

    /** Asks for [url] (with [etag] as If-None-Match when given); null when no answer came (no network, a timeout). */
    fun interface Get {
        fun get(url: URL, etag: String?, maxBytes: Int): Answer?
    }

    private const val API = "https://api.github.com"
    private val API_HOSTS = setOf("api.github.com")

    /** Avatars live on GitHub's avatar host; github.com may answer with a redirect to it. Nowhere else is followed. */
    private val AVATAR_HOSTS = setOf("avatars.githubusercontent.com", "github.com")

    /** GitHub's largest page; About shows the first one. */
    private const val MAX_PEOPLE = 100

    /** Avatars are asked for at four times the list avatar's 40 dp. */
    private const val AVATAR_PX = 160
    private const val LIST_MAX_BYTES = 1 shl 20
    private const val AVATAR_MAX_BYTES = 256 * 1024
    private const val MAX_SIDE = 1024
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_REDIRECTS = 3
    private const val TIMEOUT_MS = 10_000

    /** GitHub account names: letters, digits and hyphens, not starting with a hyphen, at most 39 characters. */
    private val LOGIN = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}")
    private val REPO_NAME = Regex("[A-Za-z0-9._-]{1,100}")

    private val lock = Any()

    private fun dir(ctx: Context) = File(ctx.cacheDir, "contributors")
    private fun listFile(ctx: Context) = File(dir(ctx), "list.json")
    private fun avatarFile(ctx: Context, id: Long) = File(dir(ctx), id.toString())

    /** "owner/name" of a GitHub repository's address (https://github.com/owner/name, a final / or .git allowed), else null. */
    fun repoPath(url: String): String? {
        val u = runCatching { URL(url.trim()) }.getOrNull() ?: return null
        if (u.protocol != "https" || !u.host.equals("github.com", ignoreCase = true) || u.userInfo != null || u.query != null ||
            u.ref != null || (u.port != -1 && u.port != 443)
        ) return null
        val parts = u.path.trim('/').removeSuffix(".git").split('/')
        if (parts.size != 2) return null
        val (owner, name) = parts
        if (!LOGIN.matches(owner) || !REPO_NAME.matches(name) || name == "." || name == "..") return null
        return "$owner/$name"
    }

    /** Whether [login] is listed: a GitHub account name, not [author], not a bot (by [type] or a "[bot]" name). */
    fun listed(login: String, type: String?, author: String): Boolean =
        LOGIN.matches(login) && !login.equals(author, ignoreCase = true) && !type.equals("Bot", ignoreCase = true) &&
            !login.endsWith("[bot]", ignoreCase = true)

    /** GitHub's contributors answer as people to show: listed ones with a usable avatar, each once, at most a page. */
    fun parse(json: String, author: String): List<Person> {
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val seen = HashSet<Long>()
        val out = ArrayList<Person>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val login = o.optString("login")
            val id = o.optLong("id", -1)
            val avatar = o.optString("avatar_url")
            if (id <= 0 || !listed(login, o.optString("type"), author) || avatarUrl(avatar) == null || !seen.add(id)) continue
            out += Person(login, id, avatar)
            if (out.size == MAX_PEOPLE) break
        }
        return out
    }

    /**
     * The address to load [raw]'s avatar from at [px] pixels (GitHub's s parameter, replacing one already there): https on
     * GitHub's avatar hosts only, else null.
     */
    fun avatarUrl(raw: String, px: Int = AVATAR_PX): URL? {
        val u = runCatching { URL(raw) }.getOrNull()?.takeIf { allowed(it, AVATAR_HOSTS) } ?: return null
        val query = u.query?.split('&')?.filter { it.isNotEmpty() && !it.startsWith("s=") && !it.startsWith("size=") }.orEmpty() + "s=$px"
        return runCatching { URL("https", u.host, u.path + "?" + query.joinToString("&")) }.getOrNull()
    }

    /** Whether GitHub is asked again: never asked, a week since the last time, or the clock was set back before it. */
    fun due(now: Long, checked: Long?): Boolean = checked == null || now < checked || now - checked >= MAX_AGE_MS

    /** Where a redirect from [base] to [location] may go: https on [hosts] only, else nowhere (null). */
    internal fun nextHop(base: URL, location: String?, hosts: Set<String>): URL? {
        if (location.isNullOrBlank()) return null
        return runCatching { URL(base, location) }.getOrNull()?.takeIf { allowed(it, hosts) }
    }

    private fun allowed(u: URL, hosts: Set<String>) =
        u.protocol == "https" && u.host.lowercase() in hosts && u.userInfo == null && (u.port == -1 || u.port == 443) && u.ref == null

    /** The contributors cached for [repoUrl]'s repository (none when it isn't a GitHub repository, or another one's are). */
    @WorkerThread
    fun cached(ctx: Context, author: String, repoUrl: String = BuildConfig.REPO_URL): List<Person> {
        val repo = repoPath(repoUrl) ?: return emptyList()
        return read(ctx)?.takeIf { it.repo == repo }?.people.orEmpty().filter { listed(it.login, null, author) }
    }

    /** [person]'s cached avatar, decoded at about [px] pixels, or null. */
    @WorkerThread
    fun picture(ctx: Context, person: Person, px: Int): Bitmap? = runCatching {
        val f = avatarFile(ctx, person.id)
        if (!f.isFile || f.length() > AVATAR_MAX_BYTES) return null
        val bytes = f.readBytes()
        val (w, h) = imageSize(bytes) ?: return null
        var sample = 1
        while (minOf(w, h) / (sample * 2) >= px) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    /**
     * Asks GitHub again when the cached list is a week old, missing or another repository's: the list (with its ETag:
     * "not modified" costs nothing), then each avatar (with its own). True when what is cached changed. A request that got
     * no answer leaves its part as it was, to be tried the next time: the week counts only once every request was
     * answered. Never throws (a full disk or such leaves what was cached).
     */
    @WorkerThread
    fun refresh(
        ctx: Context,
        author: String,
        repoUrl: String = BuildConfig.REPO_URL,
        now: Long = System.currentTimeMillis(),
        get: Get = HTTP,
        isImage: (ByteArray) -> Boolean = { imageSize(it) != null },
    ): Boolean = runCatching { synchronized(lock) { refreshLocked(ctx, author, repoUrl, now, get, isImage) } }.getOrDefault(false)

    private fun refreshLocked(ctx: Context, author: String, repoUrl: String, now: Long, get: Get, isImage: (ByteArray) -> Boolean): Boolean {
        val repo = repoPath(repoUrl) ?: return false
        val old = read(ctx)?.takeIf { it.repo == repo }
        if (!due(now, old?.checked)) return false
        val answer = follow(get, URL("$API/repos/$repo/contributors?per_page=$MAX_PEOPLE"), old?.etag, LIST_MAX_BYTES, API_HOSTS) ?: return false
        val before = old?.people.orEmpty()
        val (found, etag) = when (answer.code) {
            HttpURLConnection.HTTP_OK -> answer.body?.let { parse(it.toString(Charsets.UTF_8), author) to answer.etag } ?: (before to old?.etag)
            HttpURLConnection.HTTP_NOT_MODIFIED -> before to old?.etag
            // (No commits yet; no such repository, or no longer.)
            HttpURLConnection.HTTP_NO_CONTENT, HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_GONE, 451 -> emptyList<Person>() to null
            // (Rate limit, server trouble: what was cached stays.)
            else -> before to old?.etag
        }
        var changed = found.map { it.copy(etag = null) } != before.map { it.copy(etag = null) }
        val people = ArrayList<Person>(found.size)
        var answering = true
        for (p in found) {
            val file = avatarFile(ctx, p.id)
            val previous = before.firstOrNull { it.id == p.id }?.takeIf { it.avatar == p.avatar && file.isFile }
            val url = avatarUrl(p.avatar)
            // (Once a request gets no answer, the rest are not asked either: the network is gone, keep what there is.)
            val a = if (answering && url != null) follow(get, url, previous?.etag, AVATAR_MAX_BYTES, AVATAR_HOSTS) else null
            if (a == null && url != null) answering = false
            val body = a?.body
            people += if (a?.code == HttpURLConnection.HTTP_OK && body != null && isImage(body) && write(file, body)) {
                changed = true
                p.copy(etag = a.etag)
            } else p.copy(etag = previous?.etag)
        }
        // (Avatars that got no answer are asked for again the next time: kept as checked a week ago, so it is due.)
        val checked = if (answering) now else now - MAX_AGE_MS
        if (!write(listFile(ctx), encode(Cached(repo, checked, etag, people)).toByteArray())) return false
        // (Avatars of people no longer listed.)
        val keep = people.map { it.id.toString() }.toSet() + listFile(ctx).name
        dir(ctx).listFiles()?.forEach { if (it.name !in keep) it.delete() }
        return changed
    }

    /** [start] asked through [get], following up to three redirects on [hosts]; null when no answer came. */
    private fun follow(get: Get, start: URL, etag: String?, maxBytes: Int, hosts: Set<String>): Answer? {
        var url = start
        var tag = etag
        repeat(MAX_REDIRECTS + 1) {
            val a = get.get(url, tag, maxBytes) ?: return null
            if (a.code !in 300..399 || a.code == HttpURLConnection.HTTP_NOT_MODIFIED) return a
            url = nextHop(url, a.location, hosts) ?: return Answer(a.code, null, null, null)
            tag = null
        }
        return Answer(-1, null, null, null)
    }

    private val HTTP = Get { url, etag, maxBytes ->
        runCatching {
            val c = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "HomeTint/${BuildConfig.VERSION_NAME}")
                if (url.host in API_HOSTS) setRequestProperty("Accept", "application/vnd.github+json")
                etag?.takeIf { it.isNotBlank() }?.let { setRequestProperty("If-None-Match", it) }
            }
            try {
                val code = c.responseCode
                val body = if (code == HttpURLConnection.HTTP_OK) c.inputStream.use { readLimited(it, maxBytes) } else null
                Answer(code, c.getHeaderField("ETag")?.take(200), c.getHeaderField("Location"), body)
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    @WorkerThread
    internal fun read(ctx: Context): Cached? = runCatching { decode(listFile(ctx).readText()) }.getOrNull()

    /** The cache file's text as a list, every entry checked again; null when it isn't one. */
    internal fun decode(text: String): Cached? = runCatching {
        val o = JSONObject(text)
        val repo = o.getString("repo").takeIf { repoPath("https://github.com/$it") == it } ?: return null
        val people = o.optJSONArray("people") ?: JSONArray()
        val list = (0 until people.length()).mapNotNull { i ->
            val p = people.optJSONObject(i) ?: return@mapNotNull null
            val login = p.optString("login")
            val avatar = p.optString("avatar")
            val id = p.optLong("id", -1)
            if (id <= 0 || !LOGIN.matches(login) || avatarUrl(avatar) == null) null
            else Person(login, id, avatar, p.optString("etag").ifEmpty { null })
        }
        Cached(repo, o.getLong("checked"), o.optString("etag").ifEmpty { null }, list.distinctBy { it.id }.take(MAX_PEOPLE))
    }.getOrNull()

    internal fun encode(c: Cached): String = JSONObject()
        .put("repo", c.repo)
        .put("checked", c.checked)
        .put("etag", c.etag.orEmpty())
        .put("people", JSONArray(c.people.map {
            JSONObject().put("login", it.login).put("id", it.id).put("avatar", it.avatar).put("etag", it.etag.orEmpty())
        }))
        .toString()

    /**
     * [bytes] into [file] whole or not at all (replacing it in one step); false when that failed (a full disk or such),
     * the old file then as it was. Never throws.
     */
    private fun write(file: File, bytes: ByteArray): Boolean {
        val tmp = File(file.path + ".tmp")
        return runCatching {
            file.parentFile?.mkdirs()
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { bestEffort { tmp.delete() } }.isSuccess
    }

    /** Width and height of an image of sensible size, else null (whatever the server sent). */
    private fun imageSize(bytes: ByteArray): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..MAX_SIDE || bounds.outHeight !in 1..MAX_SIDE) return null
        return bounds.outWidth to bounds.outHeight
    }

    private fun readLimited(input: InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > max) return null
        }
    }
}
