package com.clickwheel.app.rec

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A voice memo: its sound in the library and what was said. */
data class Memo(val title: String, val text: String, val at: Long, val fileName: String, val durationMs: Long)

/**
 * Turns a finished take into files in the music library:
 *  - music: cut into songs where the music stops (if asked) and wherever you pressed ▶▶; a song that starts
 *    with someone talking ("this one's called Stella by Starlight") is titled from what they said;
 *  - voice memo: transcribed on the phone, titled with its first sentence, and the words saved as a text file.
 * Everything goes to Music/NotesPlayer Recordings/…, transcripts to Documents/NotesPlayer/Voice Memos/.
 */
class TakeSaver(private val context: Context, private val transcriber: Transcriber, private val polishOn: () -> Boolean = { true }) {

    class Saved(val album: String, val titles: List<String>, val memo: Memo?, val note: String?)

    private val memoFile = File(context.filesDir, "memos.json")

    fun memos(): List<Memo> = runCatching {
        val a = JSONArray(memoFile.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Memo(it.optString("title"), it.optString("text"), it.optLong("at"), it.optString("file"), it.optLong("ms"))
        }
    }.getOrDefault(emptyList()).sortedByDescending { it.at }

    private fun addMemo(m: Memo) {
        val a = JSONArray()
        (memos() + m).forEach { a.put(JSONObject().put("title", it.title).put("text", it.text).put("at", it.at).put("file", it.fileName).put("ms", it.durationMs)) }
        memoFile.writeText(a.toString())
    }

    fun forgetMemo(at: Long) {
        val a = JSONArray()
        memos().filter { it.at != at }.forEach { a.put(JSONObject().put("title", it.title).put("text", it.text).put("at", it.at).put("file", it.fileName).put("ms", it.durationMs)) }
        memoFile.writeText(a.toString())
    }

    suspend fun save(take: Take, log: (String) -> Unit): Saved {
        val stamp = SimpleDateFormat("yyyy-MM-dd h.mm a", Locale.US).format(Date(take.startedAt))
        // Automatic: mostly talking (and no songs marked) is a voice memo; anything with music is music
        val memo = when (take.mode) {
            RecMode.VOICE -> true
            RecMode.MUSIC -> false
            // a short recording with a fair amount of talking is a memo too (a phone mic often hears
            // background music or a TV, which used to turn memos into "music" and file them elsewhere)
            RecMode.AUTO -> take.marks.isEmpty() && (Analysis.mostlySpeech(take.frames) ||
                (take.durationMs < 10 * 60_000L && Analysis.speechShare(take.frames) >= 0.3))
        }
        // polishing is a nicety: if it fails, the recording is saved as it is
        val polished = runCatching { polish(take, memo, log) }.getOrNull()
        val t = if (polished != null) Take(take.mode, polished, take.pcm16, take.frames, take.marks, take.durationMs, take.startedAt, take.split, take.peak) else take
        return try {
            if (memo) saveMemo(t, stamp, log) else saveMusic(t, stamp, log)
        } catch (e: Exception) {
            // never lose a recording: if anything above failed, the sound itself still goes into the library
            runCatching { insertAudio(take.audio, "Music/NotesPlayer Recordings", "Recording $stamp.m4a", "Recording $stamp") }
            throw e
        } finally { polished?.delete() }
    }

    /** EQ and level, automatically (Settings › Polish Recordings). Null if off or it didn't work. */
    private fun polish(take: Take, voice: Boolean, log: (String) -> Unit): File? {
        if (!polishOn()) return null
        log("Polishing the sound…")
        val out = File(context.cacheDir, "polished.m4a").apply { delete() }
        var shown = -1
        val ok = Polish.process(take.audio, out, voice, take.frames, take.peak) { f ->
            val pct = (f * 100).toInt() / 5 * 5
            if (pct != shown) { shown = pct; log("Polishing the sound… $pct%") }
        }
        return out.takeIf { ok && it.length() > 1000 }.also { if (it == null) out.delete() }
    }

    private suspend fun saveMemo(take: Take, stamp: String, log: (String) -> Unit): Saved {
        log("Writing down what was said…")
        val heard = runCatching { transcriber.transcribe(take.pcm16, 0, take.durationMs) }
            .getOrElse { Transcriber.Outcome.Failed(it.message ?: "the speech recognizer failed") }
        val text = (heard as? Transcriber.Outcome.Text)?.text?.trim().orEmpty()
        val title = Analysis.titleFromSpeech(text) ?: "Voice Memo $stamp"
        val file = safe(title).let { if (it.length > 60) it.take(60) else it } + " ($stamp).m4a"
        log("Saving \"$title\"…")
        tag(take.audio, title, "Voice Memos", "Voice Memos", 0)
        val actual = insertAudio(take.audio, "Music/NotesPlayer Recordings/Voice Memos", file, title) ?: file
        val note = (heard as? Transcriber.Outcome.Failed)?.why
        val words = text.ifBlank { "(no words recognised${note?.let { " – $it" } ?: ""})" }
        val m = Memo(title, words, take.startedAt, actual, take.durationMs)
        addMemo(m)
        insertText("Documents/NotesPlayer/Voice Memos", NameAndExt(file).base + ".txt", "$title\n$stamp\n\n$words\n")
        return Saved("Voice Memos", listOf(title), m, note?.let { "Couldn't transcribe: $it" })
    }

