// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.WorkerThread

/**
 * An icon library installed as an icon pack of its own: an app with its own package, made of that library alone
 * (IconPackExport.libraryConfig), named after it and crediting it, installed and kept up to date by HomeTint: the pack
 * updates by itself, so a new version of the library (installed by hand or by itself) makes a new version of the pack.
 * The library itself can stay switched off: the pack doesn't depend on HomeTint's own icons.
 */
object LibraryPacks {
    private val main = Handler(Looper.getMainLooper())

    /** The pack made of library [lib], if there is one. */
    @WorkerThread
    fun of(ctx: Context, lib: String): IconPackExport.Record? =
        (IconPackExport.records(ctx) + IconPackExport.pending(ctx)).firstOrNull { it.library == lib }

    /**
     * A new pack's record for [lib]: its name, Monet icons when it has any (else its colour icons), updating by itself,
     * with its launcher entry and page as new packs have them. Author, description, homepage, other languages and the
     * version name are left to the library (IconPackBuild reads them from it each time), so they follow its updates.
     */
    fun record(lib: LibraryRef, pkg: String, signer: String?): IconPackExport.Record = IconPackExport.Record(
        pkg = pkg,
        name = lib.name.take(LibraryRef.NAME_MAX),
        versionCode = 1,
        style = if (lib.count > 0) IconPackExport.Style.MONET else IconPackExport.Style.COLOR,
        hidden = false,
        icons = 0,
        stamp = "",
        at = 0,
        auto = true,
        signer = signer,
        library = lib.id,
    )

    /**
     * Makes and installs the pack of library [libId] (nothing when it has one already), after the pack being made, if
     * any. The icon pack page shows how it goes and asks the system to install it the first time.
     */
    fun install(ctx: Context, libId: String) {
        val app = ctx.applicationContext
        Thread({
            try {
                if (of(app, libId) != null) return@Thread
                val lib = Store.config.libraries.firstOrNull { it.id == libId } ?: return@Thread
                val pkg = IconPackExport.newPackage()
                val r = try {
                    record(lib, pkg, PackKeys.forNewPack(app))
                } catch (t: Throwable) {
                    main.post { IconPackExport.Task.failed = IconPackExport.Task.Failure(pkg, t.said(), row = false) }
                    throw t
                }
                // (While another pack is being made it waits, with its row there already.)
                main.post { IconPackExport.Task.export(app, r) }
            } catch (t: Throwable) {
                Log.w("HomeTint", "library pack not made", t)
            }
        }, "HomeTintLibraryPack").start()
    }
}
