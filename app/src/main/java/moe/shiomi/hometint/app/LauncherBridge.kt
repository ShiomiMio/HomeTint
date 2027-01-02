// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app

import android.app.Activity
import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import moe.shiomi.hometint.R
import moe.shiomi.hometint.core.BridgeBroadcast
import moe.shiomi.hometint.core.Keys
import moe.shiomi.hometint.format.Safe

/**
 * Asks the module inside the launcher how it is doing (and for its ART+ plate, drawer icons and log), through the
 * launcher's own exported provider. Null when the launcher doesn't answer: the module isn't loaded there
 * (or is an older version). Only the launcher itself is asked (the provider must be that package's), and through an
 * unstable reference: the launcher dying mid-call (a restart, a crash) only ends the call, not HomeTint.
 */
object LauncherBridge {
    /** Largest side of a picture the launcher sends (plates and drawer icons are at most a few hundred px). */
    private const val MAX_PICTURE_SIDE = 1024

    data class State(
        val version: Long,
        val installed: Boolean,
        val guardDisabled: Boolean,
        val error: String?,
        val launcherVersion: String?,
        /** Launcher3: whether the launcher themes icons (null: not told). */
        val themed: Boolean?,
        /** One UI, vivo: whether the launcher's own icons are back (Store.setOwnIcons). */
        val ownIcons: Boolean,
    )

    /**
     * Calls [method] on the provider of the launcher HomeTint works with that the bridge answers on (see
     * Keys.bridgeAuthority), or by broadcast where it lets no app ask ([ask]); null when there is no such provider in
     * that launcher, or no answer.
     */
    private fun call(ctx: Context, method: String, arg: String?): Bundle? {
        val launcher = Launchers.current(ctx)
        val authority = Keys.bridgeAuthority(launcher)
        // (Whatever else claims the authority, such as an app installed before the launcher: not asked, not believed.)
        val provider = runCatching { ctx.packageManager.resolveContentProvider(authority, 0) }.getOrNull()
        if (provider?.packageName != launcher) return null
        if (Build.VERSION.SDK_INT >= 34 && BridgeBroadcast.needed(provider)) return runCatching { ask(ctx, launcher, method, arg) }.getOrNull()
        return try {
            ctx.contentResolver.acquireUnstableContentProviderClient(authority)?.use { it.call(method, arg, null) }
        } catch (_: DeadObjectException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /** How long the module in the launcher has to answer a broadcast. */
    private const val ANSWER_MS = 3_000L

    /**
     * Asks the module in [launcher] by an ordered broadcast to that package alone (hook/StatusReport), which HomeTint lets
     * see who asks; null without an answer in [ANSWER_MS].
     */
    @RequiresApi(34)
    private fun ask(ctx: Context, launcher: String, method: String, arg: String?): Bundle? {
        val answer = CompletableFuture<Bundle?>()
        // (On a thread of its own: the caller's waits here.)
        val thread = HandlerThread("HomeTint-ask").apply { start() }
        try {
            val end = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    answer.complete(getResultExtras(false).takeIf { resultCode == Activity.RESULT_OK })
                }
            }
            val intent = Intent(BridgeBroadcast.ACTION).setPackage(launcher).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(BridgeBroadcast.METHOD, method).putExtra(BridgeBroadcast.ARG, arg)
            ctx.sendOrderedBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(), end,
                Handler(thread.looper), Activity.RESULT_CANCELED, null, null)
            return answer.get(ANSWER_MS, TimeUnit.MILLISECONDS)
        } finally {
            thread.quitSafely()
        }
    }

    /** [bytes] decoded when they are an image of sensible size (its size read first), else null. */
    private fun decodePicture(bytes: ByteArray, max: Int = MAX_PICTURE_SIDE): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..max || bounds.outHeight !in 1..max) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /**
     * Whether the launcher's touch-and-hold menu can take HomeTint's entry (Keys.LAUNCHER_MENU), as [query] last heard;
     * null when it had no answer (a launcher of an older version, or without the module).
     */
    @Volatile
    var menu: Boolean? = null
        private set

    /** Whether Monet icons can be on the launcher's home screen alone (Keys.SCOPE), likewise. */
    @Volatile
    var homeAlone: Boolean? = null
        private set

    /**
     * The module's state, with the launcher's plate for the previews ([LauncherShape]). (The plate always at the size lists
     * draw icons at: one of another size counts as changed, and every preview was drawn again.)
     */
    @WorkerThread
    fun query(ctx: Context): State? {
        val plateSize = ctx.resources.getDimensionPixelSize(R.dimen.list_icon)
        val b = call(ctx, Keys.BRIDGE_STATUS, plateSize.toString()) ?: return null
        if (!b.containsKey(Keys.B_VERSION)) return null
        menu = b.getBoolean(Keys.B_MENU)
        homeAlone = if (b.containsKey(Keys.B_HOME_ALONE)) b.getBoolean(Keys.B_HOME_ALONE) else null
        b.getByteArray(Keys.B_PLATE)?.let { LauncherShape.store(ctx, it, b.getFloat(Keys.B_GLYPH_SCALE, 1f), b.getFloatArray(Keys.B_ROOM)) }
        return State(
            version = b.getLong(Keys.B_VERSION),
            installed = b.getBoolean(Keys.B_INSTALLED),
            guardDisabled = b.getBoolean(Keys.B_GUARD_DISABLED),
            error = b.getString(Keys.B_ERROR),
            launcherVersion = b.getString(Keys.B_LAUNCHER_VERSION),
            themed = if (b.containsKey(Keys.B_THEMED)) b.getBoolean(Keys.B_THEMED) else null,
            ownIcons = b.getBoolean(Keys.B_OWN_ICONS),
        )
    }

    /** The drawer icon as the launcher shows it, from its icon cache; [target] is "package/full.ActivityClass". */
    @WorkerThread
    fun drawerIcon(ctx: Context, target: String): Bitmap? =
        call(ctx, Keys.BRIDGE_ICON, target)?.getByteArray(Keys.B_ICON)?.let { decodePicture(it) }

    /** The archived apps, as the launcher lists them; null without an answer (an older module, or none there). */
    @WorkerThread
    fun archived(ctx: Context): Set<String>? =
        call(ctx, Keys.BRIDGE_ARCHIVED, null)?.getStringArrayList(Keys.B_ARCHIVED)?.filterTo(HashSet()) { Safe.PACKAGE.matches(it) }

    /** The module's state and recent log lines inside the launcher. */
    @WorkerThread
    fun log(ctx: Context): String? = call(ctx, Keys.BRIDGE_LOG, null)?.getString(Keys.B_LOG)

    /** Launcher3: asks the module to turn the launcher's own themed icons on (it restarts); false if nothing answered. */
    @WorkerThread
    fun themedOn(ctx: Context): Boolean = call(ctx, Keys.BRIDGE_THEMED_ON, null) != null

    /** Asks the module in the launcher to restart it; false if no module there answered. */
    fun restart(ctx: Context): Boolean = call(ctx, Keys.BRIDGE_RESTART, null) != null
}
