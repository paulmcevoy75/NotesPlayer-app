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
import kotlin.math.abs
import kotlin.math.max

/**
 * The loudness of a song, every 50 ms (0..1), for drawing its waveform in Speed & Loop. Worked out once per song
 * by decoding the file (a few seconds), then kept while the app runs.
 */
object Waveform {
    const val BIN_MS = 50L
    private val cache = object : LinkedHashMap<String, FloatArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 6
    }

    fun cached(key: String): FloatArray? = synchronized(cache) { cache[key] }

    /**
     * Decodes [uri]; [partial] gets what's done so far now and then, so the picture fills in as it goes. It starts
     * at [nearMs] (where the song is playing, minus 20 s), so the part on screen shows within a second or so, then
     * goes back for the beginning.
     */
    suspend fun load(context: Context, key: String, uri: Uri, nearMs: Long = 0L, partial: (FloatArray) -> Unit = {}): FloatArray? = withContext(Dispatchers.Default) {
        cached(key)?.let { return@withContext it }
        try {
            val durUs = probeDurationUs(context, uri) ?: return@withContext null
            val bins = FloatArray(((durUs / 1000) / BIN_MS + 2).toInt().coerceIn(1, 200_000))
            val fromUs = ((nearMs - 20_000).coerceAtLeast(0)) * 1000
            // first from just before where you are to the end, then the start of the song up to there
            decode(context, uri, bins, fromUs, Long.MAX_VALUE, partial) ?: return@withContext null
            if (fromUs > 0) decode(context, uri, bins, 0, fromUs, partial)
            // scale so the loudest part of the song fills the height
            val top = bins.maxOrNull()?.takeIf { it > 0f } ?: 1f
            for (k in bins.indices) bins[k] = bins[k] / top
            synchronized(cache) { cache[key] = bins }
            bins
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun probeDurationUs(context: Context, uri: Uri): Long? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(context, uri, null)
            val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            runCatching { ex.getTrackFormat(ti).getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
        } catch (e: Exception) { null } finally { runCatching { ex.release() } }
    }

    /** Decodes [fromUs, toUs) of the song into [bins]; null if the file can't be read. */
    private suspend fun decode(context: Context, uri: Uri, bins: FloatArray, fromUs: Long, toUs: Long, partial: (FloatArray) -> Unit): Unit? =
        withContext(Dispatchers.Default) {
            val ex = MediaExtractor()
            var dec: MediaCodec? = null
            try {
                ex.setDataSource(context, uri, null)
                val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                    ?: return@withContext null
                ex.selectTrack(ti)
                if (fromUs > 0) ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val fmt = ex.getTrackFormat(ti)
                var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
                dec.configure(fmt, null, null, 0)
                dec.start()
                val info = MediaCodec.BufferInfo()
                var inDone = false
                var lastShown = fromUs / 1000
                while (true) {
                    ensureActive()
                    if (!inDone) {
                        val i = dec.dequeueInputBuffer(5_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                            if (n < 0 || ex.sampleTime >= toUs) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        rate = dec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (o >= 0) {
                        if (info.size > 0) {
                            val sb = dec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            sb.position(info.offset); sb.limit(info.offset + info.size)
                            val s = sb.asShortBuffer()
                            val frames = s.remaining() / ch
                            val t0 = info.presentationTimeUs / 1000
                            // every 4th frame is plenty for a picture
                            var f = 0
                            while (f < frames) {
                                val bin = ((t0 + f * 1000L / rate) / BIN_MS).toInt()
                                if (bin in bins.indices) bins[bin] = max(bins[bin], abs(s.get(f * ch).toInt()) / 32768f)
                                f += 4
                            }
                            // the first stretch shows almost at once, then every 15 s of song
                            if (t0 - lastShown > (if (lastShown == fromUs / 1000) 4_000 else 15_000)) { lastShown = t0; partial(scaled(bins)) }
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                Unit
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { ex.release() }
            }
        }

    /** A copy scaled to the loudest part found so far, for the picture while it fills in. */
    private fun scaled(bins: FloatArray): FloatArray {
        val top = bins.maxOrNull()?.takeIf { it > 0f } ?: 1f
        return FloatArray(bins.size) { bins[it] / top }
    }
}
