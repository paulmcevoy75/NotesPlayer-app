package com.clickwheel.app.meta

import android.content.Context
import android.media.MediaScannerConnection
import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.Track
import com.clickwheel.app.model.TrackInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File
import java.io.FileOutputStream

/**
 * Writes tags into the real audio files. Works on a private copy first, re-reads it to make sure
 * the file is still valid, and only then copies it over the original through the MediaStore.
 * On Android 11+ the caller must first get the user's consent via MediaStore.createWriteRequest.
 */
class TagWriter(private val context: Context) {

    companion object {
        /** Every field ClickWheel may change; their old values are backed up for undo. */
        val BACKUP_KEYS = listOf(
            FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.TRACK, FieldKey.TRACK_TOTAL,
            FieldKey.DISC_NO, FieldKey.DISC_TOTAL, FieldKey.YEAR, FieldKey.GENRE, FieldKey.COMPOSER, FieldKey.LYRICIST,
            FieldKey.RECORD_LABEL, FieldKey.MUSICBRAINZ_TRACK_ID, FieldKey.MUSICBRAINZ_RELEASEID,
            FieldKey.MUSICBRAINZ_RELEASE_GROUP_ID, FieldKey.MUSICBRAINZ_ARTISTID, FieldKey.COMMENT,
        )
    }

    private val supported = setOf("mp3", "m4a", "m4b", "mp4", "flac", "ogg", "oga", "wav", "wma", "aif", "aiff", "aifc", "dsf")

    fun canWrite(track: Track): Boolean = !track.mime.startsWith("video") && track.fileName.substringAfterLast('.', "").lowercase() in supported

