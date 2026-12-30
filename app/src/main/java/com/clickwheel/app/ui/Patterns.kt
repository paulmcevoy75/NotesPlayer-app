package com.clickwheel.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.sin
import kotlin.random.Random

/** Paints a body texture. Seeded, so it looks the same every time. */
fun DrawScope.drawPattern(pattern: Pattern, color: Color) {
    when (pattern) {
        Pattern.NONE -> Unit
        Pattern.BRUSHED -> brushed(color)
        Pattern.WOOD -> wood(color)
        Pattern.CIRCUIT -> circuit(color)
        Pattern.WAVES -> waves(color)
        Pattern.LICHEN -> lichen(color)
        Pattern.CRACKS -> cracks(color)
        Pattern.DUNES -> dunes(color)
        Pattern.VEINS -> veins(color)
        Pattern.CARBON -> carbon(color)
        Pattern.GRID -> grid(color)
        Pattern.HEX -> hex(color)
    }
}

/** Carbon-fibre twill: little offset blocks catching the light one way, then the other. */
private fun DrawScope.carbon(color: Color) {
    val c = 7f
    var y = 0f; var row = 0
    while (y < size.height) {
        var x = 0f; var col = 0
        while (x < size.width) {
            val lit = (col + row) % 2 == 0
            val g = androidx.compose.ui.graphics.Brush.linearGradient(
                if (lit) listOf(color, Color.Transparent) else listOf(Color.Transparent, color.copy(alpha = color.alpha * 0.6f)),
                Offset(x, y), Offset(x + c, y + c))
            drawRect(g, Offset(x, y), androidx.compose.ui.geometry.Size(c, c))
            x += c; col++
        }
        y += c; row++
    }
}

/** A fine engineering grid, every fifth line a little stronger. */
private fun DrawScope.grid(color: Color) {
    val step = 12f
    var i = 0; var x = 0f
    while (x < size.width) { drawLine(color.copy(alpha = color.alpha * if (i % 5 == 0) 1.6f else 0.7f), Offset(x, 0f), Offset(x, size.height), 1f); x += step; i++ }
    i = 0; var y = 0f
    while (y < size.height) { drawLine(color.copy(alpha = color.alpha * if (i % 5 == 0) 1.6f else 0.7f), Offset(0f, y), Offset(size.width, y), 1f); y += step; i++ }
}

/** A faint hexagon mesh. */
private fun DrawScope.hex(color: Color) {
    val r = 16f
    val w = r * kotlin.math.sqrt(3f)
    var row = 0; var y = 0f
    while (y < size.height + r) {
        var x = if (row % 2 == 0) 0f else w / 2
        while (x < size.width + w) {
            val p = Path()
            for (k in 0..6) {
                val a = Math.toRadians((60.0 * k) - 30.0)
                val px = x + r * kotlin.math.cos(a).toFloat(); val py = y + r * sin(a).toFloat()
                if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
            }
            drawPath(p, color, style = Stroke(1f))
            x += w
        }
        y += r * 1.5f; row++
    }
}

/** Slow overlapping currents, like light on moving water. */
private fun DrawScope.waves(color: Color) {
    val rnd = Random(11)
    for (i in 0 until 46) {
        val y0 = size.height * i / 46f
        val amp = 6f + rnd.nextFloat() * 18f
        val f1 = 0.006f + rnd.nextFloat() * 0.01f
        val f2 = 0.017f + rnd.nextFloat() * 0.02f
        val ph = rnd.nextFloat() * 6.28f
        val p = Path().apply { moveTo(0f, y0) }
        var x = 0f
        while (x <= size.width) { x += 10f; p.lineTo(x, y0 + amp * sin(x * f1 + ph) + amp * 0.35f * sin(x * f2 + ph * 2)) }
        drawPath(p, color.copy(alpha = color.alpha * (0.3f + rnd.nextFloat() * 0.9f).coerceAtMost(1f)), style = Stroke(1f + rnd.nextFloat() * 2f))
    }
}

/** Soft rings of lichen and moss on stone. */
private fun DrawScope.lichen(color: Color) {
    val rnd = Random(5)
    repeat(70) {
        val c = Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height)
        val r = 6f + rnd.nextFloat() * rnd.nextFloat() * 70f
        drawCircle(color.copy(alpha = color.alpha * 0.45f), r, c)
        drawCircle(color.copy(alpha = color.alpha * 0.9f), r, c, style = Stroke(1.5f))
        repeat(3 + rnd.nextInt(5)) {
            val a = rnd.nextFloat() * 6.28f
            val d = r * (0.8f + rnd.nextFloat() * 0.6f)
            drawCircle(color.copy(alpha = color.alpha * 0.7f), 2f + rnd.nextFloat() * r * 0.25f,
                Offset(c.x + d * kotlin.math.cos(a), c.y + d * sin(a)))
        }
    }
}

