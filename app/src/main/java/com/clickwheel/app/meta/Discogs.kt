package com.clickwheel.app.meta

import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.Credit
import com.clickwheel.app.model.TrackInfo
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Discogs: strong on box sets, disc titles and per-track musicians. Release lookups need no account;
 * searching needs a free personal token (Settings › Discogs Token).
 */
class Discogs(private val http: Http, private val token: () -> String) {
    data class DTrackRow(val disc: Int, val position: Int, val title: String, val durationMs: Long?, val artist: String?, val credits: List<Credit>)
    data class Release(
        val id: Long, val title: String, val artist: String, val year: String, val label: String, val country: String,
        val format: String, val genres: List<String>, val cover: String?, val discTitles: Map<Int, String>,
        val tracks: List<DTrackRow>, val credits: List<Credit>, val discCount: Int,
    )

    val canSearch: Boolean get() = token().isNotBlank()
    private val memo = ConcurrentHashMap<Long, Release>()

    private fun strings(a: org.json.JSONArray) = (0 until a.length()).map { a.optString(it) }

    /** Discogs artist lists carry their own joiners: "Django Reinhardt", "&", "Stéphane Grappelli". */
    private fun joinArtists(list: List<JSONObject>): String = buildString {
        list.forEachIndexed { i, a ->
            append(cleanName(a.s("anv").ifBlank { a.s("name") }))
            val j = a.s("join").trim()
            if (i < list.size - 1) append(if (j.isBlank() || j == ",") ", " else " $j ")
        }
    }.trim()

    private fun cleanName(n: String) = n.replace(Regex("\\s*\\(\\d+\\)$"), "").trimEnd('*').trim()

    private fun duration(s: String): Long? {
        val p = s.trim().split(':').mapNotNull { it.toIntOrNull() }
        return when (p.size) { 2 -> (p[0] * 60L + p[1]) * 1000; 3 -> (p[0] * 3600L + p[1] * 60 + p[2]) * 1000; else -> null }
    }

    /** "1-03", "CD2-5", "2.7", "3" -> (disc, position). Vinyl sides ("A1") count as disc 1. */
    fun parsePosition(pos: String, runningIndex: Int): Pair<Int, Int> {
        val p = pos.trim().replace(Regex("(?i)^(cd|disc|disk|dvd)\\s*"), "")
        Regex("^(\\d+)\\s*[-.]\\s*(\\d+)").find(p)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        Regex("^(\\d+)$").find(p)?.let { return 1 to it.groupValues[1].toInt() }
        return 1 to runningIndex
    }

    private fun stripDiscPrefix(h: String) =
        h.replace(Regex("(?i)^\\s*(cd|disc|disk|volume|vol\\.?)\\s*\\d+\\s*[:.\\-–—]*\\s*"), "").trim().trim('"', '“', '”').trim()

    suspend fun release(id: Long): Release? {
        memo[id]?.let { return it }
        val o = http.json("https://api.discogs.com/releases/$id") ?: return null
        return parse(o)?.also { memo[id] = it }
    }

    fun parse(o: JSONObject): Release? {
        val id = o.optLong("id").takeIf { it > 0 } ?: return null
        val artist = joinArtists(o.arr("artists").objects())
        val releaseCredits = o.arr("extraartists").objects().map { Credit(cleanName(it.s("name")), it.s("role")) }
        val rows = ArrayList<DTrackRow>()
        val discTitles = HashMap<Int, String>()
        var heading: String? = null
        var running = 0
        val headingAt = HashMap<Int, String>() // first heading seen before each disc's first track
        for (t in o.arr("tracklist").objects()) {
            when (t.s("type_")) {
                "heading" -> heading = t.s("title").takeIf { it.isNotBlank() }
                "index" -> { // an "index track" groups sub-tracks
                    t.arr("sub_tracks").objects().forEach { st ->
                        running++
                        val (d, n) = parsePosition(st.s("position"), running)
                        if (d !in headingAt) (heading ?: t.s("title").takeIf { it.isNotBlank() })?.let { headingAt[d] = it }
                        rows += row(st, d, n)
                    }
                }
                else -> {
                    running++
                    val (d, n) = parsePosition(t.s("position"), running)
                    if (d !in headingAt && heading != null) headingAt[d] = heading!!
                    rows += row(t, d, n)
                }
            }
        }
        val discs = rows.map { it.disc }.distinct()
        // a heading counts as a disc title only if it differs from disc to disc
        if (discs.size > 1 && headingAt.values.distinct().size > 1) {
            headingAt.forEach { (d, h) -> stripDiscPrefix(h).takeIf { it.isNotBlank() }?.let { discTitles[d] = it } }
        }
        val formats = o.arr("formats").objects()
        val discCount = formats.sumOf { it.s("qty").toIntOrNull() ?: 0 }.takeIf { it > 0 } ?: discs.size
        return Release(
            id = id,
            title = o.s("title"),
            artist = artist,
            year = o.optInt("year").takeIf { it > 0 }?.toString().orEmpty(),
            label = o.arr("labels").objects().map { cleanName(it.s("name")) }.distinct().joinToString(", "),
            country = o.s("country"),
            format = formats.joinToString(" + ") { f -> listOf(f.s("qty").takeIf { it != "1" }, f.s("name")).filterNotNull().joinToString("×") },
            genres = (strings(o.arr("styles")) + strings(o.arr("genres"))).filter { it.isNotBlank() }.distinct().take(4),
            cover = o.arr("images").objects().firstOrNull { it.s("type") == "primary" }?.s("uri") ?: o.arr("images").objects().firstOrNull()?.s("uri"),
            discTitles = discTitles,
            tracks = rows,
            credits = releaseCredits,
            discCount = discCount,
        )
    }

