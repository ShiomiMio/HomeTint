package moe.shiomi.hometint.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** A Chinese list's last "和" and the spaces around it. */
class SpacedListTest {
    @Test
    fun numbersAndLatinWordsGetASpace() {
        assertEquals(listOf("2 条待确认", " 1 条新反馈"), spaced(listOf("2 条待确认", "1 条新反馈")))
        assertEquals(listOf("微信", "PayPal ", "支付宝"), spaced(listOf("微信", "PayPal", "支付宝")))
        assertEquals(listOf("微信", "支付宝"), spaced(listOf("微信", "支付宝")))
    }
}
