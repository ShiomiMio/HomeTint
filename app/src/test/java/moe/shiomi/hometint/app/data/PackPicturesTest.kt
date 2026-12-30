// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import moe.shiomi.hometint.app.TestContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The files a library gets of an icon pack's drawables: the same, in the same order, as when they were made one after the
 * other and each encoded, read back and encoded again, so that a library made again from its pack keeps its files.
 */
class PackPicturesTest {
    private val ctx = TestContext()

    @Before
    fun setUp() {
        Store.init(ctx)
    }

    @After
    fun tearDown() {
        ctx.delete()
    }

    /** A picture as a bitmap holds one: colours multiplied by their alpha; [alpha]: it may be see-through. */
    private class Picture(val w: Int, val h: Int, val alpha: Boolean, val px: IntArray)

    private fun premultiplied(argb: Int): Int {
        val a = argb ushr 24
        return a shl 24 or (0..2).fold(0) { out, k -> out or (((argb ushr 8 * k and 0xFF) * a + 127) / 255 shl 8 * k) }
    }

    private fun straight(p: Int): Int {
        val a = p ushr 24
        if (a == 0) return 0
        return a shl 24 or (0..2).fold(0) { out, k -> out or (minOf(255, ((p ushr 8 * k and 0xFF) * 255 + a / 2) / a) shl 8 * k) }
    }

    /** [p] as a PNG has it: its size, whether it has transparency, its colours not multiplied. */
    private fun encoded(p: Picture): ByteArray =
        byteArrayOf(p.w.toByte(), p.h.toByte(), if (p.alpha) 6 else 2) + p.px.flatMap { v -> straight(v).let { c -> (0..3).map { (c ushr 8 * it).toByte() } } }

    private fun decoded(b: ByteArray) = Picture(b[0].toInt(), b[1].toInt(), b[2] == 6.toByte(), IntArray((b.size - 3) / 4) { i ->
        premultiplied((0..3).fold(0) { v, k -> v or (b[3 + 4 * i + k].toInt() and 0xFF shl 8 * k) })
    })

    /** [p] squared, as a colour icon (Libraries.normalizeColor); null when too small. */
    private fun normalized(p: Picture): ByteArray? {
        if (p.w < 16 || p.h < 16) return null
        if (p.w == p.h) return encoded(p)
        val side = maxOf(p.w, p.h)
        val out = IntArray(side * side)
        for (y in 0 until p.h) for (x in 0 until p.w) out[(y + (side - p.h) / 2) * side + x + (side - p.w) / 2] = p.px[y * p.w + x]
        return encoded(Picture(side, side, true, out))
    }

    /** A made-up icon pack. */
    private inner class Pack : PackPictures.Source<Picture> {
        val pictures = LinkedHashMap<String, Picture>()
        val parts = HashMap<String, Pair<Picture?, Picture?>>()
        val nights = HashMap<String, Picture>()
        val drawn = ArrayList<String>()
        val reads = HashSet<Thread>()
        val savers: MutableSet<Thread> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val saved = AtomicInteger()
        private val random = Random(7)

        fun noise(w: Int, h: Int, opaque: Boolean = false) = Picture(w, h, !opaque, IntArray(w * h) { premultiplied(random.nextInt().let { if (opaque) it or (0xFF shl 24) else it }) })

        private fun <V> read(what: String, v: V): V {
            drawn += what
            reads += Thread.currentThread()
            return v
        }

        override fun picture(name: String) = read(name, pictures[name])
        override fun layers(name: String) = read("$name layers", parts[name])
        override fun night(name: String) = read("$name night", nights[name])
        override fun same(a: Picture, b: Picture) = a.w == b.w && a.h == b.h && a.alpha == b.alpha && a.px.contentEquals(b.px)
        override fun bytes(p: Picture) = p.px.size * 4
        override fun save(p: Picture): String? {
            savers += Thread.currentThread()
            saved.incrementAndGet()
            Thread.sleep((p.px[0] and 1).toLong())
            return normalized(p)?.let(Store::saveColor)
        }

        init {
            pictures["flat"] = noise(20, 20, opaque = true)
            pictures["glass"] = noise(24, 24)
            pictures["wide"] = noise(30, 18)
            pictures["tall"] = noise(17, 21, opaque = true)
            pictures["tiny"] = noise(9, 9)
            pictures["twin"] = pictures.getValue("flat")
            pictures["clock"] = noise(20, 20)
            nights["clock"] = noise(20, 20)
            // Adaptive icons: the same at night, another one then, one with a single layer, two with the same picture.
            for (n in 1..60) {
                val name = "a$n"
                pictures[name] = if (n == 5) pictures.getValue("a4") else noise(20, 20)
                parts[name] = noise(28, 28) to (if (n % 7 == 0) null else noise(28, 28))
                val day = pictures.getValue(name)
                nights[name] = if (n % 3 == 0) noise(20, 20) else Picture(day.w, day.h, day.alpha, day.px.clone())
            }
            parts["a8"] = noise(8, 8) to null
            // The same pixels at night, but in a file with transparency: another file.
            pictures["solid"] = noise(20, 20, opaque = true)
            nights["solid"] = pictures.getValue("solid").let { Picture(it.w, it.h, true, it.px) }
            for (d in 1..PackExtras.DAYS) {
                pictures["sun_$d"] = noise(20, 20)
                nights["sun_$d"] = if (d == 9) pictures.getValue("sun_9") else noise(20, 20)
                pictures["day_$d"] = noise(20, 20)
                if (d != 20) nights["day_$d"] = noise(20, 20)
                if (d < PackExtras.DAYS) pictures["short_$d"] = noise(20, 20)
            }
        }
    }