    private fun row(t: JSONObject, d: Int, n: Int) = DTrackRow(
        disc = d,
        position = n,
        title = t.s("title"),
        durationMs = duration(t.s("duration")),
        artist = t.arr("artists").objects().takeIf { it.isNotEmpty() }?.let { joinArtists(it) },
        credits = t.arr("extraartists").objects().map { Credit(cleanName(it.s("name")), it.s("role").lowercase()) },
    )

    /** Release id from a MusicBrainz url-relation list, if it links to Discogs. */
    fun idFromRelations(rels: List<JSONObject>): Long? = rels
        .filter { it.s("target-type") == "url" && it.s("type") == "discogs" }
        .firstNotNullOfOrNull { Regex("discogs\\.com/release/(\\d+)").find(it.optJSONObject("url")?.s("resource").orEmpty())?.groupValues?.get(1)?.toLongOrNull() }

    /** What Discogs adds to the liner notes: the release's own notes, the details, and the artist's biography. */
    data class Extras(
        val releaseId: Long, val url: String, val notes: String?, val facts: List<Pair<String, String>>,
        val artistName: String?, val artistProfile: String?, val members: List<String>, val groups: List<String>, val artistUrl: String?,
    )

    private val extrasMemo = ConcurrentHashMap<Long, Extras>()

    private fun withToken(url: String) = if (token().isBlank()) url else url + (if ('?' in url) "&" else "?") + "token=" + token()

    /** Discogs' text markup: [a=Name] / [a123] artists, [l=Label], [url=…]text[/url], [b]…[/b]. */
    fun markup(s: String): String = s
        .replace(Regex("\\[(?:a|l|m|r)=([^\\]]+)]"), "\$1")
        .replace(Regex("\\[(?:a|l|m|r)\\d+]"), "")
        .replace(Regex("\\[url=[^\\]]*]([^\\[]*)\\[/url]"), "\$1")
        .replace(Regex("\\[/?[biu]]"), "")
        .replace("\r", "").trim()

    suspend fun extras(id: Long): Extras? {
        extrasMemo[id]?.let { return it }
        val o = http.json(withToken("https://api.discogs.com/releases/$id")) ?: return null
        val facts = ArrayList<Pair<String, String>>()
        o.arr("labels").objects().map { l ->
            cleanName(l.s("name")) + (l.s("catno").takeIf { it.isNotBlank() && !it.equals("none", true) }?.let { " · $it" } ?: "")
        }.distinct().takeIf { it.isNotEmpty() }?.let { facts += "Label" to it.joinToString(", ") }
        o.s("released_formatted").ifBlank { o.s("released") }.takeIf { it.isNotBlank() && it != "0" }?.let { facts += "Released" to it }
        o.s("country").takeIf { it.isNotBlank() }?.let { facts += "Country" to it }
        o.arr("formats").objects().joinToString(" + ") { f ->
            (listOfNotNull(f.s("qty").takeIf { it.isNotBlank() && it != "1" }?.let { "$it×" }) + f.s("name") + strings(f.arr("descriptions"))).joinToString(" ").trim()
        }.takeIf { it.isNotBlank() }?.let { facts += "Format" to it }
        strings(o.arr("styles")).takeIf { it.isNotEmpty() }?.let { facts += "Styles" to it.joinToString(", ") }
        o.arr("series").objects().map { cleanName(it.s("name")) }.takeIf { it.isNotEmpty() }?.let { facts += "Series" to it.joinToString(", ") }
        // studios, mastering, pressing, copyrights…
        o.arr("companies").objects().groupBy { it.s("entity_type_name") }.forEach { (type, cs) ->
            if (type.isNotBlank()) facts += type to cs.map { cleanName(it.s("name")) }.distinct().joinToString(", ")
        }
        val notes = markup(o.s("notes")).takeIf { it.isNotBlank() }
        val art = o.arr("artists").objects().firstOrNull()
        val artName = art?.let { cleanName(it.s("name")) }
        var profile: String? = null; var members = emptyList<String>(); var groups = emptyList<String>(); var artistUrl: String? = null
        val aid = art?.optLong("id") ?: 0L
        if (aid > 0 && artName != null && !artName.equals("Various", true)) http.json(withToken("https://api.discogs.com/artists/$aid"))?.let { a ->
            profile = markup(a.s("profile")).takeIf { it.isNotBlank() }
            members = a.arr("members").objects().map { cleanName(it.s("name")) }
            groups = a.arr("groups").objects().map { cleanName(it.s("name")) }
            artistUrl = a.s("uri").ifBlank { null }
        }
        return Extras(id, o.s("uri").ifBlank { "https://www.discogs.com/release/$id" }, notes, facts, artName, profile, members, groups, artistUrl)
            .also { extrasMemo[id] = it }
    }

