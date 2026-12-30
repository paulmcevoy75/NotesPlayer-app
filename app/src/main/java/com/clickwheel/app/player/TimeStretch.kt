package com.clickwheel.app.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Slows music down (or speeds it up) without changing its pitch, and changes pitch without changing speed –
 * smoothly, even at half speed and below.
 *
 * A phase vocoder with "identity phase locking": the sound is cut into long overlapping slices (about 90 ms),
 * each slice is split into its frequencies, and the slices are laid out further apart (slower) with every
 * frequency's phase carried on so the tone stays continuous instead of stuttering. Phases are locked around
 * each spectral peak so notes stay clear rather than "phasey", and all channels get the same phase changes so
 * the stereo picture doesn't wander. A pitch change is a stretch followed by resampling.
 *
 * Plain Kotlin (no Android), so it can be tested anywhere. Input and output are interleaved 16-bit samples.
 */
class TimeStretch(private val channels: Int, sampleRate: Int, val speed: Float, val pitch: Float) {
    /** Speed 1 and pitch 1: samples pass straight through untouched. */
    val bypass = abs(speed - 1f) < 1e-3f && abs(pitch - 1f) < 1e-3f

    private val n = if (sampleRate > 64000) 8192 else 4096           // slice length
    private val hs = n / 4                                               // slices are laid out this far apart
    private val alpha = (pitch / speed).toDouble()                       // how much longer the stretch makes it
    private val ha = hs / alpha                                          // …so they're read this far apart
    private val bins = n / 2 + 1

    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
    private val norm = 1f / (n * 1.5f)                                   // Hann² at 75% overlap adds to 1.5; 1/n for the inverse FFT
    private val fft = Fft(n)

    // input waiting to be read, per channel (starts with silence so the first sound gets full overlap)
    private val inp = Array(channels) { Floats().apply { addZeros(n - hs) } }
    private var anaPos = 0.0
    private var lastIdx = 0
    private var first = true
    private var skip = ((n - hs) * alpha).roundToInt()                  // that leading silence, once stretched

    private val prevPhase = FloatArray(bins)
    private val synPhase = FloatArray(bins)
    private val mag = FloatArray(bins)
    private val phase = FloatArray(bins)
    private val rotCos = FloatArray(bins)
    private val rotSin = FloatArray(bins)
    private val rot = FloatArray(bins)
    private val peaks = IntArray(bins)

    private val pairs = (channels + 1) / 2
    private val re = Array(pairs) { FloatArray(n) }
    private val im = Array(pairs) { FloatArray(n) }
    private val ola = Array(channels) { FloatArray(n) }

    // stretched sound waiting for the pitch resampler
    private val str = Array(channels) { Floats() }
    private var rp = 1.0

    private val out = Shorts()

    /** Feeds [frames] frames from [src] (interleaved); returns what's ready to play (interleaved). */
    fun process(src: ShortArray, frames: Int): ShortArray {
        if (bypass) return src.copyOf(frames * channels)
        for (c in 0 until channels) {
            val b = inp[c]
            b.ensure(frames)
            for (f in 0 until frames) b.data[b.size + f] = src[f * channels + c] / 32768f
            b.size += frames
        }
        run()
        return out.take()
    }

    /** End of the song: let the last of it out. */
    fun drain(): ShortArray {
        if (bypass) return ShortArray(0)
        for (c in 0 until channels) inp[c].addZeros(n)
        run()
        return out.take()
    }

    private fun run() {
        while (anaPos.roundToInt() + n <= inp[0].size) frame()
        // forget input that's been read
        val keep = floor(anaPos).toInt().coerceAtMost(lastIdx)
        if (keep > 4096) {
            for (b in inp) b.dropFront(keep)
            anaPos -= keep; lastIdx -= keep
        }
        emit()
    }

