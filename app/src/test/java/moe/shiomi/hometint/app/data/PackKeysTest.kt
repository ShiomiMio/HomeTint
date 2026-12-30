// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import moe.shiomi.hometint.app.TestContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An author's key that is there but can't be read (here: without an Android Keystore, as after its key was lost). */
class PackKeysTest {
    private val ctx = TestContext()
    private val file get() = File(ctx.filesDir, "pack_author_key.bin")

    @After
    fun tearDown() {
        ctx.delete()
    }

    @Test
    fun aNewPackDoesNotQuietlyGetThePhonesKey() {
        file.writeBytes(ByteArray(64) { it.toByte() })
        assertNull(PackKeys.author(ctx))
        assertTrue(PackKeys.kept(ctx))
        // (The key's own message, not that the phone's couldn't be made: it was never asked for.)
        val e = runCatching { PackKeys.forNewPack(ctx) }.exceptionOrNull()
        assertTrue(e is IllegalStateException)
        assertNotNull(e?.cause)
    }

    @Test
    fun itCanBeRemovedAndPutBack() {
        val stored = ByteArray(64) { it.toByte() }
        file.writeBytes(stored)
        val before = PackKeys.remove(ctx)
        assertFalse(PackKeys.kept(ctx))
        assertArrayEquals(stored, before)
        PackKeys.restore(ctx, before)
        assertArrayEquals(stored, file.readBytes())
        PackKeys.restore(ctx, null)
        assertFalse(PackKeys.kept(ctx))
    }
}
