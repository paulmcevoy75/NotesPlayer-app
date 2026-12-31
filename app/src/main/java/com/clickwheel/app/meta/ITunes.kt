package com.clickwheel.app.meta

import com.clickwheel.app.model.arr
import com.clickwheel.app.model.objects
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException

/**
 * Apple's iTunes Search (free, no key): the first place albums and songs are looked up, because it nearly always
 * answers at once. Only names, order and lengths are used – never its covers or previews. Apple allows about 20
 * requests a minute: up to [PER_MINUTE] go out as fast as needed, after that they wait their turn.
 */
class ITunes(private val http: Http) {
    private val gate = Mutex()
    private val sent = ArrayDeque<Long>()
    @Volatile private var pausedUntil = 0L

    /** No answer is an error, not "nothing found"; then it's left alone for a minute (MusicBrainz takes over). */
    private suspend fun get(path: String, params: List<Pair<String, String>>): List<JSONObject> {
        if (System.currentTimeMillis() < pausedUntil) throw IOException("iTunes is busy")
        gate.withLock {
            while (sent.isNotEmpty() && System.currentTimeMillis() - sent.first() >= 60_000L) sent.removeFirst()
            if (sent.size >= PER_MINUTE) { delay(60_000L - (System.currentTimeMillis() - sent.first())); sent.removeFirst() }
            sent.addLast(System.currentTimeMillis())
        }
        val b = "https://itunes.apple.com/$path".toHttpUrl().newBuilder()
        params.forEach { (k, v) -> b.addQueryParameter(k, v) }
        val o = http.json(b.build().toString(), tries = 2)
        if (o == null) { pausedUntil = System.currentTimeMillis() + 60_000L; throw IOException("iTunes didn't answer") }
        return o.arr("results")?.objects().orEmpty()
    }

    /** Albums by name ([kind] "album"), or the albums that songs with that name are on ("song"). */
    suspend fun releases(kind: String, term: String): List<AlbumLookup.Release> =
        get("search", listOf("term" to term, "media" to "music", "entity" to kind, "limit" to if (kind == "album") "15" else "25"))
            .mapNotNull { release(it) }

    /** The same albums with their songs, all in one request. */
    suspend fun withTracks(rels: List<AlbumLookup.Release>): List<AlbumLookup.Release> {
        if (rels.isEmpty()) return emptyList()
        val all = get("lookup", listOf("id" to rels.joinToString(",") { it.id.removePrefix(PREFIX) }, "entity" to "song", "limit" to "200"))
        val songs = all.filter { it.optString("wrapperType") == "track" && it.optString("kind") == "song" }.groupBy { it.optLong("collectionId") }
        return rels.map { r ->
            r.copy(tracks = AlbumLookup.withoutSharedEnding(songs[r.id.removePrefix(PREFIX).toLong()].orEmpty().map { t ->
                val (title, artist) = AlbumLookup.splitGuest(t.optString("trackName"), t.optString("artistName"))
                AlbumLookup.RelTrack(t.optInt("discNumber", 1), t.optInt("trackNumber"), title, t.optLong("trackTimeMillis", 0L), artist)
            }.sortedWith(compareBy({ it.disc }, { it.no }))))
        }
    }

    /** Songs by name, with their lengths and the albums they're on. */
    suspend fun hits(term: String): List<AlbumLookup.Hit> =
        get("search", listOf("term" to term, "media" to "music", "entity" to "song", "limit" to "200"))
            .mapNotNull { o -> release(o)?.let { AlbumLookup.Hit(it, AlbumLookup.splitGuest(o.optString("trackName"), "").first, o.optLong("trackTimeMillis", 0L)) } }

    suspend fun songs(term: String): List<AlbumLookup.SongCand> =
        get("search", listOf("term" to term, "media" to "music", "entity" to "song", "limit" to "100"))
            .map { AlbumLookup.SongCand(AlbumLookup.splitGuest(it.optString("trackName"), "").first, it.optString("artistName"), it.optLong("trackTimeMillis", 0L)) }

    private fun release(o: JSONObject): AlbumLookup.Release? {
        val id = o.optLong("collectionId", 0L).takeIf { it > 0 } ?: return null
        val title = AlbumLookup.withoutEdition(o.optString("collectionName"))
        val artist = o.optString("collectionArtistName").ifBlank { o.optString("artistName") }
        // the explicit and the clean copy of an album are the same album
        return AlbumLookup.Release(PREFIX + id, title, artist, o.optString("releaseDate").take(4),
            groupId = Text.norm(artist) + "|" + Text.norm(title), trackCount = o.optInt("trackCount"))
    }

    companion object {
        const val PREFIX = "itunes:"
        const val PER_MINUTE = 18
    }
}
