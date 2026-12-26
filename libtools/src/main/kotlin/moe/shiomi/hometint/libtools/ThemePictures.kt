// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import moe.shiomi.hometint.format.HwtTheme
import java.awt.AlphaComposite
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * The pictures converting a Huawei / Honor theme into a library needs drawn (HwtTheme.toLibrary), as HomeTint draws
 * them on a phone (app: HwtPictures), with the JDK: PNG only (the JDK reads no WebP: WebP icons go into the library
 * as they are, but nothing is drawn from one), and a layered icon made flat in Android's default round shape (a phone uses its own; the layers are kept too).
 */
object ThemePictures : HwtTheme.Pictures {
    /** Largest side a picture made here gets. */
    private const val MAX_SIDE = 512

    /** Least and most scale of an app's icon in a fallback, as a library zip takes it (LibraryZip). */
    private const val MIN_SCALE = 0.01f
    private const val MAX_SCALE = 2f

    /** [b] to draw with, in sRGB as a phone draws it (a theme's pictures are Display P3: [Pictures.inSrgb]). */
    private fun read(b: ByteArray?): BufferedImage? = b?.let(Pictures::image)

    private fun png(img: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()

    private fun canvas(w: Int, h: Int = w) = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)

    private fun smooth(g: java.awt.Graphics2D) {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    }

    /** Layers drawn as Android draws an adaptive icon: the middle two thirds, in a circle, at their own size. */
    override fun flat(foreground: ByteArray?, background: ByteArray?): ByteArray? {
        val fg = read(foreground)
        val bg = read(background)
        if (fg == null && bg == null) return null
        val layer = maxOf(fg?.width ?: 0, fg?.height ?: 0, bg?.width ?: 0, bg?.height ?: 0)
        val side = (layer * 2 / 3).coerceIn(1, MAX_SIDE)
        // (The layers 1.5 times the icon, a sixth of them past each side.)
        val full = side * 3 / 2
        val off = -(full - side) / 2
        val layers = canvas(side)
        layers.createGraphics().apply {
            smooth(this)
            for (l in listOfNotNull(bg, fg)) drawImage(l, off, off, full, full, null)
            dispose()
        }
        val out = canvas(side)
        out.createGraphics().apply {
            smooth(this)
            fill(Ellipse2D.Float(0f, 0f, side.toFloat(), side.toFloat()))
            composite = AlphaComposite.SrcIn
            drawImage(layers, 0, 0, null)
            dispose()
        }
        return png(out)
    }

    override fun square(hand: ByteArray): ByteArray? {
        val h = read(hand) ?: return null
        if (h.width == h.height) return png(h)
        val side = maxOf(h.width, h.height)
        val out = canvas(side)
        out.createGraphics().apply { drawImage(h, (side - h.width) / 2, (side - h.height) / 2, null); dispose() }
        return png(out)
    }

    /** At most [MAX_SIDE] a side: the canvas and the picture on it scaled alike (a clock's layers fill the icon each). */
    override fun drawn(width: Int, height: Int, layers: List<HwtTheme.Layer>): ByteArray? {
        val k = minOf(1.0, MAX_SIDE / maxOf(width, height).toDouble())
        val out = canvas(maxOf(1, Math.round(width * k).toInt()), maxOf(1, Math.round(height * k).toInt()))
        out.createGraphics().apply {
            smooth(this)
            // (One picture at a time: a live icon's many, all held at once, could take all the memory.)
            for (l in layers) {
                val p = read(l.picture) ?: return null
                val t = java.awt.geom.AffineTransform.getRotateInstance(Math.toRadians(l.degrees), width * k / 2, height * k / 2)
                t.concatenate(java.awt.geom.AffineTransform(k, 0.0, 0.0, k, l.left * k, l.top * k))
                drawImage(p, t, null)
            }
            dispose()
        }
        return png(out)
    }

    /**
     * Huawei's launcher keeps of an app's icon what [mask] covers (alpha), the icon scaled so its picture is as wide as
     * the mask's covering part and a pixel (S − 8 of the S-wide plate without a mask); a library's mask cuts away what it
     * covers, the icon scaled by a factor of the plate. So the mask is turned over and the factor taken from its width.
     */
    override fun fallback(backs: List<ByteArray>, mask: ByteArray?, border: ByteArray?): HwtTheme.Fallback? {
        val plates = backs.mapNotNull { b -> read(b)?.let(::png) }
        val m = read(mask)
        val b = read(border)
        val upon = b?.takeIf { !transparent(it) }?.let(::png)
        val side = (m ?: b ?: backs.firstNotNullOfOrNull(::read))?.width ?: return null
        val scale: Float
        val cut: ByteArray?
        if (m != null) {
            val box = coveredWidth(m)
            scale = if (box > 0) (box + 1f) / side else 1f
            cut = png(inverted(m))
        } else {
            scale = (side - 8f) / side
            cut = null
        }
        if (plates.isEmpty() && cut == null && upon == null && scale == 1f) return null
        return HwtTheme.Fallback(plates, cut, upon, scale.coerceIn(MIN_SCALE, MAX_SCALE))
    }

    override fun plate(plate: ByteArray, mask: ByteArray?, upon: ByteArray?): ByteArray? {
        val p = read(plate) ?: return null
        val side = maxOf(p.width, p.height).coerceIn(1, MAX_SIDE)
        val out = canvas(side)
        out.createGraphics().apply {
            smooth(this)
            drawImage(p, 0, 0, side, side, null)
            read(mask)?.let { composite = AlphaComposite.DstIn; drawImage(it, 0, 0, side, side, null); composite = AlphaComposite.SrcOver }
            read(upon)?.let { drawImage(it, 0, 0, side, side, null) }
            dispose()
        }
        return png(out)
    }

    private fun alpha(img: BufferedImage, x: Int, y: Int) = img.getRGB(x, y) ushr 24

    /** Whether nothing of [img] shows. */
    private fun transparent(img: BufferedImage): Boolean {
        for (y in 0 until img.height) for (x in 0 until img.width) if (alpha(img, x, y) != 0) return false
        return true
    }

    /** Width of the part of [img] anything shows in (0 when nothing does). */
    private fun coveredWidth(img: BufferedImage): Int {
        var left = img.width
        var right = -1
        for (y in 0 until img.height) for (x in 0 until img.width) if (alpha(img, x, y) != 0) {
            if (x < left) left = x
            if (x > right) right = x
        }
        return if (right < left) 0 else right - left + 1
    }

    /** [img]'s alpha turned over (black where it was clear, and the other way). */
    private fun inverted(img: BufferedImage): BufferedImage {
        val out = canvas(img.width, img.height)
        for (y in 0 until img.height) for (x in 0 until img.width) out.setRGB(x, y, (255 - alpha(img, x, y)) shl 24)
        return out
    }
}
