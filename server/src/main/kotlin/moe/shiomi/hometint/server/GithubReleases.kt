// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bestEffort
import moe.shiomi.hometint.format.bool
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.obj
import moe.shiomi.hometint.format.str
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64

/**
 * A library kept in a GitHub repository, published from the repository's latest release (docs/COMMUNITY.md §6.5.5): the
 * release carries the library zip as a file ("…​.hometint.zip", or its only ".zip"). The server talks to GitHub's API
 * only, as the community's OAuth app (its own rate limit, no user's token), follows downloads only to GitHub's own
 * hosts over HTTPS, takes no more than [ServerConfig.maxZipBytes], and gives up after its timeouts; what it fetches
 * goes through the same checks as an upload ([Validator]).
 */
class GithubReleases(private val config: ServerConfig) {
    class Repo(val id: Long, val name: String, val ownerId: Long, val private: Boolean, val pushed: String = "", val fork: Boolean = false)
    class Asset(val id: Long, val name: String, val size: Long)
    class Release(val id: Long, val tag: String, val asset: Asset?)

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NEVER).build()
    /** Closes a body still being read when its time is up (a request's timeout covers only the wait for its headers). */
    private val deadlines = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "github-deadline").apply { isDaemon = true } }

    /** Reads [body] with [read], closing it after [seconds] whatever happens (the read then fails). */
    private fun <T> within(seconds: Long, body: InputStream, read: (InputStream) -> T): T {
        val timer = deadlines.schedule({ bestEffort { body.close() } }, seconds, java.util.concurrent.TimeUnit.SECONDS)
        try {
            return body.use(read)
        } catch (e: IOException) {
            throw Rejected("github_unavailable", 502)
        } finally {
            timer.cancel(false)
        }
    }
    private val api = URI(config.githubApi.removeSuffix("/") + "/")

    /** Repository "owner/name". */
    fun repo(name: String): Repo = repoJson(getJson("repos/$name", null).second ?: throw Rejected("repo_not_found", 404))

    /** The public repositories user [login] owns, last pushed first (up to 100: enough to choose from). */
    fun reposOf(login: String): List<Repo> {
        require(OWNER.matches(login))
        val o = getJson("users/$login/repos?type=owner&sort=pushed&per_page=100", null).second ?: return emptyList()
        return o.list("items").mapNotNull { it.asObject() }.mapNotNull { runCatching { repoJson(it) }.getOrNull() }
    }

    /** Repository [id] (an id stays when the repository is renamed or moved). */
    fun repo(id: Long): Repo = repoJson(getJson("repositories/$id", null).second ?: throw Rejected("repo_not_found", 404))

    /**
     * Repository [repoId]'s latest release (not drafts or pre-releases), asked with [etag]: null when unchanged since,
     * else the release and GitHub's new tag for it.
     */
    fun latest(repoId: Long, etag: String): Pair<Release, String>? {
        val (tag, o) = getJson("repositories/$repoId/releases/latest", etag.ifEmpty { null })
        o ?: return null
        val zips = o.list("assets").mapNotNull { it.asObject() }
            .map { Asset(it.long("id"), it.str("name"), it.long("size")) }
            .filter { it.id > 0 && it.name.lowercase().endsWith(".zip") }
        val asset = zips.firstOrNull { it.name.lowercase().endsWith(".hometint.zip") } ?: zips.singleOrNull()
        return Release(o.long("id"), o.str("tag_name").take(100), asset) to tag
    }

    /**
     * Downloads [asset] of repository [repoId] into [into]; its SHA-256 and size. Redirects are followed by hand, to
     * GitHub's file hosts only; the API's credentials go to the API only.
     */
    fun download(repoId: Long, asset: Asset, into: File): Pair<String, Long> {
        if (asset.size > config.maxZipBytes) throw Rejected("too_large", 413)
        var url = api.resolve("repositories/$repoId/releases/assets/${asset.id}")
        var hops = 0
        while (true) {
            val first = hops == 0
            val b = HttpRequest.newBuilder(url).GET().timeout(Duration.ofSeconds(120)).header("User-Agent", USER_AGENT)
                .header("Accept", "application/octet-stream")
            if (first) auth()?.let { b.header("Authorization", it) }
            val r = send(b.build(), HttpResponse.BodyHandlers.ofInputStream())
            when (r.statusCode()) {
                200 -> return within(DOWNLOAD_SECONDS, r.body()) { save(it, into, r.headers().firstValueAsLong("Content-Length").orElse(-1)) }
                301, 302, 303, 307, 308 -> {
                    r.body().close()
                    val next = r.headers().firstValue("Location").orElse(null)?.let { runCatching { url.resolve(it) }.getOrNull() }
                    if (next == null || !allowed(next) || ++hops > 3) throw Rejected("github_unavailable", 502)
                    url = next
                }
                404 -> throw Rejected("no_library_asset", 404).also { r.body().close() }
                else -> throw Rejected("github_unavailable", 502).also { r.body().close() }
            }
        }
    }

    private fun save(input: InputStream, into: File, declared: Long): Pair<String, Long> {
        if (declared > config.maxZipBytes) throw Rejected("too_large", 413)
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        into.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > config.maxZipBytes) throw Rejected("too_large", 413)
                md.update(buf, 0, n)
                out.write(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) } to total
    }

    /** Where a download may be sent on to: GitHub's own hosts, over HTTPS (on this machine, the stand-in for GitHub). */
    private fun allowed(u: URI): Boolean {
        val host = u.host?.lowercase() ?: return false
        if (config.mockGithub) return u.scheme == api.scheme && host == api.host?.lowercase() && u.port == api.port
        return u.scheme == "https" && (u.port == -1 || u.port == 443) && u.userInfo == null && host in FILE_HOSTS
    }

    private fun repoJson(o: Map<String, Any?>): Repo {
        val owner = o.obj("owner") ?: throw Rejected("repo_not_found", 404)
        return Repo(o.long("id"), o.str("full_name").take(140), owner.long("id"), o.bool("private"), o.str("pushed_at").take(30), o.bool("fork"))
    }

    /** GET [path] of the API as JSON (at most [JSON_MAX] bytes): GitHub's ETag and the object, or null for "not modified". */
    private fun getJson(path: String, etag: String?): Pair<String, Map<String, Any?>?> {
        val b = HttpRequest.newBuilder(api.resolve(path)).GET().timeout(Duration.ofSeconds(20)).header("User-Agent", USER_AGENT)
            .header("Accept", "application/vnd.github+json").header("X-GitHub-Api-Version", "2022-11-28")
        auth()?.let { b.header("Authorization", it) }
        if (etag != null) b.header("If-None-Match", etag)
        val r = send(b.build(), HttpResponse.BodyHandlers.ofInputStream())
        return within(JSON_SECONDS, r.body()) { body ->
            when (r.statusCode()) {
                200 -> {
                    val bytes = moe.shiomi.hometint.format.LibraryZip.readLimited(body, JSON_MAX) ?: throw Rejected("github_unavailable", 502)
                    val tag = r.headers().firstValue("ETag").orElse("").take(200)
                    // (A list, as for a user's repositories, comes back as "items".)
                    val parsed = runCatching { Json.parse(bytes) }.getOrNull()
                    tag to ((parsed as? List<*>)?.let { mapOf("items" to it) } ?: parsed.asObject() ?: throw Rejected("github_unavailable", 502))
                }
                304 -> (etag ?: "") to null
                404 -> throw Rejected(if (path.endsWith("/releases/latest")) "no_release" else "repo_not_found", 404)
                else -> throw Rejected("github_unavailable", 502)
            }
        }
    }

    private fun <T> send(req: HttpRequest, handler: HttpResponse.BodyHandler<T>): HttpResponse<T> = try {
        http.send(req, handler)
    } catch (e: IOException) {
        throw Rejected("github_unavailable", 502)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw Rejected("github_unavailable", 502)
    }

    /** As the community's OAuth app (its client id and secret: a rate limit of its own; no user's token). */
    private fun auth(): String? = if (config.mockGithub || config.githubClientId.isEmpty()) null
        else "Basic " + Base64.getEncoder().encodeToString("${config.githubClientId}:${config.githubClientSecret}".toByteArray())

    companion object {
        private const val USER_AGENT = "HomeTint-Community-Server"
        private const val JSON_MAX = 2 shl 20
        /** Longest a JSON answer, and a download, may take to arrive in whole. */
        private const val JSON_SECONDS = 30L
        private const val DOWNLOAD_SECONDS = 180L
        /** Where GitHub sends release downloads. */
        private val FILE_HOSTS = setOf("objects.githubusercontent.com", "release-assets.githubusercontent.com", "github-releases.githubusercontent.com")
        private val OWNER = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?")
        private val NAME = Regex("[A-Za-z0-9._-]{1,100}")

        /** "owner/name" from what an author typed ("owner/name", or the repository's https://github.com/ address); null if it is neither. */
        fun parse(s: String): String? {
            val t = s.trim().removePrefix("https://").removePrefix("github.com/").removeSuffix("/").removeSuffix(".git")
            val parts = t.split('/')
            if (parts.size != 2) return null
            val (owner, name) = parts
            if (!OWNER.matches(owner) || !NAME.matches(name) || name == "." || name == "..") return null
            return "$owner/$name"
        }
    }
}
