package com.clickwheel.app.meta

import com.clickwheel.app.Library
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * For music downloaded from YouTube that iTunes and MusicBrainz don't have.
 *  · [video]: the title and channel of a video whose id is known (many downloaders leave it in the file). No key needed.
 *  · [albums] and [songs]: searching, through YouTube's official API with your own free key (Settings › Tags & Library).
 *    Google allows 100 searches a day; after that [paused] is true until midnight in California.
 */
class YouTube(
    /** Status and text of a web answer; -1 when there was none. */
    private val get: suspend (String) -> Pair<Int, String?>,
    private val key: () -> String,
    private val pausedUntil: () -> Long = { 0L },
    private val pause: (Long) -> Unit = {},
) {
    val enabled get() = key().isNotBlank()
    val paused get() = enabled && System.currentTimeMillis() < pausedUntil()

    private suspend fun api(what: String, vararg q: Pair<String, String>): JSONObject? {
        if (!enabled || paused) return null
        val url = "https://www.googleapis.com/youtube/v3/$what".toHttpUrl().newBuilder()
            .apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.addQueryParameter("key", key()).build().toString()
        val (code, body) = get(url)
        if (code == 429 || (code == 403 && body.orEmpty().contains("quota", ignoreCase = true))) pause(nextDay(System.currentTimeMillis()))
        return if (code in 200..299) runCatching { JSONObject(body.orEmpty()) }.getOrNull() else null
    }

    /** Does YouTube accept the key? Null when there was no answer. Doesn't use up a search. */
    suspend fun keyWorks(): Boolean? {
        val (code, body) = get("https://www.googleapis.com/youtube/v3/videos?part=id&id=jNQXAC9IVRw&key=" + java.net.URLEncoder.encode(key(), "UTF-8"))
        return when {
            code in 200..299 -> true
            code == 429 || body.orEmpty().contains("quota", ignoreCase = true) -> true
            code in 400..499 -> false
            else -> null
        }
    }

    /** The real title and channel of a video (YouTube's public oEmbed address). */
    suspend fun video(id: String): YouTubeNames.Vid? {
        val url = "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
            .addQueryParameter("url", "https://www.youtube.com/watch?v=$id").addQueryParameter("format", "json").build().toString()
        val (code, body) = get(url)
        val o = if (code in 200..299) runCatching { JSONObject(body.orEmpty()) }.getOrNull() else null
        return o?.s("title")?.ifBlank { null }?.let { YouTubeNames.Vid(id, it, o.s("author_name"), 0) }
    }

    private suspend fun lengths(ids: List<String>): Map<String, Long> {
        if (ids.isEmpty()) return emptyMap()
        val o = api("videos", "part" to "contentDetails", "id" to ids.joinToString(","), "maxResults" to "50") ?: return emptyMap()
        return o.arr("items").objects().associate { it.s("id") to YouTubeNames.isoSeconds(it.obj("contentDetails")?.s("duration").orEmpty()) * 1000L }
    }

    /** Playlists about [name] (one search), each as an album with its videos' names and lengths. */
    suspend fun albums(name: String): List<AlbumLookup.Release> {
        val words = AlbumLookup.searchText(name).ifBlank { return emptyList() }
        val found = api("search", "part" to "snippet", "type" to "playlist", "maxResults" to "15", "q" to words)?.arr("items")?.objects().orEmpty()
            .mapNotNull { o ->
                val id = o.obj("id")?.s("playlistId")?.ifBlank { null } ?: return@mapNotNull null
                Triple(id, YouTubeNames.unescape(o.obj("snippet")?.s("title").orEmpty()), o.obj("snippet")?.s("channelTitle").orEmpty())
            }
        return found.distinctBy { it.first }.sortedByDescending { AlbumLookup.nameScore(name, it.second, it.third) }.take(4).mapNotNull { (id, title, _) ->
            val items = api("playlistItems", "part" to "snippet,contentDetails", "playlistId" to id, "maxResults" to "50")?.arr("items")?.objects().orEmpty().mapNotNull { o ->
                val sn = o.obj("snippet") ?: return@mapNotNull null
                val vid = (o.obj("contentDetails")?.s("videoId") ?: "").ifBlank { sn.obj("resourceId")?.s("videoId").orEmpty() }.ifBlank { return@mapNotNull null }
                YouTubeNames.Item(sn.optInt("position") + 1, YouTubeNames.Vid(vid, YouTubeNames.unescape(sn.s("title")), sn.s("videoOwnerChannelTitle"), 0))
            }
            val ms = lengths(items.map { it.vid.id })
            YouTubeNames.album(id, title, items.mapNotNull { i -> ms[i.vid.id]?.let { i.copy(vid = i.vid.copy(ms = it)) } }, name)
        }
    }

    /** Videos about a song (one search). */
    suspend fun songs(name: String): List<YouTubeNames.Vid> {
        val words = AlbumLookup.searchText(name).ifBlank { return emptyList() }
        val found = api("search", "part" to "snippet", "type" to "video", "maxResults" to "25", "q" to words)?.arr("items")?.objects().orEmpty().mapNotNull { o ->
            val id = o.obj("id")?.s("videoId")?.ifBlank { null } ?: return@mapNotNull null
            YouTubeNames.Vid(id, YouTubeNames.unescape(o.obj("snippet")?.s("title").orEmpty()), o.obj("snippet")?.s("channelTitle").orEmpty(), 0)
        }
        val ms = lengths(found.map { it.id })
        return found.mapNotNull { v -> ms[v.id]?.let { v.copy(ms = it) } }
    }

    companion object {
        /** When Google's daily allowance starts again: midnight in California. */
        fun nextDay(now: Long): Long {
            val z = ZoneId.of("America/Los_Angeles")
            return Instant.ofEpochMilli(now).atZone(z).toLocalDate().plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
        }
    }
}

