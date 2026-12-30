package com.clickwheel.app

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.clickwheel.app.AppViewModel.LoopState
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * The slow-downer: loops, speed and pitch, jogging at half speed, section markers, the video slow-downer.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

/** The slow-downer's sections (letter, start, end) for a song. */
fun AppViewModel.sections(mediaId: String?) = g.sections.sections(mediaId)

fun AppViewModel.sectionMarks(mediaId: String?) = g.sections.of(mediaId)

internal fun AppViewModel.applyParams() {
    val l = loop.value
    val p = player() ?: return
    val wasPlaying = p.isPlaying
    p.playbackParameters = androidx.media3.common.PlaybackParameters(l.speed, Math.pow(2.0, l.pitch / 12.0).toFloat())
    // some phones pause the sound while the audio is reconfigured for the new speed: carry on playing
    if (wasPlaying) viewModelScope.launch { delay(150); player()?.let { if (!it.isPlaying) it.play() } }
}

/** The file that's playing (for drawing its waveform). */
fun AppViewModel.currentUri(): Uri? {
    val id = playerState.value.mediaId ?: return null
    return when {
        id.startsWith("v") -> id.removePrefix("v").toLongOrNull()?.let { v -> allVideoFiles.value.firstOrNull { it.id == v }?.uri }
        id.startsWith("x:") -> external.value?.uri
        else -> id.toLongOrNull()?.let { library.value.byId[it]?.t?.uri }
    }
}

internal fun AppViewModel.currentLoop(): LoopState {
    val id = playerState.value.mediaId
    val l = loop.value
    if (l.mediaId == id) return l
    // a new song: the loop doesn't carry over (speed and pitch do)
    val dur = player()?.duration?.takeIf { it > 0 } ?: playerState.value.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE / 4
    return l.copy(mediaId = id, enabled = false, startMs = 0, endMs = dur, editing = null, jog = null)
}

fun AppViewModel.setLoop(f: (LoopState) -> LoopState) {
    val next = f(currentLoop()).let { l ->
        val dur = player()?.duration?.takeIf { it > 0 } ?: Long.MAX_VALUE
        val s = l.startMs.coerceIn(0, dur)
        val e = l.endMs.coerceIn(0, dur)
        l.copy(startMs = minOf(s, e), endMs = maxOf(s, e), speed = l.speed.coerceIn(0.25f, 2f), pitch = l.pitch.coerceIn(-12, 12))
    }
    loop.value = next
    applyParams()
    // a loop needs a real stretch; anything shorter turns it off rather than stuttering in silence
    if (next.enabled && next.endMs - next.startMs < 300) loop.value = next.copy(enabled = false)
    if (loop.value.enabled) startLoopWatch() else { loopJob?.cancel(); loopJob = null }
}

/** Keeps jumping back to the loop start whenever playback passes the loop end. */
internal fun AppViewModel.startLoopWatch() {
    if (loopJob?.isActive == true) return
    loopJob = viewModelScope.launch {
        while (isActive) {
            val l = loop.value
            val p = player()
            if (!l.enabled || p == null) break
            if (p.currentMediaItem?.mediaId != l.mediaId) { loop.value = l.copy(enabled = false); break }
            val pos = p.currentPosition
            if (pos >= l.endMs || pos < l.startMs - 1500) p.seekTo(l.startMs)
            delay(25)
        }
    }
}

internal fun AppViewModel.adjustLoop(delta: Int) {
    val l = currentLoop()
    when (l.editing) {
        "start" -> setLoop { it.copy(startMs = (it.startMs + delta * 100L).coerceAtMost(it.endMs - 300)) }
        "end" -> setLoop { it.copy(endMs = (it.endMs + delta * 100L).coerceAtLeast(it.startMs + 300)) }
        "speed" -> setLoop { it.copy(speed = ((Math.round(it.speed * 100) + delta * 5) / 100f)) }
        "pitch" -> setLoop { it.copy(pitch = it.pitch + delta) }
    }
    // hear the new start straight away
    if (l.editing == "start") player()?.seekTo(loop.value.startMs)
    if (l.editing == "end") player()?.seekTo((loop.value.endMs - 2000).coerceAtLeast(loop.value.startMs))
}

