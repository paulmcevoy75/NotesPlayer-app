package com.clickwheel.app

import com.clickwheel.app.data.TipTimes
import com.clickwheel.app.data.Tips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TipsTest {
    @Test fun shownOnlyAfterFiveDifferentDays() {
        var t = TipTimes()
        repeat(20) { t = t.usedOn(100) }
        assertFalse(t.due(100))
        for (d in 101L..103L) t = t.usedOn(d)
        assertFalse(t.due(103))
        assertTrue(t.usedOn(110).due(110))
    }

    @Test fun maybeLaterWaitsTwoWeeksAndOffIsForGood() {
        val t = TipTimes(days = 5, lastDay = 100)
        assertFalse(t.later(100).due(113))
        assertTrue(t.later(100).due(114))
        assertFalse(t.copy(off = true).due(9999))
    }

    @Test fun theLinkCarriesTheAmount() {
        assertEquals("https://paypal.me/paulmcevoyguitars/5USD", Tips.link(5))
        assertEquals("https://paypal.me/paulmcevoyguitars", Tips.link(null))
    }
}
