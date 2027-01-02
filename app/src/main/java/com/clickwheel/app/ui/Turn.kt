package com.clickwheel.app.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * One touch on a round knob, as clicks. Near the middle a wobble of a millimetre is half a turn by angle, so nothing
 * counts as turning there: a press in the middle stays a press. Positions are from the knob's centre.
 */
internal class Turn(private val step: Float, private val radius: Float, private val downX: Float, private val downY: Float) {
    private var last: Float? = if (hypot(downX, downY) < radius * MIDDLE) null else atan2(downY, downX)
    private var acc = 0f
    private var travelled = 0f
    private var moved = 0f
    /** How far the last move turned the knob, for drawing it. */
    var turned = 0f; private set

    /** The finger is now here: how many clicks that makes (minus = backwards). */
    fun move(x: Float, y: Float): Int {
        turned = 0f
        moved = maxOf(moved, hypot(x - downX, y - downY))
        if (hypot(x, y) < radius * MIDDLE) { last = null; return 0 }
        val a = atan2(y, x)
        val from = last
        last = a
        if (from == null) return 0
        var d = a - from
        if (d > PI) d -= (2 * PI).toFloat()
        if (d < -PI) d += (2 * PI).toFloat()
        // straight across the middle between two samples: not a turn
        if (abs(d) > 1.6f) return 0
        turned = d; acc += d; travelled += abs(d)
        val n = (acc / step).toInt()
        acc -= n * step
        return n
    }

    /** Lifted without turning or sliding: a press. */
    val isPress get() = travelled < 0.2f && moved < radius * MIDDLE

    private companion object { const val MIDDLE = 0.35f }
}
