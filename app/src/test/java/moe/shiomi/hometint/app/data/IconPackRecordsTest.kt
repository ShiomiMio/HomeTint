// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The records of packs made here: a records file that can't be read is never written over with the empty lists it
 * reads as (the packs would all be forgotten), and a torn one falls back to its previous copy.
 */
class IconPackRecordsTest {
    private val ctx = TestContext()
    private val file get() = File(ctx.filesDir, "icon_packs.json")

    @After
    fun tearDown() {
        ctx.delete()
    }

    private fun record(pkg: String) = JSONObject().put("pkg", pkg).put("name", pkg).put("vc", 1).put("style", "monet").put("stamp", "s")

    private fun records(vararg pkgs: String) =
        JSONObject().put("packs", JSONArray().apply { pkgs.forEach { put(record(it)) } }).put("pending", JSONArray()).toString()

    private val a = IconPackExport.PACKAGE_PREFIX + "p0000000a"
    private val b = IconPackExport.PACKAGE_PREFIX + "p0000000b"

    @Test
    fun unreadableRecordsAreNotWrittenOver() {
        file.writeText(records(a, b).take(40))
        assertTrue(IconPackExport.records(ctx).isEmpty())
        assertTrue(IconPackExport.recordsUnreadable)
        // (Forgetting one would write the two empty lists it read.)
        assertFalse(IconPackExport.forget(ctx, a))
        assertFalse(IconPackExport.dropPending(ctx, a))
        assertEquals(records(a, b).take(40), file.readText())
    }

    @Test
    fun savesKeepThePreviousCopy() {
        file.writeText(records(a, b))
        assertTrue(IconPackExport.forget(ctx, a))
        assertFalse(IconPackExport.recordsUnreadable)
        assertEquals(listOf(b), IconPackExport.records(ctx).map { it.pkg })
        // Torn now: the previous copy (both packs) is read instead.
        file.writeText("{\"packs\": [")
        assertEquals(listOf(a, b), IconPackExport.records(ctx).map { it.pkg })
        assertFalse(IconPackExport.recordsUnreadable)
    }

    @Test
    fun aPacksColoursAreKept() {
        file.writeText(records(a))
        val r = IconPackExport.records(ctx).single()
        assertEquals(null, r.tint)
        assertFalse(IconPackExport.json(r).has("tint"))
        for (tint in listOf(PackColors.PLAIN, 0, 210)) assertEquals(tint, IconPackExport.record(ctx, IconPackExport.json(r.copy(tint = tint)))?.tint)
        assertEquals(null, IconPackExport.record(ctx, IconPackExport.json(r).put("tint", 400))?.tint)
        assertEquals(null, IconPackExport.record(ctx, IconPackExport.json(r).put("tint", "x"))?.tint)
    }

    @Test
    fun aSavedVersionIsKeptAndOnlyRises() {
        file.writeText(JSONObject().put("packs", JSONArray().put(record(a)).put(record(b)))
            .put("pending", JSONArray().put(record(a).put("vc", 2))).toString())
        assertTrue(IconPackExport.noteSaved(ctx, a, 3))
        assertTrue(IconPackExport.noteSaved(ctx, a, 2))
        assertEquals(listOf(3L, 0L), IconPackExport.records(ctx).map { it.savedVersion })
        // (The pending record too: installed, it replaces the record.)
        assertEquals(listOf(3L), IconPackExport.pending(ctx).map { it.savedVersion })
        assertEquals(listOf(1L, 1L), IconPackExport.records(ctx).map { it.versionCode })
    }

    @Test
    fun eachPackKeepsItsShape() {
        // (A record from before each pack had its own takes the one then chosen for every pack: none here.)
        file.writeText(JSONObject().put("packs", JSONArray().put(record(a)).put(record(b).put("shape", "circle")))
            .put("pending", JSONArray()).toString())
        assertEquals(listOf(PackShape.SYSTEM, PackShape.CIRCLE), IconPackExport.records(ctx).map { it.shape })
        // Saved, each record names its own.
        assertTrue(IconPackExport.noteSaved(ctx, a, 2))
        assertEquals(listOf(PackShape.SYSTEM, PackShape.CIRCLE), IconPackExport.records(ctx).map { it.shape })
        val saved = JSONObject(file.readText()).getJSONArray("packs")
        assertEquals(listOf("system", "circle"), (0 until saved.length()).map { saved.getJSONObject(it).getString("shape") })
    }

