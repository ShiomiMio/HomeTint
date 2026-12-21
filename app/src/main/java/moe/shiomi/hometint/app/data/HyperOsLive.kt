// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

/**
 * HomeTint's live icons in a HyperOS theme's icons (HyperOsIcons), as the built-in theme's own clock and calendar are
 * made (its dynamicicons, HyperOS 4): "layer_animating_icons/<name>/" with a config.xml naming the layers, each layer
 * "<n>/fancy/manifest.xml" (a MAML icon: pictures the launcher turns or swaps with the time) and "<n>/quiet/quietImage.png"
 * (the layer as a still picture), and "quiet/quietImage.png", the whole icon as a still picture. The older forms a theme
 * may use instead, "fancy_icons/<name>/manifest.xml" and "animating_icons/<name>/fancy/manifest.xml", get one MAML icon
 * of all the layers.
 *
 * The launcher reads these from the theme's icons before the theme's dynamicicons, so one written for an app also stands
 * in for the theme's own live icon of that app ([Still]: HomeTint's picture as it is).
 */
internal object HyperOsLive {
    /** The pictures' side in px, as the built-in theme's (for a 1080 px wide screen; the launcher scales them). */
    const val SIZE = 351
    private const val SCREEN = 1080

    /** The forms a theme's live icon of an app can take: the folder each is in. */
    enum class Form(val folder: String) {
        LAYERED("layer_animating_icons/"),
        FANCY("fancy_icons/"),
        ANIMATING("animating_icons/"),
    }

    /** A hand: its picture (the whole icon's size, see-through but the hand), its pivot in it, and its role. */
    class Hand(val picture: ByteArray, val minute: Boolean, val pivotX: Float, val pivotY: Float, val shown: Float)

    /** A live icon: [still] is the whole icon as it is now. */
    sealed class Live {
        abstract val still: ByteArray

        /** A calendar: the icon for each day of the month, 1 to 31. */
        class Calendar(val days: List<ByteArray>, override val still: ByteArray) : Live() {
            init {
                require(days.size == 31)
            }
        }

        /** A clock: the [face] (all but the hands), its [hands] and the hands as they are now ([handsStill]). */
        class Clock(val face: ByteArray, val hands: List<Hand>, val handsStill: ByteArray, override val still: ByteArray) : Live()

        /** No clock or calendar: the picture as it is, standing in for the theme's live icon. */
        class Still(override val still: ByteArray) : Live()
    }

