package com.clickwheel.app.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * What the music is doing, every 50 ms: overall loudness, bass, mids, highs (each 0..1 for this song), and
 * "beat" – how sharply the bass just jumped. Worked out once per song by decoding the file (no microphone and
 * no permission needed), then the visualizer reads it in step with playback.
 */
class MusicFeatures(val level: FloatArray, val bass: FloatArray, val mid: FloatArray, val high: FloatArray, val beat: FloatArray) {
    companion object {
        const val BIN_MS = 50L
        private val cache = object : LinkedHashMap<String, MusicFeatures>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusicFeatures>?) = size > 4
        }

        fun cached(key: String): MusicFeatures? = synchronized(cache) { cache[key] }

        suspend fun load(context: Context, key: String, uri: Uri): MusicFeatures? = withContext(Dispatchers.Default) {
            cached(key)?.let { return@withContext it }
            val ex = MediaExtractor()
            var dec: MediaCodec? = null
            try {
                ex.setDataSource(context, uri, null)
                val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                    ?: return@withContext null
                ex.selectTrack(ti)
                val fmt = ex.getTrackFormat(ti)
                val durUs = runCatching { fmt.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                val n = ((durUs / 1000) / BIN_MS + 2).toInt().coerceIn(1, 200_000)
                val sq = DoubleArray(n); val lo = DoubleArray(n); val hi = DoubleArray(n); val cnt = IntArray(n)
                var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                fun coef(fc: Double) = exp(-2 * PI * fc / rate)
                var aLo = coef(150.0); var aHi = coef(2500.0)
                var yLo = 0.0; var yHi = 0.0
                dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
                dec.configure(fmt, null, null, 0)
                dec.start()
                val info = MediaCodec.BufferInfo()
                var inDone = false
                while (true) {
                    ensureActive()
                    if (!inDone) {
                        val i = dec.dequeueInputBuffer(5_000)
                        if (i >= 0) {
                            val r = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                            if (r < 0) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { dec.queueInputBuffer(i, 0, r, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = dec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        aLo = coef(150.0); aHi = coef(2500.0)
                    } else if (o >= 0) {
                        if (info.size > 0) {
                            val sb = dec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            sb.position(info.offset); sb.limit(info.offset + info.size)
                            val s = sb.asShortBuffer()
                            val frames = s.remaining() / ch
                            val t0 = info.presentationTimeUs / 1000.0
                            for (f in 0 until frames) {
                                var x = 0.0
                                for (c in 0 until ch) x += s.get(f * ch + c)
                                x /= ch * 32768.0
                                yLo = (1 - aLo) * x + aLo * yLo          // bass: below ~150 Hz
                                yHi = (1 - aHi) * x + aHi * yHi          // everything below ~2.5 kHz…
                                val h = x - yHi                           // …so this is the highs
                                val bin = ((t0 + f * 1000.0 / rate) / BIN_MS).toInt()
                                if (bin in 0 until n) { sq[bin] += x * x; lo[bin] += yLo * yLo; hi[bin] += h * h; cnt[bin]++ }
                            }
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                fun rms(a: DoubleArray) = FloatArray(n) { if (cnt[it] > 0) sqrt(a[it] / cnt[it]).toFloat() else 0f }
                val level = rms(sq); val bass = rms(lo); val high = rms(hi)
                val mid = FloatArray(n) { max(0f, level[it] - bass[it] * 0.7f - high[it] * 0.7f) }
                // each band 0..1 for this song (the 97th percentile = full), so quiet and loud records both move
                for (a in listOf(level, bass, mid, high)) {
                    val top = a.sorted()[(n * 0.97).toInt().coerceIn(0, n - 1)].takeIf { it > 1e-6f } ?: 1f
                    for (k in a.indices) a[k] = (a[k] / top).coerceIn(0f, 1.2f)
                }
                // beat: the bass jumping above its recent average
                val beat = FloatArray(n)
                var avg = 0f
                for (k in 0 until n) {
                    beat[k] = ((bass[k] - avg) * 2.5f).coerceIn(0f, 1f)
                    avg = avg * 0.85f + bass[k] * 0.15f
                }
                MusicFeatures(level, bass, mid, high, beat).also { synchronized(cache) { cache[key] = it } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { ex.release() }
            }
        }
    }

    fun at(ms: Long, a: FloatArray): Float {
        if (a.isEmpty()) return 0f
        val i = (ms / BIN_MS).toInt().coerceIn(0, a.size - 1)
        return a[i]
    }
}
