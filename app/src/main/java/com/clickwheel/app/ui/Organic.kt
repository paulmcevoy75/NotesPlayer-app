package com.clickwheel.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate as drawRotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clickwheel.app.WheelEvent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.launch

/*
 * Five organic control surfaces. Each one speaks the same WheelEvents as the others:
 *  - Tide Pool:   circle a ripple pool to scroll, tap it to select.
 *  - Fiddlehead:  turn a curled fern frond to scroll, tap it to select.
 *  - River Stone: stroke a smooth stone up and down to scroll, tap it to select.
 *  - Ember:       turn a glowing coal to scroll, tap it to select.
 *  - Dune:        sweep across the sand left and right to scroll, tap it to select.
 * Holding the surface (or any long press on it) opens the options menu, as on the other skins.
 * Four natural "keys" underneath: back (MENU), previous, play/pause, next.
 */

@Composable
private fun organicTick(clicks: Boolean): () -> Unit {
    val view = LocalView.current
    val on by rememberUpdatedState(clicks)
    return remember { { if (on) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } }
}

/** Turning gesture around the centre; quiet taps select, holds open options. */
private fun Modifier.rotary(
    stepRadians: Float,
    tick: () -> Unit,
    emit: () -> (WheelEvent) -> Unit,
    onTurn: (Float) -> Unit,
    onPress: (Boolean, Offset) -> Unit,
) = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val c = Offset(size.width / 2f, size.height / 2f)
        var last = atan2(down.position.y - c.y, down.position.x - c.x)
        var acc = 0f; var travelled = 0f
        onPress(true, down.position)
        while (true) {
            val ev = awaitPointerEvent()
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
            if (!ch.pressed) {
                if (travelled < 0.2f) {
                    tick()
                    emit()(if (ch.uptimeMillis - down.uptimeMillis > 550) WheelEvent.SelectLong else WheelEvent.Select)
                }
                break
            }
            val a = atan2(ch.position.y - c.y, ch.position.x - c.x)
            var d = a - last
            if (d > PI) d -= (2 * PI).toFloat()
            if (d < -PI) d += (2 * PI).toFloat()
            last = a; acc += d; travelled += abs(d); onTurn(d); onPress(true, ch.position)
            while (acc >= stepRadians) { acc -= stepRadians; tick(); emit()(WheelEvent.Tick(1)) }
            while (acc <= -stepRadians) { acc += stepRadians; tick(); emit()(WheelEvent.Tick(-1)) }
            ch.consume()
        }
        onPress(false, Offset.Zero)
    }
}

/** Straight stroking gesture (up/down or left/right); quiet taps select, holds open options. */
private fun Modifier.stroke(
    vertical: Boolean,
    stepPx: Float,
    tick: () -> Unit,
    emit: () -> (WheelEvent) -> Unit,
    onMove: (Float) -> Unit,
    onPress: (Boolean, Offset) -> Unit,
) = pointerInput(vertical) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var last = down.position
        var acc = 0f; var travelled = 0f
        onPress(true, down.position)
        while (true) {
            val ev = awaitPointerEvent()
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
            if (!ch.pressed) {
                if (travelled < 14f) {
                    tick()
                    emit()(if (ch.uptimeMillis - down.uptimeMillis > 550) WheelEvent.SelectLong else WheelEvent.Select)
                }
                break
            }
            val d = if (vertical) ch.position.y - last.y else ch.position.x - last.x
            last = ch.position; acc += d; travelled += abs(d); onMove(d); onPress(true, ch.position)
            while (acc >= stepPx) { acc -= stepPx; tick(); emit()(WheelEvent.Tick(1)) }
            while (acc <= -stepPx) { acc += stepPx; tick(); emit()(WheelEvent.Tick(-1)) }
            ch.consume()
        }
        onPress(false, Offset.Zero)
    }
}

