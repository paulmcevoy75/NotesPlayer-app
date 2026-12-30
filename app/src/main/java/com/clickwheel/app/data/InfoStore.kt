package com.clickwheel.app.data

import android.content.Context
import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.TrackInfo
import com.clickwheel.app.model.albumInfoFromJson
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.toJson
import com.clickwheel.app.model.trackInfoFromJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The "information files": one JSON per track and per album, kept in the app's private storage. */
class InfoStore(context: Context) {
    private val root = File(context.filesDir, "info")
    private val tracksDir = File(root, "tracks")
    private val albumsDir = File(root, "albums")
    /** Left by the old tagging engine (before 6.3): deleted by [clearAll]. */
    private val oldFiles = listOf("folders.json", "guesses.json", "rejected.json").map { File(root, it) }
    private val writtenFile = File(root, "written.json")
    private val backupsDir = File(root, "tag-backups")
    private val written = java.util.Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())

    private val tracks = ConcurrentHashMap<Long, TrackInfo>()
    private val albums = ConcurrentHashMap<String, AlbumInfo>()

    /** Bumped on every change so the UI can recompute. */
    val version = MutableStateFlow(0)

    private fun bump() { version.value = version.value + 1 }

    suspend fun load() = withContext(Dispatchers.IO) {
        tracksDir.mkdirs(); albumsDir.mkdirs()
        tracksDir.listFiles()?.forEach { f ->
            runCatching { trackInfoFromJson(JSONObject(f.readText())) }.getOrNull()?.let { tracks[it.trackId] = it }
        }
        albumsDir.listFiles()?.forEach { f ->
            runCatching { albumInfoFromJson(JSONObject(f.readText())) }.getOrNull()?.let { albums[it.releaseId] = it }
        }
        if (writtenFile.exists()) runCatching {
            val a = JSONArray(writtenFile.readText())
            for (i in 0 until a.length()) written += a.getLong(i)
        }
        // Files saved by older versions (before this list existed)
        tracks.values.filter { it.tagsWritten }.forEach { written += it.trackId }
        bump()
    }

    fun track(id: Long): TrackInfo? = tracks[id]
    fun album(id: String?): AlbumInfo? = id?.let { albums[it] }

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    @Synchronized
    fun putAlbum(a: AlbumInfo) {
        albumsDir.mkdirs(); albums[a.releaseId] = a
        writeAtomic(File(albumsDir, "${a.releaseId}.json"), a.toJson().toString()); bump()
    }

    @Synchronized
    fun putTrack(t: TrackInfo) {
        tracksDir.mkdirs(); tracks[t.trackId] = t
        writeAtomic(File(tracksDir, "${t.trackId}.json"), t.toJson().toString()); bump()
    }

    /** Forget what was found for files that no longer exist. */
    @Synchronized
    fun forgetTracks(ids: Collection<Long>) {
        for (id in ids) { tracks.remove(id); File(tracksDir, "$id.json").delete() }
        bump()
    }

    /**
     * Forget every identification (tracks, albums, and the old engine's folder results, guesses and rejections).
     * Keeps the tag backups and the list of files NotesPlayer has written to, so the original tags can still be put back.
     */
    @Synchronized
    fun clearAll() {
        tracks.clear(); albums.clear()
        tracksDir.listFiles()?.forEach { it.delete() }
        albumsDir.listFiles()?.forEach { it.delete() }
        oldFiles.forEach { it.delete() }
        bump()
    }

    /** True if ClickWheel has ever written tags into this file (so its tags are our guesses, not originals). */
    fun wasWritten(id: Long): Boolean = id in written

    fun hasBackup(id: Long): Boolean = File(backupsDir, "$id.json").exists()

    /** Saves the file's original tags the first time only, so undo always goes back to the very start. */
    fun saveBackupIfMissing(id: Long, values: Map<String, String>) {
        backupsDir.mkdirs()
        val f = File(backupsDir, "$id.json")
        if (f.exists()) return
        val o = JSONObject()
        values.forEach { (k, v) -> o.put(k, v) }
        writeAtomic(f, o.toString())
    }

    fun backup(id: Long): Map<String, String>? {
        val f = File(backupsDir, "$id.json")
        if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText())
            o.keys().asSequence().associateWith { o.optString(it) }
        }.getOrNull()
    }

    @Synchronized
    fun markRestored(ids: Collection<Long>) {
        for (id in ids) {
            written.remove(id)
            File(backupsDir, "$id.json").delete()
            val t = tracks[id] ?: continue
            val u = t.copy(tagsWritten = false)
            tracks[id] = u
            writeAtomic(File(tracksDir, "$id.json"), u.toJson().toString())
        }
        saveWritten()
        bump()
    }

    /**
     * Tags you typed yourself (Edit Tags / Tag All Songs) are yours: from now on the file's tags are trusted as
     * clues and for the library again. The original-tag backups stay, so Undo Saved Tags still works.
     */
    @Synchronized
    fun markUserTagged(ids: Collection<Long>) {
        var changed = false
        for (id in ids) {
            if (written.remove(id)) changed = true
            val t = tracks[id] ?: continue
            if (t.tagsWritten) {
                val u = t.copy(tagsWritten = false)
                tracks[id] = u
                writeAtomic(File(tracksDir, "$id.json"), u.toJson().toString())
                changed = true
            }
        }
        if (changed) { saveWritten(); bump() }
    }

    private fun saveWritten() {
        val a = JSONArray()
        written.forEach { a.put(it) }
        writeAtomic(writtenFile, a.toString())
    }

    @Synchronized
    fun markWritten(ids: Collection<Long>) {
        written.addAll(ids)
        saveWritten()
        for (id in ids) {
            val t = tracks[id] ?: continue
            val u = t.copy(tagsWritten = true)
            tracks[id] = u
            writeAtomic(File(tracksDir, "$id.json"), u.toJson().toString())
        }
        bump()
    }
}