    /** Master id from MusicBrainz url relations (a release group links to a Discogs "master"). */
    fun masterFromRelations(rels: List<JSONObject>): Long? = rels
        .filter { it.s("target-type") == "url" && it.s("type") == "discogs" }
        .firstNotNullOfOrNull { Regex("discogs\\.com/master/(\\d+)").find(it.optJSONObject("url")?.s("resource").orEmpty())?.groupValues?.get(1)?.toLongOrNull() }

    /** The main release of a Discogs master. */
    suspend fun mainRelease(masterId: Long): Long? =
        http.json(withToken("https://api.discogs.com/masters/$masterId"))?.optLong("main_release")?.takeIf { it > 0 }

    /** Releases matching a title (and optional artist). Needs a token. */
    suspend fun search(title: String, artist: String?): List<Long> {
        if (!canSearch) return emptyList()
        val b = "https://api.discogs.com/database/search".toHttpUrl().newBuilder()
            .addQueryParameter("type", "release")
            .addQueryParameter("release_title", title)
            .addQueryParameter("per_page", "10")
            .addQueryParameter("token", token())
        if (!artist.isNullOrBlank()) b.addQueryParameter("artist", artist)
        val o = http.json(b.build().toString()) ?: return emptyList()
        return o.arr("results").objects().mapNotNull { r -> r.optLong("id").takeIf { it > 0 } }
    }

    // ---------------------------------------------------------------- building our records

    fun albumInfo(r: Release, wiki: Triple<String?, String?, String?> = Triple(null, null, null)) = AlbumInfo(
        releaseId = "discogs:${r.id}", releaseGroupId = null, title = r.title, artist = r.artist, artistId = null,
        date = r.year, label = r.label, country = r.country, format = r.format, genres = r.genres, coverUrl = r.cover,
        credits = r.credits.filter { it.name.isNotBlank() }, wikiTitle = wiki.first, wikiSummary = wiki.second, wikiUrl = wiki.third,
        infobox = emptyList(), personnel = emptyList(), artistWikiTitle = null, artistWikiSummary = null, artistWikiUrl = null,
        discTitles = r.discTitles,
    )

    private val playing = Regex("(?i)bass|guitar|drums|piano|violin|sax|trumpet|clarinet|vocal|organ|percussion|trombone|flute|keyboards|harp|cello|accordion|vibraphone|banjo|harmonica|horn|strings|performer")

    fun trackInfo(localId: Long, r: Release, t: DTrackRow, score: Double, source: String): TrackInfo {
        val credits = (t.credits + r.credits.filter { it.name.isNotBlank() && it.role.isNotBlank() && (playing.containsMatchIn(it.role)) })
        return TrackInfo(
            trackId = localId,
            releaseId = "discogs:${r.id}",
            recordingId = "",
            title = t.title,
            artist = t.artist ?: r.artist,
            album = r.title,
            albumArtist = r.artist,
            trackNumber = t.position,
            trackTotal = r.tracks.count { it.disc == t.disc },
            discNumber = t.disc,
            discTotal = r.discCount,
            year = r.year,
            genre = r.genres.firstOrNull().orEmpty(),
            confidence = score,
            performers = credits.filter { playing.containsMatchIn(it.role) }.groupBy { it.name }.map { (n, cs) -> Credit(n, cs.map { it.role.lowercase() }.distinct().joinToString(", ")) },
            writers = t.credits.filter { Regex("(?i)written|composed|lyrics|music by").containsMatchIn(it.role) },
            otherCredits = t.credits.filter { !playing.containsMatchIn(it.role) && !Regex("(?i)written|composed|lyrics|music by").containsMatchIn(it.role) },
            source = source,
        )
    }
}