    private fun frame() {
        val idx = anaPos.roundToInt()
        val hop = if (first) ha.roundToInt().coerceAtLeast(1) else (idx - lastIdx).coerceAtLeast(1)

        // slice, window and transform: two channels at once (one as the real part, one as the imaginary)
        for (p in 0 until pairs) {
            val a = inp[2 * p].data
            val b = if (2 * p + 1 < channels) inp[2 * p + 1].data else null
            val r = re[p]; val i = im[p]
            for (k in 0 until n) {
                r[k] = a[idx + k] * window[k]
                i[k] = if (b != null) b[idx + k] * window[k] else 0f
            }
            fft.transform(r, i, inverse = false)
        }

        // the sum of all channels decides the phases (so every channel moves together)
        var maxMag = 0f
        for (k in 0 until bins) {
            var sr = 0f; var si = 0f
            for (p in 0 until pairs) {
                val (ar, ai, br, bi) = split(p, k)
                sr += ar + br; si += ai + bi
            }
            mag[k] = sqrt(sr * sr + si * si)
            phase[k] = atan2(si, sr)
            if (mag[k] > maxMag) maxMag = mag[k]
        }

        if (first) {
            for (k in 0 until bins) { synPhase[k] = phase[k]; rot[k] = 0f }
        } else {
            // the peaks, and for each the frequency it really is, from how far its phase moved
            var np = 0
            val floor = maxMag * 1e-5f
            for (k in 0 until bins) {
                val m = mag[k]
                if (m <= floor) continue
                if (k > 0 && m <= mag[k - 1]) continue
                if (k > 1 && m <= mag[k - 2]) continue
                if (k < bins - 1 && m < mag[k + 1]) continue
                if (k < bins - 2 && m < mag[k + 2]) continue
                peaks[np++] = k
            }
            if (np == 0) { peaks[0] = 0; np = 1 }
            for (q in 0 until np) {
                val k = peaks[q]
                val omega = 2.0 * PI * k / n
                var d = phase[k] - prevPhase[k] - omega * hop
                d -= 2 * PI * Math.round(d / (2 * PI))
                val freq = omega + d / hop
                val s = synPhase[k] + hs * freq
                rot[k] = wrap(s - phase[k])
            }
            // every other bin turns with the peak whose region it's in (regions split at the lowest point between peaks)
            var start = 0
            for (q in 0 until np) {
                val k = peaks[q]
                val end = if (q + 1 < np) {
                    val next = peaks[q + 1]
                    var lo = k; for (j in k..next) if (mag[j] < mag[lo]) lo = j
                    lo
                } else bins - 1
                for (j in start..end) if (j != k) rot[j] = rot[k]
                start = end + 1
            }
            for (k in 0 until bins) synPhase[k] = wrap((phase[k] + rot[k]).toDouble())
        }
        rot[0] = 0f; rot[bins - 1] = 0f // DC and the very top stay real
        System.arraycopy(phase, 0, prevPhase, 0, bins)
        for (k in 0 until bins) { rotCos[k] = cos(rot[k]); rotSin[k] = sin(rot[k]) }

        // turn each channel's frequencies, back to sound, window again and add into place
        for (p in 0 until pairs) {
            val r = re[p]; val i = im[p]
            // rotate the two channels' spectra separately, then pack them back together
            val nr = FloatArray(n); val ni = FloatArray(n)
            for (k in 0 until bins) {
                val (ar, ai, br, bi) = split(p, k)
                val c = rotCos[k]; val s = rotSin[k]
                val yar = ar * c - ai * s; val yai = ar * s + ai * c
                val ybr = br * c - bi * s; val ybi = br * s + bi * c
                // Z = Ya + i·Yb, and Z[n-k] = conj(Ya) + i·conj(Yb)
                nr[k] = yar - ybi; ni[k] = yai + ybr
                if (k in 1 until n / 2) { val m = n - k; nr[m] = yar + ybi; ni[m] = -yai + ybr }
            }
            System.arraycopy(nr, 0, r, 0, n); System.arraycopy(ni, 0, i, 0, n)
            fft.transform(r, i, inverse = true)
            val a = ola[2 * p]
            for (k in 0 until n) a[k] += r[k] * window[k] * norm
            if (2 * p + 1 < channels) { val b = ola[2 * p + 1]; for (k in 0 until n) b[k] += i[k] * window[k] * norm }
        }
        // the first hs samples are finished
        for (c in 0 until channels) {
            val a = ola[c]
            val s = str[c]
            s.ensure(hs)
            System.arraycopy(a, 0, s.data, s.size, hs); s.size += hs
            System.arraycopy(a, hs, a, 0, n - hs)
            java.util.Arrays.fill(a, n - hs, n, 0f)
        }
        lastIdx = idx
        anaPos += ha
        first = false
    }

