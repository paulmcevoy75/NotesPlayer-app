package com.clickwheel.app.meta

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Response
import kotlin.coroutines.resume
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * HTTP with per-site politeness. MusicBrainz allows ~1 request/second per client,
 * so every call to it is serialised and spaced out; 503s are retried with backoff.
 */
class Http(private val userAgent: String) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // A whole request never takes more than this, even if the server trickles data.
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private val gates = ConcurrentHashMap<String, Mutex>()
    private val lastCall = ConcurrentHashMap<String, Long>()

    private fun gate(host: String): Pair<String, Long> = when {
        host.endsWith("musicbrainz.org") -> "mb" to 1100L
        host.endsWith("coverartarchive.org") -> "caa" to 250L
        host.endsWith("wikipedia.org") -> "wp" to 120L
        host.endsWith("wikidata.org") -> "wd" to 120L
        host.endsWith("acoustid.org") -> "aid" to 350L // AcoustID allows 3 requests/second
        host.endsWith("discogs.com") -> "dg" to 1200L // Discogs allows 60/minute with a token
        else -> host to 0L
    }

    private suspend fun fetch(url: String, accept: String, form: Map<String, String>? = null, keepErrorBody: Boolean = false): Pair<Int, ByteArray?> {
        val host = url.toHttpUrlOrNull()?.host ?: return -2 to null
        val (key, interval) = gate(host)
        val mutex = gates.getOrPut(key) { Mutex() }
        return mutex.withLock {
            val wait = (lastCall[key] ?: 0L) + interval - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            // MusicBrainz counts from the start of each request, so a slow answer isn't followed by another wait
            if (key == "mb") lastCall[key] = System.currentTimeMillis()
            try {
                val b = Request.Builder().url(url)
                    .header("User-Agent", userAgent)
                    .header("Accept", accept)
                    .header("Accept-Language", "en-US,en;q=0.8")
                if (form != null) {
                    val fb = FormBody.Builder()
                    form.forEach { (k, v) -> fb.add(k, v) }
                    b.post(fb.build())
                }
                // Enqueued rather than executed, so Stop (or a timeout) cancels the request immediately.
                val call = client.newCall(b.build())
                suspendCancellableCoroutine<Pair<Int, ByteArray?>> { cont ->
                    cont.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resume(-1 to null) }
                        override fun onResponse(call: Call, response: Response) {
                            val out = try {
                                response.use { r -> r.code to (if (r.isSuccessful || keepErrorBody) r.body?.bytes() else null) }
                            } catch (e: IOException) { -1 to null }
                            if (cont.isActive) cont.resume(out)
                        }
                    })
                }
            } catch (e: IOException) {
                -1 to null
            } finally {
                if (key != "mb") lastCall[key] = System.currentTimeMillis()
            }
        }
    }

    /** [tries]: how often to ask again when the site is busy. */
    suspend fun bytes(url: String, accept: String = "*/*", tries: Int = 8): ByteArray? = withContext(Dispatchers.IO) {
        var busy = 0
        var failed = 0
        while (true) {
            val (code, body) = fetch(url, accept)
            when {
                code in 200..299 -> return@withContext body
                // "too busy" comes back at once and usually clears within a few tries
                code == 503 || code == 429 -> { if (++busy >= tries) return@withContext null; delay(minOf(1000L * busy, 3000L)) }
                code == -1 -> { if (++failed >= minOf(3, tries)) return@withContext null; delay(1500L * failed) }
                else -> return@withContext null
            }
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** One GET, once: status (-1: no answer) and text, which is kept for errors too. */
    suspend fun get(url: String): Pair<Int, String?> = withContext(Dispatchers.IO) {
        val (code, body) = fetch(url, "application/json", keepErrorBody = true)
        code to body?.toString(Charsets.UTF_8)
    }

    /** POST a form; returns (status, body) and keeps the body of 4xx replies so callers can read API errors. */
    suspend fun postForm(url: String, form: Map<String, String>): Pair<Int, String?> = withContext(Dispatchers.IO) {
        var attempt = 0
        while (attempt < 4) {
            val (code, body) = fetch(url, "application/json", form, keepErrorBody = true)
            if (code == 503 || code == 429 || code == -1) { delay(1500L * (attempt + 1)); attempt++; continue }
            return@withContext code to body?.toString(Charsets.UTF_8)
        }
        -1 to null
    }

    suspend fun string(url: String, tries: Int = 8): String? = bytes(url, "application/json", tries)?.toString(Charsets.UTF_8)

    suspend fun json(url: String, tries: Int = 8): JSONObject? = string(url, tries)?.let { runCatching { JSONObject(it) }.getOrNull() }
}
