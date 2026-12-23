// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

/**
 * HomeTint's live icons in a HyperOS theme's icons (HyperOsIcons), as the built-in theme's own clock and calendar are
 * made (its dynamicicons, HyperOS 4): "layer_animating_icons/<name>/" with a config.xml naming the layers, each layer
 * "<n>/fancy/manifest.xml" (a MAML icon: pictures the launcher turns or swaps with the time) and "<n>/quiet/quietImage.png"
 * (the layer as a still picture), and "quiet/quietImage.png", the whole icon as a still picture. The older forms (the
 * first is always written as well, HyperOsIcons.merge), "fancy_icons/<name>/manifest.xml" and "animating_icons/<name>/fancy/manifest.xml", get one MAML icon
 * of all the layers.
 *
 * The layers are an adaptive icon's (Xiaomi's engine makes one of them, MamlAdaptiveIconDrawable): what shows is their
 * middle two thirds, cut to the system's icon shape. So the layered form gets every picture made smaller, with an empty
 * border ([entries]'s fit); the older forms show the pictures whole.
 *
 * The launcher reads these from the theme's icons before the theme's dynamicicons, so one written for an app also stands
 * in for the theme's own live icon of that app ([Still]: HomeTint's picture as it is).
 */
internal object HyperOsLive {
    /** The pictures' side in px, as the built-in theme's (for a 1080 px wide screen; the launcher scales them). */
    const val SIZE = 351
    private const val SCREEN = 1080

    /** The side of what shows of a layer. */
    const val SHOWN = SIZE * 2 / 3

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

        /**
         * A calendar of a background on which the launcher writes the date and the weekday as text, in [date]'s and
         * [weekday]'s colours (ARGB), as the built-in theme's writes the weekday, at [scale] times its size.
         */
        class TextCalendar(val background: ByteArray, val date: Int, val weekday: Int, override val still: ByteArray, val scale: Float = 1f) : Live()

        /**
         * A clock: the [face] (all but the hands and what is above them), its [hands], the hands as they are now
         * ([handsStill]), and the pictures above the hands ([top], none when there are none).
         */
        class Clock(val face: ByteArray, val hands: List<Hand>, val handsStill: ByteArray, override val still: ByteArray,
                    val top: ByteArray? = null) : Live()

        /** No clock or calendar: the picture as it is, standing in for the theme's live icon. */
        class Still(override val still: ByteArray) : Live()
    }

    /**
     * The theme entries of [live] for the app named [name] in [form] (paths from the top of the icons). [fit] makes a
     * picture of the whole icon one of the canvas, [SIZE] a side: with true a layer's, [SHOWN] a side in its middle.
     */
    fun entries(name: String, live: Live, form: Form, fit: (ByteArray, Boolean) -> ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        val dir = form.folder + name + "/"
        when (form) {
            Form.LAYERED -> {
                val layers = layers(live, layered = true)
                out[dir + "config.xml"] = config(layers.map { it.onlyFancy }).toByteArray()
                layers.forEachIndexed { i, l ->
                    out["$dir$i/fancy/manifest.xml"] = l.manifest.toByteArray()
                    for ((file, bytes) in l.files) out["$dir$i/fancy/$file"] = fit(bytes, true)
                    out["$dir$i/quiet/quietImage.png"] = fit(l.still, true)
                }
                out[dir + "quiet/quietImage.png"] = fit(live.still, true)
            }
            Form.FANCY, Form.ANIMATING -> {
                val sub = if (form == Form.ANIMATING) "fancy/" else ""
                val layers = layers(live, layered = false)
                out["$dir${sub}manifest.xml"] = manifest(layers.flatMap { it.images }, layers.firstNotNullOfOrNull { it.updater }).toByteArray()
                for (l in layers) for ((file, bytes) in l.files) out["$dir$sub$file"] = fit(bytes, false)
                if (form == Form.ANIMATING) out[dir + "quiet/quietImage.png"] = fit(live.still, false)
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

    /**
     * The texts of a [Live.TextCalendar] whose whole icon is [side] px: the date where the built-in theme's day pictures
     * are, and the weekday as its calendar writes it (narrowed to [weekdayWidth] when wider). The built-in theme's are
     * 150 px, 18 below the middle, and 44 px, 72 above it, at most 190 wide, of the [SHOWN] px that show; at [scale]
     * times that about the middle.
     */
    class Texts(val side: Float, scale: Float = 1f) {
        private val k = side * scale / SHOWN
        val dateSize = 150 * k
        val dateDown = 18 * k
        val weekdaySize = 44 * k
        val weekdayUp = 72 * k
        val weekdayWidth = 190 * k
    }

    /** The colours of the built-in theme's weekday, and of a date a library gives no colour. */
    const val WEEKDAY_COLOR = 0xFF3482FF.toInt()
    const val DATE_COLOR = 0xFF000000.toInt()

    private fun color(argb: Int): String =
        if (argb ushr 24 == 0xFF) "#%06X".format(java.util.Locale.ROOT, argb and 0xFFFFFF) else "#%08X".format(java.util.Locale.ROOT, argb)

    private fun layers(live: Live, layered: Boolean): List<Layer> = when (live) {
        is Live.Still -> listOf(Layer(listOf(image("bg.png")), mapOf("bg.png" to live.still), live.still, onlyFancy = false, updater = null))
        is Live.TextCalendar -> Texts(if (layered) SHOWN.toFloat() else SIZE.toFloat(), live.scale).run { listOf(
            Layer(listOf(image("bg.png")), mapOf("bg.png" to live.background), live.background, onlyFancy = false, updater = null),
            Layer(
                listOf("<Text x=\"$CENTRE\" y=\"$CENTRE + ${num(dateDown)}\" align=\"center\" alignV=\"center\" size=\"${num(dateSize)}\" " +
                    "fontFamily=\"mipro-semibold\" color=\"${color(live.date)}\" textExp=\"formatDate('d',#time_sys)\" />"),
                emptyMap(), live.still, onlyFancy = true, updater = "DateTime.Day",
            ),
            Layer(
                listOf("<Text name=\"weekSize\" pivotX=\"#weekSize.text_width/2\" pivotY=\"#weekSize.text_height/2\" " +
                    "scale=\"min(1,${num(weekdayWidth)}/#weekSize.text_width)\" x=\"$CENTRE\" y=\"$CENTRE - ${num(weekdayUp)}\" align=\"center\" alignV=\"center\" " +
                    "size=\"${num(weekdaySize)}\" fontFamily=\"mipro-semibold\" color=\"${color(live.weekday)}\" textExp=\"formatDate('E',#time_sys)\" />"),
                emptyMap(), live.still, onlyFancy = true, updater = "DateTime.Day",
            ),
        ) }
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
                    fun pivot(p: Float) = num(if (layered) (SIZE - SHOWN) / 2f + p * SHOWN / SIZE else p)
                    // (The picture shows the hand at [shown] degrees; it turns by the time's angle less that.)
                    val angle = if (h.minute) "#minute * 6" else "#hour12 * 30 + #minute / 2"
                    "<Image x=\"0\" y=\"0\" pivotX=\"${pivot(h.pivotX)}\" pivotY=\"${pivot(h.pivotY)}\" " +
                        "rotation=\"$angle - ${num(h.shown)}\" src=\"hand$i.png\" />"
                },
                live.hands.withIndex().associate { (i, h) -> "hand$i.png" to h.picture },
                live.handsStill, onlyFancy = true, updater = "DateTime.Minute",
            ),
        ) + listOfNotNull(live.top?.let { Layer(listOf(image("top.png")), mapOf("top.png" to it), it, onlyFancy = false, updater = null) })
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
