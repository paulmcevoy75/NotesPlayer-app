package com.clickwheel.app.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate as drawRotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clickwheel.app.WheelEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** How the player is held and controlled. */
enum class Shell { WHEEL, KNOB, DPAD, TAPE, TIDE, FERN, STONE, EMBER, DUNE }

/** What the keys show: the star filled for a favorite, the repeat and shuffle keys lit when they're on. */
data class KeyState(val favorite: Boolean = false, val repeat: Int = 0, val shuffle: Boolean = false, val playing: Boolean = false)

/** The height-to-width shape of the control surfaces (two rows of keys under the knob). */
const val CONTROLS_ASPECT = 1.0f

/** Picks the control surface for a skin. All of them speak the same WheelEvents. */
@Composable
fun Controls(skin: Skin, clicks: Boolean, playing: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier = Modifier, recording: Boolean = false, keys: KeyState = KeyState()) {
    val fill = Modifier.fillMaxSize()
    androidx.compose.foundation.layout.BoxWithConstraints(
        if (skin.shell == Shell.WHEEL) modifier.fillMaxWidth(0.84f).aspectRatio(1f) else modifier.fillMaxWidth().aspectRatio(CONTROLS_ASPECT)
    ) {
        when (skin.shell) {
            Shell.WHEEL -> ClickWheel(skin, clicks, onEvent, fill)
            Shell.KNOB -> ReceiverControls(skin, clicks, onEvent, fill, keys)
            Shell.DPAD -> ConsoleControls(skin, clicks, onEvent, fill)
            Shell.TAPE -> TapeControls(skin, clicks, playing, onEvent, fill)
            Shell.TIDE -> TideControls(skin, clicks, onEvent, fill, keys)
            Shell.FERN -> FernControls(skin, clicks, onEvent, fill, keys)
            Shell.STONE -> StoneControls(skin, clicks, onEvent, fill, keys)
            Shell.EMBER -> EmberControls(skin, clicks, onEvent, fill, keys)
            Shell.DUNE -> DuneControls(skin, clicks, onEvent, fill, keys)
        }
        // ● the record key: same size as the keys along the bottom, up to the right of the wheel
        val keyW = (maxWidth - 30.dp) / 6
        RecordKey(skin, clicks, recording, { onEvent(WheelEvent.Record) },
            Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 2.dp).width(keyW).height(54.dp))
    }
}

/** A key with a round dot that glows red while recording. */
@Composable
private fun RecordKey(skin: Skin, clicks: Boolean, recording: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val tick = rememberTick(clicks)
    val organic = skin.shell in setOf(Shell.TIDE, Shell.FERN, Shell.STONE, Shell.EMBER, Shell.DUNE)
    val pulse by rememberInfiniteTransition(label = "rec").animateFloat(0.55f, 1f,
        infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val shape = if (organic) RoundedCornerShape(topStart = 18.dp, topEnd = 12.dp, bottomStart = 14.dp, bottomEnd = 20.dp)
        else RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, topEnd = 2.dp)
    Key(
        modifier,
        if (organic) skin.centerTop else Color(0xFF2E2F33),
        if (organic) skin.centerBottom else Color(0xFF16171A),
        if (organic) skin.centerBorder else Color.Black,
        shape, tick, onClick = onClick,
    ) {
        Canvas(Modifier.size(22.dp)) {
            val r = size.minDimension / 2
            if (recording) {
                drawCircle(Color(0xFFFF3B30).copy(alpha = 0.35f * pulse), r, center)
                drawCircle(Color(0xFFFF3B30).copy(alpha = pulse), r * 0.62f, center)
            } else {
                drawCircle(Color(0xFF5A1414), r * 0.62f, center)
                drawCircle(if (organic) skin.label.copy(alpha = 0.5f) else Color(0xFF8A8B90), r * 0.62f, center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
            }
        }
    }
}

@Composable
private fun rememberTick(clicks: Boolean): () -> Unit {
    val view = LocalView.current
    val on by rememberUpdatedState(clicks)
    return remember { { if (on) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) } }
}

