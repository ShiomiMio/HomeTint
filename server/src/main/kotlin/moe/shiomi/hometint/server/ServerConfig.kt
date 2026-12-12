// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import java.io.File
import java.util.Properties

/**
 * The server's settings: a properties file (server/community.example.properties shows every key), with the GitHub
 * client secret taken from the environment (HOMETINT_GITHUB_SECRET) so it never sits in a file that might be shared.
 */
data class ServerConfig(
    /** Address and port to listen on; behind a reverse proxy that adds HTTPS, keep 127.0.0.1. */
    val bind: String = "127.0.0.1",
    val port: Int = 8787,
    /** Where libraries, previews and the state are kept. */
    val dataDir: File = File("community-data"),
    /** The address users reach the server at, ending in "/": links in the catalog and the GitHub callback use it. */
    val publicUrl: String = "http://127.0.0.1:8787/",
    /** Shown in the app as the source's name. */
    val name: String = "HomeTint Community",
    val githubClientId: String = "",
    val githubClientSecret: String = "",
    /** Development only: a stand-in for GitHub's sign-in at /mock/github, so everything runs without GitHub. */
    val mockGithub: Boolean = false,
    /** GitHub logins that may hide, restore and delete any library and read reports. */
    val admins: Set<String> = emptySet(),
    /**
     * The site owner (a GitHub user number; names only in the development mock): an admin who may also make others
     * admins (each must agree). Empty: the first of [admins].
     */
    val owner: String = "",
    /** The apps (link schemes) sign-ins may return to; empty: any. */
    val apps: Set<String> = emptySet(),
    /** Library bytes a day to signed-out visitors in all (beyond it, they are asked to sign in). */
    val anonymousBytesPerDay: Long = 40L shl 30,
    /**
     * Library bytes a day in all, signed in or not (beyond it, everyone is asked to come back the next day): what keeps
     * the server within its monthly traffic (80 GB a day is 2.5 TB a month, leaving room for pages and pictures).
     */
    val bytesPerDay: Long = 80L shl 30,
    /** Library bytes a day to one signed-in user. */
    val userBytesPerDay: Long = 1L shl 30,
    val maxZipBytes: Long = 25L shl 20,
    val uploadsPerDay: Int = 10,
    val quotaBytes: Long = 200L shl 20,
    /** A library reported by this many different users is hidden until an admin looks at it. */
    val hideAfterReports: Int = 3,
    val sessionDays: Int = 90,
    /** An account asked to be deleted goes after this many days (its libraries are hidden at once; signing in cancels). */
    val deleteAfterDays: Int = 14,
    /**
     * How long a library only its uploader sees stays, its private time added up (the server is not a place to keep files).
     */
    val privateDays: Int = 30,
    /** Who runs this server and how to reach them, for the privacy page; empty: the page names no one (fill it in). */
    val operator: String = "",
    val contact: String = "",
    /** Where the data is kept: a country code ("JP"), told before signing in. */
    val location: String = "",
    /** The moderation numbers ([Moderation]), from a file of the server's own (not published). */
    val moderation: Moderation = Moderation(),
    /**
     * Countries or regions (ISO 3166-1 alpha-2) the service is not offered in: visitors from them get only the policies
     * ([Regions]; needs dataDir/geoip.csv).
     */
    val blockedCountries: Set<String> = emptySet(),
    /**
     * Countries or regions (ISO 3166-1 alpha-2) the service is offered in; empty: everywhere but [blockedCountries].
     * Visitors from elsewhere get only the policies, as from a blocked one ([Regions]; needs dataDir/geoip.csv).
     */
    val allowedCountries: Set<String> = emptySet(),
    /**
     * Addresses of the reverse proxy in front of the server when it isn't on this machine (a container's gateway,
     * say): their X-Forwarded-For is taken as the client's. The loopback address always is.
     */
    val trustedProxies: Set<String> = emptySet(),
    /**
     * Another site's daily visit counts, in [Stats]' file format (the operator's own site, counted by its reverse proxy:
     * server-setup/shiomi-visits), shown to admins in the overview beside the community's own. Read only; null: none.
     */
    val siteVisitsFile: File? = null,
) {
    val githubBase: String get() = if (mockGithub) publicUrl + "mock/github" else "https://github.com"
    val githubApi: String get() = if (mockGithub) publicUrl + "mock/github" else "https://api.github.com"
    /** Where people's GitHub pictures are fetched from ([GithubAvatars]). */
    val githubAvatars: String get() = if (mockGithub) publicUrl + "mock/github/avatars" else "https://avatars.githubusercontent.com"

    fun check() {
        require(publicUrl.endsWith("/")) { "publicUrl must end with /" }
        require(publicUrl.startsWith("https://") || publicUrl.startsWith("http://127.0.0.1") || publicUrl.startsWith("http://localhost")) {
            "publicUrl must be https (http only for this machine)"
        }
        require(mockGithub || (githubClientId.isNotEmpty() && githubClientSecret.isNotEmpty())) {
            "GitHub sign-in needs githubClientId and HOMETINT_GITHUB_SECRET (or mockGithub=true for development)"
        }
        // (The host exactly, and only listening on this machine: "localhost.example.org" is not this machine.)
        val host = runCatching { java.net.URI(publicUrl).host }.getOrNull()
        require(!mockGithub || ((host == "127.0.0.1" || host == "localhost") && (bind == "127.0.0.1" || bind == "localhost"))) {
            "mockGithub is for development on this machine only"
        }
    }

    companion object {
        fun load(file: File?): ServerConfig {
            val p = Properties()
            // (Read as UTF-8: Properties reads a stream as ISO-8859-1, which garbles names such as the operator's.)
            if (file != null) file.reader(Charsets.UTF_8).use { p.load(it) }
            val d = ServerConfig()
            fun s(k: String, def: String) = p.getProperty(k)?.trim()?.takeIf { it.isNotEmpty() } ?: def
            fun countries(v: String) = v.split(',').map { it.trim().uppercase() }.filter { it.matches(Regex("[A-Z]{2}")) }.toSet()
            return ServerConfig(
                bind = s("bind", d.bind),
                port = s("port", d.port.toString()).toInt(),
                dataDir = File(s("dataDir", d.dataDir.path)),
                publicUrl = s("publicUrl", d.publicUrl),
                name = s("name", d.name),
                githubClientId = s("githubClientId", ""),
                githubClientSecret = System.getenv("HOMETINT_GITHUB_SECRET").orEmpty(),
                mockGithub = s("mockGithub", "false").toBoolean(),
                admins = s("admins", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
                owner = s("owner", "").trim(),
                apps = s("apps", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
                anonymousBytesPerDay = s("anonymousGbPerDay", "40").toLong() shl 30,
                bytesPerDay = s("downloadGbPerDay", "80").toLong() shl 30,
                userBytesPerDay = s("userDownloadMbPerDay", "1024").toLong() shl 20,
                maxZipBytes = s("maxZipMB", "25").toLong() shl 20,
                uploadsPerDay = s("uploadsPerDay", d.uploadsPerDay.toString()).toInt(),
                quotaBytes = s("quotaMB", "200").toLong() shl 20,
                hideAfterReports = s("hideAfterReports", d.hideAfterReports.toString()).toInt(),
                sessionDays = s("sessionDays", d.sessionDays.toString()).toInt(),
                deleteAfterDays = s("deleteAfterDays", d.deleteAfterDays.toString()).toInt(),
                privateDays = s("privateDays", d.privateDays.toString()).toInt(),
                operator = s("operator", ""),
                contact = s("contact", ""),
                location = s("location", "").uppercase().takeIf { it.matches(Regex("[A-Z]{2}")) }.orEmpty(),
                moderation = Moderation.load(p.getProperty("moderationFile")?.trim()?.takeIf { it.isNotEmpty() }?.let(::File)),
                blockedCountries = countries(s("blockedCountries", "")),
                allowedCountries = countries(s("allowedCountries", "")),
                trustedProxies = s("trustedProxies", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
                siteVisitsFile = s("siteVisitsFile", "").takeIf { it.isNotEmpty() }?.let(::File),
            )
        }
    }
}
