package com.clickwheel.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One spoken note on a song: where in the song you stopped to make it, and what you said. */
data class Note(val atMs: Long, val text: String, val madeAt: Long)

/**
 * Annotations: one notes file per song. Each time you stop the song to say something, the words (transcribed on
 * the phone) are added at that moment of the song, and the notes are always kept in song order, however you
 * recorded them. Kept in the app (backed up with everything else) and also as a readable text file in
 * Documents/NotesPlayer/Annotations/.
 */
class Annotations(private val context: Context) {
    private val dir = File(context.filesDir, "annotations")
    private val cache = HashMap<Long, List<Note>>()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private fun file(id: Long) = File(dir, "$id.json")

    @Synchronized
    fun notes(trackId: Long): List<Note> = cache.getOrPut(trackId) {
        runCatching {
            val a = JSONArray(file(trackId).readText())
            (0 until a.length()).map { a.getJSONObject(it) }.map { Note(it.optLong("at"), it.optString("text"), it.optLong("made")) }
        }.getOrDefault(emptyList()).sortedBy { it.atMs }
    }

    /** Songs that have notes. */
    @Synchronized
    fun songs(): List<Long> = dir.listFiles()?.mapNotNull { it.nameWithoutExtension.toLongOrNull() }?.filter { notes(it).isNotEmpty() }.orEmpty()

    @Synchronized
    fun add(trackId: Long, note: Note) = save(trackId, (notes(trackId) + note).sortedBy { it.atMs })

    @Synchronized
    fun remove(trackId: Long, madeAt: Long) = save(trackId, notes(trackId).filter { it.madeAt != madeAt })

    private fun save(trackId: Long, list: List<Note>) {
        dir.mkdirs()
        cache[trackId] = list
        if (list.isEmpty()) file(trackId).delete()
        else {
            val a = JSONArray()
            list.forEach { a.put(JSONObject().put("at", it.atMs).put("text", it.text).put("made", it.madeAt)) }
            val tmp = File(dir, "$trackId.json.tmp")
            tmp.writeText(a.toString())
            if (!tmp.renameTo(file(trackId))) { file(trackId).delete(); tmp.renameTo(file(trackId)) }
        }
        _version.value = _version.value + 1
    }

    /** The notes as text: "1:23  what you said". */
    fun text(trackId: Long, title: String, artist: String, album: String): String = buildString {
        append(title)
        if (artist.isNotBlank()) append(" – ").append(artist)
        if (album.isNotBlank()) append(" (").append(album).append(")")
        append("\n\n")
        for (n in notes(trackId)) append(clock(n.atMs)).append("  ").append(n.text.trim()).append("\n\n")
    }

    /** Writes (or rewrites) the song's notes file in Documents/NotesPlayer/Annotations/. Returns where. */
    fun export(trackId: Long, title: String, artist: String, album: String): String? = runCatching {
        val name = (if (artist.isNotBlank()) "$artist - $title" else title).replace(Regex("[\\\\/:*?\"<>|]"), "_").take(90) + ".txt"
        val body = text(trackId, title, artist, album).toByteArray()
        val rel = "${Environment.DIRECTORY_DOCUMENTS}/NotesPlayer/Annotations"
        if (Build.VERSION.SDK_INT >= 29) {
            val cr = context.contentResolver
            val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            // the file this app made last time (an app can see and rewrite its own files)
            val existing = cr.query(files, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf("$rel/", name), null)
                ?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(files, c.getLong(0)) else null }
            val uri = existing ?: cr.insert(files, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$rel/")
            }) ?: return@runCatching null
            cr.openOutputStream(uri, "wt")!!.use { it.write(body) }
        } else {
            @Suppress("DEPRECATION")
            val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "NotesPlayer/Annotations").apply { mkdirs() }
            File(d, name).writeBytes(body)
        }
        "Documents/NotesPlayer/Annotations/$name"
    }.getOrNull()

    companion object {
        fun clock(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}

/**
 * Section markers for the slow-downer, per song. Markers are kept in time order; each stretch between two
 * neighbouring markers is a section, lettered A, B, C… (two markers make section A, a third makes B, and so on).
 */
class Sections(context: Context) {
    private val file = File(context.filesDir, "sections.json")
    private val marks = HashMap<String, List<Long>>()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    init {
        runCatching {
            val o = JSONObject(file.readText())
            for (k in o.keys()) { val a = o.getJSONArray(k); marks[k] = (0 until a.length()).map { a.getLong(it) }.sorted() }
        }
    }

    @Synchronized fun of(mediaId: String?): List<Long> = mediaId?.let { marks[it] }.orEmpty()

    /** (letter, start, end) for each section of the song. */
    @Synchronized fun sections(mediaId: String?): List<Triple<Char, Long, Long>> =
        of(mediaId).zipWithNext().mapIndexed { i, (a, b) -> Triple(letter(i), a, b) }

    @Synchronized fun add(mediaId: String, ms: Long) {
        val l = of(mediaId)
        // a marker right on top of another (within half a second) is the same marker
        if (l.any { kotlin.math.abs(it - ms) < 500 }) return
        put(mediaId, (l + ms).sorted())
    }

    @Synchronized fun removeNear(mediaId: String, ms: Long) {
        val l = of(mediaId)
        val nearest = l.minByOrNull { kotlin.math.abs(it - ms) } ?: return
        put(mediaId, l - nearest)
    }

    @Synchronized fun clear(mediaId: String) = put(mediaId, emptyList())

    private fun put(mediaId: String, l: List<Long>) {
        if (l.isEmpty()) marks.remove(mediaId) else marks[mediaId] = l
        val o = JSONObject()
        marks.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        runCatching { file.writeText(o.toString()) }
        _version.value = _version.value + 1
    }

    companion object {
        fun letter(i: Int): Char = if (i < 26) 'A' + i else 'Z'
    }
}