/** A physical-looking key: tap, optional long-press, optional auto-repeat while held. */
@Composable
private fun Key(
    modifier: Modifier,
    top: Color,
    bottom: Color,
    border: Color,
    shape: androidx.compose.ui.graphics.Shape,
    tick: () -> Unit,
    onLong: (() -> Unit)? = null,
    repeat: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val click by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLong)
    Box(
        modifier
            .clip(shape)
            .background(Brush.verticalGradient(if (pressed) listOf(bottom, top) else listOf(top, bottom)))
            .border(1.dp, border, shape)
            .pointerInput(repeat) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        val job = if (repeat) scope.launch {
                            tick(); click()
                            delay(350)
                            while (isActive) { tick(); click(); delay(90) }
                        } else null
                        tryAwaitRelease()
                        job?.cancel()
                        pressed = false
                    },
                    onTap = { if (!repeat) { tick(); click() } },
                    onLongPress = if (onLong != null && !repeat) ({ _: Offset -> tick(); long?.invoke() }) else null,
                )
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

// ------------------------------------------------------------------------------------ glyphs

private fun DrawScope.tri(cx: Float, cy: Float, s: Float, right: Boolean, c: Color) {
    val p = Path().apply {
        if (right) { moveTo(cx - s / 2, cy - s / 2); lineTo(cx + s / 2, cy); lineTo(cx - s / 2, cy + s / 2) }
        else { moveTo(cx + s / 2, cy - s / 2); lineTo(cx - s / 2, cy); lineTo(cx + s / 2, cy + s / 2) }
        close()
    }
    drawPath(p, c)
}

@Composable
private fun Glyph(kind: String, color: Color, size: androidx.compose.ui.unit.Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension * 0.55f
        val cx = center.x; val cy = center.y
        when (kind) {
            "prev" -> { tri(cx + s * 0.25f, cy, s, false, color); tri(cx - s * 0.45f, cy, s, false, color) }
            "next" -> { tri(cx - s * 0.25f, cy, s, true, color); tri(cx + s * 0.45f, cy, s, true, color) }
            "play" -> {
                tri(cx - s * 0.35f, cy, s, true, color)
                drawRect(color, Offset(cx + s * 0.3f, cy - s / 2), Size(s * 0.18f, s))
                drawRect(color, Offset(cx + s * 0.62f, cy - s / 2), Size(s * 0.18f, s))
            }
            "eject" -> {
                val p = Path().apply { moveTo(cx - s / 2, cy + s * 0.05f); lineTo(cx, cy - s / 2); lineTo(cx + s / 2, cy + s * 0.05f); close() }
                drawPath(p, color)
                drawRect(color, Offset(cx - s / 2, cy + s * 0.22f), Size(s, s * 0.2f))
            }
            "rec" -> drawCircle(color, s * 0.42f, center)
            "loop" -> loopSymbol(cx, cy, s, color)
            "star" -> starSymbol(cx, cy, s, color)
            "star-off" -> starSymbol(cx, cy, s, color, on = false)
            "skip-prev" -> skipSymbol(cx, cy, s, color, forward = false)
            "skip-next" -> skipSymbol(cx, cy, s, color, forward = true)
            "rew" -> { tri(cx + s * 0.25f, cy, s, false, color); tri(cx - s * 0.45f, cy, s, false, color) }
            "ff" -> { tri(cx - s * 0.25f, cy, s, true, color); tri(cx + s * 0.45f, cy, s, true, color) }
            "repeat" -> repeatSymbol(cx, cy, s, color, one = false)
            "repeat-one" -> repeatSymbol(cx, cy, s, color, one = true)
            "shuffle" -> shuffleSymbol(cx, cy, s, color)
        }
    }
}

// ------------------------------------------------------------------------------------ Hi-fi receiver

