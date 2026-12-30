package com.clickwheel.app.meta

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import com.clickwheel.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.sqrt

/** Decodes the first two minutes of a file with Android's MediaCodec and fingerprints it. */
class AudioFingerprinter(private val context: Context) : FingerprintSource {

    private class Pcm(var data: ShortArray, var size: Int, var rate: Int)

    override suspend fun fingerprint(track: Track, trimSilence: Boolean): AudioPrint? = withContext(Dispatchers.Default) {
        val pcm = decode(track, maxSeconds = if (trimSilence) 180 else 125) ?: return@withContext null
        val rate = pcm.rate
        val start = if (trimSilence) firstSound(pcm.data, pcm.size, rate) else 0
        val end = min(pcm.size, start + 120 * rate)
        if (end - start < 10 * rate) return@withContext null
        val raw = Chromaprint.fingerprint(pcm.data.copyOfRange(start, end), rate)
        if (raw.isEmpty()) return@withContext null
        val totalSec = (track.durationMs / 1000).toInt().takeIf { it > 0 } ?: (pcm.size / rate)
        AudioPrint(Chromaprint.encode(raw), (totalSec - start / rate).coerceAtLeast(1))
    }

    override suspend fun fingerprintAt(track: Track, skipSeconds: Int): AudioPrint? = withContext(Dispatchers.Default) {
        val pcm = decode(track, maxSeconds = skipSeconds + 125) ?: return@withContext null
        val rate = pcm.rate
        val start = skipSeconds * rate
        val end = min(pcm.size, start + 120 * rate)
        if (end - start < 15 * rate) return@withContext null
        val raw = Chromaprint.fingerprint(pcm.data.copyOfRange(start, end), rate)
        if (raw.isEmpty()) return@withContext null
        val totalSec = (track.durationMs / 1000).toInt().takeIf { it > 0 } ?: (pcm.size / rate)
        AudioPrint(Chromaprint.encode(raw), (totalSec - skipSeconds).coerceAtLeast(1))
    }

    /** Index of the first 50 ms window louder than about -40 dBFS. */
    private fun firstSound(s: ShortArray, size: Int, rate: Int): Int {
        val win = rate / 20
        var i = 0
        while (i + win < size) {
            var acc = 0.0
            for (k in i until i + win) acc += s[k].toDouble() * s[k]
            if (sqrt(acc / win) > 330) return i
            i += win
        }
        return 0
    }

    private fun decode(track: Track, maxSeconds: Int): Pcm? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, track.uri, null)
            val ti = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val fmt = ex.getTrackFormat(ti)
            ex.selectTrack(ti)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            val out = Pcm(ShortArray(rate * 30), 0, rate)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0
            var spins = 0
            // Some files make the decoder spin without producing sound; never spend more than ~25 s on one.
            val deadline = System.currentTimeMillis() + 25_000

            while (true) {
                if (System.currentTimeMillis() > deadline || ++spins > 200_000) break
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = c.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        isFloat = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        out.rate = rate
                    }
                    outIdx >= 0 -> {
                        idle = 0
                        val buf = c.getOutputBuffer(outIdx)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val ch = channels.coerceAtLeast(1)
                        if (isFloat) {
                            val fb = buf.asFloatBuffer()
                            val frames = fb.remaining() / ch
                            ensure(out, frames)
                            for (f in 0 until frames) {
                                var sum = 0f
                                for (k in 0 until ch) sum += fb.get()
                                out.data[out.size++] = (sum / ch * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                            }
                        } else {
                            val sb = buf.asShortBuffer()
                            val frames = sb.remaining() / ch
                            ensure(out, frames)
                            for (f in 0 until frames) {
                                var sum = 0
                                for (k in 0 until ch) sum += sb.get()
                                out.data[out.size++] = (sum / ch).toShort() // same integer down-mix as Chromaprint
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        if (out.size >= maxSeconds * rate) break
                    }
                    else -> if (++idle > 300) break // decoder stalled
                }
            }
            return if (out.size > 0) out else null
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }

    private fun ensure(p: Pcm, extra: Int) {
        if (p.size + extra <= p.data.size) return
        p.data = p.data.copyOf(maxOf(p.data.size * 2, p.size + extra))
    }
}
