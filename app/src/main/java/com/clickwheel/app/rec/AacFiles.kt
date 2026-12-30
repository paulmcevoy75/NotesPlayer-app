package com.clickwheel.app.rec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encodes 16-bit PCM to an AAC .m4a file as it arrives. */
class AacWriter(file: File, private val rate: Int, private val channels: Int, bitrate: Int) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var track = -1
    private var started = false
    private var frames = 0L
    private val info = MediaCodec.BufferInfo()

    init {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** How much has been written, in ms. */
    val writtenMs get() = frames * 1000 / rate

    fun write(pcm: ShortArray, n: Int) {
        var off = 0
        while (off < n) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx < 0) { drain(false); continue }
            val buf = codec.getInputBuffer(idx)!!
            buf.clear()
            val count = minOf((n - off), buf.capacity() / 2) / channels * channels
            buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, off, count)
            codec.queueInputBuffer(idx, 0, count * 2, frames * 1_000_000 / rate, 0)
            frames += count / channels
            off += count
            drain(false)
        }
    }

    fun finish() {
        try {
            var idx: Int
            do { idx = codec.dequeueInputBuffer(10_000); if (idx < 0) drain(false) } while (idx < 0)
            codec.queueInputBuffer(idx, 0, 0, frames * 1_000_000 / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } finally {
            runCatching { codec.stop() }; runCatching { codec.release() }
            runCatching { if (started) muxer.stop() }; runCatching { muxer.release() }
        }
    }

    private fun drain(toEnd: Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, if (toEnd) 10_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!toEnd || System.currentTimeMillis() > deadline) return
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true
                }
                idx >= 0 -> {
                    val out = codec.getOutputBuffer(idx)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) {
                        out.position(info.offset); out.limit(info.offset + info.size)
                        muxer.writeSampleData(track, out, info)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }
}

object AacCut {
    /** Copies [fromMs, toMs) of an .m4a into a new file, without re-encoding (every AAC frame stands alone). */
    fun cut(src: File, dst: File, fromMs: Long, toMs: Long) {
        val ex = MediaExtractor()
        val mux = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            ex.setDataSource(src.absolutePath)
            val ti = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ex.selectTrack(ti)
            val t = mux.addTrack(ex.getTrackFormat(ti))
            mux.start(); started = true
            val startUs = fromMs * 1000; val endUs = toMs * 1000
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buf = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            var first = -1L
            while (true) {
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val ts = ex.sampleTime
                if (ts >= endUs) break
                if (ts >= startUs || first < 0) {
                    if (first < 0) first = ts
                    info.set(0, n, ts - first, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    mux.writeSampleData(t, buf, info)
                }
                ex.advance()
            }
        } finally {
            runCatching { if (started) mux.stop() }; runCatching { mux.release() }; runCatching { ex.release() }
        }
    }
}
