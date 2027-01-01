package com.clickwheel.app

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.clickwheel.app.meta.AlbumLookup
import com.clickwheel.app.meta.YouTubeNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Music downloaded from YouTube (Find Music Online). The video a file came from, when the file still says so, is asked
 * for its real title first; playlists and videos are searched as soon as iTunes and MusicBrainz have no sure match.
 */

/** The video a file was downloaded from, if its name or its tags have the link and the titles agree. */
internal suspend fun AppViewModel.sourceVideo(id: Long, uri: Uri, fileName: String): YouTubeNames.Vid? = withContext(Dispatchers.IO) {
    // known already, or the downloader put it in the file's own name: nothing to doubt
    val known = prefs.youtubeVideo(id) ?: YouTubeNames.idIn(fileName)
    (if (known != null) g.youtube.video(known) else {
        val ids = runCatching { linksIn(uri) }.getOrDefault(emptyList())
        // several links are a description, not where the file came from, unless the names agree
        val telling = AlbumLookup.informative(AlbumLookup.songName(fileName))
        if (ids.size > 1 && !telling) null else ids.take(2).firstNotNullOfOrNull { v -> g.youtube.video(v)?.takeIf { YouTubeNames.isOf(fileName, it) } }
    })?.also { prefs.setYoutubeVideo(id, it.id) }
}

private const val PART = 384 * 1024

/** Links in the tags: they sit at the start of most files, at the end of some. */
private fun AppViewModel.linksIn(uri: Uri): List<String> =
    app.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        java.io.FileInputStream(fd.fileDescriptor).channel.use { ch ->
            fun part(from: Long): ByteArray {
                val b = java.nio.ByteBuffer.allocate(minOf(PART.toLong(), ch.size() - from).toInt())
                while (b.hasRemaining()) if (ch.read(b, from + b.position()) < 0) break
                return b.array()
            }
            YouTubeNames.idsIn(part(0)).ifEmpty { if (ch.size() > PART) YouTubeNames.idsIn(part(maxOf(PART.toLong(), ch.size() - PART))) else emptyList() }
        }
    }.orEmpty()

/** Playlists that hold this album's files, best first. */
internal suspend fun AppViewModel.youtubeAlbums(name: String, files: List<AlbumLookup.FileIn>): List<AlbumLookup.Pick> =
    if (!g.youtube.enabled || files.size < 2) emptyList() else YouTubeNames.fitting(name, files, g.youtube.albums(name))

/** In place of a time in youtubePaused: YouTube didn't take the key. */
internal const val KEY_REFUSED = "-1"

internal fun AppViewModel.saveYoutubeKey(k: String) {
    youtubeDialog.value = false
    prefs.setYoutubeKey(k)
    prefs.youtubePaused.set("0")
    if (k.isBlank()) { toast("Key cleared – YouTube isn't searched"); return }
    toast("Trying the key…")
    viewModelScope.launch {
        when (g.youtube.keyWorks()) {
            true -> { forgetSeen(); toast("The key works – what wasn't found is looked up again, with YouTube") }
            false -> { prefs.youtubePaused.set(KEY_REFUSED); toast("YouTube didn't accept that key – check it and that “YouTube Data API v3” is turned on for it") }
            null -> { forgetSeen(); toast("Key saved, but YouTube couldn't be reached to try it") }
        }
    }
}

// ---- what had to wait because the day's searches were used up

private fun AppViewModel.laterFile() = File(app.filesDir, "youtube_later.txt")

/** Nothing found, and YouTube couldn't be asked today: it gets another turn when it can. */
internal fun AppViewModel.youtubeLater(key: String) { if (g.youtube.paused) runCatching { laterFile().appendText(key + "\n") } }

/** The next ones to ask YouTube about: no more than a day's searches. */
internal fun AppViewModel.takeYoutubeLater(): Set<String> {
    if (!g.youtube.enabled || g.youtube.paused) return emptySet()
    return runCatching {
        val all = laterFile().readLines().filter { it.isNotBlank() }.distinct()
        laterFile().writeText(all.drop(90).joinToString("") { it + "\n" })
        all.take(90).toSet()
    }.getOrDefault(emptySet())
}