    /** The theme entries of [live] for the app named [name] in [form] (paths from the top of the icons). */
    fun entries(name: String, live: Live, form: Form): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        val dir = form.folder + name + "/"
        when (form) {
            Form.LAYERED -> {
                val layers = layers(live)
                out[dir + "config.xml"] = config(layers.map { it.onlyFancy }).toByteArray()
                layers.forEachIndexed { i, l ->
                    out["$dir$i/fancy/manifest.xml"] = l.manifest.toByteArray()
                    for ((file, bytes) in l.files) out["$dir$i/fancy/$file"] = bytes
                    out["$dir$i/quiet/quietImage.png"] = l.still
                }
                out[dir + "quiet/quietImage.png"] = live.still
            }
            Form.FANCY, Form.ANIMATING -> {
                val sub = if (form == Form.ANIMATING) "fancy/" else ""
                val layers = layers(live)
                out["$dir${sub}manifest.xml"] = manifest(layers.flatMap { it.images }, layers.firstNotNullOfOrNull { it.updater }).toByteArray()
                for (l in layers) for ((file, bytes) in l.files) out["$dir$sub$file"] = bytes
                if (form == Form.ANIMATING) out[dir + "quiet/quietImage.png"] = live.still
            }
        }
        return out
    }

    /** Names of apps with a live icon in a theme's icons or dynamicicons (entry [names]), and the forms each has. */
    fun named(names: Sequence<String>): Map<String, Set<Form>> {
        val out = HashMap<String, MutableSet<Form>>()
        for (n in names) {
            val path = n.removePrefix("nightmode/")
            val form = Form.entries.firstOrNull { path.startsWith(it.folder) } ?: continue
            val name = path.substring(form.folder.length).substringBefore('/')
            if (name.isEmpty() || name == "." || name == "..") continue
            out.getOrPut(name) { LinkedHashSet() } += form
        }
        return out
    }

    // ---- what each layer is ---------------------------------------------------------------------------------------

    /** A layer: its MAML images, files, still picture, and whether it is drawn live only (else still only). */
    private class Layer(val images: List<String>, val files: Map<String, ByteArray>, val still: ByteArray, val onlyFancy: Boolean, val updater: String?) {
        val manifest: String get() = manifest(images, updater)
    }

    private const val CENTRE = "$SIZE / 2"

    private fun image(src: String, extra: String = "") =
        "<Image x=\"$CENTRE\" y=\"$CENTRE\" align=\"center\" alignV=\"center\" src=\"$src\"$extra />"

    private fun layers(live: Live): List<Layer> = when (live) {
        is Live.Still -> listOf(Layer(listOf(image("bg.png")), mapOf("bg.png" to live.still), live.still, onlyFancy = false, updater = null))
        is Live.Calendar -> listOf(
            Layer(
                listOf(image("num.png", " srcid=\"#date\"")),
                live.days.withIndex().associate { (i, b) -> "num_${i + 1}.png" to b },
                live.still, onlyFancy = true, updater = "DateTime.Day",
            ),
        )
        is Live.Clock -> listOf(
            Layer(listOf(image("bg.png")), mapOf("bg.png" to live.face), live.face, onlyFancy = false, updater = null),
            Layer(
                live.hands.mapIndexed { i, h ->
                    // (The picture shows the hand at [shown] degrees; it turns by the time's angle less that.)
                    val angle = if (h.minute) "#minute * 6" else "#hour12 * 30 + #minute / 2"
                    "<Image x=\"0\" y=\"0\" pivotX=\"${num(h.pivotX)}\" pivotY=\"${num(h.pivotY)}\" " +
                        "rotation=\"$angle - ${num(h.shown)}\" src=\"hand$i.png\" />"
                },
                live.hands.withIndex().associate { (i, h) -> "hand$i.png" to h.picture },
                live.handsStill, onlyFancy = true, updater = "DateTime.Minute",
            ),
        )
    }

    private fun num(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else "%.2f".format(java.util.Locale.ROOT, f)

    internal fun manifest(images: List<String>, updater: String?): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<Icon version=\"1\" frameRate=\"0\" width=\"$SIZE\" height=\"$SIZE\" screenWidth=\"$SCREEN\"")
        if (updater != null) append(" useVariableUpdater=\"$updater\"")
        append(">\n")
        if (updater != null) {
            // (As the built-in theme's: drawn again when the launcher comes back, in case the time was changed meanwhile.)
            append("    <ExternalCommands>\n        <Trigger action=\"resume\">\n")
            append("            <FrameRateCommand rate=\"5\" />\n            <FrameRateCommand rate=\"0\" delay=\"10\" />\n")
            append("        </Trigger>\n    </ExternalCommands>\n")
        }
        for (i in images) append("    ").append(i).append('\n')
        append("</Icon>\n")
    }

    /** Layer n is drawn live only (layer_only_fancy) or as its still picture only (layer_only_quiet). */
    private fun config(onlyFancy: List<Boolean>): String = buildString {
        append("<Config>\n    <Variables>\n")
        for (i in onlyFancy.indices) append("        <Variable name=\"layer$i\" value=\"$i\" type=\"string\" />\n")
        onlyFancy.forEachIndexed { i, f -> append("        <Variable name=\"layer_only_fancy$i\" value=\"$f\" type=\"string\" />\n") }
        onlyFancy.forEachIndexed { i, f -> append("        <Variable name=\"layer_only_quiet$i\" value=\"${!f}\" type=\"string\" />\n") }
        append("    </Variables>\n</Config>\n")
    }
}