@Composable
fun ReceiverControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier, keys: KeyState = KeyState()) {
    val tick = rememberTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    var angle by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf(false) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier
                    .fillMaxHeight(0.95f)
                    .aspectRatio(1f)
                    .pointerInput(Unit) {
                        val step = (PI / 12).toFloat()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val c = Offset(size.width / 2f, size.height / 2f)
                            var last = atan2(down.position.y - c.y, down.position.x - c.x)
                            var acc = 0f; var travelled = 0f
                            pressed = true
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    if (travelled < 0.2f) {
                                        tick()
                                        emit(if (ch.uptimeMillis - down.uptimeMillis > 550) WheelEvent.SelectLong else WheelEvent.Select)
                                    }
                                    break
                                }
                                val a = atan2(ch.position.y - c.y, ch.position.x - c.x)
                                var d = a - last
                                if (d > PI) d -= (2 * PI).toFloat()
                                if (d < -PI) d += (2 * PI).toFloat()
                                last = a; acc += d; travelled += abs(d); angle += d * 57.3f
                                while (acc >= step) { acc -= step; tick(); emit(WheelEvent.Tick(1)) }
                                while (acc <= -step) { acc += step; tick(); emit(WheelEvent.Tick(-1)) }
                                ch.consume()
                            }
                            pressed = false
                        }
                    }
            ) {
                val r = size.minDimension / 2f
                // recess and skirt
                drawCircle(Color.Black.copy(alpha = 0.35f), r, center)
                drawCircle(Brush.verticalGradient(listOf(skin.wheelBorder, Color.Black.copy(alpha = 0.6f))), r * 0.94f, center)
                // knurled grip
                drawRotate(angle, center) {
                    drawCircle(Brush.verticalGradient(listOf(skin.wheelTop, skin.wheelBottom), startY = center.y - r, endY = center.y + r), r * 0.86f, center)
                    for (k in 0 until 90) {
                        val t = k * 2 * PI / 90
                        val o = Offset(center.x + cos(t).toFloat() * r * 0.86f, center.y + sin(t).toFloat() * r * 0.86f)
                        val i = Offset(center.x + cos(t).toFloat() * r * 0.78f, center.y + sin(t).toFloat() * r * 0.78f)
                        drawLine(skin.wheelBorder.copy(alpha = 0.55f), i, o, 2f)
                    }
                    // brushed cap with an indicator notch
                    drawCircle(
                        Brush.sweepGradient(listOf(skin.centerTop, skin.centerBottom, skin.centerTop, skin.centerBottom, skin.centerTop), center),
                        r * 0.74f, center,
                    )
                    drawCircle(skin.label, r * 0.05f, Offset(center.x, center.y - r * 0.6f))
                }
                if (pressed) drawCircle(Color.Black.copy(alpha = 0.08f), r * 0.74f, center)
            }
        }
        Text("TURN TO SCROLL · PRESS TO SELECT", color = skin.label.copy(alpha = 0.8f), fontSize = 10.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        val shape = RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, topEnd = 2.dp)
        val white = Color(0xFFE6E6E6)
        val dim = Color(0xFF8A8B90)
        @Composable
        fun K(m: Modifier, ev: WheelEvent, repeat: Boolean = false, content: @Composable () -> Unit) =
            Key(m, Color(0xFF2E2F33), Color(0xFF16171A), Color.Black, shape, tick, repeat = repeat, onClick = { emit(ev) }, content = content)
        // the play keys: previous song, back, play/pause, forward, next song (back and forward keep going while held)
        Row(Modifier.fillMaxWidth().height(46.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val m = Modifier.weight(1f).fillMaxHeight()
            K(m, WheelEvent.Prev) { Glyph("skip-prev", white) }
            K(m, WheelEvent.Rewind, repeat = true) { Glyph("rew", white) }
            K(Modifier.weight(1.25f).fillMaxHeight(), WheelEvent.PlayPause) { Glyph("play", if (keys.playing) Lcd.selTop else white) }
            K(m, WheelEvent.FastForward, repeat = true) { Glyph("ff", white) }
            K(m, WheelEvent.Next) { Glyph("skip-next", white) }
        }
        Spacer(Modifier.height(6.dp))
        // and the rest: back, repeat, shuffle, the slow-downer, ★
        Row(Modifier.fillMaxWidth().height(46.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val m = Modifier.weight(1f).fillMaxHeight()
            K(m, WheelEvent.Menu) { Text("MENU", color = white, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp) }
            K(m, WheelEvent.Repeat) { Glyph(if (keys.repeat == 1) "repeat-one" else "repeat", if (keys.repeat != 0) Lcd.selTop else dim) }
            K(m, WheelEvent.Shuffle) { Glyph("shuffle", if (keys.shuffle) Lcd.selTop else dim) }
            K(m, WheelEvent.Loop) { Glyph("loop", white) }
            // the star is only filled in (in the skin's colour) for a favorite; otherwise a white outline
            K(m, WheelEvent.Favorite) { Glyph(if (keys.favorite) "star" else "star-off", if (keys.favorite) Lcd.selTop else white) }
        }
    }
}

// ------------------------------------------------------------------------------------ Pocket console