    /** The files as they were made before: on one thread, each encoded, read back and encoded again. */
    private inner class AsBefore(val pack: Pack, val clocks: Set<String>, val most: Int) {
        val layers = LinkedHashMap<String, PackExtras.Layers>()
        val darks = LinkedHashMap<String, String>()
        private val files = HashMap<String, String?>()

        private fun save(p: Picture) = normalized(decoded(encoded(p)))?.let(Store::saveColor)
        fun file(name: String) = if (name in files) files[name] else pack.pictures[name]?.let(::save).also { files[name] = it }
        fun keepBeside(name: String, file: String) {
            if (file !in layers && layers.size < most && name !in clocks) pack.parts[name]?.let { (f, b) ->
                PackExtras.Layers(f?.let(::save), b?.let(::save)).takeIf { it.files.isNotEmpty() }?.let { layers[file] = it }
            }
            if (file !in darks && darks.size < most && name !in clocks) pack.nights[name]?.let(::save)?.takeIf { it != file }?.let { darks[file] = it }
        }
        fun days(prefix: String): List<String>? {
            val days = (1..PackExtras.DAYS).map { file(prefix + it) ?: return null }
            if (days.any { it in darks } || pack.nights[prefix + 1] == null) return days
            val dark = (1..PackExtras.DAYS).map { pack.nights[prefix + it]?.let(::save) ?: return days }
            days.zip(dark).forEach { (day, night) -> if (day != night) darks[day] = night }
            return days
        }
    }

    /** What apps name first (some of them the same drawables), then the pack's own list, with some it doesn't have. */
    private val apps = listOf("glass", "a3", "flat", "clock", "gone", "a3", "a4", "tiny", "a5", "wide", "solid") + (6..40).map { "a$it" } + "flat"
    private val list = listOf("twin", "tall", "gone", "sun_3", "a3") + (1..60).map { "a$it" }

    private fun colours() = File(Store.colorsDir.path).listFiles()!!.associate { it.name to it.readBytes().toList() }

    private fun compare(most: Int) {
        val clocks = setOf("clock")
        val before = AsBefore(Pack(), clocks, most)
        val wanted = apps.map { n -> before.file(n)?.also { before.keepBeside(n, it) } } + listOf("sun_", "day_", "short_").map(before::days) +
            list.map { n -> before.file(n)?.also { before.keepBeside(n, it) } }
        val stored = colours()
        Store.colorsDir.deleteRecursively()

        val pack = Pack()
        val now = PackPictures(pack, clocks, most)
        now.ahead(apps.asSequence())
        val made = apps.map { n -> now.file(n)?.also { now.keepBeside(n, it) } } + listOf("sun_", "day_", "short_").map(now::days)
        now.ahead(list.asSequence())
        assertEquals(wanted, made + list.map { n -> now.file(n)?.also { now.keepBeside(n, it) } })
        // (In the same order too: the library's extras are written in it.)
        assertEquals(before.layers.entries.map { it.toPair() }, now.layers.entries.map { it.toPair() })
        assertEquals(before.darks.entries.map { it.toPair() }, now.darks.entries.map { it.toPair() })
        // Every file it had, with the same bytes.
        val files = colours()
        assertEquals(stored, files.filterKeys { it in stored })
        // Each drawable looked at once, all of them on this thread.
        assertEquals(pack.drawn.distinct(), pack.drawn)
        assertEquals(setOf(Thread.currentThread()), pack.reads)
    }

    @Test
    fun theSameFilesAsMadeOneByOne() = compare(PackExtras.MAX_LAYERED)

    @Test
    fun theSameOnesAreCutWhenTheyAreTooMany() = compare(12)

    @Test
    fun colourTimesAlphaSurvivesAFile() {
        // (Why one encoding gives the bytes two gave: every value a bitmap may hold.)
        for (a in 0..255) for (c in 0..a) {
            val p = a shl 24 or (c shl 16) or (c shl 8) or c
            assertEquals(p, premultiplied(straight(p)))
        }
        val p = Pack().pictures.getValue("glass")
        assertArrayEquals(encoded(p), encoded(decoded(encoded(p))))
    }

    @Test
    fun aNightPictureThatIsTheSameIsNotStoredAgain() {
        val pack = Pack()
        val pictures = PackPictures(pack, emptySet())
        pictures.ahead(sequenceOf("a1", "a3"))
        // (a1: its picture and two layers; a3: its night picture too.)
        assertEquals(7, pack.saved.get())
        pictures.keepBeside("a1", pictures.file("a1")!!)
        assertNull(pictures.darks[pictures.file("a1")])
        assertEquals(7, pack.saved.get())
    }

    @Test
    fun filesAreMadeOnAFewOtherThreads() {
        val pack = Pack()
        PackPictures(pack, emptySet()).ahead((1..60).asSequence().map { "a$it" })
        val most = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        assertTrue("${pack.savers.size} threads", Thread.currentThread() !in pack.savers && pack.savers.size <= most)
    }

    @Test
    fun itStopsAtOnce() {
        val pack = Pack()
        val pictures = PackPictures(pack, emptySet())
        var n = 0
        assertThrows(IOException::class.java) { pictures.ahead((1..60).asSequence().map { "a$it" }) { if (++n == 3) throw IOException("stopped") } }
        assertEquals(3, n)
        // (Those under way: four for each thread at most, and the three done.)
        assertTrue("${pack.drawn.size} drawn", pack.drawn.count { it in pack.pictures } <= 3 + 4 * 4 + 1)
        // (What was made until then is still right.)
        assertEquals(AsBefore(pack, emptySet(), 9).file("a1"), pictures.file("a1"))
    }
}