/** Reading artists and songs out of YouTube's titles and channels: plain data, so it can be tested without a phone. */
object YouTubeNames {
    data class Vid(val id: String, val title: String, val channel: String, val ms: Long)
    data class Item(val no: Int, val vid: Vid)

    private val topic = Regex("(?i)\\s+-\\s+topic$")
    private val official = Regex("(?i)(?:vevo|\\s+official(?:\\s+channel)?)$")
    private val yearBracket = Regex("\\s*[(\\[]\\s*((?:19|20)\\d\\d)\\s*[)\\]]\\s*$")

    fun unescape(s: String) = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** "PT1H2M3S" -> 3723 */
    fun isoSeconds(s: String): Int {
        val (d, h, m, sec) = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").find(s)?.destructured ?: return 0
        fun n(x: String) = x.toIntOrNull() ?: 0
        return n(d) * 86400 + n(h) * 3600 + n(m) * 60 + n(sec)
    }

    private fun clean(title: String) = NameParser.tidyName(NameParser.stripJunkBrackets(title))

    /** The artist a channel stands for ("Miles Davis - Topic", "MilesDavisVEVO" doesn't say it well enough), or null for anybody's channel. */
    private fun channelArtist(channel: String): String? =
        topic.find(channel)?.let { channel.replace(topic, "").trim().ifBlank { null } }

    private fun sameName(a: String, b: String) = Text.norm(a).replace(" ", "") == Text.norm(b).replace(" ", "") || Text.similarity(a, b) >= 0.85

    /**
     * Who a video is by and what it's called. The artist is null when neither says: an uploader's name is never
     * taken for the artist.
     */
    fun credit(v: Vid, artistSecond: Boolean = false): Pair<String?, String> {
        val t = clean(v.title)
        channelArtist(v.channel)?.let { return it to AlbumLookup.withoutArtist(t, it) }
        val (left, right) = Library.dashedName(t) ?: return null to t
        val ch = v.channel.replace(official, "").trim()
        // "Milestones - Miles Davis" on Miles Davis's own channel
        val swap = if (ch.isNotBlank() && sameName(ch, right)) true else if (ch.isNotBlank() && sameName(ch, left)) false else artistSecond
        return if (swap) right to left else left to right
    }

    /** A playlist as an album, or null when nothing says who it's by. [folder]: what the files' own folder is called. */
    fun album(id: String, playlist: String, items: List<Item>, folder: String): AlbumLookup.Release? {
        if (items.size < 2) return null
        // the side of the dash that keeps coming back is the artist
        val dashed = items.mapNotNull { Library.dashedName(clean(it.vid.title)) }
        fun top(l: List<String>) = l.groupingBy { Text.norm(it) }.eachCount().values.maxOrNull() ?: 0
        val second = dashed.size >= 3 && top(dashed.map { it.second }) > top(dashed.map { it.first })
        val credits = items.map { it to credit(it.vid, second) }
        val named = credits.mapNotNull { it.second.first }
        val main = named.groupBy { Text.norm(it) }.values.maxByOrNull { it.size }?.takeIf { it.size * 10 >= items.size * 6 }?.first()

        val year = yearBracket.find(playlist.trim())?.groupValues?.get(1).orEmpty()
        val title = clean(playlist.trim().replace(yearBracket, "")).replace(Regex("(?i)^album\\s+-\\s+"), "")
        val artist = main
            ?: if (named.size * 10 >= items.size * 6) "Various Artists"
            else Library.dashedName(title)?.first ?: return null
        var name = AlbumLookup.withoutArtist(title, artist)
        // somebody's own list ("Jazz for cooking"): only its songs' names and order are any use
        var when_ = year
        if (AlbumLookup.nameScore(folder, name, artist) < 0.5) { name = AlbumLookup.withoutArtist(clean(folder), artist); when_ = "" }
        return AlbumLookup.Release("yt:$id", name, artist, when_, credits.map { (i, c) ->
            AlbumLookup.RelTrack(1, i.no, if (c.first == null) AlbumLookup.withoutArtist(c.second, artist) else c.second, i.vid.ms, c.first ?: artist.takeIf { it != "Various Artists" }.orEmpty())
        })
    }