/** An irregular rounded outline (pebble, seed, coal), the same every time for a given seed. */
private fun blob(seed: Int, w: Float, h: Float, wobble: Float = 0.08f): Path {
    val rnd = Random(seed)
    val k1 = rnd.nextFloat() * 6.28f; val k2 = rnd.nextFloat() * 6.28f
    val a1 = wobble * (0.6f + rnd.nextFloat()); val a2 = wobble * 0.5f * (0.6f + rnd.nextFloat())
    val p = Path()
    val n = 64
    for (i in 0..n) {
        val t = i * 2 * PI.toFloat() / n
        val r = 1f + a1 * sin(2 * t + k1) + a2 * sin(3 * t + k2)
        val x = w / 2 + cos(t) * w / 2 * r * 0.96f
        val y = h / 2 + sin(t) * h / 2 * r * 0.96f
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    return p
}

/** A natural key: a pebble / seed / shell / ember shape with a glyph. */
@Composable
private fun NatureKey(
    modifier: Modifier,
    seed: Int,
    top: Color,
    bottom: Color,
    rim: Color,
    tick: () -> Unit,
    onClick: () -> Unit,
    repeat: Boolean = false,
    decorate: DrawScope.(pressed: Boolean) -> Unit = {},
    glyph: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val click by rememberUpdatedState(onClick)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Box(
        modifier.pointerInput(repeat) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    // ◀◀ ▶▶ keep going while held
                    val job = if (repeat) scope.launch {
                        tick(); click()
                        kotlinx.coroutines.delay(350)
                        while (true) { tick(); click(); kotlinx.coroutines.delay(90) }
                    } else null
                    tryAwaitRelease()
                    job?.cancel()
                    pressed = false
                },
                onTap = { if (!repeat) { tick(); click() } },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = blob(seed, size.width, size.height, 0.07f)
            // soft shadow, body, rim light
            translate(0f, size.height * 0.05f) { drawPath(p, Color.Black.copy(alpha = 0.22f)) }
            drawPath(p, Brush.verticalGradient(if (pressed) listOf(bottom, top) else listOf(top, bottom)))
            drawPath(p, rim, style = Stroke(1.5.dp.toPx()))
            decorate(pressed)
        }
        glyph()
    }
}

@Composable
private fun NatureGlyph(kind: String, color: Color) {
    Canvas(Modifier.fillMaxSize(0.34f)) {
        val s = size.minDimension * 0.6f
        val cx = center.x; val cy = center.y
        fun tri(x: Float, right: Boolean) {
            val p = Path().apply {
                if (right) { moveTo(x - s / 2, cy - s / 2); lineTo(x + s / 2, cy); lineTo(x - s / 2, cy + s / 2) }
                else { moveTo(x + s / 2, cy - s / 2); lineTo(x - s / 2, cy); lineTo(x + s / 2, cy + s / 2) }
                close()
            }
            drawPath(p, color)
        }
        when (kind) {
            "menu" -> { // a curling "back" arrow
                val p = Path().apply {
                    moveTo(cx + s * 0.6f, cy + s * 0.55f)
                    quadraticTo(cx + s * 0.6f, cy - s * 0.35f, cx - s * 0.2f, cy - s * 0.35f)
                }
                drawPath(p, color, style = Stroke(s * 0.2f, cap = StrokeCap.Round))
                val h = Path().apply { moveTo(cx - s * 0.55f, cy - s * 0.35f); lineTo(cx - s * 0.1f, cy - s * 0.75f); lineTo(cx - s * 0.1f, cy + s * 0.05f); close() }
                drawPath(h, color)
            }
            "prev" -> { tri(cx + s * 0.25f, false); tri(cx - s * 0.45f, false) }
            "next" -> { tri(cx - s * 0.25f, true); tri(cx + s * 0.45f, true) }
            "loop" -> loopSymbol(cx, cy, s, color)
            "star" -> starSymbol(cx, cy, s, color)
            "star-off" -> starSymbol(cx, cy, s, color, on = false)
            "skip-prev" -> skipSymbol(cx, cy, s, color, forward = false)
            "skip-next" -> skipSymbol(cx, cy, s, color, forward = true)
            "rew" -> { tri(cx + s * 0.25f, false); tri(cx - s * 0.45f, false) }
            "ff" -> { tri(cx - s * 0.25f, true); tri(cx + s * 0.45f, true) }
            "repeat" -> repeatSymbol(cx, cy, s, color, one = false)
            "repeat-one" -> repeatSymbol(cx, cy, s, color, one = true)
            "shuffle" -> shuffleSymbol(cx, cy, s, color)
            "play" -> {
                tri(cx - s * 0.35f, true)
                drawRect(color, Offset(cx + s * 0.3f, cy - s / 2), Size(s * 0.18f, s))
                drawRect(color, Offset(cx + s * 0.62f, cy - s / 2), Size(s * 0.18f, s))
            }
        }
    }
}

