package com.clickwheel.app.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The player's speed and pitch, done by [TimeStretch] instead of the player's built-in one (which breaks up
 * below about 60%). Speed 1 / pitch 1 passes the sound through untouched.
 */
@UnstableApi
class StretchProcessor : BaseAudioProcessor() {
    @Volatile private var speed = 1f
    @Volatile private var pitch = 1f
    private var ts: TimeStretch? = null
    private var shorts = ShortArray(0)

    fun setParams(s: Float, p: Float) { speed = s; pitch = p }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    private fun stretcher(): TimeStretch {
        val f = inputAudioFormat
        val cur = ts
        if (cur != null && cur.speed == speed && cur.pitch == pitch) return cur
        return TimeStretch(f.channelCount, f.sampleRate, speed, pitch).also { ts = it }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame
        if (frames == 0) return
        val t = stretcher()
        if (t.bypass) {
            // straight through
            val out = replaceOutputBuffer(inputBuffer.remaining())
            out.put(inputBuffer)
            out.flip()
            return
        }
        val count = frames * inputAudioFormat.channelCount
        if (shorts.size < count) shorts = ShortArray(count)
        inputBuffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts, 0, count)
        inputBuffer.position(inputBuffer.position() + count * 2)
        write(t.process(shorts, frames))
    }

    override fun onQueueEndOfStream() {
        ts?.takeIf { !it.bypass }?.let { write(it.drain()) }
    }

    private fun write(s: ShortArray) {
        if (s.isEmpty()) return
        val out = replaceOutputBuffer(s.size * 2)
        out.asShortBuffer().put(s)
        out.position(out.position() + s.size * 2)
        out.flip()
    }

    // a seek or a new speed/pitch starts afresh
    override fun onFlush() { ts = null }
    override fun onReset() { ts = null; speed = 1f; pitch = 1f }
}

/** Hands the player's speed/pitch to [StretchProcessor] and tells it how far into the song the sound is. */
@UnstableApi
class StretchChain : DefaultAudioSink.AudioProcessorChain {
    private val stretch = StretchProcessor()
    @Volatile private var speed = 1f

    override fun getAudioProcessors(): Array<AudioProcessor> = arrayOf(stretch)
    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        speed = playbackParameters.speed
        stretch.setParams(playbackParameters.speed, playbackParameters.pitch)
        return playbackParameters
    }
    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean) = false
    override fun getMediaDuration(playoutDuration: Long): Long = (playoutDuration * speed.toDouble()).toLong()
    override fun getSkippedOutputFrameCount() = 0L
}

/** The player's renderers, with the better slow-down. */
@UnstableApi
class StretchRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setAudioProcessorChain(StretchChain())
            .build()
}
