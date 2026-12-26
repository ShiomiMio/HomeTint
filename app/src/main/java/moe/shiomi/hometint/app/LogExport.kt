// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.content.Context
import android.os.Build
import androidx.annotation.WorkerThread
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import moe.shiomi.hometint.BuildConfig
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.Origin
import moe.shiomi.hometint.app.data.Store
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.format.bestEffort

/**
 * Plain-text report for bug reports: device and launcher versions, LSPosed state, the module's state and log inside
 * the launcher (through the bridge, no root), the configuration and this app's own log. Nothing leaves the phone
 * unless the user shares the file.
 */
object LogExport {
    fun fileName(): String = "hometint-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".txt"

    @WorkerThread
    fun write(ctx: Context, out: OutputStream) = out.write(build(ctx).toByteArray())

    @WorkerThread
    fun build(ctx: Context): String = buildString {
        fun section(title: String) = append("\n== ").append(title).append(" ==\n")
        append("HomeTint ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
        append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())).append('\n')

        section("Device")
        append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" (").append(Build.DEVICE).append(")\n")
        append("Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT)
            .append("), patch ").append(Build.VERSION.SECURITY_PATCH).append('\n')
        append("build ").append(Build.DISPLAY).append('\n')
        for (key in PROPS) prop(key)?.let { append(key).append(" = ").append(it).append('\n') }
        append("locale ").append(ctx.resources.configuration.locales.toLanguageTags())
            .append(", density ").append(ctx.resources.displayMetrics.densityDpi)
            .append(", window ").append(ctx.resources.configuration.screenWidthDp).append('x')
            .append(ctx.resources.configuration.screenHeightDp).append(" dp\n")

        section("Launcher")
        runCatching { ctx.packageManager.getPackageInfo(Launchers.current(ctx), 0) }.getOrNull()?.let {
            append(Launchers.current(ctx)).append(' ').append(it.versionName).append(" (").append(it.longVersionCode).append(")\n")
        } ?: append("not found\n")
        // (The home app, where it isn't that one: with icon packs it may be any launcher.)
        Launchers.home(ctx)?.takeIf { it != Launchers.current(ctx) }?.let { home ->
            append("home app ").append(home).append(' ').append(runCatching { ctx.packageManager.getPackageInfo(home, 0).versionName }.getOrNull()).append('\n')
        }

        section("Edition")
        append(ctx.packageName).append(if (Edition.MODULE) " (LSPosed)\n" else " (no root)\n")

        if (Edition.MODULE) {
            section("LSPosed")
            val x = Xposed.status()
            if (x == null) append("service not connected (module not enabled?)\n") else {
                append(x.framework).append(", API ").append(x.api).append('\n')
                append("launcher in scope: ").append(x.scoped).append('\n')
                append("launcher process: ").append(x.target?.let { it.state.name } ?: "not running with the module").append('\n')
            }

            section("Module in the launcher")
            append(LauncherBridge.log(ctx) ?: "no answer (the module isn't loaded in the launcher, or it is an older version)\n")
        }

        section("Configuration")
        append(withoutPictureNames(Store.config).toJson().toString(1).replace("\\/", "/")).append('\n')

        section("App log")
        append(command("logcat", "-d", "-v", "threadtime", "-t", "400") ?: "unavailable\n")
    }

    /**
     * [c] without the file names of the user's own pictures: a log is attached to public reports, and they help with no
     * bug (an icon pack's or a library's icon names may, and say nothing about the user).
     */
    internal fun withoutPictureNames(c: Config): Config = c.copy(rules = c.rules.mapValues { (_, r) ->
        val o = r.origin
        if (o != null && (o.kind == Origin.KIND_IMAGE || o.kind == Origin.KIND_MONO)) r.copy(origin = o.copy(name = null)) else r
    })

    private val PROPS = listOf(
        "ro.build.version.oplusrom.display", "ro.build.version.oplusrom", "ro.build.display.full_id", "ro.build.version.ota",
    )

    private fun prop(key: String): String? = command("getprop", key)?.trim()?.ifEmpty { null }

    private fun command(vararg cmd: String): String? = runCommand(cmd.toList(), COMMAND_TIMEOUT_MS)

    private const val COMMAND_TIMEOUT_MS = 5_000L
    private const val MAX_OUTPUT = 1 shl 20

    /**
     * [cmd]'s output (stdout and stderr), or null when it couldn't be started. Read on a thread of its own while the
     * wait is bounded by [timeoutMs]: a command that hangs (or a child of it holding the output open) is ended and what
     * it had written so far returned (null when nothing), so the export can't hang. At most [MAX_OUTPUT] characters.
     */
    internal fun runCommand(cmd: List<String>, timeoutMs: Long): String? {
        val p = runCatching { ProcessBuilder(cmd).redirectErrorStream(true).start() }.getOrNull() ?: return null
        val out = StringBuilder()
        val reader = Thread({
            bestEffort {
                p.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        synchronized(out) { if (out.length < MAX_OUTPUT) out.append(buf, 0, minOf(n, MAX_OUTPUT - out.length)) }
                    }
                }
            }
        }, "HomeTintLogRead").apply {
            isDaemon = true
            start()
        }
        bestEffort { p.outputStream.close() }
        val exited = runCatching { p.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!exited) bestEffort { p.destroyForcibly() }
        // (After an exit the rest of the output comes at once; after a timeout only a moment more is waited for.)
        bestEffort { reader.join(if (exited) timeoutMs else 500) }
        return synchronized(out) { out.toString() }.takeIf { exited || it.isNotEmpty() }
    }
}
