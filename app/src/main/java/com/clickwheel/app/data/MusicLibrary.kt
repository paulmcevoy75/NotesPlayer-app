package com.clickwheel.app.data

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.clickwheel.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads every music file Android knows about. */
class MusicLibrary(private val context: Context) {
    /** Folders added by hand: their files count even if the phone doesn't call them music. */
    var extraFolders: () -> Set<String> = { emptySet() }
    /** .mp4 files that are really songs (a still picture all the way through): they count as music wherever they are. */
    var stillVideos: () -> Set<Long> = { emptySet() }

    @Suppress("DEPRECATION")
    suspend fun scan(): List<Track> = withContext(Dispatchers.IO) {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val cols = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val hasRelPath = Build.VERSION.SDK_INT >= 29
        val hasNew = Build.VERSION.SDK_INT >= 30
        if (hasRelPath) cols += MediaStore.Audio.Media.RELATIVE_PATH
        if (hasNew) { cols += "album_artist"; cols += "disc_number"; cols += "compilation" }

        val out = ArrayList<Track>()
        context.contentResolver.query(
            // our own recordings count even if the phone didn't flag them as music
            base, cols.toTypedArray(),
            run {
                val extra = extraFolders().map { it.replace("'", "''") }
                if (hasRelPath) (listOf("${MediaStore.Audio.Media.IS_MUSIC} != 0", "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE '%NotesPlayer Recordings%'") +
                    extra.map { "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE '$it%'" }).joinToString(" OR ")
                else (listOf("${MediaStore.Audio.Media.IS_MUSIC} != 0", "_data LIKE '%/NotesPlayer Recordings/%'") +
                    extra.map { "_data LIKE '%/$it%'" }).joinToString(" OR ")
            }, null,
            "${MediaStore.Audio.Media.DISPLAY_NAME} COLLATE NOCASE"
        )?.use { c ->
            fun idx(n: String) = c.getColumnIndex(n)
            val iId = idx(MediaStore.Audio.Media._ID)
            val iName = idx(MediaStore.Audio.Media.DISPLAY_NAME)
            val iTitle = idx(MediaStore.Audio.Media.TITLE)
            val iArtist = idx(MediaStore.Audio.Media.ARTIST)
            val iAlbum = idx(MediaStore.Audio.Media.ALBUM)
            val iTrack = idx(MediaStore.Audio.Media.TRACK)
            val iYear = idx(MediaStore.Audio.Media.YEAR)
            val iDur = idx(MediaStore.Audio.Media.DURATION)
            val iMime = idx(MediaStore.Audio.Media.MIME_TYPE)
            val iData = idx(MediaStore.Audio.Media.DATA)
            val iRel = if (hasRelPath) idx(MediaStore.Audio.Media.RELATIVE_PATH) else -1
            val iAA = if (hasNew) idx("album_artist") else -1
            val iDisc = if (hasNew) idx("disc_number") else -1
            val iAdded = idx(MediaStore.Audio.Media.DATE_ADDED)
            val iModified = idx(MediaStore.Audio.Media.DATE_MODIFIED)
            val iComp = if (hasNew) idx("compilation") else -1

            fun str(i: Int) = if (i >= 0) c.getString(i).orEmpty() else ""
            fun clean(s: String) = if (s == "<unknown>") "" else s

            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val data = str(iData).ifBlank { null }
                val rel = str(iRel)
                val folder = when {
                    rel.isNotBlank() -> rel
                    data != null -> data.substringBeforeLast('/')
                        .replace(Regex("^/storage/emulated/\\d+/"), "")
                        .replace(Regex("^/storage/[^/]+/"), "")
                        .replace(Regex("^/sdcard/"), "") + "/"
                    else -> "Unknown/"
                }.let { if (it.endsWith("/")) it else "$it/" }
                val rawTrack = if (iTrack >= 0) c.getInt(iTrack) else 0
                val discCol = str(iDisc).substringBefore('/').toIntOrNull() ?: 0
                out += Track(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    fileName = str(iName).ifBlank { data?.substringAfterLast('/') ?: "track$id" },
                    folder = folder,
                    path = data,
                    title = clean(str(iTitle)),
                    artist = clean(str(iArtist)),
                    album = clean(str(iAlbum)),
                    albumArtist = clean(str(iAA)),
                    trackNo = rawTrack % 1000,
                    discNo = if (discCol > 0) discCol else rawTrack / 1000,
                    year = if (iYear >= 0) c.getInt(iYear) else 0,
                    durationMs = if (iDur >= 0) c.getLong(iDur) else 0,
                    mime = str(iMime),
                    addedAt = if (iAdded >= 0) c.getLong(iAdded) else 0L,
                    modifiedAt = if (iModified >= 0) c.getLong(iModified) else 0L,
                    compilation = iComp >= 0 && str(iComp).let { it == "1" || it.equals("true", ignoreCase = true) },
                )
            }
        }
        // Music videos kept with the music ("Artist/Live at…/song.mp4") play as songs, filed with that artist.
        // Only videos in folders that already hold music (or folders added by hand) – not the camera or downloads.
        val musicFolders = out.map { it.folder }.toHashSet()
        val extra = extraFolders()
        val stills = stillVideos()
        fun parent(f: String) = f.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        // a folder with music in it, inside one, or next to one in an artist's folder ("Brad Mehldau/Videos" beside
        // "Brad Mehldau/Largo") – but not just anywhere under a top folder like Music/ or Download/
        val musicParents = musicFolders.map { parent(it) }.filter { it.count { c -> c == '/' } >= 2 }.toHashSet()
        fun withMusic(f: String) = f in musicFolders || parent(f) in musicFolders || parent(f) in musicParents
        runCatching {
            val vbase = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val vcols = mutableListOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.ARTIST, MediaStore.Video.Media.ALBUM, MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.DATA, MediaStore.Video.Media.DATE_ADDED)
            if (hasRelPath) vcols += MediaStore.Video.Media.RELATIVE_PATH
            context.contentResolver.query(vbase, vcols.toTypedArray(), null, null, null)?.use { c ->
                fun s(n: String) = c.getColumnIndex(n).let { if (it >= 0) c.getString(it).orEmpty() else "" }
                while (c.moveToNext()) {
                    val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                    val data = s(MediaStore.Video.Media.DATA).ifBlank { null }
                    val rel = if (hasRelPath) s(MediaStore.Video.Media.RELATIVE_PATH) else ""
                    val folder = (rel.ifBlank {
                        data?.substringBeforeLast('/')?.replace(Regex("^/storage/emulated/\\d+/"), "")?.replace(Regex("^/storage/[^/]+/"), "").orEmpty()
                    }).let { if (it.endsWith("/")) it else "$it/" }
                    if (!withMusic(folder) && extra.none { folder.startsWith(it) } && id !in stills) continue
                    fun clean(x: String) = if (x == "<unknown>") "" else x
                    out += Track(
                        id = id,
                        uri = ContentUris.withAppendedId(vbase, id),
                        fileName = s(MediaStore.Video.Media.DISPLAY_NAME).ifBlank { data?.substringAfterLast('/') ?: "video$id" },
                        folder = folder,
                        path = data,
                        title = clean(s(MediaStore.Video.Media.TITLE)),
                        artist = clean(s(MediaStore.Video.Media.ARTIST)),
                        album = clean(s(MediaStore.Video.Media.ALBUM)),
                        albumArtist = "",
                        trackNo = 0, discNo = 0, year = 0,
                        durationMs = c.getColumnIndex(MediaStore.Video.Media.DURATION).let { if (it >= 0) c.getLong(it) else 0L },
                        mime = s(MediaStore.Video.Media.MIME_TYPE).ifBlank { "video/mp4" },
                        addedAt = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED).let { if (it >= 0) c.getLong(it) else 0L },
                    )
                }
            }
        }
        out
    }
}
