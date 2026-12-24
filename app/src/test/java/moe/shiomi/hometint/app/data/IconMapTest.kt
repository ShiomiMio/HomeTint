// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.data

import java.io.FileNotFoundException
import java.io.IOException
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.xmlpull.v1.XmlPullParser

/** Which copy of its icon map a pack is read from, when it has several and one of them breaks off. */
class IconMapTest {
    /** A copy of the map: an item for each of [apps], then the end, or what makes the parser give up ([broken]). */
    private fun copy(vararg apps: String, broken: Boolean = false) = IconPacks.MapCopy { reader ->
        val tags = listOf("scale" to mapOf("factor" to "0.5")) +
            apps.map { "item" to mapOf("component" to "ComponentInfo{$it/$it.Main}", "drawable" to it.replace('.', '_')) }
        var at = -1
        reader(Proxy.newProxyInstance(javaClass.classLoader, arrayOf(XmlPullParser::class.java)) { _, method, args ->
            when (method.name) {
                "getEventType" -> XmlPullParser.START_DOCUMENT
                "next" -> when {
                    ++at < tags.size -> XmlPullParser.START_TAG
                    broken -> throw IOException("not well-formed")
                    else -> XmlPullParser.END_DOCUMENT
                }
                "getName" -> tags[at].first
                "getAttributeCount" -> tags[at].second.size
                "getAttributeName" -> tags[at].second.keys.elementAt(args[0] as Int)
                "getAttributeValue" -> if (args.size == 1) tags[at].second.values.elementAt(args[0] as Int) else tags[at].second[args[1]]
                else -> error(method.name)
            }
        } as XmlPullParser)
    }

    private val missing = IconPacks.MapCopy { throw FileNotFoundException("appfilter.xml") }

    private fun drawables(vararg copies: IconPacks.MapCopy) = IconPacks.contents(copies.toList()).items.map { it.drawable }

    @Test
    fun theFirstWholeCopy() {
        assertEquals(listOf("com_a", "com_b"), drawables(copy("com.a", "com.b"), copy("com.c")))
        // One that breaks off gives way to a whole one, with nothing of it kept.
        assertEquals(listOf("com_c"), drawables(copy("com.a", "com.b", broken = true), copy("com.c")))
        assertEquals(listOf("com_c"), drawables(copy(broken = true), missing, copy("com.c")))
    }

    @Test
    fun aCutCopyWhereNoneIsWhole() {
        val map = IconPacks.contents(listOf(copy("com.a", "com.b", broken = true), missing))
        assertEquals(listOf("com_a", "com_b"), map.items.map { it.drawable })
        assertEquals(listOf("ComponentInfo{com.a/com.a.Main}"), map.items[0].components)
        assertEquals(0.5f, map.scale, 0f)
        assertEquals(listOf("com_c"), drawables(copy(broken = true), copy("com.c", broken = true)))
    }

    @Test
    fun noIconMap() {
        assertThrows(FileNotFoundException::class.java) { IconPacks.contents(listOf(missing)) }
        // (Why the pack's own copy couldn't be read, not that it has no other.)
        assertEquals("not well-formed", assertThrows(IOException::class.java) { IconPacks.contents(listOf(copy(broken = true), missing)) }.message)
    }
}
