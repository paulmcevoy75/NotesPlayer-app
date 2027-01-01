package com.clickwheel.app.meta

import com.clickwheel.app.model.arr
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.s
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Thin MusicBrainz web-service client with a 30-day on-disk cache. */
class MusicBrainz(private val http: Http, private val cacheDir: File) {
    private val base = "https://musicbrainz.org/ws/2/"
    private val memo = ConcurrentHashMap<String, JSONObject>()
    private val maxAgeMs = 30L * 24 * 3600 * 1000

    init { cacheDir.mkdirs() }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private suspend fun get(path: String, params: Map<String, String>): JSONObject? {
        val b = (base + path).toHttpUrl().newBuilder()
        params.forEach { (k, v) -> b.addQueryParameter(k, v) }
        b.addQueryParameter("fmt", "json")
        val url = b.build().toString()
        memo[url]?.let { return it }
        val file = File(cacheDir, sha1(url) + ".json")
        val cached = withContext(Dispatchers.IO) {
            if (file.exists() && System.currentTimeMillis() - file.lastModified() < maxAgeMs)
                runCatching { JSONObject(file.readText()) }.getOrNull() else null
        }
        if (cached != null) { memo[url] = cached; return cached }
        val fresh = http.json(url) ?: return null
        withContext(Dispatchers.IO) { runCatching { file.writeText(fresh.toString()) } }
        if (memo.size > 400) memo.clear()
        memo[url] = fresh
        return fresh
    }

    /** Forget every saved answer (Rebuild from Zero), so earlier lookups can't steer the new ones. */
    fun clearCache() { memo.clear(); cacheDir.listFiles()?.forEach { it.delete() } }

    /** A search that got no answer is an error, not "nothing found": the caller tries again another time. */
    private suspend fun search(path: String, query: String, limit: Int): JSONObject =
        get(path, mapOf("query" to query, "limit" to "$limit")) ?: throw java.io.IOException("MusicBrainz didn't answer")

    suspend fun searchArtists(query: String, limit: Int = 5): List<JSONObject> =
        search("artist", query, limit).arr("artists")?.objects().orEmpty()

    suspend fun searchReleases(query: String, limit: Int = 25): List<JSONObject> =
        search("release", query, limit).arr("releases")?.objects().orEmpty()

    suspend fun searchRecordings(query: String, limit: Int = 25): List<JSONObject> =
        search("recording", query, limit).arr("recordings")?.objects().orEmpty()

    /** Tracklist with durations; cheap enough to fetch for several candidates. */
    suspend fun releaseBasic(id: String): JSONObject? =
        get("release/$id", mapOf("inc" to "recordings+artist-credits+release-groups"))

    /** Everything: per-track musicians and instruments, studios and dates, composers, labels. */
    suspend fun releaseFull(id: String): JSONObject? =
        get(
            "release/$id", mapOf(
                "inc" to "recordings+artist-credits+labels+release-groups+genres+artist-rels+" +
                    "recording-level-rels+work-rels+work-level-rels+place-rels+area-rels+url-rels"
            )
        ) ?: get("release/$id", mapOf("inc" to "recordings+artist-credits+labels+release-groups+artist-rels+recording-level-rels"))
        ?: releaseBasic(id)

    /** A recording and every release it appears on (with release groups and track counts). */
    suspend fun recording(id: String): JSONObject? =
        get("recording/$id", mapOf("inc" to "releases+release-groups+media+artist-credits"))

    /** One recording with its musicians, studio and composers. */
    suspend fun recordingFull(id: String): JSONObject? =
        get("recording/$id", mapOf("inc" to "artist-credits+artist-rels+place-rels+area-rels+work-rels+work-level-rels"))

    suspend fun releaseGroup(id: String): JSONObject? = get("release-group/$id", mapOf("inc" to "url-rels+genres"))
    suspend fun artist(id: String): JSONObject? = get("artist/$id", mapOf("inc" to "url-rels"))
    suspend fun work(id: String): JSONObject? = get("work/$id", mapOf("inc" to "url-rels+artist-rels"))

    companion object {
        /** "Django Reinhardt & Stéphane Grappelli" from an artist-credit list */
        fun credit(ac: org.json.JSONArray): String = ac.objects().joinToString("") {
            it.s("name").ifBlank { it.obj("artist")?.s("name").orEmpty() } + it.s("joinphrase")
        }.trim()

        /** Quote a phrase for Lucene. */
        fun q(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        /** Fuzzy terms: "jaco pastorious" -> "jaco~ pastorious~" (tolerates misspellings). */
        fun fuzzy(s: String): String =
            Text.norm(s).split(' ').filter { it.isNotEmpty() }
                .joinToString(" ") { if (it.length >= 4) "$it~" else it }
    }
}
