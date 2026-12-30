package com.clickwheel.app.rec

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What a recording sounds like, a tenth of a second at a time: loudness, how noisy (applause and room noise are
 * "flat", music and voices have shape), and zero crossings. Computed from 16 kHz mono while recording.
 */
class Frame(val db: Float, val flatness: Float, val zcr: Float)

enum class Kind { QUIET, NOISE, SPEECH, MUSIC }

object Analysis {
    const val RATE = 16_000
    const val FRAME = 1_600 // 100 ms
    const val FRAME_MS = 100L

    private const val N = 512
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }

    /** One 100 ms frame of 16 kHz mono. */
    fun frame(s: ShortArray, off: Int = 0, len: Int = FRAME): Frame {
        var acc = 0.0
        var zc = 0
        for (i in off until off + len) {
            val v = s[i].toDouble(); acc += v * v
            if (i > off && (s[i] >= 0) != (s[i - 1] >= 0)) zc++
        }
        val rms = sqrt(acc / len)
        val db = (20 * log10(max(rms, 1.0) / 32768.0)).toFloat()
        // spectral flatness over 125 Hz – 6 kHz, averaged over three windows
        var flat = 0.0; var n = 0
        val re = FloatArray(N); val im = FloatArray(N)
        var start = off
        while (start + N <= off + len) {
            for (i in 0 until N) { re[i] = s[start + i] * window[i]; im[i] = 0f }
            fft(re, im)
            var logSum = 0.0; var sum = 0.0; var k = 0
            for (b in 4..192) {
                val p = re[b].toDouble() * re[b] + im[b].toDouble() * im[b] + 1e-3
                logSum += ln(p); sum += p; k++
            }
            flat += exp(logSum / k) / (sum / k); n++
            start += (len - N) / 2
            if ((len - N) / 2 == 0) break
        }
        return Frame(db, (flat / max(n, 1)).toFloat(), zc.toFloat() / len)
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * What each second is: quiet, applause/crowd noise, talking, or music. Talking comes and goes word by
     * word (lots of short dips); music holds; applause is loud, flat noise.
     */
    fun classify(frames: List<Frame>): List<Kind> {
        if (frames.isEmpty()) return emptyList()
        val sorted = frames.map { it.db }.sorted()
        val floor = sorted[(sorted.size * 0.08).toInt().coerceAtMost(sorted.size - 1)]
        val loudest = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.size - 1)]
        // what counts as "sound": well above the room, or not far below the loud parts
        val soundAt = minOf(floor + 9f, loudest - 25f, -35f)
        val secs = (frames.size + 9) / 10
        val raw = ArrayList<Kind>(secs)
        for (s in 0 until secs) {
            val w = frames.subList(s * 10, min(frames.size, s * 10 + 10))
            val loud = w.count { it.db > soundAt }
            if (loud * 10 < w.size * 4) { raw += Kind.QUIET; continue }
            val top = w.maxOf { it.db }
            val dips = w.count { it.db < top - 10f }.toFloat() / w.size
            val flat = w.map { it.flatness }.average()
            val zcr = w.map { it.zcr }.average()
            val spread = w.maxOf { it.db } - w.minOf { it.db }
            raw += when {
                flat > 0.32 && zcr > 0.08 && spread < 9f -> Kind.NOISE
                dips >= 0.2 && flat < 0.45 -> Kind.SPEECH
                else -> Kind.MUSIC
            }
        }
        // smooth: a kind has to last a couple of seconds (median of 5)
        return raw.indices.map { i ->
            val near = raw.subList(max(0, i - 2), min(raw.size, i + 3))
            near.groupingBy { it }.eachCount().maxByOrNull { it.value + if (it.key == raw[i]) 0.5 else 0.0 }!!.key
        }
    }

    /**
     * Where to cut a concert into songs (ms). A cut goes where music stops for a while (silence, applause or
     * talking) and starts again; the next song keeps any announcement before it and starts 1.5 s before the
     * music, and the applause stays at the end of the song it was for.
     */
    fun splitPoints(frames: List<Frame>, minSongSec: Int = 45): List<Long> {
        val kinds = classify(frames)
        val cuts = ArrayList<Long>()
        var lastCutSec = 0
        var i = 0
        // skip whatever comes before the first music
        while (i < kinds.size && kinds[i] != Kind.MUSIC) i++
        while (i < kinds.size) {
            while (i < kinds.size && kinds[i] == Kind.MUSIC) i++
            val gapStart = i
            var speechAt = -1
            var noise = 0; var quiet = 0
            while (i < kinds.size && kinds[i] != Kind.MUSIC) {
                when (kinds[i]) { Kind.SPEECH -> if (speechAt < 0) speechAt = i; Kind.NOISE -> noise++; else -> quiet++ }
                i++
            }
            if (i >= kinds.size) break // the recording ended
            val gap = i - gapStart
            val isBreak = (speechAt >= 0 && gap >= 3) || (noise >= 2 && gap >= 3) || quiet >= 3
            if (!isBreak || gapStart - lastCutSec < minSongSec) continue
            val cutSec = if (speechAt >= 0) (speechAt - 0.5) else max(gapStart + 0.0, i - 1.5)
            val ms = (cutSec * 1000).toLong().coerceAtLeast(0)
            cuts += ms
            lastCutSec = i
        }
        return cuts
    }

    /** Talking right at the start of [fromMs]..[toMs], before the music starts: (start, end) in ms, or null. */
    fun speechIntro(frames: List<Frame>, fromMs: Long, toMs: Long): Pair<Long, Long>? {
        val kinds = classify(frames)
        var s = (fromMs / 1000).toInt()
        val end = min(kinds.size, (toMs / 1000).toInt())
        // allow a little applause or silence before the talking
        var lead = 0
        while (s < end && kinds[s] != Kind.SPEECH && kinds[s] != Kind.MUSIC && lead < 15) { s++; lead++ }
        if (s >= end || kinds[s] != Kind.SPEECH) return null
        var e = s
        while (e < end && kinds[e] != Kind.MUSIC && e - s < 40) e++
        if (e - s < 1) return null
        return (s * 1000L - 300).coerceAtLeast(fromMs) to min(toMs, e * 1000L + 300)
    }

    /** Is the whole thing mostly talking (a voice memo), not music? */
    /** How much of what was heard (quiet aside) was talking, 0..1. */
    fun speechShare(frames: List<Frame>): Double {
        val k = classify(frames).filter { it != Kind.QUIET }
        return if (k.isEmpty()) 0.0 else k.count { it == Kind.SPEECH }.toDouble() / k.size
    }

    fun mostlySpeech(frames: List<Frame>): Boolean {
        val k = classify(frames).filter { it != Kind.QUIET }
        return k.isNotEmpty() && k.count { it == Kind.SPEECH } * 2 >= k.size
    }

    /**
     * A track title from what was said: "This next one is called Stella by Starlight. It's by…" ->
     * "Stella by Starlight"; anything else -> the first sentence.
     */
    fun titleFromSpeech(text: String, max: Int = 70): String? {
        val t = text.trim().replace(Regex("\\s+"), " ")
        if (t.isBlank()) return null
        Regex("(?i)\\b(?:called|titled|entitled|named|this is|here's|here is|we'll play|we're going to play|gonna play)\\s+[\"“']?([^.!?\"”]+)").find(t)?.let { m ->
            val name = m.groupValues[1].trim().trim(',', ' ').split(Regex("(?i),|\\s+(?:which|that|and it's|it's)\\s+")).first().trim()
            if (name.split(' ').size in 1..10 && name.length >= 2) return cap(titleCase(name), max)
        }
        val first = Regex("^(.+?[.!?])(\\s|$)").find(t)?.groupValues?.get(1)?.trimEnd('.') ?: t
        return cap(first, max)
    }

    private val small = setOf("a", "an", "the", "and", "or", "of", "in", "on", "at", "to", "by", "for", "with", "from", "but")
    /** "stella by starlight" -> "Stella by Starlight" (leaves names that already have capitals alone) */
    private fun titleCase(s: String): String =
        if (s.any { it.isUpperCase() }) s
        else s.split(' ').mapIndexed { i, w -> if (i > 0 && w in small) w else w.replaceFirstChar { it.uppercase() } }.joinToString(" ")

    private fun cap(s: String, max: Int): String {
        val c = s.replaceFirstChar { it.uppercase() }
        if (c.length <= max) return c
        val cut = c.take(max)
        return (cut.substringBeforeLast(' ').ifBlank { cut }) + "…"
    }

    /** 16-bit PCM (any rate, interleaved channels) to 16 kHz mono, a buffer at a time; keeps its place between calls. */
    class Resampler(from: Int, private val channels: Int) {
        private val step = from.toDouble() / RATE
        /** next output position, in input frames from the start of the next buffer (−1..0 = between buffers) */
        private var t = 0.0
        private var prev = 0f

        fun feed(src: ShortArray, n: Int, out: (Short) -> Unit) {
            val frames = n / channels
            if (frames == 0) return
            fun mono(f: Int): Float {
                var sum = 0f
                for (c in 0 until channels) sum += src[f * channels + c]
                return sum / channels
            }
            while (t < frames - 1) {
                val f = kotlin.math.floor(t).toInt()
                val a = if (f < 0) prev else mono(f)
                val b = mono(f + 1)
                out((a + (b - a) * (t - f).toFloat()).toInt().coerceIn(-32768, 32767).toShort())
                t += step
            }
            t -= frames
            prev = mono(frames - 1)
        }
    }
}