/**
 * Speed & Loop. The waveform above shows 15 s either side of where you are; turn the wheel to get to the
 * spot, then Set Start / Set End. With both set it loops straight away. While it loops, the two rows become
 * Reset Start / Reset End: that one end is let go, the music plays on from it, and the wheel jogs the sound
 * back and forth at half speed so you can find the new spot and set it again.
 * Section markers split the song into A, B, C…; pressing a section loops it.
 */
internal fun AppViewModel.loopItems(): List<MenuItem> {
    val l = currentLoop()
    fun t(ms: Long) = "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)
    fun edit(key: String) { loop.value = currentLoop().copy(editing = if (l.editing == key) null else key) }
    val turn = "turn to adjust · centre when done"
    val looping = l.enabled
    val id = playerState.value.mediaId
    val marks = g.sections.of(id)
    val secs = g.sections.sections(id)
    return buildList {
        add(MenuItem("Reset Loop", if (looping || l.speed != 1f || l.pitch != 0) "normal speed and pitch, no loop" else "nothing set", chevron = false) {
            jogJob?.cancel()
            setLoop { it.copy(enabled = false, startMs = 0, endMs = player()?.duration?.takeIf { d -> d > 0 } ?: it.endMs, speed = 1f, pitch = 0, editing = null, jog = null) }
            loopStartSet = false
        })
        if (looping) add(MenuItem("Reset Start", "loop from ${t(l.startMs)} · press to pick a new start", chevron = false) { loopResetStart() })
        else add(MenuItem("Set Start Here", when {
            l.jog == "start" -> "turn the wheel to jog (half speed) · loop ends at ${t(l.endMs)}"
            else -> "where the loop begins"
        }, chevron = false) { loopSetStartHere() })
        if (looping) add(MenuItem("Reset End", "loop to ${t(l.endMs)} · press to pick a new end", chevron = false) { loopResetEnd() })
        else add(MenuItem("Set End Here", when {
            l.jog == "end" -> "turn the wheel to jog, or let it play · loop starts at ${t(l.startMs)}"
            else -> "then it loops"
        }, chevron = false) { loopSetEndHere() })
        add(MenuItem("Speed: ${Math.round(l.speed * 100)}%", if (l.editing == "speed") turn else "same pitch at any speed", chevron = false) { edit("speed") })
        add(MenuItem("Pitch: ${if (l.pitch > 0) "+" else ""}${l.pitch} semitone${if (abs(l.pitch) == 1) "" else "s"}", if (l.editing == "pitch") turn else "transpose", chevron = false) {
            edit("pitch")
        })
        add(MenuItem("Add Section Marker Here", when (marks.size) {
            0 -> "two markers make section A, a third makes B…"
            1 -> "1 marker · one more makes section A"
            else -> "${marks.size} markers · ${secs.size} section${if (secs.size == 1) "" else "s"}"
        }, chevron = false) { addSectionMarker() })
        secs.forEachIndexed { i, (letter, a, b) ->
            val on = looping && l.startMs == a && l.endMs == b
            add(MenuItem("Section $letter${if (on) "  ↻" else ""}", "${t(a)} – ${t(b)} · press to loop it · hold to remove its start marker", chevron = false,
                longAction = { id?.let { g.sections.removeNear(it, a) }; toast("Marker at ${t(a)} removed") }) { loopSection(i) })
        }
        if (marks.isNotEmpty()) add(MenuItem("Clear Section Markers", null, chevron = false) { id?.let { g.sections.clear(it) }; toast("Markers cleared") })
    }
}

internal fun AppViewModel.loopSetStartHere() {
    val p = player() ?: return
    val pos = p.currentPosition
    jogJob?.cancel()
    val dur = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE / 4
    setLoop {
        val keepEnd = it.jog == "start" && it.endMs > pos + 300
        it.copy(startMs = pos, endMs = if (keepEnd || it.endMs > pos) it.endMs else dur, enabled = keepEnd, jog = null)
    }
    applyParams()
    loopStartSet = true
    if (loop.value.enabled) { p.seekTo(loop.value.startMs); p.play(); toast("Looping from the new start") } else toast("Start set")
}

