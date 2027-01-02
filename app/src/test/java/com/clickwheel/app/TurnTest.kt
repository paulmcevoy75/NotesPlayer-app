package com.clickwheel.app

import com.clickwheel.app.ui.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class TurnTest {
    private val step = (PI / 12).toFloat()
    private fun around(from: Int, to: Int, r: Float = 240f): Pair<Turn, Int> {
        fun at(deg: Int) = (cos(Math.toRadians(deg.toDouble())) * r).toFloat() to (sin(Math.toRadians(deg.toDouble())) * r).toFloat()
        val (x, y) = at(from); val t = Turn(step, 300f, x, y); var n = 0
        for (d in if (to > from) from..to step 3 else from downTo to step 3) { val (a, b) = at(d); n += t.move(a, b) }
        return t to n
    }

    @Test fun aWobblyPressInTheMiddleIsAPress() {
        val t = Turn(step, 300f, -6f, -5f)
        assertEquals(0, listOf(4f to 3f, 8f to 7f, -7f to 2f, 6f to -9f).sumOf { (x, y) -> t.move(x, y) })
        assertTrue(t.isPress)
    }

    @Test fun turningStillCountsEveryClick() {
        assertEquals(6, around(0, 93).second)
        assertEquals(-6, around(93, 0).second)
        assertEquals(6, around(140, 233).second) // over the 180° seam
        assertFalse(around(0, 93).first.isPress)
    }

    @Test fun slidingAcrossTheMiddleIsNeitherTurnNorPress() {
        val t = Turn(step, 300f, -250f, 5f)
        assertEquals(0, t.move(-120f, 5f) + t.move(0f, 5f) + t.move(120f, 5f) + t.move(250f, 5f))
        assertFalse(t.isPress)
        assertEquals(0, Turn(step, 300f, -250f, 5f).move(250f, 5f))
    }
}