@Composable
fun ConsoleControls(skin: Skin, clicks: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier) {
    val tick = rememberTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    Column(modifier) {
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            // D-pad
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxHeight(0.8f).aspectRatio(1f)) {
                    val arm = Modifier.fillMaxSize(1f / 3f)
                    val dark = skin.wheelTop; val darker = skin.wheelBottom
                    val sq = RoundedCornerShape(5.dp)
                    Key(arm.align(Alignment.TopCenter), dark, darker, Color.Black, sq, tick, repeat = true, onClick = { emit(WheelEvent.Tick(-1)) }) {
                        Canvas(Modifier.size(12.dp)) { val p = Path().apply { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height); close() }; drawPath(p, skin.label) }
                    }
                    Key(arm.align(Alignment.BottomCenter), dark, darker, Color.Black, sq, tick, repeat = true, onClick = { emit(WheelEvent.Tick(1)) }) {
                        Canvas(Modifier.size(12.dp)) { val p = Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height); close() }; drawPath(p, skin.label) }
                    }
                    Key(arm.align(Alignment.CenterStart), dark, darker, Color.Black, sq, tick, onClick = { emit(WheelEvent.Prev) }) { Glyph("prev", skin.label, 14.dp) }
                    Key(arm.align(Alignment.CenterEnd), dark, darker, Color.Black, sq, tick, onClick = { emit(WheelEvent.Next) }) { Glyph("next", skin.label, 14.dp) }
                    Box(arm.align(Alignment.Center).background(dark))
                }
            }
            // A / B
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 36.dp)) {
                            Key(Modifier.size(58.dp), skin.centerTop, skin.centerBottom, skin.centerBorder, CircleShape, tick, onClick = { emit(WheelEvent.Menu) }) {
                                Text("B", color = Color.White.copy(alpha = 0.9f), fontWeight = FontWeight.Black, fontSize = 18.sp)
                            }
                            Text("BACK", color = skin.label, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 36.dp)) {
                            Key(Modifier.size(58.dp), skin.centerTop, skin.centerBottom, skin.centerBorder, CircleShape, tick,
                                onLong = { emit(WheelEvent.SelectLong) }, onClick = { emit(WheelEvent.Select) }) {
                                Text("A", color = Color.White.copy(alpha = 0.9f), fontWeight = FontWeight.Black, fontSize = 18.sp)
                            }
                            Text("OK", color = skin.label, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        // SELECT / START pills
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.Center) {
            val pill = RoundedCornerShape(50)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Key(Modifier.width(54.dp).height(16.dp).rotate(-20f), skin.wheelTop, skin.wheelBottom, Color.Black, pill, tick, onClick = { emit(WheelEvent.SelectLong) }) {}
                Text("OPTIONS", color = skin.label, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            Spacer(Modifier.width(18.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Key(Modifier.width(54.dp).height(16.dp).rotate(-20f), skin.wheelTop, skin.wheelBottom, Color.Black, pill, tick, onClick = { emit(WheelEvent.PlayPause) }) {}
                Text("START", color = skin.label, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
        }
        // speaker grille
        Row(Modifier.align(Alignment.End).padding(end = 8.dp, bottom = 4.dp).rotate(-25f)) {
            repeat(6) { Box(Modifier.padding(horizontal = 3.dp).width(5.dp).height(34.dp).clip(RoundedCornerShape(3.dp)).background(Color.Black.copy(alpha = 0.18f))) }
        }
    }
}

// ------------------------------------------------------------------------------------ Tape deck

@Composable
fun TapeControls(skin: Skin, clicks: Boolean, playing: Boolean, onEvent: (WheelEvent) -> Unit, modifier: Modifier) {
    val tick = rememberTick(clicks)
    val emit by rememberUpdatedState(onEvent)
    val spin = rememberInfiniteTransition(label = "reels")
    val turn by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "turn")
    var rollerOffset by remember { mutableFloatStateOf(0f) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            // cassette window
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF2A2B2F), Color(0xFF151619))))
                    .border(2.dp, Color(0xFF0B0B0C), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height
                    // cassette shell
                    drawRoundRect(Color(0xFF3B3C41), Offset(0f, 0f), Size(w, h), androidx.compose.ui.geometry.CornerRadius(14f))
                    drawRoundRect(skin.wheelTop, Offset(w * 0.06f, h * 0.08f), Size(w * 0.88f, h * 0.36f), androidx.compose.ui.geometry.CornerRadius(8f))
                    drawRect(skin.centerTop, Offset(w * 0.06f, h * 0.36f), Size(w * 0.88f, h * 0.05f))
                    // window
                    drawRoundRect(Color(0xCC111214), Offset(w * 0.2f, h * 0.5f), Size(w * 0.6f, h * 0.3f), androidx.compose.ui.geometry.CornerRadius(h * 0.15f))
                    val r = h * 0.12f
                    for ((i, cx) in listOf(w * 0.32f, w * 0.68f).withIndex()) {
                        val c = Offset(cx, h * 0.65f)
                        // tape pack: left reel shrinks as it plays… purely for looks
                        drawCircle(Color(0xFF4A3527), if (i == 0) r * 1.25f else r * 0.95f, c)
                        drawCircle(Color(0xFFEDEDED), r * 0.55f, c)
                        val a = (if (playing) turn else 0f) * (PI / 180).toFloat()
                        for (k in 0 until 6) {
                            val t = a + k * (PI / 3).toFloat()
                            drawLine(skin.centerBottom, c, Offset(c.x + cos(t) * r * 0.5f, c.y + sin(t) * r * 0.5f), 4f)
                        }
                        drawCircle(Color(0xFF222222), r * 0.16f, c)
                    }
                    // screws
                    for (p in listOf(Offset(w * 0.04f, h * 0.06f), Offset(w * 0.96f, h * 0.06f), Offset(w * 0.04f, h * 0.94f), Offset(w * 0.96f, h * 0.94f)))
                        drawCircle(Color(0xFF8A8B90), 4f, p)
                }
                Text("C-90  HIGH BIAS", color = skin.label, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 12.dp))
            }
            Spacer(Modifier.width(10.dp))
            // thumb roller
            Box(
                Modifier.width(44.dp).fillMaxHeight().clip(RoundedCornerShape(22.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF1A1A1C), Color(0xFF6A6B70), Color(0xFF1A1A1C))))
                    .pointerInput(Unit) {
                        val step = 16.dp.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var lastY = down.position.y
                            var acc = 0f; var moved = 0f
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    if (moved < 10f) {
                                        tick()
                                        emit(if (ch.uptimeMillis - down.uptimeMillis > 550) WheelEvent.SelectLong else WheelEvent.Select)
                                    }
                                    break
                                }
                                val dy = ch.position.y - lastY
                                lastY = ch.position.y; acc += dy; moved += abs(dy); rollerOffset += dy
                                while (acc >= step) { acc -= step; tick(); emit(WheelEvent.Tick(1)) }
                                while (acc <= -step) { acc += step; tick(); emit(WheelEvent.Tick(-1)) }
                                ch.consume()
                            }
                        }
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val gap = 9f
                    var y = (rollerOffset % gap + gap) % gap
                    while (y < size.height) {
                        val shade = 0.35f + 0.5f * sin((y / size.height) * PI.toFloat())
                        drawLine(Color.Black.copy(alpha = shade), Offset(4f, y), Offset(size.width - 4f, y), 2.5f)
                        y += gap
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(58.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val keyMod = Modifier.weight(1f).fillMaxHeight()
            val shape = RoundedCornerShape(4.dp)
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.Menu) }) { Glyph("eject", skin.label) }
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.Prev) }) { Glyph("prev", skin.label) }
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.PlayPause) }) { Glyph("play", skin.label) }
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.Next) }) { Glyph("next", skin.label) }
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.SelectLong) }) { Glyph("rec", skin.centerBottom) }
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.Loop) }) { Glyph("loop", skin.label) }
            Key(keyMod, skin.wheelTop, skin.wheelBottom, skin.wheelBorder, shape, tick, onClick = { emit(WheelEvent.Favorite) }) { Glyph("star", skin.centerTop) }
        }
    }
}


