package com.clickwheel.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.clickwheel.app.WheelEvent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

private val PI_F = PI.toFloat()
private val TWO_PI_F = (2 * PI).toFloat()
private const val CENTER_RATIO = 0.37f

/** 0 = MENU (top), 1 = next (right), 2 = play/pause (bottom), 3 = previous (left). */
private fun zoneOf(v: Offset): Int {
    val deg = atan2(v.y, v.x) * 180f / PI_F
    return when {
        deg >= -135f && deg < -45f -> 0
        deg >= -45f && deg < 45f -> 1
        deg >= 45f && deg < 135f -> 2
        else -> 3
    }
}

@Composable
fun ClickWheel(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val measurer = rememberTextMeasurer()
    var pressed by remember { mutableIntStateOf(-1) }
    val emit by rememberUpdatedState(onEvent)
    val clicker by rememberUpdatedState(clicks)

    fun tick() {
        if (clicker) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    Canvas(
        modifier
            .aspectRatio(1f)
            .pointerInput(Unit) {
                val step = PI_F / 10f // one "click" every 18 degrees
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.width / 2f
                    val v0 = down.position - c
                    if (v0.getDistance() > r) return@awaitEachGesture
                    val inCenter = v0.getDistance() < r * CENTER_RATIO
                    val zone = if (inCenter) 4 else zoneOf(v0)
                    pressed = zone
                    var last = atan2(v0.y, v0.x)
                    var acc = 0f
                    var travelled = 0f
                    var rotating = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) {
                            if (!rotating) {
                                val held = ch.uptimeMillis - down.uptimeMillis
                                val e = when (zone) {
                                    0 -> WheelEvent.Menu
                                    1 -> WheelEvent.Next
                                    2 -> WheelEvent.PlayPause
                                    3 -> WheelEvent.Prev
                                    else -> if (held > 550) WheelEvent.SelectLong else WheelEvent.Select
                                }
                                tick()
                                emit(e)
                            }
                            break
                        }
                        val v = ch.position - c
                        if (!inCenter && v.getDistance() > r * 0.2f) {
                            val a = atan2(v.y, v.x)
                            var d = a - last
                            if (d > PI_F) d -= TWO_PI_F
                            if (d < -PI_F) d += TWO_PI_F
                            last = a
                            acc += d
                            travelled += abs(d)
                            if (!rotating && travelled > 0.22f) {
                                rotating = true
                                pressed = -1
                            }
                            if (rotating) {
                                while (acc >= step) { acc -= step; tick(); emit(WheelEvent.Tick(1)) }
                                while (acc <= -step) { acc += step; tick(); emit(WheelEvent.Tick(-1)) }
                            }
                        }
                        ch.consume()
                    }
                    pressed = -1
                }
            }
    ) {
        val r = size.minDimension / 2f
        val c = center
        // Ring
        drawCircle(
            brush = Brush.verticalGradient(listOf(skin.wheelTop, skin.wheelBottom), startY = c.y - r, endY = c.y + r),
            radius = r, center = c,
        )
        drawCircle(color = skin.wheelBorder, radius = r - 1f, center = c, style = Stroke(width = 2f))
        if (pressed in 0..3) {
            val start = when (pressed) { 0 -> -135f; 1 -> -45f; 2 -> 45f; else -> 135f }
            drawArc(
                color = Color.Black.copy(alpha = 0.07f), startAngle = start, sweepAngle = 90f, useCenter = true,
                topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r),
            )
        }
        // Centre button
        val cr = r * CENTER_RATIO
        drawCircle(color = Color.Black.copy(alpha = 0.06f), radius = cr + 3f, center = c)
        drawCircle(
            brush = Brush.verticalGradient(listOf(skin.centerTop, skin.centerBottom), startY = c.y - cr, endY = c.y + cr),
            radius = cr, center = c,
        )
        drawCircle(color = skin.centerBorder, radius = cr, center = c, style = Stroke(width = 1.5f))
        if (pressed == 4) drawCircle(color = Color.Black.copy(alpha = 0.10f), radius = cr, center = c)

        // Labels
        val label = skin.label
        val menu = measurer.measure(
            "MENU",
            TextStyle(color = label, fontSize = (r * 0.105f).toSp(), fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
        )
        drawText(menu, topLeft = Offset(c.x - menu.size.width / 2f, c.y - r * 0.80f - menu.size.height / 2f))
        val s = r * 0.085f
        skipGlyph(c.x + r * 0.79f, c.y, s, forward = true, color = label)
        skipGlyph(c.x - r * 0.79f, c.y, s, forward = false, color = label)
        playPauseGlyph(c.x, c.y + r * 0.79f, s, label)
    }
}

private fun DrawScope.triangle(cx: Float, cy: Float, s: Float, right: Boolean, color: Color) {
    val p = Path().apply {
        if (right) { moveTo(cx - s / 2, cy - s / 2); lineTo(cx + s / 2, cy); lineTo(cx - s / 2, cy + s / 2) }
        else { moveTo(cx + s / 2, cy - s / 2); lineTo(cx - s / 2, cy); lineTo(cx + s / 2, cy + s / 2) }
        close()
    }
    drawPath(p, color)
}

private fun DrawScope.skipGlyph(cx: Float, cy: Float, s: Float, forward: Boolean, color: Color) {
    val dir = if (forward) 1f else -1f
    triangle(cx - dir * s * 0.55f, cy, s, forward, color)
    triangle(cx + dir * s * 0.35f, cy, s, forward, color)
    val barX = cx + dir * s * 0.9f
    drawRect(color, topLeft = Offset(barX - s * 0.09f, cy - s / 2), size = Size(s * 0.18f, s))
}

private fun DrawScope.playPauseGlyph(cx: Float, cy: Float, s: Float, color: Color) {
    triangle(cx - s * 0.55f, cy, s, true, color)
    drawRect(color, topLeft = Offset(cx + s * 0.25f, cy - s / 2), size = Size(s * 0.2f, s))
    drawRect(color, topLeft = Offset(cx + s * 0.6f, cy - s / 2), size = Size(s * 0.2f, s))
}
