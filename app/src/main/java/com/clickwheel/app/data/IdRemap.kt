package com.clickwheel.app.data

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Keeps what NotesPlayer knows about each song (identifications, edits, favorites, playlists, notes…) attached to
 * the right file when Android numbers the files differently: on a new phone, after reinstalling, or when the phone
 * rebuilds its media index. Everything is stored under Android's file number; this remembers each number's
 * folder, file name and length, and when the numbers change, moves everything over to the new ones.
 *
 * Runs at start-up, before anything else reads the data.
 */
object IdRemap {
    private fun mapFile(c: Context) = File(c.filesDir, "idmap.json")

    /** "Music/Django/01 Minor Swing.mp3" and the length in seconds, per file number. */
    private data class Key(val path: String, val name: String, val secs: Long)

    @Suppress("DEPRECATION")
    private fun current(c: Context): Map<Long, Key> {
        val out = HashMap<Long, Key>()
        val hasRel = Build.VERSION.SDK_INT >= 29
        for (base in listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) runCatching {
            val cols = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA, "duration")
            if (hasRel) cols += MediaStore.MediaColumns.RELATIVE_PATH
            c.contentResolver.query(base, cols.toTypedArray(), null, null, null)?.use { cur ->
                val iRel = if (hasRel) cur.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                val iData = cur.getColumnIndex(MediaStore.MediaColumns.DATA)
                val iDur = cur.getColumnIndex("duration")
                while (cur.moveToNext()) {
                    val id = cur.getLong(0)
                    val name = cur.getString(1).orEmpty()
                    val rel = if (iRel >= 0) cur.getString(iRel).orEmpty() else
                        (if (iData >= 0) cur.getString(iData).orEmpty() else "").substringBeforeLast('/').replace(Regex("^/storage/[^/]+/(\\d+/)?"), "") + "/"
                    out[id] = Key(rel.lowercase(), name.lowercase(), if (iDur >= 0) cur.getLong(iDur) / 1000 else 0)
                }
            }
        }
        return out
    }

    /** Called at start-up (needs permission to read music). True if anything was moved to new numbers. */
    fun run(c: Context): Boolean {
        val now = current(c)
        if (now.isEmpty()) return false
        var changed = false
        val f = mapFile(c)
        val old: Map<Long, Key> = runCatching {
            val o = JSONObject(f.readText())
            o.keys().asSequence().associate { k -> val v = o.getJSONArray(k); k.toLong() to Key(v.getString(0), v.getString(1), v.getLong(2)) }
        }.getOrDefault(emptyMap())
        if (old.isNotEmpty()) {
            // file number then -> file number now: same folder and name; failing that, same name and length (moved)
            val byPath = now.entries.associateBy({ it.value.path + "|" + it.value.name }, { it.key })
            val byNameLen = now.entries.groupBy({ it.value.name + "|" + it.value.secs }, { it.key }).filterValues { it.size == 1 }.mapValues { it.value[0] }
            val map = HashMap<Long, Long>()
            for ((id, k) in old) {
                if (now[id] == k) continue // unchanged
                val to = byPath[k.path + "|" + k.name] ?: byNameLen[k.name + "|" + k.secs] ?: continue
                if (to != id) map[id] = to
            }
            if (map.isNotEmpty()) { apply(c, map); changed = true }
        }
        // remember today's numbers for next time (only when something changed: this runs at every start)
        if (changed || old != now) runCatching {
            val o = JSONObject()
            now.forEach { (id, k) -> o.put(id.toString(), JSONArray().put(k.path).put(k.name).put(k.secs)) }
            f.writeText(o.toString())
        }
        return changed
    }

    /** Moves everything stored under old file numbers to the new ones. */
    private fun apply(c: Context, map: Map<Long, Long>) {
        fun m(id: Long) = map[id] ?: id
        val info = File(c.filesDir, "info")
        // one file per identified song
        File(info, "tracks").listFiles()?.let { files ->
            val moved = files.mapNotNull { f -> f.nameWithoutExtension.toLongOrNull()?.let { it to f } }.filter { it.first in map }
            for ((id, f) in moved) runCatching {
                val o = JSONObject(f.readText()).put("trackId", m(id))
                val dest = File(f.parentFile, "${m(id)}.json.new")
                dest.writeText(o.toString()); f.delete()
            }
            File(info, "tracks").listFiles()?.filter { it.name.endsWith(".json.new") }?.forEach { it.renameTo(File(it.parentFile, it.name.removeSuffix(".new"))) }
        }
        File(info, "tag-backups").listFiles()?.let { files ->
            files.mapNotNull { f -> f.nameWithoutExtension.toLongOrNull()?.let { it to f } }.filter { it.first in map }
                .forEach { (id, f) -> f.renameTo(File(f.parentFile, "${m(id)}.json.new")) }
            File(info, "tag-backups").listFiles()?.filter { it.name.endsWith(".json.new") }?.forEach { it.renameTo(File(it.parentFile, it.name.removeSuffix(".new"))) }
        }
        rewrite(File(info, "written.json")) { t -> JSONArray(t).let { a -> JSONArray((0 until a.length()).map { m(a.getLong(it)) }).toString() } }
        rewrite(File(info, "guesses.json")) { t ->
            JSONArray(t).also { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { o -> o.put("trackId", m(o.optLong("trackId"))) } }.toString()
        }
        rewrite(File(info, "rejected.json")) { t ->
            JSONArray(t).let { a -> JSONArray((0 until a.length()).map { i -> a.getString(i).let { s -> "${m(s.substringBefore('|').toLongOrNull() ?: 0)}|${s.substringAfter('|')}" } }).toString() }
        }
        rewrite(File(c.filesDir, "playlists.json")) { t ->
            JSONArray(t).also { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                val ts = o.optJSONArray("tracks") ?: return@let
                o.put("tracks", JSONArray((0 until ts.length()).map { m(ts.getLong(it)) }))
            } }.toString()
        }
        rewrite(File(c.filesDir, "pdf_notes.json")) { t ->
            val o = JSONObject(t)
            for (part in listOf("tracks", "overviews", "credits")) {
                val src = o.optJSONObject(part) ?: continue
                val dst = JSONObject()
                for (k in src.keys()) dst.put(m(k.toLong()).toString(), src.get(k))
                o.put(part, dst)
            }
            o.toString()
        }
        // listening history: the song number is the third field of each line
        rewrite(File(c.filesDir, "history.log")) { t ->
            t.lineSequence().filter { it.isNotBlank() }.joinToString("\n", postfix = "\n") { line ->
                val f = line.split('\t').toMutableList()
                if (f.size > 2) f[2].toLongOrNull()?.let { f[2] = m(it).toString() }
                f.joinToString("\t")
            }
        }
        // album progress dots
        rewrite(File(c.filesDir, "progress.json")) { t ->
            val o = JSONObject(t)
            for (k in o.keys()) o.getJSONObject(k).optJSONArray("dots")?.let { a ->
                o.getJSONObject(k).put("dots", JSONArray((0 until a.length()).map { m(a.getLong(it)) }))
            }
            o.toString()
        }
        // where long tracks were stopped, and slow-downer section markers (by song number)
        for (name in listOf("resume.json", "sections.json")) rewrite(File(c.filesDir, name)) { t ->
            val o = JSONObject(t); val d = JSONObject()
            for (k in o.keys()) d.put(k.toLongOrNull()?.let { m(it).toString() } ?: k, o.get(k))
            d.toString()
        }
        // spoken notes: one file per song
        File(c.filesDir, "annotations").listFiles()?.let { files ->
            files.mapNotNull { f -> f.nameWithoutExtension.toLongOrNull()?.let { it to f } }.filter { it.first in map && it.second.extension == "json" }
                .forEach { (id, f) -> f.renameTo(File(f.parentFile, "${m(id)}.json.new")) }
            File(c.filesDir, "annotations").listFiles()?.filter { it.name.endsWith(".json.new") }?.forEach { it.renameTo(File(it.parentFile, it.name.removeSuffix(".new"))) }
        }
        // settings that hold song numbers
        val sp = c.getSharedPreferences("clickwheel", Context.MODE_PRIVATE)
        val e = sp.edit()
        sp.getStringSet("favorites", null)?.let { set -> e.putStringSet("favorites", set.map { s -> s.toLongOrNull()?.let { m(it).toString() } ?: s }.toSet()) }
        sp.getString("songEdits", null)?.let { s -> runCatching {
            val o = JSONObject(s); val d = JSONObject()
            for (k in o.keys()) d.put(m(k.toLong()).toString(), o.get(k))
            e.putString("songEdits", d.toString())
        } }
        sp.getString("aaEdits", null)?.let { s -> runCatching {
            val o = JSONObject(s); val d = JSONObject()
            for (k in o.keys()) d.put(m(k.toLong()).toString(), o.get(k))
            e.putString("aaEdits", d.toString())
        } }
        sp.getString("songPlaces", null)?.let { s -> runCatching {
            val o = JSONObject(s); val d = JSONObject()
            for (k in o.keys()) d.put(m(k.toLong()).toString(), o.get(k))
            e.putString("songPlaces", d.toString())
        } }
        sp.getLong("lastTrack", -1L).takeIf { it in map }?.let { e.putLong("lastTrack", m(it)) }
        for ((k, v) in sp.all) {
            val pre = listOf("yt_", "ytq_", "ytx_").firstOrNull { k.startsWith(it) } ?: continue
            val id = k.removePrefix(pre).toLongOrNull() ?: continue
            if (id !in map) continue
            e.remove(k)
            when (v) { is String -> e.putString("$pre${m(id)}", v); is Boolean -> e.putBoolean("$pre${m(id)}", v) }
        }
        e.commit()
    }

    private fun rewrite(f: File, change: (String) -> String) {
        if (!f.exists()) return
        runCatching { val t = f.readText(); f.writeText(change(t)) }
    }
}
