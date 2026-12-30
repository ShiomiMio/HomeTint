// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

/**
 * The colour files a library gets of an icon pack's drawables (LibraryMaker.createFromPack) and what it keeps beside
 * them: an adaptive icon's layers, pictures for dark mode. Each drawable is looked at once, however many apps and lists
 * name it. Reading and drawing stay on the job's own thread, in the order asked for (drawables share what they are made
 * of: two threads drawing one spoil each other's picture); encoding, most of the work, is done [ahead] on a few others.
 * [clocks]: the drawables that are clocks, which have layers of their own kind (PackExtras.clocks) and are made only
 * when asked for. [most]: the most entries of [layers], and of [darks].
 */
internal class PackPictures<P : Any>(private val pack: Source<P>, private val clocks: Set<String>, private val most: Int = PackExtras.MAX_LAYERED) {
    /** Where the pictures ([P]: a bitmap) come from and go to. */
    interface Source<P : Any> {
        /** Drawable [name]'s picture; null when it can't be read. */
        fun picture(name: String): P?

        /** Drawable [name]'s foreground and background, when it is an adaptive icon. */
        fun layers(name: String): Pair<P?, P?>?

        /** Drawable [name]'s picture in dark mode, when the pack may draw it otherwise there. */
        fun night(name: String): P?

        /** Whether [a] and [b] make the same file. */
        fun same(a: P, b: P): Boolean

        /** The memory [p] takes. */
        fun bytes(p: P): Int

        /** Stores [p] as a colour file and gives its id; called from several threads. */
        fun save(p: P): String?
    }

    /** Adaptive icons' layers by their picture's file, in the order kept (PackExtras.layers). */
    val layers = LinkedHashMap<String, PackExtras.Layers>()

    /** Pictures for dark mode by their light one's file (PackExtras.darks). */
    val darks = LinkedHashMap<String, String>()

    /** A drawable's files: [dark] is [color] itself when dark mode has the same picture. */
    private class Files(val color: String?, val dark: String?)

    private val files = HashMap<String, Files>()
    private val layered = HashMap<String, PackExtras.Layers?>()

    /** What was drawn of drawable [name], those of its pictures no file is known of. */
    private class Drawn<P>(val name: String, val day: P?, val parts: Pair<P?, P?>?, val night: P?, val bytes: Int)

    private fun draw(name: String, withLayers: Boolean): Drawn<P> {
        val day = if (name in files) null else pack.picture(name)
        val readable = day != null || files[name]?.color != null
        val parts = if (withLayers && readable && name !in layered && name !in clocks) pack.layers(name) else null
        val night = if (day != null && name !in clocks) pack.night(name) else null
        return Drawn(name, day, parts, night, listOfNotNull(day, parts?.first, parts?.second, night).sumOf(pack::bytes))
    }

    private fun save(d: Drawn<P>): Pair<Files, PackExtras.Layers?> {
        val color = d.day?.let(pack::save)
        val dark = if (d.day == null || color == null || d.night == null) null else if (pack.same(d.day, d.night)) color else pack.save(d.night)
        val parts = d.parts?.let { (front, back) -> PackExtras.Layers(front?.let(pack::save), back?.let(pack::save)) }
        return Files(color, dark) to parts?.takeIf { it.files.isNotEmpty() }
    }

    private fun note(d: Drawn<P>, saved: Pair<Files, PackExtras.Layers?>, withLayers: Boolean) {
        if (d.name !in files) files[d.name] = saved.first
        if (withLayers && d.name !in layered) layered[d.name] = saved.second
    }

    private fun make(name: String, withLayers: Boolean) = draw(name, withLayers).let { note(it, save(it), withLayers) }

    /**
     * Makes the files of drawables [names] before they are asked for ([withLayers]: with their layers), several at a time;
     * [done] runs on this thread after each. What it throws, or a picture that can't be stored, ends all of it at once.
     */
    fun ahead(names: Sequence<String>, withLayers: Boolean = true, done: () -> Unit = {}) {
        val todo = names.distinct().filter { it !in clocks && (it !in files || (withLayers && it !in layered)) }
        InOrder.run(todo.map { draw(it, withLayers) }, weight = { it.bytes }, work = ::save, threads = THREADS) { d, saved ->
            note(d, saved, withLayers)
            done()
        }
    }

    private fun made(name: String): Files {
        if (name !in files) make(name, withLayers = false)
        return files.getValue(name)
    }

    /** Drawable [name]'s picture as a colour file. */
    fun file(name: String): String? = made(name).color

    /** Keeps what goes beside drawable [name]'s [file] (several drawables may have the same picture: the first one's counts). */
    fun keepBeside(name: String, file: String) {
        if (name in clocks) return
        if (file !in layers && layers.size < most) {
            if (name !in layered) make(name, withLayers = true)
            layered[name]?.let { layers[file] = it }
        }
        if (file !in darks && darks.size < most) made(name).dark?.takeIf { it != file }?.let { darks[file] = it }
    }

    /**
     * The files of the pack's day icons [prefix]1 to [prefix]31, null unless it has all of them; with their pictures for
     * dark mode when the pack has those of every day.
     */
    fun days(prefix: String): List<String>? {
        val names = (1..PackExtras.DAYS).map { prefix + it }
        ahead(names.asSequence(), withLayers = false)
        val days = names.map { file(it) ?: return null }
        if (days.any { it in darks }) return days
        val nights = names.map { made(it).dark ?: return days }
        days.zip(nights).forEach { (day, night) -> if (day != night) darks[day] = night }
        return days
    }

    private companion object {
        /** Threads encoding pictures: the job's own draws meanwhile, and the page has to stay smooth. */
        val THREADS = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
    }
}
