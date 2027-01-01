// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import moe.shiomi.hometint.app.data.AppRule
import moe.shiomi.hometint.app.data.ColorRule
import moe.shiomi.hometint.app.data.ColorShape
import moe.shiomi.hometint.app.data.Config
import moe.shiomi.hometint.app.data.LibIcon
import moe.shiomi.hometint.app.data.LibraryRef
import moe.shiomi.hometint.app.data.Origin
import moe.shiomi.hometint.core.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Several apps changed at once: the libraries offered for them, and what each one gets. */
class BatchChangeTest {
    private val one = LibraryRef("L1", "One", enabled = true, count = 3, matched = 3, color = 1)
    private val two = LibraryRef("L2", "Two", enabled = false, count = 1, matched = 1, color = 1)
    private val icons = mapOf(
        "L1" to listOf(
            LibIcon("maps", "i1", "com.maps"), LibIcon("phone", "i2", "com.contacts/.Phone"), LibIcon("contacts", "i3", "com.contacts"),
            LibIcon("maps", "c1", "com.maps", color = true),
        ),
        "L2" to listOf(LibIcon("mail", "i4", "com.mail"), LibIcon("mail", "c4", "com.mail", color = true)),
    )
    private val maps = "com.maps/.Main"
    private val phone = "com.contacts/.Phone"
    private val people = "com.contacts/.People"
    private val other = "com.other/.Main"

    private fun choices(targets: List<String>, color: Boolean = false) = LibraryChoice.of(listOf(one, two), targets, color, { icons.getValue(it) })

    @Test
    fun aLibraryIsOfferedForTheAppsItHasAnIconFor() {
        assertEquals(listOf("L1"), choices(listOf(maps, other)).map { it.lib.id })
        // (One that is switched off too, as on an app's page.)
        assertEquals(listOf("L1", "L2"), choices(listOf(maps, "com.mail/.Main"), color = true).map { it.lib.id })
        assertEquals(emptyList<String>(), choices(listOf(phone), color = true).map { it.lib.id })
    }

    @Test
    fun eachAppGetsItsOwnIconAndTheOthersStay() {
        val before = Config(rules = mapOf(
            "com.maps" to AppRule(Rules.Kind.GENERATED, scale = 1.2f), "com.other" to AppRule(Rules.Kind.NATIVE), "com.contacts" to AppRule(Rules.Kind.NONE),
        ))
        val apps = listOf(maps to "com.maps", phone to phone, other to "com.other")
        val (after, undo) = batchConfig(before, apps, choices(apps.map { it.first }).single().monet())!!
        assertEquals(2, undo.count)
        assertEquals(AppRule(Rules.Kind.FILE, "i1", null, 1.2f, Origin(Origin.KIND_LIBRARY, library = "L1", name = "maps")), after.rules["com.maps"])
        assertEquals(AppRule(Rules.Kind.FILE, "i2", null, 1f, Origin(Origin.KIND_LIBRARY, library = "L1", name = "phone")), after.rules[phone])
        assertEquals(before.rules["com.other"], after.rules["com.other"])
        assertEquals(before.rules["com.contacts"], after.rules["com.contacts"])
    }

    @Test
    fun anEntryPointWithoutAnIconOfItsOwnGetsTheApps() {
        assertEquals("contacts", choices(listOf(people)).single().iconFor(people)?.name)
    }

    /** Phone in the Contacts package gets the library's Phone, not its Contacts; other brands' apps of a kind the one it has. */
    @Test
    fun anAppWithoutAnIconGetsOneOfItsKind() {
        val dialer = LibIcon("dialer", "i6", "com.android.dialer")
        val people = LibIcon("contacts", "i7", "com.contacts")
        fun of(vararg t: String) = LibraryChoice.of(listOf(one), t.toList(), false, { listOf(dialer, people) }) { mapOf(phone to dialer, "com.clock" to dialer) }.single()
        assertEquals("dialer", of(phone).iconFor(phone)?.name)
        assertEquals("contacts", of(this.people).iconFor(this.people)?.name)
        assertEquals("dialer", of("com.clock/.Main").iconFor("com.clock/.Main")?.name)
    }

    @Test
    fun resettingOneEntryPointLeavesTheOther() {
        val before = Config(rules = mapOf("com.contacts" to AppRule(Rules.Kind.NONE)))
        val (after, undo) = batchConfig(before, listOf(phone to phone), { _, _, _ -> null to null }) { listOf(phone, people) }!!
        assertEquals(mapOf(people to AppRule(Rules.Kind.NONE)), after.rules)
        assertEquals(1, undo.count)
    }

    @Test
    fun aColourIconKeepsItsShape() {
        val before = Config(colorRules = mapOf("com.maps" to ColorRule(null, ColorShape.SYSTEM)))
        val (after, undo) = batchConfig(before, listOf(maps to "com.maps"), choices(listOf(maps), color = true).single().color())!!
        assertEquals(mapOf("com.maps" to ColorRule("c1", ColorShape.SYSTEM, "library", "One")), after.colorRules)
        assertEquals(1, undo.count)
    }

    @Test
    fun aColourIconTakesTheLibrarysShape() {
        val cut = one.copy(shape = ColorShape.SYSTEM)
        val icon = LibIcon("c", "c1", "com.maps", color = true)
        val choice = LibraryChoice.of(listOf(cut), listOf(maps), true, { listOf(icon) }).single()
        // (On Auto; on the system's icon; and one cut out of shape on purpose, which stays so.)
        for ((rule, shape) in listOf(null to ColorShape.SYSTEM, ColorRule(null) to ColorShape.SYSTEM, ColorRule("mine") to ColorShape.KEEP)) {
            val before = Config(colorRules = if (rule == null) emptyMap() else mapOf("com.maps" to rule))
            val (after, _) = batchConfig(before, listOf(maps to "com.maps"), choice.color())!!
            assertEquals(shape, after.colorRules.values.single().shape)
        }
    }

    @Test
    fun nothingIsChangedWithoutAnIcon() {
        assertNull(batchConfig(Config(), listOf(other to "com.other"), choices(listOf(maps)).single().monet()))
    }

    @Test
    fun aBorrowedIconsCopyComesAfterTheLibrarysOwn() {
        val copies = listOf(LibIcon("borrowed", "i8", "com.maps", source = "pkg:com.other"), LibIcon("own", "i9", "com.maps"))
        assertEquals("own", LibraryChoice.of(listOf(one), listOf(maps), false, { copies }).single().iconFor(maps)?.name)
        assertEquals("borrowed", LibraryChoice.of(listOf(one), listOf(maps), false, { copies.take(1) }).single().iconFor(maps)?.name)
    }
}