/**
 * The keys under every organic surface, set like stones (uneven sizes and heights), in two rows: the play keys
 * (previous song, back, play/pause, forward, next song) and below them back, repeat, shuffle, the slow-downer and ★.
 */
@Composable
private fun NatureKeys(
    skin: Skin,
    tick: () -> Unit,
    emit: (WheelEvent) -> Unit,
    seedBase: Int,
    playColor: Color,
    keys: KeyState = KeyState(),
    decorate: DrawScope.(Int, Boolean) -> Unit = { _, _ -> },
) {
    class K(val kind: String, val ev: WheelEvent, val w: Float, val repeat: Boolean = false, val color: Color)
    val off = skin.label.copy(alpha = 0.5f)
    val rows = listOf(
        listOf(
            K("skip-prev", WheelEvent.Prev, 0.92f, color = skin.label),
            K("rew", WheelEvent.Rewind, 0.92f, repeat = true, color = skin.label),
            K("play", WheelEvent.PlayPause, 1.18f, color = if (keys.playing) playColor else Color.White),
            K("ff", WheelEvent.FastForward, 0.92f, repeat = true, color = skin.label),
            K("skip-next", WheelEvent.Next, 0.92f, color = skin.label),
        ),
        listOf(
            K("menu", WheelEvent.Menu, 1.0f, color = skin.label),
            K(if (keys.repeat == 1) "repeat-one" else "repeat", WheelEvent.Repeat, 0.9f, color = if (keys.repeat != 0) playColor else off),
            K("shuffle", WheelEvent.Shuffle, 0.9f, color = if (keys.shuffle) playColor else off),
            K("loop", WheelEvent.Loop, 0.85f, color = skin.label),
            // only filled in for a favorite; otherwise a white outline
            K(if (keys.favorite) "star" else "star-off", WheelEvent.Favorite, 0.85f, color = if (keys.favorite) playColor else Color.White),
        ),
    )
    val drop = listOf(4.dp, 0.dp, 6.dp, 1.dp, 4.dp)
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Top) {
                row.forEachIndexed { i, k ->
                    val n = r * 5 + i
                    NatureKey(
                        Modifier.weight(k.w).fillMaxHeight().padding(top = drop[i], bottom = 6.dp - drop[i] / 2),
                        seedBase + n * 13, skin.centerTop, skin.centerBottom, skin.centerBorder, tick,
                        onClick = { emit(k.ev) },
                        repeat = k.repeat,
                        decorate = { pressed -> decorate(n, pressed) },
                    ) { NatureGlyph(k.kind, k.color) }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String, skin: Skin) {
    Text(text, color = skin.label.copy(alpha = 0.75f), fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(8.dp))
}

// ------------------------------------------------------------------------------------ Tide Pool

@Composable
fun TideControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier, keys: KeyState = KeyState()) {
    val tick = organicTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    var turn by remember { mutableFloatStateOf(0f) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val t by rememberInfiniteTransition(label = "tide").animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "ripple")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxHeight(0.95f).aspectRatio(1f)
                    .rotary((PI / 12).toFloat(), tick, { emit }, { turn += it }, { down, at -> touch = if (down) at else null })
            ) {
                val r = size.minDimension / 2f
                val pool = blob(4, size.width, size.height, 0.035f)
                drawPath(pool, Brush.radialGradient(listOf(skin.wheelTop, skin.wheelBottom), center, r))
                drawPath(pool, skin.wheelBorder, style = Stroke(3.dp.toPx()))
                // rings drifting outward, turned by the finger
                drawRotate(turn * 57.3f, center) {
                    for (k in 0 until 6) {
                        val f = ((k + t) / 6f) % 1f
                        drawCircle(Color.White.copy(alpha = 0.22f * (1f - f)), r * (0.12f + 0.8f * f), center, style = Stroke(2.dp.toPx()))
                    }
                    // a few sunlit flecks that rotate with the water
                    val rnd = Random(9)
                    repeat(14) {
                        val a = rnd.nextFloat() * 6.28f; val d = r * (0.25f + rnd.nextFloat() * 0.6f)
                        drawCircle(Color.White.copy(alpha = 0.35f), 1.5.dp.toPx() + rnd.nextFloat() * 2f, Offset(center.x + cos(a) * d, center.y + sin(a) * d))
                    }
                }
                touch?.let { p -> for (k in 1..3) drawCircle(Color.White.copy(alpha = 0.3f / k), 14.dp.toPx() * k * (0.6f + t * 0.4f), p, style = Stroke(1.5.dp.toPx())) }
            }
        }
        Hint("CIRCLE THE POOL · TAP TO SELECT", skin)
        NatureKeys(skin, tick, { emit(it) }, 100, Lcd.selTop, keys)
    }
}

