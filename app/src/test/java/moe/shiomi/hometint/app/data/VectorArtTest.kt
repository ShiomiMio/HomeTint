// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import androidx.core.graphics.PathParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorArtTest {
    private fun svg(body: String, attrs: String = """viewBox="0 0 24 24"""") =
        VectorArt.read("""<svg xmlns="http://www.w3.org/2000/svg" $attrs>$body</svg>""".toByteArray())

    private fun solid(p: VectorArt.Paint?) = (p as VectorArt.Paint.Solid).argb

    @Test
    fun svgPathsAndShapes() {
        val art = svg("""<path d="M0 0h24v24z"/><rect x="2" y="2" width="4" height="4" rx="1"/><circle cx="12" cy="12" r="3"/>
            <ellipse cx="5" cy="5" rx="2" ry="1"/><line x1="0" y1="0" x2="1" y2="1" stroke="red"/><polygon points="0,0 1,0 1,1"/>""")
        assertNotNull(art)
        art!!
        assertEquals(24f, art.width)
        assertEquals(6, art.shapes.size)
        // Black fill by default; a line has no area, only its stroke.
        assertEquals(0xFF000000.toInt(), solid(art.shapes[0].fill))
        assertEquals(0xFFFF0000.toInt(), solid(art.shapes[4].stroke))
        assertTrue(art.shapes[1].path.contains('A'))
    }

    @Test
    fun viewBoxOffsetAndSizeWithoutViewBox() {
        val art = svg("""<path d="M10 10h1v1z"/>""", """viewBox="10 10 4 2"""")!!
        assertEquals(4f, art.width)
        assertEquals(2f, art.height)
        assertEquals(-10f, art.shapes[0].transform.e)
        val sized = svg("""<path d="M0 0h1v1z"/>""", """width="48px" height="32"""")!!
        assertEquals(48f, sized.width)
        assertEquals(32f, sized.height)
    }

    @Test
    fun stylesCascade() {
        val art = svg("""<style>.a{fill:#00f} #b{fill:rgb(0,255,0)} path{stroke:#fff}</style>
            <g fill="red" opacity="0.5"><path d="M0 0h1v1z"/><path class="a" d="M0 0h1v1z"/>
            <path class="a" id="b" style="fill-opacity:.5" d="M0 0h1v1z"/></g>""")!!
        assertEquals(3, art.shapes.size)
        assertEquals(0x80FF0000.toInt(), solid(art.shapes[0].fill))
        assertEquals(0x800000FF.toInt(), solid(art.shapes[1].fill))
        assertEquals(0x4000FF00, solid(art.shapes[2].fill))
        assertEquals(0x80FFFFFF.toInt(), solid(art.shapes[0].stroke))
    }

    @Test
    fun noneAndHiddenAreLeftOut() {
        assertNull(svg("""<path d="M0 0h1v1z" fill="none"/><path d="M0 0h1v1z" display="none"/><g visibility="hidden"><path d="M0 0z"/></g>"""))
        assertNull(svg("""<text>hi</text><image href="x.png"/>"""))
    }

    @Test
    fun colours() {
        assertEquals(0xFF112233.toInt(), VectorArt.cssColor("#123"))
        assertEquals(0x44112233, VectorArt.cssColor("#11223344"))
        assertEquals(0x80FF0000.toInt(), VectorArt.cssColor("rgba(255, 0, 0, 0.5)"))
        assertEquals(0xFFFF0000.toInt(), VectorArt.cssColor("rgb(100% 0% 0%)"))
        assertEquals(0xFF00FF00.toInt(), VectorArt.cssColor("hsl(120, 100%, 50%)"))
        assertEquals(0xFF123456.toInt(), VectorArt.cssColor("currentColor", 0xFF123456.toInt()))
        assertNull(VectorArt.cssColor("bogus"))
    }

    @Test
    fun everyColourName() {
        assertEquals(0xFFFF6347.toInt(), solid(svg("""<rect width="1" height="1" fill="Tomato"/>""")!!.shapes[0].fill))
        assertEquals(0xFFF0F8FF.toInt(), VectorArt.cssColor("aliceblue"))
        assertEquals(0xFF663399.toInt(), VectorArt.cssColor("rebeccapurple"))
        assertEquals(0xFF9ACD32.toInt(), VectorArt.cssColor("yellowgreen"))
        assertEquals(0, VectorArt.cssColor("transparent"))
    }

    @Test
    fun unknownPaintsTakeTheParents() {
        val art = svg("""<g fill="red" stroke="blue"><path fill="inherit" stroke="bogus" d="M0 0h1v1z"/><path style="fill:unset" d="M0 0h1v1z"/></g>
            <path fill="bogus" stroke="bogus" d="M0 0h1v1z"/><path fill="NONE" stroke="lime" d="M0 0h1v1z"/>
            <g color="teal"><path color="currentColor" fill="currentColor" d="M0 0h1v1z"/></g>""")!!
        assertEquals(0xFFFF0000.toInt(), solid(art.shapes[0].fill))
        assertEquals(0xFF0000FF.toInt(), solid(art.shapes[0].stroke))
        assertEquals(0xFFFF0000.toInt(), solid(art.shapes[1].fill))
        // (Black and no stroke where nothing says otherwise.)
        assertEquals(0xFF000000.toInt(), solid(art.shapes[2].fill))
        assertNull(art.shapes[2].stroke)
        assertNull(art.shapes[3].fill)
        assertEquals(0xFF008080.toInt(), solid(art.shapes[4].fill))
    }

    /** What Android's parser makes of path data [d]: each command with its numbers. */
    private fun commands(d: String) = PathParser.createNodesFromPathData(d).map { it.type to it.params }

    private fun assertSamePath(spaced: String, d: String) {
        val a = commands(spaced)
        val b = commands(VectorArt.arcFlags(d))
        assertEquals(a.map { it.first }, b.map { it.first })
        for ((x, y) in a.zip(b)) assertArrayEquals(d, x.second, y.second, 0f)
    }

    @Test
    fun arcFlagsWithoutSpaces() {
        assertSamePath("M5 3a2 2 0 0 0-2 2v2z", "M5 3a2 2 0 00-2 2v2z")
        assertSamePath("M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z", "M12 22a10 10 0 100-20 10 10 0 000 20z")
        assertSamePath("M1 1A1 1 0 0 1 1.5 .5a.5 .5 0 0 1 .5 .5", "M1 1A1 1 0 011.5.5a.5.5 0 01.5.5")
        assertSamePath("M1 1a1 1 0 0 1 1e1 2L3 4", "M1 1a1,1,0,0,1,1e1,2L3 4")
        // As it is with the flags apart already, and lines broken between numbers.
        assertSamePath("M5 3a2 2 0 0 0-2 2v2z", "M5 3a2 2 0 0 0-2 2v2z")
        assertSamePath("M5 3a2 2 0 0 0 -2 2v2z", "M5 3a2 2\n0 0\t0 -2 2v2z")
    }

    @Test
    fun otherPathDataIsLeftAlone() {
        assertEquals("M0 0h1v1z", VectorArt.arcFlags("M0 0h1v1z"))
        // An arc that isn't one: too few numbers, a flag that is none.
        assertEquals("M0 0a1 1 0 0 1 2", VectorArt.arcFlags("M0 0a1 1 0 0 1 2"))
        assertEquals("M0 0a1 1 0 2 1 2 2z", VectorArt.arcFlags("M0 0a1 1 0 2 1 2 2z"))
    }

    @Test
    fun transforms() {
        val t = VectorArt.transform("translate(10 20) scale(2)")
        assertEquals(2f, t.a)
        assertEquals(10f, t.e)
        assertEquals(20f, t.f)
        val r = VectorArt.transform("rotate(90 1 1)")
        // (1+(y-1)·-1, 1+(x-1)): the point (2, 1) goes to (1, 2).
        assertEquals(1f, r.a * 2 + r.c * 1 + r.e, 1e-4f)
        assertEquals(2f, r.b * 2 + r.d * 1 + r.f, 1e-4f)
        val art = svg("""<g transform="translate(5,0)"><path transform="scale(2)" d="M0 0h1v1z"/></g>""")!!
        assertEquals(2f, art.shapes[0].transform.a)
        assertEquals(5f, art.shapes[0].transform.e)
    }

    @Test
    fun useAndSymbol() {
        val art = svg("""<defs><path id="p" d="M0 0h1v1z" fill="blue"/><symbol id="s"><circle r="1"/></symbol></defs>
            <use href="#p" x="3"/><use xmlns:xlink="http://www.w3.org/1999/xlink" xlink:href="#s" y="4"/>""")!!
        // Nothing inside <defs> is drawn: only the two uses.
        assertEquals(2, art.shapes.size)
        assertEquals(3f, art.shapes[0].transform.e)
        assertEquals(0xFF0000FF.toInt(), solid(art.shapes[0].fill))
        assertEquals(4f, art.shapes[1].transform.f)
    }

    @Test
    fun selfReferencingUseStops() {
        val art = svg("""<g id="g"><path d="M0 0h1v1z"/><use href="#g"/></g>""")
        assertEquals(1, art!!.shapes.size)
    }

    @Test
    fun gradients() {
        val art = svg("""<defs><linearGradient id="a"><stop offset="0" stop-color="red"/><stop offset="100%" stop-color="blue" stop-opacity=".5"/></linearGradient>
            <radialGradient id="b" href="#a" gradientUnits="userSpaceOnUse" cx="12" cy="12" r="6"/></defs>
            <path fill="url(#a)" d="M0 0h1v1z"/><path fill="url(#b)" d="M0 0h1v1z"/><path fill="url(#missing) green" d="M0 0h1v1z"/>""")!!
        val lin = art.shapes[0].fill as VectorArt.Paint.Linear
        assertFalse(lin.userSpace)
        assertEquals(1f, lin.x2)
        assertEquals(0x800000FF.toInt(), lin.stops[1].argb)
        val rad = art.shapes[1].fill as VectorArt.Paint.Radial
        assertTrue(rad.userSpace)
        assertEquals(6f, rad.r)
        assertEquals(2, rad.stops.size)
        assertEquals(0xFF008000.toInt(), solid(art.shapes[2].fill))
    }

    @Test
    fun clipPaths() {
        val art = svg("""<clipPath id="c"><rect width="10" height="10"/></clipPath><path clip-path="url(#c)" d="M0 0h24v24z"/>""")!!
        assertEquals(1, art.shapes[0].clips.size)
        assertEquals(1, art.shapes[0].clips[0].size)
    }

    @Test
    fun entitiesAreRefused() {
        val bomb = """<?xml version="1.0"?><!DOCTYPE svg [<!ENTITY a "aaaa">]><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1 1"><path d="M0 0h1v1z"/></svg>"""
        assertNull(VectorArt.read(bomb.toByteArray()))
        val external = """<!DOCTYPE svg SYSTEM "file:///etc/passwd"><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1 1"><path d="M0 0h1v1z"/></svg>"""
        // A plain DOCTYPE (as editors write) is dropped, nothing is loaded.
        assertNotNull(VectorArt.read(external.toByteArray()))
    }

    @Test
    fun androidVector() {
        val xml = """<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"
            android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="12" android:alpha="0.5">
            <group android:translateX="2" android:scaleX="2"><path android:fillColor="#8000FF00" android:pathData="M0 0h1v1z"/></group>
            <clip-path android:pathData="M0 0h12v12z"/>
            <path android:strokeColor="?attr/colorControlNormal" android:strokeWidth="2" android:strokeLineCap="round" android:fillType="evenOdd" android:pathData="M0 0L5 5"/>
            <path android:pathData="M0 0h1v1z"><aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="0" android:startY="0"
              android:endX="1" android:endY="0" android:startColor="#FFF" android:endColor="#000"/></aapt:attr></path>
            </vector>"""
        val art = VectorArt.read(xml.toByteArray())!!
        assertEquals(24f, art.width)
        assertEquals(12f, art.height)
        assertEquals(3, art.shapes.size)
        assertEquals(0x4000FF00, solid(art.shapes[0].fill))
        assertEquals(2f, art.shapes[0].transform.a)
        assertEquals(2f, art.shapes[0].transform.e)
        val stroked = art.shapes[1]
        assertNull(stroked.fill)
        assertEquals(0x80000000.toInt(), solid(stroked.stroke))
        assertEquals(VectorArt.Cap.ROUND, stroked.cap)
        assertTrue(stroked.evenOdd)
        assertEquals(1, stroked.clips.size)
        val g = art.shapes[2].fill as VectorArt.Paint.Linear
        assertEquals(0x80FFFFFF.toInt(), g.stops[0].argb)
    }

    @Test
    fun androidTint() {
        val xml = """<vector xmlns:android="http://schemas.android.com/apk/res/android" android:viewportWidth="24" android:viewportHeight="24"
            android:tint="#80FF0000"><path android:fillColor="@android:color/white" android:pathData="M0 0h1v1z"/>
            <path android:fillColor="#80FFFFFF" android:pathData="M0 0h1v1z"/></vector>"""
        val art = VectorArt.read(xml.toByteArray())!!
        assertEquals(0x80FF0000.toInt(), solid(art.shapes[0].fill))
        assertEquals(0x40FF0000, solid(art.shapes[1].fill))
    }

    @Test
    fun notVectors() {
        assertNull(VectorArt.read("<html><body/></html>".toByteArray()))
        assertNull(VectorArt.read("not xml".toByteArray()))
        assertFalse(VectorArt.looksLikeXml(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertTrue(VectorArt.looksLikeXml("\uFEFF  <svg/>".toByteArray()))
    }
}