    private suspend fun saveMusic(take: Take, stamp: String, log: (String) -> Unit): Saved {
        val album = "Recording $stamp"
        log("Finding where the songs start…")
        val auto = if (take.split) Analysis.splitPoints(take.frames) else emptyList()
        // your own ▶▶ marks always count; an automatic cut within 20 s of one is the same cut
        val cuts = (take.marks + auto.filter { a -> take.marks.none { kotlin.math.abs(it - a) < 20_000 } })
            .filter { it in 5_000..(take.durationMs - 5_000) }.sorted()
            .fold(ArrayList<Long>()) { acc, c -> if (acc.isEmpty() || c - acc.last() >= 20_000) acc += c; acc }
        val bounds = listOf(0L) + cuts + take.durationMs
        val parts = bounds.zipWithNext()
        val titles = ArrayList<String>()
        var failedWhy: String? = null
        for ((i, p) in parts.withIndex()) {
            val (from, to) = p
            log(if (parts.size > 1) "Song ${i + 1} of ${parts.size}…" else "Saving…")
            // someone announcing the song (or you saying what it is) at the start: that's its name
            var title: String? = null
            Analysis.speechIntro(take.frames, from, to)?.let { (s, e) ->
                when (val r = transcriber.transcribe(take.pcm16, s, e)) {
                    is Transcriber.Outcome.Text -> title = Analysis.titleFromSpeech(r.text, max = 60)
                    is Transcriber.Outcome.Failed -> failedWhy = r.why
                }
            }
            val name = title ?: if (parts.size > 1) "Track ${i + 1}" else "Recording $stamp"
            titles += name
            val out = if (parts.size == 1) take.audio else File(context.cacheDir, "part$i.m4a").also { AacCut.cut(take.audio, it, from, to) }
            tag(out, name, "My Recordings", album, if (parts.size > 1) i + 1 else 0)
            val file = (if (parts.size > 1) "%02d ".format(i + 1) else "") + safe(name).take(60) + ".m4a"
            insertAudio(out, "Music/NotesPlayer Recordings/${safe(album)}", file, name)
            if (out != take.audio) out.delete()
        }
        return Saved(album, titles, null, failedWhy?.let { "Song names weren't transcribed: $it" })
    }

    private class NameAndExt(name: String) { val base = name.substringBeforeLast('.') }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "Recording" }

    private fun tag(f: File, title: String, artist: String, album: String, track: Int) = runCatching {
        val af = org.jaudiotagger.audio.AudioFileIO.read(f)
        val t = af.tagOrCreateAndSetDefault
        t.setField(org.jaudiotagger.tag.FieldKey.TITLE, title)
        t.setField(org.jaudiotagger.tag.FieldKey.ARTIST, artist)
        t.setField(org.jaudiotagger.tag.FieldKey.ALBUM_ARTIST, artist)
        t.setField(org.jaudiotagger.tag.FieldKey.ALBUM, album)
        if (track > 0) t.setField(org.jaudiotagger.tag.FieldKey.TRACK, track.toString())
        af.commit()
    }

    /** Adds the file to the music library; returns the name it really got (Android adds " (1)" to a clash). */
    private fun insertAudio(src: File, relDir: String, name: String, title: String): String? {
        val cr = context.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relDir/")
                put(MediaStore.MediaColumns.TITLE, title)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: error("couldn't add the recording to the music library")
            try {
                cr.openOutputStream(uri)!!.use { o -> src.inputStream().use { it.copyTo(o) } }
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                runCatching { cr.delete(uri, null, null) }
                throw e
            }
            return runCatching {
                cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: name
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStorageDirectory(), relDir).apply { mkdirs() }
            val dest = File(dir, name)
            src.copyTo(dest, overwrite = true)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), null, null)
            return name
        }
    }

    private fun insertText(relDir: String, name: String, text: String) = runCatching {
        val cr = context.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relDir/")
            }
            val uri = cr.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return@runCatching
            cr.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStorageDirectory(), relDir).apply { mkdirs() }
            File(dir, name).writeText(text)
        }
    }
}