    suspend fun write(
        track: Track,
        info: TrackInfo,
        album: AlbumInfo?,
        cover: ByteArray?,
        replaceExisting: Boolean,
        backup: ((Map<String, String>) -> Unit)? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = track.fileName.substringAfterLast('.', "").lowercase()
            require(ext in supported) { "Can't write tags to .$ext files" }
            val dir = File(context.cacheDir, "tagwork").apply { mkdirs() }
            val tmp = File(dir, "t${track.id}.$ext")
            try {
                copyIn(track, tmp)
                val originalSize = tmp.length()

                val af = AudioFileIO.read(tmp)
                val tag = af.tagOrCreateAndSetDefault
                if (backup != null) {
                    val orig = LinkedHashMap<String, String>()
                    for (k in BACKUP_KEYS) orig[k.name] = runCatching { tag.getFirst(k) }.getOrNull().orEmpty()
                    backup(orig)
                }
                fun set(key: FieldKey, value: String?) {
                    if (value.isNullOrBlank()) return
                    if (!replaceExisting && runCatching { tag.getFirst(key) }.getOrNull().orEmpty().isNotBlank()) return
                    runCatching { tag.setField(key, value) }
                }
                set(FieldKey.TITLE, info.title)
                set(FieldKey.ARTIST, info.artist)
                set(FieldKey.ALBUM, info.album)
                set(FieldKey.DISC_SUBTITLE, album?.discTitles?.get(info.discNumber))
                set(FieldKey.ALBUM_ARTIST, info.albumArtist)
                // a compilation: album artist "Various Artists" plus the compilation flag, as iTunes, MusicBee and
                // MusicBrainz Picard write it – so every player keeps the album together
                if (Text.norm(info.albumArtist) == "various artists") runCatching { tag.setField(FieldKey.IS_COMPILATION, "1") }
                set(FieldKey.TRACK, info.trackNumber.takeIf { it > 0 }?.toString())
                set(FieldKey.TRACK_TOTAL, info.trackTotal.takeIf { it > 0 }?.toString())
                set(FieldKey.DISC_NO, info.discNumber.takeIf { it > 0 }?.toString())
                set(FieldKey.DISC_TOTAL, info.discTotal.takeIf { it > 0 }?.toString())
                set(FieldKey.YEAR, info.year)
                set(FieldKey.GENRE, info.genre)
                set(FieldKey.COMPOSER, info.writers.filter { "compos" in it.role || "writer" in it.role }.joinToString(", ") { it.name })
                set(FieldKey.LYRICIST, info.writers.filter { "lyric" in it.role }.joinToString(", ") { it.name })
                set(FieldKey.RECORD_LABEL, album?.label)
                val fromMb = !info.releaseId.startsWith("discogs:")
                if (fromMb) set(FieldKey.MUSICBRAINZ_TRACK_ID, info.recordingId)
                if (fromMb) set(FieldKey.MUSICBRAINZ_RELEASEID, info.releaseId)
                set(FieldKey.MUSICBRAINZ_RELEASE_GROUP_ID, album?.releaseGroupId)
                set(FieldKey.MUSICBRAINZ_ARTISTID, album?.artistId)
                set(FieldKey.COMMENT, creditsComment(info))
                writePerformers(tag, info)

                if (cover != null && (replaceExisting || tag.firstArtwork == null)) {
                    runCatching {
                        val art = ArtworkFactory.getNew()
                        art.binaryData = cover
                        art.mimeType = "image/jpeg"
                        art.pictureType = 3 // front cover
                        tag.deleteArtworkField()
                        tag.setField(art)
                    }
                }
                af.commit()

                // Sanity check before touching the original
                val check = AudioFileIO.read(tmp)
                require(check.audioHeader != null && tmp.length() > originalSize / 2) { "Edited file failed verification" }

                replaceOriginal(track, tmp)
                track.path?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) }
                Unit
            } finally {
                tmp.delete(); safetyCopy(tmp).delete()
            }
        }
    }

    /** The file's own tag values (for the tag editor). */
    suspend fun read(track: Track, keys: List<FieldKey>): Map<FieldKey, String> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = track.fileName.substringAfterLast('.', "").lowercase()
            val tmp = File(File(context.cacheDir, "tagwork").apply { mkdirs() }, "read${track.id}.$ext")
            try {
                context.contentResolver.openInputStream(track.uri)!!.use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                val tag = AudioFileIO.read(tmp).tag ?: return@runCatching emptyMap()
                keys.associateWith { k -> runCatching { tag.getFirst(k) }.getOrNull().orEmpty() }
            } finally { tmp.delete() }
        }.getOrDefault(emptyMap())
    }

    /** Sets exactly these fields (a blank value clears the field), the way you typed them in the tag editor. */
    suspend fun edit(track: Track, fields: Map<FieldKey, String>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = track.fileName.substringAfterLast('.', "").lowercase()
            require(ext in supported) { "Can't write tags to .$ext files" }
            val tmp = File(File(context.cacheDir, "tagwork").apply { mkdirs() }, "e${track.id}.$ext")
            try {
                copyIn(track, tmp)
                val originalSize = tmp.length()
                val af = AudioFileIO.read(tmp)
                val tag = af.tagOrCreateAndSetDefault
                for ((k, v) in fields) runCatching { if (v.isBlank()) tag.deleteField(k) else tag.setField(k, v.trim()) }
                af.commit()
                val check = AudioFileIO.read(tmp)
                require(check.audioHeader != null && tmp.length() > originalSize / 2) { "Edited file failed verification" }
                replaceOriginal(track, tmp)
                track.path?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) }
                Unit
            } finally { tmp.delete(); safetyCopy(tmp).delete() }
        }
    }

    /** Put back the values saved before ClickWheel first wrote to this file. */
    suspend fun restore(track: Track, original: Map<String, String>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = track.fileName.substringAfterLast('.', "").lowercase()
            require(ext in supported) { "Can't write tags to .$ext files" }
            val dir = File(context.cacheDir, "tagwork").apply { mkdirs() }
            val tmp = File(dir, "r${track.id}.$ext")
            try {
                copyIn(track, tmp)
                val originalSize = tmp.length()
                val af = AudioFileIO.read(tmp)
                val tag = af.tagOrCreateAndSetDefault
                for ((name, value) in original) {
                    val key = runCatching { FieldKey.valueOf(name) }.getOrNull() ?: continue
                    runCatching { if (value.isBlank()) tag.deleteField(key) else tag.setField(key, value) }
                }
                runCatching { tag.deleteField(FieldKey.PERFORMER) }
                af.commit()
                val check = AudioFileIO.read(tmp)
                require(check.audioHeader != null && tmp.length() > originalSize / 2) { "Edited file failed verification" }
                replaceOriginal(track, tmp)
                track.path?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) }
                Unit
            } finally {
                tmp.delete(); safetyCopy(tmp).delete()
            }
        }
    }

    /** The untouched original, kept next to the working copy until the file has safely been replaced. */
    private fun safetyCopy(tmp: File) = File(tmp.parentFile, tmp.name + ".orig")

    /** Copies the file in to work on, plus an untouched copy – after checking there's room for both. */
    private fun copyIn(track: Track, tmp: File) {
        val dir = tmp.parentFile!!
        val size = runCatching {
            context.contentResolver.openFileDescriptor(track.uri, "r")?.use { it.statSize }
        }.getOrNull() ?: 0L
        if (size > 0 && dir.usableSpace < size * 2 + 20L * 1024 * 1024) error("Not enough free space on the phone to edit this file safely")
        context.contentResolver.openInputStream(track.uri)!!.use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
        tmp.copyTo(safetyCopy(tmp), overwrite = true)
    }

    /**
     * Puts the edited copy in place of the original. If that fails part-way (storage full, the app closed…), the
     * untouched original is written straight back, so a song is never left cut short.
     */
    private fun replaceOriginal(track: Track, edited: File) {
        fun put(src: File) {
            context.contentResolver.openFileDescriptor(track.uri, "rwt")!!.use { pfd ->
                FileOutputStream(pfd.fileDescriptor).use { out ->
                    src.inputStream().use { it.copyTo(out) }
                    out.flush(); runCatching { out.fd.sync() }
                }
            }
        }
        try {
            put(edited)
        } catch (e: Exception) {
            runCatching { put(safetyCopy(edited)) }
            throw e
        }
    }

    /**
     * A tagged copy of a song for sharing: everything NotesPlayer knows goes into the copy's tags (title, artist,
     * album, track, year, cover…); the original file isn't touched.
     */
    suspend fun taggedCopy(track: Track, dest: File, info: TrackInfo?, album: AlbumInfo?, cover: ByteArray?,
                           title: String, artist: String, albumTitle: String, albumArtist: String): File = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(track.uri)!!.use { input -> FileOutputStream(dest).use { input.copyTo(it) } }
        if (canWrite(track)) runCatching {
            val af = AudioFileIO.read(dest)
            val tag = af.tagOrCreateAndSetDefault
            fun set(key: FieldKey, value: String?) { if (!value.isNullOrBlank()) runCatching { tag.setField(key, value) } }
            set(FieldKey.TITLE, title); set(FieldKey.ARTIST, artist); set(FieldKey.ALBUM, albumTitle); set(FieldKey.ALBUM_ARTIST, albumArtist)
            if (info != null) {
                set(FieldKey.TRACK, info.trackNumber.takeIf { it > 0 }?.toString())
                set(FieldKey.TRACK_TOTAL, info.trackTotal.takeIf { it > 0 }?.toString())
                set(FieldKey.DISC_NO, info.discNumber.takeIf { it > 0 }?.toString())
                set(FieldKey.YEAR, info.year); set(FieldKey.GENRE, info.genre)
                set(FieldKey.COMPOSER, info.writers.filter { "compos" in it.role || "writer" in it.role }.joinToString(", ") { it.name })
                set(FieldKey.RECORD_LABEL, album?.label)
                set(FieldKey.COMMENT, creditsComment(info))
                writePerformers(tag, info)
            }
            if (cover != null && tag.firstArtwork == null) runCatching {
                val art = ArtworkFactory.getNew()
                art.binaryData = cover; art.mimeType = "image/jpeg"; art.pictureType = 3
                tag.setField(art)
            }
            af.commit()
        }
        dest
    }

    private fun writePerformers(tag: Tag, info: TrackInfo) {
        if (info.performers.isEmpty()) return
        runCatching { tag.deleteField(FieldKey.PERFORMER) }
        for (p in info.performers.take(30)) {
            runCatching { tag.addField(FieldKey.PERFORMER, "${p.name} (${p.role})") }
        }
    }

    private fun creditsComment(info: TrackInfo): String? {
        val parts = ArrayList<String>()
        if (info.performers.isNotEmpty()) parts += info.performers.joinToString("; ") { "${it.name} – ${it.role}" }
        parts += info.recordingNotes
        return parts.joinToString(" | ").take(900).ifBlank { null }
    }
}
