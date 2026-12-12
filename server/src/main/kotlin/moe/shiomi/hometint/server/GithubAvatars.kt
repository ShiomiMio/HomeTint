// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import moe.shiomi.hometint.format.bestEffort

/**
 * People's GitHub pictures: asked of GitHub's picture host by user number, as anyone's browser asks (no token, no
 * redirect followed), and drawn again by [Pictures.avatar], so the server keeps only a PNG of its own.
 */
internal class GithubAvatars(private val config: ServerConfig) {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(SECONDS)).followRedirects(HttpClient.Redirect.NEVER).build()
    /** Closes a body still arriving when its time is up (a request's timeout covers only the wait for its headers). */
    private val deadlines = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "avatar-deadline").apply { isDaemon = true } }

    /**
     * User [userId]'s GitHub picture ([Pictures.AVATAR_SIDE] px, at most [Pictures.AVATAR_BYTES_MAX] as sent), or null when
     * GitHub has none for them or it isn't a picture; IOException when GitHub wasn't reached in time.
     */
    fun fetch(userId: Long): ByteArray? {
        require(userId > 0)
        val req = HttpRequest.newBuilder(URI("${config.githubAvatars}/u/$userId?s=${Pictures.AVATAR_SIDE}&v=4")).GET()
            .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(SECONDS)).build()
        val r = http.send(req, HttpResponse.BodyHandlers.ofInputStream())
        val body = r.body()
        val timer = deadlines.schedule({ bestEffort { body.close() } }, SECONDS, TimeUnit.SECONDS)
        try {
            return body.use { input ->
                if (r.statusCode() != 200) return null
                if (r.headers().firstValueAsLong("Content-Length").orElse(-1) > Pictures.AVATAR_BYTES_MAX) return null
                moe.shiomi.hometint.format.LibraryZip.readLimited(input, Pictures.AVATAR_BYTES_MAX)?.let(Pictures::avatar)
            }
        } catch (e: IOException) {
            throw IOException("avatar not fetched in time", e)
        } finally {
            timer.cancel(false)
        }
    }

    private companion object {
        const val SECONDS = 10L
        const val USER_AGENT = "HomeTint-Community-Server"
    }
}
