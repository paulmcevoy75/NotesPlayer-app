package com.clickwheel.app.ui

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clickwheel.app.AppViewModel
import com.clickwheel.app.player.MusicFeatures
import kotlin.math.cos
import kotlin.math.sin
import com.clickwheel.app.currentUri

/** The music's state this frame, smoothed so it breathes instead of flickering. */
private class Pulse {
    var level = 0f; var bass = 0f; var mid = 0f; var high = 0f; var beat = 0f
    fun follow(target: Float, now: Float, up: Float, down: Float) = now + (target - now) * (if (target > now) up else down)
}

/**
 * A kaleidoscopic fractal that moves with the music: loudness opens it up and brightens it, the bass turns and
 * zooms it, the mids reshape it, the highs shift its colours, and each beat flashes through it.
 * Android 13+ draws it on the graphics chip; older phones get a fractal tree kaleidoscope.
 */
@Composable
fun MusicVisualizer(vm: AppViewModel, modifier: Modifier = Modifier) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var feats by remember(ps.mediaId) { mutableStateOf(ps.mediaId?.let { MusicFeatures.cached(it) }) }
    LaunchedEffect(ps.mediaId) {
        val id = ps.mediaId ?: return@LaunchedEffect
        if (feats == null) vm.currentUri()?.let { feats = MusicFeatures.load(ctx, id, it) }
    }
    val pulse = remember { Pulse() }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                val p = vm.player()
                val pos = p?.currentPosition ?: 0L
                val playing = p?.isPlaying == true
                val f = feats
                // while it's still working out the song (or paused), drift gently
                val lv = if (f != null && playing) f.at(pos + 60, f.level) else 0.15f + 0.05f * sin(t * 0.7f)
                pulse.level = pulse.follow(lv, pulse.level, 0.5f, 0.08f)
                pulse.bass = pulse.follow(if (f != null && playing) f.at(pos + 60, f.bass) else 0.1f, pulse.bass, 0.6f, 0.1f)
                pulse.mid = pulse.follow(if (f != null && playing) f.at(pos + 60, f.mid) else 0.1f, pulse.mid, 0.3f, 0.06f)
                pulse.high = pulse.follow(if (f != null && playing) f.at(pos + 60, f.high) else 0.1f, pulse.high, 0.4f, 0.08f)
                pulse.beat = pulse.follow(if (f != null && playing) f.at(pos + 40, f.beat) else 0f, pulse.beat, 0.9f, 0.12f)
                // time runs faster when the music is busier
                t += dt * (0.6f + 1.4f * pulse.level + 1.5f * pulse.beat) * (if (playing) 1f else 0.3f)
            }
        }
    }
    val style by vm.prefs.vizStyle.flow.collectAsStateWithLifecycle()
    Box(modifier.background(Color.Black)) {
        when (style) {
            "kandinsky" -> Canvas(Modifier.fillMaxSize()) { kandinsky(t, pulse) }
            "strings" -> Canvas(Modifier.fillMaxSize()) { strings(t, pulse) }
            "tree" -> Canvas(Modifier.fillMaxSize()) { treeKaleidoscope(t, pulse) }
            else -> if (Build.VERSION.SDK_INT >= 33) ShaderFractal(t, pulse, Modifier.fillMaxSize())
                else Canvas(Modifier.fillMaxSize()) { treeKaleidoscope(t, pulse) }
        }
    }
}

// ------------------------------------------------------------------------------------ Kandinsky

private val KANDINSKY = listOf(
    Color(0xFF1F3A93), Color(0xFFC8102E), Color(0xFFF2C14E), Color(0xFF111111), Color(0xFF6B3FA0),
    Color(0xFF2A9D8F), Color(0xFFE76F51), Color(0xFFE9A6B5),
)

/**
 * A moving abstract composition in the spirit of Kandinsky: circles with halos breathe with the bass, straight
 * lines swing and thicken on the beat, triangles turn with the mids, a little checkerboard flickers with the highs,
 * and the warm paper brightens with the loudness.
 */