/** Glowing seams in charcoal: branching, jagged lines. */
private fun DrawScope.cracks(color: Color) {
    val rnd = Random(77)
    fun crack(x0: Float, y0: Float, ang: Float, len: Float, w: Float, depth: Int) {
        var x = x0; var y = y0; var a = ang
        val p = Path().apply { moveTo(x, y) }
        var left = len
        while (left > 0) {
            val seg = 8f + rnd.nextFloat() * 14f
            a += (rnd.nextFloat() - 0.5f) * 0.9f
            x += seg * kotlin.math.cos(a); y += seg * sin(a); left -= seg
            p.lineTo(x, y)
            if (depth < 2 && rnd.nextFloat() < 0.08f) crack(x, y, a + (if (rnd.nextBoolean()) 0.9f else -0.9f), len * 0.45f, w * 0.6f, depth + 1)
        }
        drawPath(p, color.copy(alpha = color.alpha * 0.35f), style = Stroke(w * 3.5f))
        drawPath(p, color, style = Stroke(w))
    }
    repeat(16) { crack(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height, rnd.nextFloat() * 6.28f, 120f + rnd.nextFloat() * 260f, 1.2f + rnd.nextFloat() * 1.6f, 0) }
}

/** Wind ripples in sand: close, wavy, slightly bunched lines. */
private fun DrawScope.dunes(color: Color) {
    val rnd = Random(3)
    var y = -20f
    while (y < size.height + 20f) {
        val amp = 5f + rnd.nextFloat() * 9f
        val f = 0.008f + rnd.nextFloat() * 0.004f
        val ph = y * 0.02f
        val p = Path().apply { moveTo(0f, y) }
        var x = 0f
        while (x <= size.width) { x += 10f; p.lineTo(x, y + amp * sin(x * f + ph) + 3f * sin(x * 0.05f + ph)) }
        drawPath(p, color.copy(alpha = color.alpha * (0.5f + rnd.nextFloat() * 0.5f)), style = Stroke(1.2f + rnd.nextFloat() * 1.5f))
        y += 9f + rnd.nextFloat() * 8f
    }
}

/** Leaf veins: a few midribs with branching side veins. */
private fun DrawScope.veins(color: Color) {
    val rnd = Random(19)
    repeat(7) {
        val x0 = rnd.nextFloat() * size.width
        val tilt = (rnd.nextFloat() - 0.5f) * 0.6f
        val p = Path().apply { moveTo(x0, size.height + 20f) }
        var x = x0; var y = size.height + 20f
        while (y > -20f) {
            y -= 24f; x += tilt * 24f + (rnd.nextFloat() - 0.5f) * 6f
            p.lineTo(x, y)
            val side = if (rnd.nextBoolean()) 1f else -1f
            val len = 30f + rnd.nextFloat() * 70f
            val q = Path().apply { moveTo(x, y); quadraticTo(x + side * len * 0.5f, y - len * 0.15f, x + side * len, y - len * 0.55f) }
            drawPath(q, color.copy(alpha = color.alpha * 0.7f), style = Stroke(1.2f))
        }
        drawPath(p, color, style = Stroke(2.2f))
    }
}

private fun DrawScope.brushed(color: Color) {
    val rnd = Random(7)
    var y = 0f
    while (y < size.height) {
        val a = color.alpha * (0.5f + rnd.nextFloat())
        drawLine(color.copy(alpha = a.coerceAtMost(1f)), Offset(0f, y), Offset(size.width, y), 1f)
        y += 2f + rnd.nextFloat() * 2f
    }
}

private fun DrawScope.wood(color: Color) {
    val rnd = Random(42)
    val lines = 70
    for (i in 0 until lines) {
        val baseY = size.height * i / lines + rnd.nextFloat() * 10f
        val amp = 4f + rnd.nextFloat() * 14f
        val freq = 0.004f + rnd.nextFloat() * 0.006f
        val phase = rnd.nextFloat() * 6.28f
        val p = Path()
        var x = 0f
        p.moveTo(0f, baseY + amp * sin(phase))
        while (x <= size.width) {
            x += 12f
            // grain drifts and bunches up around a few "knots"
            val knot = sin(x * 0.0015f + i * 0.35f) * amp * 0.6f
            p.lineTo(x, baseY + amp * sin(x * freq + phase) + knot)
        }
        val w = 1f + rnd.nextFloat() * 2.5f
        drawPath(p, color.copy(alpha = color.alpha * (0.4f + rnd.nextFloat() * 0.8f).coerceAtMost(1f)), style = Stroke(width = w))
    }
}

private fun DrawScope.circuit(color: Color) {
    val rnd = Random(2026)
    val grid = 18f
    repeat(55) {
        var x = (rnd.nextInt((size.width / grid).toInt().coerceAtLeast(1)) * grid)
        var y = (rnd.nextInt((size.height / grid).toInt().coerceAtLeast(1)) * grid)
        val p = Path().apply { moveTo(x, y) }
        drawCircle(color, radius = 3.5f, center = Offset(x, y))
        repeat(2 + rnd.nextInt(4)) {
            val len = grid * (2 + rnd.nextInt(7))
            if (rnd.nextBoolean()) x += if (rnd.nextBoolean()) len else -len else y += if (rnd.nextBoolean()) len else -len
            p.lineTo(x, y)
        }
        drawPath(p, color, style = Stroke(width = 2f))
        drawCircle(color, radius = 4.5f, center = Offset(x, y), style = Stroke(width = 2f))
    }
}