    /**
     * The playlists that really hold these files: at least three of them (both, when there are only two) and six in ten
     * fit by name – or by place, for "Track 01" – and last exactly as long. Anybody can make a playlist, so a name alone is never enough.
     */
    fun fitting(folder: String, files: List<AlbumLookup.FileIn>, albums: List<AlbumLookup.Release>): List<AlbumLookup.Pick> {
        if (files.size < 2) return emptyList()
        return albums.mapNotNull { r ->
            val (score, map) = AlbumLookup.match(files, r)
            val same = files.count { f -> map[f.id]?.let { AlbumLookup.sameLength(f.ms, it.ms) } == true }
            if (same < minOf(3, files.size) || same * 10 < files.size * 6) return@mapNotNull null
            val name = AlbumLookup.nameScore(folder, r.title, r.artist)
            val count = minOf(files.size, r.tracks.size).toDouble() / maxOf(files.size, r.tracks.size)
            AlbumLookup.Pick(r, 0.3 * name + 0.5 * score + 0.2 * count, name, score, map, same.toDouble() / files.size)
        }.sortedByDescending { it.score }
    }

    /** The video a loose song is a copy of: every word of its name is there, and it lasts as long. Null when they disagree on who it's by. */
    fun songOf(name: String, ms: Long, vids: List<Vid>): Pair<String, String>? {
        val w = AlbumLookup.words(name)
        if (ms <= 0 || w.isEmpty() || !AlbumLookup.informative(name)) return null
        val fit = vids.filter { v -> kotlin.math.abs(v.ms - ms) <= 1_500 && AlbumLookup.words(v.title + " " + v.channel).toSet().containsAll(w) }
            .mapNotNull { v -> val (a, t) = credit(v); a?.let { Triple(it, t, topic.containsMatchIn(v.channel)) } }
        // the record company's own copy knows best
        val best = fit.filter { it.third }.ifEmpty { fit }
        return best.firstOrNull()?.takeIf { b -> best.all { sameName(it.first, b.first) } }?.let { it.first to it.second }
    }

    private val idInName = Regex("(?:\\[([A-Za-z0-9_-]{11})]|[-_ (]([A-Za-z0-9_-]{11})\\)?)$")
    private val link = Regex("(?:youtube\\.com/watch\\?v=|youtu\\.be/)([A-Za-z0-9_-]{11})")

    /** The video id at the end of a file's name: "Song [dQw4w9WgXcQ].mp3", "Song-dQw4w9WgXcQ.m4a". */
    fun idIn(fileName: String): String? {
        val m = idInName.find(NameParser.stripExtension(fileName).trim()) ?: return null
        m.groupValues[1].ifEmpty { null }?.let { return it }
        // without brackets it has to look like one, not like a word ("Song-Soundtracks")
        return m.groupValues[2].takeIf { s -> s.any(Char::isDigit) && s.any(Char::isLowerCase) && s.any(Char::isUpperCase) }
    }

    /** Links inside a file's tags ([bytes]: its first or last part). Tags may be written two bytes a letter. */
    fun idsIn(bytes: ByteArray): List<String> {
        val b = ByteArray(bytes.size); var n = 0
        for (x in bytes) if (x != 0.toByte()) b[n++] = x
        return link.findAll(String(b, 0, n, Charsets.ISO_8859_1)).map { it.groupValues[1] }.distinct().toList()
    }

    /** Is the video what the file says it is? A description is full of links to other videos. */
    fun isOf(fileName: String, v: Vid): Boolean {
        val n = AlbumLookup.songName(fileName)
        if (!AlbumLookup.informative(n)) return true
        val t = AlbumLookup.words(v.title + " " + v.channel).toSet()
        val w = AlbumLookup.words(NameParser.parseFileName("$n.x", emptyList()).let { listOfNotNull(it.artist, it.title).joinToString(" ") }.ifBlank { n })
        return Text.similarity(n, v.title) >= 0.6 || (w.isNotEmpty() && w.count { it in t } * 10 >= w.size * 7)
    }
}
