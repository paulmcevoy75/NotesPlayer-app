package com.clickwheel.app.rec

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile

/**
 * Turns recorded speech into text with the phone's own speech recognizer, on the phone (no internet needed
 * once the language is downloaded). Needs Android 13 or later, which lets the recognizer read from a file
 * instead of the microphone.
 */
class Transcriber(private val context: Context, private val language: () -> String = { "" }) {
    sealed class Outcome {
        class Text(val text: String) : Outcome()
        class Failed(val why: String) : Outcome()
    }

    val supported get() = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(context)

    /** Transcribes [fromMs, toMs) of a raw 16 kHz mono 16-bit PCM file. */
    suspend fun transcribe(pcm: File, fromMs: Long, toMs: Long): Outcome {
        if (Build.VERSION.SDK_INT < 33) return Outcome.Failed("transcribing needs Android 13 or later")
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return Outcome.Failed("this phone has no speech recognizer")
        val lenMs = (toMs - fromMs).coerceAtLeast(0)
        if (lenMs < 500) return Outcome.Failed("too short")
        val pipe = ParcelFileDescriptor.createPipe()
        val done = CompletableDeferred<Outcome>()
        val parts = ArrayList<String>()

        val sr = withContext(Dispatchers.Main) {
            val r = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                // Settings › Language (otherwise the phone's own); each language needs its offline speech pack
                language().takeIf { it.isNotBlank() }?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Analysis.RATE)
                // keep listening through pauses until the audio runs out
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            }
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onSegmentResults(segmentResults: Bundle) { best(segmentResults)?.let { parts += it } }
                override fun onEndOfSegmentedSession() { done.complete(Outcome.Text(parts.joinToString(" "))) }
                override fun onResults(results: Bundle?) {
                    results?.let { best(it) }?.let { parts += it }
                    done.complete(Outcome.Text(parts.joinToString(" ")))
                }
                override fun onError(error: Int) {
                    if (parts.isNotEmpty() && error in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        done.complete(Outcome.Text(parts.joinToString(" "))); return
                    }
                    val why = when (error) {
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                            runCatching { r.triggerModelDownload(intent) }
                            "the offline speech language isn't on the phone yet – downloading it; try again later"
                        }
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no words recognised"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "needs the offline speech pack (Settings › speech recognition)"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "needs microphone permission"
                        else -> "speech recognizer error $error"
                    }
                    done.complete(Outcome.Failed(why))
                }
            })
            r.startListening(intent)
            r
        }

        // Feed the audio in, a little faster than real time
        val feeder = Thread {
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    RandomAccessFile(pcm, "r").use { f ->
                        val bytesPerMs = Analysis.RATE * 2 / 1000
                        var pos = fromMs * bytesPerMs
                        val end = minOf(f.length(), toMs * bytesPerMs)
                        f.seek(pos)
                        val chunk = ByteArray(Analysis.RATE / 5 * 2) // 200 ms
                        while (pos < end && !done.isCompleted) {
                            val n = f.read(chunk, 0, minOf(chunk.size.toLong(), end - pos).toInt())
                            if (n <= 0) break
                            out.write(chunk, 0, n)
                            pos += n
                            Thread.sleep(80) // 200 ms of sound every 80 ms: 2.5× real time
                        }
                        // a little silence so the last word is finished
                        val quiet = ByteArray(Analysis.RATE * 2)
                        if (!done.isCompleted) out.write(quiet)
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        val result = withTimeoutOrNull(lenMs / 2 + 30_000) { done.await() } ?: Outcome.Text(parts.joinToString(" "))
        feeder.interrupt()
        withContext(Dispatchers.Main) { runCatching { sr.stopListening() }; runCatching { sr.destroy() } }
        runCatching { pipe[0].close() }
        return if (result is Outcome.Text && result.text.isBlank()) Outcome.Failed("no words recognised") else result
    }

    private fun best(b: Bundle): String? = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
}
