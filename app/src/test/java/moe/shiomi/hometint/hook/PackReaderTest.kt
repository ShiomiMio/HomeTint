// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** What the launcher side takes from an icon pack's map (PackSource.Reader). */
class PackReaderTest {
    /** Elements as a parser gives them; [breaks]: an error after the last one, as in a cut file. */
    private fun parser(vararg elements: Pair<String, Map<String, String>>, breaks: Boolean = false): XmlPullParser {
        var at = -1
        fun attributes() = elements[at].second.entries.toList()
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XmlPullParser::class.java)) { _, method, args ->
            when (method.name) {
                "getEventType" -> XmlPullParser.START_DOCUMENT
                "next" -> {
                    at++
                    if (at < elements.size) XmlPullParser.START_TAG
                    else if (breaks) throw XmlPullParserException("cut")
                    else XmlPullParser.END_DOCUMENT
                }
                "getName" -> elements[at].first
                "getAttributeCount" -> elements[at].second.size
                "getAttributeName" -> attributes()[args[0] as Int].key
                "getAttributeValue" -> if (args.size == 1) attributes()[args[0] as Int].value else elements[at].second[args[1]]
                else -> error("not expected here: ${method.name}")
            }
        } as XmlPullParser
    }

    private fun item(component: String, drawable: String) = "item" to mapOf("component" to component, "drawable" to drawable)

    @Test
    fun anAppsFirstEntryStandsForItsOtherActivities() {
        val r = PackSource.Reader("pack")
        r.read(parser(item("ComponentInfo{com.a/.Main}", "a"), item("ComponentInfo{com.a/com.a.Other}", "b"), item(":CALCULATOR", "c")))
        assertEquals(mapOf("com.a" to "a", "com.a/com.a.Main" to "a", "com.a/com.a.Other" to "b"), r.items.toMap())
        assertEquals(mapOf(":CALCULATOR" to "c"), r.keywords.toMap())
    }

    /** Apps' own icons drawn into a pack aren't its icons: the app is one it has none for. */
    @Test
    fun anAppsOwnIconIsNoneOfThePacks() {
        val r = PackSource.Reader("pack")
        r.read(parser(item("ComponentInfo{com.a/com.a.Main}", "ht_c_com_a"), item("ComponentInfo{com.b/com.b.Main}", "ht_o_com_b")))
        assertEquals(mapOf("com.a" to "ht_c_com_a", "com.a/com.a.Main" to "ht_c_com_a"), r.items.toMap())
    }

    /** A copy that breaks off counts as far as it goes, and says so: another copy of the map may be whole. */
    @Test
    fun aCutMapKeepsWhatCameBefore() {
        val cut = PackSource.Reader("pack")
        assertFalse(cut.readAll(parser(item("ComponentInfo{com.a/com.a.Main}", "a"), breaks = true)))
        assertTrue(cut.any())
        assertEquals("a", cut.items["com.a"])
        val empty = PackSource.Reader("pack")
        assertFalse(empty.readAll(parser(breaks = true)))
        assertFalse(empty.any())
        assertTrue(PackSource.Reader("pack").readAll(parser(item("ComponentInfo{com.a/com.a.Main}", "a"))))
    }

    /** vivo's copy of the map in a HomeTint pack: its pictures of clocks are the clocks again, other uncut icons stay. */
    @Test
    fun picturesOfClocksAreTheClocks() {
        val r = PackSource.Reader("pack")
        r.read(parser(item("ComponentInfo{com.c/com.c.Clock}", "ht_w_k_com_c"), item("ComponentInfo{com.a/com.a.Main}", "ht_w_a_com_a")))
        r.moving()
        assertEquals("ht_k_com_c", r.items["com.c/com.c.Clock"])
        assertEquals("ht_w_a_com_a", r.items["com.a/com.a.Main"])
    }

    @Test
    fun aPackInVivosShapeHasOnePlate() {
        val r = PackSource.Reader("pack")
        r.read(parser("iconback" to mapOf("img1" to "one", "img2" to "two"), "iconupon" to mapOf("img1" to "upon"), "scale" to mapOf("factor" to "0.8")))
        assertEquals(listOf("one", "two"), r.backs.toList())
        r.firstPlateOnly()
        assertEquals(listOf("one"), r.backs.toList())
        assertNull(r.upon)
        assertEquals(0.8f, r.scale)
    }
}
