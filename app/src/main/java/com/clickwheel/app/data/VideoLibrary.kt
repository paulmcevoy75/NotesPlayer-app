package com.clickwheel.app.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.clickwheel.app.meta.Http
import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import com.clickwheel.app.model.s
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File

data class VideoFile(val id: Long, val uri: Uri, val fileName: String, val folder: String, val title: String, val durationMs: Long)

/** A video as shown in the library: grouped under [artist] in an album called "Videos". */
data class VideoEntry(val file: VideoFile, val title: String, val artist: String, val fromYouTube: Boolean)

/** Finds videos (only in folders the user picked) and works out what they are. */
class VideoLibrary(private val context: Context, private val http: Http) {
    private val cacheFile = File(context.filesDir, "info/videos.json")
    private val cache = HashMap<String, Pair<String, String>>() // youtube id -> (title, channel)

    @Suppress("DEPRECATION")
    suspend fun scan(): List<VideoFile> = withContext(Dispatchers.IO) {
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATA,
        )
        if (Build.VERSION.SDK_INT >= 29) cols += MediaStore.Video.Media.RELATIVE_PATH
        val out = ArrayList<VideoFile>()
        runCatching {
            context.contentResolver.query(base, cols.toTypedArray(), null, null, "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE")?.use { c ->
                val iId = c.getColumnIndex(MediaStore.Video.Media._ID)
                val iName = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val iTitle = c.getColumnIndex(MediaStore.Video.Media.TITLE)
                val iDur = c.getColumnIndex(MediaStore.Video.Media.DURATION)
                val iData = c.getColumnIndex(MediaStore.Video.Media.DATA)
                val iRel = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val data = if (iData >= 0) c.getString(iData) else null
                    val rel = if (iRel >= 0) c.getString(iRel).orEmpty() else ""
                    val folder = (rel.ifBlank {
                        data?.substringBeforeLast('/')?.replace(Regex("^/storage/emulated/\\d+/"), "")?.replace(Regex("^/storage/[^/]+/"), "").orEmpty()
                    }).let { if (it.endsWith("/")) it else "$it/" }
                    out += VideoFile(
                        id, ContentUris.withAppendedId(base, id),
                        c.getString(iName).orEmpty(), folder, c.getString(iTitle).orEmpty(),
                        if (iDur >= 0) c.getLong(iDur) else 0,
                    )
                }
            }
        }
        out
    }

    private val stillFile = File(context.filesDir, "info/stills.json")
    private val stills = HashMap<String, Boolean>() // "id:duration" -> just a still picture?

    /**
     * Which of these "videos" are really songs: a YouTube download saved as .mp4 whose picture never changes (the
     * cover art for the whole song). Three frames from across the file are compared; results are remembered.
     */
    suspend fun stillPictures(files: List<VideoFile>): Set<Long> = withContext(Dispatchers.IO) {
        if (stills.isEmpty() && stillFile.exists()) runCatching {
            val o = JSONObject(stillFile.readText()); o.keys().forEach { k -> stills[k] = o.optBoolean(k) }
        }
        var changed = false
        val out = HashSet<Long>()
        for (f in files) {
            val k = "${f.id}:${f.durationMs}"
            val still = stills[k] ?: (runCatching { isStill(f) }.getOrDefault(false)).also { stills[k] = it; changed = true }
            if (still) out += f.id
        }
        if (changed) runCatching {
            stillFile.parentFile?.mkdirs()
            val o = JSONObject(); stills.forEach { (k, v) -> o.put(k, v) }; stillFile.writeText(o.toString())
        }
        out
    }

    private fun isStill(f: VideoFile): Boolean {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(context, f.uri)
            if (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return true
            val dur = (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: f.durationMs).coerceAtLeast(1)
            val frames = listOf(0.15, 0.5, 0.85).mapNotNull { p ->
                r.getFrameAtTime((dur * p * 1000).toLong(), android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { bm ->
                    val small = android.graphics.Bitmap.createScaledBitmap(bm, 16, 16, true)
                    val g = IntArray(256) { i -> val c = small.getPixel(i % 16, i / 16); ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3 }
                    if (small !== bm) small.recycle(); bm.recycle()
                    g
                }
            }
            if (frames.size < 2) return false
            // the same picture all the way through (allowing for compression noise)
            return frames.zipWithNext().all { (a, b) -> a.indices.sumOf { kotlin.math.abs(a[it] - b[it]) }.toDouble() / a.size < 4.0 }
        } finally { runCatching { r.release() } }
    }

    private val ytId = Regex("\\[([A-Za-z0-9_-]{11})]")

    private fun loadCache() {
        if (cache.isNotEmpty() || !cacheFile.exists()) return
        runCatching {
            val o = JSONObject(cacheFile.readText())
            o.keys().forEach { k -> o.optJSONObject(k)?.let { cache[k] = it.s("title") to it.s("channel") } }
        }
    }

    private fun saveCache() = runCatching {
        cacheFile.parentFile?.mkdirs()
        val o = JSONObject()
        cache.forEach { (k, v) -> o.put(k, JSONObject().put("title", v.first).put("channel", v.second)) }
        cacheFile.writeText(o.toString())
    }

    /** YouTube's public oEmbed endpoint gives the real title and channel for a video id (no key needed). */
    private suspend fun youtube(id: String): Pair<String, String>? {
        cache[id]?.let { return it }
        val url = "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
            .addQueryParameter("url", "https://www.youtube.com/watch?v=$id")
            .addQueryParameter("format", "json").build().toString()
        val o = http.json(url) ?: return null
        val r = o.s("title") to o.s("author_name")
        if (r.first.isNotBlank()) cache[id] = r
        return r
    }

    private fun cleanChannel(s: String) = s.replace(Regex("(?i)\\s*-\\s*topic$"), "").replace(Regex("(?i)vevo$"), "")
        .replace(Regex("(?i)\\s+official( channel)?$"), "").trim()

    private val junk = Regex("(?i)\\s*[(\\[][^)\\]]*(official|video|audio|lyric|hd|4k|live|remaster|visuali[sz]er|mv)[^)\\]]*[)\\]]")

    /**
     * Works out title and artist. [knownArtists] are the music library's artists, so a video of
     * "jaco pastorius - teen town" lands under the same "Jaco Pastorius" as the albums.
     */
    suspend fun describe(files: List<VideoFile>, knownArtists: List<String>, online: Boolean): List<VideoEntry> = withContext(Dispatchers.IO) {
        loadCache()
        fun known(name: String?): String? = name?.let { n -> knownArtists.maxByOrNull { Text.similarity(it, n) }?.takeIf { Text.similarity(it, n) >= 0.85 } }
        val out = files.map { f ->
            val id = ytId.find(f.fileName)?.groupValues?.get(1)
            val yt = if (id != null && online) runCatching { youtube(id) }.getOrNull() else id?.let { cache[it] }
            val rawTitle = (yt?.first ?: NameParser.stripExtension(f.fileName).replace(ytId, "")).replace(junk, "").trim()
            val parsed = NameParser.parseFileName("$rawTitle.x", knownArtists)
            var artist = parsed.artist?.let { known(it) ?: it }
            var title = parsed.title ?: rawTitle
            if (artist == null) {
                // "Jaco Pastorius Teen Town" – a known artist at the start of the title
                knownArtists.firstOrNull { a -> Text.norm(rawTitle).startsWith(Text.norm(a) + " ") }?.let { a ->
                    artist = a
                    title = rawTitle.substring(minOf(rawTitle.length, a.length)).trim(' ', '-', ':', '–')
                }
            }
            if (artist == null) artist = yt?.second?.let { cleanChannel(it) }?.takeIf { it.isNotBlank() }?.let { known(it) ?: it }
            if (artist == null) {
                val seg = NameParser.folderSegments(f.folder).lastOrNull()
                artist = seg?.let { known(it) ?: it } ?: "Unknown Artist"
            }
            VideoEntry(f, title.ifBlank { rawTitle }, artist!!, yt != null)
        }
        saveCache()
        out
    }
}