private fun DrawScope.kandinsky(t: Float, p: Pulse) {
    val w = size.width; val h = size.height; val m = size.minDimension
    val paper = 0.86f + 0.1f * p.level
    drawRect(Color(paper, paper * 0.95f, paper * 0.84f))
    val rnd = kotlin.random.Random(7)
    // lines crossing the canvas
    repeat(9) { k ->
        val cx = w * rnd.nextFloat(); val cy = h * rnd.nextFloat()
        val a = rnd.nextFloat() * 3.14f + t * 0.05f * (if (k % 2 == 0) 1 else -1) + p.bass * 0.4f * (if (k % 3 == 0) 1 else -1)
        val len = m * (0.4f + 0.5f * rnd.nextFloat())
        val dx = cos(a) * len / 2; val dy = sin(a) * len / 2
        drawLine(Color(0xFF111111).copy(alpha = 0.75f), Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), 1.5f + 6f * p.beat * rnd.nextFloat() + 2f * (k % 3))
    }
    // a small checkerboard that flickers with the highs
    val gx = w * 0.62f; val gy = h * 0.18f; val cell = m * 0.035f
    for (i in 0 until 5) for (j in 0 until 5) {
        val on = ((i + j + (t * 2 + p.high * 6).toInt()) % 2 == 0)
        drawRect(if (on) KANDINSKY[(i * 5 + j) % KANDINSKY.size].copy(alpha = 0.4f + 0.6f * p.high) else Color.Black.copy(alpha = 0.08f),
            Offset(gx + i * cell, gy + j * cell), androidx.compose.ui.geometry.Size(cell * 0.92f, cell * 0.92f))
    }
    // triangles turning with the mids
    repeat(4) { k ->
        val c = Offset(w * (0.15f + 0.7f * rnd.nextFloat()), h * (0.15f + 0.7f * rnd.nextFloat()))
        val r = m * (0.06f + 0.06f * rnd.nextFloat()) * (1f + 0.6f * p.mid)
        val rot = t * 0.3f * (k + 1) * 0.4f + p.mid * 2f
        val path = androidx.compose.ui.graphics.Path().apply {
            for (v in 0 until 3) {
                val a = rot + v * 2.094f
                val pt = Offset(c.x + cos(a) * r, c.y + sin(a) * r)
                if (v == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
            }
            close()
        }
        drawPath(path, KANDINSKY[(k + 1) % KANDINSKY.size].copy(alpha = 0.85f))
    }
    // arcs
    repeat(3) { k ->
        val c = Offset(w * rnd.nextFloat(), h * rnd.nextFloat())
        val r = m * (0.12f + 0.1f * rnd.nextFloat())
        drawArc(KANDINSKY[(k + 4) % KANDINSKY.size], t * 20f * (k + 1) + p.bass * 90f, 140f + 60f * p.level, false,
            Offset(c.x - r, c.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r),
            style = androidx.compose.ui.graphics.drawscope.Stroke(4f + 10f * p.mid))
    }
    // circles with halos, the heart of it: the big one breathes with the bass, the others drift
    repeat(7) { k ->
        val bx = 0.15f + 0.7f * rnd.nextFloat(); val by = 0.15f + 0.7f * rnd.nextFloat()
        val c = Offset(w * (bx + 0.05f * sin(t * 0.21f + k)), h * (by + 0.05f * cos(t * 0.17f + k * 1.7f)))
        val band = when (k % 4) { 0 -> p.bass; 1 -> p.mid; 2 -> p.high; else -> p.level }
        val r = m * (if (k == 0) 0.16f else 0.04f + 0.05f * rnd.nextFloat()) * (0.8f + 0.7f * band + 0.2f * p.beat)
        drawCircle(KANDINSKY[(k + 2) % KANDINSKY.size].copy(alpha = 0.25f), r * 1.5f, c)
        drawCircle(KANDINSKY[k % KANDINSKY.size].copy(alpha = 0.9f), r, c)
        drawCircle(KANDINSKY[(k + 5) % KANDINSKY.size], r * 0.45f, c)
    }
}

// ------------------------------------------------------------------------------------ Strings

/**
 * Strings with nodes: five strings, each played by a different part of the music – bass, mids, highs, loudness
 * and the beat. Each vibrates as a standing wave; the beads on it swell with its part, and on a beat threads of
 * light run between the strings.
 */
private fun DrawScope.strings(t: Float, p: Pulse) {
    drawRect(Color(0xFF070B18))
    val w = size.width; val h = size.height
    val parts = listOf(p.bass, p.mid, p.high, p.level, p.beat)
    val colors = listOf(Color(0xFFFF5E5B), Color(0xFFFFC857), Color(0xFF7BDFF2), Color(0xFFB794F6), Color(0xFFFFFFFF))
    val nodes = 13
    val pts = Array(parts.size) { Array(nodes) { Offset.Zero } }
    for ((i, v) in parts.withIndex()) {
        val baseY = h * (i + 1) / (parts.size + 1)
        val mode = i + 1
        val amp = h * 0.07f * (0.15f + v)
        val wobble = sin(t * (2f + i * 0.7f))
        val path = androidx.compose.ui.graphics.Path()
        val steps = 80
        for (sIdx in 0..steps) {
            val x = w * sIdx / steps
            val y = baseY + amp * sin(3.1416f * mode * sIdx / steps) * wobble
            if (sIdx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, colors[i].copy(alpha = 0.5f + 0.4f * v), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f + 3f * v))
        for (n in 0 until nodes) {
            val f = (n + 0.5f) / nodes
            val x = w * f
            val y = baseY + amp * sin(3.1416f * mode * f) * wobble
            pts[i][n] = Offset(x, y)
            val r = 2.5f + 9f * v * (0.6f + 0.4f * sin(t * 3f + n))
            drawCircle(colors[i].copy(alpha = 0.25f), r * 2.2f, pts[i][n])
            drawCircle(colors[i], r, pts[i][n])
        }
    }
    // on the beat: threads between neighbouring strings
    if (p.beat > 0.15f) for (i in 0 until parts.size - 1) for (n in 0 until nodes step 2) {
        drawLine(Color.White.copy(alpha = 0.35f * p.beat), pts[i][n], pts[i + 1][(n + (t * 2).toInt()) % nodes], 1f)
    }
}