/** The usual repeat symbol: a rounded oval of two arrows chasing each other (top → right, bottom → left). */
internal fun DrawScope.loopSymbol(cx: Float, cy: Float, s: Float, color: Color) {
    // a stopwatch: the slow-downer (speed and loop), not "repeat"
    val r = s * 0.52f; val c = Offset(cx, cy + s * 0.06f)
    val sw = s * 0.13f
    drawCircle(color, r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
    drawLine(color, Offset(cx, c.y - r - sw * 0.5f), Offset(cx, c.y - r - s * 0.2f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(color, Offset(cx - s * 0.14f, c.y - r - s * 0.22f), Offset(cx + s * 0.14f, c.y - r - s * 0.22f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(color, c, Offset(c.x, c.y - r * 0.62f), sw * 0.9f, androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(color, c, Offset(c.x + r * 0.45f, c.y + r * 0.18f), sw * 0.9f, androidx.compose.ui.graphics.StrokeCap.Round)
}


/** ⏮ / ⏭: a bar and a triangle. */
internal fun DrawScope.skipSymbol(cx: Float, cy: Float, s: Float, color: Color, forward: Boolean) {
    val h = s * 0.9f
    val p = Path().apply {
        if (forward) { moveTo(cx - s * 0.45f, cy - h / 2); lineTo(cx + s * 0.25f, cy); lineTo(cx - s * 0.45f, cy + h / 2) }
        else { moveTo(cx + s * 0.45f, cy - h / 2); lineTo(cx - s * 0.25f, cy); lineTo(cx + s * 0.45f, cy + h / 2) }
        close()
    }
    drawPath(p, color)
    val bx = if (forward) cx + s * 0.3f else cx - s * 0.45f
    drawRect(color, Offset(bx, cy - h / 2), Size(s * 0.15f, h))
}

/** The usual repeat symbol: two arrows chasing round a rounded loop; a small "1" inside for repeat-one. */
internal fun DrawScope.repeatSymbol(cx: Float, cy: Float, s: Float, color: Color, one: Boolean) {
    val w = s * 1.1f; val h = s * 0.7f; val sw = s * 0.11f
    val l = cx - w / 2; val r = cx + w / 2; val t = cy - h / 2; val b = cy + h / 2
    val st = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    // top run (left → right) and bottom run (right → left), each with an arrowhead
    val top = Path().apply { moveTo(l, b - h * 0.25f); lineTo(l, t + h * 0.2f); quadraticTo(l, t, l + h * 0.2f, t); lineTo(r - s * 0.12f, t) }
    val bottom = Path().apply { moveTo(r, t + h * 0.25f); lineTo(r, b - h * 0.2f); quadraticTo(r, b, r - h * 0.2f, b); lineTo(l + s * 0.12f, b) }
    drawPath(top, color, style = st); drawPath(bottom, color, style = st)
    val a = s * 0.2f
    drawPath(Path().apply { moveTo(r, t); lineTo(r - a, t - a * 0.75f); lineTo(r - a, t + a * 0.75f); close() }, color)
    drawPath(Path().apply { moveTo(l, b); lineTo(l + a, b - a * 0.75f); lineTo(l + a, b + a * 0.75f); close() }, color)
    if (one) {
        drawLine(color, Offset(cx, cy - h * 0.28f), Offset(cx, cy + h * 0.28f), sw)
        drawLine(color, Offset(cx, cy - h * 0.28f), Offset(cx - s * 0.1f, cy - h * 0.12f), sw)
    }
}

/** The usual shuffle symbol: two crossing arrows. */
internal fun DrawScope.shuffleSymbol(cx: Float, cy: Float, s: Float, color: Color) {
    val w = s * 1.1f; val h = s * 0.7f; val sw = s * 0.11f
    val l = cx - w / 2; val r = cx + w / 2; val t = cy - h / 2; val b = cy + h / 2
    val st = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawPath(Path().apply { moveTo(l, b); cubicTo(cx, b, cx, t, r - s * 0.1f, t) }, color, style = st)
    drawPath(Path().apply { moveTo(l, t); cubicTo(cx, t, cx, b, r - s * 0.1f, b) }, color, style = st)
    val a = s * 0.2f
    drawPath(Path().apply { moveTo(r, t); lineTo(r - a, t - a * 0.75f); lineTo(r - a, t + a * 0.75f); close() }, color)
    drawPath(Path().apply { moveTo(r, b); lineTo(r - a, b - a * 0.75f); lineTo(r - a, b + a * 0.75f); close() }, color)
}

/** A five-pointed star; filled when [on]. */
internal fun DrawScope.starSymbol(cx: Float, cy: Float, s: Float, color: Color, on: Boolean = true) {
    val p = Path()
    for (k in 0 until 10) {
        val r = if (k % 2 == 0) s * 0.62f else s * 0.26f
        val a = Math.toRadians(-90.0 + k * 36.0)
        val x = cx + (r * cos(a)).toFloat(); val y = cy + (r * sin(a)).toFloat()
        if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    if (on) drawPath(p, color) else drawPath(p, color, style = androidx.compose.ui.graphics.drawscope.Stroke(s * 0.1f))
}
