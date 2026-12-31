// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import moe.shiomi.hometint.format.Contacts
import moe.shiomi.hometint.format.Json
import moe.shiomi.hometint.format.Limits
import moe.shiomi.hometint.format.LocalText
import moe.shiomi.hometint.format.Safe
import moe.shiomi.hometint.format.Support
import moe.shiomi.hometint.format.asObject
import moe.shiomi.hometint.format.bestEffort
import moe.shiomi.hometint.format.int
import moe.shiomi.hometint.format.list
import moe.shiomi.hometint.format.long
import moe.shiomi.hometint.format.str
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The community server's HTTP side (docs/COMMUNITY.md §4): the catalog and files for everyone; signing in with GitHub,
 * uploading, deleting and reporting for signed-in users; hiding and reading reports for admins. Uploads are published
 * as soon as they pass [Validator]; reports from enough different users hide a library until an admin decides.
 */
class Server(private val config: ServerConfig, private val store: Store,
             private val catalogFull: Int = CATALOG_FULL, private val catalogMost: Int = CATALOG_MOST) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NEVER).build()
    private val logins = ConcurrentHashMap<String, LoginRequest>()
    private val uploads = ConcurrentHashMap<String, MutableList<Long>>()
    private val limiter = RateLimiter()
    /** Every icon of a library, read from its zip for its page ([icon]). */
    private val icons = LibraryIcons(store.files)
    /** The apps each library has icons for, to tell whether it already has one wished for. */
    private val apps = LibraryApps(store.files)
    /** Library bytes sent today: everyone's totals kept in dataDir/traffic.json (a restart doesn't reset them). */
    private val traffic = DailyBytes(File(config.dataDir, "traffic.json"), setOf(ALL, ANONYMOUS))
    /** Totals by day for the admins' overview (see [Stats]: counts only, nothing about who). */
    private val stats = Stats(File(config.dataDir, "stats.json"))
    private val startedAt = System.currentTimeMillis()
    /**
     * Requests under way per client, those for pictures counted apart ([Call.picture]), and zips being sent per client;
     * pictures and zips in all as well: see [start].
     */
    private val clients = AtOnce(CLIENT_AT_ONCE)
    private val pictures = AtOnce(PICTURES_PER_CLIENT)
    private val pictureGate = java.util.concurrent.Semaphore(PICTURES_AT_ONCE)
    private val downloaders = AtOnce(DOWNLOADS_PER_CLIENT)
    private val downloadGate = java.util.concurrent.Semaphore(DOWNLOADS_AT_ONCE)
    /** Uploads arriving side by side, in all (each may take minutes from a slow phone). */
    private val receiveGate = java.util.concurrent.Semaphore(UPLOADS_RECEIVING)
    /** Data centres' networks (dataDir/networks.txt, if the operator keeps one): see [Networks]. */
    private val networks = Networks(File(config.dataDir, "networks.txt"))
    /** Countries or regions the service is not offered in, told by a country table on the server ([Regions]). */
    private val regions = Regions(File(config.dataDir, "geoip.csv"), config.blockedCountries, config.allowedCountries)
    /** Libraries kept in GitHub repositories ([GithubReleases]). */
    private val releases = GithubReleases(config)
    /** People's GitHub pictures ([GithubAvatars]), fetched one at a time in the background: no request waits for one. */
    private val githubAvatars = GithubAvatars(config)
    private val avatarFetcher = Executors.newSingleThreadExecutor { r -> Thread(r, "avatars").apply { isDaemon = true } }
    /** Users whose picture is being fetched or waits to be (each once in the queue). */
    private val avatarQueue: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    /**
     * Downloads not saved yet (library id -> how many); and who downloaded what today, so a person counts once a day
     * for a library: a user by number, others by their address hashed with a key made each day (in memory only).
     */
    private val newDownloads = ConcurrentHashMap<String, Int>()
    private val downloadedToday: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var downloadDay = 0L
    @Volatile private var daySalt = store.token(16)
    private val anonymousToday = java.util.concurrent.atomic.AtomicInteger()
    /** The authors' figures as last worked out, with the state version and day they are from. */
    @Volatile private var authorCache: Pair<String, List<AuthorStats>>? = null
    /** The pages' text, in the browser's language (Messages, from tools/i18n). */
    private val messages = Messages.load()
    /** The catalog and library pages for browsers. */
    private val webCss: ByteArray = Server::class.java.classLoader.getResourceAsStream("web/web.css")?.use { it.readBytes() } ?: ByteArray(0)
    private val webJs: ByteArray = Server::class.java.classLoader.getResourceAsStream("web/web.js")?.use { it.readBytes() } ?: ByteArray(0)
    // (The stylesheet's and the script's addresses name their content: see [asset].)
    private val cssVersion = sha256(webCss).take(12)
    private val jsVersion = sha256(webJs).take(12)
    private val web = Web(messages, URI(config.publicUrl).path.ifEmpty { "/" }, cssVersion, jsVersion, config.publicUrl, icons::index, config.maxZipBytes)
    private lateinit var server: HttpServer

    /**
     * A sign-in under way (docs/COMMUNITY.md §3): [challenge] is the hash of a secret only the app that started it
     * holds (PKCE, RFC 7636); [app] is the app's own link scheme the browser goes back to; [browser] binds the request
     * to the first browser that opened its page. GitHub's answer becomes a one-time [code] for that app; the session is
     * made only when the app shows the code with the secret.
     */
    private class LoginRequest(val id: String, val created: Long, val challenge: String, val app: String, val web: Boolean = false, val next: String = "/") {
        @Volatile var browser: String? = null
        @Volatile var login: String? = null
        @Volatile var userId: Long = 0
        @Volatile var code: String? = null
        @Volatile var codeUntil: Long = 0
        @Volatile var tries: Int = 0
        @Volatile var failed: String? = null
        @Volatile var seasoned: Boolean = false
        /** Signed in from a data centre's network (the browser at GitHub's return, or the app taking the session). */
        @Volatile var hosting: Boolean = false
        /** A web sign-in: its person agreed on the page (what is kept, by whom, where; their age). */
        @Volatile var agreed: Boolean = false
    }

    /** The threads requests are handled on ([start]). */
    private lateinit var pool: java.util.concurrent.ThreadPoolExecutor
    @Volatile private var stopped = false

    fun start(): HttpServer {
        fillPreviewKinds()
        // (Libraries and decisions from before fingerprints were kept: worked out from the zips kept.)
        store.fillPrints { Validator.printOf(File(store.files, it.sha256 + ".zip")) }
        // (Uploads, fetches and saves a crash broke off, left in the data folder.)
        store.cleanStale()
        seedUploads()
        // The JDK server's own limits, read once when the first server is made (an operator's -D… wins):
        // - a request still arriving after its time (the largest zip at 32 KB/s, plus two minutes) is dropped: a large
        //   library from a slow phone still gets in, and clients sending slowly can't hold the server for ever (each
        //   client has a few requests at once, a dozen uploads arrive at once in all, the connections are capped);
        // - an answer still being sent after its time (the largest zip at 16 KB/s) is dropped: a client that reads slowly,
        //   or not at all, can't hold a thread for ever;
        // - a request's headers are 32 KB at most (the proxy lets through 1 MB: kept in memory, a few hundred such would
        //   fill it);
        // - a body left unread (a request answered before it: signed out, too large) is read to its end after the answer
        //   and dropped, up to [DRAIN_BYTES], so the connection takes the next request. A connection closed with bytes
        //   still unread is reset, and the reset can take the answer with it: the client would see a broken connection
        //   instead of the error, through the proxy a 502. An empty body is read the same way: without it, every answer
        //   without a body (a redirect) would end its connection with the client unaware, and its next request would fail.
        //   The answer goes out before (Call.send flushes it), and the wait counts toward the client's requests at once.
        //   A larger body: the connection ends with the answer, and the client is told so;
        // - connections at once: beyond, a new one is closed at once (the proxy answers 502).
        fun limit(key: String, value: Any) {
            if (System.getProperty(key) == null) System.setProperty(key, value.toString())
        }
        limit("sun.net.httpserver.maxReqTime", requestSeconds(config.maxZipBytes))
        limit("sun.net.httpserver.maxRspTime", maxOf(600L, 120 + config.maxZipBytes / MIN_SEND_RATE))
        limit("sun.net.httpserver.maxReqHeaderSize", 32 shl 10)
        limit("sun.net.httpserver.drainAmount", DRAIN_BYTES)
        limit("jdk.httpserver.maxConnections", MAX_CONNECTIONS)
        // (The country table read before the first request: blocking is never open while it loads.)
        if (regions.active) bestEffort { regions.loadNow() }
        server = HttpServer.create(InetSocketAddress(config.bind, config.port), 64)
        // Requests handled [THREADS] at a time, the next [WAITING] in turn; beyond that a connection is closed at once (the
        // JDK server closes what its executor refuses). Memory is spent only on what is handled: a flood can't use it up,
        // nor restart the server and with it the day's counts. (Platform threads, not virtual ones: before Java 24 a
        // virtual thread writing to a slow client inside the JDK server's synchronized write holds its carrier, and a few
        // slow readers would stop every request.)
        val n = java.util.concurrent.atomic.AtomicInteger()
        pool = java.util.concurrent.ThreadPoolExecutor(THREADS, THREADS, 60, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.ArrayBlockingQueue<Runnable>(WAITING)) { r -> Thread(r, "http-" + n.incrementAndGet()) }.apply { allowCoreThreadTimeOut(true) }
        server.executor = pool
        server.createContext("/") { ex ->
            val c = Call(ex)
            // (A few requests at once per client: one client's slow requests can't take every thread. More of a page's
            // pictures, which are small and asked for together; those of all clients leave threads for the rest.)
            val client = runCatching { c.client }.getOrDefault("")
            val entered = enter(c, client)
            try {
                ex.responseHeaders.add("X-Content-Type-Options", "nosniff")
                if (entered) route(c) else busy(c)
            } catch (e: Rejected) {
                bestEffort { if (e.code == "busy") busy(c) else c.error(e.status, e.code) }
            } catch (e: Exception) {
                // (The path as sent, cut, control characters replaced: a request can't write lines of its own into the log.)
                val path = ex.requestURI.rawPath.orEmpty().take(200).map { if (it.isISOControl()) '?' else it }.joinToString("")
                System.err.println("${ex.requestMethod} $path: ${e.javaClass.name}")
                bestEffort { c.error(500, "server_error") }
            } finally {
                // (A body left unread is read and dropped here, still counted as one of the client's requests: see
                // drainAmount above.)
                bestEffort { ex.close() }
                if (entered) leave(c, client)
            }
        }
        server.start()
        // Accounts whose deletion time came (also right away, for those due while the server was down).
        purger.scheduleWithFixedDelay({
            bestEffort { purgeDue() }
            bestEffort { pruneFiles() }
            bestEffort { flushDownloads() }
        }, 0, 10, java.util.concurrent.TimeUnit.MINUTES)
        // (The day's library bytes in all, kept: a restart, wanted or not, doesn't hand them out again.)
        purger.scheduleWithFixedDelay({ bestEffort { traffic.save() }; bestEffort { stats.save() } }, 15, 15, java.util.concurrent.TimeUnit.SECONDS)
        // Libraries kept in GitHub repositories: each asked about its latest release every few hours.
        syncer.scheduleWithFixedDelay({ bestEffort { syncRepos() } }, 2, 30, java.util.concurrent.TimeUnit.MINUTES)
        return server
    }

    /** Stops answering, then saves what is held in memory for a moment (counts, likes); once. */
    fun stop() {
        if (stopped) return
        stopped = true
        server.stop(0)
        pool.shutdown()
        bestEffort { pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }
        pool.shutdownNow()
        purger.shutdownNow()
        syncer.shutdownNow()
        // (A picture still arriving is let go; one being saved is saved before the state is left to anyone else.)
        avatarFetcher.shutdownNow()
        bestEffort { avatarFetcher.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }
        bestEffort { flushDownloads() }
        bestEffort { traffic.save() }
        bestEffort { stats.save(force = true) }
        bestEffort { store.flush() }
    }

    /** Counts request [c] among those of [client] under way; false (nothing counted) when there are too many. */
    private fun enter(c: Call, client: String): Boolean {
        if (!c.picture) return clients.enter(client)
        if (!pictures.enter(client)) return false
        return pictureGate.tryAcquire().also { if (!it) pictures.leave(client) }
    }

    /** The request [enter] counted is over. */
    private fun leave(c: Call, client: String) {
        if (!c.picture) return clients.leave(client)
        pictureGate.release()
        pictures.leave(client)
    }

    /** Too much at once: come back in a moment (503 "busy"). */
    private fun busy(c: Call) {
        c.ex.responseHeaders.set("Retry-After", "10")
        refuse(c, 503, "busy")
    }

    /** [code] as an answer: to a browser that went to a file's address (a download's link), a page that says it. */
    private fun refuse(c: Call, status: Int, code: String) {
        if (!c.path.startsWith("/files/") || !c.header("Accept").orEmpty().contains("text/html")) return c.error(status, code)
        val lang = webLang(c)
        c.webHtml(status, web.page(lang, config.name, web.problem(lang, messages.text(lang.tag, Web.errorKey(code)), "/"), webViewer(c)), lang.tag)
    }

    /**
     * The day's uploads per user as the libraries tell them (each one's latest upload): a restart doesn't give the day's
     * uploads out again. (Taken from what the state keeps anyway: the counts themselves stay in memory only.)
     */
    private fun seedUploads(now: Long = System.currentTimeMillis()) {
        for (l in store.all()) {
            if (l.ownerId != 0L && now - l.updated < 86_400_000L) uploads.computeIfAbsent(l.ownerId.toString()) { mutableListOf() }.add(l.updated)
        }
    }

    /** Waits (a few seconds at most) until no picture is being fetched in the background: for tests that depend on it. */
    internal fun awaitBackground(timeoutMs: Long = 10_000) {
        val until = System.currentTimeMillis() + timeoutMs
        while (avatarQueue.isNotEmpty() && System.currentTimeMillis() < until) Thread.sleep(10)
    }

    private val purger = Executors.newSingleThreadScheduledExecutor()
    private val syncer = Executors.newSingleThreadScheduledExecutor()

    /** A sign-in, for the admins' overview; a first one when the server knew nothing of [userId] (see [Store.people]). */
    private fun countSignIn(userId: Long) {
        if (userId !in store.people()) stats.add("account:new")
        stats.add("signin")
    }

    /**
     * Counts an upload of [key]'s at [stamp] if fewer than [max] were counted since [since]; false (nothing counted)
     * otherwise. One step with the purge, which drops a list it finds empty.
     */
    private fun takeUpload(key: String, since: Long, max: Int, stamp: Long): Boolean {
        var ok = false
        uploads.compute(key) { _, old ->
            val list = old ?: mutableListOf()
            synchronized(list) {
                list.removeAll { it < since }
                ok = list.size < max
                if (ok) list += stamp
                list.takeIf { it.isNotEmpty() }
            }
        }
        return ok
    }

    /** The upload counted at [stamp] for [key] uncounted (it didn't go ahead). */
    private fun giveUpload(key: String, stamp: Long) {
        uploads.computeIfPresent(key) { _, list -> synchronized(list) { list.remove(stamp); list.takeIf { it.isNotEmpty() } } }
    }

    /** Counts a download of library [id] by [who] (once a day each; "a…": someone signed out). */
    private fun countDownload(id: String, who: String) {
        val day = System.currentTimeMillis() / 86_400_000
        // (Later days only: a thread that read the clock just before midnight must not turn the day back.)
        if (day > downloadDay) synchronized(downloadedToday) {
            if (day > downloadDay) {
                flushDownloads()
                downloadedToday.clear()
                anonymousToday.set(0)
                daySalt = store.token(16)
                downloadDay = day
            }
        }
        // (A flood of addresses can't make the list grow without end: beyond it, the day's signed-out downloads go
        // uncounted; signed-in users still count.)
        if (who.startsWith("a") && anonymousToday.get() >= DOWNLOADERS_MAX) return
        if (downloadedToday.add("$id:$who")) {
            if (who.startsWith("a")) anonymousToday.incrementAndGet()
            newDownloads.merge(id, 1, Int::plus)
            stats.add("download:counted")
        }
    }

    /** Saves the downloads counted since the last time (every ten minutes, at a new day, when stopping). */
    internal fun flushDownloads() {
        if (newDownloads.isEmpty()) return
        val counts = HashMap<String, Int>()
        for (k in newDownloads.keys.toList()) newDownloads.remove(k)?.let { counts[k] = it }
        store.addDownloads(counts, downloadDay.takeIf { it > 0 } ?: (System.currentTimeMillis() / 86_400_000))
    }

    /** Deletes the accounts whose time has come. */
    internal fun purgeDue(now: Long = System.currentTimeMillis()) {
        for (p in store.dueDeletions(now)) store.deleteAccount(p.userId, p.login)
        for (l in store.expired(now)) store.remove(l.id, "expired")
        store.pruneKept(now - KEPT_MS)
        store.pruneDecisions(now - STRIKE_MS, now - BAN_RECORD_MS)
        store.pruneReports(now - REPORT_MS)
        store.pruneIncidents(now - STRIKE_MS)
        store.pruneAudit(now - STRIKE_MS)
        // (Who withdrew something is needed only while their uploads wait for an admin for it.)
        store.pruneWithdrawn(now - STRIKE_MS, now - config.moderation.holdDays * 86_400_000L)
        store.pruneOverruled(now - REPORT_MS)
        store.pruneDeletedReviews(now - Store.DELETED_KEEP_MS)
        store.pruneWishes(now - WISH_KEEP_MS, now - Store.DELETED_KEEP_MS)
        store.pruneFeedback(now - WISH_KEEP_MS, now - Store.DELETED_KEEP_MS)
        store.pruneSessions(now)
        // (Counts older than their window count for nothing: the maps keep only the recent.)
        limiter.prune(now)
        // (What was taken back goes from memory too once it can no longer be undone.)
        takenBack.values.removeIf { now - it.second > WISH_UNDO_MS }
        feedbackTaken.values.removeIf { now - it.second > WISH_UNDO_MS }
        // (Each list dropped in the same step that finds it empty, as takeUpload adds to one: no upload is counted in a
        // list already dropped.)
        for (key in uploads.keys) uploads.computeIfPresent(key) { _, list ->
            synchronized(list) { list.removeAll { now - it > 86_400_000 }; list.takeIf { it.isNotEmpty() } }
        }
    }

    /**
     * Deletes the payment code pictures no profile shows and the pictures of people no profile (nor report waiting for an
     * admin) names, once a day old: one just uploaded may not be saved in a profile yet.
     */
    internal fun pruneFiles(now: Long = System.currentTimeMillis()) {
        val codes = store.usedCodes()
        val avatars = store.usedAvatars()
        store.files.listFiles()?.forEach { f ->
            val used = CODE_FILE.matchEntire(f.name)?.let { it.groupValues[1] in codes }
                ?: AVATAR_FILE.matchEntire(f.name)?.let { it.groupValues[1] in avatars } ?: return@forEach
            if (!used && now - f.lastModified() > 86_400_000L) f.delete()
        }
    }

    // ---- routing ---------------------------------------------------------------------------------------------------

    private fun route(c: Call) {
        val p = c.path
        // (HEAD is GET without the body: the same answer, its headers only; send() leaves the body out.)
        val m = if (c.method == "HEAD") "GET" else c.method
        // (Where the service is not offered: the policies only, and the server's description saying so.)
        if (regions.active && !regionFree(m, p) && regions.blocks(c.ip)) return regionBlocked(c)
        when {
            m == "GET" && p == "/api/v1/catalog" -> catalog(c)
            m == "GET" && p == "/api/v1/apps" -> catalogApps(c)
            (m == "GET" || m == "HEAD") && p.startsWith("/files/") -> file(c, p.removePrefix("/files/"))
            m == "POST" && p == "/api/v1/login" -> loginStart(c)
            m == "POST" && p.startsWith("/api/v1/login/") && p.endsWith("/redeem") ->
                loginRedeem(c, p.removePrefix("/api/v1/login/").removeSuffix("/redeem"))
            m == "POST" && p.startsWith("/api/v1/login/") -> loginPoll(c, p.removePrefix("/api/v1/login/"))
            m == "GET" && p == "/login/callback" -> loginCallback(c)
            m == "POST" && p.startsWith("/login/") && p.endsWith("/agree") -> loginAgree(c, p.removePrefix("/login/").removeSuffix("/agree"))
            m == "GET" && p == "/api/v1/info" -> info(c)
            m == "GET" && p.startsWith("/login/") -> loginPage(c, p.removePrefix("/login/"))
            m == "POST" && p == "/api/v1/logout" -> logout(c)
            m == "GET" && p == "/api/v1/me" -> me(c)
            m == "DELETE" && p == "/api/v1/me" -> deleteAccount(c)
            m == "POST" && p == "/api/v1/me/restore" -> restoreAccount(c)
            m == "GET" && p == "/api/v1/me/export" -> export(c)
            m == "PUT" && p == "/api/v1/me/profile" -> profile(c)
            m == "POST" && p == "/api/v1/me/codes" -> supportCode(c)
            m == "POST" && p == "/api/v1/me/avatar" -> avatarUpload(c)
            m == "DELETE" && p == "/api/v1/me/avatar" -> avatarDelete(c)
            (m == "PUT" || m == "DELETE") && p.startsWith("/api/v1/libraries/") && p.endsWith("/like") ->
                like(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/like"), m == "PUT")
            m == "PUT" && p.startsWith("/api/v1/libraries/") && p.endsWith("/visibility") ->
                visibility(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/visibility"))
            (m == "PUT" || m == "DELETE") && p.startsWith("/api/v1/libraries/") && p.endsWith("/favorite") ->
                favorite(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/favorite"), m == "PUT")
            m == "GET" && p.startsWith("/api/v1/libraries/") && p.count { it == '/' } == 4 -> oneLibrary(c, p.removePrefix("/api/v1/libraries/"))
            m == "GET" && p.startsWith("/api/v1/libraries/") && p.endsWith("/reviews") ->
                reviews(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/reviews"))
            m == "PUT" && p.startsWith("/api/v1/libraries/") && p.endsWith("/review") ->
                putReview(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/review"))
            m == "DELETE" && p.startsWith("/api/v1/libraries/") && p.endsWith("/review") ->
                deleteReview(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/review"))
            m == "POST" && p.startsWith("/api/v1/reviews/") && p.endsWith("/report") ->
                reportReview(c, p.removePrefix("/api/v1/reviews/").removeSuffix("/report"))
            (m == "PUT" || m == "DELETE") && p.startsWith("/api/v1/reviews/") && p.endsWith("/reply") ->
                reply(c, p.removePrefix("/api/v1/reviews/").removeSuffix("/reply"), m == "PUT")
            m == "POST" && p == "/api/v1/me/replies/seen" -> repliesSeen(c)
            m == "GET" && p == "/api/v1/me/reviews" -> myReviews(c)
            m == "POST" && p == "/api/v1/me/reviews/seen" -> reviewsSeen(c)
            m == "GET" && p == "/api/v1/me/written" -> myWritten(c)
            m == "GET" && p == "/api/v1/me/stats" -> myStats(c)
            m == "GET" && p == "/api/v1/me/wishes" -> myWishes(c)
            m == "POST" && p == "/api/v1/me/wishes/seen" -> wishesSeen(c, received = false)
            m == "POST" && p.startsWith("/api/v1/me/wishes/") && p.endsWith("/report") -> reportAnswer(c, p.removePrefix("/api/v1/me/wishes/").removeSuffix("/report"), wish = true)
            m == "POST" && p.startsWith("/api/v1/me/feedback/") && p.endsWith("/report") -> reportAnswer(c, p.removePrefix("/api/v1/me/feedback/").removeSuffix("/report"), wish = false)
            m == "DELETE" && p.startsWith("/api/v1/me/wishes/") -> withdrawWish(c, p.removePrefix("/api/v1/me/wishes/"))
            m == "PUT" && p.startsWith("/api/v1/me/wishes/") -> restoreWish(c, p.removePrefix("/api/v1/me/wishes/"))
            m == "GET" && p == "/api/v1/me/pools" -> myPools(c)
            m == "POST" && p == "/api/v1/me/pools/seen" -> wishesSeen(c, received = true)
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/wishes/check") ->
                checkWish(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/wishes/check"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/wishes/answer") ->
                answerWishes(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/wishes/answer"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/wishes/report") ->
                reportWish(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/wishes/report"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/wishes") -> wish(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/wishes"))
            m == "GET" && p.startsWith("/api/v1/libraries/") && p.endsWith("/wishes") -> pool(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/wishes"))
            m == "PUT" && p.startsWith("/api/v1/libraries/") && p.endsWith("/wishes") -> takeWishes(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/wishes"))
            m == "GET" && p == "/api/v1/me/feedback" -> myFeedback(c)
            m == "POST" && p == "/api/v1/me/feedback/seen" -> feedbackSeen(c, received = false)
            m == "DELETE" && p.startsWith("/api/v1/me/feedback/") -> withdrawFeedback(c, p.removePrefix("/api/v1/me/feedback/"))
            m == "PUT" && p.startsWith("/api/v1/me/feedback/") -> restoreFeedback(c, p.removePrefix("/api/v1/me/feedback/"))
            m == "GET" && p == "/api/v1/me/inboxes" -> myInboxes(c)
            m == "POST" && p == "/api/v1/me/inboxes/seen" -> feedbackSeen(c, received = true)
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/feedback/answer") ->
                answerFeedback(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/feedback/answer"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/feedback/report") ->
                reportFeedback(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/feedback/report"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/feedback") -> writeFeedback(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/feedback"))
            m == "GET" && p.startsWith("/api/v1/libraries/") && p.endsWith("/feedback") -> inbox(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/feedback"))
            m == "PUT" && p.startsWith("/api/v1/libraries/") && p.endsWith("/feedback") -> takeFeedback(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/feedback"))
            m == "POST" && p.startsWith("/api/v1/admin/feedback/") -> adminFeedback(c, p.removePrefix("/api/v1/admin/feedback/"))
            m == "POST" && p.startsWith("/api/v1/admin/wishes/") -> adminWish(c, p.removePrefix("/api/v1/admin/wishes/"))
            m == "POST" && p == "/api/v1/me/admin" -> answerAppointment(c)
            m == "GET" && p == "/api/v1/admin/reviews" -> adminReviews(c)
            m == "POST" && p.startsWith("/api/v1/admin/reviews/") -> adminReview(c, p.removePrefix("/api/v1/admin/reviews/"))
            m == "GET" && p == "/api/v1/admin/admins" -> adminAdmins(c)
            m == "POST" && p == "/api/v1/admin/admins" -> appoint(c)
            m == "GET" && p == "/privacy" -> privacy(c)
            m == "POST" && p == "/api/v1/libraries" -> upload(c)
            m == "DELETE" && p.startsWith("/api/v1/libraries/") && p.count { it == '/' } == 4 -> delete(c, p.removePrefix("/api/v1/libraries/"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/report") ->
                report(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/report"))
            m == "GET" && p == "/api/v1/admin/reports" -> adminReports(c)
            m == "GET" && p == "/api/v1/admin/queue" -> adminQueue(c)
            m == "GET" && p == "/api/v1/admin/overview" -> adminOverview(c)
            m == "GET" && p == "/api/v1/admin/search" -> adminSearch(c)
            m == "GET" && p == "/api/v1/admin/audit" -> adminAudit(c)
            m == "GET" && p == "/api/v1/admin/kept" -> adminKept(c)
            m == "GET" && p.startsWith("/api/v1/admin/kept/") -> adminKeptFile(c, p.removePrefix("/api/v1/admin/kept/"))
            m == "GET" && p.startsWith("/api/v1/admin/users/") -> adminPerson(c, p.removePrefix("/api/v1/admin/users/"))
            m == "GET" && p.startsWith("/api/v1/admin/libraries/") -> adminLibrary(c, p.removePrefix("/api/v1/admin/libraries/"))
            m == "POST" && p.startsWith("/api/v1/admin/users/") -> adminUser(c, p.removePrefix("/api/v1/admin/users/"))
            m == "POST" && p.startsWith("/api/v1/users/") && p.endsWith("/report") -> reportUser(c, p.removePrefix("/api/v1/users/").removeSuffix("/report"))
            m == "POST" && p.startsWith("/api/v1/admin/decisions/") -> adminDecision(c, p.removePrefix("/api/v1/admin/decisions/"))
            m == "POST" && p.startsWith("/api/v1/decisions/") && p.endsWith("/appeal") ->
                appeal(c, p.removePrefix("/api/v1/decisions/").removeSuffix("/appeal"))
            m == "POST" && p.startsWith("/api/v1/admin/libraries/") -> adminAction(c, p.removePrefix("/api/v1/admin/libraries/"))
            m == "GET" && p == "/api/v1/authors" -> authors(c)
            (m == "PUT" || m == "DELETE") && p.startsWith("/api/v1/authors/") && p.endsWith("/follow") ->
                follow(c, p.removePrefix("/api/v1/authors/").removeSuffix("/follow"), m == "PUT")
            m == "GET" && p.startsWith("/api/v1/authors/") && p.count { it == '/' } == 4 -> author(c, p.removePrefix("/api/v1/authors/"))
            m == "POST" && p == "/api/v1/repos" -> repoPublish(c)
            m == "GET" && p == "/api/v1/me/repos" -> myRepos(c)
            m == "PUT" && p.startsWith("/api/v1/libraries/") && p.endsWith("/repo") -> repoLink(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/repo"))
            m == "DELETE" && p.startsWith("/api/v1/libraries/") && p.endsWith("/repo") -> repoUnlink(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/repo"))
            m == "POST" && p.startsWith("/api/v1/libraries/") && p.endsWith("/repo/sync") ->
                repoSync(c, p.removePrefix("/api/v1/libraries/").removeSuffix("/repo/sync"))
            m == "GET" && p == "/authors" -> webAuthors(c)
            config.mockGithub && p.startsWith("/mock/github/") -> mockGithub(c, p.removePrefix("/mock/github"))
            m == "GET" && p == "/" -> webCatalog(c)
            m == "GET" && p == "/sign-in" -> webSignIn(c)
            m == "GET" && p == "/language" -> webLanguage(c)
            m == "GET" && p == "/regions" -> webRegions(c)
            m == "GET" && p == "/support" -> webSupport(c)
            m == "GET" && p == "/admin" -> webAdmin(c)
            m == "GET" && p == "/admin/overview" -> webAdminOverview(c)
            m == "GET" && p == "/admin/search" -> webAdminSearch(c)
            m == "GET" && p == "/admin/audit" -> webAdminAudit(c)
            m == "GET" && p == "/admin/admins" -> webAdmins(c)
            m == "GET" && p.startsWith("/admin/user/") && p.count { it == '/' } == 3 -> webAdminUser(c, p.removePrefix("/admin/user/"))
            m == "GET" && p.startsWith("/admin/library/") && p.count { it == '/' } == 3 -> webAdminLibrary(c, p.removePrefix("/admin/library/"))
            m == "GET" && p == "/rules" -> docPage(c, RULES_DOCS, "rules", "community_rules")
            m == "POST" && p == "/sign-out" -> webSignOut(c)
            m == "GET" && p == "/me" -> webMe(c)
            m == "GET" && p == "/me/reviews" -> webMyReviews(c, received = true)
            m == "GET" && p == "/me/written" -> webMyReviews(c, received = false)
            m == "GET" && p == "/me/stats" -> webStats(c)
            m == "GET" && (p == "/me/wishes" || p.startsWith("/me/wishes/")) -> webRequests(c, wishes = true, p.removePrefix("/me/wishes").removePrefix("/").ifEmpty { null })
            m == "GET" && (p == "/me/feedback" || p.startsWith("/me/feedback/")) -> webRequests(c, wishes = false, p.removePrefix("/me/feedback").removePrefix("/").ifEmpty { null })
            m == "GET" && p.startsWith("/me/delete/") -> webDeleteAsk(c, p.removePrefix("/me/delete/"))
            m == "GET" && p == "/me/export" -> webExport(c)
            m == "GET" && p == "/account" -> webAccount(c)
            m == "GET" && p == "/saved" -> webSaved(c)
            m == "GET" && p == "/me/delete-account" -> webDeleteAccountAsk(c)
            m == "GET" && p == "/favicon.svg" -> {
                c.ex.responseHeaders.add("Cache-Control", "public, max-age=86400")
                c.send(200, "image/svg+xml", Web.FAVICON.toByteArray())
            }
            m == "POST" && p == "/web/upload" -> webUpload(c)
            m == "POST" && p == "/web/avatar" -> webAvatar(c)
            m == "POST" && p.startsWith("/web/") -> webAction(c, p.removePrefix("/web/"))
            m == "GET" && p == "/web.js" -> asset(c, "text/javascript; charset=utf-8", webJs, jsVersion)
            m == "GET" && p.startsWith("/library/") && p.endsWith("/reviews") && p.count { it == '/' } == 3 ->
                webLibraryReviews(c, p.removePrefix("/library/").removeSuffix("/reviews"))
            m == "GET" && p.startsWith("/library/") && p.count { it == '/' } == 2 -> webLibrary(c, p.removePrefix("/library/"))
            m == "GET" && p.startsWith("/user/") && p.count { it == '/' } == 2 -> webUser(c, p.removePrefix("/user/"))
            m == "GET" && p == "/web.css" -> asset(c, "text/css; charset=utf-8", webCss, cssVersion)
            m == "GET" && !p.startsWith("/api/") && !p.startsWith("/files/") && !p.startsWith("/login/") -> {
                val lang = webLang(c)
                c.webHtml(404, web.page(lang, "404 · " + config.name, web.notFound(lang), webViewer(c)), lang.tag)
            }
            else -> c.error(404, "not_found")
        }
    }

    /**
     * The pages' stylesheet or script: kept for good under the address that names this very one ([version]: "v"); under
     * any other, as a page from before a new server asks for it, for an hour.
     */
    private fun asset(c: Call, type: String, bytes: ByteArray, version: String) {
        c.ex.responseHeaders.add("Cache-Control", if (c.query["v"] == version) "public, max-age=31536000, immutable" else "public, max-age=3600")
        c.send(200, type, bytes)
    }

    /**
     * Libraries from before the server kept what each preview is: looked at once (a white mask is a Monet icon), so the
     * app and the pages draw them as they are.
     */
    private fun fillPreviewKinds() {
        for (l in store.all()) {
            if (l.previews.isEmpty() || l.previewKinds.size == l.previews.size) continue
            val kinds = l.previews.mapIndexed { i, name ->
                l.previewKinds.getOrNull(i) ?: File(store.files, name).takeIf { it.isFile }?.readBytes()?.let(Pictures::looksMono)
                    ?.let { if (it) "mono" else "color" } ?: l.kind(i)
            }
            store.update(l.id) { it.copy(previewKinds = kinds) }
        }
    }

    /** A visitor from where the service is not offered: the API says so; pages say it plainly, with the policies. */
    private fun regionBlocked(c: Call) {
        if (c.path.startsWith("/api/") || c.path.startsWith("/files/") || c.method != "GET") return c.error(451, "region_unsupported")
        val lang = webLang(c)
        c.webHtml(451, web.page(lang, config.name, web.unavailable(lang), bare = true), lang.tag)
    }

    // ---- the pages for browsers (Web) -----------------------------------------------------------------------------

    private fun webItem(l: Library, ratings: Pair<Int, Int> = store.ratings(l.id)) = Web.Item(l, store.likeCount(l.id), store.supportFor(l), store.nameFor(l),
        store.downloadCount(l.id), shownAvatar(store.profile(l.ownerId)), ratings.first, ratings.second)

    /** The catalog's libraries, with their ratings (counted in one pass over the reviews). */
    private fun webItems(): List<Web.Item> {
        val ratings = store.reviews().filter(store::shown).groupBy { it.library }.mapValues { (_, rs) -> rs.count { it.up } to rs.count { !it.up } }
        return store.all().filter(::listed).map { webItem(it, ratings[it.id] ?: (0 to 0)) }
    }

    /** Who is looking at a page (signed in on the web), with what the page needs for them. */
    private fun webViewer(c: Call): Web.Viewer? = webSession(c)?.let { webViewer(it) }

    /** [webViewer] for web session [s], one a page already has. */
    private fun webViewer(s: Session): Web.Viewer {
        // (Using the community under the policies as they are now: their GitHub picture is fetched if a day old.)
        refreshGithubAvatar(s.userId, s.login)
        return Web.Viewer(s.login, s.userId, store.profile(s.userId)?.name.orEmpty(), csrf(s), store.likedBy(s.userId).toSet(), store.favoritesOf(s.userId).toSet(),
            banned = store.banned(s.userId), admin = isAdmin(s), following = store.following(s.userId).toSet(), avatar = shownAvatar(store.profile(s.userId)))
    }

    /** "My uploads" on the web: uploading, new versions, who sees them, deleting (the account is on its own page). */
    private fun webMe(c: Call) {
        val lang = webLang(c)
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/me")
        val mine = store.byOwnerId(s.userId, s.login).sortedByDescending { it.updated }.map(::webItem)
        val title = messages.text(lang.tag, "community_mine")
        val now = System.currentTimeMillis()
        val warned = !store.banned(s.userId) && store.strikes(s.userId, now - STRIKE_MS) > 0
        val notices = store.decisionsOf(s.userId).filter { it.gone == 0L || it.kind == "account" }.sortedByDescending { it.at }
            .map { Web.Notice(it, it.status.isEmpty() && now <= it.at + APPEAL_MS, it.at + APPEAL_MS, warned) }
        val viewer = webViewer(s)
        val down = mine.map { it.lib.id }.filter { store.libraryBan(it) != null }.toSet()
        val repos = mine.mapNotNull { i -> store.repoLink(i.lib.id)?.let { i.lib.id to it } }.toMap()
        c.webHtml(200, web.page(lang, "$title · " + config.name, web.me(lang, viewer, mine, config.privateDays, notices, down, repos, ownProfile(s),
            c.query["done"]?.takeIf { it == "deleted" }, c.query["uploaded"]?.let { id -> mine.firstOrNull { it.lib.id == id }?.lib?.name }, standing(s)),
            viewer, current = "mine"), lang.tag)
    }

    /** How many cards a list shows ("n", in steps of [Web.PAGE], at most [SHOWN_MAX]). */
    private fun shown(c: Call): Int =
        (c.query["n"]?.toIntOrNull() ?: Web.PAGE).coerceIn(Web.PAGE, SHOWN_MAX).let { it - it % Web.PAGE }

    private fun ownProfile(s: Session): Web.OwnProfile {
        val p = store.profile(s.userId)
        return Web.OwnProfile(p?.name.orEmpty(), p?.bio.orEmpty(), p?.contacts.orEmpty(), p?.deleteAt ?: 0L, config.deleteAfterDays,
            avatarChoice(p), avatarFileUrl(p?.githubAvatar.orEmpty()), avatarFileUrl(p?.customAvatar.orEmpty()), p?.avatarLocked == true, p?.avatarHidden == true, shownAvatar(p))
    }

    /** One's account on the web: the profile, one's author page, one's data, signing out, deleting the account. */
    private fun webAccount(c: Call) {
        val lang = webLang(c)
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/account")
        val viewer = webViewer(s)
        // (Their author page exists while others can see one of their libraries.)
        val authorPage = !viewer.banned && store.byOwnerId(s.userId, s.login).any(::listed)
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "community_account") + " · " + config.name, web.account(lang, viewer, ownProfile(s), authorPage, standing(s)),
            viewer, back = "/"), lang.tag)
    }

    /** What one keeps, on the web. */
    private fun webSaved(c: Call) {
        val lang = webLang(c)
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/saved")
        val kept = store.favoritesOf(s.userId).asReversed().mapNotNull { store.get(it)?.takeIf(::listed) }.map(::webItem)
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "community_kept") + " · " + config.name, web.saved(lang, kept), webViewer(c), back = "/"), lang.tag)
    }

    // ---- ratings, reviews and figures on the web: what the API answers, shown as pages ---------------------------------

    /** A review as the API's JSON for it says it ([reviewJson], [adminReviewJson]): the same rules on the web pages. */
    private fun webReview(m: Map<String, Any?>): Web.ReviewView {
        val login = m["login"] as String?
        val reply = (m["reply"] as Map<*, *>?)?.let {
            Web.ReplyView(it["text"] as String, (it["at"] as Number).toLong(), (it["edited"] as Number).toLong(), it["hidden"] == true, it["removed"] == true)
        }
        fun reports(key: String) = (m[key] as List<*>?).orEmpty().map { it as Map<*, *> }
            .map { Web.ReportLine(it["reason"] as String, it["note"] as String, (it["at"] as Number).toLong()) }
        return Web.ReviewView(m["id"] as String, m["library"] as String, m["up"] == true, m["text"] as String, (m["at"] as Number).toLong(),
            (m["edited"] as Number).toLong(), login?.let { (m["name"] as String?) ?: "@$it" }, login, m["avatar"] as String?, m["role"] as String?,
            m["anonymous"] == true, mine = m["mine"] == true, hidden = m["hidden"] == true, removed = m["removed"] == true, reply = reply,
            canReply = m["canReply"] == true, libraryName = m["libraryName"] as String?, new = m["new"] == true, newReply = m["newReply"] == true,
            user = (m["user"] as Number?)?.toLong() ?: 0L, reports = reports("reports"), replyReports = reports("replyReports"),
            deleted = (m["deleted"] as Number?)?.toLong() ?: 0L)
    }

    /** A library's reviews as [reviewsPage] answers them (from [offset]), for its web pages. */
    private fun webReviews(m: Map<String, Any?>, offset: Int): Web.Reviews {
        val ratings = m["ratings"] as Map<*, *>
        val counts = m["counts"] as Map<*, *>
        fun n(map: Map<*, *>, key: String) = (map[key] as Number).toInt()
        @Suppress("UNCHECKED_CAST")
        return Web.Reviews(n(ratings, "up"), n(ratings, "down"), n(counts, "all"), n(counts, "up"), n(counts, "down"), m["filter"] as String?,
            (m["total"] as Number).toInt(), offset, (m["reviews"] as List<Map<String, Any?>>).map(::webReview), (m["mine"] as Map<String, Any?>?)?.let(::webReview),
            m["canReview"] == true, m["why"] as String?, m["author"] == true, (m["maxLength"] as Number).toInt(), (m["maxLines"] as Number).toInt())
    }

    /** [s]'s part in reviews and moderation, for their own pages (as the app's account answer says it). */
    private fun standing(s: Session): Web.Standing {
        val mine = store.byOwnerId(s.userId, s.login)
        return Web.Standing(mine.isNotEmpty(), if (mine.isEmpty()) 0 else newReviews(s, mine), newReplies(s), role(s.userId, s.login),
            store.appointment(s.userId)?.accepted == 0L, wishNews(s, mine).int("new"), wishNews(s, mine).int("confirm"),
            feedbackNews(s, mine).int("new"), feedbackNews(s, mine).int("confirm"))
    }

    /** The wishes ([wishes]) or feedback the user's libraries got: a list of those, or library [id]'s own page. */
    private fun webRequests(c: Call, wishes: Boolean, id: String?) {
        val lang = webLang(c)
        val path = (if (wishes) "me/wishes" else "me/feedback") + if (id == null) "" else "/$id"
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/$path")
        limiter.check("me:" + s.userId, 300, 60_000)
        val viewer = webViewer(s)
        val looked = if (wishes) store.poolSeen(s.userId) else store.inboxSeen(s.userId)
        val title = messages.text(lang.tag, if (wishes) "wishes_received" else "feedback_received")
        val body = if (id == null) web.requestLibraries(lang, viewer, wishes, if (wishes) pools(s, looked) else inboxes(s, looked)) else {
            val l = store.get(id)?.takeIf { owns(s, it) } ?: return c.webHtml(404, web.page(lang, config.name, web.problem(lang, messages.text(lang.tag, Web.errorKey("not_found")), "/account"), viewer), lang.tag)
            val offset = c.query["offset"]?.toIntOrNull()?.coerceIn(0, POOL_MAX) ?: 0
            web.requests(lang, viewer, wishes, if (wishes) poolJson(l, looked) else inboxJson(l, looked), offset)
        }
        c.webHtml(200, web.page(lang, "$title · " + config.name, body, viewer, back = if (id == null) "/account" else if (wishes) "/me/wishes" else "/me/feedback"), lang.tag, noStore = true)
    }

    /** The author's answers from the web page: one ("row", "do", "reason"), or what a new version may have settled ("ask-…", ticked "on-…"). */
    private fun webAnswer(s: Session, action: String, id: String, f: Map<String, String>) {
        val l = ownPool(active(s), id)
        limiter.check((if (action.startsWith("wish")) "wish-answer:" else "feedback-answer:") + s.userId, 300, 3_600_000)
        val row = f["row"].orEmpty()
        val answer = f["do"].orEmpty()
        val (fixed, not) = f.keys.filter { it.startsWith("ask-") }.map { it.removePrefix("ask-") }.partition { "on-$it" in f }
        when (action) {
            "wish-answer" -> answerWishes(l, mapOf(row to (answer.takeIf { it in WishPool.ACTIONS } ?: throw Rejected("bad_request"))), reasonOf(f["reason"].orEmpty()))
            "wish-confirm" -> answerWishes(l, fixed.associateWith { "grant" } + not.associateWith { "keep" }, "")
            "feedback-answer" -> answerFeedback(l, listOf(row), answer, reasonOf(f["reason"].orEmpty()))
            else -> {
                if (fixed.isNotEmpty()) answerFeedback(l, fixed, "fix", "")
                if (not.isNotEmpty()) answerFeedback(l, not, "keep", "")
            }
        }
    }

    /** All of a library's ratings and reviews (`?filter=up|down`, `?offset=`). */
    private fun webLibraryReviews(c: Call, id: String) {
        limiter.check("web:" + c.client, 600, 60_000)
        val lang = webLang(c)
        val viewer = webViewer(c)
        val l = store.get(id)?.takeIf(::listed) ?: return c.webHtml(404, web.page(lang, "404 · " + config.name, web.notFound(lang, "err_not_found"), viewer, current = "catalog"), lang.tag)
        val filter = c.query["filter"]?.takeIf { it == "up" || it == "down" }
        val offset = c.query["offset"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0
        val reviews = webReviews(reviewsPage(webSession(c), l, filter, offset), offset)
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "review_page") + " · " + l.name + " · " + config.name, web.libraryReviews(lang, webItem(l), viewer, reviews),
            viewer, current = "catalog", back = "/library/$id", here = "/library/$id/reviews"), lang.tag)
    }

    /** The reviews of one's libraries ([received], `?offset=`), or the reviews one wrote. */
    private fun webMyReviews(c: Call, received: Boolean) {
        val lang = webLang(c)
        val path = if (received) "me/reviews" else "me/written"
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/$path")
        limiter.check("me:" + s.userId, 300, 60_000)
        val viewer = webViewer(s)
        val offset = if (received) c.query["offset"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0 else 0
        val page = if (received) {
            val m = receivedReviews(s, offset)
            @Suppress("UNCHECKED_CAST")
            web.myReviews(lang, viewer, true, (m["reviews"] as List<Map<String, Any?>>).map(::webReview), (m["total"] as Number).toInt(), offset, (m["new"] as Number).toInt())
        } else {
            val list = writtenReviews(s).map(::webReview)
            web.myReviews(lang, viewer, false, list, list.size, 0, list.count { it.newReply })
        }
        val title = messages.text(lang.tag, if (received) "me_reviews_received" else "me_reviews_written")
        c.webHtml(200, web.page(lang, "$title · " + config.name, page, viewer, back = "/account"), lang.tag, noStore = true)
    }

    /** One's own figures ([creatorStats]): counts only, theirs alone to see. */
    private fun webStats(c: Call) {
        val lang = webLang(c)
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/me/stats")
        limiter.check("stats:" + s.userId, 120, 60_000)
        val m = creatorStats(s)
        fun longs(v: Any?) = (v as List<*>).map { (it as Number).toLong() }
        fun n(v: Any?) = (v as Number).toLong()
        val libraries = (m["libraries"] as List<*>).map { it as Map<*, *> }.mapNotNull { x ->
            val l = store.get(x["id"] as String) ?: return@mapNotNull null
            Web.LibraryFigures(l, listed(l), n(x["downloads"]), n(x["likes"]), n(x["keeps"]), n(x["up"]), n(x["down"]), n(x["reviews"]))
        }
        val f = Web.CreatorFigures(longs(m["days"]), longs(m["downloadsByDay"]), longs(m["likesByDay"]), longs(m["followersByDay"]), n(m["downloads"]),
            n(m["likes"]), n(m["followers"]), n(m["keeps"]), n(m["up"]), n(m["down"]), n(m["reviews"]), libraries)
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "me_stats") + " · " + config.name, web.creatorStats(lang, f), webViewer(c), back = "/account"),
            lang.tag, noStore = true)
    }

    /** Supporting HomeTint's development: the author's ways (the footer's link). */
    private fun webSupport(c: Call) {
        val lang = webLang(c)
        c.webHtml(200, web.page(lang, lang.t("about_support") + " · " + config.name, web.donate(lang), webViewer(c), back = "/"), lang.tag)
    }

    /**
     * Where the community is offered, the countries named in the page's language and sorted: with an allow-list, its
     * countries but the blocked ones; else all but the blocked ones.
     */
    private fun webRegions(c: Call) {
        val lang = webLang(c)
        val locale = java.util.Locale.forLanguageTag(lang.tag)
        fun named(codes: Set<String>) = codes.map { java.util.Locale.Builder().setRegion(it).build().getDisplayCountry(locale).ifEmpty { it } }
            .sortedWith(java.text.Collator.getInstance(locale))
        val body = if (regions.allowed.isNotEmpty()) web.regions(lang, named(regions.allowed - regions.blocked), allowList = true)
            else web.regions(lang, named(regions.blocked))
        c.webHtml(200, web.page(lang, lang.t("srv_regions_title"), body, webViewer(c), bare = true), lang.tag)
    }

    /**
     * The admin signed in on the web, for an admins' page at [next] (its path, where signing in comes back to); null when
     * the page was answered instead: signed out, or an admin whose sign-in is older than [Moderation.adminFreshHours],
     * is sent to sign in; anyone else gets the same page as any missing one (the admins' pages don't show they exist).
     * Every admins' page starts with it.
     */
    private fun webAdminOnly(c: Call, next: String): Session? {
        val s = webSession(c)
        if (s == null || (adminAccount(s) && !isAdmin(s))) {
            redirect(c, "sign-in?next=" + java.net.URLEncoder.encode(next, Charsets.UTF_8))
            return null
        }
        if (!isAdmin(s)) {
            val lang = webLang(c)
            c.webHtml(404, web.page(lang, "404 · " + config.name, web.notFound(lang), webViewer(c)), lang.tag)
            return null
        }
        return s
    }

    /**
     * An admins' page: [body] under the title "[title] · admin · server", the admins' search (with [q]) in its app bar,
     * the way back to [back]; kept by no cache (it shows what others can't see).
     */
    private fun webAdminPage(c: Call, lang: Web.Lang, title: String?, body: String, q: String = "", back: String = "/admin", status: Int = 200) {
        val admin = messages.text(lang.tag, "srv_admin")
        c.webHtml(status, web.page(lang, (if (title == null) "" else "$title · ") + "$admin · " + config.name, body, webViewer(c),
            search = web.adminSearch(lang, q), back = back), lang.tag, noStore = true)
    }

    /** A library's state as the admins' pages say it (see [LibraryFile.state]). */
    private fun libraryState(l: Library): String = when {
        store.libraryBan(l.id) != null -> "taken-down"
        l.private -> "private"
        l.hidden -> "hidden"
        store.banned(l.ownerId) -> "owner-banned"
        (store.profile(l.ownerId)?.deleteAt ?: 0L) > 0L -> "owner-leaving"
        else -> "public"
    }

    /** Moderation on the web, for admins (others: not found). */
    private fun webAdmin(c: Call) {
        val lang = webLang(c)
        val s = webAdminOnly(c, "/admin") ?: return
        val q = queue(s)
        webAdminPage(c, lang, null, web.admin(lang, webViewer(s), q, REASONS, ACCOUNT_RULES, NAME_REASONS, q.reviews.map { webReview(adminReviewJson(it, s)) }),
            back = "/account")
    }

    /** This server's administrators on the web ([adminsList]): the owner appoints, an appointed admin may step down. */
    private fun webAdmins(c: Call) {
        val lang = webLang(c)
        val s = webAdminOnly(c, "/admin/admins") ?: return
        val m = adminsList(s)
        val rows = (m["admins"] as List<*>).map { it as Map<*, *> }.map { a ->
            val uid = (a["user"] as Number).toLong()
            Web.AdminRow(uid, a["login"] as String, a["role"] as String, a["appointed"] == true, (a["accepted"] as Number?)?.toLong() ?: 0L,
                if (uid > 0) shownAvatar(store.profile(uid)) else null)
        }
        val resign = (store.appointment(s.userId)?.accepted ?: 0L) > 0L
        webAdminPage(c, lang, messages.text(lang.tag, "me_admins"), web.admins(lang, webViewer(s), rows, m["canAppoint"] == true, resign), back = "/admin")
    }

    /** The overview of the last 7, 30 (unless asked), 90 or 365 days. */
    private fun webAdminOverview(c: Call) {
        val lang = webLang(c)
        webAdminOnly(c, "/admin/overview") ?: return
        val days = c.query["days"]?.toIntOrNull()?.takeIf { it in Web.ADMIN_DAYS } ?: 30
        webAdminPage(c, lang, messages.text(lang.tag, "srv_admin_overview"), web.adminOverview(lang, overview(days), days), back = "/account")
    }

    /** What an admin's search finds: people and libraries of every state. */
    private fun webAdminSearch(c: Call) {
        val lang = webLang(c)
        webAdminOnly(c, "/admin") ?: return
        val q = c.query["q"].orEmpty().trim().take(100)
        val found = search(q)
        webAdminPage(c, lang, messages.text(lang.tag, "srv_admin_search"),
            web.adminFound(lang, q, found, found.libraries.associate { it.id to libraryState(it) }), q)
    }

    /** Someone's file; the same page as any missing one when the server knows nothing of them. */
    private fun webAdminUser(c: Call, id: String) {
        val lang = webLang(c)
        val userId = id.toLongOrNull()
        val s = webAdminOnly(c, if (userId != null) "/admin/user/$userId" else "/admin") ?: return
        val p = userId?.let(::person)
            ?: return webAdminPage(c, lang, "404", web.notFound(lang), status = 404)
        // (Libraries named in the reports they sent: by id, any of them.)
        val names = (p.reportsBy + p.reportsAbout).mapNotNull { r -> store.get(r.library)?.let { it.id to it.name } }.toMap()
        val authorPage = p.libraries.any(::listed)
        val shown = p.profile?.name?.ifEmpty { null } ?: "@${p.login}"
        webAdminPage(c, lang, shown, web.adminPerson(lang, webViewer(s), p, avatarFileUrl(p.profile?.picture.orEmpty()), authorPage,
            p.libraries.associate { it.id to libraryState(it) }, names, ACCOUNT_RULES, NAME_REASONS))
    }

    /** A library's file, whatever its state; the same page as any missing one when there is no such library. */
    private fun webAdminLibrary(c: Call, id: String) {
        val lang = webLang(c)
        val known = id.matches(Regex("[0-9a-z-]{1,40}"))
        val s = webAdminOnly(c, if (known) "/admin/library/$id" else "/admin") ?: return
        val f = (if (known) libraryFile(id) else null)
            ?: return webAdminPage(c, lang, "404", web.notFound(lang, "err_not_found"), status = 404)
        webAdminPage(c, lang, f.lib.name, web.adminLibrary(lang, webViewer(s), f, f.sameContent.associate { it.id to libraryState(it) }, REASONS, iconsFrom(c)))
    }

    /** The admins' log, [Web.ADMIN_LOG_PAGE] lines a page, narrowed by admin, action or target; each target linked to its file. */
    private fun webAdminAudit(c: Call) {
        val lang = webLang(c)
        webAdminOnly(c, "/admin/audit") ?: return
        val offset = c.query["offset"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0
        val admin = c.query["admin"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        val action = c.query["action"].orEmpty().trim().take(40)
        val target = c.query["target"].orEmpty().trim().take(80)
        // (One more than a page: whether there is an older one.)
        val lines = auditLines(Web.ADMIN_LOG_PAGE + 1, offset, admin, action, target)
        val people = store.people()
        val decisions = store.decisions().associateBy { it.id }
        fun href(a: AuditLine): String? {
            if (a.action.startsWith("decision:") || a.action.startsWith("admin-decide")) {
                val d = decisions[a.target] ?: return null
                return if (d.kind == "library" && store.get(d.library) != null) "admin/library/${d.library}"
                    else if (d.userId in people) "admin/user/${d.userId}" else null
            }
            a.target.toLongOrNull()?.let { return if (it in people) "admin/user/$it" else null }
            return store.get(a.target)?.let { "admin/library/${it.id}" }
        }
        val rows = lines.take(Web.ADMIN_LOG_PAGE).map { Web.AuditRow(it.at, it.admin, it.adminLogin, it.action, it.target, href(it)) }
        webAdminPage(c, lang, messages.text(lang.tag, "srv_admin_audit"),
            web.adminAudit(lang, rows, offset, lines.size > Web.ADMIN_LOG_PAGE, Web.ADMIN_LOG_PAGE, admin, action, target), back = "/account")
    }

    /** Deleting one's library on the web: asked on a page of its own first. */
    private fun webDeleteAsk(c: Call, id: String) {
        val lang = webLang(c)
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/me")
        val l = store.get(id)?.takeIf { owns(s, it) } ?: return redirect(c, "me")
        val viewer = webViewer(s)
        c.webHtml(200, web.page(lang, config.name, web.deleteAsk(lang, viewer, l), viewer, current = "mine", back = "/me"), lang.tag)
    }

    /** A library uploaded from the web page (its script sends the zip as the body, with the form token). */
    private fun webUpload(c: Call) {
        val lang = webLang(c)
        try {
            // (A new version from the page stays as public or private as the library was.)
            upload(c, webChange(c, c.header("X-Form-Token") ?: c.query["token"]))
        } catch (e: Rejected) {
            c.json(e.status, mapOf("error" to e.code, "message" to messages.text(lang.tag, Web.errorKey(e.code))))
        }
    }

    /** A picture of one's own from the web page (its script sends the PNG it made, as the app does): JSON, as [webUpload]. */
    private fun webAvatar(c: Call) {
        val lang = webLang(c)
        try {
            avatarUpload(c, active(webChange(c, c.header("X-Form-Token") ?: c.query["token"])))
        } catch (e: Rejected) {
            c.json(e.status, mapOf("error" to e.code, "message" to messages.text(lang.tag, Web.errorKey(e.code))))
        }
    }

    /** A form on the web pages: like, keep, who sees a library, deleting it. Then back to the page it came from. */
    private fun webAction(c: Call, action: String) {
        val lang = webLang(c)
        var f = emptyMap<String, String>()
        try {
            // (Signed in first, and only then the body, no larger than its form can be: someone signed out makes the
            // server read nothing.)
            webSession(c) ?: throw Rejected("signed_out", 401)
            f = parseForm(String(c.body(formMax(action.substringBefore('/')))))
            val s = webChange(c, f["token"])
            val id = action.substringAfter('/')
            when (action.substringBefore('/')) {
                "appeal" -> fileAppeal(s, id, f["text"].orEmpty())
                "admin-ban", "admin-show", "admin-hide", "admin-decide", "admin-ban-user", "admin-unban-user", "admin-sign-out",
                "admin-name-remove", "admin-name-show", "admin-avatar-remove", "admin-avatar-show", "admin-avatar-allow" -> {
                    if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_admin", 403)
                    // (Never on themselves, their own libraries, nor the site owner; signing themselves out is theirs to do.)
                    when (action.substringBefore('/')) {
                        "admin-show", "admin-hide", "admin-ban" -> mayModerate(s, store.get(id) ?: throw Rejected("not_found", 404))
                        "admin-decide" -> mayDecide(s, id)
                        "admin-sign-out" -> id.toLongOrNull()?.takeIf { it != s.userId }?.let { mayModerate(s, it) }
                        else -> id.toLongOrNull()?.let { mayModerate(s, it) }
                    }
                    val what = action.substringBefore('/') + if (action.startsWith("admin-decide")) ":" + f["action"].orEmpty() else ""
                    audited(s, what, id)
                    when (action.substringBefore('/')) {
                        "admin-name-remove" -> banName(id.toLongOrNull() ?: throw Rejected("not_found", 404), f["rule"].orEmpty(), f["note"].orEmpty())
                        "admin-name-show" -> showName(id.toLongOrNull() ?: throw Rejected("not_found", 404))
                        "admin-avatar-remove" -> removeAvatar(id.toLongOrNull() ?: throw Rejected("not_found", 404))
                        "admin-avatar-show" -> showAvatar(id.toLongOrNull() ?: throw Rejected("not_found", 404))
                        "admin-avatar-allow" -> allowAvatar(id.toLongOrNull() ?: throw Rejected("not_found", 404))
                        "admin-ban" -> banLibrary(id, f["rule"].orEmpty(), f["note"].orEmpty())
                        "admin-show" -> showLibrary(store.get(id) ?: throw Rejected("not_found", 404))
                        "admin-hide" -> store.update(id) { it.copy(hidden = true) } ?: throw Rejected("not_found", 404)
                        "admin-decide" -> decide(id, f["action"].orEmpty(), f["answer"].orEmpty())
                        "admin-unban-user" -> unbanUser(id.toLongOrNull() ?: throw Rejected("not_found", 404), f["note"].orEmpty())
                        "admin-sign-out" -> store.endSessionsOf(id.toLongOrNull() ?: throw Rejected("not_found", 404))
                        else -> banUser(id.toLongOrNull() ?: throw Rejected("not_found", 404), f["rule"].orEmpty(), f["note"].orEmpty())
                    }
                }
                "admin-review-remove", "admin-review-show", "admin-review-remove-reply", "admin-review-show-reply" -> {
                    if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_admin", 403)
                    moderateReview(s, id, action.substringBefore('/').removePrefix("admin-review-"), f["rule"].orEmpty(), f["note"].orEmpty())
                }
                "admin-wish-done" -> {
                    if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_admin", 403)
                    wishLookedAt(s, id)
                }
                "admin-feedback-done" -> {
                    if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_admin", 403)
                    feedbackLookedAt(s, id)
                }
                "admin-appoint" -> {
                    if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_admin", 403)
                    appointAdmin(s, f["login"].orEmpty(), f["action"].orEmpty())
                }
                "appointment" -> answerAppointment(s, f["action"].orEmpty())
                "review" -> writeReview(s, id, f["up"] == "1", f["text"].orEmpty(), f["anonymous"] == "1")
                "review-delete" -> store.reviewBy(id, s.userId)?.let { store.removeReview(it.id, keep = true) } ?: throw Rejected("not_found", 404)
                "report-review" -> flagReview(s, id, f["reason"].orEmpty(), f["note"].orEmpty(), f["part"] == "reply")
                "reviews-seen" -> store.setReviewsSeen(s.userId, store.stamp())
                "review-reply" -> writeReply(s, id, f["text"].orEmpty())
                "review-reply-delete" -> deleteReply(s, id)
                "replies-seen" -> store.setRepliesSeen(s.userId, store.stamp())
                "wishes-seen" -> store.setPoolSeen(s.userId, store.stamp())
                "feedback-seen" -> store.setInboxSeen(s.userId, store.stamp())
                "wish-answer", "wish-confirm", "feedback-answer", "feedback-confirm" -> webAnswer(s, action.substringBefore('/'), id, f)
                "follow" -> setFollow(s, id, f["on"] == "1")
                "repo-publish" -> {
                    limiter.check("repo:" + s.userId, 20, 86_400_000)
                    val repo = ownRepo(active(s), f["repo"].orEmpty(), null)
                    val now = System.currentTimeMillis()
                    val (link, lib) = takeRelease(s, RepoLink("", s.userId, repo.id, repo.name, since = now), null, f["private"] == "1", useEtag = false)
                    lib?.let { store.putRepoLink(link.copy(library = it.id)) }
                }
                "repo-link" -> linkRepo(s, id, f["repo"].orEmpty())
                "repo-sync" -> syncRepo(s, id)
                "repo-unlink" -> unlinkRepo(s, id)
                "report" -> reportLibrary(s, id, f["reason"].orEmpty(), f["note"].orEmpty())
                "report-name" -> reportName(s, id, f["reason"].orEmpty(), f["note"].orEmpty())
                "like" -> setLike(s, id, f["on"] == "1")
                "keep" -> setFavorite(s, id, f["on"] == "1")
                "visibility" -> setVisibility(s, id, f["private"] == "1")
                "delete" -> deleteLibrary(s, id, f["rule"].orEmpty(), f["note"].orEmpty())
                "profile" -> {
                    // (One field for the contacts, one per line: a contact the profile has stays as it is (kind and name,
                    // looked up on the profile as it is when it changes); a new line is what it says it is (Contacts.guess).)
                    // (Only what the form sent changes: the picture's dialog sends the picture alone.)
                    val change = linkedMapOf<String, Any?>()
                    f["name"]?.let { change["name"] = it }
                    f["bio"]?.let { change["bio"] = it }
                    f["contacts"]?.let { text ->
                        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        if (lines.size > CONTACTS_MAX) throw Rejected("too_many")
                        change["contacts"] = lines.map { v -> mapOf("value" to v, FROM_LINE to true) }
                    }
                    f["avatar"]?.let { change["avatar"] = it }
                    updateProfile(active(s), change)
                }
                "delete-account" -> scheduleDeletion(s)
                "restore-account" -> changeProfile(s.userId, null) { it.copy(deleteAt = 0) }
                "avatar-delete" -> deleteOwnAvatar(s)
                else -> throw Rejected("not_found", 404)
            }
            val back = f["back"]?.takeIf { WEB_NEXT.matches(it) } ?: "/me"
            // (An admin's "delete" of someone else's library took it down: it is still there, not deleted.)
            redirect(c, if (action.startsWith("delete/") && store.get(action.substringAfter('/')) == null) "me?done=deleted" else back.removePrefix("/"))
        } catch (e: Rejected) {
            val back = f["back"]?.takeIf { WEB_NEXT.matches(it) } ?: "/"
            c.webHtml(e.status, web.page(lang, config.name, web.problem(lang, messages.text(lang.tag, Web.errorKey(e.code)), back), webViewer(c)), lang.tag)
        }
    }

    /**
     * The largest body form [action] sends (URL-encoded, CJK text takes nine bytes a character): an appeal's text, one's
     * profile (four links of [LINK_MAX] too), an admin's note, a report's note; the others a token and a few fields.
     */
    private fun formMax(action: String): Int = when {
        action == "appeal" -> 24 shl 10
        action == "profile" -> 16 shl 10
        action.startsWith("admin-") || action == "delete" -> 12 shl 10
        action == "wish-confirm" || action == "feedback-confirm" -> 32 shl 10
        action == "wish-answer" || action == "feedback-answer" || action == "report" || action == "report-name" || action == "report-review" || action == "review" || action == "review-reply" -> 8 shl 10
        else -> 2 shl 10
    }

    private fun redirect(c: Call, path: String) {
        c.ex.responseHeaders.add("Location", config.publicUrl + path)
        c.send(303, null, ByteArray(0))
    }

    /** The pages' language: the one chosen on the language page (its cookie), else the browser's. */
    private fun webLang(c: Call): Web.Lang {
        c.ex.responseHeaders.add("Vary", "Accept-Language, Cookie")
        return web.Lang(chosenLang(c) ?: messages.pick(c.header("Accept-Language")))
    }

    private fun chosenLang(c: Call): String? = c.header("Cookie").orEmpty().split(';').map { it.trim() }
        .firstOrNull { it.startsWith("$LANG_COOKIE=") }?.substringAfter('=')?.takeIf { it in messages.tags }

    /** Choosing the pages' language: kept in a cookie for a year; "auto" follows the browser again (the cookie goes). */
    private fun webLanguage(c: Call) {
        val set = c.query["set"]
        if (set != null) {
            c.ex.responseHeaders.add("Set-Cookie", if (set in messages.tags) "$LANG_COOKIE=$set; Path=/; Max-Age=31536000; SameSite=Lax$secureCookie"
                else "$LANG_COOKIE=; Path=/; Max-Age=0; SameSite=Lax$secureCookie")
            // (Back to the page the language was chosen from.)
            return redirect(c, c.query["from"]?.takeIf { WEB_NEXT.matches(it) }?.removePrefix("/").orEmpty())
        }
        val lang = webLang(c)
        // (The page this one was opened from, by the Referer this site's pages send to themselves: where to go back to.)
        val from = c.header("Referer")?.let { runCatching { java.net.URI(it) }.getOrNull() }
            ?.takeIf { "${it.scheme}://${it.authority}" == publicOrigin }?.path?.removePrefix(URI(config.publicUrl).path.ifEmpty { "/" }.removeSuffix("/"))
            ?.takeIf { WEB_NEXT.matches(it) }.orEmpty()
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "language") + " · " + config.name,
            web.languages(lang, messages.tags.sorted(), chosenLang(c) != null, from), webViewer(c), back = from.ifEmpty { "/" }), lang.tag)
    }

    private fun webCatalog(c: Call) {
        limiter.check("web:" + c.client, 600, 60_000)
        val lang = webLang(c)
        val sort = c.query["sort"]?.takeIf { it in setOf("new", "likes", "downloads", "rating", "name") } ?: "new"
        val q = c.query["q"].orEmpty()
        val kind = c.query["kind"]?.takeIf { it in setOf("mono", "color") }.orEmpty()
        val body = web.catalog(lang, webItems(), q, sort, noticeText(lang.tag), kind, shown(c))
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "community") + " · " + config.name, body, webViewer(c), current = "catalog",
            search = web.catalogSearch(lang, q, sort), here = "/"), lang.tag)
    }

    private fun webLibrary(c: Call, id: String) {
        limiter.check("web:" + c.client, 600, 60_000)
        val lang = webLang(c)
        val viewer = webViewer(c)
        val l = store.get(id)?.takeIf(::listed) ?: return c.webHtml(404, web.page(lang, "404 · " + config.name, web.notFound(lang, "err_not_found"), viewer, current = "catalog"), lang.tag)
        val item = webItem(l)
        val more = store.byOwnerId(l.ownerId, l.owner).filter { it.id != l.id && listed(it) }.sortedByDescending { it.updated }.take(MORE_FROM).map(::webItem)
        val reviews = webReviews(reviewsPage(webSession(c), l, null, 0), 0)
        c.webHtml(200, web.page(lang, l.name + " · " + config.name, web.library(lang, item, viewer, more, reviews, iconsFrom(c)), viewer, current = "catalog",
            preview = web.libraryPreview(lang, item), back = "/", here = "/library/$id"), lang.tag)
    }

    /** From which of its icons on a library's page shows them ("icons"). */
    private fun iconsFrom(c: Call): Int = c.query["icons"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0

    /** An uploader's page: found while they have public libraries. */
    private fun webUser(c: Call, login: String) {
        limiter.check("web:" + c.client, 600, 60_000)
        val lang = webLang(c)
        val a = authorStats().firstOrNull { it.login.equals(login, ignoreCase = true) }
        val items = a?.libraries.orEmpty().map(::webItem)
        val viewer = webViewer(c)
        if (a == null || items.isEmpty()) return c.webHtml(404, web.page(lang, "404 · " + config.name, web.notFound(lang), viewer, current = "authors"), lang.tag)
        val name = items.first().ownerName.ifEmpty { "@" + items.first().lib.owner }
        val author = webAuthor(a)
        c.webHtml(200, web.page(lang, name + " · " + config.name, web.user(lang, items, viewer, author), viewer, current = "authors",
            preview = web.authorPreview(lang, author), back = "/authors", here = "/user/${a.login}"), lang.tag)
    }

    /** The authors: searched, ranked ([AUTHOR_SORTS]). */
    private fun webAuthors(c: Call) {
        limiter.check("web:" + c.client, 600, 60_000)
        val lang = webLang(c)
        val sort = c.query["sort"]?.takeIf { it in AUTHOR_SORTS } ?: "popular"
        val q = c.query["q"].orEmpty().take(moe.shiomi.hometint.format.Search.MAX_QUERY)
        val limit = shown(c)
        val all = sortAuthors(findAuthors(q), sort)
        // (One more than shown: enough to know there are more.)
        val found = all.take(limit + 1).map(::webAuthor)
        val viewer = webViewer(c)
        // (Whom the viewer follows, first.)
        val followed = viewer?.following?.takeIf { it.isNotEmpty() }?.let { ids -> authorStats().filter { it.userId in ids }.map(::webAuthor) }.orEmpty()
        c.webHtml(200, web.page(lang, messages.text(lang.tag, "community_authors") + " · " + config.name, web.authors(lang, found, q, sort, followed, limit), viewer,
            current = "authors", search = web.authorsSearch(lang, q, sort), here = "/authors"), lang.tag)
    }

    private fun webAuthor(a: AuthorStats): Web.Author {
        val shown = shownProfile(a.userId)
        return Web.Author(a.userId, a.login, a.name, a.github, a.libraries.size, a.likes, a.downloads, a.followers, a.libraries.maxByOrNull { it.updated },
            shown?.bio.orEmpty(), shown?.contacts.orEmpty(), reportable = !store.profile(a.userId)?.text.isNullOrEmpty() && store.profile(a.userId)?.textHidden != true,
            avatar = shownAvatar(store.profile(a.userId)), avatarLocked = store.profile(a.userId)?.avatarLocked == true, role = role(a.userId, a.login))
    }

    // ---- catalog and files -----------------------------------------------------------------------------------------

    /**
     * [l]'s translations as sent. HomeTint up to 1.1.0 shows a phone in simplified Chinese the traditional translation
     * (and the other way round) when a library's own name is the Chinese it needs, so that text is sent as a translation too.
     */
    private fun spoken(l: Library): Map<String, LocalText> {
        val zh = l.translations.keys.filter { it.substringBefore('-') == "zh" }
        val traditional = zh.map(Safe::traditional).distinct().singleOrNull() ?: return l.translations
        if ("zh" in zh || !Safe.chinese("${l.name} ${l.description}")) return l.translations
        return mapOf((if (traditional) "zh-CN" else "zh-TW") to LocalText(l.name, l.description.ifEmpty { null })) + l.translations
    }

    private fun entry(l: Library, withState: Boolean = false): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to l.id, "name" to l.name, "author" to l.author, "description" to l.description,
        "translations" to spoken(l).mapValues { (_, t) -> linkedMapOf<String, Any?>().apply { t.name?.let { put("name", it) }; t.description?.let { put("description", it) } } },
        "license" to l.license, "homepage" to l.homepage, "version" to l.version, "mono" to l.mono, "color" to l.color,
        "size" to l.size, "sha256" to l.sha256, "url" to config.publicUrl + "files/${l.sha256}.zip",
        "previews" to l.previews.map { config.publicUrl + "files/$it" }, "previewKinds" to l.previews.indices.map(l::kind),
        "owner" to l.owner, "ownerName" to store.nameFor(l).ifEmpty { null }, "ownerAvatar" to shownAvatar(store.profile(l.ownerId)), "updated" to l.updated,
        // (A local account, added by the server's operator: no GitHub user behind it.)
        "github" to (l.ownerId > 0),
        "likes" to store.likeCount(l.id),
        "downloads" to store.downloadCount(l.id),
        "ratings" to store.ratings(l.id).let { (up, down) -> mapOf("up" to up, "down" to down) },
        // (Whether it takes wishes; a server from before them says nothing, and the app then shows none.)
        "wishes" to !l.wishesOff,
        "feedback" to !l.feedbackOff,
    ).apply {
        role(l.ownerId, l.owner)?.let { put("ownerRole", it) }
        putSupport(this, store.supportFor(l))
        if (withState) {
            put("hidden", l.hidden)
            put("private", l.private)
            if (l.private) put("expires", l.expires)
            store.repoLink(l.id)?.let { put("repo", repoJson(it)) }
        }
    }

    /** Library [id] as the catalog has it (its uploader and admins: also when it isn't public, with its state). */
    private fun oneLibrary(c: Call, id: String) {
        limiter.check("catalog:" + c.client, 600, 60_000)
        val viewer = c.bearer()?.let(store::session)
        val l = store.get(id) ?: return c.error(404, "not_found")
        val mine = viewer != null && owns(viewer, l)
        if (!listed(l) && !mine && !(viewer != null && isAdmin(viewer))) return c.error(404, "not_found")
        c.json(200, entry(l, withState = mine))
    }

    /** How to support someone, as the API gives it: a code with its picture's address. */
    private fun supportJson(e: SupportEntry): Map<String, Any?> = linkedMapOf<String, Any?>("kind" to e.kind, "label" to e.label, "value" to e.value).apply {
        if (e.kind == "code") put("url", config.publicUrl + "files/code-${e.value}.png")
    }

    /** "support"; and "tip", the first page, for apps before support entries (0.6.0's first builds). */
    private fun putSupport(o: MutableMap<String, Any?>, support: List<SupportEntry>) {
        if (support.isNotEmpty()) o["support"] = support.map(::supportJson)
        support.firstOrNull { it.kind == "page" }?.let { o["tip"] = it.value }
    }

    /** Shown in the catalog: public, not hidden (reports, an admin), its uploader not leaving. */
    private fun listed(l: Library): Boolean = !l.private && !l.hidden && (store.profile(l.ownerId)?.deleteAt ?: 0L) == 0L &&
        !store.banned(l.ownerId) && store.libraryBan(l.id) == null

    /** The catalog as last written, with the store's version it was made from (made again only after a change). */
    @Volatile private var catalogCache: Triple<String, ByteArray, String>? = null
    private val catalogLock = Any()

    /** The catalog as it is now: the version it was made from, its bytes and their tag. */
    private fun catalogNow(): Triple<String, ByteArray, String> {
        // (Made again after a change to the state or to the announcement, and each day: an announcement ends on its day.)
        val version = "${store.version}:${File(config.dataDir, "notice.json").lastModified()}:${System.currentTimeMillis() / 86_400_000}"
        // (Made by one request at a time: after a change, the others wait for it rather than each making their own.)
        return catalogCache?.takeIf { it.first == version } ?: synchronized(catalogLock) {
            catalogCache?.takeIf { it.first == version } ?: run {
                val list = store.all().filter(::listed).sortedByDescending { it.updated }
                val bytes = Json.write(linkedMapOf<String, Any?>("format" to 1, "name" to config.name, "privacy" to config.publicUrl + "privacy",
                    "rules" to config.publicUrl + "rules", "libraries" to list.map { entry(it) }).apply { notice()?.let { put("notice", it) } }).toByteArray()
                Triple(version, bytes, "\"" + sha256(bytes).take(32) + "\"").also { catalogCache = it }
            }
        }
    }

    /** One more library in the catalog is refused near the size every app stops reading it at ([catalogFull]). */
    private fun catalogHasRoom() {
        if (catalogNow().second.size > catalogFull) throw Rejected("server_full", 507)
    }

    /**
     * A new version ([checked]) of [old] is refused when what it says about itself (a longer description, translations)
     * would take the catalog past what every app reads ([catalogMost]). One that says no more than before never is.
     */
    private fun catalogStillFits(old: Library, checked: Checked) {
        if (!listed(old)) return
        val info = checked.info
        val new = old.copy(name = info.name.orEmpty(), author = info.author, description = info.description, translations = withinBudget(info.translations),
            license = info.license, homepage = info.homepage, version = info.version, mono = checked.mono, color = checked.color,
            previews = checked.previews.mapIndexed { i, (ext, _) -> "${old.sha256}-$i.$ext" }, previewKinds = checked.kinds)
        fun size(l: Library) = Json.write(entry(l)).toByteArray().size
        val more = size(new) - size(old)
        if (more > 0 && catalogNow().second.size + more > catalogMost) throw Rejected("server_full", 507)
    }

    private fun catalog(c: Call) {
        limiter.check("catalog:" + c.client, 600, 60_000)
        val cached = catalogNow()
        // (Counted for the admins' overview, and by which version of the app.)
        stats.add("catalog")
        Stats.appVersion(c.header("User-Agent"))?.let { stats.add("app:$it") }
        if (c.has(cached.third)) return c.unchanged(cached.third, "no-cache")
        c.ex.responseHeaders.add("ETag", cached.third)
        c.ex.responseHeaders.add("Cache-Control", "no-cache")
        c.send(200, "application/json; charset=utf-8", cached.second)
    }

    /** Which apps each library in the catalog has icons for ([catalogApps]), by its zip; those no longer in it are dropped. */
    private val appsOf = ConcurrentHashMap<String, List<String>>()
    @Volatile private var appsCache: Triple<String, ByteArray, String>? = null
    private val appsLock = Any()

    /**
     * `{"packages": […], "libraries": {"<zip's SHA-256>": [indexes into packages]}}`: which apps the libraries of the catalog
     * have icons for. The same for everyone: an app counts by itself which of them are on its device, and says nothing of it.
     * Never more than an app reads ([catalogMost]): the shortest lists of names come first, and a library whose own doesn't
     * fit any more is left out (an app shows no figure for it), so one with very many can't take the rest away from everyone.
     */
    private fun catalogApps(c: Call) {
        limiter.check("catalog:" + c.client, 600, 60_000)
        val version = catalogNow().first
        val cached = appsCache?.takeIf { it.first == version } ?: synchronized(appsLock) {
            appsCache?.takeIf { it.first == version } ?: run {
                val zips = store.all().filter(::listed).map { it.sha256 }.distinct()
                appsOf.keys.retainAll(zips.toSet())
                val packages = LinkedHashMap<String, Int>()
                val libraries = LinkedHashMap<String, List<Int>>()
                var size = 64
                for ((sha, names) in zips.map { it to appsOf.getOrPut(it) { apps.of(it).keys.sorted() } }.sortedBy { (_, names) -> names.sumOf { it.length } }) {
                    // (As written below: the zip's name, each place in the list and each name new to it, with quotes and commas.)
                    val place = (packages.size + names.size).toString().length + 1
                    val more = sha.length + 6 + names.sumOf { place + if (it in packages) 0 else it.length + 3 }
                    if (size + more > catalogMost) continue
                    size += more
                    libraries[sha] = names.map { packages.getOrPut(it) { packages.size } }
                }
                val bytes = Json.write(linkedMapOf("packages" to packages.keys.toList(), "libraries" to libraries)).toByteArray()
                Triple(version, bytes, "\"" + sha256(bytes).take(32) + "\"").also { appsCache = it }
            }
        }
        if (c.has(cached.third)) return c.unchanged(cached.third, "no-cache")
        c.ex.responseHeaders.add("ETag", cached.third)
        c.ex.responseHeaders.add("Cache-Control", "no-cache")
        c.send(200, "application/json; charset=utf-8", cached.second)
    }

    private val fileName = Regex("[0-9a-f]{64}(\\.zip|-[0-3]\\.(png|webp))|(code|avatar)-[0-9a-f]{64}\\.png")

    /**
     * A file by its content hash. A private library's zip and previews only for its uploader (or an admin); a picture
     * moderation holds back ([Store.heldBack]) only for the user it belongs to (or an admin). Previews and payment codes of
     * public libraries are public: the catalog is for everyone to look through. So are people's pictures (whether one is
     * shown is the profile's to say). A public picture asked for again after its day isn't sent again: its name, which
     * says its content, is its tag.
     */
    private fun file(c: Call, name: String) {
        iconName.matchEntire(name)?.let { return icon(c, it.groupValues[1], it.groupValues[2].toInt()) }
        if (!fileName.matches(name)) return c.error(404, "not_found")
        val zip = name.endsWith(".zip")
        // (The app's session, or a browser's from its cookie: a download changes nothing, so a cookie is enough.)
        val viewer = c.bearer()?.let(store::session) ?: webSession(c)
        val f = File(store.files, name)
        if (!f.isFile) return c.error(404, "not_found")
        val restricted: Boolean
        // The library others see this content in (a download counts for it), if any.
        var shown: Library? = null
        if (name.startsWith("code-") || name.startsWith("avatar-")) {
            val owners = store.heldBack(name)
            restricted = owners != null
            if (owners != null && (viewer == null || (viewer.userId !in owners && !isAdmin(viewer)))) return c.error(404, "not_found")
        } else {
            // Private, hidden, or its uploader leaving: its files for the uploader and admins only (the same 404 otherwise).
            // (Content is in one library others may see at most, besides private copies of other uploaders.)
            val holders = store.withSha(name.take(64))
            shown = holders.firstOrNull(::listed)
            restricted = holders.isNotEmpty() && shown == null
            if (restricted && (viewer == null || (holders.none { owns(viewer, it) } && !isAdmin(viewer)))) return c.error(404, "not_found")
        }
        val cache = cacheControl(zip, restricted, shown != null)
        val etag = if (zip || restricted) null else "\"$name\""
        if (etag != null && c.has(etag)) return c.unchanged(etag, cache)
        val size = f.length()
        // Zips: a few at once per client and in all (a slow reader holds a thread while it reads), and charged to the day's
        // allowances only once every check passed, then only for what was sent. (HEAD sends nothing: nothing charged.)
        val sending = zip && c.method != "HEAD"
        var charged = emptyList<String>()
        if (sending) {
            if (!downloaders.enter(c.client)) return busy(c)
            if (!downloadGate.tryAcquire()) {
                downloaders.leave(c.client)
                return busy(c)
            }
        }
        var sent = 0L
        try {
            if (sending) charged = charge(c, viewer, size) ?: return
            val type = when {
                zip -> "application/zip"
                name.endsWith(".png") -> "image/png"
                else -> "image/webp"
            }
            c.ex.responseHeaders.add("Cache-Control", cache)
            if (etag != null) c.ex.responseHeaders.add("ETag", etag)
            c.ex.responseHeaders.add("Content-Type", type)
            // (Named after the library here, not by the link: a link that says it is a download can't lead to the sign-in
            // page when signed-out visitors' downloads are used up.)
            if (zip) c.ex.responseHeaders.add("Content-Disposition", "attachment" + shown?.let { "; filename*=UTF-8''" +
                java.net.URLEncoder.encode(Web.fileName(it), Charsets.UTF_8).replace("+", "%20") }.orEmpty())
            if (c.method == "HEAD") {
                c.ex.responseHeaders.add("Content-Length", size.toString())
                c.ex.sendResponseHeaders(200, -1)
                return
            }
            c.ex.sendResponseHeaders(200, size)
            f.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    c.ex.responseBody.write(buf, 0, n)
                    sent += n
                }
            }
        } finally {
            // (Counted for the day when the download began: what wasn't sent doesn't count.)
            if (sent < size) for (key in charged) traffic.give(key, size - sent)
            if (sending) {
                downloadGate.release()
                downloaders.leave(c.client)
            }
        }
        if (zip && sent > 0) stats.add("bytes", sent)
        if (zip && sent == size && c.method != "HEAD") stats.add(if (Stats.appVersion(c.header("User-Agent")) != null) "download:app" else "download:web")
        // A whole download of a public library, not by its uploader: counted (once a day for each person).
        if (zip && shown != null && sent == size && (viewer == null || !owns(viewer, shown))) {
            countDownload(shown.id, viewer?.let { "u" + it.userId } ?: ("a" + sha256((daySalt + c.client).toByteArray()).take(20)))
            // (Signed in, they may now review it: a rating only from someone who has the library.)
            viewer?.let { store.addDownloader(shown.id, it.userId) }
        }
    }

    private val iconName = Regex("([0-9a-f]{64})/icon/([0-9]{1,5})")

    /**
     * Icon [n] of the library zip named [sha] ([LibraryIcons]), for the library's page: shown to whom the zip is ([file]),
     * cached and asked for again as its previews are. Its bytes count against the day's byte allowances as a zip's do
     * ([allowances]; not as a download), and a page's worth a minute at most (a few hundred icons).
     */
    private fun icon(c: Call, sha: String, n: Int) {
        limiter.check("icon:" + c.client, 1200, 60_000)
        val viewer = c.bearer()?.let(store::session) ?: webSession(c)
        val holders = store.withSha(sha)
        if (holders.isEmpty()) return c.error(404, "not_found")
        val shown = holders.firstOrNull(::listed)
        val restricted = shown == null
        if (restricted && (viewer == null || (holders.none { owns(viewer, it) } && !isAdmin(viewer)))) return c.error(404, "not_found")
        val cache = cacheControl(false, restricted, !restricted)
        val etag = if (restricted) null else "\"$sha-$n\""
        // (Only of a picture the zip has: any other number stays "not found".)
        if (etag != null && c.has(etag) && n < (icons.index(sha)?.images?.size ?: 0)) return c.unchanged(etag, cache)
        val (type, bytes) = icons.image(sha, n) ?: return c.error(404, "not_found")
        val asks = if (c.method == "HEAD") emptyList() else allowances(c, viewer, bytes.size.toLong())
        if (asks.isNotEmpty() && traffic.takeAll(asks) != null) return c.error(429, "rate_limited")
        c.ex.responseHeaders.add("Cache-Control", cache)
        if (etag != null) c.ex.responseHeaders.add("ETag", etag)
        try {
            c.send(200, type, bytes)
        } catch (e: java.io.IOException) {
            asks.forEach { traffic.give(it.first, it.second) }
            throw e
        }
        if (asks.isNotEmpty()) stats.add("bytes", bytes.size.toLong())
    }

    /**
     * The day's byte allowances [size] bytes sent to [viewer] (or, signed out, to [c]'s address) are charged to, with
     * their limits: the user's, or the address's (a data centre's a share) and all signed-out visitors'; everyone's.
     */
    private fun allowances(c: Call, viewer: Session?, size: Long): List<Triple<String, Long, Long>> = buildList {
        if (viewer != null) add(Triple("user:" + viewer.userId, size, config.userBytesPerDay))
        else {
            val share = if (networks.hosting(c.ip)) config.moderation.hostingShare else 1
            add(Triple("ip:" + c.client, size, (config.moderation.anonymousMbPerDay.toLong() shl 20) / share))
            add(Triple(ANONYMOUS, size, config.anonymousBytesPerDay))
        }
        add(Triple(ALL, size, config.bytesPerDay))
    }

    /**
     * How long a file may be kept, named by content though it is (its bytes never change, but whether it may be shown
     * does): one [restricted] to some people, by nobody but their own browser, not even for later; a zip of a library in
     * the catalog ([listed]) for a year, by the downloader's own browser only (they have the file anyway; a shared cache
     * would go on handing it out after a take-down, and around the day's download allowances); previews and pictures
     * for a day by anyone, so one taken down or removed is gone from caches within a day; any other zip not at all.
     */
    private fun cacheControl(zip: Boolean, restricted: Boolean, listed: Boolean): String = when {
        restricted -> "private, no-store"
        zip -> if (listed) "private, max-age=31536000, immutable" else "no-store"
        else -> "public, max-age=86400"
    }

    /**
     * Charges a download of [size] bytes to the day's allowances, all of them or none: everyone's library bytes in all
     * ([ServerConfig.bytesPerDay]); signed in, the user's bytes and count; signed out, the address's bytes and count and all
     * signed-out visitors' bytes (a data centre's address gets a share: scrapers run there, people rarely sit there). The
     * keys charged (to give back what isn't sent); null when over one, answered here: signed out with only what signed-out
     * visitors get used up, asked to sign in (401 "signed_out"); otherwise asked to wait (429 "rate_limited").
     */
    private fun charge(c: Call, viewer: Session?, size: Long): List<String>? {
        val asks = allowances(c, viewer, size)
        val count = if (viewer != null) "download:" + viewer.userId to USER_DOWNLOADS_PER_DAY
        else "download-ip:" + c.client to maxOf(1, config.moderation.anonymousDownloadsPerDay / (if (networks.hosting(c.ip)) config.moderation.hostingShare else 1))
        var over = traffic.takeAll(asks)
        if (over == null) {
            if (limiter.allows(count.first, count.second, 86_400_000)) return asks.map { it.first }
            asks.forEach { traffic.give(it.first, it.second) }
            over = count.first
        }
        if (viewer == null && over != ALL) {
            if (c.header("Accept").orEmpty().contains("text/html")) redirect(c, "sign-in") else c.error(401, "signed_out")
        } else {
            refuse(c, 429, "rate_limited")
        }
        return null
    }

    // ---- signing in with GitHub ------------------------------------------------------------------------------------

    /**
     * The app asks to sign in, sending the hash of a secret it keeps ("challenge", 43 base64url characters) and its
     * link scheme ("app", its package name). An app without them (before 0.6.0's sign-in rework) is told to update.
     */
    private fun loginStart(c: Call) {
        limiter.check("login:" + c.client, 30, 3_600_000)
        val o = Json.obj(c.body(1024)) ?: emptyMap()
        val challenge = o.str("challenge").takeIf { CHALLENGE.matches(it) } ?: return c.error(400, "update_required")
        val app = o.str("app").takeIf { it.length <= 100 && APP_SCHEME.matches(it) } ?: return c.error(400, "update_required")
        // (A server may name the apps it signs in: a sign-in link can't then be made to return to some other app.)
        if (config.apps.isNotEmpty() && app !in config.apps) return c.error(400, "unknown_app")
        val now = System.currentTimeMillis()
        logins.values.removeIf { now - it.created > LOGIN_MS }
        val r = LoginRequest(store.token(24), now, challenge, app)
        logins[r.id] = r
        c.json(200, mapOf("request" to r.id, "url" to config.publicUrl + "login/" + r.id, "interval" to 2, "expires" to LOGIN_MS / 1000))
    }

    private fun live(id: String): LoginRequest? = logins[id]?.takeIf { System.currentTimeMillis() - it.created <= LOGIN_MS }

    /** The cookie binding a sign-in to the browser that first opened its page (sent back on GitHub's redirect: Lax). */
    private fun browserCookie(c: Call): String? = c.header("Cookie").orEmpty().split(';').map { it.trim() }
        .firstOrNull { it.startsWith("$loginCookie=") }?.substringAfter('=')?.takeIf { it.length in 16..100 }

    /**
     * That cookie's name: on https with the __Host- prefix, which browsers take only when Secure, for Path=/ and without a
     * Domain, so no other site (a subdomain neither) can set or overwrite it and plant its own sign-in; plain on http
     * (testing on this machine).
     */
    private val loginCookie get() = if (https) "__Host-$LOGIN_COOKIE" else LOGIN_COOKIE

    /** Binds a sign-in to this browser by [nonce] (for as long as a sign-in lasts). */
    private fun setLoginCookie(c: Call, nonce: String) {
        c.ex.responseHeaders.add("Set-Cookie", "$loginCookie=$nonce; Path=/; Max-Age=${LOGIN_MS / 1000}; HttpOnly; SameSite=Lax$secureCookie")
        // (The cookie of before the prefix, kept at /login: gone. It is no longer read.)
        if (https) c.ex.responseHeaders.add("Set-Cookie", "$LOGIN_COOKIE=; Path=/login; Max-Age=0; HttpOnly; SameSite=Lax; Secure")
    }

    private fun clearLoginCookie(c: Call) {
        c.ex.responseHeaders.add("Set-Cookie", "$loginCookie=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax$secureCookie")
    }

    private fun loginPage(c: Call, id: String) {
        val r = live(id) ?: return c.page(410, config.name) { t -> stepDone(t, "srv_expired") }
        // The first browser to open the page holds the sign-in; another one (a link passed on) is refused.
        val held = r.browser
        if (held == null) {
            // (A web sign-in is held by its browser from the start.)
            if (r.web) return c.page(409, config.name) { t -> stepDone(t, "srv_other_browser") }
            val nonce = store.token(24)
            synchronized(r) {
                if (r.browser == null) r.browser = sha256(nonce.toByteArray())
            }
            if (r.browser != sha256(nonce.toByteArray())) return c.page(409, config.name) { t -> stepDone(t, "srv_other_browser") }
            setLoginCookie(c, nonce)
        } else if (browserCookie(c)?.let { sha256(it.toByteArray()) } != held) {
            return c.page(409, config.name) { t -> stepDone(t, "srv_other_browser") }
        }
        // A web sign-in asks first, on this page, as the app does in its dialog (PIPL Art. 39: a separate consent).
        if (r.web && !r.agreed) return consentPage(c, r)
        val authorize = authorizeUrl(r)
        val time = java.time.Instant.ofEpochMilli(r.created).toString().substring(11, 16)
        c.page(200, config.name) { t ->
            """<h1>${esc(t("srv_sign_in"))}</h1>
            <p>${esc(t("srv_login_intro"))} <a href="${esc(config.publicUrl)}privacy">${esc(t("community_privacy"))}</a></p>
            <p class="facts">${esc(config.name)}<br>${esc(t("srv_login_time").replace("%1${'$'}s", time))}</p>
            <div class="sheet-actions"><a class="button" href="${esc(authorize)}">${esc(t("srv_continue"))}</a></div>"""
        }
    }

    /** A sign-in step that ends here: what happened, as the heading, and the way to the community's pages. */
    private fun stepDone(t: (String) -> String, key: String) =
        """<h1>${esc(t(key))}</h1><div class="sheet-actions"><a class="button tonal" href="${esc(config.publicUrl)}">${esc(t("community"))}</a></div>"""

    private fun authorizeUrl(r: LoginRequest) = config.githubBase + "/login/oauth/authorize?" + form(
        "client_id" to config.githubClientId.ifEmpty { "mock" },
        "redirect_uri" to config.publicUrl + "login/callback",
        "state" to r.id,
        "allow_signup" to "true",
    )

    /** The country code [config.location] in [language] ("" when not set). */
    private fun country(language: String): String =
        if (config.location.isEmpty()) "" else java.util.Locale.Builder().setRegion(config.location).build().getDisplayCountry(java.util.Locale.forLanguageTag(language))

    /** What a web sign-in is told before it goes on: what is kept and why, by whom, where; agreeing and the age asked. */
    private fun consentPage(c: Call, r: LoginRequest, status: Int = 200) {
        val language = chosenLang(c) ?: messages.pick(c.header("Accept-Language"))
        c.page(status, config.name) { t ->
            val who = listOf(config.operator, config.contact).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "—" }
            """<h1>${esc(t("community_consent_title"))}</h1>
            <p>${esc(t("community_consent_body"))}</p>
            <p class="facts">${esc(t("community_consent_who").replace("%s", who))}<br>${esc(t("community_consent_where").replace("%s", country(language).ifEmpty { "—" }))}</p>
            <p>${esc(t("community_consent_terms")).replace("%1${'$'}s", "<a href=\"${esc(config.publicUrl)}rules\">${esc(t("community_rules"))}</a>").replace("%2${'$'}s", "<a href=\"${esc(config.publicUrl)}privacy\">${esc(t("community_privacy"))}</a>")}</p>
            <form method="post" action="${esc(config.publicUrl)}login/${esc(r.id)}/agree">
            <label class="check-row"><input class="checkbox" type="checkbox" name="age" value="1" required><span>${esc(t("community_age_confirm"))}</span></label>
            <div class="sheet-actions"><a class="button text" href="${esc(config.publicUrl)}">${esc(t("srv_cancel"))}</a><button class="button" type="submit">${esc(t("community_consent_agree"))}</button></div></form>"""
        }
    }

    /** A web sign-in agreed: on to GitHub (only from the browser holding it, with the age confirmed). */
    private fun loginAgree(c: Call, id: String) {
        val r = live(id) ?: return c.page(410, config.name) { t -> stepDone(t, "srv_expired") }
        if (!r.web || r.browser == null || browserCookie(c)?.let { sha256(it.toByteArray()) } != r.browser) {
            return c.page(409, config.name) { t -> stepDone(t, "srv_other_browser") }
        }
        if (parseForm(String(c.body(1024)))["age"] != "1") return consentPage(c, r, 400)
        r.agreed = true
        c.ex.responseHeaders.add("Location", authorizeUrl(r))
        c.send(303, null, ByteArray(0))
    }

    /** What the app shows before signing in: this server's name, who runs it and how to reach them, where data is kept. */
    private fun info(c: Call) {
        c.json(200, linkedMapOf("name" to config.name, "operator" to config.operator, "contact" to config.contact,
            "location" to config.location, "privacy" to config.publicUrl + "privacy", "rules" to config.publicUrl + "rules",
            "policies" to POLICIES_VERSION, "available" to !regions.blocks(c.ip)))
    }

    /**
     * An announcement for the community page (dataDir/notice.json: {"until": "YYYY-MM-DD", "text": {"<language>": "…"}}),
     * such as a change to the privacy policy told in advance; none when the file is missing or its day is past.
     */
    @Volatile private var noticeCache: Pair<String, Map<String, Any?>?>? = null

    private fun notice(): Map<String, Any?>? {
        val f = File(config.dataDir, "notice.json")
        val key = "${f.lastModified()}:${System.currentTimeMillis() / 86_400_000}"
        noticeCache?.takeIf { it.first == key }?.let { return it.second }
        return readNotice(f).also { noticeCache = key to it }
    }

    private fun readNotice(f: File): Map<String, Any?>? {
        if (!f.isFile || f.length() > 64 shl 10) return null
        val o = runCatching { Json.obj(f.readBytes()) }.getOrNull() ?: return null
        val until = runCatching { java.time.LocalDate.parse(o.str("until")).plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull() ?: return null
        if (until < System.currentTimeMillis()) return null
        val text = (o["text"] as? Map<*, *>)?.entries?.mapNotNull { (k, v) ->
            (k as? String)?.takeIf { it.length <= 16 }?.let { key -> (v as? String)?.let { key to Safe.text(it, 500, multiline = true) } }
        }?.toMap().orEmpty()
        return if (text.isEmpty()) null else mapOf("until" to until, "text" to text)
    }

    /** The announcement in [language] (its own, then its language without the region, then English, then any). */
    private fun noticeText(language: String): String? {
        @Suppress("UNCHECKED_CAST") val text = notice()?.get("text") as? Map<String, String> ?: return null
        // (Chinese by script, as the app does: "zh-Hant" for zh-TW, zh-HK and zh-MO, "zh-CN" otherwise.)
        val script = if (language.startsWith("zh")) (if (language.contains("Hant") || language.substringAfter('-').uppercase() in setOf("TW", "HK", "MO")) "zh-Hant" else "zh-CN") else null
        return text[language] ?: script?.let { text[it] } ?: text[language.substringBefore('-')] ?: text["en"] ?: text.values.firstOrNull()
    }

    private fun loginCallback(c: Call) {
        val q = c.query
        val r = live(q["state"].orEmpty()) ?: return c.page(410, config.name) { t -> stepDone(t, "srv_expired") }
        // Only the browser that opened this sign-in's page may finish it.
        val held = r.browser
        if (held == null || browserCookie(c)?.let { sha256(it.toByteArray()) } != held) {
            return c.page(409, config.name) { t -> stepDone(t, "srv_other_browser") }
        }
        if (r.login != null) return c.page(410, config.name) { t -> stepDone(t, "srv_expired") }
        if (r.web && !r.agreed) return c.page(409, config.name) { t -> stepDone(t, "srv_expired") }
        val code = q["code"]
        if (code.isNullOrEmpty()) {
            r.failed = "denied"
            return c.page(400, config.name) { t -> stepDone(t, "srv_cancelled") }
        }
        try {
            val token = Json.obj(post(config.githubBase + "/login/oauth/access_token", form(
                "client_id" to config.githubClientId.ifEmpty { "mock" },
                "client_secret" to config.githubClientSecret,
                "code" to code,
                "redirect_uri" to config.publicUrl + "login/callback",
            )))?.str("access_token").orEmpty()
            if (token.isEmpty()) throw IOException("no token")
            val user = Json.obj(get(config.githubApi + "/user", token)) ?: throw IOException("no user")
            val login = user.str("login")
            val userId = user.long("id")
            if (!LOGIN.matches(login) || userId <= 0) throw IOException("bad user")
            // (Only whether the GitHub account is older than a month is kept, not when it was made: reports from new
            // accounts go to an admin but don't hide a library by themselves.)
            val made = runCatching { java.time.Instant.parse(user.str("created_at")).toEpochMilli() }.getOrNull()
            r.seasoned = made != null && System.currentTimeMillis() - made >= config.moderation.seasonedDays * 86_400_000L
            r.hosting = networks.hosting(c.ip)
            // The server needed the token for this one request: the whole authorization goes, so nothing of HomeTint
            // stays in the user's GitHub account (and each sign-in asks GitHub again).
            revoke(token)
            // A one-time code for the app that started this: worthless without the secret only that app holds.
            val one = store.token(24)
            r.userId = userId
            r.code = sha256(one.toByteArray())
            r.codeUntil = System.currentTimeMillis() + CODE_MS
            r.login = login
            clearLoginCookie(c)
            if (r.web) {
                // Started in this very browser (its cookie said so above): the session goes straight into another cookie.
                logins.remove(r.id)
                changeProfile(userId, null) { if (it.deleteAt > 0) it.copy(deleteAt = 0, login = login) else it }
                store.renameOwner(userId, login)
                countSignIn(userId)
                store.returned(userId, login)
                val (secret, _) = store.newSession(login, userId, config.sessionDays, r.seasoned, r.hosting)
                refreshGithubAvatar(userId, login)
                c.ex.responseHeaders.add("Set-Cookie", "$sessionCookie=$secret; Path=/; Max-Age=${config.sessionDays * 86_400L}; HttpOnly; SameSite=Lax$secureCookie")
                // (The cookie of before the prefix goes: it is no longer read.)
                if (https) c.ex.responseHeaders.add("Set-Cookie", "$SESSION_COOKIE=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax; Secure")
                c.ex.responseHeaders.add("Location", config.publicUrl + r.next.removePrefix("/"))
                return c.send(303, null, ByteArray(0))
            }
            val back = r.app + ":/community-login?" + form("request" to r.id, "code" to one)
            // (The text is escaped first; the login, escaped too, goes in as bold markup.)
            c.page(200, config.name) { t ->
                """<meta http-equiv="refresh" content="0;url=${esc(back)}">""" +
                    "<h1>" + esc(t("srv_signed_in")).replace("%1${'$'}s", "@${esc(login)}") + "</h1>" +
                    """<div class="sheet-actions"><a class="button" href="${esc(back)}">${esc(t("srv_open_app"))}</a></div>"""
            }
        } catch (e: IOException) {
            r.failed = "github"
            c.page(502, config.name) { t -> stepDone(t, "srv_not_confirmed") }
        }
    }

    /** How the sign-in is going, for the app's waiting screen: never the session (that takes the code and secret). */
    private fun loginPoll(c: Call, id: String) {
        val r = live(id) ?: return c.error(410, "expired")
        r.failed?.let {
            logins.remove(id)
            return c.error(400, "login_$it")
        }
        if (r.login == null) return c.json(202, mapOf("pending" to true))
        c.json(202, mapOf("pending" to true, "confirmed" to true))
    }

    /**
     * The app comes back with GitHub's one-time [code] (from the browser) and the secret whose hash it sent at the
     * start ("verifier"). Both must match; a few wrong tries end the request. Only then is a session made.
     */
    private fun loginRedeem(c: Call, id: String) {
        limiter.check("redeem:" + c.client, 60, 3_600_000)
        val r = live(id) ?: return c.error(410, "expired")
        val o = Json.obj(c.body(1024)) ?: return c.error(400, "bad_request")
        val code = o.str("code")
        val verifier = o.str("verifier")
        val held = r.code
        if (held == null || System.currentTimeMillis() > r.codeUntil) return c.error(410, "expired")
        val ok = synchronized(r) {
            r.tries++
            r.tries <= REDEEM_TRIES &&
                MessageDigest.isEqual(sha256(code.toByteArray()).toByteArray(), held.toByteArray()) &&
                VERIFIER.matches(verifier) &&
                MessageDigest.isEqual(challengeOf(verifier).toByteArray(), r.challenge.toByteArray()) &&
                r.code != null
        }
        if (!ok) {
            if (r.tries >= REDEEM_TRIES) logins.remove(id)
            return c.error(400, "login_mismatch")
        }
        // Handed over once.
        if (logins.remove(id) == null) return c.error(410, "expired")
        val login = r.login ?: return c.error(410, "expired")
        // (Signing in again within the deletion window keeps the account, as the privacy policy says.)
        changeProfile(r.userId, null) { if (it.deleteAt > 0) it.copy(deleteAt = 0, login = login) else it }
        store.renameOwner(r.userId, login)
        countSignIn(r.userId)
        store.returned(r.userId, login)
        val (secret, expires) = store.newSession(login, r.userId, config.sessionDays, r.seasoned, r.hosting || networks.hosting(c.ip))
        refreshGithubAvatar(r.userId, login)
        c.json(200, mapOf("session" to secret, "login" to login, "expires" to expires))
    }

    // ---- signing in on the web ---------------------------------------------------------------------------------------

    private val https get() = config.publicUrl.startsWith("https://")
    private val secureCookie get() = if (https) "; Secure" else ""
    private val publicOrigin: String get() = URI(config.publicUrl).let { u -> u.scheme + "://" + u.authority }

    /**
     * The web session's cookie: on https named with the __Host- prefix, which browsers take only when Secure, for Path=/
     * and without a Domain, so no other site (a subdomain neither) can set or overwrite it; plain on http (testing on
     * this machine). Sessions in the plain cookie of before are not read on https: signed out once.
     */
    private val sessionCookie get() = if (https) "__Host-$SESSION_COOKIE" else SESSION_COOKIE

    private fun webSecret(c: Call): String? = c.header("Cookie").orEmpty().split(';').map { it.trim() }
        .firstOrNull { it.startsWith("$sessionCookie=") }?.substringAfter('=')?.takeIf { it.length in 16..200 }

    /** The web session from its cookie, if any (pages and downloads in a browser). */
    private fun webSession(c: Call): Session? = webSecret(c)?.let(store::session)

    /** The form token that goes with web session [s]: other sites can't know it (defence besides SameSite and Origin). */
    private fun csrf(s: Session): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(formKey, "HmacSHA256"))
        return mac.doFinal(("form\n" + s.hash).toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }

    /** The key form tokens are made with: random, kept in the data folder (not in state.json or its backups' JSON). */
    private val formKey: ByteArray by lazy {
        val f = File(config.dataDir, "form.key")
        if (!f.isFile || f.length() != 32L) f.writeBytes(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) })
        f.readBytes()
    }

    /**
     * A change asked for on the web: signed in by cookie, sent from this site's own pages (Origin) with the session's
     * form token ([token]); refused otherwise.
     */
    private fun webChange(c: Call, token: String?): Session {
        val s = webSession(c) ?: throw Rejected("signed_out", 401)
        val origin = c.header("Origin")
        if (origin != null && origin != publicOrigin) throw Rejected("bad_origin", 403)
        if (token == null || !MessageDigest.isEqual(token.toByteArray(), csrf(s).toByteArray())) throw Rejected("bad_token", 403)
        return s
    }

    /**
     * Starts a sign-in in this browser; [next]: the page to come back to (one of this site's own). Started from this
     * site's pages, a page next door (same site) or the app opening the browser on it; not by another site's picture,
     * frame or script (refused), nor by a link on another site by itself (a page here asks first): those would only use
     * up the sign-ins an address may start (counted apart from the app's).
     */
    private fun webSignIn(c: Call) {
        // (What browsers say of a request since 2023: absent, as from older browsers and other clients, nothing is told.)
        val dest = c.header("Sec-Fetch-Dest")
        if (dest != null && dest != "document") throw Rejected("bad_origin", 403)
        val next = c.query["next"]?.takeIf { WEB_NEXT.matches(it) } ?: "/me"
        if (c.header("Sec-Fetch-Site") == "cross-site") {
            val again = config.publicUrl + "sign-in?" + form("next" to next)
            return c.page(200, config.name) { t ->
                """<h1>${esc(t("srv_sign_in"))}</h1><div class="sheet-actions"><a class="button" href="${esc(again)}">${esc(t("srv_continue"))}</a></div>"""
            }
        }
        limiter.check("web-sign-in:" + c.client, 30, 3_600_000)
        val now = System.currentTimeMillis()
        logins.values.removeIf { now - it.created > LOGIN_MS }
        val r = LoginRequest(store.token(24), now, "", "", web = true, next = next)
        // (Held by this browser at once: a sign-in started elsewhere can't be finished in someone else's browser.)
        val nonce = store.token(24)
        r.browser = sha256(nonce.toByteArray())
        setLoginCookie(c, nonce)
        logins[r.id] = r
        c.ex.responseHeaders.add("Location", config.publicUrl + "login/" + r.id)
        c.send(303, null, ByteArray(0))
    }

    /** Signs this browser out (its session only: the app's and other browsers' stay). */
    private fun webSignOut(c: Call) {
        webSession(c) ?: throw Rejected("signed_out", 401)
        webChange(c, Server.parseForm(String(c.body(1024)))["token"])
        webSecret(c)?.let(store::endSession)
        c.ex.responseHeaders.add("Set-Cookie", "$sessionCookie=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax$secureCookie")
        if (https) c.ex.responseHeaders.add("Set-Cookie", "$SESSION_COOKIE=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax; Secure")
        c.ex.responseHeaders.add("Location", config.publicUrl)
        c.send(303, null, ByteArray(0))
    }

    private fun logout(c: Call) {
        c.bearer()?.let(store::endSession)
        c.send(204, null, ByteArray(0))
    }

    /**
     * Asks GitHub to forget the authorization [token] came with (DELETE …/grant: the token and the app's entry in the
     * user's "Authorized OAuth Apps"): the server needed it for one request and keeps nothing.
     */
    private fun revoke(token: String) {
        if (config.mockGithub) return
        bestEffort {
            val auth = java.util.Base64.getEncoder().encodeToString("${config.githubClientId}:${config.githubClientSecret}".toByteArray())
            val req = HttpRequest.newBuilder(URI("https://api.github.com/applications/${config.githubClientId}/grant"))
                .method("DELETE", HttpRequest.BodyPublishers.ofString(Json.write(mapOf("access_token" to token))))
                .header("Authorization", "Basic $auth").header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(15)).build()
            http.send(req, HttpResponse.BodyHandlers.discarding())
        }
    }

    // ---- signed-in users -------------------------------------------------------------------------------------------

    private fun user(c: Call): Session = c.bearer()?.let(store::session) ?: throw Rejected("signed_out", 401)

    /** [s], unless their account is banned (they may still read why, appeal, export their data and delete things). */
    private fun active(s: Session): Session {
        if (store.banned(s.userId)) throw Rejected("banned", 403)
        return s
    }

    /** [s]'s user is one of this server's admins ([isAdminUser]). */
    private fun adminAccount(s: Session) = isAdminUser(s.userId, s.login)

    /** The site owner as the configuration names them: [ServerConfig.owner], else the first of its admins ("" : none). */
    private fun ownerKey(): String = config.owner.ifEmpty { config.admins.firstOrNull().orEmpty() }.trim()

    /** Whether user [userId] is the site owner (by GitHub user number; names only in the development mock). */
    private fun isOwner(userId: Long, login: String? = null): Boolean {
        val k = ownerKey()
        if (k.isEmpty() || userId == 0L) return false
        return k.toLongOrNull()?.let { it == userId } ?: (config.mockGithub && k.equals(login ?: store.logins()[userId], ignoreCase = true))
    }

    /**
     * Whether user [userId] is an admin: the site owner, one of the configuration's admins, or someone the owner asked who
     * agreed ([Appointment]); not while their account is banned (the owner's can't be). (Admin powers also need a recent
     * sign-in: [isAdmin].)
     */
    private fun isAdminUser(userId: Long, login: String): Boolean = userId != 0L && (isOwner(userId, login) || ((config.admins.any { a ->
        a.toLongOrNull()?.let { it == userId } ?: (config.mockGithub && a.equals(login, ignoreCase = true))
    } || (store.appointment(userId)?.accepted ?: 0L) > 0L) && !store.banned(userId)))

    /** The title shown with user [userId]'s name: "owner" (the site owner), "admin", or none. */
    private fun role(userId: Long, login: String): String? = when {
        userId == 0L -> null
        isOwner(userId, login) -> "owner"
        isAdminUser(userId, login) -> "admin"
        else -> null
    }

    /** Admin [s] may act on user [userId]: never on themselves, nor on the site owner. */
    private fun mayModerate(s: Session, userId: Long) {
        if (userId == s.userId) throw Rejected("self", 403)
        if (isOwner(userId)) throw Rejected("owner", 403)
    }

    /** Admin [s] may act on library [l]: never on their own, nor on the site owner's. */
    private fun mayModerate(s: Session, l: Library) {
        if (owns(s, l)) throw Rejected("own_library", 403)
        if (l.ownerId != 0L) mayModerate(s, l.ownerId)
    }

    /** Admin [s] may answer decision [id]: not one about themselves, nor about the site owner. */
    private fun mayDecide(s: Session, id: String) {
        val d = store.decision(id) ?: throw Rejected("not_found", 404)
        if (d.userId != 0L) mayModerate(s, d.userId)
    }

    /**
     * Admin powers: an admin's account, signed in within [ADMIN_FRESH_MS]. A session taken from an admin's phone or
     * browser is worth little for long; signing in again (GitHub confirms it is them) gives the powers back.
     */
    private fun isAdmin(s: Session) = adminAccount(s) && System.currentTimeMillis() - s.created <= config.moderation.adminFreshHours * 3_600_000L

    /** Notes what admin [s] did (the audit log on /admin). */
    private fun audited(s: Session, action: String, target: String) =
        store.audit(AdminAction(System.currentTimeMillis(), s.userId, action, target.take(80)))

    /**
     * Whether [s]'s user uploaded [l]: by GitHub user number (a user name can be given up and taken by someone else);
     * libraries from before numbers were kept, by name.
     */
    private fun owns(s: Session, l: Library) = if (l.ownerId != 0L) l.ownerId == s.userId else l.owner.equals(s.login, ignoreCase = true)

    private fun me(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        refreshGithubAvatar(s.userId, s.login)
        val mine = store.byOwnerId(s.userId, s.login)
        c.json(200, linkedMapOf<String, Any?>(
            "login" to s.login, "admin" to isAdmin(s), "used" to mine.sumOf { it.size }, "quota" to config.quotaBytes,
            "uploadsPerDay" to config.uploadsPerDay, "maxSize" to config.maxZipBytes, "privateDays" to config.privateDays,
            "libraries" to mine.sortedByDescending { it.updated }.map { entry(it, withState = true) },
            "liked" to store.likedBy(s.userId), "favorites" to store.favoritesOf(s.userId),
            "deleteAt" to (store.profile(s.userId)?.deleteAt ?: 0L), "deleteDays" to config.deleteAfterDays,
            // (Their own text as they wrote it; "nameHidden": others don't see it, hidden for reports or removed by an admin.)
            "name" to store.profile(s.userId)?.name.orEmpty(), "nameHidden" to (store.profile(s.userId)?.textHidden == true),
            "bio" to store.profile(s.userId)?.bio.orEmpty(),
            "contacts" to store.profile(s.userId)?.contacts.orEmpty().map(::contactJson),
            // (Whom they follow: theirs alone to see.)
            "following" to store.logins().let { names -> store.following(s.userId).mapNotNull { names[it] } },
            // Decisions about them and whether they're banned; "warned": a further violation may cost the account (how
            // many it takes is not said).
            "decisions" to store.decisionsOf(s.userId).filter { it.gone == 0L || it.kind == "account" }.map { decisionJson(it) },
            "banned" to store.banned(s.userId),
            // (Agreed to before a change: the app asks again.)
            "policies" to POLICIES_VERSION,
            "warned" to (!store.banned(s.userId) && store.strikes(s.userId, System.currentTimeMillis() - STRIKE_MS) > 0),
            // (Their title, the site owner's invitation to be an admin waiting for their answer, reviews of their libraries
            // written since they last looked.)
            "role" to role(s.userId, s.login),
            "adminInvite" to store.appointment(s.userId)?.takeIf { it.accepted == 0L }?.let { mapOf("invited" to it.invited) },
            "newReviews" to newReviews(s, mine),
            // (Answers from library authors to their reviews since they last looked.)
            "newReplies" to newReplies(s),
            "wishes" to wishNews(s, mine),
            "feedback" to feedbackNews(s, mine),
        ).apply {
            // (Always there, an empty list too: the app can tell "none" from a server without support entries.)
            put("support", emptyList<Any>())
            putSupport(this, store.profile(s.userId)?.support.orEmpty())
            putAll(avatarJson(store.profile(s.userId)))
        })
    }

    /**
     * A decision as its user sees it. [full]: with the part of the policy it was for, for admins and in the user's
     * export of their data; the user's page is told only that the policy was broken (and what an admin chose to add).
     */
    private fun decisionJson(d: Decision, full: Boolean = false, now: Long = System.currentTimeMillis()): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to d.id, "kind" to d.kind, "note" to d.note, "at" to d.at,
        "appealUntil" to d.at + APPEAL_MS, "canAppeal" to (d.status.isEmpty() && now <= d.at + APPEAL_MS), "status" to d.status,
    ).apply {
        if (full) put("rule", d.rule)
        if (d.kind == "library") put("library", d.library)
        if (d.kind != "account") put("name", d.name)
        if (d.appeal.isNotEmpty()) put("appeal", d.appeal)
        if (d.appealedAt > 0) put("appealedAt", d.appealedAt)
        if (d.answeredAt > 0) {
            put("answer", d.answer)
            put("answeredAt", d.answeredAt)
        }
    }

    // ---- moderation: decisions, appeals (docs/RULES.md) ------------------------------------------------------------

    private fun appeal(c: Call, id: String) {
        val s = user(c)
        val o = Json.obj(c.body(32 shl 10)) ?: throw Rejected("bad_request")
        fileAppeal(s, id, o.str("text"))
        c.send(204, null, ByteArray(0))
    }

    /** User [s] appeals decision [id]: once, within [APPEAL_MS]; the answer that follows is final. */
    private fun fileAppeal(s: Session, id: String, text: String) {
        limiter.check("appeal:" + s.userId, 20, 86_400_000)
        val t = Safe.text(text, APPEAL_MAX, multiline = true).trim()
        if (t.isEmpty()) throw Rejected("bad_request")
        val now = System.currentTimeMillis()
        store.changeDecision(id) { d ->
            if (d.userId != s.userId) throw Rejected("not_found", 404)
            if (d.status.isNotEmpty()) throw Rejected("already_appealed", 409)
            if (now > d.at + APPEAL_MS) throw Rejected("appeal_closed", 410)
            d.copy(appeal = t, appealedAt = now, status = "pending")
        } ?: throw Rejected("not_found", 404)
        stats.add("appeal")
    }

    /** An admin takes library [id] down for [rule] (see [takeDown]). */
    private fun banLibrary(id: String, rule: String, note: String) {
        takeDown(store, id, rule, note)
    }

    /** An admin bans user [userId] for [rule]: their libraries leave the catalog; they may appeal. */
    private fun banUser(userId: Long, rule: String, note: String) {
        if (userId <= 0 || rule !in ACCOUNT_RULES) throw Rejected("bad_request")
        if (store.banned(userId)) throw Rejected("already_banned", 409)
        val login = store.profile(userId)?.login ?: store.all().firstOrNull { it.ownerId == userId }?.owner
            ?: store.decisionsOf(userId).lastOrNull { it.login.isNotEmpty() }?.login.orEmpty()
        store.addDecision(Decision(store.newId(), "account", userId, login, "", "", rule, said(rule, note), System.currentTimeMillis()))
    }

    /**
     * An admin answers decision [id]: "uphold" (an appeal: final) or "overturn" (an appeal granted, or an error put
     * right without one). Reversing a library's decision puts it back.
     */
    private fun decide(id: String, action: String, answer: String) {
        val text = Safe.text(answer, NOTE_MAX, multiline = true).trim()
        val now = System.currentTimeMillis()
        val d = store.changeDecision(id) { d ->
            when (action) {
                // (An appeal refused is answered: the rules promise the appellant one.)
                "uphold" -> when {
                    d.status != "pending" -> throw Rejected("not_pending", 409)
                    text.isEmpty() -> throw Rejected("note_required", 400)
                    else -> d.copy(status = "upheld", answer = text, answeredAt = now)
                }
                "overturn" -> if (!d.standing) throw Rejected("not_pending", 409) else d.copy(status = "overturned", answer = text, answeredAt = now)
                else -> throw Rejected("bad_request")
            }
        } ?: throw Rejected("not_found", 404)
        if (!d.standing && d.kind == "library") store.update(d.library) { it.copy(hidden = false) }?.let { store.dismissReports(it.id, it.sha256) }
        // (A review removed shows again, unless its writer wrote it anew meanwhile.)
        if (!d.standing && d.kind == "review") {
            store.changeReview(d.review) { if (it.removedBy == d.id) it.copy(removedBy = "") else it }
            store.changeDeletedReview(d.review) { if (it.removedBy == d.id) it.copy(removedBy = "") else it }
        }
        if (!d.standing && d.kind == "reply") store.changeReview(d.review) { if (it.replyRemovedBy == d.id) it.copy(replyRemovedBy = "") else it }
        // (The text removed shows again as it was, unless they wrote another meanwhile. Removed before the server kept it,
        // the name is given back, unless they chose another; a profile with nothing in it is not kept, so there may be
        // none to give it back to: made again.)
        if (!d.standing && d.kind == "name") changeProfile(d.userId, d.login) {
            when {
                it.removedBy == d.id -> it.copy(removedBy = "")
                it.removedBy.isEmpty() && it.name.isEmpty() -> it.copy(name = d.name)
                else -> it
            }
        }
    }

    /** A library before an admin: its reports and what speaks against its uploader. */
    internal class Case(val lib: Library, val reports: List<Report>, val risk: Risk)

    /** What waits for an admin: hidden libraries not yet decided (with their reports), appeals, accounts to look at. */
    internal class Queue(
        val review: List<Case>, val appeals: List<Decision>,
        /** Libraries reported but not hidden (too few reports that count), and decisions of the last month. */
        val reported: List<Case>, val done: List<Decision>,
        /** User number, user name, what speaks against the account. */
        val accounts: List<Triple<Long, String, Risk>>,
        /** Author profiles reported: user number, user name, the text (as it is, or as reported), its reports. */
        val names: List<NameCase>,
        /** Pictures of people reported, one case for each picture. */
        val avatars: List<AvatarCase> = emptyList(),
        /**
         * Reviews hidden for reports or reported, and those with an author's answer hidden or reported, newest first; copies
         * of reviews their writers deleted ([DeletedReview]) while reports of them wait.
         */
        val reviews: List<Review> = emptyList(),
        /** Wishes a library's author reported, with their reports. */
        val wishes: List<WishCase> = emptyList(),
        /** Feedback a library's author reported, with the reports. */
        val feedback: List<FeedbackCase> = emptyList(),
    )

    /**
     * Feedback [feedback] reported: who wrote it ([userId], [login]; 0 and empty for an admin whose own library it is about:
     * authors aren't told who writes to them), on which library ([libraryName]).
     */
    internal class FeedbackCase(val feedback: Feedback, val userId: Long, val login: String, val libraryName: String, val reports: List<Report>)

    /** Wish [wish] reported: who wished it ([userId], [login]; not told as in [FeedbackCase]), for which library ([libraryName]). */
    internal class WishCase(val wish: Wish, val userId: Long, val login: String, val libraryName: String, val reports: List<Report>)

    internal class NameCase(val userId: Long, val login: String, val text: String, val reports: List<Report>) {
        /** The text report [r] is about, when they have written another since. */
        fun before(r: Report): String? = r.subject.takeIf { it.isNotEmpty() && it != Store.subject(text) }
    }

    /**
     * A picture of user [userId] reported: [sha] and its address [url] (kept while reports wait); [current], the one their
     * choice points at now; [hidden], hidden for reports; [locked], an admin removed their picture.
     */
    internal class AvatarCase(val userId: Long, val login: String, val sha: String, val url: String, val current: Boolean, val hidden: Boolean,
                              val locked: Boolean, val reports: List<Report>)

    /** What waits for the admins, as [s] may see it (null: to count only). */
    private fun queue(s: Session?): Queue {
        val reports = store.reports().groupBy { it.library }
        val risks = HashMap<Long, Risk>()
        fun case(l: Library) = Case(l, reports[l.id].orEmpty(), risks.getOrPut(l.ownerId) { risk(l.ownerId, l.owner) })
        val review = store.all().filter { it.hidden && store.libraryBan(it.id) == null }.sortedByDescending { it.updated }.map(::case)
        val reported = store.all().filter { !it.hidden && reports[it.id] != null }.sortedByDescending { reports.getValue(it.id).size }.map(::case)
        val appeals = store.decisions().filter { it.status == "pending" }
        val month = System.currentTimeMillis() - 30L * 86_400_000
        val done = store.decisions().filter { it.status != "pending" && it.gone == 0L && maxOf(it.at, it.answeredAt) >= month }.sortedByDescending { maxOf(it.at, it.answeredAt) }
        // Accounts with enough against them (see [risk]; how much is enough is not said to anyone), worst first.
        val known = LinkedHashMap<Long, String>()
        store.decisions().filter { it.userId > 0 && it.login.isNotEmpty() }.forEach { known[it.userId] = it.login }
        store.all().filter { it.ownerId > 0 }.forEach { known[it.ownerId] = it.owner }
        val accounts = known.filter { (uid, _) -> !store.banned(uid) }.map { (uid, login) -> Triple(uid, login, risk(uid, login)) }
            .filter { it.third.score >= config.moderation.reviewAt }.sortedByDescending { it.third.score }
        val names = reports.filterKeys { it.startsWith("user:") }.mapNotNull { (key, rs) ->
            val uid = key.removePrefix("user:").toLongOrNull() ?: return@mapNotNull null
            val p = store.profile(uid)
            NameCase(uid, p?.login ?: known[uid].orEmpty(), p?.text?.ifEmpty { null } ?: rs.last().subject, rs)
        }
        val logins = store.logins()
        val avatars = reports.filterKeys { it.startsWith("avatar:") }.mapNotNull { (key, rs) ->
            val uid = key.split(':').getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            val sha = key.substringAfterLast(':').takeIf { SHA.matches(it) } ?: return@mapNotNull null
            val url = avatarFileUrl(sha) ?: return@mapNotNull null
            val p = store.profile(uid)
            AvatarCase(uid, p?.login ?: logins[uid].orEmpty(), sha, url, p?.picture == sha, p != null && p.picture == sha && p.avatarHidden,
                p?.avatarLocked == true, rs)
        }
        val reviewed = reports.keys.mapNotNull { Store.reviewOf(it) }.toSet()
        val reviews = (store.reviews().filter { (it.hidden && it.removedBy.isEmpty()) || (it.reply.isNotEmpty() && it.replyHidden && it.replyRemovedBy.isEmpty()) || it.id in reviewed } +
            store.deletedReviews().map { it.review }.filter { it.id in reviewed && it.removedBy.isEmpty() }).sortedByDescending { it.at }
        val people = if (reports.keys.any { it.startsWith("wish:") || it.startsWith("feedback:") }) store.people() else emptyMap()
        val wishes = reports.filterKeys { it.startsWith("wish:") }.mapNotNull { (key, rs) ->
            val w = store.wish(key.removePrefix("wish:")) ?: return@mapNotNull null
            val l = store.get(w.library)
            val uid = if (s != null && l != null && owns(s, l)) 0L else w.userId
            WishCase(w, uid, people[uid].orEmpty(), l?.name.orEmpty(), rs)
        }
        val feedback = reports.filterKeys { it.startsWith("feedback:") }.mapNotNull { (key, rs) ->
            val f = store.feedback(key.removePrefix("feedback:")) ?: return@mapNotNull null
            val l = store.get(f.library)
            val uid = if (s != null && l != null && owns(s, l)) 0L else f.userId
            FeedbackCase(f, uid, people[uid].orEmpty(), l?.name.orEmpty(), rs)
        }
        return Queue(review, appeals, reported, done, accounts, names, avatars, reviews, wishes, feedback)
    }

    private fun adminQueue(c: Call) {
        val s = admin(user(c))
        val q = queue(s)
        c.json(200, mapOf(
            "review" to q.review.map(::caseJson), "reported" to q.reported.map(::caseJson),
            "done" to q.done.map { d -> decisionJson(d, full = true) + mapOf("user" to d.userId, "login" to d.login) },
            "appeals" to q.appeals.map { d -> decisionJson(d, full = true) + mapOf("user" to d.userId, "login" to d.login) },
            "accounts" to q.accounts.map { (uid, login, r) -> mapOf("user" to uid, "login" to login, "risk" to r.score, "reasons" to r.reasons.map { mapOf("key" to it.first, "count" to it.second) }) },
            "names" to q.names.map { n -> mapOf("user" to n.userId, "login" to n.login, "text" to n.text, "reports" to n.reports.map { r ->
                linkedMapOf<String, Any?>("reason" to r.reason, "note" to r.note, "at" to r.at).apply { n.before(r)?.let { put("subject", it) } } }) },
            "avatars" to q.avatars.map { a ->
                mapOf("user" to a.userId, "login" to a.login, "avatar" to a.url, "current" to a.current, "hidden" to a.hidden, "locked" to a.locked,
                    "reports" to a.reports.map { mapOf("reason" to it.reason, "note" to it.note, "at" to it.at) })
            },
            "reviews" to q.reviews.map { adminReviewJson(it, s) },
            "wishes" to q.wishes.map { w ->
                mapOf("id" to w.wish.id, "name" to w.wish.name, "package" to w.wish.app, "at" to w.wish.at, "library" to w.wish.library, "libraryName" to w.libraryName,
                    "user" to w.userId, "login" to w.login, "reports" to w.reports.map { mapOf("reason" to it.reason, "note" to it.note, "at" to it.at) })
            },
            "feedback" to q.feedback.map { f ->
                mapOf("id" to f.feedback.id, "text" to f.feedback.text, "name" to f.feedback.name, "package" to f.feedback.app, "at" to f.feedback.at,
                    "library" to f.feedback.library, "libraryName" to f.libraryName, "user" to f.userId, "login" to f.login,
                    "reports" to f.reports.map { mapOf("reason" to it.reason, "note" to it.note, "at" to it.at) })
            },
        ))
    }

    private fun caseJson(k: Case) = mapOf("library" to k.lib.id, "name" to k.lib.name, "owner" to k.lib.owner,
        "reports" to k.reports.map { mapOf("reason" to it.reason, "note" to it.note, "at" to it.at) })

    /** [s] with admin powers now, or refused (an admin's stale session is told to sign in again). */
    private fun admin(s: Session): Session {
        if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_admin", 403)
        return s
    }

    private fun adminUser(c: Call, userId: String) {
        val s = admin(user(c))
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        val uid = userId.toLongOrNull() ?: throw Rejected("not_found", 404)
        if (!(o.str("action") == "sign-out" && uid == s.userId)) mayModerate(s, uid)
        audited(s, "user:" + o.str("action"), userId)
        when (o.str("action")) {
            "ban" -> banUser(uid, o.str("rule"), o.str("note"))
            "remove-name" -> banName(uid, o.str("rule"), o.str("note"))
            "show-name" -> showName(uid)
            "remove-avatar" -> removeAvatar(uid)
            "show-avatar" -> showAvatar(uid)
            "allow-avatar" -> allowAvatar(uid)
            "unban" -> unbanUser(uid, o.str("note"))
            // (Signed out everywhere: a session taken from them stops working.)
            "sign-out" -> store.endSessionsOf(uid)
            else -> throw Rejected("bad_request")
        }
        c.send(204, null, ByteArray(0))
    }

    private fun adminDecision(c: Call, id: String) {
        val s = admin(user(c))
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        mayDecide(s, id)
        audited(s, "decision:" + o.str("action"), id)
        decide(id, o.str("action"), o.str("answer"))
        c.send(204, null, ByteArray(0))
    }

    // ---- the admins' overview, search and files (what is counted: [Stats]) -----------------------------------------
    // The same data for the API (JSON, below) and the admins' web pages. Admins see everything here, hidden, private and
    // taken down libraries too, but never who reported someone: reports about a person come without their sender.

    /**
     * The admins' overview of the [days] days up to today (UTC day numbers, oldest first): [series] has one count per
     * day for each key (see [overview]); [pages] by kind ([Stats.PAGE_KINDS]), [referrers] (sites that linked here) and
     * [appVersions] in those days, most first; [totals] now; [waiting] for an admin; the [server] itself; the public
     * libraries most downloaded in the last seven days (with that count), the newest, and the authors most downloaded;
     * the operator's own [site], when its counts are kept ([ServerConfig.siteVisitsFile]).
     */
    internal class Overview(
        val days: List<Long>, val series: Map<String, List<Long>>, val pages: Map<String, Long>,
        val referrers: List<Pair<String, Long>>, val appVersions: List<Pair<String, Long>>,
        val totals: Map<String, Long>, val waiting: Map<String, Int>, val server: Map<String, Any?>,
        val popular: List<Pair<Library, Int>>, val newest: List<Library>, val authors: List<AuthorLine>,
        val site: SiteVisits? = null,
    )

    /**
     * The operator's own site in the overview's days ([ServerConfig.siteVisitsFile]): [series] "pages" (people) and
     * "robots" (programs) per day; pages people opened by the site's [sections] ("home", or the first part of the address)
     * and the [referrers] that linked there, most first; when the counts were last written ([updatedAt], ms).
     */
    internal class SiteVisits(
        val series: Map<String, List<Long>>, val sections: List<Pair<String, Long>>, val referrers: List<Pair<String, Long>>,
        val updatedAt: Long,
    )

    /** [ServerConfig.siteVisitsFile] as last read, with the file's time and size then (read again when they change). */
    private var siteVisits: Triple<Long, Long, Stats>? = null

    @Synchronized
    private fun siteStats(): Pair<Stats, Long>? {
        val f = config.siteVisitsFile?.takeIf { it.isFile } ?: return null
        val at = f.lastModified()
        val size = f.length()
        val cached = siteVisits?.takeIf { it.first == at && it.second == size }
        // (Never written to: read only, and never given counts to save.)
        val s = cached?.third ?: Stats(f).also { siteVisits = Triple(at, size, it) }
        return s to at
    }

    /** An author in the overview: user number, user name, public libraries, their downloads in all, followers. */
    internal class AuthorLine(val userId: Long, val login: String, val libraries: Int, val downloads: Long, val followers: Int)

    /**
     * The overview of the last [days] days (1 to [Stats.DAYS]).
     *
     * [Overview.series]: "pages" (people), "robots" (programs), "catalog" (the app's catalog loads), "downloads" (whole
     * library downloads; "downloadsApp" and "downloadsWeb" by where), "counted" (counted for their library: once a day for
     * each person), "bytes" (library bytes sent), "uploads" (new libraries), "versions" (new versions), "signins",
     * "newAccounts" (first sign-ins), "likes", "keeps", "follows", "reports", "appeals".
     *
     * [Overview.totals]: "libraries" (public), "hidden" (by reports or an admin, not decided), "takenDown", "private",
     * "fromGithub" (kept in a GitHub repository), "monoIcons" and "colorIcons" (in public libraries), "creators" (people
     * with a public library), "people" (everyone the server knows of: [Store.people]), "signedIn", "banned", "deleting"
     * (asked to delete their account), "likes", "keeps", "follows", "downloads" (counted, in all).
     *
     * [Overview.waiting]: "review", "reported", "appeals", "accounts", "names", "avatars" (as on /admin), "decided" (the
     * last 30 days). [Overview.server]: "startedAt", "now", "java", "memoryUsed", "memoryMax", "threadsBusy", "threads",
     * "files", "filesBytes", "diskFree", "diskTotal", "bytesToday", "bytesPerDay", "anonymousBytesToday",
     * "anonymousBytesPerDay".
     */
    internal fun overview(days: Int): Overview {
        // (Downloads counted since the last save: in the totals too.)
        bestEffort { flushDownloads() }
        val n = days.coerceIn(1, Stats.DAYS)
        val today = stats.today()
        fun s(key: String) = stats.series(key, n, today)
        fun plus(a: List<Long>, b: List<Long>) = a.zip(b) { x, y -> x + y }
        val pages = Stats.PAGE_KINDS.associateWith { s("page:$it") }
        val series = linkedMapOf(
            "pages" to pages.values.reduce(::plus), "robots" to s("page:robot"), "catalog" to s("catalog"),
            "downloads" to plus(s("download:app"), s("download:web")), "downloadsApp" to s("download:app"), "downloadsWeb" to s("download:web"),
            "counted" to s("download:counted"), "bytes" to s("bytes"), "uploads" to s("upload:new"), "versions" to s("upload:version"),
            "signins" to s("signin"), "newAccounts" to s("account:new"), "likes" to s("like"), "keeps" to s("keep"),
            "follows" to s("follow"), "reports" to s("report"), "appeals" to s("appeal"),
        )
        val now = System.currentTimeMillis()
        val all = store.all()
        val listed = all.filter(::listed)
        val (likes, keeps, follows) = store.connections()
        val people = store.people()
        val totals = linkedMapOf(
            "libraries" to listed.size.toLong(),
            "hidden" to all.count { it.hidden && store.libraryBan(it.id) == null }.toLong(),
            "takenDown" to all.count { store.libraryBan(it.id) != null }.toLong(),
            "private" to all.count { it.private }.toLong(),
            "fromGithub" to store.repoLinks().size.toLong(),
            "monoIcons" to listed.sumOf { it.mono.toLong() }, "colorIcons" to listed.sumOf { it.color.toLong() },
            "creators" to listed.map { if (it.ownerId != 0L) it.ownerId.toString() else it.owner.lowercase() }.toSet().size.toLong(),
            "people" to people.size.toLong(), "signedIn" to store.signedIn(now).toLong(),
            "banned" to store.decisions().filter { it.kind == "account" && it.standing && it.gone == 0L }.map { it.userId }.toSet().size.toLong(),
            "deleting" to people.keys.count { (store.profile(it)?.deleteAt ?: 0L) > 0L }.toLong(),
            "likes" to likes.toLong(), "keeps" to keeps.toLong(), "follows" to follows.toLong(),
            "downloads" to all.sumOf { store.downloadCount(it.id) },
        )
        val q = queue(null)
        val waiting = linkedMapOf("review" to q.review.size, "reported" to q.reported.size, "appeals" to q.appeals.size,
            "accounts" to q.accounts.size, "names" to q.names.size, "avatars" to q.avatars.size, "reviews" to q.reviews.size, "wishes" to q.wishes.size, "feedback" to q.feedback.size, "decided" to q.done.size)
        val rt = Runtime.getRuntime()
        val files = store.files.listFiles().orEmpty()
        val server = linkedMapOf<String, Any?>(
            "startedAt" to startedAt, "now" to now, "java" to System.getProperty("java.version"),
            "memoryUsed" to rt.totalMemory() - rt.freeMemory(), "memoryMax" to rt.maxMemory(),
            "threadsBusy" to pool.activeCount, "threads" to THREADS,
            "files" to files.size, "filesBytes" to files.sumOf { it.length() },
            "diskFree" to store.files.usableSpace, "diskTotal" to store.files.totalSpace,
            "bytesToday" to traffic.used(ALL), "bytesPerDay" to config.bytesPerDay,
            "anonymousBytesToday" to traffic.used(ANONYMOUS), "anonymousBytesPerDay" to config.anonymousBytesPerDay,
        )
        fun top(m: Map<String, Long>) = m.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key }).take(TOP_MAX).map { it.key to it.value }
        val week = now / 86_400_000 - 6
        val site = siteStats()?.let { (v, at) ->
            SiteVisits(
                series = linkedMapOf("pages" to v.series("pages", n, today), "robots" to v.series("robot", n, today)),
                sections = top(v.sum("page:", n, today)), referrers = top(v.sum("ref:", n, today)), updatedAt = at,
            )
        }
        return Overview(
            days = (today - n + 1..today).toList(), series = series, pages = pages.mapValues { it.value.sum() },
            referrers = top(stats.sum("ref:", n, today)), appVersions = top(stats.sum("app:", n, today)),
            totals = totals, waiting = waiting, server = server,
            popular = listed.map { it to store.downloadsSince(it.id, week) }.filter { it.second > 0 }.sortedByDescending { it.second }.take(TOP_MAX),
            newest = listed.sortedByDescending { it.created }.take(TOP_MAX),
            authors = authorStats().filter { it.userId != 0L }.sortedByDescending { it.downloads }.take(TOP_MAX)
                .map { AuthorLine(it.userId, it.login, it.libraries.size, it.downloads, it.followers) },
            site = site,
        )
    }

    /** Someone an admin's search found: user number, user name, display name, libraries (of any kind), banned. */
    internal class PersonLine(val userId: Long, val login: String, val name: String, val libraries: Int, val banned: Boolean)

    internal class Found(val people: List<PersonLine>, val libraries: List<Library>)

    /**
     * What an admin's search [q] finds, [SEARCH_MAX] of each at most: people by user number ("#123" or "123"), user name
     * or display name; libraries by id (its start), name (in any language), author, uploader or uploader's number, hidden,
     * private and taken down ones too.
     */
    internal fun search(q: String): Found {
        val t = q.trim().removePrefix("@").take(100)
        if (t.isEmpty()) return Found(emptyList(), emptyList())
        val number = t.removePrefix("#").toLongOrNull()
        val all = store.all()
        val people = store.people().filter { (id, login) ->
            id == number || login.contains(t, ignoreCase = true) || store.profile(id)?.name?.contains(t, ignoreCase = true) == true
        }.map { (id, login) -> PersonLine(id, login, store.profile(id)?.name.orEmpty(), all.count { it.ownerId == id }, store.banned(id)) }
            .sortedWith(compareByDescending<PersonLine> { it.userId == number }.thenByDescending { it.login.equals(t, ignoreCase = true) }
                .thenBy { it.login.lowercase() })
            .take(SEARCH_MAX)
        val libraries = all.filter { l ->
            l.id.startsWith(t.lowercase()) || l.name.contains(t, ignoreCase = true) || l.author.contains(t, ignoreCase = true) ||
                l.owner.contains(t, ignoreCase = true) || l.translations.values.any { it.name?.contains(t, ignoreCase = true) == true } ||
                (number != null && l.ownerId == number)
        }.sortedByDescending { it.updated }.take(SEARCH_MAX)
        return Found(people, libraries)
    }

    /**
     * What the server has on user [userId], for an admin: [libraries] all of theirs; [decisions] about them (newest first;
     * [banned] the account ban standing, if any); [reportsAbout] reports of their libraries, profile text and pictures
     * (without who sent them); [reportsBy] reports they sent; [incidents] of the last year; sign-ins: sessions now, the
     * latest sign-in and whether its GitHub account was older than a month and came from a data centre's network; what
     * they [liked], [kept] and are [following]; their [followers], the likes and downloads of their libraries; whether they
     * are one of this server's admins.
     */
    internal class PersonFile(
        val userId: Long, val login: String, val profile: Profile?, val libraries: List<Library>, val decisions: List<Decision>,
        val banned: Decision?, val reportsAbout: List<Report>, val reportsBy: List<Report>, val risk: Risk, val incidents: List<Incident>,
        val sessions: Int, val lastSignIn: Long, val seasoned: Boolean, val hosting: Boolean,
        val liked: Int, val kept: Int, val following: Int, val followers: Int, val likesReceived: Int, val downloads: Long, val admin: Boolean,
    )

    /** [PersonFile] of [userId]; null when the server knows nothing of them. */
    internal fun person(userId: Long): PersonFile? {
        val login = store.people()[userId] ?: return null
        bestEffort { flushDownloads() }
        val now = System.currentTimeMillis()
        val libs = store.byOwnerId(userId, login).sortedByDescending { it.updated }
        val ids = libs.map { it.id }.toSet()
        val pictures = Store.avatarKey(userId, "")
        val reviewKeys = (store.reviewsBy(userId) + store.deletedReviews().map { it.review }.filter { it.userId == userId }).map { "review:${it.id}" }.toSet() +
            store.reviewsOf(ids).filter { it.reply.isNotEmpty() }.map { "reply:${it.id}" }
        val sessions = store.sessionsOf(userId)
        val latest = sessions.maxByOrNull { it.created }
        val decisions = store.decisionsOf(userId).sortedByDescending { it.at }
        return PersonFile(
            userId, login, store.profile(userId), libs, decisions,
            banned = decisions.firstOrNull { it.kind == "account" && it.standing && it.gone == 0L },
            reportsAbout = store.reports().filter { it.library in ids || it.library == "user:$userId" || it.library.startsWith(pictures) || it.library in reviewKeys }.sortedByDescending { it.at },
            reportsBy = store.reportsBy(userId, login).sortedByDescending { it.at },
            risk = risk(userId, login), incidents = store.incidentsOf(userId, now - STRIKE_MS).sortedByDescending { it.at },
            sessions = sessions.count { it.expires > now }, lastSignIn = latest?.created ?: 0L,
            seasoned = latest?.seasoned == true, hosting = latest?.hosting == true,
            liked = store.likedBy(userId).size, kept = store.favoritesOf(userId).size, following = store.following(userId).size,
            followers = store.followerCounts()[userId] ?: 0, likesReceived = libs.sumOf { store.likeCount(it.id) },
            downloads = libs.sumOf { store.downloadCount(it.id) },
            admin = isAdminUser(userId, login),
        )
    }

    /**
     * Library [lib] for an admin: [state] "public", "hidden", "taken-down", "private", "owner-banned" or "owner-leaving";
     * its uploader's display name; its reports (without who sent them) and decisions; likes, keeps, downloads (in all, last
     * 7 and 30 days); the GitHub repository it comes from; other uploaders' private copies of the same zip; what speaks
     * against its uploader.
     */
    internal class LibraryFile(
        val lib: Library, val state: String, val ownerName: String, val reports: List<Report>, val decisions: List<Decision>,
        val likes: Int, val kept: Int, val downloads: Long, val downloads7: Int, val downloads30: Int, val repo: RepoLink?,
        val sameContent: List<Library>, val risk: Risk,
    )

    internal fun libraryFile(id: String): LibraryFile? {
        val l = store.get(id) ?: return null
        bestEffort { flushDownloads() }
        val state = when {
            store.libraryBan(l.id) != null -> "taken-down"
            l.private -> "private"
            l.hidden -> "hidden"
            store.banned(l.ownerId) -> "owner-banned"
            (store.profile(l.ownerId)?.deleteAt ?: 0L) > 0L -> "owner-leaving"
            else -> "public"
        }
        val today = System.currentTimeMillis() / 86_400_000
        return LibraryFile(
            l, state, store.profile(l.ownerId)?.name.orEmpty(), store.reports().filter { it.library == l.id }.sortedByDescending { it.at },
            store.decisions().filter { it.kind == "library" && it.library == l.id }.sortedByDescending { it.at },
            store.likeCount(l.id), store.favoriteCount(l.id), store.downloadCount(l.id), store.downloadsSince(l.id, today - 6),
            store.downloadsSince(l.id, today - 29), store.repoLink(l.id), store.withSha(l.sha256).filter { it.id != l.id }, risk(l.ownerId, l.owner),
        )
    }

    /** An admin action in the log, with the admin's user name as last seen. */
    private class AuditLine(val at: Long, val admin: Long, val adminLogin: String, val action: String, val target: String)

    /** The audit log, newest first (see [Store.auditLog]; [n] at most [AUDIT_PAGE_MAX]). */
    private fun auditLines(n: Int, offset: Int = 0, admin: Long = 0, action: String = "", target: String = ""): List<AuditLine> {
        val names = store.people()
        return store.auditLog(n.coerceIn(1, AUDIT_PAGE_MAX), offset.coerceAtLeast(0), admin, action, target)
            .map { AuditLine(it.at, it.admin, names[it.admin].orEmpty(), it.action, it.target) }
    }

    private fun adminOverview(c: Call) {
        admin(user(c))
        val o = overview(c.query["days"]?.toIntOrNull() ?: 30)
        c.json(200, linkedMapOf(
            "days" to o.days.map { java.time.LocalDate.ofEpochDay(it).toString() }, "series" to o.series, "pages" to o.pages,
            "referrers" to o.referrers.map { mapOf("host" to it.first, "count" to it.second) },
            "appVersions" to o.appVersions.map { mapOf("version" to it.first, "count" to it.second) },
            "totals" to o.totals, "waiting" to o.waiting, "server" to o.server,
            "popular" to o.popular.map { (l, n) -> adminLibraryJson(l) + ("downloads7" to n) },
            "newest" to o.newest.map(::adminLibraryJson),
            "authors" to o.authors.map { mapOf("user" to it.userId, "login" to it.login, "libraries" to it.libraries, "downloads" to it.downloads, "followers" to it.followers) },
            "site" to o.site?.let { v ->
                linkedMapOf(
                    "series" to v.series,
                    "sections" to v.sections.map { mapOf("section" to it.first, "count" to it.second) },
                    "referrers" to v.referrers.map { mapOf("host" to it.first, "count" to it.second) },
                    "updatedAt" to v.updatedAt,
                )
            },
        ))
    }

    private fun adminSearch(c: Call) {
        admin(user(c))
        val f = search(c.query["q"].orEmpty())
        c.json(200, mapOf(
            "people" to f.people.map { mapOf("user" to it.userId, "login" to it.login, "name" to it.name, "libraries" to it.libraries, "banned" to it.banned) },
            "libraries" to f.libraries.map(::adminLibraryJson),
        ))
    }

    private fun adminPerson(c: Call, id: String) {
        admin(user(c))
        val p = id.toLongOrNull()?.let(::person) ?: throw Rejected("not_found", 404)
        c.json(200, linkedMapOf(
            "user" to p.userId, "login" to p.login, "admin" to p.admin,
            "profile" to p.profile?.let { f ->
                linkedMapOf("name" to f.name, "bio" to f.bio, "contacts" to f.contacts.map { mapOf("kind" to it.kind, "label" to it.label, "value" to it.value) },
                    "support" to f.support.map { mapOf("kind" to it.kind, "label" to it.label, "value" to it.value) },
                    "avatar" to avatarFileUrl(f.picture), "avatarChoice" to f.avatar, "avatarLocked" to f.avatarLocked, "avatarHidden" to f.avatarHidden,
                    "textHidden" to f.nameHidden, "textRemovedBy" to f.removedBy.ifEmpty { null }, "deleteAt" to f.deleteAt)
            },
            "libraries" to p.libraries.map(::adminLibraryJson),
            "decisions" to p.decisions.map { decisionJson(it, full = true) }, "banned" to p.banned?.id,
            "reportsAbout" to p.reportsAbout.map(::adminReportJson),
            "reportsBy" to p.reportsBy.map { adminReportJson(it) + ("counts" to it.counts) },
            "risk" to mapOf("score" to p.risk.score, "reasons" to p.risk.reasons.map { mapOf("key" to it.first, "count" to it.second) }),
            "incidents" to p.incidents.map { mapOf("kind" to it.kind, "at" to it.at) },
            "sessions" to p.sessions, "lastSignIn" to p.lastSignIn, "seasoned" to p.seasoned, "hosting" to p.hosting,
            "liked" to p.liked, "kept" to p.kept, "following" to p.following, "followers" to p.followers,
            "likesReceived" to p.likesReceived, "downloads" to p.downloads,
        ))
    }

    private fun adminLibrary(c: Call, id: String) {
        admin(user(c))
        val f = libraryFile(id) ?: throw Rejected("not_found", 404)
        c.json(200, Store.libraryJson(f.lib) + linkedMapOf(
            "state" to f.state, "ownerName" to f.ownerName, "cover" to f.lib.previews.firstOrNull()?.let { config.publicUrl + "files/$it" },
            "url" to config.publicUrl + "files/${f.lib.sha256}.zip",
            "reports" to f.reports.map(::adminReportJson), "decisions" to f.decisions.map { decisionJson(it, full = true) },
            "likes" to f.likes, "kept" to f.kept, "downloads" to f.downloads, "downloads7" to f.downloads7, "downloads30" to f.downloads30,
            "repo" to f.repo?.let { mapOf("repo" to it.repo, "tag" to it.tag, "checked" to it.checked, "error" to it.error.ifEmpty { null }) },
            "sameContent" to f.sameContent.map(::adminLibraryJson),
            "risk" to mapOf("score" to f.risk.score, "reasons" to f.risk.reasons.map { mapOf("key" to it.first, "count" to it.second) }),
        ))
    }

    private fun adminAudit(c: Call) {
        admin(user(c))
        val n = (c.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, AUDIT_PAGE_MAX)
        val offset = (c.query["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val lines = auditLines(n, offset, c.query["admin"]?.toLongOrNull() ?: 0L, c.query["action"].orEmpty(), c.query["target"].orEmpty())
        c.json(200, linkedMapOf(
            "entries" to lines.map { mapOf("at" to it.at, "admin" to it.admin, "login" to it.adminLogin, "action" to it.action, "target" to it.target) },
            // (Older entries, if a whole page came: asked for with offset=<next>.)
            "next" to (offset + n).takeIf { lines.size == n },
        ))
    }

    /** The zips kept of deleted libraries ([KeptCopy]), newest first, with when each goes. */
    private fun adminKept(c: Call) {
        admin(user(c))
        c.json(200, mapOf("kept" to store.keptCopies().map {
            linkedMapOf("sha256" to it.sha, "library" to it.library, "name" to it.name, "ownerId" to it.ownerId, "why" to it.why,
                "at" to it.at, "until" to it.at + KEPT_MS, "size" to it.size, "url" to config.publicUrl + "api/v1/admin/kept/${it.sha}.zip")
        }))
    }

    /** One kept zip (`<sha256>.zip`), for admins only, never cached. */
    private fun adminKeptFile(c: Call, name: String) {
        val s = admin(user(c))
        val f = name.removeSuffix(".zip").takeIf { name.endsWith(".zip") && SHA.matches(it) }?.let(store::keptFile) ?: return c.error(404, "not_found")
        audited(s, "kept:download", name.removeSuffix(".zip"))
        c.ex.responseHeaders.add("Cache-Control", "no-store")
        c.ex.responseHeaders.add("Content-Disposition", "attachment")
        c.sendFile("application/zip", f)
    }

    /** A library in admins' lists: enough to tell it apart and open its file. */
    private fun adminLibraryJson(l: Library): Map<String, Any?> = linkedMapOf(
        "id" to l.id, "name" to l.name, "owner" to l.owner, "ownerId" to l.ownerId, "author" to l.author, "version" to l.version,
        "mono" to l.mono, "color" to l.color, "size" to l.size, "created" to l.created, "updated" to l.updated,
        "hidden" to l.hidden, "private" to l.private, "takenDown" to (store.libraryBan(l.id) != null),
        "cover" to l.previews.firstOrNull()?.let { config.publicUrl + "files/$it" },
    )

    /** A report for an admin: what it is about ([Report.library]), why, when; never who sent it. */
    private fun adminReportJson(r: Report): Map<String, Any?> =
        linkedMapOf("about" to r.library, "reason" to r.reason, "note" to r.note, "at" to r.at, "subject" to r.subject.ifEmpty { null })

    /** An admin lifts user [userId]'s ban: the decision is reversed, [note] its answer. */
    private fun unbanUser(userId: Long, note: String) {
        val d = store.decisionsOf(userId).lastOrNull { it.kind == "account" && it.standing && it.gone == 0L } ?: throw Rejected("not_banned", 409)
        decide(d.id, "overturn", note)
    }

    // ---- likes, favourites, ways to support ------------------------------------------------------------------------

    /** A library others can see (likes and favourites only go to those). */
    private fun visible(id: String): Library = store.get(id)?.takeIf(::listed) ?: throw Rejected("not_found", 404)

    private fun like(c: Call, id: String, on: Boolean) {
        c.json(200, mapOf("likes" to setLike(user(c), id, on), "liked" to on))
    }

    private fun setLike(s: Session, id: String, on: Boolean): Int {
        active(s)
        limiter.check("like:" + s.userId, 600, 86_400_000)
        val l = visible(id)
        // (Liking one's own library would only inflate its count.)
        if (on && l.ownerId == s.userId) throw Rejected("own_library", 403)
        if (on) stats.add("like")
        return store.setLike(id, s.userId, on)
    }

    private fun favorite(c: Call, id: String, on: Boolean) {
        setFavorite(user(c), id, on)
        c.json(200, mapOf("favorite" to on))
    }

    private fun setFavorite(s: Session, id: String, on: Boolean) {
        active(s)
        limiter.check("favorite:" + s.userId, 600, 86_400_000)
        if (on) visible(id)
        if (on) stats.add("keep")
        store.setFavorite(id, s.userId, on)
    }

    /**
     * Changes what the user set about themselves; each key only when sent. `{"name": "…"}`: the name shown for them
     * (one line, at most [NAME_MAX]; empty: their GitHub user name). `{"support": [{"kind", "label", "value"}, …]}`: how
     * people can support them, shown with their libraries in that order (an empty list: none); a code's value is the id
     * [supportCode] gave its picture. Apps before support entries send `{"tip": "https://…"}`: their one page (empty:
     * none), the user's other entries kept.
     */
    private fun profile(c: Call) {
        val s = active(user(c))
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        val p = updateProfile(s, o)
        c.json(200, linkedMapOf<String, Any?>("name" to p.name, "bio" to p.bio, "contacts" to p.contacts.map(::contactJson), "support" to emptyList<Any>()).apply {
            putSupport(this, p.support)
            putAll(avatarJson(p))
        })
    }

    /** [profile]'s change, from the API's JSON or the web's form ([o]: the keys sent); the profile as it is now. */
    private fun updateProfile(s: Session, o: Map<String, Any?>): Profile {
        limiter.check("profile:" + s.userId, 200, 86_400_000)
        // (Checked and changed on the profile as it is at this moment: a picture fetched meanwhile is not written over.)
        return changeProfile(s.userId, s.login) { p -> changedProfile(s, p, o) } ?: throw Rejected("not_found", 404)
    }

    private fun changedProfile(s: Session, p: Profile, o: Map<String, Any?>): Profile {
        val name = if (o.containsKey("name")) Safe.text(o.str("name"), NAME_MAX) else p.name
        val support = if (o.containsKey("support")) {
            val list = o.list("support")
            if (list.size > Support.MAX_ENTRIES) throw Rejected("too_many")
            list.map { supportEntry(it.asObject() ?: throw Rejected("bad_request")) }
        } else if (!o.containsKey("tip")) {
            p.support
        } else {
            val raw = o.str("tip").trim()
            val page = if (raw.isEmpty()) null else Safe.https(raw)?.takeIf { it.length <= LINK_MAX } ?: throw Rejected("bad_link")
            p.support.filter { it.kind != "page" } + listOfNotNull(page?.let { SupportEntry("page", Store.pageLabel(it), it) })
        }
        if (support.count { it.kind == "code" } > Support.MAX_CODES) throw Rejected("too_many")
        // (A few lines; each a line of its own, no more than [BIO_LINES].)
        val bio = if (o.containsKey("bio")) Safe.text(o.str("bio"), BIO_MAX, multiline = true).trim().lines().take(BIO_LINES).joinToString("\n") else p.bio
        val contacts = if (o.containsKey("contacts")) {
            val list = o.list("contacts")
            if (list.size > CONTACTS_MAX) throw Rejected("too_many")
            val was = p.contacts.toMutableList()
            list.map { contact(it.asObject() ?: throw Rejected("bad_request"), was) }.distinctBy { it.kind to it.value.lowercase() }
        } else p.contacts
        // (Their picture: their GitHub one, the one they uploaded (while it is there), or none.)
        val avatar = if (!o.containsKey("avatar")) p.avatar else when (o.str("avatar")) {
            "github" -> ""
            "custom" -> if (p.customAvatar.isEmpty()) throw Rejected("bad_request") else "custom"
            "none" -> "none"
            else -> throw Rejected("bad_request")
        }
        // (The text reported or removed, changed: shown again, unless enough people reported the new one too
        // ([changeProfile]). Unchanged, it stays as it was.)
        val next = p.copy(login = s.login, support = support, name = name, bio = bio, contacts = contacts, avatar = avatar)
        return next.copy(removedBy = if (next.text == p.text) p.removedBy else "")
    }

    /**
     * A way to reach the user as they gave it, checked as the app checks it (Contacts). [FROM_LINE] (the web's form, one
     * line each): a contact the profile [was] has, by how it is shown or its value, stays as it is; else what the line is.
     * Each is taken from [was] once: two that look the same (one name on Telegram and X) both stay.
     */
    private fun contact(m: Map<String, Any?>, was: MutableList<Contact>): Contact {
        if (m[FROM_LINE] == true) {
            val line = m.str("value").trim()
            val i = was.indexOfFirst { it.entry?.shown.equals(line, ignoreCase = true) }.takeIf { it >= 0 }
                ?: was.indexOfFirst { it.entry?.value.equals(line, ignoreCase = true) }
            if (i >= 0) return was.removeAt(i)
            val e = Contacts.guess(line) ?: throw Rejected("bad_contact")
            return Contact(e.kind.id, e.label, e.value)
        }
        val e = Contacts.entry(m.str("kind"), m.str("label"), m.str("value"))
            ?: throw Rejected(when (m.str("kind")) { "email" -> "bad_email"; "link" -> "bad_link"; else -> "bad_contact" })
        return Contact(e.kind.id, e.label, e.value)
    }

    private fun contactJson(c: Contact) = linkedMapOf("kind" to c.kind, "label" to c.label, "value" to c.value)

    /** The profile others may see: not while its text is hidden or removed, nor while the account is being deleted. */
    private fun shownProfile(userId: Long): Profile? = store.profile(userId)?.takeIf { userId != 0L && !it.textHidden && it.deleteAt == 0L }

    // ---- authors: lists, pages, following ---------------------------------------------------------------------------

    /** An author as lists show them: their public libraries and what they add up to. */
    private class AuthorStats(
        val userId: Long, val login: String, val name: String, val github: Boolean, val libraries: List<Library>,
        val likes: Int, val downloads: Long, val week: Int, val followers: Int, val updated: Long,
    )

    /** Everyone with public libraries (worked out again after a change, or on a new day). */
    private fun authorStats(): List<AuthorStats> {
        val key = "${store.version}:${store.followsVersion}:${System.currentTimeMillis() / 86_400_000}"
        authorCache?.takeIf { it.first == key }?.let { return it.second }
        // (Worked out by one request at a time, as the catalog is made.)
        return synchronized(catalogLock) { authorCache?.takeIf { it.first == key }?.second ?: countAuthors().also { authorCache = key to it } }
    }

    private fun countAuthors(): List<AuthorStats> {
        val followers = store.followerCounts()
        val week = System.currentTimeMillis() / 86_400_000 - 6
        return store.all().filter(::listed).groupBy { if (it.ownerId != 0L) "id:${it.ownerId}" else "login:" + it.owner.lowercase() }.values.map { libs ->
            val first = libs.maxBy { it.updated }
            AuthorStats(first.ownerId, first.owner, store.nameFor(first), first.ownerId > 0, libs.sortedByDescending { it.updated },
                libs.sumOf { store.likeCount(it.id) }, libs.sumOf { store.downloadCount(it.id) }, libs.sumOf { store.downloadsSince(it.id, week) },
                if (first.ownerId != 0L) followers[first.ownerId] ?: 0 else 0, first.updated)
        }
    }

    /** The authors whose name or user name holds every word of [q] (all of them for none). */
    private fun findAuthors(q: String): List<AuthorStats> {
        val terms = moe.shiomi.hometint.format.Search.terms(q.take(moe.shiomi.hometint.format.Search.MAX_QUERY))
        val all = authorStats()
        if (terms.isEmpty()) return all
        return all.filter { moe.shiomi.hometint.format.Search.matches(terms, moe.shiomi.hometint.format.Search.haystack(listOf(it.login, "@" + it.login, it.name))) }
    }

    /** "popular": downloads this week, then likes; "new": latest update; the others by their count. */
    private fun sortAuthors(list: List<AuthorStats>, sort: String): List<AuthorStats> = when (sort) {
        "likes" -> list.sortedWith(compareByDescending<AuthorStats> { it.likes }.thenByDescending { it.downloads })
        "downloads" -> list.sortedWith(compareByDescending<AuthorStats> { it.downloads }.thenByDescending { it.likes })
        "followers" -> list.sortedWith(compareByDescending<AuthorStats> { it.followers }.thenByDescending { it.likes })
        "libraries" -> list.sortedWith(compareByDescending<AuthorStats> { it.libraries.size }.thenByDescending { it.updated })
        "new" -> list.sortedByDescending { it.updated }
        else -> list.sortedWith(compareByDescending<AuthorStats> { it.week }.thenByDescending { it.likes }.thenByDescending { it.downloads })
    }

    private fun authorJson(a: AuthorStats): MutableMap<String, Any?> {
        val newest = a.libraries.first()
        return linkedMapOf<String, Any?>(
            "login" to a.login, "name" to a.name.ifEmpty { null }, "avatar" to shownAvatar(store.profile(a.userId)), "github" to a.github, "libraries" to a.libraries.size,
            "likes" to a.likes, "downloads" to a.downloads, "week" to a.week, "followers" to a.followers, "updated" to a.updated,
            "cover" to newest.previews.firstOrNull()?.let { config.publicUrl + "files/$it" }, "coverKind" to newest.previews.firstOrNull()?.let { newest.kind(0) },
        ).apply { role(a.userId, a.login)?.let { put("role", it) } }
    }

    /** `?q=&sort=&offset=&limit=`: authors with public libraries, found and ranked. */
    private fun authors(c: Call) {
        limiter.check("authors:" + c.client, 600, 60_000)
        val sort = c.query["sort"]?.takeIf { it in AUTHOR_SORTS } ?: "popular"
        val offset = c.query["offset"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0
        val limit = c.query["limit"]?.toIntOrNull()?.coerceIn(1, AUTHORS_PAGE) ?: AUTHORS_PAGE
        val list = sortAuthors(findAuthors(c.query["q"].orEmpty()), sort)
        c.json(200, mapOf("total" to list.size, "authors" to list.drop(offset).take(limit).map(::authorJson)))
    }

    /** One author: what lists say, and their bio, contacts, ways to support them, libraries; whether the asker follows them. */
    private fun author(c: Call, login: String) {
        limiter.check("authors:" + c.client, 600, 60_000)
        if (!LOGIN.matches(login)) return c.error(404, "not_found")
        val a = authorStats().firstOrNull { it.login.equals(login, ignoreCase = true) } ?: return c.error(404, "not_found")
        val viewer = c.bearer()?.let(store::session)
        val shown = shownProfile(a.userId)
        val p = store.profile(a.userId)
        c.json(200, authorJson(a).apply {
            put("bio", shown?.bio.orEmpty())
            put("contacts", shown?.contacts.orEmpty().map(::contactJson))
            put("following", viewer != null && a.userId != 0L && a.userId in store.following(viewer.userId))
            // (Something of theirs to report: a name, bio or contacts, shown now.)
            put("reportable", p != null && p.text.isNotEmpty() && !p.textHidden)
            put("joined", a.libraries.minOf { it.created })
            put("entries", a.libraries.map { entry(it) })
            putSupport(this, store.supportFor(a.libraries.first()))
        })
    }

    private fun follow(c: Call, login: String, on: Boolean) {
        val s = user(c)
        val n = setFollow(s, login, on)
        c.json(200, mapOf("followers" to n, "following" to on))
    }

    /** Follows ([on]) author [login], or stops; how many follow them now. */
    private fun setFollow(s: Session, login: String, on: Boolean): Int {
        active(s)
        limiter.check("follow:" + s.userId, 300, 86_400_000)
        if (!LOGIN.matches(login)) throw Rejected("not_found", 404)
        val already = store.following(s.userId)
        if (!on) {
            // (Stopping: everyone followed who goes by that name now, whoever had it before.)
            val names = store.logins()
            val ids = already.filter { names[it].equals(login, ignoreCase = true) }
            if (ids.isEmpty()) throw Rejected("not_found", 404)
            var n = 0
            for (id in ids) n = store.setFollow(s.userId, id, false)
            return n
        }
        // (Following needs someone with public libraries.)
        val id = authorStats().firstOrNull { it.userId != 0L && it.login.equals(login, ignoreCase = true) }?.userId ?: throw Rejected("not_found", 404)
        if (id == s.userId) throw Rejected("own_profile", 403)
        if (id !in already && already.size >= FOLLOW_MAX) throw Rejected("too_many")
        stats.add("follow")
        return store.setFollow(s.userId, id, true)
    }

    // ---- libraries kept in GitHub repositories ([GithubReleases]) ---------------------------------------------------

    private fun repoJson(r: RepoLink) = linkedMapOf<String, Any?>("name" to r.repo, "tag" to r.tag, "checked" to r.checked).apply {
        if (r.error.isNotEmpty()) put("error", r.error)
    }

    /** Calls to GitHub this hour, in all: the OAuth app's limit is shared by every linked library and every sign-in. */
    private fun githubCall(background: Boolean = false): Boolean {
        val ok = limiter.allows("github", GITHUB_PER_HOUR, 3_600_000)
        if (!ok && !background) throw Rejected("github_unavailable", 502)
        return ok
    }

    /** Repository [name] for [s] to link (to [library], or a new one): theirs by GitHub user number, public, linked to nothing else. */
    private fun ownRepo(s: Session, name: String, library: String?): GithubReleases.Repo {
        if (s.userId <= 0) throw Rejected("not_owner", 403)
        val full = GithubReleases.parse(name) ?: throw Rejected("repo_not_found", 404)
        githubCall()
        val repo = releases.repo(full)
        if (repo.ownerId != s.userId) throw Rejected("repo_not_yours", 403)
        if (repo.private) throw Rejected("repo_private", 403)
        if (store.repoLinks().any { it.repoId == repo.id && it.library != library }) throw Rejected("repo_linked", 409)
        return repo
    }

    /**
     * The signed-in user's own public repositories on GitHub, to choose one to link (as GitHub shows them to anyone: no
     * permission of theirs is asked for), last pushed first; the library each linked one feeds.
     */
    private fun myRepos(c: Call) {
        val s = active(user(c))
        if (s.userId <= 0) throw Rejected("not_owner", 403)
        limiter.check("repos:" + s.userId, 60, 3_600_000)
        githubCall()
        val linked = store.repoLinks().associateBy { it.repoId }
        // (By number too: a user name given up and taken by someone else lists the other person's repositories.)
        val list = releases.reposOf(s.login).filter { it.ownerId == s.userId && !it.private }
        c.json(200, mapOf("repos" to list.map { r ->
            linkedMapOf<String, Any?>("name" to r.name, "pushed" to r.pushed, "fork" to r.fork).apply {
                linked[r.id]?.let { put("library", it.library) }
            }
        }))
    }

    /** `{"repo": "owner/name", "private": false}`: a new library from the repository's latest release, kept up to date from it. */
    private fun repoPublish(c: Call) {
        val s = active(user(c))
        limiter.check("repo:" + s.userId, 20, 86_400_000)
        val o = Json.obj(c.body(1024)) ?: throw Rejected("bad_request")
        val repo = ownRepo(s, o.str("repo"), null)
        val (link, lib) = takeRelease(s, RepoLink("", s.userId, repo.id, repo.name, since = System.currentTimeMillis()), null, o["private"] == true, useEtag = false)
        lib ?: throw Rejected("no_release", 404)
        store.putRepoLink(link.copy(library = lib.id))
        c.json(201, mapOf("library" to entry(store.get(lib.id) ?: lib, withState = true)))
    }

    /** `{"repo": "owner/name"}`: library [id] from now on comes from that repository (its latest release taken at once). */
    private fun repoLink(c: Call, id: String) {
        val s = user(c)
        val o = Json.obj(c.body(1024)) ?: throw Rejected("bad_request")
        val lib = linkRepo(s, id, o.str("repo"))
        c.json(200, mapOf("library" to entry(lib, withState = true)))
    }

    private fun linkRepo(s: Session, id: String, name: String): Library {
        active(s)
        limiter.check("repo:" + s.userId, 20, 86_400_000)
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        if (store.libraryBan(id) != null) throw Rejected("taken_down", 403)
        val repo = ownRepo(s, name, id)
        val (link, _) = takeRelease(s, RepoLink(id, s.userId, repo.id, repo.name, since = System.currentTimeMillis()), l, l.private, useEtag = false)
        store.putRepoLink(link.copy(library = id))
        return store.get(id) ?: throw Rejected("not_found", 404)
    }

    private fun repoUnlink(c: Call, id: String) {
        unlinkRepo(user(c), id)
        c.send(204, null, ByteArray(0))
    }

    private fun unlinkRepo(s: Session, id: String) {
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        store.removeRepoLink(id)
    }

    /** Asks the repository for a new release now; `{"library": …, "updated": true}` when one was taken. */
    private fun repoSync(c: Call, id: String) {
        val s = user(c)
        val updated = syncRepo(s, id)
        c.json(200, mapOf("library" to entry(store.get(id) ?: throw Rejected("not_found", 404), withState = true), "updated" to updated))
    }

    private fun syncRepo(s: Session, id: String): Boolean {
        active(s)
        limiter.check("repo-sync:" + s.userId, 30, 86_400_000)
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        if (store.libraryBan(id) != null) throw Rejected("taken_down", 403)
        val link = store.repoLink(id) ?: throw Rejected("not_found", 404)
        githubCall()
        // (Asked again by its owner, a failed release is fetched and tried again.)
        val (next, lib, err) = refresh(if (link.failedRelease == 0L) link else link.copy(failedRelease = 0, failedAsset = 0, etag = ""), l)
        store.replaceRepoLink(link, next)
        if (err != null) throw err
        return lib != null
    }

    /**
     * Repository [link] of library [l] asked for a new release: still its owner's and public (a repository given away
     * or made private is unlinked), then [takeRelease]. The link as it is now, the library when a release was taken,
     * and why it failed.
     */
    private fun refresh(link: RepoLink, l: Library): Triple<RepoLink, Library?, Rejected?> {
        val now = System.currentTimeMillis()
        return try {
            val repo = releases.repo(link.repoId)
            if (repo.ownerId != link.userId || l.ownerId != link.userId || repo.private) {
                store.removeRepoLink(l.id)
                throw Rejected(if (repo.private) "repo_private" else "repo_not_yours", 403)
            }
            val (next, lib) = takeRelease(Session("", l.owner, l.ownerId, 0), link.copy(repo = repo.name), l, null, useEtag = true)
            Triple(next.copy(library = l.id), lib, null)
        } catch (e: ReleaseFailed) {
            Triple(link.copy(checked = now, error = e.code, etag = e.etag, failedRelease = e.release, failedAsset = e.asset), null, e)
        } catch (e: Rejected) {
            Triple(link.copy(checked = now, error = e.code), null, e)
        } catch (e: Exception) {
            Triple(link.copy(checked = now, error = "github_unavailable"), null, Rejected("github_unavailable", 502))
        }
    }

    /** A release fetched and refused ([code]): remembered, so it is not fetched again until the repository has another. */
    private class ReleaseFailed(code: String, status: Int, val release: Long, val asset: Long, val etag: String) : Rejected(code, status)

    /**
     * Takes repository [link]'s latest release into library [replace] (a new library when null), fetched and checked as
     * an upload is, counted among the day's uploads. The link as it is now, and the library when a release was taken
     * (null: nothing new). [private]: as for [place]. With [useEtag], an unchanged release costs GitHub nothing.
     */
    private fun takeRelease(owner: Session, link: RepoLink, replace: Library?, private: Boolean?, useEtag: Boolean): Pair<RepoLink, Library?> {
        val now = System.currentTimeMillis()
        // (Unchanged since last asked: as it was, a failure too.)
        val (release, etag) = releases.latest(link.repoId, if (useEtag) link.etag else "") ?: return link.copy(checked = now) to null
        if (replace != null && release.id == link.release && release.asset != null && release.asset.id == link.asset) {
            return link.copy(etag = etag, checked = now, error = "") to null
        }
        // (The release that failed last time, unchanged: not fetched again.)
        if (release.id == link.failedRelease && release.asset != null && release.asset.id == link.failedAsset) return link.copy(etag = etag, checked = now) to null
        val asset = release.asset ?: throw ReleaseFailed("no_library_asset", 404, release.id, 0, etag)
        if ((store.profile(owner.userId)?.deleteAt ?: 0L) > 0) throw Rejected("account_deleting", 409)
        val key = owner.userId.toString()
        if (!takeUpload(key, now - 86_400_000L, config.uploadsPerDay, now)) throw Rejected("rate_limited", 429)
        if (!uploading.add(owner.userId)) {
            giveUpload(key, now)
            throw Rejected("rate_limited", 429)
        }
        val tmp = File.createTempFile("repo", ".zip", store.files)
        try {
            if (store.files.usableSpace < MIN_FREE_BYTES) throw Rejected("server_full", 507)
            val (sha, size) = releases.download(link.repoId, asset, tmp)
            val (_, lib) = place(owner, tmp, sha, size, replace, private)
            // (The release is another library of theirs, byte for byte: not this one's.)
            if (replace != null && lib.id != replace.id) throw Rejected("duplicate", 409)
            return link.copy(library = lib.id, release = release.id, asset = asset.id, tag = release.tag, etag = etag, checked = now, error = "") to lib
        } catch (e: Throwable) {
            giveUpload(key, now)
            if (e is Rejected && e.code == "unsafe_paths") store.addIncident(owner.userId, "unsafe")
            // (Refused for what the release holds: remembered with it. Not reached, busy, limits: asked again later.)
            if (e is Rejected && e.code !in setOf("github_unavailable", "rate_limited", "busy", "server_full", "account_deleting", "quota")) {
                throw ReleaseFailed(e.code, e.status, release.id, asset.id, etag)
            }
            throw e
        } finally {
            uploading.remove(owner.userId)
            tmp.delete()
        }
    }

    /**
     * Every linked library whose time came ([REPO_EVERY_MS]): still its owner's public repository, its latest release
     * taken if new. Not for libraries taken down, accounts banned or leaving. Why a try failed is kept for the owner.
     */
    private fun syncRepos(now: Long = System.currentTimeMillis()) {
        for (link in store.repoLinks()) {
            if (now - link.checked < REPO_EVERY_MS) continue
            val l = store.get(link.library) ?: continue
            if (store.libraryBan(l.id) != null || store.banned(l.ownerId) || (store.profile(l.ownerId)?.deleteAt ?: 0L) > 0) continue
            // (Two calls each: while the hour's share of GitHub is used up, the rest wait for the next round.)
            if (!githubCall(background = true)) return
            store.replaceRepoLink(link, refresh(link, l).first)
        }
    }

    private fun supportEntry(m: Map<String, Any?>): SupportEntry {
        val kind = Support.Kind.of(m.str("kind")) ?: throw Rejected("bad_request")
        val label = Support.label(m.str("label")).ifEmpty { throw Rejected("bad_request") }
        val value = when (kind) {
            Support.Kind.CODE -> m.str("value").takeIf { SHA.matches(it) && File(store.files, "code-$it.png").isFile } ?: throw Rejected("bad_image")
            Support.Kind.ADDRESS -> Support.address(m.str("value")) ?: throw Rejected("bad_address")
            Support.Kind.PAGE -> Safe.https(m.str("value"))?.takeIf { it.length <= LINK_MAX } ?: throw Rejected("bad_link")
            Support.Kind.QR -> Support.qr(m.str("value")) ?: throw Rejected("bad_request")
        }
        return SupportEntry(kind.id, label, value)
    }

    /**
     * A payment code's picture, before it goes into the profile: a PNG of at most [Pictures.CODE_SIDE] px a side, drawn
     * again pixel by pixel as a PNG of the server's own (nothing else the file carried is kept) and stored by its
     * SHA-256, which is the id the profile names. Pictures no profile shows are deleted a day later ([pruneFiles]).
     */
    private fun supportCode(c: Call) {
        val s = active(user(c))
        limiter.check("code:" + s.userId, 30, 86_400_000)
        val png = Pictures.redraw(c.body(Pictures.CODE_BYTES_MAX), Pictures.CODE_SIDE) ?: throw Rejected("bad_image")
        val id = sha256(png)
        val f = File(store.files, "code-$id.png")
        if (!f.isFile) {
            val tmp = File.createTempFile("code", ".tmp", store.files)
            tmp.writeBytes(png)
            store.keep(tmp, f.name)
        } else {
            // (Not pruned as unused before the profile names it.)
            f.setLastModified(System.currentTimeMillis())
        }
        c.json(201, mapOf("id" to id, "url" to config.publicUrl + "files/${f.name}"))
    }

    // ---- people's pictures ------------------------------------------------------------------------------------------

    /**
     * Changes user [userId]'s profile as [change] says, atomically ([Store.changeProfile]: made for [login] when there is
     * none, none made when it is null). Another picture or text to show is hidden only if it is one enough people reported
     * already (going back to one hidden for reports doesn't show it again).
     */
    private fun changeProfile(userId: Long, login: String?, change: (Profile) -> Profile): Profile? = store.changeProfile(userId, login) { p ->
        val n = change(p)
        n.copy(
            avatarHidden = if (n.picture == p.picture) n.avatarHidden
                else n.picture.isNotEmpty() && store.reporters(Store.avatarKey(userId, n.picture)) >= config.hideAfterReports,
            nameHidden = if (n.text == p.text) n.nameHidden
                else n.text.isNotEmpty() && store.reporters("user:$userId", Store.subject(n.text)) >= config.hideAfterReports,
        )
    }

    private fun avatarFileUrl(sha: String): String? = sha.ifEmpty { null }?.let { config.publicUrl + "files/avatar-$it.png" }

    /**
     * The picture others see for profile [p], or null: none while an admin removed it, reports hide it, they chose none
     * (or have none) or their account is being deleted.
     */
    private fun shownAvatar(p: Profile?): String? =
        p?.takeIf { !it.avatarLocked && !it.avatarHidden && it.deleteAt == 0L }?.let { avatarFileUrl(it.picture) }

    private fun avatarChoice(p: Profile?): String = when (p?.avatar) {
        "custom" -> "custom"
        "none" -> "none"
        else -> "github"
    }

    /** What a user is told of their own picture (in "me", and in the answers to changing it). */
    private fun avatarJson(p: Profile?): Map<String, Any?> = linkedMapOf(
        "avatar" to shownAvatar(p), "avatarChoice" to avatarChoice(p),
        "githubAvatar" to avatarFileUrl(p?.githubAvatar.orEmpty()), "customAvatar" to avatarFileUrl(p?.customAvatar.orEmpty()),
        "avatarLocked" to (p?.avatarLocked == true), "avatarHidden" to (p?.avatarHidden == true),
    )

    /** Keeps [png] (a picture the server drew) as avatar-<SHA-256>.png; the hash. */
    private fun keepAvatar(png: ByteArray): String {
        val sha = sha256(png)
        val f = File(store.files, "avatar-$sha.png")
        if (!f.isFile) {
            val tmp = File.createTempFile("avatar", ".tmp", store.files)
            tmp.writeBytes(png)
            store.keep(tmp, f.name)
        } else {
            // (Not pruned as unused before the profile names it.)
            f.setLastModified(System.currentTimeMillis())
        }
        return sha
    }

    /**
     * Fetches user [userId]'s GitHub picture in the background when the copy kept (or the last try) is a day old: when they
     * sign in, and while they use the community (the app's "me", the pages signed in), never for someone who doesn't, nor
     * while their account is being deleted.
     */
    private fun refreshGithubAvatar(userId: Long, login: String, now: Long = System.currentTimeMillis()) {
        val p = store.profile(userId)
        if (userId <= 0 || (p?.deleteAt ?: 0L) > 0 || now - (p?.githubAvatarAt ?: 0L) < AVATAR_REFRESH_MS || !avatarQueue.add(userId)) return
        try {
            avatarFetcher.execute {
                try {
                    fetchGithubAvatar(userId, login)
                } finally {
                    avatarQueue.remove(userId)
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            avatarQueue.remove(userId)
        }
    }

    /** [refreshGithubAvatar]'s fetch: the picture kept and noted, or (not had) only the time of the try, tried a day later. */
    private fun fetchGithubAvatar(userId: Long, login: String) {
        val png = try {
            githubAvatars.fetch(userId)
        } catch (e: InterruptedException) {
            // (The server stopping: not a failed try.)
            return
        } catch (e: Exception) {
            null
        }
        if (Thread.currentThread().isInterrupted) return
        val sha = png?.let(::keepAvatar)
        val now = System.currentTimeMillis()
        changeProfile(userId, login) { if (sha != null) it.copy(githubAvatar = sha, githubAvatarAt = now) else it.copy(githubAvatarAt = now) }
    }

    /**
     * `POST /api/v1/me/avatar`: a picture of the user's own, a square PNG of 64..[AVATAR_UPLOAD_SIDE] px (the app crops and
     * scales it first), drawn again pixel by pixel ([Pictures.redraw]) and scaled to [Pictures.AVATAR_SIDE]; shown from now
     * on. Not while an admin's removal of their picture stands.
     */
    private fun avatarUpload(c: Call, s: Session = active(user(c))) {
        val was = store.profile(s.userId)
        if (was?.avatarLocked == true) throw Rejected("avatar_locked", 403)
        if ((was?.deleteAt ?: 0L) > 0) throw Rejected("account_deleting", 409)
        limiter.check("avatar:" + s.userId, AVATARS_PER_DAY, 86_400_000)
        val drawn = Pictures.redraw(c.body(Pictures.AVATAR_BYTES_MAX), AVATAR_UPLOAD_SIDE, square = true) ?: throw Rejected("bad_image")
        val sha = keepAvatar(Pictures.avatar(drawn) ?: throw Rejected("bad_image"))
        val p = changeProfile(s.userId, s.login) {
            if (it.avatarLocked) throw Rejected("avatar_locked", 403)
            it.copy(login = s.login, avatar = "custom", customAvatar = sha)
        }
        c.json(200, avatarJson(p))
    }

    /** `DELETE /api/v1/me/avatar`: the picture the user uploaded goes; their GitHub one is shown instead if it was chosen. */
    private fun avatarDelete(c: Call) {
        c.json(200, avatarJson(deleteOwnAvatar(user(c))))
    }

    private fun deleteOwnAvatar(s: Session): Profile? =
        changeProfile(s.userId, null) { it.copy(customAvatar = "", avatar = if (it.avatar == "custom") "" else it.avatar) }

    /**
     * An admin removes user [userId]'s picture: none is shown (nor can one be uploaded) until an admin allows it again; the
     * reports of their pictures are done. Removed from sight, not deleted: what they uploaded and chose stays (theirs to
     * see and delete; its file only for them and admins: [Store.heldBack]) and shows again when allowed.
     */
    private fun removeAvatar(userId: Long) {
        store.clearAvatarReports(userId)
        changeProfile(userId, store.logins()[userId]) { it.copy(avatarLocked = true, avatarHidden = false) } ?: throw Rejected("not_found", 404)
    }

    /** An admin found nothing wrong with user [userId]'s picture: shown again, the reports done (and overruled: [Store.dismissReports]). */
    private fun showAvatar(userId: Long) {
        store.dismissAvatarReports(userId)
        changeProfile(userId, null) { it.copy(avatarHidden = false) }
    }

    /** An admin lets user [userId] show a picture again. */
    private fun allowAvatar(userId: Long) {
        changeProfile(userId, null) { it.copy(avatarLocked = false) } ?: throw Rejected("not_found", 404)
    }

    // ---- the account: deletion, export (docs/PRIVACY.md) -----------------------------------------------------------

    /**
     * Deletes the account after [ServerConfig.deleteAfterDays] days: its libraries leave the catalog and its other
     * sessions end at once; this session stays so the app can take it back (restore), and signing in again does too.
     */
    private fun deleteAccount(c: Call) {
        c.json(200, mapOf("deleteAt" to scheduleDeletion(user(c))))
    }

    /** [deleteAccount] for session [s]: when the account goes. */
    private fun scheduleDeletion(s: Session): Long {
        val at = System.currentTimeMillis() + config.deleteAfterDays * 86_400_000L
        changeProfile(s.userId, s.login) { it.copy(login = s.login, deleteAt = at) }
        store.endSessionsOf(s.userId, keep = s.hash)
        return at
    }

    /** Deleting one's account on the web: asked on a page of its own first. */
    private fun webDeleteAccountAsk(c: Call) {
        val lang = webLang(c)
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/me")
        val viewer = webViewer(s)
        c.webHtml(200, web.page(lang, config.name, web.deleteAccountAsk(lang, viewer, config.deleteAfterDays), viewer, back = "/account"), lang.tag)
    }

    /** One's data on the web, as the app's export: a JSON file. */
    private fun webExport(c: Call) {
        val s = webSession(c) ?: return redirect(c, "sign-in?next=/me")
        limiter.check("export:" + s.userId, 10, 86_400_000)
        c.ex.responseHeaders.add("Content-Disposition", "attachment; filename=\"hometint-community-${s.login}.json\"")
        c.json(200, exportData(s))
    }

    private fun restoreAccount(c: Call) {
        val s = user(c)
        changeProfile(s.userId, null) { it.copy(deleteAt = 0) }
        c.send(204, null, ByteArray(0))
    }

    /** Everything the server keeps about the signed-in user, as JSON (no secrets: sessions only say when they end). */
    private fun export(c: Call) {
        val s = user(c)
        limiter.check("export:" + s.userId, 10, 86_400_000)
        c.ex.responseHeaders.add("Content-Disposition", "attachment; filename=\"hometint-community-${s.login}.json\"")
        c.json(200, exportData(s))
    }

    private fun exportData(s: Session): Map<String, Any?> {
        val p = store.profile(s.userId)
        return linkedMapOf(
            "server" to config.publicUrl,
            "exported" to System.currentTimeMillis(),
            "account" to linkedMapOf("login" to s.login, "githubUserId" to s.userId, "githubAccountAtLeast30Days" to s.seasoned,
                "signedInFromDataCentre" to s.hosting),
            "incidents" to store.incidentsOf(s.userId, 0).map { mapOf("kind" to it.kind, "at" to it.at) },
            "profile" to linkedMapOf("name" to p?.name.orEmpty(), "bio" to p?.bio.orEmpty(), "contacts" to p?.contacts.orEmpty().map(::contactJson),
                "support" to p?.support.orEmpty().map(::supportJson), "deleteAt" to (p?.deleteAt ?: 0L),
                "avatar" to avatarChoice(p), "githubAvatar" to avatarFileUrl(p?.githubAvatar.orEmpty()),
                "customAvatar" to avatarFileUrl(p?.customAvatar.orEmpty()), "avatarLocked" to (p?.avatarLocked == true)),
            "following" to store.logins().let { names -> store.following(s.userId).map { mapOf("githubUserId" to it, "login" to names[it]) } },
            "repositories" to store.repoLinks().filter { it.userId == s.userId }.map { mapOf("library" to it.library, "repository" to it.repo, "since" to it.since) },
            "libraries" to store.byOwnerId(s.userId, s.login).map { l -> entry(l, withState = true) + mapOf("created" to l.created) },
            "liked" to store.likedBy(s.userId),
            "favorites" to store.favoritesOf(s.userId),
            // (A wish or feedback they reported as an author: not which, so that nothing here can be matched with anyone's own export.)
            "reports" to store.reportsBy(s.userId, s.login).map { mapOf("library" to (if (it.library.startsWith("wish:") || it.library.startsWith("feedback:")) it.library.substringBefore(':') else it.library), "reason" to it.reason, "note" to it.note, "at" to it.at) },
            "sessions" to store.sessionsOf(s.userId).map { mapOf("created" to it.created, "expires" to it.expires, "current" to (it.hash == s.hash)) },
            "decisions" to store.decisionsOf(s.userId).map { decisionJson(it, full = true) },
            "reviews" to store.reviewsBy(s.userId).map {
                linkedMapOf("library" to it.library, "recommend" to it.up, "text" to it.text, "anonymous" to it.anonymous, "at" to it.at,
                    "edited" to it.edited, "version" to it.version, "hidden" to it.hidden, "removed" to it.removedBy.isNotEmpty(),
                    "reply" to it.reply.takeIf { _ -> it.replyShown })
            },
            // (Copies of the reviews they deleted, kept for a while: see the privacy policy.)
            "deletedReviews" to store.deletedReviews().filter { it.review.userId == s.userId }.map {
                linkedMapOf("library" to it.review.library, "recommend" to it.review.up, "text" to it.review.text, "at" to it.review.at, "deleted" to it.at)
            },
            // (Their answers to reviews of their libraries.)
            "replies" to store.reviewsOf(store.byOwnerId(s.userId, s.login).map { it.id }.toSet()).filter { it.reply.isNotEmpty() }.map {
                linkedMapOf("library" to it.library, "text" to it.reply, "at" to it.repliedAt, "edited" to it.replyEdited,
                    "hidden" to it.replyHidden, "removed" to it.replyRemovedBy.isNotEmpty())
            },
            "wishes" to store.wishesBy(s.userId).map {
                linkedMapOf("library" to it.library, "name" to it.name, "package" to it.app, "at" to it.at, "status" to it.state.status.ifEmpty { "waiting" },
                    "version" to it.state.version, "changed" to it.state.changed, "reason" to it.state.reason)
            },
            "feedback" to store.feedbackBy(s.userId).map {
                linkedMapOf("library" to it.library, "text" to it.text, "name" to it.name, "package" to it.app, "libraryVersion" to it.version, "at" to it.at,
                    "status" to it.state.status.ifEmpty { "open" }, "version" to it.state.version, "changed" to it.state.changed, "reason" to it.state.reason)
            },
            "adminAppointment" to store.appointment(s.userId)?.let { mapOf("invited" to it.invited, "accepted" to it.accepted) },
        )
    }

    // ---- the privacy page ------------------------------------------------------------------------------------------

    /**
     * docs/PRIVACY.md and its Chinese and Japanese versions, bundled with the server, as a page: one version (the
     * reader's language, or "?lang="), links to the others above it; this server's operator and contact filled in.
     */
    private fun privacy(c: Call) = docPage(c, POLICIES, "privacy", "community_privacy")

    /** One of the community's documents at [path] ([docs]: language -> resource and name), as [privacy] says. */
    private fun docPage(c: Call, docs: Map<String, Pair<String, String>>, path: String, titleKey: String) {
        c.ex.responseHeaders.add("Vary", "Accept-Language, Cookie")
        val language = chosenLang(c) ?: messages.pick(c.header("Accept-Language"))
        val pick = c.query["lang"]?.takeIf { it in docs } ?: when {
            language.startsWith("zh") && (language.contains("Hant") || language.substringAfter('-').uppercase() in setOf("TW", "HK", "MO")) -> "zh-Hant"
            language.startsWith("zh") -> "zh"
            language.startsWith("ja") -> "ja"
            else -> "en"
        }
        val text = Server::class.java.classLoader.getResourceAsStream(docs.getValue(pick).first)
            ?.use { String(it.readBytes(), Charsets.UTF_8) } ?: return c.error(404, "not_found")
        // (The repository's line of links to the other languages goes: the chips above the text stand for it.)
        val filled = text.lineSequence().filterNot { DOC_LANGS.matches(it) }.joinToString("\n")
            .replace("{operator}", config.operator.ifEmpty { "—" }).replace("{contact}", config.contact.ifEmpty { "—" })
            .replace("{server}", config.publicUrl).replace("{deleteDays}", config.deleteAfterDays.toString())
            .replace("{privateDays}", config.privateDays.toString()).replace("{appealDays}", (APPEAL_MS / 86_400_000).toString())
            .replace("{reviewChars}", REVIEW_MAX.toString())
        val others = docs.filterKeys { it != pick }.entries.joinToString("") { (tag, v) ->
            """<a class="chip" href="${esc(config.publicUrl)}$path?lang=$tag" lang="$tag" hreflang="$tag">${v.second}</a>"""
        }
        c.page(200, messages.text(language, titleKey), doc = true) { "<nav class=\"doc-langs\">$others</nav><div lang=\"$pick\">" + Markdown.toHtml(filled) + "</div>" }
    }

    private fun upload(c: Call, s: Session = user(c)) {
        active(s)
        limiter.check("upload:" + c.client, 60, 3_600_000)
        val replace = c.query["replace"]?.let { id -> store.get(id) ?: throw Rejected("not_found", 404) }
        // ("private=1": only the uploader sees it, for [ServerConfig.privateDays] in all ([withVisibility]); then it is
        // deleted. "private=0": everyone. Not said, a new version is seen by whoever sees the library: one only its
        // uploader sees never comes out because an app didn't know.)
        val private = c.query["private"]?.let { it == "1" } ?: if (replace != null) null else false
        if (replace != null && !owns(s, replace)) throw Rejected("not_owner", 403)
        // (A library taken down gets no new version while the decision stands: told before its body is read. Taken down
        // while it arrives, it is refused when it would be kept: [Store.replace].)
        if (replace != null && store.libraryBan(replace.id) != null) throw Rejected("taken_down", 403)
        // (An account being deleted uploads nothing: it would only stay out of sight.)
        if ((store.profile(s.userId)?.deleteAt ?: 0L) > 0) throw Rejected("account_deleting", 409)
        val day = System.currentTimeMillis() - 86_400_000L
        val key = s.userId.toString()
        // (The day's slot is taken before the body is read: uploads sent side by side can't pass the limit.)
        val stamp = System.currentTimeMillis()
        if (!takeUpload(key, day, if (s.hosting) maxOf(1, config.uploadsPerDay / 2) else config.uploadsPerDay, stamp)) {
            store.addIncident(s.userId, "rate")
            throw Rejected("rate_limited", 429)
        }
        var mine = false
        var receiving = false
        try {
            if (store.files.usableSpace < MIN_FREE_BYTES) throw Rejected("server_full", 507)
            mine = uploading.add(s.userId)
            if (!mine) throw Rejected("rate_limited", 429)
            receiving = receiveGate.tryAcquire()
            if (!receiving) throw Rejected("busy", 503)
            receive(c, s, replace, private)
        } catch (e: Throwable) {
            // (Refused or broken off, for whatever reason: it doesn't count for the day. One upload at a time per
            // user, so nothing else took the slot meanwhile; the hourly limit per address still holds.)
            giveUpload(key, stamp)
            if (e is Rejected && e.code == "unsafe_paths") store.addIncident(s.userId, "unsafe")
            throw e
        } finally {
            if (receiving) receiveGate.release()
            if (mine) uploading.remove(s.userId)
        }
    }

    /** One upload at a time per user, [UPLOADS_AT_ONCE] in all (each may hold a zip's directory in memory). */
    private val uploading: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val uploadGate = java.util.concurrent.Semaphore(UPLOADS_AT_ONCE)

    private fun receive(c: Call, s: Session, replace: Library?, private: Boolean?) {
        val declared = c.header("Content-Length")?.toLongOrNull()
        if (declared != null && declared > config.maxZipBytes) throw Rejected("too_large", 413)
        val tmp = File.createTempFile("upload", ".zip", store.files)
        try {
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            c.ex.requestBody.use { input ->
                tmp.outputStream().use { out ->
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
            }
            c.bodyRead = true
            val sha = md.digest().joinToString("") { "%02x".format(it) }
            val (status, lib) = place(s, tmp, sha, total, replace, private)
            // ("wishes": how many apps wished for this version may have brought; "feedback": how much feedback it may have dealt with: for its author to say.)
            c.json(status, mapOf("library" to entry(lib, withState = true), "wishes" to store.wishRows(lib.id).count { it.maybe != null && it.counted.isNotEmpty() },
                "feedback" to store.feedbackFor(lib.id).count { it.state.maybe != null }))
        } finally {
            tmp.delete()
        }
    }

    /**
     * Publishes zip [tmp] (received or fetched: SHA-256 [sha], [total] bytes) for [s]: the same zip again changes only
     * who sees it (as a new upload, or as a new version of the library holding it): [private], or as it is by then (null);
     * content taken down, over the quota or failing the checks is refused. Hidden from the start for an admin: content its
     * uploader withdrew while hidden, sent again, and anything from an uploader with a case open or just closed
     * ([Store.underReview]). The answer's status and the library.
     */
    private fun place(s: Session, tmp: File, sha: String, total: Long, replace: Library?, private: Boolean?): Pair<Int, Library> {
            val same = store.withSha(sha)
            same.firstOrNull { owns(s, it) }?.let { mine ->
                // (The uploader's other library holds this very zip: not made a version of this one, and nothing about
                // the other one changes.)
                if (replace != null && mine.id != replace.id) throw Rejected("duplicate", 409)
                // (The same zip again: only who sees it can have changed, on the library as it is at this moment.)
                if (private == false && store.get(mine.id)?.private == true) catalogHasRoom()
                val seen = if (private == null) store.get(mine.id) else changeVisibility(mine.id, private) { it.sha256 == sha }
                // (Deleted or replaced meanwhile: published anew below.)
                if (seen != null && seen.sha256 == sha) return 200 to seen
            }
            // (What an admin took down is not accepted again, from anyone, while the decision stands.)
            if (store.takenDown(sha)) {
                store.addIncident(s.userId, "reupload")
                throw Rejected("taken_down", 403)
            }
            // Someone else's library others can see holds it: it is in the catalog already. Someone else's private copy is
            // no reason to refuse: saying so would tell this uploader what another keeps to themselves, so it is taken
            // (the file is shared; only one of them may be public).
            if (same.any { !it.private && !owns(s, it) }) throw Rejected("duplicate", 409)
            if (if (replace == null) private != true else private == false && replace.private) catalogHasRoom()
            val used = store.byOwnerId(s.userId, s.login).filter { it.id != replace?.id }.sumOf { it.size }
            // (Copies kept of what was deleted or replaced count too, against a larger sum: sending and deleting the same
            // library over and over can't fill the disk for everyone.)
            if (used + total > config.quotaBytes || used + total + store.keptBytes(s.userId) > KEPT_QUOTAS * config.quotaBytes) throw Rejected("quota", 413)
            // (Checking holds a zip's directory in memory: a few at once. Taken only now, with the whole body here:
            // uploads arriving slowly can't keep others out.)
            if (!uploadGate.tryAcquire(20, java.util.concurrent.TimeUnit.SECONDS)) throw Rejected("busy", 503)
            val lib = try {
                publish(store, config, tmp, sha, total, s.login, s.userId, replace, private) { checked ->
                    // (The same icons in another zip are the same content: one byte changed, the info rewritten, files
                    // renamed or added.)
                    if (store.takenDown(sha, checked.print)) {
                        store.addIncident(s.userId, "reupload")
                        throw Rejected("taken_down", 403)
                    }
                    if (replace != null && private != true) catalogStillFits(replace, checked)
                    // (Deleted by its uploader while hidden and sent again: hidden again, for the admin it never reached.)
                    val again = store.wasWithdrawn(sha, checked.print)
                    if (again) store.addIncident(s.userId, "reupload")
                    // (While a case against the uploader is open, or one went against them lately, what they send waits for
                    // an admin: content changed past recognition is looked at too.)
                    again || store.underReview(s.userId, System.currentTimeMillis() - config.moderation.holdDays * 86_400_000L)
                }
            } finally {
                uploadGate.release()
            }
            stats.add(if (replace == null) "upload:new" else "upload:version")
            return 201 to lib
    }

    /**
     * `{"private": true}` makes the uploader's library [id] theirs alone (for what is left of its [ServerConfig.privateDays],
     * then it is deleted); false shows it in the catalog again (subject to the same checks as before: reports still hide it).
     */
    private fun visibility(c: Call, id: String) {
        val s = user(c)
        val o = Json.obj(c.body(256)) ?: throw Rejected("bad_request")
        val private = o["private"] as? Boolean ?: throw Rejected("bad_request")
        c.json(200, mapOf("library" to entry(setVisibility(s, id, private), withState = true)))
    }

    private fun setVisibility(s: Session, id: String, private: Boolean): Library {
        active(s)
        limiter.check("visibility:" + s.userId, 100, 86_400_000)
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        if (l.private && !private) catalogHasRoom()
        return changeVisibility(id, private) ?: throw Rejected("not_found", 404)
    }

    /**
     * Makes library [id] private ([private]: for what is left of its [ServerConfig.privateDays]) or public, in one step on the library
     * as it is at this moment ([still]: still the one meant; else it is left as it is): one deleted meanwhile doesn't come
     * back. Not public while someone else's copy of the same content is ("duplicate"), nor when the content was taken down
     * (a private copy of what an admin took down elsewhere stays private). The library as it is now, or null.
     */
    private fun changeVisibility(id: String, private: Boolean, still: (Library) -> Boolean = { true }): Library? {
        val now = System.currentTimeMillis()
        return store.update(id) { cur ->
            if (!still(cur) || cur.private == private) return@update cur
            if (!private && store.takenDown(cur.sha256, cur.print)) throw Rejected("taken_down", 403)
            if (!private && store.withSha(cur.sha256).any { it.id != id && !it.private }) throw Rejected("duplicate", 409)
            withVisibility(cur, cur, private, config.privateDays, now)
        }
    }

    /** Deletes the user's library; an admin's on someone else's takes it down, with `{"rule", "note"}` as "ban" takes them. */
    private fun delete(c: Call, id: String) {
        val s = user(c)
        val o = Json.obj(c.body(16 shl 10)) ?: emptyMap()
        deleteLibrary(s, id, o.str("rule"), o.str("note"))
        c.send(204, null, ByteArray(0))
    }

    /**
     * [s]'s library [id] deleted, for good. Someone else's, by an admin, is not deleted but taken down for [rule] ([note]:
     * what its uploader is told), as the admin action "ban" does: a decision they may appeal, reversed by an overturn.
     */
    private fun deleteLibrary(s: Session, id: String, rule: String, note: String) {
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) {
            if (!isAdmin(s)) throw Rejected(if (adminAccount(s)) "admin_reauth" else "not_owner", 403)
            mayModerate(s, l)
            audited(s, "library:ban", id)
            return banLibrary(id, rule, note)
        }
        store.remove(id)
    }

    private fun report(c: Call, id: String) {
        val s = active(user(c))
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        reportLibrary(s, id, o.str("reason"), o.str("note"))
        c.send(204, null, ByteArray(0))
    }

    private fun reportLibrary(s: Session, id: String, why: String, said: String) {
        active(s)
        limiter.check("report:" + s.userId, 30, 86_400_000)
        val l = store.get(id)?.takeIf { !it.private } ?: throw Rejected("not_found", 404)
        // (Owners delete instead.)
        if (owns(s, l)) throw Rejected("own_library", 403)
        val reason = why.takeIf { it in REASONS } ?: throw Rejected("bad_request")
        val note = Safe.text(said, Limits.DESCRIPTION_MAX, multiline = true)
        if (reason == "other" && note.isBlank()) throw Rejected("note_required", 400)
        stats.add("report")
        val count = store.report(Report(id, s.login, reason, note, System.currentTimeMillis(), s.userId, counts(s)), l.sha256)
        if (count >= config.hideAfterReports) store.update(id) { it.copy(hidden = true) }
    }

    /** Whether [s]'s reports count towards hiding by themselves: not from new GitHub accounts, nor from data centres. */
    private fun counts(s: Session) = s.seasoned && !s.hosting

    /**
     * Reports the display name of user [login] (someone with libraries in the catalog): enough reports that count hide
     * the name (their GitHub user name shows instead) until an admin looked at it.
     */
    private fun reportUser(c: Call, login: String) {
        val s = active(user(c))
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        reportName(s, login, o.str("reason"), o.str("note"))
        c.send(204, null, ByteArray(0))
    }

    /**
     * Reports what author [login] shows others: their profile's text, or their picture ([why] "avatar"). Only an author
     * (someone with libraries in the catalog, as the authors' list has them) and only what is shown now: anyone else, or
     * nothing shown, is the same 404, so a report can't tell whether someone signed in here, nor file reports against
     * people who show nothing.
     */
    private fun reportName(s: Session, login: String, why: String, said: String) {
        active(s)
        limiter.check("report:" + s.userId, 30, 86_400_000)
        val userId = authorStats().firstOrNull { it.userId != 0L && it.login.equals(login, ignoreCase = true) }?.userId ?: throw Rejected("not_found", 404)
        if (userId == s.userId) throw Rejected("own_library", 403)
        val reason = why.takeIf { it in USER_REPORT_REASONS } ?: throw Rejected("bad_request")
        val note = Safe.text(said, Limits.DESCRIPTION_MAX, multiline = true)
        if (reason == "other" && note.isBlank()) throw Rejected("note_required", 400)
        if (reason == "avatar") {
            // (The picture shown now, counted apart from any they show later.)
            val sha = store.profile(userId)?.takeIf { shownAvatar(it) != null }?.picture ?: throw Rejected("not_found", 404)
            stats.add("report")
            val count = store.report(Report(Store.avatarKey(userId, sha), s.login, reason, note, System.currentTimeMillis(), s.userId, counts(s), sha), sha)
            if (count >= config.hideAfterReports) store.hideAvatar(userId, sha)
            return
        }
        // (On the profile as it is now, in one step: a change made meanwhile is not written over.)
        val text = shownProfile(userId)?.text?.takeIf { it.isNotEmpty() } ?: throw Rejected("not_found", 404)
        stats.add("report")
        val count = store.report(Report("user:$userId", s.login, reason, note, System.currentTimeMillis(), s.userId, counts(s), Store.subject(text)), text)
        if (count >= config.hideAfterReports) store.hideName(userId, text)
    }

    /**
     * An admin removes user [userId]'s profile text (name, bio, contacts, ways to support) for [rule]: a decision they see
     * and may appeal. Removed from sight, not deleted: kept as they wrote it (theirs to see, and to delete), shown again
     * when the decision is reversed; they may write another, which shows.
     */
    private fun banName(userId: Long, rule: String, note: String) {
        if (rule !in NAME_REASONS) throw Rejected("bad_request")
        val p = store.profile(userId)
        val text = p?.text.orEmpty().ifEmpty { store.reports().lastOrNull { it.library == "user:$userId" }?.subject.orEmpty() }
        if (text.isEmpty()) throw Rejected("not_found", 404)
        // (What the decision names: the name, else the text's first line.)
        val name = p?.name.orEmpty().ifEmpty { text.lineSequence().first().take(NAME_MAX * 2) }
        val d = Decision(store.newId(), "name", userId, p?.login.orEmpty(), "", name, rule, said(rule, note), System.currentTimeMillis())
        store.addDecision(d)
        // (The text the admin read: written anew meanwhile, the new one is not what was decided on.)
        if (p != null) changeProfile(userId, null) { if (it.text == p.text) it.copy(removedBy = d.id, nameHidden = false) else it }
        store.clearReports("user:$userId")
    }

    /**
     * An admin found nothing wrong with user [userId]'s display name: shown again, its reports done (their reporters
     * can't hide that same text again by reporting it again).
     */
    private fun showName(userId: Long) {
        val p = changeProfile(userId, null) { it.copy(nameHidden = false) }
        store.dismissReports("user:$userId", p?.text.orEmpty())
    }

    /**
     * What speaks against account [userId], for an admin's eyes only: libraries taken down and names removed within a
     * year, people whose reports are waiting, content taken down sent again, unsafe files, limits hit, a data centre's
     * network (the weakest: many honest people sit behind proxies). The sum orders the admin's list; a person decides.
     */
    internal class Risk(val score: Int, val reasons: List<Pair<String, Int>>)

    internal fun risk(userId: Long, login: String, now: Long = System.currentTimeMillis()): Risk {
        val since = now - STRIKE_MS
        val libs = store.byOwnerId(userId, login).map { it.id }.toSet()
        val mine = libs + "user:$userId" + store.reviewsBy(userId).map { "review:${it.id}" } +
            store.deletedReviews().map { it.review }.filter { it.userId == userId }.map { "review:${it.id}" } +
            store.reviewsOf(libs).filter { it.reply.isNotEmpty() }.map { "reply:${it.id}" } +
            store.wishAndFeedbackKeys(userId)
        val reporters = store.reports().filter { (it.library in mine || it.library.startsWith(Store.avatarKey(userId, ""))) && it.counts }
            .map { if (it.byId > 0) "#${it.byId}" else it.by.lowercase() }.distinct().size
        val incidents = store.incidentsOf(userId, since).groupingBy { it.kind }.eachCount()
        val hosting = store.sessionsOf(userId).any { it.hosting }
        val m = config.moderation
        val parts = listOf(
            Triple("srv_risk_takedowns", store.strikes(userId, since), m.weightTakedowns),
            Triple("srv_risk_names", store.nameStrikes(userId, since), m.weightNames),
            Triple("srv_risk_reviews", store.reviewStrikes(userId, since), m.weightReviews),
            Triple("srv_risk_reports", reporters, m.weightReports),
            Triple("srv_risk_reuploads", incidents["reupload"] ?: 0, m.weightReuploads),
            Triple("srv_risk_unsafe", incidents["unsafe"] ?: 0, m.weightUnsafe),
            Triple("srv_risk_rate", incidents["rate"] ?: 0, m.weightRate),
            Triple("srv_risk_hosting", if (hosting) 1 else 0, m.weightHosting),
        ).filter { it.second > 0 }
        // (Reporters waiting count up to a cap: a crowd is no proof.)
        return Risk(parts.sumOf { (key, n, weight) -> (if (key == "srv_risk_reports") minOf(n, m.reportsCap) else n) * weight }, parts.map { it.first to it.second })
    }

    /** (Not who reported: an admin's own library may be among them.) */
    private fun adminReports(c: Call) {
        admin(user(c))
        c.json(200, mapOf("reports" to store.reports().map {
            linkedMapOf<String, Any?>("library" to it.library, "name" to store.get(it.library)?.name, "reason" to it.reason, "note" to it.note, "at" to it.at).apply {
                if (it.library.startsWith("avatar:")) put("avatar", avatarFileUrl(it.library.substringAfterLast(':')))
            }
        }))
    }

    private fun adminAction(c: Call, id: String) {
        val s = admin(user(c))
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        // (Moderation hides, it never deletes: "delete" takes the library down as "ban" does, with a rule and note.)
        val action = o.str("action").let { if (it == "delete") "ban" else it }
        mayModerate(s, l)
        audited(s, "library:$action", id)
        when (action) {
            "hide" -> store.update(id) { it.copy(hidden = true) }
            "show" -> showLibrary(l)
            "ban" -> banLibrary(id, o.str("rule"), o.str("note"))
            else -> throw Rejected("bad_request")
        }
        c.send(204, null, ByteArray(0))
    }

    /**
     * Puts library [l] back (a decision taking it down is reversed); its reporters can't hide that same content again by
     * reporting it again ([Store.dismissReports]).
     */
    private fun showLibrary(l: Library) {
        val ban = store.libraryBan(l.id)
        if (ban != null) return decide(ban.id, "overturn", "")
        val shown = store.update(l.id) { it.copy(hidden = false) } ?: return
        store.dismissReports(l.id, shown.sha256)
    }

    // ---- reviews: a rating (recommend or not) and a few words, from people who downloaded the library ---------------

    /**
     * Review [r] as [viewer] may see it. An anonymous review names nobody, except to its writer and to admins, who see
     * through it for moderation only ([admin]: with what only admins see: the writer's number and the review's reports).
     * Its writer sees whether it is hidden for reports or was removed. The library author's answer ("reply") is shown
     * with it; the author and admins also see whether that is hidden or was removed, and the author whether they may
     * answer ("canReply").
     */
    private fun reviewJson(r: Review, viewer: Session?, admin: Boolean = false): MutableMap<String, Any?> {
        val mine = viewer != null && viewer.userId == r.userId
        val author = viewer != null && store.get(r.library)?.let { owns(viewer, it) } == true
        return linkedMapOf<String, Any?>("id" to r.id, "library" to r.library, "up" to r.up, "text" to r.text, "anonymous" to r.anonymous,
            "at" to r.at, "edited" to r.edited, "version" to r.version).apply {
            if (!r.anonymous || mine || admin) {
                put("login", r.login)
                put("name", shownProfile(r.userId)?.name.orEmpty().ifEmpty { null })
                put("avatar", shownAvatar(store.profile(r.userId)))
                // (No title on an anonymous review: it would say who wrote it.)
                if (!r.anonymous) role(r.userId, r.login)?.let { put("role", it) }
            }
            if (mine) put("mine", true)
            if (mine || admin) {
                put("hidden", r.hidden)
                put("removed", r.removedBy.isNotEmpty())
            }
            if (r.reply.isNotEmpty() && (r.replyShown || author || admin)) {
                put("reply", linkedMapOf<String, Any?>("text" to r.reply, "at" to r.repliedAt, "edited" to r.replyEdited).apply {
                    if (author || admin) {
                        put("hidden", r.replyHidden)
                        put("removed", r.replyRemovedBy.isNotEmpty())
                    }
                })
            }
            if (author) put("canReply", r.replyRemovedBy.isEmpty() && r.text.isNotEmpty() && store.shown(r))
        }
    }

    /**
     * A review before an admin: its writer named (an anonymous one too), its library, its reports and those of the
     * author's answer (without who sent them); "deleted": when its writer deleted it, for a copy ([DeletedReview]).
     */
    private fun adminReviewJson(r: Review, s: Session): Map<String, Any?> = reviewJson(r, s, admin = true).apply {
        put("user", r.userId)
        put("libraryName", store.get(r.library)?.name)
        fun reports(key: String) = store.reports().filter { it.library == key }.map { mapOf("reason" to it.reason, "note" to it.note, "at" to it.at) }
        put("reports", reports("review:${r.id}"))
        if (r.reply.isNotEmpty()) put("replyReports", reports("reply:${r.id}"))
        store.deletedReview(r.id)?.let { put("deleted", it.at) }
    }

    /**
     * Why [s] may not review [l] now ("" : they may): signed in, not banned, not its uploader, the library public, and
     * downloaded by them signed in ([Store.addDownloader]). (The app asks only once the library has been in use a while.)
     */
    private fun cannotReview(s: Session?, l: Library): String = when {
        s == null -> "signed_out"
        store.banned(s.userId) -> "banned"
        owns(s, l) -> "own_library"
        !listed(l) -> "not_found"
        !store.downloaded(l.id, s.userId) -> "not_downloaded"
        store.reviewBy(l.id, s.userId)?.removedBy?.isNotEmpty() == true -> "taken_down"
        else -> ""
    }

    /**
     * `?offset=`, `?filter=up|down` (recommending, or not, only): library [id]'s reviews with words, newest first (admins:
     * every review, hidden and removed ones too); how many there are of each ("counts"); its ratings; the asker's own
     * review; whether they may write one, and if not, why; whether they wrote the library ("author": they may answer).
     */
    private fun reviews(c: Call, id: String) {
        limiter.check("reviews:" + c.client, 600, 60_000)
        val viewer = c.bearer()?.let(store::session) ?: webSession(c)
        val l = store.get(id) ?: return c.error(404, "not_found")
        val admin = viewer != null && isAdmin(viewer)
        if (!listed(l) && !admin && (viewer == null || !owns(viewer, l))) return c.error(404, "not_found")
        val offset = c.query["offset"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0
        val filter = c.query["filter"]?.takeIf { it == "up" || it == "down" }
        c.json(200, reviewsPage(viewer, l, filter, offset))
    }

    /** What [reviews] answers about library [l] to [viewer] (the web pages show the same): [filter]'s reviews from [offset]. */
    private fun reviewsPage(viewer: Session?, l: Library, filter: String?, offset: Int): Map<String, Any?> {
        val id = l.id
        val admin = viewer != null && isAdmin(viewer)
        val all = store.reviewsOf(id).filter { admin || (store.shown(it) && it.text.isNotEmpty()) }
        val list = if (filter == null) all else all.filter { it.up == (filter == "up") }
        val (up, down) = store.ratings(id)
        val why = cannotReview(viewer, l)
        return linkedMapOf<String, Any?>(
            "ratings" to mapOf("up" to up, "down" to down), "total" to list.size, "filter" to filter,
            "counts" to mapOf("all" to all.size, "up" to all.count { it.up }, "down" to all.count { !it.up }),
            "author" to (viewer != null && owns(viewer, l)),
            "reviews" to list.drop(offset).take(REVIEWS_PAGE).map { if (admin) adminReviewJson(it, viewer) else reviewJson(it, viewer) },
            "mine" to viewer?.let { store.reviewBy(id, it.userId) }?.let { reviewJson(it, viewer) },
            "canReview" to why.isEmpty(), "why" to why.ifEmpty { null },
            "maxLength" to REVIEW_MAX, "maxLines" to REVIEW_LINES,
        )
    }

    /** `{"up": true|false, "text", "anonymous"}`: writes [s]'s review of library [id], or writes it anew. */
    private fun putReview(c: Call, id: String) {
        val s = active(user(c))
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        val up = o["up"] as? Boolean ?: throw Rejected("bad_request")
        val r = writeReview(s, id, up, o.str("text"), o["anonymous"] == true)
        val (ups, downs) = store.ratings(id)
        c.json(200, mapOf("review" to reviewJson(r, s), "ratings" to mapOf("up" to ups, "down" to downs)))
    }

    /**
     * [s]'s review of library [id]: a rating, words if they want ([REVIEW_MAX] characters, [REVIEW_LINES] lines), shown
     * under their name or anonymously. Written anew, it keeps its place and is marked edited; hidden for reports, it stays
     * hidden until an admin looked at it, deleted and written again too; removed by an admin, it can't be written anew
     * (deleted, it can).
     */
    private fun writeReview(s: Session, id: String, up: Boolean, said: String, anonymous: Boolean): Review {
        active(s)
        limiter.check("review:" + s.userId, 30, 86_400_000)
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        cannotReview(s, l).takeIf { it.isNotEmpty() }?.let { throw Rejected(it, if (it == "not_found") 404 else if (it == "taken_down") 409 else 403) }
        val text = Safe.text(said, REVIEW_MAX, multiline = true).trim()
        if (text.lines().size > REVIEW_LINES) throw Rejected("too_long")
        val now = store.stamp()
        val old = store.reviewBy(id, s.userId)
        val r = old?.copy(login = s.login, up = up, text = text, anonymous = anonymous, edited = now, version = l.version)
            ?: Review(store.newId(), id, s.userId, s.login, up, text, anonymous, now, version = l.version,
                hidden = store.deletedReviews().any { it.review.library == id && it.review.userId == s.userId && it.review.hidden })
        store.putReview(r)
        stats.add("review")
        return r
    }

    /**
     * Deletes [s]'s review of library [id] (theirs to delete, banned too). Gone for everyone; a copy stays for admins for
     * [Store.DELETED_KEEP_MS] ([DeletedReview]).
     */
    private fun deleteReview(c: Call, id: String) {
        val s = user(c)
        val r = store.reviewBy(id, s.userId) ?: throw Rejected("not_found", 404)
        store.removeReview(r.id, keep = true)
        c.send(204, null, ByteArray(0))
    }

    /** `{"reason", "note", "part": "reply"?}`: reports review [id], or the author's answer to it. */
    private fun reportReview(c: Call, id: String) {
        val s = active(user(c))
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        flagReview(s, id, o.str("reason"), o.str("note"), o.str("part") == "reply")
        c.send(204, null, ByteArray(0))
    }

    /**
     * Reports review [id] (shown, of a public library) for [why] ([REVIEW_REASONS]), or the library author's answer to it
     * ([reply]): enough reports that count hide it until an admin looked at it. What its writer wrote, reported, counts
     * against their account ([risk]).
     */
    private fun flagReview(s: Session, id: String, why: String, said: String, reply: Boolean = false) {
        active(s)
        limiter.check("report:" + s.userId, 30, 86_400_000)
        val r = store.review(id)?.takeIf { store.shown(it) && (!reply || it.replyShown) } ?: throw Rejected("not_found", 404)
        val l = store.get(r.library)?.takeIf(::listed) ?: throw Rejected("not_found", 404)
        if (if (reply) owns(s, l) else r.userId == s.userId) throw Rejected("self", 403)
        val reason = why.takeIf { it in REVIEW_REASONS } ?: throw Rejected("bad_request")
        val note = Safe.text(said, Limits.DESCRIPTION_MAX, multiline = true)
        if (reason == "other" && note.isBlank()) throw Rejected("note_required", 400)
        stats.add("report")
        val now = System.currentTimeMillis()
        if (reply) {
            val count = store.report(Report("reply:$id", s.login, reason, note, now, s.userId, counts(s), Store.subject(r.reply)), r.reply)
            if (count >= config.hideAfterReports) store.hideReply(id)
        } else {
            val content = (if (r.up) "+" else "-") + r.text
            val count = store.report(Report("review:$id", s.login, reason, note, now, s.userId, counts(s), Store.subject(r.text)), content)
            if (count >= config.hideAfterReports) store.hideReview(id)
        }
    }

    /** `PUT {"text"}` writes the author's answer to review [id], or writes it anew; `DELETE` deletes it. */
    private fun reply(c: Call, id: String, put: Boolean) {
        val s = user(c)
        if (!put) {
            // (Theirs to delete, banned too.)
            deleteReply(s, id)
            return c.send(204, null, ByteArray(0))
        }
        active(s)
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        c.json(200, mapOf("review" to reviewJson(writeReply(s, id, o.str("text")), s)))
    }

    /**
     * The author of the library review [id] is about answers it: once (they may write it anew or delete it), in at most
     * [REVIEW_MAX] characters and [REVIEW_LINES] lines, under the review. The review's writer can't answer back: the
     * answer is the end of it. Hidden for reports, it stays hidden until an admin looked at it; removed by an admin, it
     * can't be written again.
     */
    private fun writeReply(s: Session, id: String, said: String): Review {
        active(s)
        limiter.check("reply:" + s.userId, 60, 86_400_000)
        val r = store.review(id)?.takeIf { store.shown(it) && it.text.isNotEmpty() } ?: throw Rejected("not_found", 404)
        val l = store.get(r.library) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        if (r.replyRemovedBy.isNotEmpty()) throw Rejected("taken_down", 409)
        val text = Safe.text(said, REVIEW_MAX, multiline = true).trim()
        if (text.isEmpty()) throw Rejected("bad_request")
        if (text.lines().size > REVIEW_LINES) throw Rejected("too_long")
        val now = store.stamp()
        stats.add("reply")
        return store.changeReview(id) {
            if (it.reply.isEmpty()) it.copy(reply = text, repliedAt = now, replyEdited = 0) else it.copy(reply = text, replyEdited = now)
        } ?: throw Rejected("not_found", 404)
    }

    /**
     * The author deletes their answer to review [id], and what was reported of it (not one an admin removed). Hidden for
     * reports, the next one is hidden too until an admin looked at it: deleting it and writing it again shows nothing.
     */
    private fun deleteReply(s: Session, id: String) {
        val r = store.review(id) ?: throw Rejected("not_found", 404)
        val l = store.get(r.library) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        if (r.reply.isEmpty()) throw Rejected("not_found", 404)
        if (r.replyRemovedBy.isNotEmpty()) throw Rejected("taken_down", 409)
        store.changeReview(id) { it.copy(reply = "", repliedAt = 0, replyEdited = 0) }
        store.clearReports("reply:$id")
    }

    /** Reviews waiting for an admin: hidden for reports, or reported. */
    private fun adminReviews(c: Call) {
        val s = admin(user(c))
        c.json(200, mapOf("reviews" to queue(s).reviews.map { adminReviewJson(it, s) }))
    }

    /** `{"action": "remove"|"show"|"remove-reply"|"show-reply", "rule", "note"}` on review [id]. */
    private fun adminReview(c: Call, id: String) {
        val s = admin(user(c))
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        moderateReview(s, id, o.str("action"), o.str("rule"), o.str("note"))
        c.send(204, null, ByteArray(0))
    }

    /**
     * Admin [s] removes review [id] for [rule] (one of [REVIEW_REASONS]): a decision its writer sees and may appeal; kept,
     * shown again if the decision is reversed. Or "show": nothing wrong, shown again, its reporters can't hide it again by
     * reporting it again. A copy of a deleted review ([DeletedReview]) can be removed too: it counts against its writer
     * the same way. "remove-reply" / "show-reply": the same for the library author's answer to it. Never their own review
     * or answer, one about their own library, nor the site owner's.
     */
    private fun moderateReview(s: Session, id: String, action: String, rule: String, note: String) {
        val deleted = store.deletedReview(id)?.review
        val r = store.review(id) ?: deleted ?: throw Rejected("not_found", 404)
        val l = store.get(r.library)
        val now = System.currentTimeMillis()
        when (action) {
            "remove", "show" -> {
                mayModerate(s, r.userId)
                l?.let { if (owns(s, it)) throw Rejected("own_library", 403) }
            }
            "remove-reply", "show-reply" -> {
                if (deleted != null || r.reply.isEmpty() || l == null) throw Rejected("not_found", 404)
                mayModerate(s, l)
            }
        }
        when (action) {
            "remove" -> {
                if (rule !in REVIEW_REASONS) throw Rejected("bad_request")
                if (r.removedBy.isNotEmpty()) throw Rejected("already_banned", 409)
                val d = Decision(store.newId(), "review", r.userId, r.login, r.library, l?.name.orEmpty(), rule, said(rule, note), now, review = r.id)
                audited(s, "review:remove", id)
                store.addDecision(d)
                if (deleted != null) store.changeDeletedReview(id) { it.copy(removedBy = d.id, hidden = false) }
                else store.changeReview(id) { it.copy(removedBy = d.id, hidden = false) }
                store.clearReports("review:$id")
            }
            "show" -> {
                audited(s, "review:show", id)
                if (deleted == null) store.changeReview(id) { it.copy(hidden = false) } else store.changeDeletedReview(id) { it.copy(hidden = false) }
                store.dismissReports("review:$id", (if (r.up) "+" else "-") + r.text)
            }
            "remove-reply" -> {
                if (rule !in REVIEW_REASONS) throw Rejected("bad_request")
                if (r.replyRemovedBy.isNotEmpty()) throw Rejected("already_banned", 409)
                val lib = l ?: throw Rejected("not_found", 404)
                val d = Decision(store.newId(), "reply", lib.ownerId, lib.owner, r.library, lib.name, rule, said(rule, note), now, review = r.id)
                audited(s, "reply:remove", id)
                store.addDecision(d)
                store.changeReview(id) { it.copy(replyRemovedBy = d.id, replyHidden = false) }
                store.clearReports("reply:$id")
            }
            "show-reply" -> {
                audited(s, "reply:show", id)
                store.changeReview(id) { it.copy(replyHidden = false) }
                store.dismissReports("reply:$id", r.reply)
            }
            else -> throw Rejected("bad_request")
        }
    }

    // ---- what an author hears and sees of their own libraries --------------------------------------------------------

    /** Reviews of [s]'s libraries ([mine]) written or written anew since they last looked. */
    private fun newReviews(s: Session, mine: List<Library>): Int {
        val seen = store.reviewsSeen(s.userId)
        return store.reviewsOf(mine.map { it.id }.toSet()).count { store.shown(it) && maxOf(it.at, it.edited) > seen }
    }

    /**
     * `?offset=`: the reviews of [s]'s libraries, ratings without words too, newest first, each marked "new" when written
     * since they last looked ([reviewsSeen]). Anonymous ones stay anonymous to the author.
     */
    private fun myReviews(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        c.json(200, receivedReviews(s, c.query["offset"]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0))
    }

    /** What [myReviews] answers to [s] from [offset] (their web page shows the same). */
    private fun receivedReviews(s: Session, offset: Int): Map<String, Any?> {
        val mine = store.byOwnerId(s.userId, s.login).associateBy { it.id }
        val seen = store.reviewsSeen(s.userId)
        val list = store.reviewsOf(mine.keys).filter { store.shown(it) }
        return linkedMapOf(
            "total" to list.size, "seen" to seen, "new" to list.count { maxOf(it.at, it.edited) > seen },
            "reviews" to list.drop(offset).take(REVIEWS_PAGE).map { r ->
                reviewJson(r, s).apply {
                    put("libraryName", mine[r.library]?.name)
                    put("new", maxOf(r.at, r.edited) > seen)
                }
            },
        )
    }

    /** Answers to [s]'s reviews written or written anew since they last looked ([repliesSeen]). */
    private fun newReplies(s: Session): Int {
        val seen = store.repliesSeen(s.userId)
        return store.reviewsBy(s.userId).count { store.shown(it) && it.replyShown && maxOf(it.repliedAt, it.replyEdited) > seen }
    }

    /** [s] has read the answers to their reviews: none is new until the next one. */
    private fun repliesSeen(c: Call) {
        val s = user(c)
        store.setRepliesSeen(s.userId, store.stamp())
        c.send(204, null, ByteArray(0))
    }

    /** [s] has read the reviews of their libraries: none is new until the next one. */
    private fun reviewsSeen(c: Call) {
        val s = user(c)
        store.setReviewsSeen(s.userId, store.stamp())
        c.send(204, null, ByteArray(0))
    }

    /**
     * The reviews [s] wrote, newest first, with the library's name, whether each is hidden or was removed, and the
     * author's answer ("newReply": written since they last looked, [repliesSeen]).
     */
    private fun myWritten(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        c.json(200, mapOf("reviews" to writtenReviews(s)))
    }

    /** The reviews [s] wrote, as [myWritten] answers them (their web page shows the same). */
    private fun writtenReviews(s: Session): List<Map<String, Any?>> {
        val seen = store.repliesSeen(s.userId)
        return store.reviewsBy(s.userId).map { r ->
            reviewJson(r, s).apply {
                put("libraryName", store.get(r.library)?.name)
                put("newReply", r.replyShown && maxOf(r.repliedAt, r.replyEdited) > seen)
            }
        }
    }

    /**
     * [s]'s own figures, theirs alone to see: for each of their libraries and in all, downloads, likes (less those taken
     * back) and new followers (less those who stopped) a day for the last [STATS_SPAN] days (UTC day numbers in "days",
     * oldest first), keeps, ratings, reviews and totals. Counts only: never who downloaded, liked, kept, followed or wrote
     * (anonymous reviews stay anonymous), nor reports, moderation or anything about anyone else.
     */
    private fun myStats(c: Call) {
        val s = user(c)
        limiter.check("stats:" + s.userId, 120, 60_000)
        c.json(200, creatorStats(s))
    }

    /** [s]'s figures as [myStats] answers them (their web page shows the same). */
    private fun creatorStats(s: Session): Map<String, Any?> {
        bestEffort { flushDownloads() }
        val today = System.currentTimeMillis() / 86_400_000
        val from = today - STATS_SPAN + 1
        val libs = store.byOwnerId(s.userId, s.login).sortedByDescending { it.updated }
        val downloads = libs.associate { it.id to store.downloadsByDay(it.id, from, today) }
        val likes = libs.associate { it.id to store.likesByDay(it.id, from, today) }
        fun total(series: Map<String, List<Int>>) = (0 until STATS_SPAN.toInt()).map { i -> series.values.sumOf { it[i] } }
        val perLibrary = libs.map { l ->
            val (up, down) = store.ratings(l.id)
            linkedMapOf<String, Any?>(
                "id" to l.id, "name" to l.name, "version" to l.version, "private" to l.private, "hidden" to l.hidden,
                "downloads" to store.downloadCount(l.id), "likes" to store.likeCount(l.id), "keeps" to store.favoriteCount(l.id),
                "up" to up, "down" to down, "reviews" to store.reviewsOf(l.id).count { store.shown(it) && it.text.isNotEmpty() },
                "downloadsByDay" to downloads[l.id], "likesByDay" to likes[l.id],
            )
        }
        return linkedMapOf(
            "days" to (from..today).toList(),
            "followers" to (store.followerCounts()[s.userId] ?: 0), "followersByDay" to store.followsByDay(s.userId, from, today),
            "downloads" to libs.sumOf { store.downloadCount(it.id) }, "downloadsByDay" to total(downloads),
            "likes" to libs.sumOf { store.likeCount(it.id) }, "likesByDay" to total(likes),
            "keeps" to libs.sumOf { store.favoriteCount(it.id) },
            "up" to perLibrary.sumOf { it["up"] as Int }, "down" to perLibrary.sumOf { it["down"] as Int },
            "reviews" to perLibrary.sumOf { it["reviews"] as Int },
            "libraries" to perLibrary,
        )
    }

    // ---- wishes: icons people would like in a library ----------------------------------------------------------------

    /** What [s] has to hear of wishes: theirs granted since they last looked; as an author, wishes made since they last looked and apps to confirm. */
    private fun wishNews(s: Session, mine: List<Library>): Map<String, Any?> {
        val seen = store.wishesSeen(s.userId)
        val looked = store.poolSeen(s.userId)
        val rows = mine.flatMap { store.wishRows(it.id) }
        val granted = store.wishesBy(s.userId).filter { it.state.status == "granted" && it.state.changed > seen }
        return mapOf("granted" to granted.size, "name" to granted.maxByOrNull { it.state.changed }?.name.orEmpty(),
            "new" to rows.filter { it.status.isEmpty() || it.status == "planned" }.sumOf { r -> r.counted.count { it.at > looked } },
            "confirm" to rows.count { it.maybe != null && it.counted.isNotEmpty() })
    }

    /** Library [l]'s name in the languages it has one in, as in the catalog. */
    private fun namesOf(l: Library?): Map<String, Map<String, String>> =
        l?.let(::spoken).orEmpty().mapNotNull { (tag, t) -> t.name?.let { tag to mapOf("name" to it) } }.toMap()

    /** [w] as its wisher sees it: "waiting" while a new version may have granted it and its author hasn't said so. */
    private fun wishJson(w: Wish, seen: Long): Map<String, Any?> {
        val l = store.get(w.library)
        return linkedMapOf("id" to w.id, "library" to w.library, "libraryName" to l?.name, "translations" to namesOf(l),
            "listed" to (l != null && listed(l)), "name" to w.name, "package" to w.app, "at" to w.at, "status" to w.state.status.ifEmpty { "waiting" },
            "version" to w.state.version, "reason" to w.state.reason, "changed" to w.state.changed, "new" to (w.state.status == "granted" && w.state.changed > seen))
    }

    /** [s]'s wishes, newest first: theirs alone to see. */
    private fun myWishes(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        val seen = store.wishesSeen(s.userId)
        c.json(200, mapOf("wishes" to store.wishesBy(s.userId).map { wishJson(it, seen) }))
    }

    /** [s] has seen which of their wishes were granted, or ([received]) the wishes made to their libraries. */
    private fun wishesSeen(c: Call, received: Boolean) {
        val s = user(c)
        if (received) store.setPoolSeen(s.userId, store.stamp()) else store.setWishesSeen(s.userId, store.stamp())
        c.send(204, null, ByteArray(0))
    }

    /** Wishes just taken back, for [WISH_UNDO_MS] to undo it (in memory only: a restart forgets them). */
    private val takenBack = ConcurrentHashMap<String, Pair<Wish, Long>>()

    /** [s] takes back a wish of theirs, whatever became of it (banned too). */
    private fun withdrawWish(c: Call, id: String) {
        val s = user(c)
        val w = store.withdrawWish(id, s.userId) ?: throw Rejected("not_found", 404)
        val now = System.currentTimeMillis()
        takenBack.values.removeIf { now - it.second > WISH_UNDO_MS }
        if (takenBack.size < WISH_UNDO_MAX) takenBack[id] = w to now
        c.send(204, null, ByteArray(0))
    }

    /** `PUT`: the wish [s] has just taken back is there again as it was. */
    private fun restoreWish(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("me:" + s.userId, 300, 60_000)
        val w = takenBack[id]?.takeIf { it.first.userId == s.userId && System.currentTimeMillis() - it.second <= WISH_UNDO_MS }?.first ?: throw Rejected("not_found", 404)
        store.restoreWish(w)
        takenBack.remove(id)
        c.json(200, mapOf("wish" to wishJson(w, 0)))
    }

    /** The library [s] may wish to: one others can see, not their own, that takes wishes. */
    private fun wishable(s: Session, id: String): Library {
        active(s)
        val l = visible(id)
        if (owns(s, l)) throw Rejected("own_library", 403)
        if (l.wishesOff) throw Rejected("wishes_off", 403)
        return l
    }

    /** `{"name", "package"?}`: the app wished for, its name cleaned to one line; a package name typed as the name is one. */
    private fun wished(o: Map<String, Any?>): Pair<String, String> {
        val name = Safe.text(o.str("name"), WishMatch.NAME_MAX).trim()
        if (WishMatch.key(name).isEmpty()) throw Rejected("bad_request")
        return name to o.str("package").takeIf { Safe.isPackage(it) }.orEmpty().ifEmpty { WishMatch.packageIn(name) }
    }

    /**
     * What there is to say before [s] wishes for an app in library [id]: "has", the library's icon for it (exact: for that very
     * package; else a guess from its name); "mine", their own wish still open for it; "declined", its author doesn't plan it;
     * "others", other libraries that have it (when this one doesn't).
     */
    private fun checkWish(c: Call, id: String) {
        val s = user(c)
        limiter.check("wish-check:" + s.userId, 300, 3_600_000)
        val l = wishable(s, id)
        val (name, app) = wished(Json.obj(c.body(4096)) ?: throw Rejected("bad_request"))
        val known = store.wishedNames()
        val has = WishMatch.find(name, app, apps.of(l.sha256).keys, known)
        val probe = Wish("", id, s.userId, name, app, 0)
        val same = store.wishesFor(id).filter { store.sameApp(it, probe) }
        c.json(200, linkedMapOf(
            "has" to has?.let { mapOf("package" to it.app, "exact" to it.exact, "icons" to iconsOf(l, it.app)) },
            "mine" to same.firstOrNull { it.userId == s.userId && it.state.open }?.let { wishJson(it, 0) },
            "declined" to (same.any { it.state.status == "declined" } && same.none { it.state.open }),
            "others" to if (has != null) emptyList() else othersWith(name, app, l, known),
        ))
    }

    /** Library [l]'s icons for [app], as its page shows them: address and kind, at most one Monet and one colour icon. */
    private fun iconsOf(l: Library, app: String): List<Map<String, Any?>> =
        icons.index(l.sha256)?.cells.orEmpty().filter { it.app?.substringBefore('/') == app && it.image >= 0 }.distinctBy { it.kind }
            .map { mapOf("url" to config.publicUrl + "files/${l.sha256}/icon/${it.image}", "kind" to it.kind) }

    /** Up to three other public libraries that have the app, the most liked first. (Zips not read yet: a few each time.) */
    private fun othersWith(name: String, app: String, not: Library, known: Map<String, Set<String>>): List<Map<String, Any?>> {
        var read = 0
        val found = ArrayList<Library>()
        for (l in store.all().filter { it.id != not.id && listed(it) }.sortedByDescending { store.likeCount(it.id) }) {
            if (found.size == OTHERS_MAX) break
            if (apps.cached(l.sha256) == null && ++read > OTHERS_READ) continue
            if (WishMatch.find(name, app, apps.of(l.sha256).keys, known) != null) found += l
        }
        return found.map { mapOf("id" to it.id, "name" to it.name) }
    }

    /**
     * `{"name", "package"?}`: [s] wishes for an app's icon in library [id]. One open wish an app, [WISHES_OPEN] open ones a
     * library, [WISHES_PER_DAY] made a day. An app its author already plans is planned for the new wish too.
     */
    private fun wish(c: Call, id: String) {
        val s = user(c)
        val l = wishable(s, id)
        val (name, app) = wished(Json.obj(c.body(4096)) ?: throw Rejected("bad_request"))
        // (An account being deleted wishes nothing: it wouldn't count, and goes with it.)
        if ((store.profile(s.userId)?.deleteAt ?: 0L) > 0) throw Rejected("account_deleting", 409)
        val now = store.stamp()
        val w = store.addWish(l.id, s.userId) { all, mine ->
            val new = Wish(store.newId(), l.id, s.userId, name, app, now)
            val open = mine.filter { it.library == l.id && it.state.open }
            if (open.any { store.sameApp(it, new) }) throw Rejected("already_wished", 409)
            if (open.size >= WISHES_OPEN) throw Rejected("too_many_wishes", 409)
            limiter.check("wish:" + s.userId, WISHES_PER_DAY, 86_400_000)
            if (all.any { it.state.status == "planned" && store.sameApp(it, new) }) new.copy(state = WishState("planned", changed = now)) else new
        }
        stats.add("wish")
        c.json(201, mapOf("wish" to wishJson(w, 0)))
    }

    /** Library [id] of [s]'s own, for its wishes. */
    private fun ownPool(s: Session, id: String): Library {
        val l = store.get(id) ?: throw Rejected("not_found", 404)
        if (!owns(s, l)) throw Rejected("not_owner", 403)
        return l
    }

    /** The wishes made to library [l], for its author: figures, and the apps ([WishPool]). [undo]: the last answers' name. */
    private fun poolJson(l: Library, looked: Long, rows: Boolean = true): MutableMap<String, Any?> {
        val all = store.wishRows(l.id).filter { it.counted.isNotEmpty() }
        val open = all.filter { it.status.isEmpty() || it.status == "planned" }
        val month = System.currentTimeMillis() - 30L * 86_400_000
        return linkedMapOf<String, Any?>("library" to l.id, "libraryName" to l.name, "translations" to namesOf(l), "version" to l.version, "on" to !l.wishesOff, "public" to listed(l),
            "apps" to open.map { it.app.ifEmpty { WishMatch.key(it.name) } }.distinct().size, "open" to open.sumOf { it.counted.size },
            "granted" to all.filter { it.status == "granted" }.sumOf { it.counted.size },
            "recent" to all.sumOf { r -> r.counted.count { it.at >= month } }, "new" to open.sumOf { r -> r.counted.count { it.at > looked } },
            "confirm" to all.count { it.maybe != null }).apply {
            if (!rows) return@apply
            val has = apps.of(l.sha256)
            put("wishes", all.take(POOL_MAX).map { r ->
                val app = r.maybe?.app ?: r.app
                linkedMapOf<String, Any?>("app" to r.id, "name" to r.name, "package" to r.app, "status" to r.status.ifEmpty { "waiting" }, "count" to r.counted.size,
                    "day" to r.day, "version" to r.counted.map { it.state.version }.distinct().singleOrNull().orEmpty(),
                    "reason" to r.counted.map { it.state.reason }.distinct().singleOrNull().orEmpty(), "has" to (r.app in has)).apply {
                    r.maybe?.let { put("maybe", mapOf("version" to it.version, "package" to it.app, "exact" to (it.app == r.app))) }
                    if (app.isNotEmpty() && app in has) put("icons", iconsOf(l, app))
                }
            })
        }
    }

    /** `GET`: the wishes made to [s]'s library [id]. */
    private fun pool(c: Call, id: String) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        c.json(200, poolJson(ownPool(s, id), store.poolSeen(s.userId)))
    }

    /** [s]'s libraries with the figures of their wishes: those others see, and any that was ever wished to. */
    private fun myPools(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        val looked = store.poolSeen(s.userId)
        c.json(200, mapOf("pools" to pools(s, looked)))
    }

    private fun pools(s: Session, looked: Long) = store.byOwnerId(s.userId, s.login).sortedByDescending { it.updated }
        .filter { listed(it) || store.wishesFor(it.id).isNotEmpty() }.map { poolJson(it, looked, rows = false) }

    /** `PUT {"on"}`: whether [s]'s library [id] takes wishes (those already made stay). */
    private fun takeWishes(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("visibility:" + s.userId, 100, 86_400_000)
        val on = Json.obj(c.body(256))?.get("on") as? Boolean ?: throw Rejected("bad_request")
        ownPool(s, id)
        val l = store.update(id) { it.copy(wishesOff = !on) } ?: throw Rejected("not_found", 404)
        c.json(200, poolJson(l, store.poolSeen(s.userId)))
    }

    /**
     * `{"changes": [{"app", "action"}, …], "reason"?}`: [s] answers wishes to their library [id], each a row's "app" and one of
     * [WishPool.ACTIONS] ("reason": why they decline); a row that changed meanwhile is left out. `{"undo"}` takes the answers of that name back. The wishes as
     * they are then, how many changed, and the name to undo them by.
     */
    private fun answerWishes(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("wish-answer:" + s.userId, 300, 3_600_000)
        val o = Json.obj(c.body(256 shl 10)) ?: throw Rejected("bad_request")
        val l = ownPool(s, id)
        val undo = o.str("undo")
        if (undo.isNotEmpty()) {
            val n = store.undoWishes(id, undo)
            return c.json(200, poolJson(l, store.poolSeen(s.userId)).apply { put("changed", n) })
        }
        val actions = HashMap<String, String>()
        for (v in o.list("changes").take(POOL_MAX)) {
            val m = v.asObject() ?: throw Rejected("bad_request")
            actions[m.str("app")] = m.str("action").takeIf { it in WishPool.ACTIONS } ?: throw Rejected("bad_request")
        }
        val (n, batch) = answerWishes(l, actions, reasonOf(o.str("reason")))
        c.json(200, poolJson(l, store.poolSeen(s.userId)).apply {
            put("changed", n)
            if (n > 0) put("undo", batch)
        })
    }

    /** Why an author declines a wish or feedback, as they typed it: one line, "" when they don't say. */
    private fun reasonOf(typed: String): String {
        val why = Safe.text(typed, WishState.REASON_MAX + 1).trim()
        if (why.length > WishState.REASON_MAX) throw Rejected("too_long")
        return why
    }

    /** Answers wishes to library [l] ([actions]: a row's id to one of [WishPool.ACTIONS]): how many changed, and the name to undo them by. */
    private fun answerWishes(l: Library, actions: Map<String, String>, why: String): Pair<Int, String> {
        if (actions.isEmpty()) throw Rejected("bad_request")
        val action = HashMap<String, String>()
        for (r in store.wishRows(l.id)) actions[r.id]?.let { a -> r.wishes.forEach { action[it.id] = a } }
        val batch = store.token(16)
        val now = store.stamp()
        return store.answerWishes(action.keys, batch) { w -> WishPool.answered(w.state, action[w.id].orEmpty(), l.version, now, why) } to batch
    }

    /** `{"app", "reason", "note"}`: [s] reports a wish's text to the admins, who alone see whose it is; it leaves the author's list. */
    private fun reportWish(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("report:" + s.userId, 30, 86_400_000)
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        val l = ownPool(s, id)
        val reason = o.str("reason").takeIf { it in REVIEW_REASONS } ?: throw Rejected("bad_request")
        val note = Safe.text(o.str("note"), Limits.DESCRIPTION_MAX, multiline = true)
        if (reason == "other" && note.isBlank()) throw Rejected("note_required", 400)
        val row = store.wishRows(id).firstOrNull { it.id == o.str("app") && it.counted.isNotEmpty() } ?: throw Rejected("not_found", 404)
        stats.add("report")
        val now = System.currentTimeMillis()
        for (w in row.wishes.take(WISH_REPORTS)) store.report(Report(Store.wishKey(w.id), s.login, reason, note, now, s.userId, counts(s), Store.subject(w.name)), w.name)
        store.answerWishes(row.wishes.map { it.id }, "") { WishPool.answered(it.state, "delete", l.version, store.stamp()) }
        c.json(200, poolJson(l, store.poolSeen(s.userId)))
    }

    /** `{"action": "done"}`: an admin has looked at what was reported of wish [id] (what follows for its wisher is the account's to answer for). */
    private fun adminWish(c: Call, id: String) {
        val s = admin(user(c))
        if (Json.obj(c.body(4096))?.str("action") != "done") throw Rejected("bad_request")
        wishLookedAt(s, id)
        c.send(204, null, ByteArray(0))
    }

    private fun wishLookedAt(s: Session, id: String) {
        val w = store.wish(id) ?: throw Rejected("not_found", 404)
        store.get(w.library)?.let { if (owns(s, it)) throw Rejected("own_library", 403) }
        mayModerate(s, w.userId)
        if (!store.wishReviewed(id)) throw Rejected("not_found", 404)
        audited(s, "wish:done", id)
    }

    // ---- feedback on a library ---------------------------------------------------------------------------------------

    /** What [s] has to hear of feedback: theirs fixed since they last looked; as an author, open feedback written since they last looked. */
    private fun feedbackNews(s: Session, mine: List<Library>): Map<String, Any?> {
        val seen = store.feedbackSeen(s.userId)
        val looked = store.inboxSeen(s.userId)
        return mapOf("confirm" to mine.sumOf { l -> store.feedbackFor(l.id).count { it.state.maybe != null } }, "fixed" to store.feedbackBy(s.userId).count { it.state.status == "fixed" && it.state.changed > seen },
            "new" to mine.sumOf { l -> store.feedbackFor(l.id).count { it.state.open && it.at > looked } })
    }

    /** [f] as its writer sees it. */
    private fun feedbackJson(f: Feedback, seen: Long): Map<String, Any?> {
        val l = store.get(f.library)
        return linkedMapOf("id" to f.id, "library" to f.library, "libraryName" to l?.name, "translations" to namesOf(l),
            "listed" to (l != null && listed(l)), "text" to f.text, "name" to f.name, "package" to f.app, "at" to f.at, "status" to f.state.status.ifEmpty { "open" },
            "version" to f.state.version, "reason" to f.state.reason, "changed" to f.state.changed, "new" to (f.state.status == "fixed" && f.state.changed > seen))
    }

    /** [s]'s feedback, newest first. */
    private fun myFeedback(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        val seen = store.feedbackSeen(s.userId)
        c.json(200, mapOf("feedback" to store.feedbackBy(s.userId).map { feedbackJson(it, seen) }))
    }

    /** [s] has seen which of their feedback was fixed, or ([received]) the feedback on their libraries. */
    private fun feedbackSeen(c: Call, received: Boolean) {
        val s = user(c)
        if (received) store.setInboxSeen(s.userId, store.stamp()) else store.setFeedbackSeen(s.userId, store.stamp())
        c.send(204, null, ByteArray(0))
    }

    /** Feedback just taken back, for [WISH_UNDO_MS] to undo it (in memory only: a restart forgets it). */
    private val feedbackTaken = ConcurrentHashMap<String, Pair<Feedback, Long>>()

    /** [s] takes back feedback of theirs, whatever became of it (banned too). */
    private fun withdrawFeedback(c: Call, id: String) {
        val s = user(c)
        val f = store.withdrawFeedback(id, s.userId) ?: throw Rejected("not_found", 404)
        val now = System.currentTimeMillis()
        feedbackTaken.values.removeIf { now - it.second > WISH_UNDO_MS }
        if (feedbackTaken.size < WISH_UNDO_MAX) feedbackTaken[id] = f to now
        c.send(204, null, ByteArray(0))
    }

    /** `PUT`: the feedback [s] has just taken back is there again as it was. */
    private fun restoreFeedback(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("me:" + s.userId, 300, 60_000)
        val f = feedbackTaken[id]?.takeIf { it.first.userId == s.userId && System.currentTimeMillis() - it.second <= WISH_UNDO_MS }?.first ?: throw Rejected("not_found", 404)
        store.restoreFeedback(f)
        feedbackTaken.remove(id)
        c.json(200, mapOf("feedback" to feedbackJson(f, 0)))
    }

    /**
     * `{"text", "package"?, "name"?}`: [s] tells the author of library [id] of a problem, with its icon for an app or with
     * the library. [FEEDBACK_OPEN] open ones a library, [FEEDBACK_PER_DAY] a day; the same text again is the one there is.
     */
    private fun writeFeedback(c: Call, id: String) {
        val s = active(user(c))
        val l = visible(id)
        if (owns(s, l)) throw Rejected("own_library", 403)
        if (l.feedbackOff) throw Rejected("feedback_off", 403)
        val o = Json.obj(c.body(16 shl 10)) ?: throw Rejected("bad_request")
        val text = Safe.text(o.str("text"), Feedback.TEXT_MAX + 1, multiline = true).trim()
        if (text.none { it.isLetterOrDigit() || Character.isSurrogate(it) }) throw Rejected("bad_request")
        if (text.length > Feedback.TEXT_MAX) throw Rejected("too_long")
        val app = o.str("package")
        if (app.isNotEmpty() && !Safe.isPackage(app)) throw Rejected("bad_request")
        val name = if (app.isEmpty()) "" else Safe.text(o.str("name"), Feedback.NAME_MAX).trim().ifEmpty { app }
        if ((store.profile(s.userId)?.deleteAt ?: 0L) > 0) throw Rejected("account_deleting", 409)
        val f = store.addFeedback(l.id, s.userId) { mine ->
            val open = mine.filter { it.library == l.id && it.state.open }
            open.firstOrNull { it.text == text && it.app == app }?.let { return@addFeedback it }
            if (open.size >= FEEDBACK_OPEN) throw Rejected("too_much_feedback", 409)
            limiter.check("feedback:" + s.userId, FEEDBACK_PER_DAY, 86_400_000)
            Feedback(store.newId(), l.id, s.userId, text, app, name, l.version, store.stamp())
        }
        c.json(201, mapOf("feedback" to feedbackJson(f, 0)))
    }

    /** The feedback on library [l], for its author: figures and, with [rows], what was written, never by whom and only on which day. */
    private fun inboxJson(l: Library, looked: Long, rows: Boolean = true): Map<String, Any?> {
        val all = store.feedbackFor(l.id)
        val open = all.filter { it.state.open }
        return linkedMapOf<String, Any?>("library" to l.id, "libraryName" to l.name, "translations" to namesOf(l), "on" to !l.feedbackOff, "open" to open.size, "new" to open.count { it.at > looked },
            "fixed" to all.count { it.state.status == "fixed" }, "confirm" to all.count { it.state.maybe != null }).apply {
            if (rows) put("feedback", all.take(POOL_MAX).map { f ->
                linkedMapOf<String, Any?>("id" to f.id, "text" to f.text, "name" to f.name, "package" to f.app, "day" to f.at / 86_400_000, "libraryVersion" to f.version,
                    "status" to f.state.status.ifEmpty { "open" }, "version" to f.state.version, "reason" to f.state.reason,
                    "icons" to if (f.app.isEmpty()) emptyList() else iconsOf(l, f.app)).apply { f.state.maybe?.let { put("maybe", mapOf("version" to it.version)) } }
            })
        }
    }

    /** `GET`: the feedback on [s]'s library [id]. */
    private fun inbox(c: Call, id: String) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        c.json(200, inboxJson(ownPool(s, id), store.inboxSeen(s.userId)))
    }

    /** [s]'s libraries with the figures of their feedback: those others see, and any with feedback. */
    private fun myInboxes(c: Call) {
        val s = user(c)
        limiter.check("me:" + s.userId, 300, 60_000)
        val looked = store.inboxSeen(s.userId)
        c.json(200, mapOf("inboxes" to inboxes(s, looked)))
    }

    private fun inboxes(s: Session, looked: Long) = store.byOwnerId(s.userId, s.login).sortedByDescending { it.updated }
        .filter { listed(it) || store.feedbackFor(it.id).isNotEmpty() }.map { inboxJson(it, looked, rows = false) }

    /** `PUT {"on"}`: whether [s]'s library [id] takes feedback (what was written stays). */
    private fun takeFeedback(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("visibility:" + s.userId, 100, 86_400_000)
        val on = Json.obj(c.body(256))?.get("on") as? Boolean ?: throw Rejected("bad_request")
        ownPool(s, id)
        val l = store.update(id) { it.copy(feedbackOff = !on) } ?: throw Rejected("not_found", 404)
        c.json(200, inboxJson(l, store.inboxSeen(s.userId)))
    }

    /**
     * `{"id" or "ids", "action", "reason"?}`: [s] answers feedback on their library [id]: "fix", "decline" ("reason": why),
     * "reopen", "delete", "keep" (a new version didn't fix it), or "undo" for the answer before.
     */
    private fun answerFeedback(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("feedback-answer:" + s.userId, 300, 3_600_000)
        val o = Json.obj(c.body(64 shl 10)) ?: throw Rejected("bad_request")
        val l = ownPool(s, id)
        val ids = o.list("ids").filterIsInstance<String>().take(POOL_MAX).ifEmpty { listOf(o.str("id")) }
        answerFeedback(l, ids, o.str("action"), reasonOf(o.str("reason")))
        c.json(200, inboxJson(l, store.inboxSeen(s.userId)))
    }

    private fun answerFeedback(l: Library, ids: List<String>, action: String, why: String) {
        val now = store.stamp()
        if (action != "undo" && FeedbackState().answered(action, l.version, now) == null) throw Rejected("bad_request")
        val done = ids.count { if (action == "undo") store.undoFeedback(l.id, it) else store.answerFeedback(l.id, it) { f -> f.state.answered(action, l.version, now, why) } }
        if (done == 0) throw Rejected("not_found", 404)
    }

    /**
     * `{"reason", "note"}`: [s] reports why their wish or feedback [id] was declined ([WishState.reason]). It is filed with
     * the library's reports, what was written quoted in it; it never hides the library by itself.
     */
    private fun reportAnswer(c: Call, id: String, wish: Boolean) {
        val s = active(user(c))
        limiter.check("report:" + s.userId, 30, 86_400_000)
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        val reason = o.str("reason").takeIf { it in NAME_REASONS } ?: throw Rejected("bad_request")
        val note = Safe.text(o.str("note"), Limits.DESCRIPTION_MAX, multiline = true)
        if (reason == "other" && note.isBlank()) throw Rejected("note_required", 400)
        val (library, said) = (if (wish) store.wish(id)?.takeIf { it.userId == s.userId }?.let { it.library to it.state.reason }
            else store.feedback(id)?.takeIf { it.userId == s.userId }?.let { it.library to it.state.reason }) ?: throw Rejected("not_found", 404)
        if (said.isEmpty() || store.get(library) == null) throw Rejected("not_found", 404)
        stats.add("report")
        store.reportAnswer(Report(library, s.login, reason, listOf("“$said”", note).filter { it.isNotBlank() }.joinToString("\n"), System.currentTimeMillis(), s.userId, counts = false))
        c.send(204, null, ByteArray(0))
    }

    /** `{"id", "reason", "note"}`: [s] reports feedback on their library [id] to the admins, who alone see whose it is; it leaves the author's list. */
    private fun reportFeedback(c: Call, id: String) {
        val s = active(user(c))
        limiter.check("report:" + s.userId, 30, 86_400_000)
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        val l = ownPool(s, id)
        val reason = o.str("reason").takeIf { it in REVIEW_REASONS } ?: throw Rejected("bad_request")
        val note = Safe.text(o.str("note"), Limits.DESCRIPTION_MAX, multiline = true)
        if (reason == "other" && note.isBlank()) throw Rejected("note_required", 400)
        val f = store.feedbackFor(id).firstOrNull { it.id == o.str("id") } ?: throw Rejected("not_found", 404)
        stats.add("report")
        store.report(Report(Store.feedbackKey(f.id), s.login, reason, note, System.currentTimeMillis(), s.userId, counts(s), Store.subject(f.text)), f.text)
        store.answerFeedback(id, f.id, final = true) { it.state.answered("delete", l.version, store.stamp()) }
        c.json(200, inboxJson(l, store.inboxSeen(s.userId)))
    }

    /** `{"action": "done"}`: an admin has looked at what was reported of feedback [id]. */
    private fun adminFeedback(c: Call, id: String) {
        val s = admin(user(c))
        if (Json.obj(c.body(4096))?.str("action") != "done") throw Rejected("bad_request")
        feedbackLookedAt(s, id)
        c.send(204, null, ByteArray(0))
    }

    private fun feedbackLookedAt(s: Session, id: String) {
        val f = store.feedback(id) ?: throw Rejected("not_found", 404)
        store.get(f.library)?.let { if (owns(s, it)) throw Rejected("own_library", 403) }
        mayModerate(s, f.userId)
        if (!store.feedbackReviewed(id)) throw Rejected("not_found", 404)
        audited(s, "feedback:done", id)
    }

    // ---- the site owner and the admins they appoint ------------------------------------------------------------------

    /**
     * The admins: the site owner, the configuration's admins, and those the owner asked ([Appointment]: "accepted" 0 while
     * they haven't agreed). "canAppoint": whether the asker is the owner.
     */
    private fun adminAdmins(c: Call) = c.json(200, adminsList(admin(user(c))))

    /** What [adminAdmins] answers to admin [s] (the web page shows the same). */
    private fun adminsList(s: Session): Map<String, Any?> {
        val logins = store.logins()
        val fixed = (listOf(ownerKey()) + config.admins).map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { k ->
            val id = k.toLongOrNull() ?: logins.entries.firstOrNull { it.value.equals(k, ignoreCase = true) }?.key ?: 0L
            linkedMapOf<String, Any?>("user" to id, "login" to (logins[id] ?: k), "role" to (if (isOwner(id, logins[id] ?: k)) "owner" else "admin"),
                "appointed" to false)
        }
        val appointed = store.appointments().map {
            linkedMapOf<String, Any?>("user" to it.userId, "login" to (logins[it.userId] ?: it.login), "role" to "admin", "appointed" to true,
                "invited" to it.invited, "accepted" to it.accepted)
        }
        return mapOf("canAppoint" to isOwner(s.userId, s.login), "admins" to fixed + appointed)
    }

    /** `{"login", "action": "invite"|"revoke"}`: the site owner asks someone to be an admin, or ends their appointment. */
    private fun appoint(c: Call) {
        val s = admin(user(c))
        val o = Json.obj(c.body(4096)) ?: throw Rejected("bad_request")
        appointAdmin(s, o.str("login"), o.str("action"))
        c.send(204, null, ByteArray(0))
    }

    /**
     * The site owner [s] asks user [login] (someone the server knows) to be an admin: they become one only once they agree
     * ([answerAppointment]). "revoke": an invitation withdrawn or an appointment ended. Admins of the configuration are
     * changed there.
     */
    private fun appointAdmin(s: Session, login: String, action: String) {
        if (!isOwner(s.userId, s.login)) throw Rejected("not_owner", 403)
        val name = login.trim().removePrefix("@")
        // (An appointment to end is found by the name it is listed under, whoever goes by that name now.)
        val uid = (if (action == "revoke") store.appointments().firstOrNull { it.login.equals(name, ignoreCase = true) }?.userId else null)
            ?: store.holder(name) ?: throw Rejected("not_found", 404)
        val known = store.people()[uid].orEmpty()
        if (uid == s.userId) throw Rejected("self", 403)
        when (action) {
            "invite" -> {
                if (isAdminUser(uid, known) || store.appointment(uid) != null) throw Rejected("already_admin", 409)
                if (store.banned(uid)) throw Rejected("not_found", 404)
                audited(s, "admin:invite", known)
                store.putAppointment(Appointment(uid, known, System.currentTimeMillis()))
            }
            "revoke" -> {
                store.appointment(uid) ?: throw Rejected("not_found", 404)
                audited(s, "admin:revoke", known)
                store.removeAppointment(uid)
            }
            else -> throw Rejected("bad_request")
        }
    }

    /** `{"action": "accept"|"decline"|"resign"}`: the person the site owner asked answers, or an appointed admin steps down. */
    private fun answerAppointment(c: Call) {
        val s = user(c)
        val o = Json.obj(c.body(1024)) ?: throw Rejected("bad_request")
        answerAppointment(s, o.str("action"))
        c.send(204, null, ByteArray(0))
    }

    private fun answerAppointment(s: Session, action: String) {
        val a = store.appointment(s.userId) ?: throw Rejected("not_found", 404)
        val now = System.currentTimeMillis()
        when (action) {
            "accept" -> {
                active(s)
                if (a.accepted > 0) throw Rejected("already_admin", 409)
                store.putAppointment(a.copy(login = s.login, accepted = now))
                store.audit(AdminAction(now, s.userId, "admin:accept", s.login))
            }
            "decline", "resign" -> {
                store.removeAppointment(s.userId)
                if (a.accepted > 0) store.audit(AdminAction(now, s.userId, "admin:resign", s.login))
            }
            else -> throw Rejected("bad_request")
        }
    }

    // ---- development stand-in for GitHub ---------------------------------------------------------------------------

    /** The stand-in's repositories by id (development only). */
    private val mockRepos = ConcurrentHashMap<Long, String>()

    /** The stand-in's users without a picture (by number). */
    private val mockNoPicture: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** The stand-in's picture of user [id]: a square in a colour of their own, with a lighter one inside. */
    private fun mockPicture(id: Long): ByteArray {
        val side = Pictures.AVATAR_SIDE
        val rgb = ((id * 0x9E3779B1L) ushr 8).toInt() and 0xFFFFFF
        val light = rgb or 0x808080
        val img = java.awt.image.BufferedImage(side, side, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (y in 0 until side) for (x in 0 until side) img.setRGB(x, y, if (x in side / 4 until side * 3 / 4 && y in side / 4 until side * 3 / 4) light else rgb)
        return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun mockRepoJson(full: String): Map<String, Any?> {
        val owner = full.substringBefore('/')
        val id = (full.lowercase().hashCode().toLong() and 0x7fffffff) + 1
        mockRepos[id] = full
        return mapOf("id" to id, "full_name" to full, "private" to full.substringAfter('/').startsWith("private"),
            "owner" to mapOf("login" to owner, "id" to (owner.lowercase().hashCode().toLong() and 0x7fffffff) + 1))
    }

    /** The release zip a test put at dataDir/mock-releases/<owner>/<name>/. */
    private fun mockZip(full: String): File? = File(config.dataDir, "mock-releases/$full").listFiles()?.firstOrNull { it.name.endsWith(".zip") }

    private fun mockGithub(c: Call, p: String) {
        when {
            p.startsWith("/users/") && p.endsWith("/repos") -> {
                val owner = p.removePrefix("/users/").removeSuffix("/repos")
                val dirs = File(config.dataDir, "mock-releases/$owner").listFiles()?.filter { it.isDirectory }.orEmpty()
                if (GithubReleases.parse("$owner/x") == null) return c.error(404, "not_found")
                c.json(200, dirs.sortedBy { it.name }.map { mockRepoJson("$owner/${it.name}") })
            }
            p.startsWith("/repos/") -> {
                val full = GithubReleases.parse(p.removePrefix("/repos/")) ?: return c.error(404, "not_found")
                if (!File(config.dataDir, "mock-releases/$full").isDirectory) return c.error(404, "not_found")
                c.json(200, mockRepoJson(full))
            }
            p.startsWith("/repositories/") -> {
                val parts = p.removePrefix("/repositories/").split('/')
                val full = parts[0].toLongOrNull()?.let { mockRepos[it] } ?: return c.error(404, "not_found")
                val zip = mockZip(full)
                when {
                    parts.size == 1 -> c.json(200, mockRepoJson(full))
                    parts.drop(1) == listOf("releases", "latest") -> {
                        zip ?: return c.error(404, "not_found")
                        val etag = "\"${zip.lastModified()}-${zip.length()}\""
                        c.ex.responseHeaders.add("ETag", etag)
                        if (c.header("If-None-Match") == etag) return c.send(304, null, ByteArray(0))
                        c.json(200, mapOf("id" to zip.lastModified(), "tag_name" to "v" + zip.lastModified(),
                            "assets" to listOf(mapOf("id" to zip.lastModified() + 1, "name" to zip.name, "size" to zip.length()))))
                    }
                    parts.size == 4 && parts[1] == "releases" && parts[2] == "assets" -> {
                        zip ?: return c.error(404, "not_found")
                        c.ex.responseHeaders.add("Location", config.publicUrl + "mock/github/release-files/" + parts[0])
                        c.send(302, null, ByteArray(0))
                    }
                    else -> c.error(404, "not_found")
                }
            }
            p.startsWith("/release-files/") -> {
                val full = p.removePrefix("/release-files/").toLongOrNull()?.let { mockRepos[it] } ?: return c.error(404, "not_found")
                val zip = mockZip(full) ?: return c.error(404, "not_found")
                c.sendFile("application/octet-stream", zip)
            }
            p == "/login/oauth/authorize" -> {
                val q = c.query
                c.html(200, "Mock GitHub", """
                    <h1>Mock GitHub (development)</h1>
                    <form method="get" action="${config.publicUrl}mock/github/approve">
                      <input type="hidden" name="redirect_uri" value="${esc(q["redirect_uri"].orEmpty())}">
                      <input type="hidden" name="state" value="${esc(q["state"].orEmpty())}">
                      <label>User name <input name="user" value="tester"></label>
                      <button type="submit">Authorize</button>
                    </form>
                """.trimIndent())
            }
            p == "/approve" -> {
                val q = c.query
                val user = q["user"].orEmpty()
                val back = q["redirect_uri"].orEmpty()
                // (Back to this server's sign-in callback only: never an address the request names.)
                if (!LOGIN.matches(user) || back != config.publicUrl + "login/callback") return c.error(400, "bad_request")
                c.ex.responseHeaders.add("Location", back + "?" + form("code" to "mock_$user", "state" to q["state"].orEmpty()))
                c.send(302, null, ByteArray(0))
            }
            p == "/login/oauth/access_token" -> {
                val code = parseForm(String(c.body(4096))).getOrDefault("code", "")
                if (!code.startsWith("mock_")) return c.json(200, mapOf("error" to "bad_verification_code"))
                c.json(200, mapOf("access_token" to "mocktoken_" + code.removePrefix("mock_"), "token_type" to "bearer", "scope" to ""))
            }
            // For scripted tests: sign-in requests waiting for a browser (development mode on this machine only).
            p == "/pending" -> c.json(200, mapOf("requests" to logins.values.filter { it.login == null && it.failed == null }.map { it.id }))
            p == "/user" -> {
                val user = c.bearer()?.removePrefix("mocktoken_") ?: return c.error(401, "signed_out")
                if (!LOGIN.matches(user)) return c.error(401, "signed_out")
                // (Users named "new…" have accounts made today.)
                val made = if (user.startsWith("new")) java.time.Instant.now() else java.time.Instant.parse("2020-01-01T00:00:00Z")
                val id = (user.lowercase().hashCode().toLong() and 0x7fffffff) + 1
                // (Users named "nopic…" have no picture GitHub gives out.)
                if (user.startsWith("nopic")) mockNoPicture += id
                c.json(200, mapOf("login" to user, "id" to id, "created_at" to made.toString()))
            }
            p.startsWith("/avatars/u/") -> {
                val id = p.removePrefix("/avatars/u/").toLongOrNull()?.takeIf { it > 0 && it !in mockNoPicture } ?: return c.error(404, "not_found")
                c.send(200, "image/png", mockPicture(id))
            }
            else -> c.error(404, "not_found")
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private fun post(url: String, body: String): String {
        val req = HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString(body))
            .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
            .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(20)).build()
        val r = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (r.statusCode() != 200) throw IOException("HTTP ${r.statusCode()}")
        return r.body()
    }

    private fun get(url: String, token: String): String {
        val req = HttpRequest.newBuilder(URI(url)).GET().header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json").header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(20)).build()
        val r = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (r.statusCode() != 200) throw IOException("HTTP ${r.statusCode()}")
        return r.body()
    }

    /** One request: helpers to read it and to answer it. */
    private inner class Call(val ex: HttpExchange) {
        val method: String = ex.requestMethod.uppercase()
        val path: String = ex.requestURI.rawPath
        val query: Map<String, String> by lazy { parseForm(ex.requestURI.rawQuery.orEmpty()) }
        /**
         * One of a page's pictures (a library's icon or preview, a person's picture). Not one asked for with a body: that
         * may never arrive, and holds a thread meanwhile.
         */
        val picture: Boolean = (method == "GET" || method == "HEAD") && path.startsWith("/files/") && !path.endsWith(".zip") && !hasBody()

        /**
         * Who is asking, for the rate limits (kept in memory only). Behind the reverse proxy on this machine (Caddy)
         * every request comes from the loopback address: the client's is the last one the proxy added; a request
         * from anywhere else can't name an address for itself.
         */
        val ip: String get() {
            val remote = ex.remoteAddress.address
            if (remote.isLoopbackAddress || remote.hostAddress in config.trustedProxies) {
                header("X-Forwarded-For")?.substringAfterLast(',')?.trim()?.takeIf { it.length in 2..45 && it.all { ch -> ch.isLetterOrDigit() || ch == '.' || ch == ':' } }
                    ?.let { return it }
            }
            return remote.hostAddress
        }

        /** [ip] as one client: an IPv6 address by its /64 (one household or server holds a whole /64). */
        val client: String get() = clientOf(ip)

        fun header(name: String): String? = ex.requestHeaders.getFirst(name)

        /** Whether the request comes with a body (one that isn't empty). */
        private fun hasBody(): Boolean = header("Transfer-Encoding") != null || (header("Content-Length")?.trim()?.toLongOrNull() ?: 0L) > 0L

        /** Whether the client has the answer tagged [etag] already ("If-None-Match"). */
        fun has(etag: String): Boolean = matches(header("If-None-Match"), etag)

        /** The answer tagged [etag], which the client [has]: not sent again, kept on as [cache] says. */
        fun unchanged(etag: String, cache: String) {
            ex.responseHeaders.add("ETag", etag)
            ex.responseHeaders.add("Cache-Control", cache)
            send(304, null, ByteArray(0))
        }

        fun bearer(): String? = header("Authorization")?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim()?.takeIf { it.length in 8..200 }

        /** Whether the request's body was read to its end ([body], or an upload saved). */
        var bodyRead = false

        fun body(max: Int): ByteArray = (ex.requestBody.use { moe.shiomi.hometint.format.LibraryZip.readLimited(it, max) } ?: throw Rejected("too_large", 413))
            .also { bodyRead = true }

        fun send(status: Int, type: String?, body: ByteArray) {
            if (type != null) ex.responseHeaders.add("Content-Type", type)
            // (Answered before a body too large to read and drop: the connection ends with this answer, and the client is
            // told so; it would otherwise send its next request on a connection the server is closing. See drainAmount.)
            if (!bodyRead && hasBody() && (header("Transfer-Encoding") != null || (header("Content-Length")?.trim()?.toLongOrNull() ?: 0L) > DRAIN_BYTES))
                ex.responseHeaders.set("Connection", "close")
            // (A HEAD request gets the headers, with the length the body would have, and no body: HttpServer refuses one.)
            if (method == "HEAD") {
                if (body.isNotEmpty()) ex.responseHeaders.set("Content-Length", body.size.toString())
                ex.sendResponseHeaders(status, -1)
                return
            }
            ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
            // (Sent now: an unread body is read and dropped before the exchange ends, and the client gets the answer
            // meanwhile.)
            if (body.isNotEmpty()) ex.responseBody.apply { write(body); flush() }
        }

        /** [f] as the body, read as it is sent (a zip is not held in memory whole). */
        fun sendFile(type: String, f: File) {
            ex.responseHeaders.add("Content-Type", type)
            if (method == "HEAD") {
                ex.responseHeaders.set("Content-Length", f.length().toString())
                ex.sendResponseHeaders(200, -1)
                return
            }
            f.inputStream().use { input ->
                ex.sendResponseHeaders(200, f.length())
                val _ = input.copyTo(ex.responseBody, 64 * 1024)
            }
        }

        fun json(status: Int, o: Any?) {
            ex.responseHeaders.add("Cache-Control", "no-store")
            send(status, "application/json; charset=utf-8", Json.write(o).toByteArray())
        }

        fun error(status: Int, code: String) = json(status, mapOf("error" to code))

        /**
         * A page in the language the browser asks for: [body] gets the text lookup (plain text: escape it) and returns
         * HTML. The same address can answer in another language, so caches are told it varies with Accept-Language.
         */
        fun page(status: Int, title: String, doc: Boolean = false, body: ((String) -> String) -> String) {
            val language = chosenLang(this) ?: messages.pick(header("Accept-Language"))
            ex.responseHeaders.add("Vary", "Accept-Language, Cookie")
            val lang = web.Lang(language)
            val inner = body { key -> messages.text(language, key) }
            // (A sheet on the page, as the other pages are made; its form may go on to GitHub, the page is never cached.)
            webHtml(status, web.page(lang, title, if (doc) """<main class="page doc"><article class="sheet doc">$inner</article></main>"""
                else """<main class="page step"><section class="sheet step">$inner</section></main>""", bare = true), language,
                formTo = githubOrigin, noStore = true)
        }

        /** GitHub's origin (or the stand-in's), where a sign-in's form goes on to. */
        private val githubOrigin: String get() = runCatching { java.net.URI(config.githubBase).let { "${it.scheme}://${it.authority}" } }.getOrDefault("")

        /** A page of [Web]: its own stylesheet and script only, pictures from this server. */
        fun webHtml(status: Int, page: String, language: String, formTo: String = "", noStore: Boolean = false) {
            ex.responseHeaders.add("Content-Security-Policy",
                "default-src 'none'; style-src 'self'; img-src 'self'; script-src 'self'; connect-src 'self'; form-action 'self'${if (formTo.isEmpty()) "" else " $formTo"}; base-uri 'none'; frame-ancestors 'none'")
            // (A page for someone signed in carries their name and form token: for their browser's cache only.)
            ex.responseHeaders.add("Cache-Control", if (noStore) "no-store" else if (webSecret(this) != null) "private, no-cache" else "no-cache")
            // ("same-origin": nothing about the page goes to other sites, and forms posted to this one say where they
            // come from. With "no-referrer" browsers send "Origin: null", which webChange refuses.)
            ex.responseHeaders.add("Referrer-Policy", "same-origin")
            ex.responseHeaders.add("Content-Language", language)
            if (status == 200 && method == "GET") countPage()
            send(status, "text/html; charset=utf-8", page.toByteArray())
        }

        /**
         * A page opened, for the admins' overview ([Stats]): its kind, whether a program fetched it, and the site that
         * linked here (its host). Admins' own pages don't count.
         */
        private fun countPage() {
            val p = path
            val kind = when {
                p == "/admin" || p.startsWith("/admin/") -> return
                p == "/" -> if (query["q"].isNullOrBlank()) "home" else "search"
                p.startsWith("/library/") -> "library"
                p.startsWith("/user/") -> "author"
                p == "/authors" -> "authors"
                p == "/privacy" || p == "/rules" || p == "/regions" -> "policy"
                p == "/me" || p.startsWith("/me/") || p == "/account" || p == "/saved" -> "account"
                p == "/sign-in" || p.startsWith("/login/") -> "sign-in"
                else -> "other"
            }
            if (Stats.robot(header("User-Agent"))) return stats.add("page:robot")
            stats.add("page:$kind")
            val own = setOfNotNull(runCatching { java.net.URI(config.publicUrl).host }.getOrNull(), header("Host")?.substringBefore(':'))
                .map { it.lowercase().removePrefix("www.") }.toSet()
            Stats.referrer(header("Referer"), own)?.let { stats.add("ref:$it") }
        }

        fun html(status: Int, title: String, body: String, language: String = Messages.DEFAULT) {
            val github = runCatching { java.net.URI(config.githubBase).let { "${it.scheme}://${it.authority}" } }.getOrDefault("")
            ex.responseHeaders.add("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self' $github; frame-ancestors 'none'")
            ex.responseHeaders.add("Cache-Control", "no-store")
            ex.responseHeaders.add("Referrer-Policy", "same-origin")
            val dir = if (language in Messages.RTL) "rtl" else "ltr"
            val page = """<!doctype html><html lang="${esc(language)}" dir="$dir"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>${esc(title)}</title><style>body{font-family:system-ui,sans-serif;max-width:36rem;margin:2rem auto;padding:0 1rem;line-height:1.5}
                a.button,button{display:inline-block;padding:.7rem 1.2rem;border-radius:2rem;background:#4F5BD5;color:#fff;text-decoration:none;border:0;font-size:1rem}
                input{font-size:1rem;padding:.4rem}</style></head><body>$body<p><a href="${esc(config.publicUrl)}">${esc(config.name)}</a></p></body></html>"""
            send(status, "text/html; charset=utf-8", page.toByteArray())
        }
    }

    companion object {
        private const val LOGIN_MS = 10 * 60 * 1000L
        /** How long GitHub's answer waits for the app to come back with it. */
        private const val CODE_MS = 3 * 60 * 1000L
        private const val REDEEM_TRIES = 5
        private const val LOGIN_COOKIE = "ht_login"
        private const val LANG_COOKIE = "ht_lang"
        /** The privacy policy's versions: its resource and its name in its own language. */
        private val POLICIES = linkedMapOf(
            "zh" to ("privacy/PRIVACY.zh-Hans.md" to "简体中文"),
            "zh-Hant" to ("privacy/PRIVACY.zh-Hant.md" to "繁體中文"),
            "en" to ("privacy/PRIVACY.md" to "English"),
            "ja" to ("privacy/PRIVACY.ja.md" to "日本語"),
        )
        /** The line of links to a document's other languages under its title in the repository (docs/PRIVACY.md). */
        private val DOC_LANGS = Regex("""(\*\*|\[)(English|简体中文|繁體中文|日本語).* · .*\.md\).*""")
        /** The community rules' versions (docs/RULES*.md). */
        private val RULES_DOCS = linkedMapOf(
            "zh" to ("privacy/RULES.zh-Hans.md" to "简体中文"),
            "zh-Hant" to ("privacy/RULES.zh-Hant.md" to "繁體中文"),
            "en" to ("privacy/RULES.md" to "English"),
            "ja" to ("privacy/RULES.ja.md" to "日本語"),
        )
        /** A web sign-in's session (HttpOnly, SameSite=Lax, Secure on https). */
        private const val SESSION_COOKIE = "ht_session"
        /** Where a web sign-in may come back to: this site's own pages only (the admins' pages: /admin and below it). */
        private val WEB_NEXT = Regex("/(me(/(reviews|written|stats|(wishes|feedback)(/[0-9a-z-]{1,40})?))?|admin(/[a-z-]{1,20}(/[0-9A-Za-z-]{1,40})?)?|account|saved|authors|library/[0-9a-z-]{1,40}(/reviews)?|user/[A-Za-z0-9-]{1,39})?")

        /** How many of an uploader's other libraries a library's page lists. */
        private const val MORE_FROM = 6

        /** The most cards a web list shows at once. */
        private const val SHOWN_MAX = 960
        /** base64url(SHA-256(verifier)), no padding (RFC 7636 S256). */
        private val CHALLENGE = Regex("[A-Za-z0-9_-]{43}")
        private val VERIFIER = Regex("[A-Za-z0-9_-]{43,128}")
        /** The app's own link scheme: a reverse domain name (RFC 8252 §7.1), e.g. its package name. */
        private val APP_SCHEME = Regex("[a-z][a-z0-9]*(\\.[a-z][a-z0-9_]*){2,}")

        fun challengeOf(verifier: String): String = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        private const val USER_AGENT = "HomeTint-Community-Server"
        private val LOGIN = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?")
        /**
         * The privacy policy's and the Usage Policy's version (their "last updated" date): raised with every change
         * that people must agree to again (docs/PRIVACY*.md, docs/RULES*.md).
         */
        private const val POLICIES_VERSION = "2026-12-31"
        /** What a library is reported for, and taken down for. */
        internal val REASONS = setOf("copyright", "inappropriate", "broken", "other")
        /** Rules an account is banned for: those a library breaks, or breaking them again and again. */
        private val ACCOUNT_RULES = REASONS + "repeated"
        /** How long after a decision it may be appealed. */
        private const val APPEAL_MS = 30L * 86_400_000
        /** How long a library taken down counts against its uploader. */
        private const val STRIKE_MS = 365L * 86_400_000
        /** How long the zips of deleted (replaced, expired) libraries are kept for admins ([KeptCopy]). */
        private const val KEPT_MS = 30L * 86_400_000
        /** What a user's libraries and the copies kept of their deleted ones take at most, in quotas. */
        private const val KEPT_QUOTAS = 5L
        /** What a display name is removed for. */
        private val NAME_REASONS = setOf("inappropriate", "other")
        /** What a review is reported for, and removed for. */
        internal val REVIEW_REASONS = setOf("spam", "inappropriate", "other")
        /** A review's words: characters and lines at most (a rating needs none). */
        internal const val REVIEW_MAX = 500
        internal const val REVIEW_LINES = 10
        private const val REVIEWS_PAGE = 50
        /** Open wishes a person may have in one library, and wishes they may make a day. */
        internal const val WISHES_OPEN = 20
        internal const val WISHES_PER_DAY = 20
        /** Open feedback a person may have on one library, and feedback they may write a day. */
        internal const val FEEDBACK_OPEN = 10
        internal const val FEEDBACK_PER_DAY = 20
        /** How long a wish or feedback taken back can come back, and how many are held for it; how long one stays after it was answered. */
        private const val WISH_UNDO_MS = 10L * 60_000
        private const val WISH_UNDO_MAX = 5000
        private const val WISH_KEEP_MS = 365L * 86_400_000
        /** Rows of a library's wishes sent at most; wishes one report names; other libraries named for an app, zips read to find them. */
        private const val POOL_MAX = 500
        private const val WISH_REPORTS = 20
        private const val OTHERS_MAX = 3
        private const val OTHERS_READ = 8
        /** The days an author's own figures cover ([myStats]). */
        private const val STATS_SPAN = 30L
        /** What a user is reported for: their profile's text (as a name is removed for), or their picture. */
        private val USER_REPORT_REASONS = NAME_REASONS + "avatar"
        /** How long an account ban is kept after the account is deleted. */
        private const val BAN_RECORD_MS = 365L * 86_400_000
        private const val APPEAL_MAX = 2000
        /** Longest a report nobody dealt with is kept. */
        private const val REPORT_MS = 365L * 86_400_000
        private const val NOTE_MAX = 1000
        /** Uploads checked side by side, in all. */
        private const val UPLOADS_AT_ONCE = 4
        /** Uploads arriving side by side, in all. */
        private const val UPLOADS_RECEIVING = 12
        /** Threads requests are handled on, and requests waiting for one; connections the JDK server takes at once. */
        private const val THREADS = 64
        private const val WAITING = 256
        private const val MAX_CONNECTIONS = 400
        /** Requests one client has under way at once (beyond: 503 "busy"). */
        private const val CLIENT_AT_ONCE = 8
        /** Pictures being sent at once, to one client and in all (beyond: 503 "busy"; web.js asks again): fewer than [THREADS]. */
        internal const val PICTURES_PER_CLIENT = 40
        private const val PICTURES_AT_ONCE = 48
        /** Zips being sent at once, to one client and in all (beyond: 503 "busy"). */
        private const val DOWNLOADS_PER_CLIENT = 3
        /** Lines in each of the overview's lists (sites, app versions, libraries, authors). */
        private const val TOP_MAX = 20
        /** People, and libraries, an admin's search shows at most. */
        private const val SEARCH_MAX = 50
        private const val AUDIT_PAGE_MAX = 200
        /**
         * Most of an unread request body read and dropped after the answer (see drainAmount in [start]): the largest body
         * read whole (a payment code), and a little more.
         */
        internal const val DRAIN_BYTES = Pictures.CODE_BYTES_MAX + (64 shl 10)
        private const val DOWNLOADS_AT_ONCE = 24
        /** The slowest an answer may be read, in bytes a second (beyond, it is broken off: see [start]). */
        private const val MIN_SEND_RATE = 16L shl 10
        /** The slowest a request may arrive, in bytes a second, for the largest upload (see [requestSeconds]). */
        private const val MIN_RECEIVE_RATE = 32L shl 10

        /**
         * How long a request may take to arrive, in seconds ("sun.net.httpserver.maxReqTime"): the largest upload
         * ([maxZipBytes]) at [MIN_RECEIVE_RATE], plus two minutes; five minutes at least.
         */
        internal fun requestSeconds(maxZipBytes: Long): Long = maxOf(300L, 120 + maxZipBytes / MIN_RECEIVE_RATE)
        /** Zips a signed-in user may download a day (their bytes are limited too: [ServerConfig.userBytesPerDay]). */
        private const val USER_DOWNLOADS_PER_DAY = 500
        /** The day's library bytes: to everyone in all, and to signed-out visitors in all (kept in dataDir/traffic.json). */
        private const val ALL = "total"
        private const val ANONYMOUS = "all"
        /** A contact from the web's form: keeps the label it has (see [contact]). */
        private const val FROM_LINE = "fromLine"
        /** Free space an upload leaves at least (beyond it the server takes no more). */
        private const val MIN_FREE_BYTES = 2L shl 30
        /** Longest name shown for a user. */
        const val NAME_MAX = 40
        /** A bio's length and lines at most. */
        const val BIO_MAX = 300
        private const val BIO_LINES = 6
        /** Ways to reach a user at most. */
        const val CONTACTS_MAX = Contacts.MAX_ENTRIES
        /** The catalog's size from which no more libraries are added to it: apps read 4 MiB (the rest is for new versions). */
        private const val CATALOG_FULL = (4 shl 20) - (256 shl 10)
        /** The size new versions may bring it to, and that of the list of its libraries' apps: a little less than apps read. */
        private const val CATALOG_MOST = (4 shl 20) - (64 shl 10)
        /** Authors one may follow. */
        private const val FOLLOW_MAX = 1000
        /** Authors in one answer at most. */
        private const val AUTHORS_PAGE = 100
        /** How authors may be ranked. */
        private val AUTHOR_SORTS = setOf("popular", "likes", "downloads", "followers", "libraries", "new")
        /** How often a linked repository is asked about its latest release. */
        private const val REPO_EVERY_MS = 6L * 3_600_000
        /** Different people's downloads counted a day at most (each a few dozen bytes in memory). */
        private const val DOWNLOADERS_MAX = 500_000
        /**
         * What a visitor from where the service is not offered can still open: the policies, how the server describes
         * itself, and what a user needs to exercise their rights over what is already here (signing in, their data and its
         * export, deleting their account, libraries, reviews and anything else of theirs, unlinking a repository, appealing).
         */
        private val REGION_FREE = setOf("/privacy", "/rules", "/web.css", "/web.js", "/api/v1/info", "/language", "/sign-in", "/sign-out", "/me",
            "/login/callback", "/favicon.svg", "/account", "/me/export", "/me/delete-account", "/web/delete-account", "/web/restore-account", "/web/profile",
            "/web/avatar-delete", "/me/written", "/regions")

        private fun regionFree(m: String, p: String): Boolean = p in REGION_FREE ||
            (m == "GET" && p in setOf("/api/v1/me", "/api/v1/me/export", "/api/v1/me/written", "/api/v1/me/wishes", "/api/v1/me/feedback")) ||
            // (Every DELETE takes back something of the user's own.)
            m == "DELETE" ||
            (m == "POST" && (p == "/api/v1/me/restore" || p == "/api/v1/logout" || p == "/api/v1/login" || p.startsWith("/api/v1/login/") ||
                (p.startsWith("/api/v1/decisions/") && p.endsWith("/appeal")) || p.startsWith("/login/") ||
                p.startsWith("/web/delete/") || p.startsWith("/web/appeal/") || p.startsWith("/web/repo-unlink/") ||
                p.startsWith("/web/review-delete/") || p.startsWith("/web/review-reply-delete/"))) ||
            (m == "GET" && (p.startsWith("/login/") || p.startsWith("/me/delete/")))

        /**
         * Whether [asked] ("If-None-Match": one tag or several) names [etag]. A tag marked weak ("W/") counts as well: a
         * proxy that compresses an answer marks its tag so.
         */
        internal fun matches(asked: String?, etag: String): Boolean = asked.orEmpty().split(',').any { it.trim().removePrefix("W/") == etag }

        /** An address as one client: an IPv6 address by its first 64 bits, an IPv4 one as it is. */
        fun clientOf(ip: String): String {
            if (!ip.contains(':') || ip.contains('.')) return ip
            val b = runCatching { java.net.InetAddress.getByName(ip).address }.getOrNull()?.takeIf { it.size == 16 } ?: return ip
            return (0 until 8 step 2).joinToString(":") { "%x".format(((b[it].toInt() and 0xff) shl 8) or (b[it + 1].toInt() and 0xff)) } + "::/64"
        }

        /** Calls to GitHub's API an hour at most, for everything together (its limit for the app is 5000). */
        private const val GITHUB_PER_HOUR = 3000
        /** An email address: plain ASCII, as most mail systems take it. */

        /** Longest support page link kept. */
        private const val LINK_MAX = 300
        private val SHA = Regex("[0-9a-f]{64}")
        private val CODE_FILE = Regex("code-([0-9a-f]{64})\\.png")
        private val AVATAR_FILE = Regex("avatar-([0-9a-f]{64})\\.png")
        /** How often a user's GitHub picture is fetched again (a failed try too). */
        private const val AVATAR_REFRESH_MS = 86_400_000L
        /** Pictures a user may upload a day. */
        private const val AVATARS_PER_DAY = 10
        /** Largest side of a picture the app sends (it crops and scales its own first); the smallest is [Pictures]' 64. */
        private const val AVATAR_UPLOAD_SIDE = 512

        fun esc(s: String): String = buildString {
            for (ch in s) when (ch) {
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '&' -> append("&amp;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }

        fun form(vararg pairs: Pair<String, String>): String =
            pairs.joinToString("&") { (k, v) -> URLEncoder.encode(k, Charsets.UTF_8) + "=" + URLEncoder.encode(v, Charsets.UTF_8) }

        /** A query string or form body; a malformed one (a bad %-escape) is the client's error, not the server's. */
        fun parseForm(s: String): Map<String, String> = s.split('&').filter { it.isNotEmpty() }.associate {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            try {
                URLDecoder.decode(k, Charsets.UTF_8) to URLDecoder.decode(v, Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                throw Rejected("bad_request")
            }
        }

        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        /** What an admin tells the user with a decision for [rule]: needed when the rule alone ("other") says nothing. */
        private fun said(rule: String, note: String): String {
            val text = Safe.text(note, NOTE_MAX, multiline = true).trim()
            if (rule == "other" && text.isEmpty()) throw Rejected("note_required", 400)
            return text
        }

        /**
         * Library [id] taken down for [rule] (one of [REASONS]; [note], what its uploader is told): a decision they see and
         * may appeal; hidden, not deleted (its files, likes and favourites stay), shown again as it was when the decision
         * is reversed; its reports are done. The one way moderation removes a library, for admins (the API, the web page)
         * and for the operator (Main's "takedown"): no one but its uploader deletes one.
         */
        internal fun takeDown(store: Store, id: String, rule: String, note: String): Decision {
            val l = store.get(id) ?: throw Rejected("not_found", 404)
            if (rule !in REASONS) throw Rejected("bad_request")
            if (store.libraryBan(id) != null) throw Rejected("already_banned", 409)
            val d = Decision(store.newId(), "library", l.ownerId, l.owner, id, l.name, rule, said(rule, note), System.currentTimeMillis(), sha = l.sha256, print = l.print)
            store.addDecision(d)
            store.update(id) { it.copy(hidden = true) }
            store.clearReports(id)
            return d
        }
    }
}

/**
 * Publishes zip [tmp] (SHA-256 [sha], [size] bytes) for [owner] ([ownerId]): checked ([Validator]), its previews and
 * itself moved into the files, its library put in the catalog, replacing [replace] (which keeps its likes and its
 * places in favourites); hidden from the start, for an admin to look at first, when [hide] says so of what was checked
 * (it may refuse it by throwing). [private]: only its uploader sees it, or everyone; null: as [replace] is by then. For
 * uploads, and for an operator adding one by hand (Main's "add").
 */
internal fun publish(store: Store, config: ServerConfig, tmp: File, sha: String, size: Long, owner: String, ownerId: Long,
                     replace: Library?, private: Boolean?, hide: (Checked) -> Boolean = { false }): Library {
    val checked = Validator.check(tmp)
    // A new version says so: installed copies are told of it only by a higher version.
    if (replace != null && replace.version.isNotEmpty() &&
        (checked.info.version.isEmpty() || (moe.shiomi.hometint.format.Versions.compare(checked.info.version, replace.version) ?: 1) <= 0)) {
        throw Rejected("version_not_higher", 409)
    }
    // (Hidden from the start when [hide] says so: never in the catalog before an admin saw it. It may refuse by throwing.)
    val hidden = hide(checked)
    // Files on the disk first, moved in with the library in one step ([Store.publish]).
    val files = ArrayList<Pair<File, String>>()
    try {
        checked.previews.forEachIndexed { i, (ext, bytes) ->
            val f = File.createTempFile("preview", ".tmp", store.files)
            files += f to "$sha-$i.$ext"
            f.writeBytes(bytes)
            Store.sync(f)
        }
        Store.sync(tmp)
        files += tmp to "$sha.zip"
        // (What the version before had icons for: read before its zip goes, and only when a wish or feedback waits for it.)
        val before = if (replace != null && store.waitsForVersion(replace.id)) LibraryApps.read(File(store.files, replace.sha256 + ".zip")) else null
        val lib = publishChecked(store, config, checked, files, sha, size, owner, ownerId, replace, private, hidden)
        if (before != null) LibraryApps.read(File(store.files, "$sha.zip"))?.let {
            store.detectWishes(lib.id, lib.version, before, it)
            store.detectFixes(lib.id, lib.version, before, it)
        }
        return lib
    } finally {
        // (Not moved in, for whatever reason: gone. The upload's own file is its caller's.)
        files.forEach { (f, _) -> if (f != tmp) f.delete() }
    }
}

private fun publishChecked(store: Store, config: ServerConfig, checked: Checked, files: List<Pair<File, String>>, sha: String, size: Long,
                           owner: String, ownerId: Long, replace: Library?, private: Boolean?, hidden: Boolean): Library {
    val previews = files.map { it.second }.filter { it != "$sha.zip" }
    val now = System.currentTimeMillis()
    val info = checked.info
    val lib = Library(
        id = replace?.id ?: store.newId(), owner = owner, ownerId = ownerId, name = info.name ?: throw Rejected("no_name"),
        author = info.author, description = info.description, translations = withinBudget(info.translations),
        license = info.license, homepage = info.homepage, version = info.version, mono = checked.mono,
        color = checked.color, size = size, sha256 = sha, previews = previews, previewKinds = checked.kinds,
        created = replace?.created ?: now, updated = now,
        // (Hidden by reports or an admin stays hidden: only an admin shows it again.)
        hidden = hidden || replace?.hidden == true,
        print = checked.print,
    )
    // (Asked again of the library as it is when the new version takes its place: made private while a release was fetched
    // or an upload arrived, it stays private.)
    fun seen(was: Library?) = withVisibility(lib, was, private ?: (was?.private == true), config.privateDays, now)
    return store.publish(files, seen(replace), replace, ::seen) ?: throw Rejected("not_found", 404)
}

/**
 * [lib] as only its uploader sees it ([private]) or everyone, from [now], [was] being the library as it was (null: a new
 * one). Private time adds up over a library's life, [privateDays] in all, then it is deleted: made public and private
 * again, it is not given its days anew ([Rejected] "private_used_up" once none are left); a new version of a private
 * library keeps its time.
 */
internal fun withVisibility(lib: Library, was: Library?, private: Boolean, privateDays: Int, now: Long): Library {
    val used = when {
        was == null -> 0L
        was.private && was.privateSince > 0 -> was.privateUsed + (now - was.privateSince).coerceAtLeast(0)
        else -> was.privateUsed
    }
    if (!private) return lib.copy(private = false, expires = 0, privateSince = 0, privateUsed = used)
    if (was != null && was.private) return lib.copy(private = true, expires = was.expires, privateSince = was.privateSince, privateUsed = was.privateUsed)
    val left = privateDays * 86_400_000L - used
    if (left <= 0) throw Rejected("private_used_up", 409)
    return lib.copy(private = true, expires = now + left, privateSince = now, privateUsed = used)
}

/**
 * [translations] up to [TRANSLATIONS_BUDGET] characters in all (in their order; the rest left out): every library's are
 * sent to every app with the catalog, which apps refuse beyond a few megabytes.
 */
private fun withinBudget(translations: Map<String, LocalText>): Map<String, LocalText> {
    var left = TRANSLATIONS_BUDGET
    val out = LinkedHashMap<String, LocalText>()
    for ((tag, t) in translations) {
        val size = tag.length + (t.name?.length ?: 0) + (t.description?.length ?: 0)
        if (size > left) break
        left -= size
        out[tag] = t
    }
    return out
}

private const val TRANSLATIONS_BUDGET = 6000