    @Test
    fun aPacksOwnShapeAndSizeAreKept() {
        file.writeText(records(a, b))
        assertEquals(listOf(false to 1f, false to 1f), IconPackExport.records(ctx).map { it.cut to it.size })
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[0].copy(versionCode = 2, shape = PackShape.CIRCLE, cut = true, size = 0.8f))
        assertTrue(IconPackExport.commitPending(ctx, a))
        assertEquals(listOf(Triple(PackShape.CIRCLE, true, 0.8f), Triple(PackShape.SYSTEM, false, 1f)),
            IconPackExport.records(ctx).map { Triple(it.shape, it.cut, it.size) })
        // (A pack without them is written as before.)
        assertFalse(JSONObject(file.readText()).getJSONArray("packs").getJSONObject(1).has("cut"))
    }

    @Test
    fun aPacksRangeIsKept() {
        file.writeText(records(a, b))
        assertEquals(listOf(IconPackExport.Range.ALL, IconPackExport.Range.ALL), IconPackExport.records(ctx).map { it.range })
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[0].copy(versionCode = 2, range = IconPackExport.Range.INSTALLED))
        assertTrue(IconPackExport.commitPending(ctx, a))
        assertEquals(listOf(IconPackExport.Range.INSTALLED, IconPackExport.Range.ALL), IconPackExport.records(ctx).map { it.range })
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[0].copy(versionCode = 3, range = IconPackExport.Range.USABLE))
        assertTrue(IconPackExport.commitPending(ctx, a))
        assertEquals(listOf(IconPackExport.Range.USABLE, IconPackExport.Range.ALL), IconPackExport.records(ctx).map { it.range })
        // (A pack with every icon is written as before.)
        assertFalse(JSONObject(file.readText()).getJSONArray("packs").getJSONObject(1).has("range"))
    }

    @Test
    fun aNewPackIsKeptBeforeItIsMade() {
        file.writeText(records(b))
        val new = IconPackExport.records(ctx)[0].copy(pkg = a, name = "Typed")
        assertTrue(IconPackExport.keepNew(ctx, new))
        assertEquals(listOf(b to false, a to true), IconPackExport.records(ctx).map { it.pkg to it.neverInstalled })
        // (One with a record already isn't new: not forgotten when its making is cancelled.)
        assertFalse(IconPackExport.keepNew(ctx, new.copy(name = "Again")))
        assertEquals("Typed", IconPackExport.records(ctx)[1].name)
        // Nothing of it is here: it hasn't arrived.
        IconPackExport.savePending(ctx, new)
        assertFalse(IconPackExport.arrived(ctx, a))
        assertTrue(IconPackExport.commitPending(ctx, a))
        assertEquals(listOf(b to false, a to false), IconPackExport.records(ctx).map { it.pkg to it.neverInstalled })
    }

    @Test
    fun aPackNeverInstalledKeepsWhatWasTypedForIt() {
        file.writeText(JSONObject().put("packs", JSONArray().put(record(b)))
            .put("pending", JSONArray().put(record(a).put("author", "Mio").put("vc", 1))).toString())
        // Its first install cancelled: a record of its own, not one of a stopped run's.
        assertTrue(IconPackExport.dropPending(ctx, a))
        assertEquals(listOf(b to false, a to true), IconPackExport.records(ctx).map { it.pkg to it.neverInstalled })
        assertTrue(IconPackExport.pending(ctx).isEmpty())
        // Made again (edited meanwhile) and cancelled again: what was typed last.
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[1].copy(name = "New", versionCode = 2))
        assertEquals(listOf(a), IconPackExport.Task.orphans(ctx).map { it.pkg })
        assertTrue(IconPackExport.dropPending(ctx, a))
        assertEquals(listOf("New" to 2L), IconPackExport.records(ctx).filter { it.neverInstalled }.map { it.name to it.versionCode })
        // Installed: as any other.
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[1].copy(versionCode = 3))
        assertTrue(IconPackExport.commitPending(ctx, a))
        assertEquals(listOf(b to 1L, a to 3L), IconPackExport.records(ctx).map { it.pkg to it.versionCode })
        assertTrue(IconPackExport.records(ctx).none { it.neverInstalled })
    }

    @Test
    fun aRefusedUpdateLeavesTheRecordAndIsKeptInMind() {
        file.writeText(JSONObject().put("packs", JSONArray().put(record(a)))
            .put("pending", JSONArray().put(record(a).put("vc", 2))).toString())
        assertTrue(IconPackExport.dropPending(ctx, a, refused = true))
        assertEquals(listOf(Triple(1L, true, false)), IconPackExport.records(ctx).map { Triple(it.versionCode, it.refused, it.neverInstalled) })
        // (Until one goes through.)
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[0].copy(versionCode = 3))
        assertTrue(IconPackExport.commitPending(ctx, a))
        assertEquals(listOf(3L to false), IconPackExport.records(ctx).map { it.versionCode to it.refused })
    }

    @Test
    fun whatAVersionHoldsGoesWithItsRecord() {
        val state = PackState(mapOf("com.a/A" to "x"), "look", 5)
        file.writeText(records(b))
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[0].copy(versionCode = 2, state = state))
        assertEquals(state, PackState.read(ctx, IconPackExport.pending(ctx)[0]))
        assertTrue(IconPackExport.iconsChanged(ctx, b))
        assertTrue(IconPackExport.commitPending(ctx, b))
        IconPackExport.savePending(ctx, IconPackExport.records(ctx)[0].copy(versionCode = 3, state = state.copy(since = 9)))
        assertFalse(IconPackExport.iconsChanged(ctx, b))
        assertTrue(IconPackExport.dropPending(ctx, b))
        assertEquals(state, PackState.read(ctx, IconPackExport.records(ctx)[0]))
        assertEquals(1, File(ctx.filesDir, "icon_pack_state").list()!!.size)
    }

    @Test
    fun changedPackagesCountOnlyWithinTheBootTheyWereKeptIn() {
        // (The system counts from 0 again after each start: a number kept before it means nothing.)
        assertEquals(42, IconPackExport.changedSince(42, 7, 7))
        assertEquals(-1, IconPackExport.changedSince(42, 6, 7))
        assertEquals(-1, IconPackExport.changedSince(42, Int.MIN_VALUE, 7))
        assertEquals(-1, IconPackExport.changedSince(-1, 7, 7))
        assertEquals(-1, IconPackExport.changedSince(42, -1, -1))
    }
}
