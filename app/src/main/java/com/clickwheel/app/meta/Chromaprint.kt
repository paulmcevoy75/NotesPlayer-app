package com.clickwheel.app.meta

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A pure-Kotlin port of Chromaprint's default algorithm ("TEST2"), the fingerprint used by
 * AcoustID / MusicBrainz Picard / fpcalc. Input: mono 16-bit PCM at any sample rate.
 * Verified against the reference C library on test signals.
 */
object Chromaprint {
    const val SAMPLE_RATE = 11025
    private const val FRAME_SIZE = 4096
    private const val HOP = FRAME_SIZE - (FRAME_SIZE - FRAME_SIZE / 3) // 1365
    private const val MIN_FREQ = 28
    private const val MAX_FREQ = 3520
    private const val ALGORITHM = 1 // TEST2

    private val filterCoefficients = doubleArrayOf(0.25, 0.75, 1.0, 0.75, 0.25)

    private class Classifier(val type: Int, val y: Int, val height: Int, val width: Int, val t0: Double, val t1: Double, val t2: Double)

    private val classifiers = arrayOf(
        Classifier(0, 4, 3, 15, 1.98215, 2.35817, 2.63523),
        Classifier(4, 4, 6, 15, -1.03809, -0.651211, -0.282167),
        Classifier(1, 0, 4, 16, -0.298702, 0.119262, 0.558497),
        Classifier(3, 8, 2, 12, -0.105439, 0.0153946, 0.135898),
        Classifier(3, 4, 4, 8, -0.142891, 0.0258736, 0.200632),
        Classifier(4, 0, 3, 5, -0.826319, -0.590612, -0.368214),
        Classifier(1, 2, 2, 9, -0.557409, -0.233035, 0.0534525),
        Classifier(2, 7, 3, 4, -0.0646826, 0.00620476, 0.0784847),
        Classifier(2, 6, 2, 16, -0.192387, -0.029699, 0.215855),
        Classifier(2, 1, 3, 2, -0.0397818, -0.00568076, 0.0292026),
        Classifier(5, 10, 1, 15, -0.53823, -0.369934, -0.190235),
        Classifier(3, 6, 2, 10, -0.124877, 0.0296483, 0.139239),
        Classifier(2, 1, 1, 14, -0.101475, 0.0225617, 0.231971),
        Classifier(3, 5, 6, 4, -0.0799915, -0.00729616, 0.063262),
        Classifier(1, 9, 2, 12, -0.272556, 0.019424, 0.302559),
        Classifier(3, 4, 2, 14, -0.164292, -0.0321188, 0.0846339),
    )
    private val maxFilterWidth = classifiers.maxOf { it.width }
    private val grayCode = intArrayOf(0, 1, 3, 2)

    // ---------------------------------------------------------------- resampling

    private fun bessel0(x: Double): Double {
        var v = 1.0; var lastV = 0.0; var t = 1.0; var i = 1
        while (abs(v - lastV) > 1e-12) { lastV = v; t *= x * x / (4.0 * i * i); v += t; i++ }
        return v
    }

