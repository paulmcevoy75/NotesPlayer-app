package com.clickwheel.app.meta

import com.clickwheel.app.model.Track
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import org.json.JSONObject

/** A Chromaprint fingerprint ready for AcoustID, plus the audio length it describes. */
data class AudioPrint(val encoded: String, val durationSec: Int)

/** Produces fingerprints from a file. The Android implementation decodes audio with MediaCodec. */
interface FingerprintSource {
    /** @param trimSilence skip quiet lead-in (common on YouTube rips) before fingerprinting. */
    suspend fun fingerprint(track: Track, trimSilence: Boolean): AudioPrint?

    /** Fingerprint starting [skipSeconds] in (past a spoken intro, applause, a long fade-in). Optional. */
    suspend fun fingerprintAt(track: Track, skipSeconds: Int): AudioPrint? = null
}

class AcoustIdKeyException(msg: String) : Exception(msg)

/** Client for api.acoustid.org. Needs a free application key from https://acoustid.org/new-application */
class AcoustId(private val http: Http, private val key: () -> String) {
    data class Rec(val id: String, val title: String, val artists: List<String>, val durationSec: Int?)
    data class Hit(val score: Double, val recordings: List<Rec>)

    val enabled: Boolean get() = key().isNotBlank()

    suspend fun lookup(print: AudioPrint): List<Hit> {
        val (code, body) = http.postForm(
            "https://api.acoustid.org/v2/lookup",
            mapOf(
                "client" to key(),
                "format" to "json",
                "duration" to print.durationSec.toString(),
                "fingerprint" to print.encoded,
                "meta" to "recordings",
            ),
        )
        val o = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList()
        if (o.s("status") != "ok") {
            val err = o.obj("error")
            // code 4 = invalid API key
            if (err?.optInt("code") == 4 || code == 401) throw AcoustIdKeyException("AcoustID rejected the key – check it in Settings")
            return emptyList()
        }
        return o.arr("results").objects().map { r ->
            Hit(
                r.optDouble("score", 0.0),
                r.arr("recordings").objects().mapNotNull { rec ->
                    val id = rec.s("id").ifBlank { return@mapNotNull null }
                    Rec(
                        id,
                        rec.s("title"),
                        rec.arr("artists").objects().map { it.s("name") }.filter { it.isNotBlank() },
                        if (rec.has("duration")) rec.optInt("duration") else null,
                    )
                },
            )
        }.filter { it.recordings.isNotEmpty() }.sortedByDescending { it.score }
    }
}
