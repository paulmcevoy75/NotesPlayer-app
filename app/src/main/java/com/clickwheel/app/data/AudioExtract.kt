package com.clickwheel.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import com.clickwheel.app.model.Track
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Turns a song that was saved as a video (an .mp4 with only a still picture) into a normal audio file (.m4a).
 * The sound is copied exactly as it is – not re-encoded – so nothing is lost, and the file gets smaller.
 * The still picture becomes the cover art, and title / artist / album go into the new file's tags.
 */
object AudioExtract {
    sealed class Outcome {
        class Done(val newName: String) : Outcome()
        class Failed(val why: String) : Outcome()
    }

    fun toM4a(c: Context, t: Track): Outcome {
        val tmp = File(c.cacheDir, "extract-${t.id}.m4a").apply { delete() }
        val ex = MediaExtractor()
        var mux: MediaMuxer? = null
        var started = false
        try {
            ex.setDataSource(c, t.uri, null)
            val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return Outcome.Failed("no sound in it")
            val fmt = ex.getTrackFormat(ti)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            // an .m4a can hold AAC as it is; anything else would have to be re-encoded (and lose a little)
            if (mime != MediaFormat.MIMETYPE_AUDIO_AAC) return Outcome.Failed("its sound is ${mime.removePrefix("audio/")}, not AAC – it can't be moved into an .m4a without re-encoding")
            ex.selectTrack(ti)
            mux = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val out = mux.addTrack(fmt)
            mux.start(); started = true
            val buf = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(out, buf, info)
                ex.advance()
            }
        } catch (e: Exception) {
            tmp.delete(); return Outcome.Failed(e.message ?: "couldn't read it")
        } finally {
            runCatching { if (started) mux?.stop() }; runCatching { mux?.release() }; runCatching { ex.release() }
        }

        // tags and the picture as cover art
        val cover = runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(c, t.uri)
                r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { bm ->
                    ByteArrayOutputStream().also { bm.compress(Bitmap.CompressFormat.JPEG, 90, it); bm.recycle() }.toByteArray()
                }
            } finally { r.release() }
        }.getOrNull()
        runCatching {
            val af = org.jaudiotagger.audio.AudioFileIO.read(tmp)
            val tag = af.tagOrCreateAndSetDefault
            val title = t.title.ifBlank { t.fileName.substringBeforeLast('.') }
            tag.setField(org.jaudiotagger.tag.FieldKey.TITLE, title)
            if (t.artist.isNotBlank()) tag.setField(org.jaudiotagger.tag.FieldKey.ARTIST, t.artist)
            if (t.album.isNotBlank()) tag.setField(org.jaudiotagger.tag.FieldKey.ALBUM, t.album)
            if (cover != null) {
                val art = org.jaudiotagger.tag.images.ArtworkFactory.getNew()
                art.binaryData = cover; art.mimeType = "image/jpeg"; art.pictureType = 3
                tag.setField(art)
            }
            af.commit()
        }

        // next to the original, same name, .m4a
        val name = t.fileName.substringBeforeLast('.') + ".m4a"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                // Android only lets audio files live under Music, Podcasts, Ringtones… – a video in Movies/ or
                // Download/ gets its audio file under Music/ with the same folder name
                val top = t.folder.substringBefore('/')
                val allowed = setOf("Music", "Podcasts", "Ringtones", "Alarms", "Notifications", "Audiobooks", "Recordings")
                val folder = if (allowed.any { it.equals(top, ignoreCase = true) }) t.folder else "Music/" + t.folder
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = c.contentResolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                    ?: return Outcome.Failed("couldn't add the new file")
                try {
                    c.contentResolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
                    c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                } catch (e: Exception) {
                    // don't leave a half-written, hidden file behind
                    runCatching { c.contentResolver.delete(uri, null, null) }
                    throw e
                }
            } else {
                val dir = File(t.path ?: return Outcome.Failed("unknown folder")).parentFile ?: return Outcome.Failed("unknown folder")
                val dest = File(dir, name)
                tmp.copyTo(dest, overwrite = false)
                android.media.MediaScannerConnection.scanFile(c, arrayOf(dest.absolutePath), null, null)
            }
            Outcome.Done(name)
        } catch (e: Exception) {
            Outcome.Failed(e.message ?: "couldn't save it")
        } finally { tmp.delete() }
    }
}