    /** Kaiser-windowed sinc low-pass resampler, matching Chromaprint's settings (16 taps, cutoff 0.8). */
    fun resample(input: ShortArray, inRate: Int, outRate: Int = SAMPLE_RATE): ShortArray {
        if (inRate == outRate) return input
        val factor = min(outRate * 0.8 / inRate, 1.0)
        val taps = max(ceil(16 / factor).toInt(), 1)
        val phases = 1024
        val center = (taps - 1) / 2
        val bank = Array(phases) { ph ->
            val f = DoubleArray(taps)
            var sum = 0.0
            for (i in 0 until taps) {
                val x = PI * ((i - center) - ph.toDouble() / phases) * factor
                var y = if (x == 0.0) 1.0 else sin(x) / x
                val w = 2.0 * x / (factor * taps * PI)
                y *= bessel0(9.0 * sqrt(max(1 - w * w, 0.0)))
                f[i] = y; sum += y
            }
            for (i in 0 until taps) f[i] /= sum
            f
        }
        val step = inRate.toDouble() / outRate
        val n = floor(input.size / step).toInt()
        val out = ShortArray(n)
        for (o in 0 until n) {
            val pos = o * step
            val base = floor(pos).toInt()
            val frac = pos - base
            var ph = (frac * phases).toInt()
            var start = base - center
            if (ph >= phases) { ph -= phases; start++ }
            val f = bank[ph]
            var acc = 0.0
            for (i in 0 until taps) {
                val idx = start + i
                if (idx in input.indices) acc += input[idx] * f[i]
            }
            out[o] = acc.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    // ---------------------------------------------------------------- FFT

    private fun fftPower(re: DoubleArray, im: DoubleArray, out: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
        for (i in 0..n / 2) out[i] = re[i] * re[i] + im[i] * im[i]
    }

    // ---------------------------------------------------------------- fingerprint

    /** Raw fingerprint (one 32-bit value per ~0.124 s) from mono PCM already at 11025 Hz. */
    fun fingerprint11k(pcm: ShortArray): IntArray {
        val window = DoubleArray(FRAME_SIZE) { 0.54 - 0.46 * cos(it * 2 * PI / (FRAME_SIZE - 1)) }
        val minIdx = max(1, (FRAME_SIZE.toDouble() * MIN_FREQ / SAMPLE_RATE).roundToInt())
        val maxIdx = min(FRAME_SIZE / 2, (FRAME_SIZE.toDouble() * MAX_FREQ / SAMPLE_RATE).roundToInt())
        val notes = IntArray(FRAME_SIZE / 2 + 1)
        for (i in minIdx until maxIdx) {
            val freq = i.toDouble() * SAMPLE_RATE / FRAME_SIZE
            val octave = ln(freq / (440.0 / 16.0)) / ln(2.0)
            notes[i] = (12 * (octave - floor(octave))).toInt()
        }

        // Chroma per frame -> 5-tap smoothing -> L2 normalise
        val rows = ArrayList<DoubleArray>()
        val ring = Array(8) { DoubleArray(12) }
        var ringOffset = 0
        var ringSize = 0
        val re = DoubleArray(FRAME_SIZE); val im = DoubleArray(FRAME_SIZE); val power = DoubleArray(FRAME_SIZE / 2 + 1)
        var pos = 0
        while (pos + FRAME_SIZE <= pcm.size) {
            for (i in 0 until FRAME_SIZE) { re[i] = pcm[pos + i] * window[i] / 32767.0; im[i] = 0.0 }
            fftPower(re, im, power)
            val chroma = DoubleArray(12)
            for (i in minIdx until maxIdx) chroma[notes[i]] += power[i]

            ring[ringOffset] = chroma
            ringOffset = (ringOffset + 1) % 8
            if (ringSize < filterCoefficients.size) ringSize++
            if (ringSize >= filterCoefficients.size) {
                val off = (ringOffset + 8 - filterCoefficients.size) % 8
                val res = DoubleArray(12)
                for (b in 0 until 12) for (j in filterCoefficients.indices) res[b] += ring[(off + j) % 8][b] * filterCoefficients[j]
                val norm = sqrt(res.sumOf { it * it })
                if (norm < 0.01) res.fill(0.0) else for (b in 0 until 12) res[b] /= norm
                rows += res
            }
            pos += HOP
        }

        // Integral image over (time x 12 chroma bands)
        val r = rows.size
        if (r < maxFilterWidth) return IntArray(0)
        val integral = Array(r) { DoubleArray(12) }
        for (t in 0 until r) {
            var acc = 0.0
            for (c in 0 until 12) {
                acc += rows[t][c]
                integral[t][c] = acc + (if (t > 0) integral[t - 1][c] else 0.0)
            }
        }
        fun area(r1: Int, c1: Int, r2: Int, c2: Int): Double {
            if (r1 == r2 || c1 == c2) return 0.0
            return if (r1 == 0) {
                val row = integral[r2 - 1]
                if (c1 == 0) row[c2 - 1] else row[c2 - 1] - row[c1 - 1]
            } else {
                val a = integral[r1 - 1]; val b = integral[r2 - 1]
                if (c1 == 0) b[c2 - 1] - a[c2 - 1] else b[c2 - 1] - a[c2 - 1] - b[c1 - 1] + a[c1 - 1]
            }
        }
        fun sub(a: Double, b: Double) = ln((1.0 + a) / (1.0 + b))
        fun apply(c: Classifier, x: Int): Double {
            val y = c.y; val w = c.width; val h = c.height
            return when (c.type) {
                0 -> sub(area(x, y, x + w, y + h), 0.0)
                1 -> { val h2 = h / 2; sub(area(x, y + h2, x + w, y + h), area(x, y, x + w, y + h2)) }
                2 -> { val w2 = w / 2; sub(area(x + w2, y, x + w, y + h), area(x, y, x + w2, y + h)) }
                3 -> {
                    val w2 = w / 2; val h2 = h / 2
                    sub(
                        area(x, y + h2, x + w2, y + h) + area(x + w2, y, x + w, y + h2),
                        area(x, y, x + w2, y + h2) + area(x + w2, y + h2, x + w, y + h),
                    )
                }
                4 -> { val h3 = h / 3; sub(area(x, y + h3, x + w, y + 2 * h3), area(x, y, x + w, y + h3) + area(x, y + 2 * h3, x + w, y + h)) }
                else -> { val w3 = w / 3; sub(area(x + w3, y, x + 2 * w3, y + h), area(x, y, x + w3, y + h) + area(x + 2 * w3, y, x + w, y + h)) }
            }
        }
        val out = IntArray(r - maxFilterWidth + 1)
        for (x in out.indices) {
            var bits = 0
            for (c in classifiers) {
                val v = apply(c, x)
                val q = if (v < c.t1) (if (v < c.t0) 0 else 1) else (if (v < c.t2) 2 else 3)
                bits = (bits shl 2) or grayCode[q]
            }
            out[x] = bits
        }
        return out
    }

    fun fingerprint(pcm: ShortArray, sampleRate: Int): IntArray = fingerprint11k(resample(pcm, sampleRate))

    // ---------------------------------------------------------------- AcoustID compressed form

    private class BitWriter {
        val bytes = ArrayList<Byte>()
        private var cur = 0
        private var used = 0
        fun write(v: Int, n: Int) {
            for (i in 0 until n) {
                if ((v shr i) and 1 != 0) cur = cur or (1 shl used)
                used++
                if (used == 8) { bytes += cur.toByte(); cur = 0; used = 0 }
            }
        }
        fun flush() { if (used > 0) { bytes += cur.toByte(); cur = 0; used = 0 } }
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun base64(data: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 255
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 255 else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 255 else 0
            sb.append(B64[b0 shr 2])
            sb.append(B64[((b0 and 3) shl 4) or (b1 shr 4)])
            if (i + 1 < data.size) sb.append(B64[((b1 and 15) shl 2) or (b2 shr 6)])
            if (i + 2 < data.size) sb.append(B64[b2 and 63])
            i += 3
        }
        return sb.toString()
    }

    /** The compressed, base64 string that fpcalc prints and the AcoustID API accepts. */
    fun encode(fp: IntArray): String {
        val normal = ArrayList<Int>()
        val exceptional = ArrayList<Int>()
        var prev = 0
        for (v in fp) {
            var x = v xor prev
            prev = v
            var bit = 1
            var last = 0
            while (x != 0) {
                if (x and 1 != 0) {
                    val d = bit - last
                    if (d >= 7) { normal += 7; exceptional += d - 7 } else normal += d
                    last = bit
                }
                x = x ushr 1
                bit++
            }
            normal += 0
        }
        val w3 = BitWriter(); normal.forEach { w3.write(it, 3) }; w3.flush()
        val w5 = BitWriter(); exceptional.forEach { w5.write(it, 5) }; w5.flush()
        val n = fp.size
        val header = byteArrayOf(ALGORITHM.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        return base64(header + w3.bytes.toByteArray() + w5.bytes.toByteArray())
    }

    /** Fraction of differing bits between two raw fingerprints (aligned at the start). */
    fun bitErrorRate(a: IntArray, b: IntArray): Double {
        val n = min(a.size, b.size)
        if (n == 0) return 1.0
        var diff = 0
        for (i in 0 until n) diff += Integer.bitCount(a[i] xor b[i])
        return diff / (32.0 * n)
    }
}
