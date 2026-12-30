package com.clickwheel.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Builds a readable liner-notes text file and saves it to Documents/NotesPlayer Liner Notes/. */
object LinerNotes {

    fun text(album: AlbumInfo?, tracks: List<TrackInfo>): String = buildString {
        val title = album?.title ?: tracks.firstOrNull()?.album.orEmpty()
        val artist = album?.artist ?: tracks.firstOrNull()?.albumArtist.orEmpty()
        appendLine("$artist — $title")
        appendLine("=".repeat(minOf(60, artist.length + title.length + 3)))
        album?.let { a ->
            listOf("Released" to a.date, "Label" to a.label, "Format" to a.format, "Country" to a.country,
                "Genre" to a.genres.joinToString(", "))
                .filter { it.second.isNotBlank() }
                .forEach { appendLine("${it.first}: ${it.second}") }
            a.infobox.forEach { appendLine("${it.first}: ${it.second}") }
            a.wikiSummary?.let { appendLine(); appendLine("ABOUT THE ALBUM"); appendLine(it) }
        }
        if (tracks.isNotEmpty()) {
            appendLine(); appendLine("TRACKS")
            for (t in tracks.sortedWith(compareBy({ it.discNumber }, { it.trackNumber }))) {
                appendLine()
                val num = if (t.discTotal > 1) "${t.discNumber}-${t.trackNumber}" else "${t.trackNumber}"
                appendLine("$num. ${t.title}" + if (t.artist != t.albumArtist) " — ${t.artist}" else "")
                if (t.writers.isNotEmpty()) appendLine("   Written by: " + t.writers.joinToString(", ") { "${it.name} (${it.role})" })
                t.performers.forEach { appendLine("   ${it.name} – ${it.role}") }
                t.recordingNotes.forEach { appendLine("   $it") }
                t.otherCredits.forEach { appendLine("   ${it.role.replaceFirstChar { c -> c.uppercase() }}: ${it.name}") }
                t.wikiSummary?.let { appendLine("   About: $it") }
            }
        }
        album?.let { a ->
            if (a.personnel.isNotEmpty()) { appendLine(); appendLine("PERSONNEL (Wikipedia)"); a.personnel.forEach { appendLine(it) } }
            if (a.credits.isNotEmpty()) { appendLine(); appendLine("ALBUM CREDITS"); a.credits.forEach { appendLine("${it.name} – ${it.role}") } }
            a.artistWikiSummary?.let { appendLine(); appendLine("ABOUT ${a.artist.uppercase()}"); appendLine(it) }
            appendLine()
            appendLine("Sources: MusicBrainz (musicbrainz.org/release/${a.releaseId})" +
                (a.wikiUrl?.let { ", Wikipedia ($it)" } ?: "") + ". Wikipedia text is CC BY-SA 4.0.")
        }
    }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(80)

    /** Returns a human-readable location on success. */
    suspend fun export(context: Context, album: AlbumInfo?, tracks: List<TrackInfo>): String = withContext(Dispatchers.IO) {
        val name = safe("${album?.artist ?: tracks.firstOrNull()?.albumArtist ?: "Unknown"} - ${album?.title ?: tracks.firstOrNull()?.album ?: "Album"}") + ".txt"
        val body = text(album, tracks)
        val sub = "NotesPlayer Liner Notes"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$sub")
            }
            val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: error("Couldn't create the file")
            context.contentResolver.openOutputStream(uri)!!.use { it.write(body.toByteArray()) }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), sub)
            dir.mkdirs()
            File(dir, name).writeText(body)
        }
        "Documents/$sub/$name"
    }
}
