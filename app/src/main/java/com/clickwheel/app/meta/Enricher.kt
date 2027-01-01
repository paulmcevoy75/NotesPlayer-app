package com.clickwheel.app.meta

import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.Credit
import com.clickwheel.app.model.TrackInfo
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import com.clickwheel.app.model.strings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Builds AlbumInfo / TrackInfo from a full MusicBrainz release plus Wikipedia. */
class Enricher(private val mb: MusicBrainz, private val wiki: Wikipedia, private val discogs: Discogs? = null) {

    private class Box<T>(val v: T)
    private val albumMemo = ConcurrentHashMap<String, AlbumInfo>()
    private val artistWikiMemo = ConcurrentHashMap<String, Box<WikiPage?>>()
    private val songWikiMemo = ConcurrentHashMap<String, Box<WikiPage?>>()

    private val performerTypes = setOf(
        "instrument", "vocal", "performer", "performing orchestra", "conductor", "chorus master",
        "concertmaster", "vocal supporting musician", "instrument supporting musician"
    )
    private val writerTypes = setOf("composer", "lyricist", "writer", "librettist", "arranger", "orchestrator")
    private val qualifierAttrs = setOf("additional", "guest", "solo", "minor", "co")

    private val months = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )

    fun prettyDate(d: String): String {
        val p = d.split('-')
        val y = p.getOrNull(0) ?: return d
        val m = p.getOrNull(1)?.toIntOrNull()
        val day = p.getOrNull(2)?.toIntOrNull()
        return when {
            m != null && m in 1..12 && day != null -> "${months[m - 1]} $day, $y"
            m != null && m in 1..12 -> "${months[m - 1]} $y"
            else -> y
        }
    }

    private fun dateRange(r: JSONObject): String {
        val b = r.s("begin")
        val e = r.s("end")
        return when {
            b.isBlank() && e.isBlank() -> ""
            e.isBlank() || e == b -> " (${prettyDate(b)})"
            b.isBlank() -> " (until ${prettyDate(e)})"
            else -> " (${prettyDate(b)} – ${prettyDate(e)})"
        }
    }

    fun creditPhrase(ac: JSONArray): String =
        ac.objects().joinToString("") { it.s("name").ifBlank { it.obj("artist")?.s("name").orEmpty() } + it.s("joinphrase") }

    private fun role(r: JSONObject): String {
        val type = r.s("type")
        val attrs = r.arr("attributes").strings()
        val main = attrs.filterNot { it in qualifierAttrs }
        val base = when (type) {
            "instrument", "instrument supporting musician" -> main.joinToString(", ").ifBlank { "instruments" }
            "vocal", "vocal supporting musician" -> main.joinToString(", ").ifBlank { "vocals" }
            "performer" -> main.joinToString(", ").ifBlank { "performer" }
            "performing orchestra" -> "orchestra"
            else -> type
        }
        val q = attrs.filter { it in setOf("guest", "solo", "additional") }
        return if (q.isEmpty()) base else "$base (${q.joinToString(", ")})"
    }

    private data class Parsed(
        val performers: List<Credit>,
        val writers: List<Credit>,
        val others: List<Credit>,
        val notes: List<String>,
        val works: List<JSONObject>,
    )

    private fun mergeCredits(list: List<Credit>): List<Credit> =
        list.groupBy { it.name }.map { (name, cs) -> Credit(name, cs.map { it.role }.distinct().joinToString(", ")) }

    private fun parseRelations(rels: List<JSONObject>): Parsed {
        val perf = ArrayList<Credit>()
        val writers = ArrayList<Credit>()
        val others = ArrayList<Credit>()
        val notes = ArrayList<String>()
        val works = ArrayList<JSONObject>()
        for (r in rels) {
            val type = r.s("type")
            when (r.s("target-type")) {
                "artist" -> {
                    val name = r.s("target-credit").ifBlank { r.obj("artist")?.s("name").orEmpty() }
                    if (name.isBlank()) continue
                    when (type) {
                        in performerTypes -> perf += Credit(name, role(r))
                        in writerTypes -> writers += Credit(name, type)
                        else -> others += Credit(name, type)
                    }
                }
                "place" -> {
                    val place = r.obj("place") ?: continue
                    val area = place.obj("area")?.s("name").orEmpty()
                    val loc = place.s("name") + if (area.isNotBlank()) ", $area" else ""
                    notes += type.replaceFirstChar { it.uppercase() } + " " + loc + dateRange(r)
                }
                "area" -> {
                    val area = r.obj("area")?.s("name").orEmpty()
                    if (area.isNotBlank()) notes += type.replaceFirstChar { it.uppercase() } + " " + area + dateRange(r)
                }
                "work" -> if (type == "performance") r.obj("work")?.let { works += it }
            }
        }
        return Parsed(mergeCredits(perf), mergeCredits(writers), mergeCredits(others), notes.distinct(), works)
    }

    private fun yearOf(rel: JSONObject): String {
        val d = rel.s("date").ifBlank { rel.obj("release-group")?.s("first-release-date").orEmpty() }
        return d.take(4)
    }

    /**
     * @param deep false = only what's in the release itself (no Wikipedia / release-group lookups), so identifying
     *   stays quick; the liner notes fill in the rest when they're first opened.
     */
    suspend fun album(rel: JSONObject, deep: Boolean = true): AlbumInfo {
        val id = rel.s("id")
        albumMemo[id]?.takeIf { deep.not() || (it.wikiChecked && it.wikiSummary != null) }?.let { return it }
        val rg = rel.obj("release-group")
        val rgId = rg?.s("id")?.ifBlank { null }
        val ac = rel.arr("artist-credit")
        val artist = creditPhrase(ac)
        val artistId = ac.objects().firstOrNull()?.obj("artist")?.s("id")?.ifBlank { null }
        val rgFull = if (deep) rgId?.let { mb.releaseGroup(it) } else null
        val origDate = rg?.s("first-release-date").orEmpty()
        val date = origDate.ifBlank { rel.s("date") }
        val label = rel.arr("label-info").objects().mapNotNull { it.obj("label")?.s("name") }.distinct().joinToString(", ")
        val format = rel.arr("media").objects().map { it.s("format") }.filter { it.isNotBlank() }.distinct().joinToString(" + ")
        val genres = (rel.arr("genres").objects() + rgFull?.arr("genres")?.objects().orEmpty())
            .sortedByDescending { it.optInt("count") }.map { it.s("name") }
            .distinct().take(4).map { g -> g.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } }
        val hasFront = rel.obj("cover-art-archive")?.optBoolean("front") == true
        val cover = when {
            hasFront -> "https://coverartarchive.org/release/$id/front-500"
            rgId != null -> "https://coverartarchive.org/release-group/$rgId/front-500"
            else -> null
        }
        val parsed = parseRelations(rel.arr("relations").objects())

        // Wikipedia: album article (via Wikidata link on the release group, else a careful search)
        val albumTitle = rg?.s("title")?.ifBlank { null } ?: rel.s("title")
        val wikiTitle = if (!deep) null else wiki.titleFromRelations(rgFull?.arr("relations")?.objects().orEmpty())
            ?: wiki.titleFromRelations(rel.arr("relations").objects())
            ?: runCatching { wiki.findAlbum(albumTitle, artist) }.getOrNull()
        val page = wikiTitle?.let { wiki.summary(it) }
        val details = wikiTitle?.let { runCatching { wiki.albumDetails(it) }.getOrNull() }

        val artistPage = artistId?.takeIf { deep }?.let { aid ->
            artistWikiMemo.getOrPut(aid) {
                val t = wiki.titleFromRelations(mb.artist(aid)?.arr("relations")?.objects().orEmpty())
                    ?: runCatching { wiki.findArtist(ac.objects().firstOrNull()?.obj("artist")?.s("name") ?: artist) }.getOrNull()
                Box(t?.let { wiki.summary(it) })
            }.v
        }

        val info = AlbumInfo(
            releaseId = id,
            releaseGroupId = rgId,
            title = rel.s("title"),
            artist = artist,
            artistId = artistId,
            date = date,
            label = label,
            country = rel.s("country"),
            format = format,
            genres = genres,
            coverUrl = cover,
            credits = parsed.performers + parsed.writers + parsed.others,
            wikiTitle = page?.title,
            wikiSummary = page?.summary,
            wikiUrl = page?.url,
            infobox = details?.first.orEmpty(),
            personnel = details?.second.orEmpty(),
            artistWikiTitle = artistPage?.title,
            artistWikiSummary = artistPage?.summary,
            artistWikiUrl = artistPage?.url,
            discTitles = discTitles(rel, rgFull),
            wikiChecked = deep,
        )
        albumMemo[id] = info
        return info
    }

    /** Box-set disc titles: MusicBrainz's medium titles, else the linked Discogs release's. */
    private suspend fun discTitles(rel: JSONObject, rgFull: JSONObject?): Map<Int, String> {
        val media = rel.arr("media").objects()
        val mbTitles = media.mapNotNull { m -> m.s("title").takeIf { it.isNotBlank() }?.let { m.optInt("position", 1) to it } }.toMap()
        val dg = discogs
        if (mbTitles.isNotEmpty() || media.size < 2 || dg == null) return mbTitles
        val id = dg.idFromRelations(rel.arr("relations").objects() + rgFull?.arr("relations")?.objects().orEmpty()) ?: return mbTitles
        return runCatching { dg.release(id)?.discTitles }.getOrNull().orEmpty()
    }

    /** A song's Wikipedia article, looked up when its notes are first opened. */
    suspend fun songWiki(title: String, artist: String): WikiPage? {
        val key = "q:" + Text.norm(title) + "|" + Text.norm(artist)
        songWikiMemo[key]?.v?.let { return it }
        return runCatching { wiki.findSong(title, artist) }.getOrNull()?.let { wiki.summary(it) }?.also { songWikiMemo[key] = Box(it) }
    }

    /** Who plays on one recording (its own MusicBrainz entry; empty when there's none), with no album. */
    fun song(rec: JSONObject, title: String, artist: String): TrackInfo {
        val p = parseRelations(rec.arr("relations").objects())
        val works = p.works.map { parseRelations(it.arr("relations").objects()) }
        return TrackInfo(0, "", rec.s("id"), title, artist, "", artist, 0, 0, 1, 1, "", "", 1.0,
            performers = p.performers, writers = mergeCredits(p.writers + works.flatMap { it.writers }),
            otherCredits = p.others, recordingNotes = p.notes)
    }

    /** Only the artist's story, for a song without a known album. */
    suspend fun artistOnly(artist: String): AlbumInfo? {
        val key = "n:" + Text.norm(artist)
        val p = artistWikiMemo[key]?.v ?: runCatching { wiki.findArtist(artist) }.getOrNull()?.let { wiki.summary(it) }?.also { artistWikiMemo[key] = Box(it) } ?: return null
        return AlbumInfo("", null, "", artist, null, "", "", "", "", emptyList(), null, emptyList(), null, null, null,
            emptyList(), emptyList(), p.title, p.summary, p.url)
    }

    /** Fill in an album's Wikipedia notes (album article, infobox, personnel, artist bio) after a quick identification. */
    suspend fun deepen(a: AlbumInfo): AlbumInfo {
        if (a.wikiChecked || a.releaseId.startsWith("discogs:")) return a
        val rel = mb.releaseFull(a.releaseId) ?: return a
        albumMemo.remove(a.releaseId)
        return album(rel, deep = true).copy(title = a.title, discTitles = a.discTitles.ifEmpty { album(rel, deep = true).discTitles })
    }

    /** Wikipedia summary for an album found somewhere other than MusicBrainz. */
    suspend fun albumWiki(title: String, artist: String): Triple<String?, String?, String?> {
        val t = runCatching { wiki.findAlbum(title, artist) }.getOrNull() ?: return Triple(null, null, null)
        val p = wiki.summary(t) ?: return Triple(null, null, null)
        return Triple(p.title, p.summary, p.url)
    }

    /** Find a track in a release by recording id or by (disc, position). Returns (medium, track). */
    fun locate(rel: JSONObject, recordingId: String?, disc: Int, position: Int): Pair<JSONObject, JSONObject>? {
        val media = rel.arr("media").objects()
        if (recordingId != null) {
            for (m in media) for (t in m.arr("tracks").objects()) {
                if (t.obj("recording")?.s("id") == recordingId) return m to t
            }
        }
        val m = media.firstOrNull { it.optInt("position", 1) == disc } ?: return null
        val t = m.arr("tracks").objects().firstOrNull { it.optInt("position") == position } ?: return null
        return m to t
    }

    suspend fun track(
        localId: Long,
        rel: JSONObject,
        medium: JSONObject,
        t: JSONObject,
        confidence: Double,
        album: AlbumInfo,
        lookupSongWiki: Boolean = true,
        /** false: don't look up works or Wikipedia per song (done later, when its notes are opened). */
        deep: Boolean = true,
        source: String = "",
    ): TrackInfo {
        val rec = t.obj("recording") ?: JSONObject()
        val parsed = parseRelations(rec.arr("relations").objects())
        val writers = ArrayList(parsed.writers)
        var workTitle: String? = null
        var songPage: WikiPage? = null
        for (w in parsed.works) {
            if (workTitle == null) workTitle = w.s("title")
            val wp = parseRelations(w.arr("relations").objects())
            writers += wp.writers
            if (songPage == null) {
                val wid = w.s("id")
                if (wid.isNotBlank() && deep) {
                    songPage = songWikiMemo.getOrPut("work:$wid") {
                        var title = wiki.titleFromRelations(w.arr("relations").objects())
                        if (title == null) title = wiki.titleFromRelations(mb.work(wid)?.arr("relations")?.objects().orEmpty())
                        Box(title?.let { wiki.summary(it) })
                    }.v
                }
            }
        }
        val title = t.s("title").ifBlank { rec.s("title") }
        val trackArtist = creditPhrase(t.arr("artist-credit")).ifBlank { creditPhrase(rec.arr("artist-credit")) }.ifBlank { album.artist }
        if (songPage == null && lookupSongWiki && deep) {
            val key = "q:" + Text.norm(title) + "|" + Text.norm(trackArtist)
            songPage = songWikiMemo.getOrPut(key) {
                Box(runCatching { wiki.findSong(title, trackArtist) }.getOrNull()?.let { wiki.summary(it) })
            }.v
        }
        val year = yearOf(rel)
        return TrackInfo(
            trackId = localId,
            releaseId = rel.s("id"),
            recordingId = rec.s("id"),
            title = title,
            artist = trackArtist,
            album = rel.s("title"),
            albumArtist = album.artist,
            trackNumber = t.optInt("position"),
            trackTotal = medium.optInt("track-count", medium.arr("tracks").length()),
            discNumber = medium.optInt("position", 1),
            discTotal = rel.arr("media").length().coerceAtLeast(1),
            year = album.date.take(4).ifBlank { year },
            genre = album.genres.firstOrNull().orEmpty(),
            confidence = confidence,
            performers = parsed.performers,
            writers = writers.groupBy { it.name }.map { (n, cs) -> Credit(n, cs.map { it.role }.distinct().joinToString(", ")) },
            otherCredits = parsed.others,
            recordingNotes = parsed.notes,
            workTitle = workTitle?.takeIf { !it.equals(title, ignoreCase = true) },
            wikiTitle = songPage?.title,
            wikiSummary = songPage?.summary,
            wikiUrl = songPage?.url,
            source = source,
        )
    }
}
