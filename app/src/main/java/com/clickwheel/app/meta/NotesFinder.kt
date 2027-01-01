package com.clickwheel.app.meta

import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.TrackInfo
import com.clickwheel.app.model.albumInfoFromJson
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import com.clickwheel.app.model.strings
import com.clickwheel.app.model.toJson
import com.clickwheel.app.model.trackInfoFromJson
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** One of the album's files, for its liner notes. [key] stays the same when Android renumbers its files. */
data class NoteFile(val key: String, val title: String, val ms: Long)

/**
 * What was found online about an album (or one loose song, when [album] only holds the artist's story). Only for
 * reading: nothing in here ever changes a name, a tag or the order of the songs.
 */
data class OnlineNotes(
    val album: AlbumInfo?, val tracks: Map<String, TrackInfo> = emptyMap(),
    /** The files the album had when this was looked up. */
    val files: Set<String> = emptySet(), val at: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().put("album", album?.toJson()).put("at", at)
        .put("files", JSONArray(files.toList()))
        .put("tracks", JSONObject().also { o -> tracks.forEach { (k, t) -> o.put(k, t.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject) = OnlineNotes(
            o.obj("album")?.let { albumInfoFromJson(it) },
            o.obj("tracks")?.let { t -> t.keys().asSequence().toList().associateWith { trackInfoFromJson(t.getJSONObject(it)) } }.orEmpty(),
            o.arr("files").strings().toSet(), o.optLong("at"),
        )
    }
}

/**
 * Liner notes for music that already has its names: finds the release those names belong to on MusicBrainz (who
 * plays, where and when), then the stories on Wikipedia. Nothing is shown unless the artist agrees.
 */
class NotesFinder(private val mb: MusicBrainz, private val enricher: Enricher) {

    private fun found(p: AlbumLookup.Pick, artist: String, files: Int): Boolean =
        if (artist.isBlank()) AlbumLookup.sure(p, files)
        else sameArtist(p.release.artist, artist) && (AlbumLookup.sure(p, files) || p.nameScore >= 0.9)

    /**
     * An album's notes; [artist] is blank for a compilation. [show] gets each stage as it's ready. Null when it isn't
     * known online; IOException when there was no answer.
     */
    suspend fun album(title: String, artist: String, files: List<NoteFile>, show: (OnlineNotes) -> Unit = {}): OnlineNotes? {
        val ins = files.mapIndexed { i, f -> AlbumLookup.FileIn(i.toLong(), f.title, f.ms) }
        val name = "$artist $title".trim()
        val rel = direct(title, artist, name, ins) ?: withTimeoutOrNull(30_000) { AlbumLookup.find(name, ins, by = artist.ifBlank { null },
            search = { kind, q ->
                if (kind == "release") mb.searchReleases(q, 15).map { MbParse.release(it) }
                else MbParse.releasesOfRecordings(mb.searchRecordings(q, 10))
            },
            fetch = { r -> MbParse.release(mb.releaseBasic(r.id) ?: throw IOException("MusicBrainz didn't answer"), r.artist) },
        ).firstOrNull { found(it, artist, files.size) }?.let { mb.releaseFull(it.release.id) ?: throw IOException("MusicBrainz didn't answer") } }
            // not a known album: the artist's story is still worth having
            ?: return artist.ifBlank { null }?.let { enricher.artistOnly(it) }?.let { OnlineNotes(it, files = files.map { f -> f.key }.toSet()) }

        show(notes(rel, ins, files, deep = false))
        val out = notes(rel, ins, files, deep = true)
        // The musicians are often written down for one edition of an album only: look at two others.
        val group = rel.obj("release-group")?.s("id").orEmpty()
        if (out.tracks.values.any { it.performers.isNotEmpty() } || group.isBlank()) return out
        show(out)
        val others = runCatching { mb.searchReleases("rgid:$group", 25) }.getOrDefault(emptyList()).map { MbParse.release(it) }
            .filter { it.id != rel.s("id") && it.trackCount >= out.tracks.size }
            .sortedBy { kotlin.math.abs(it.trackCount - files.size) }.take(2)
        for (o in others) {
            val n = notes(mb.releaseFull(o.id) ?: continue, ins, files, deep = false)
            if (n.tracks.size * 10 >= out.tracks.size * 8 && n.tracks.values.any { it.performers.isNotEmpty() }) return out.copy(tracks = out.tracks + n.tracks)
        }
        return out
    }

    /** The album asked for by its exact name and artist: two requests when that settles it. */
    private suspend fun direct(title: String, artist: String, name: String, ins: List<AlbumLookup.FileIn>): JSONObject? {
        val t = AlbumLookup.words(title).joinToString(" ")
        val a = AlbumLookup.words(artist).joinToString(" ")
        if (t.isBlank() || a.isBlank()) return null
        val hits = mb.searchReleases("release:\"$t\" AND artist:($a)", 25).map { MbParse.release(it) }.filter { sameArtist(it.artist, artist) }
        for (r in AlbumLookup.shortlist(name, ins.size, hits, 2)) {
            val full = mb.releaseFull(r.id) ?: throw IOException("MusicBrainz didn't answer")
            if (AlbumLookup.rank(name, ins, listOf(MbParse.release(full, r.artist))).firstOrNull()?.let { found(it, artist, ins.size) } == true) return full
        }
        return null
    }

    private suspend fun notes(rel: JSONObject, ins: List<AlbumLookup.FileIn>, files: List<NoteFile>, deep: Boolean): OnlineNotes {
        val info = enricher.album(rel, deep)
        val (_, map) = AlbumLookup.match(ins, MbParse.release(rel))
        val tracks = HashMap<String, TrackInfo>()
        for ((i, t) in map) {
            val f = files[i.toInt()]
            val (medium, track) = locate(rel, t) ?: continue
            val all = enricher.track(0, rel, medium, track, 1.0, info, lookupSongWiki = false, deep = false)
            // much longer or shorter: another performance, so who plays on it isn't known
            tracks[f.key] = if (sameTake(f.ms, t.ms, 15_000)) all else all.copy(performers = emptyList(), otherCredits = emptyList(), recordingNotes = emptyList())
        }
        return OnlineNotes(info, tracks, files.map { it.key }.toSet())
    }

    /** The release's own entry for a matched song. (Vinyl numbers its songs "A1", so by its place in the list.) */
    private fun locate(rel: JSONObject, t: AlbumLookup.RelTrack): Pair<JSONObject, JSONObject>? {
        rel.arr("media").objects().forEachIndexed { i, m ->
            if (m.optInt("position", i + 1) != t.disc) return@forEachIndexed
            m.arr("tracks").objects().forEachIndexed { j, o ->
                if ((o.optString("number").toIntOrNull() ?: o.optInt("position", j + 1)) == t.no) return m to o
            }
        }
        return null
    }

    /**
     * One song that isn't on a known album: its recording (only when the length agrees, so a live version doesn't get
     * the studio's musicians), and the song's and the artist's stories.
     */
    suspend fun song(title: String, artist: String, f: NoteFile): OnlineNotes? {
        val t = AlbumLookup.words(AlbumLookup.bare(title)).joinToString(" ")
        val a = AlbumLookup.words(artist).joinToString(" ")
        if (t.isBlank() || a.isBlank()) return null
        val rec = mb.searchRecordings("recording:($t) AND artist:($a)", 25).map { it to MbParse.song(it) }
            .filter { (_, c) -> sameArtist(c.artist, artist) && f.ms > 0 && c.ms > 0 && sameTake(f.ms, c.ms, 3_000) &&
                Text.similarity(AlbumLookup.bare(c.title), AlbumLookup.bare(title)) >= 0.85 }
            .minByOrNull { (_, c) -> kotlin.math.abs(c.ms - f.ms) }?.first
        val full = rec?.let { mb.recordingFull(it.s("id")) }
        val info = enricher.song(full ?: JSONObject(), title, artist)
        val page = enricher.songWiki(AlbumLookup.bare(title), artist)
        val track = info.copy(wikiTitle = page?.title, wikiSummary = page?.summary, wikiUrl = page?.url)
        val who = enricher.artistOnly(artist)
        if (who == null && page == null && info.performers.isEmpty() && info.writers.isEmpty() && info.recordingNotes.isEmpty() && info.otherCredits.isEmpty()) return null
        return OnlineNotes(who, mapOf(f.key to track), setOf(f.key))
    }

    companion object {
        private fun sameTake(a: Long, b: Long, within: Long) = a <= 0 || b <= 0 || kotlin.math.abs(a - b) <= within

        /** "Adam Rogers" and "Adam Rogers Quintet", "Sviatoslav Richter" and "Prokofiev; Sviatoslav Richter". */
        fun sameArtist(a: String, b: String): Boolean {
            val x = " " + Text.norm(a).removePrefix("the ") + " "
            val y = " " + Text.norm(b).removePrefix("the ") + " "
            if (x.isBlank() || y.isBlank()) return false
            return x in y || y in x || splitNames(a).any { n -> n.length >= 3 && splitNames(b).any { it == n } }
        }
        private fun splitNames(s: String) = s.split(Regex("(?i)\\s*(?:&|,|;|/|\\band\\b|\\bwith\\b|\\bfeat\\.?|\\bft\\.?|\\bfeaturing\\b)\\s*")).map { Text.norm(it) }
    }
}