    /** Channel pair p's two spectra at bin k: (re a, im a, re b, im b). */
    private fun split(p: Int, k: Int): Quad {
        val r = re[p]; val i = im[p]
        val m = (n - k) % n
        val zr = r[k]; val zi = i[k]; val cr = r[m]; val ci = -i[m]
        // Xa = (Z[k] + conj Z[n-k]) / 2 ; Xb = (Z[k] - conj Z[n-k]) / 2i
        return Quad((zr + cr) / 2, (zi + ci) / 2, (zi - ci) / 2, -(zr - cr) / 2)
    }

    private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)

    private fun wrap(x: Double): Float { var y = x % (2 * PI); if (y > PI) y -= 2 * PI; if (y < -PI) y += 2 * PI; return y.toFloat() }

    /** Stretched sound -> resampled for the pitch (if any) -> 16-bit output. */
    private fun emit() {
        // drop the leading silence
        if (skip > 0) {
            val d = minOf(skip, str[0].size)
            for (s in str) s.dropFront(d)
            skip -= d
            if (skip > 0) return
        }
        if (abs(pitch - 1f) < 1e-3f) {
            val frames = str[0].size
            out.ensure(frames * channels)
            for (f in 0 until frames) for (c in 0 until channels) out.put(str[c].data[f])
            for (s in str) s.size = 0
            return
        }
        // Catmull-Rom resampling: read pitch× as fast, so the pitch moves and the length comes back to 1/speed
        val have = str[0].size
        val step = pitch.toDouble()
        val est = ((have - rp) / step).toInt() + 2
        out.ensure(est.coerceAtLeast(0) * channels)
        while (rp + 2 < have) {
            val i = rp.toInt(); val t = (rp - i).toFloat()
            for (c in 0 until channels) {
                val d = str[c].data
                val y0 = d[i - 1]; val y1 = d[i]; val y2 = d[i + 1]; val y3 = d[i + 2]
                val v = y1 + 0.5f * t * (y2 - y0 + t * (2 * y0 - 5 * y1 + 4 * y2 - y3 + t * (3 * (y1 - y2) + y3 - y0)))
                out.put(v)
            }
            rp += step
        }
        val drop = (rp.toInt() - 1).coerceAtLeast(0)
        if (drop > 0) { for (s in str) s.dropFront(drop); rp -= drop }
    }

    // ---- small growable buffers

    private class Floats {
        var data = FloatArray(8192); var size = 0
        fun ensure(extra: Int) { if (size + extra > data.size) data = data.copyOf(maxOf(data.size * 2, size + extra)) }
        fun addZeros(k: Int) { ensure(k); java.util.Arrays.fill(data, size, size + k, 0f); size += k }
        fun dropFront(k: Int) { System.arraycopy(data, k, data, 0, size - k); size -= k }
    }

    private class Shorts {
        var data = ShortArray(8192); var size = 0
        fun ensure(extra: Int) { if (size + extra > data.size) data = data.copyOf(maxOf(data.size * 2, size + extra)) }
        fun put(v: Float) {
            if (size == data.size) ensure(1)
            data[size++] = (v * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        fun take(): ShortArray { val r = data.copyOf(size); size = 0; return r }
    }
}

/** In-place radix-2 complex FFT. */
class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        val sign = if (inverse) 1f else -1f
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]; val wi = sign * sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                i += len
            }
            len *= 2
        }
    }
}
