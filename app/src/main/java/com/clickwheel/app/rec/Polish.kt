package com.clickwheel.app.rec

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Automatic clean-up of a phone recording, the way an engineer would start:
 *  - takes out rumble and handling noise below the music (high-pass),
 *  - music: eases the boxy low-mids phone mics pile up and gives back a little air on top;
 *    voice: a touch of presence so words are clearer,
 *  - brings the level up so it plays about as loud as other songs, with a gentle limiter so peaks never clip.
 */
object Polish {
    /** One second-order filter (RBJ cookbook), run separately for each channel. */
    class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double, ch: Int) {
        private val x1 = DoubleArray(ch); private val x2 = DoubleArray(ch); private val y1 = DoubleArray(ch); private val y2 = DoubleArray(ch)
        fun run(x: Double, c: Int): Double {
            val y = b0 * x + b1 * x1[c] + b2 * x2[c] - a1 * y1[c] - a2 * y2[c]
            x2[c] = x1[c]; x1[c] = x; y2[c] = y1[c]; y1[c] = y
            return y
        }

        companion object {
            private fun make(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double, ch: Int) =
                Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0, ch)

            fun highPass(f: Double, rate: Int, ch: Int, q: Double = 0.707): Biquad {
                val w = 2 * PI * f / rate; val al = sin(w) / (2 * q); val c = cos(w)
                return make((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al, ch)
            }

            fun peak(f: Double, gainDb: Double, q: Double, rate: Int, ch: Int): Biquad {
                val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val al = sin(w) / (2 * q); val c = cos(w)
                return make(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a, ch)
            }

            fun highShelf(f: Double, gainDb: Double, rate: Int, ch: Int): Biquad {
                val a = 10.0.pow(gainDb / 40); val w = 2 * PI * f / rate; val c = cos(w)
                val al = sin(w) / 2 * sqrt(2.0); val s = 2 * sqrt(a) * al
                return make(a * ((a + 1) + (a - 1) * c + s), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - s),
                    (a + 1) - (a - 1) * c + s, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - s, ch)
            }
        }
    }

    /** The filters for a kind of recording. */
    fun chain(voice: Boolean, rate: Int, ch: Int): List<Biquad> = if (voice) listOf(
        Biquad.highPass(90.0, rate, ch),
        Biquad.peak(250.0, -2.0, 1.0, rate, ch),
        Biquad.peak(3200.0, 3.0, 0.9, rate, ch),
    ) else listOf(
        Biquad.highPass(35.0, rate, ch),
        Biquad.peak(300.0, -1.5, 0.8, rate, ch),
        Biquad.highShelf(9000.0, 1.5, rate, ch),
    )

    /**
     * How much to raise the level (as a multiplier). Music: the loud parts up to about −14 dB (like a
     * mastered record), voice: speech up to about −18 dB; never more than +18 dB.
     */
    fun gainFor(frames: List<Frame>, voice: Boolean, peak: Int): Double {
        val loud = frames.map { it.db }.filter { it > -60f }.sorted()
        if (loud.isEmpty()) return 1.0
        val typical = loud[(loud.size * (if (voice) 0.7 else 0.9)).toInt().coerceAtMost(loud.size - 1)]
        val want = if (voice) -18.0 else -14.0
        var g = 10.0.pow((want - typical) / 20)
        // only a little limiting: the peaks may go at most 6 dB into the limiter
        if (peak > 0) g = min(g, 32767.0 / peak * 2.0)
        return g.coerceIn(0.5, 8.0)
    }

    /** Soft limiter: untouched up to −3 dB, then rounds off smoothly instead of clipping. */
    fun limit(x: Double): Double {
        val t = 0.708 // −3 dB
        val ax = abs(x)
        if (ax <= t) return x
        val over = (ax - t) / (1 - t)
        return (t + (1 - t) * tanh(over)) * if (x < 0) -1 else 1
    }

    /**
     * Decodes [src], cleans it up, and encodes to [dst]. Returns false (and leaves [dst] unusable) if the phone
     * can't decode it; the caller keeps the original then.
     */
    fun process(src: File, dst: File, voice: Boolean, frames: List<Frame>, peak: Int, progress: (Float) -> Unit): Boolean {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: AacWriter? = null
        try {
            ex.setDataSource(src.absolutePath)
            val ti = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ex.selectTrack(ti)
            val inFmt = ex.getTrackFormat(ti)
            val durUs = runCatching { inFmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
            var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            dec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!)
            dec.configure(inFmt, null, null, 0)
            dec.start()
            var filters = chain(voice, rate, ch)
            val gain = gainFor(frames, voice, peak)
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var out = ShortArray(0)
            while (true) {
                if (!inDone) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = dec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        filters = chain(voice, rate, ch)
                    }
                    o >= 0 -> {
                        if (info.size > 0) {
                            if (enc == null) enc = AacWriter(dst, rate, ch, if (voice && ch == 1) 96_000 else 192_000)
                            val sb = dec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            sb.position(info.offset); sb.limit(info.offset + info.size)
                            val shorts = sb.asShortBuffer()
                            val n = shorts.remaining()
                            if (out.size < n) out = ShortArray(n)
                            for (k in 0 until n) {
                                val c = k % ch
                                var x = shorts.get(k) / 32768.0
                                for (f in filters) x = f.run(x, c)
                                x = limit(x * gain)
                                out[k] = (x * 32767).toInt().coerceIn(-32768, 32767).toShort()
                            }
                            enc.write(out, n)
                            if (durUs > 0) progress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            enc?.finish(); enc = null
            return dst.length() > 0
        } catch (e: Exception) {
            runCatching { enc?.finish() }
            return false
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { ex.release() }
        }
    }

    /** For the summary: what it did, in words. */
    fun describe(voice: Boolean, frames: List<Frame>, peak: Int): String {
        val db = 20 * kotlin.math.log10(max(gainFor(frames, voice, peak), 1e-3))
        val lvl = if (abs(db) < 1) "level left as is" else "level ${if (db > 0) "+" else ""}${"%.0f".format(db)} dB"
        return (if (voice) "voice clarity EQ" else "music EQ") + ", $lvl"
    }
}