private const val SHADER = """
uniform float2 res;
uniform float t;
uniform float lvl;
uniform float bass;
uniform float mid;
uniform float high;
uniform float beat;

half3 pal(float x) {
    return half3(0.5 + 0.5 * cos(6.2831 * (x + float3(0.0, 0.33, 0.67))));
}

half4 main(float2 fc) {
    float2 uv = (fc * 2.0 - res) / min(res.x, res.y);
    float zoom = 1.7 - 0.6 * lvl - 0.35 * beat;
    uv *= zoom;
    float a = t * 0.07 + bass * 0.8;
    float s = sin(a);
    float c = cos(a);
    uv = float2(c * uv.x - s * uv.y, s * uv.x + c * uv.y);
    float r = length(uv);
    // six-fold mirror
    float seg = 6.2831 / 6.0;
    float ang = mod(atan(uv.y, uv.x), seg);
    ang = abs(ang - seg * 0.5);
    float2 p = r * float2(cos(ang), sin(ang));
    float2 k = float2(0.80 + 0.10 * sin(t * 0.13) + 0.18 * mid, 0.60 + 0.08 * cos(t * 0.11) + 0.14 * high);
    float acc = 0.0;
    float glow = 0.0;
    for (int i = 0; i < 11; i++) {
        p = abs(p) / dot(p, p) - k;
        float l = length(p);
        acc += exp(-l * (3.2 - 2.2 * lvl));
        glow += 0.015 / (abs(p.x * p.y) + 0.015);
    }
    float v = acc / 11.0;
    half3 col = pal(v * 1.6 + t * 0.03 + high * 0.5) * half(0.3 + 1.5 * v);
    col += pal(t * 0.05 + 0.5) * half(glow * 0.012 * (0.3 + 1.2 * beat));
    col *= half(0.55 + 0.9 * lvl + 0.7 * beat);
    col *= half(smoothstep(2.2, 0.3, r / zoom));
    return half4(col, 1.0);
}
"""

@RequiresApi(33)
@Composable
private fun ShaderFractal(t: Float, p: Pulse, modifier: Modifier) {
    val shader = remember { runCatching { android.graphics.RuntimeShader(SHADER) }.getOrNull() }
    val brush = remember(shader) { shader?.let { ShaderBrush(it) } }
    Canvas(modifier) {
        if (shader == null || brush == null) { treeKaleidoscope(t, p); return@Canvas }
        shader.setFloatUniform("res", size.width, size.height)
        shader.setFloatUniform("t", t)
        shader.setFloatUniform("lvl", p.level)
        shader.setFloatUniform("bass", p.bass)
        shader.setFloatUniform("mid", p.mid)
        shader.setFloatUniform("high", p.high)
        shader.setFloatUniform("beat", p.beat)
        drawRect(brush)
    }
}

/** Older phones: a branching fractal tree, mirrored eight ways, breathing with the music. */
private fun DrawScope.treeKaleidoscope(t: Float, p: Pulse) {
    val c = center
    val base = size.minDimension * (0.12f + 0.1f * p.level + 0.05f * p.beat)
    val spread = 0.35f + 0.5f * p.mid + 0.1f * sin(t * 0.5f)
    fun hue(x: Float) = Color.hsv(((x * 360f) % 360f + 360f) % 360f, 0.8f, (0.5f + 0.5f * p.level).coerceIn(0f, 1f))
    for (k in 0 until 8) {
        rotate(k * 45f + t * 8f + p.bass * 30f, c) {
            fun branch(o: Offset, ang: Float, len: Float, depth: Int) {
                if (depth == 0 || len < 2f) return
                val e = Offset(o.x + cos(ang) * len, o.y + sin(ang) * len)
                drawLine(hue(t * 0.03f + depth * 0.09f + p.high * 0.3f).copy(alpha = 0.35f + 0.5f * depth / 7f), o, e, 1f + depth * 0.5f + p.beat * 2f)
                branch(e, ang - spread, len * 0.7f, depth - 1)
                branch(e, ang + spread, len * 0.7f, depth - 1)
            }
            branch(c, -1.5708f, base, 7)
        }
    }
}