internal fun AppViewModel.loopSetEndHere() {
    val p = player() ?: return
    val pos = p.currentPosition
    if (!loopStartSet && loop.value.jog != "end") { toast("Set Start first"); return }
    jogJob?.cancel()
    setLoop { it.copy(endMs = pos, enabled = true, jog = null) }
    applyParams()
    if (loop.value.enabled) { p.seekTo(loop.value.startMs); p.play() } else toast("The end has to be after the start")
}

/** Let go of the loop's start: play on from where it was, and jog with the wheel to a new one. */
internal fun AppViewModel.loopResetStart() {
    val l = currentLoop()
    setLoop { it.copy(enabled = false, jog = "start") }
    player()?.let { it.seekTo(l.startMs); it.play() }
}

/** Let go of the loop's end: play on from where it was (or jog with the wheel), then Set End Here. */
internal fun AppViewModel.loopResetEnd() {
    val l = currentLoop()
    setLoop { it.copy(enabled = false, jog = "end") }
    loopStartSet = true
    player()?.let { it.seekTo(l.endMs); it.play() }
}

/**
 * Jogging: while you turn the wheel the song plays at half speed – forward as you turn forward, stepping back as
 * you turn back – so you can find the exact spot. When you stop turning it plays on at the loop's own speed (it
 * never stops the sound).
 */
internal fun AppViewModel.jogTick(delta: Int) {
    val p = player() ?: return
    val l = loop.value
    p.playbackParameters = androidx.media3.common.PlaybackParameters(0.5f, Math.pow(2.0, l.pitch / 12.0).toFloat())
    if (delta < 0) p.seekTo((p.currentPosition + delta * 300L).coerceAtLeast(0))
    else if (delta > 1) p.seekTo(p.currentPosition + (delta - 1) * 150L)
    if (!p.isPlaying) p.play()
    scrubShownAt.value = System.currentTimeMillis()
    jogJob?.cancel()
    jogJob = viewModelScope.launch {
        delay(700)
        // stopped turning: play on at the loop's own speed
        player()?.playbackParameters = androidx.media3.common.PlaybackParameters(loop.value.speed, Math.pow(2.0, loop.value.pitch / 12.0).toFloat())
    }
}

fun AppViewModel.addSectionMarker() {
    val id = playerState.value.mediaId ?: return
    val pos = player()?.currentPosition ?: return
    g.sections.add(id, pos)
    val n = g.sections.sections(id).size
    toast(when (n) {
        0 -> "Marker set – one more makes section A"
        1 -> "Section A made – press it to loop it"
        else -> "$n sections: A–${com.clickwheel.app.data.Sections.letter(n - 1)}"
    })
}

/** Loops section [i] (A = 0). */
fun AppViewModel.loopSection(i: Int) {
    val (letter, a, b) = g.sections.sections(playerState.value.mediaId).getOrNull(i) ?: return
    jogJob?.cancel()
    setLoop { it.copy(startMs = a, endMs = b, enabled = true, jog = null, editing = null) }
    loopStartSet = true
    player()?.let { it.seekTo(a); it.play() }
    toast("Looping section $letter")
}

/** For the video slow-downer buttons. */
fun AppViewModel.loopSpeedBy(steps: Int) = setLoop { it.copy(speed = ((Math.round(it.speed * 100) + steps * 5) / 100f)) }

/** Video slow-downer: Start (or, while looping, Reset Start) – the same as in Speed & Loop. */
fun AppViewModel.loopSetStart() { if (currentLoop().enabled) loopResetStart() else loopSetStartHere() }

fun AppViewModel.loopSetEnd() { if (currentLoop().enabled) loopResetEnd() else loopSetEndHere() }

fun AppViewModel.loopReset() { jogJob?.cancel(); loopStartSet = false; setLoop { it.copy(enabled = false, startMs = 0, endMs = player()?.duration?.takeIf { d -> d > 0 } ?: it.endMs, speed = 1f, pitch = 0, editing = null, jog = null) } }

/** The video slow-downer's wheel: jogs while picking a start or end again, otherwise moves through the video. */
fun AppViewModel.videoWheel(delta: Int) { if (loop.value.jog != null) jogTick(delta) else scrub(delta, base = 1000L) }
