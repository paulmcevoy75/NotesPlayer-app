package com.clickwheel.app.rec

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** AUTO works it out when you stop: mostly talking -> a voice memo, otherwise music. */
enum class RecMode { AUTO, MUSIC, VOICE }

/** A finished take, ready to be split, titled and saved. */
class Take(
    val mode: RecMode,
    val audio: File,
    /** the same sound at 16 kHz mono, for analysis and transcription */
    val pcm16: File,
    val frames: List<Frame>,
    /** places you marked by hand (ms) */
    val marks: List<Long>,
    val durationMs: Long,
    val startedAt: Long,
    val split: Boolean,
    /** loudest sample while recording (0..32767), for setting the level afterwards */
    val peak: Int = 0,
)

/**
 * Records from the microphone into AAC while working out, every tenth of a second, whether it's hearing music,
 * talking, applause or quiet. Music uses the unprocessed microphone where the phone has one (no automatic
 * volume or noise suppression to squash the sound); voice memos use the normal voice microphone.
 */
class Recorder(private val context: Context) {
    data class State(
        val active: Boolean = false,
        val paused: Boolean = false,
        val mode: RecMode = RecMode.AUTO,
        val elapsedMs: Long = 0,
        /** 0..1, for the meter */
        val level: Float = 0f,
        val peak: Float = 0f,
        val marks: Int = 0,
        val split: Boolean = true,
        /** What it's hearing right now ("music", "talking", "applause", "quiet"). */
        val hearing: String = "",
        val error: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var thread: Thread? = null
    private var take: Take? = null
    private val marks = java.util.Collections.synchronizedList(ArrayList<Long>())

    /** Recording now (or stopped by itself – a lost microphone – but not yet saved). */
    val isActive get() = thread != null
    @Volatile private var split = true
    @Volatile private var peakAbs = 0

    /** Change what the recording is (Automatic / Music / Voice memo) while it's going. */
    fun setMode(m: RecMode) { if (running) _state.update { it.copy(mode = m) } }
    fun setSplit(on: Boolean) { split = on; _state.update { it.copy(split = on) } }

    @SuppressLint("MissingPermission")
    fun start(mode: RecMode, split: Boolean) {
        if (thread != null) return
        val dir = File(context.filesDir, "recording").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val audio = File(dir, "take.m4a")
        val pcmFile = File(dir, "take.pcm")
        val rate = 44_100
        val am = context.getSystemService(AudioManager::class.java)
        val unprocessed = am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = when {
            // AUTO records like music (full range, stereo); a voice memo still sounds fine that way
            mode == RecMode.VOICE -> MediaRecorder.AudioSource.MIC
            unprocessed -> MediaRecorder.AudioSource.UNPROCESSED
            else -> MediaRecorder.AudioSource.CAMCORDER // usually no voice processing, and stereo where there are two mics
        }
        var channels = if (mode != RecMode.VOICE) 2 else 1
        fun open(ch: Int): AudioRecord? {
            val cfg = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(rate, cfg, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return null
            return runCatching { AudioRecord(source, rate, cfg, AudioFormat.ENCODING_PCM_16BIT, max(min * 4, rate * ch)) }
                .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }
        val rec = open(channels) ?: open(1).also { channels = 1 }
            ?: run { _state.value = State(error = "Couldn't open the microphone"); return }
        val writer = AacWriter(audio, rate, channels, if (mode != RecMode.VOICE) 192_000 else 64_000)
        marks.clear()
        this.split = split
        running = true; paused = false
        val startedAt = System.currentTimeMillis()
        _state.value = State(active = true, mode = mode, split = split)

        thread = Thread {
            val frames = ArrayList<Frame>()
            val resampler = Analysis.Resampler(rate, channels)
            val frameBuf = ShortArray(Analysis.FRAME)
            var frameFill = 0
            val pcmOut = BufferedOutputStream(FileOutputStream(pcmFile), 64 * 1024)
            val byteTmp = ByteArray(2)
            val buf = ShortArray(rate / 10 * channels)
            var peakHold = 0f
            peakAbs = 0
            var lastUi = 0L
            try {
                rec.startRecording()
                var errors = 0
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) {
                        // the microphone was taken away (a call, another app): keep what we have
                        if (++errors > 20) { _state.update { it.copy(error = "The microphone stopped (another app or a call?)") }; break }
                        Thread.sleep(50); continue
                    }
                    if (n == 0) continue
                    errors = 0
                    // meter
                    var acc = 0.0; var pk = 0
                    for (i in 0 until n) { val v = buf[i].toInt(); acc += v.toDouble() * v; if (kotlin.math.abs(v) > pk) pk = kotlin.math.abs(v) }
                    val db = 20 * log10(max(sqrt(acc / n), 1.0) / 32768.0)
                    val level = ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
                    peakHold = max(peakHold * 0.97f, pk / 32768f)
                    if (paused) {
                        _state.update { it.copy(level = level, peak = peakHold) }
                        continue
                    }
                    writer.write(buf, n)
                    if (pk > peakAbs) peakAbs = pk
                    resampler.feed(buf, n) { s ->
                        byteTmp[0] = (s.toInt() and 0xFF).toByte(); byteTmp[1] = (s.toInt() shr 8 and 0xFF).toByte()
                        pcmOut.write(byteTmp)
                        frameBuf[frameFill++] = s
                        if (frameFill == Analysis.FRAME) { frames += Analysis.frame(frameBuf); frameFill = 0 }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastUi > 150) {
                        lastUi = now
                        val hearing = if (frames.size >= 30) when (Analysis.classify(frames.takeLast(30)).last()) {
                            Kind.MUSIC -> "music"; Kind.SPEECH -> "talking"; Kind.NOISE -> "applause / noise"; Kind.QUIET -> "quiet"
                        } else ""
                        _state.update { it.copy(elapsedMs = writer.writtenMs, level = level, peak = peakHold, hearing = hearing, marks = marks.size) }
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "recording stopped") }
            } finally {
                runCatching { rec.stop() }; runCatching { rec.release() }
                runCatching { writer.finish() }
                runCatching { pcmOut.close() }
                take = Take(_state.value.mode, audio, pcmFile, frames, marks.toList(), writer.writtenMs, startedAt, this.split, peakAbs)
            }
        }.apply { name = "recorder"; priority = Thread.MAX_PRIORITY; start() }
    }

    fun pause(on: Boolean) {
        if (!running) return
        paused = on
        _state.update { it.copy(paused = on) }
    }

    /** Start a new track here (music). */
    fun mark() {
        if (!running) return
        marks += _state.value.elapsedMs
        _state.update { it.copy(marks = marks.size) }
    }

    /** Stops and returns what was recorded (null if nothing was). */
    fun stop(): Take? {
        val t = thread ?: return null
        running = false
        t.join(15_000)
        thread = null
        _state.value = State()
        return take?.takeIf { it.durationMs > 500 }.also { take = null }
    }

    /** Stops and throws the recording away. */
    fun discard() {
        stop()
        File(context.filesDir, "recording").listFiles()?.forEach { it.delete() }
    }
}