// ------------------------------------------------------------------------------------ Fiddlehead

@Composable
fun FernControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier, keys: KeyState = KeyState()) {
    val tick = organicTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    var turn by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxHeight(0.95f).aspectRatio(1f)
                    .rotary((PI / 12).toFloat(), tick, { emit }, { turn += it }, { down, _ -> held = down })
            ) {
                val r = size.minDimension / 2f
                drawCircle(Brush.radialGradient(listOf(skin.wheelTop, skin.wheelBottom), center, r), r * 0.97f, center)
                drawCircle(skin.wheelBorder, r * 0.97f, center, style = Stroke(2.dp.toPx()))
                // the curled frond: a golden spiral of leaflets that unfurls as you turn it
                drawRotate(turn * 57.3f, center) {
                    val spiral = Path()
                    var first = true
                    var th = 0f
                    while (th < 4.2f * PI) {
                        val rr = r * 0.05f * kotlin.math.exp(0.19f * th)
                        if (rr > r * 0.86f) break
                        val x = center.x + cos(th) * rr; val y = center.y + sin(th) * rr
                        if (first) { spiral.moveTo(x, y); first = false } else spiral.lineTo(x, y)
                        th += 0.08f
                    }
                    drawPath(spiral, skin.centerBottom, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
                    // leaflets along the curl, bigger toward the outside
                    var a = 1.2f
                    while (a < 4.2f * PI) {
                        val rr = r * 0.05f * kotlin.math.exp(0.19f * a)
                        if (rr > r * 0.84f) break
                        val pos = Offset(center.x + cos(a) * rr, center.y + sin(a) * rr)
                        val len = rr * 0.42f + 4f
                        for (side in listOf(-1f, 1f)) {
                            val dir = a + side * 1.25f
                            val tip = Offset(pos.x + cos(dir) * len, pos.y + sin(dir) * len)
                            val leaf = Path().apply {
                                moveTo(pos.x, pos.y)
                                quadraticTo((pos.x + tip.x) / 2 + cos(dir + 0.8f) * len * 0.3f, (pos.y + tip.y) / 2 + sin(dir + 0.8f) * len * 0.3f, tip.x, tip.y)
                                quadraticTo((pos.x + tip.x) / 2 + cos(dir - 0.8f) * len * 0.3f, (pos.y + tip.y) / 2 + sin(dir - 0.8f) * len * 0.3f, pos.x, pos.y)
                            }
                            drawPath(leaf, if (held) skin.centerTop else skin.centerTop.copy(alpha = 0.85f))
                        }
                        a += 0.55f
                    }
                }
            }
        }
        Hint("TURN THE FROND · TAP TO SELECT", skin)
        NatureKeys(skin, tick, { emit(it) }, 200, Lcd.selBottom, keys) { i, _ ->
            // a seed-pod seam down the middle of each key
            drawLine(skin.centerBorder.copy(alpha = 0.5f), Offset(size.width / 2, size.height * 0.15f), Offset(size.width / 2, size.height * 0.85f), 1.dp.toPx())
        }
    }
}

