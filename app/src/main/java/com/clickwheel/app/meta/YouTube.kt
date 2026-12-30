package com.clickwheel.app.meta

import com.clickwheel.app.model.arr
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Finds the YouTube video a rip came from: searches by artist (and title), then keeps a video whose length
 * matches the file. Uses the official YouTube Data API with your own free key (Settings › YouTube API Key).
 */
class YouTube(private val http: Http, private val key: () -> String) {
    data class Video(val id: String, val title: String, val channel: String, val seconds: Int)

    /**
     * Only with your own YouTube Data API key (Settings › YouTube API Key). Reading YouTube's web pages directly
     * is against YouTube's terms of service (and Google Play's policies), so without a key this does nothing.
     */
    val enabled get() = key().isNotBlank()

    private suspend fun search(q: String, max: Int = 15): List<Pair<String, Pair<String, String>>> {
        val url = "https://www.googleapis.com/youtube/v3/search".toHttpUrl().newBuilder()
            .addQueryParameter("part", "snippet").addQueryParameter("type", "video")
            .addQueryParameter("maxResults", "$max").addQueryParameter("q", q)
            .addQueryParameter("key", key()).build().toString()
        val o = http.json(url) ?: return emptyList()
        return o.arr("items").objects().mapNotNull { it ->
            val id = it.obj("id")?.s("videoId")?.ifBlank { null } ?: return@mapNotNull null
            val sn = it.obj("snippet")
            id to (unescape(sn?.s("title").orEmpty()) to sn?.s("channelTitle").orEmpty())
        }
    }

    private suspend fun lengths(ids: List<String>): Map<String, Int> {
        if (ids.isEmpty()) return emptyMap()
        val url = "https://www.googleapis.com/youtube/v3/videos".toHttpUrl().newBuilder()
            .addQueryParameter("part", "contentDetails").addQueryParameter("id", ids.joinToString(","))
            .addQueryParameter("key", key()).build().toString()
        val o = http.json(url) ?: return emptyMap()
        return o.arr("items").objects().associate { it.s("id") to isoSeconds(it.obj("contentDetails")?.s("duration").orEmpty()) }
    }

    /**
     * The video this file most likely is: by [artist], about [title] if known, and the same length as the file
     * (within 2 seconds, or 1% for long ones). Returns null when nothing fits closely enough.
     */
    suspend fun find(artist: String, title: String?, fileSeconds: Int): Video? {
        if (!enabled || artist.isBlank() || fileSeconds <= 0) return null
        val queries = listOfNotNull(title?.let { "$artist $it" }, artist).distinct()
        val tolerance = maxOf(2, fileSeconds / 100)
        for (q in queries) {
            val found = search(q)
            val len = lengths(found.map { it.first })
            val fits = found.mapNotNull { (id, tc) ->
                val secs = len[id] ?: return@mapNotNull null
                if (kotlin.math.abs(secs - fileSeconds) > tolerance) return@mapNotNull null
                val (vt, ch) = tc
                // it has to be the artist's (named in the title or the channel)…
                val byArtist = Text.norm(vt).contains(Text.norm(artist)) || Text.similarity(ch, artist) >= 0.8 ||
                    Text.norm(artist).split(' ').filter { it.length > 3 }.let { w -> w.isNotEmpty() && w.all { Text.norm(vt + " " + ch).contains(it) } }
                if (!byArtist) return@mapNotNull null
                // …and, when we know the song, about that song
                val titleOk = title == null || Text.norm(vt).contains(Text.norm(title)) || Text.similarity(title, vt) >= 0.6
                if (!titleOk) return@mapNotNull null
                Video(id, vt, ch, secs) to kotlin.math.abs(secs - fileSeconds)
            }
            fits.minByOrNull { it.second }?.first?.let { return it }
        }
        return null
    }

    companion object {
        /** "1:02:03" -> 3723, "16:44" -> 1004 */
        fun clockSeconds(s: String): Int = s.trim().split(':').mapNotNull { it.toIntOrNull() }.takeIf { it.isNotEmpty() && s.isNotBlank() }
            ?.fold(0) { acc, n -> acc * 60 + n } ?: 0

        /** "PT1H2M3S" -> 3723 */
        fun isoSeconds(s: String): Int {
            val m = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").find(s) ?: return 0
            val (d, h, mi, se) = m.destructured
            return (d.toIntOrNull() ?: 0) * 86400 + (h.toIntOrNull() ?: 0) * 3600 + (mi.toIntOrNull() ?: 0) * 60 + (se.toIntOrNull() ?: 0)
        }

        fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")

        /** "Brad Mehldau Trio - Samba e Amor (Live at Jazz Baltica 2006) [HD]" -> "Samba e Amor (Live at Jazz Baltica 2006)" */
        fun songTitle(videoTitle: String, artist: String): String {
            var t = videoTitle.replace(Regex("(?i)\\s*[\\[(](official|hd|hq|4k|audio|video|full|lyrics?|remaster(ed)?)[^\\])]*[\\])]"), "")
            val a = Regex.escape(artist)
            t = t.replace(Regex("(?i)^\\s*$a\\s*(trio|quartet|quintet|band|group)?\\s*[-–—:|]\\s*"), "")
                .replace(Regex("(?i)\\s*[-–—|]\\s*$a.*$"), "")
            return t.trim().trim('-', '–', '|', ':', ' ').ifBlank { videoTitle }
        }
    }
}
