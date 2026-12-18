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
    fun changedPackagesCountOnlyWithinTheBootTheyWereKeptIn() {
        // (The system counts from 0 again after each start: a number kept before it means nothing.)
        assertEquals(42, IconPackExport.changedSince(42, 7, 7))
        assertEquals(-1, IconPackExport.changedSince(42, 6, 7))
        assertEquals(-1, IconPackExport.changedSince(42, Int.MIN_VALUE, 7))
        assertEquals(-1, IconPackExport.changedSince(-1, 7, 7))
        assertEquals(-1, IconPackExport.changedSince(42, -1, -1))
    }
}