// ------------------------------------------------------------------------------------ River Stone

@Composable
fun StoneControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier, keys: KeyState = KeyState()) {
    val tick = organicTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    var travel by remember { mutableFloatStateOf(0f) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxHeight(0.95f).aspectRatio(0.82f)
                    .stroke(true, 26.dp.value * 2.6f, tick, { emit }, { travel += it }, { down, at -> touch = if (down) at else null })
            ) {
                val p = blob(31, size.width, size.height, 0.06f)
                translate(0f, 8.dp.toPx()) { drawPath(p, Color.Black.copy(alpha = 0.25f)) }
                drawPath(p, Brush.linearGradient(listOf(skin.wheelTop, skin.wheelBottom), Offset(0f, 0f), Offset(size.width, size.height)))
                // quartz bands that slide as you stroke, like the stone turning in your hand
                val rnd = Random(12)
                repeat(5) {
                    val y = ((rnd.nextFloat() * size.height + travel * 0.6f) % size.height + size.height) % size.height
                    val band = Path().apply {
                        moveTo(-10f, y)
                        quadraticTo(size.width * 0.5f, y + (rnd.nextFloat() - 0.5f) * 60f, size.width + 10f, y + (rnd.nextFloat() - 0.5f) * 40f)
                    }
                    clipPath(p) {
                        drawPath(band, skin.wheelBorder.copy(alpha = 0.35f), style = Stroke((3 + rnd.nextInt(8)).dp.toPx()))
                    }
                }
                // a wet sheen where the thumb is
                val sheen = touch ?: Offset(size.width * 0.35f, size.height * 0.28f)
                clipPath(p) {
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = if (touch != null) 0.35f else 0.22f), Color.Transparent), sheen, size.width * 0.4f), size.width * 0.4f, sheen)
                }
                drawPath(p, skin.wheelBorder, style = Stroke(1.5.dp.toPx()))
            }
        }
        Hint("STROKE THE STONE · TAP TO SELECT", skin)
        NatureKeys(skin, tick, { emit(it) }, 300, Lcd.selTop, keys)
    }
}

// ------------------------------------------------------------------------------------ Ember

@Composable
fun EmberControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier, keys: KeyState = KeyState()) {
    val tick = organicTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    var turn by remember { mutableFloatStateOf(0f) }
    var heat by remember { mutableFloatStateOf(0f) }
    val pulse by rememberInfiniteTransition(label = "ember").animateFloat(0.75f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "glow")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxHeight(0.95f).aspectRatio(1f)
                    .rotary((PI / 12).toFloat(), tick, { emit }, { turn += it; heat = (heat + abs(it) * 0.6f).coerceAtMost(1f) },
                        { down, _ -> if (!down) heat = 0f })
            ) {
                val r = size.minDimension / 2f
                val glow = (pulse * 0.7f + heat * 0.3f).coerceIn(0f, 1f)
                drawCircle(Brush.radialGradient(listOf(skin.wheelBorder.copy(alpha = 0.55f * glow), Color.Transparent), center, r), r, center)
                drawRotate(turn * 57.3f, center) {
                    val coal = blob(57, size.width * 0.8f, size.height * 0.8f, 0.07f)
                    translate(size.width * 0.1f, size.height * 0.1f) {
                        drawPath(coal, Brush.radialGradient(listOf(skin.wheelTop, skin.wheelBottom), Offset(size.width * 0.4f, size.height * 0.35f), r))
                        // glowing seams
                        clipPath(coal) {
                            val rnd = Random(21)
                            repeat(9) {
                                var x = rnd.nextFloat() * size.width * 0.8f; var y = rnd.nextFloat() * size.height * 0.8f
                                var a = rnd.nextFloat() * 6.28f
                                val seam = Path().apply { moveTo(x, y) }
                                repeat(7) { a += (rnd.nextFloat() - 0.5f); x += cos(a) * 14.dp.toPx(); y += sin(a) * 14.dp.toPx(); seam.lineTo(x, y) }
                                drawPath(seam, skin.wheelBorder.copy(alpha = 0.4f * glow), style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
                                drawPath(seam, skin.label.copy(alpha = glow), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                            }
                        }
                    }
                }
            }
        }
        Hint("TURN THE COAL · TAP TO SELECT", skin)
        NatureKeys(skin, tick, { emit(it) }, 400, skin.label, keys) { _, pressed ->
            if (pressed) drawCircle(skin.wheelBorder.copy(alpha = 0.35f), size.minDimension * 0.45f, center)
        }
    }
}

// ------------------------------------------------------------------------------------ Dune

@Composable
fun DuneControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier, keys: KeyState = KeyState()) {
    val tick = organicTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    var shift by remember { mutableFloatStateOf(0f) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier.fillMaxSize()
                    .stroke(false, 26.dp.value * 2.6f, tick, { emit }, { shift += it }, { down, at -> touch = if (down) at else null })
            ) {
                // a long low dune with a soft crest
                val crest = Path().apply {
                    moveTo(0f, size.height)
                    lineTo(0f, size.height * 0.62f)
                    cubicTo(size.width * 0.25f, size.height * 0.2f, size.width * 0.55f, size.height * 0.05f, size.width, size.height * 0.48f)
                    lineTo(size.width, size.height)
                    close()
                }
                drawPath(crest, Brush.verticalGradient(listOf(skin.wheelTop, skin.wheelBottom)))
                // wind ripples drift with your sweep
                clipPath(crest) {
                    var y = size.height * 0.15f
                    var k = 0
                    while (y < size.height) {
                        val p = Path()
                        var x = -20f
                        p.moveTo(x, y)
                        while (x < size.width + 20f) {
                            x += 8f
                            p.lineTo(x, y + 6f * sin((x + shift * (1f + k * 0.05f)) * 0.03f + k) + 3f * sin(x * 0.011f + k * 2))
                        }
                        drawPath(p, skin.wheelBorder.copy(alpha = 0.45f), style = Stroke(1.6.dp.toPx()))
                        y += 13.dp.toPx(); k++
                    }
                }
                // footprint of the finger in the sand
                touch?.let { p -> drawOval(skin.wheelBorder.copy(alpha = 0.35f), Offset(p.x - 14.dp.toPx(), p.y - 9.dp.toPx()), Size(28.dp.toPx(), 18.dp.toPx())) }
            }
        }
        Hint("SWEEP THE SAND · TAP TO SELECT", skin)
        NatureKeys(skin, tick, { emit(it) }, 500, Lcd.selBottom, keys) { i, _ ->
            // sand-dollar petals
            val c = center; val pr = size.minDimension * 0.28f
            for (k in 0 until 5) {
                val a = k * 2 * PI.toFloat() / 5 - PI.toFloat() / 2
                drawOval(skin.centerBorder.copy(alpha = 0.25f), Offset(c.x + cos(a) * pr - 3.dp.toPx(), c.y + sin(a) * pr - 6.dp.toPx()), Size(6.dp.toPx(), 12.dp.toPx()))
            }
        }
    }
}
