package com.clickwheel.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Everything NotesPlayer knows, in one file: identifications, liner notes, edits, favorites, playlists, voice memo
 * words, PDF notes, settings. Your music files themselves aren't in it (they stay where they are).
 * On a new phone: copy the music over, install NotesPlayer, Restore from a File – songs are matched up by folder,
 * name and length.
 */
object BackupFile {
    private const val MARK = "notesplayer-backup.txt"
    private val skip = setOf("recording") // a recording in progress
    /** Left over from when there was a paid version (up to 6.8). */
    private val notRestored = setOf("proBought", "pretendFree", "freeTags", "freeRecordings")

    fun write(c: Context, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { z ->
            z.putNextEntry(ZipEntry(MARK)); z.write("NotesPlayer backup\n".toByteArray()); z.closeEntry()
            val root = c.filesDir
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                val rel = f.relativeTo(root).path.replace('\\', '/')
                if (rel.substringBefore('/') in skip || rel == "last_crash.txt") return@forEach
                z.putNextEntry(ZipEntry("files/$rel")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
            // settings, with their types
            val sp = c.getSharedPreferences("clickwheel", Context.MODE_PRIVATE)
            val o = JSONObject()
            for ((k, v) in sp.all) {
                val t = when (v) {
                    is Boolean -> JSONArray().put("b").put(v); is Int -> JSONArray().put("i").put(v); is Long -> JSONArray().put("l").put(v)
                    is Float -> JSONArray().put("f").put(v.toDouble()); is String -> JSONArray().put("s").put(v)
                    is Set<*> -> JSONArray().put("set").put(JSONArray(v.map { it.toString() }))
                    else -> continue
                }
                o.put(k, t)
            }
            z.putNextEntry(ZipEntry("prefs.json")); z.write(o.toString().toByteArray()); z.closeEntry()
        }
    }

    /** Replaces everything with what's in the backup. False if it isn't a NotesPlayer backup. */
    fun read(c: Context, input: InputStream): Boolean {
        val tmp = File(c.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        var ok = false
        var prefs: String? = null
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name
                if (name.contains("..") || name.startsWith("/") || name.contains('\\')) continue
                when {
                    name == MARK -> ok = true
                    name == "prefs.json" -> prefs = z.readBytes().toString(Charsets.UTF_8)
                    name.startsWith("files/") && !e.isDirectory -> {
                        val f = File(tmp, name.removePrefix("files/")); f.parentFile?.mkdirs()
                        f.outputStream().use { z.copyTo(it) }
                    }
                }
            }
        }
        if (!ok) { tmp.deleteRecursively(); return false }
        // swap the data in
        val root = c.filesDir
        root.listFiles()?.filter { it.name !in skip }?.forEach { it.deleteRecursively() }
        tmp.copyRecursively(root, overwrite = true)
        tmp.deleteRecursively()
        prefs?.let { p ->
            val o = JSONObject(p)
            val sp = c.getSharedPreferences("clickwheel", Context.MODE_PRIVATE)
            val e = sp.edit().clear()
            for (k in o.keys()) {
                if (k in notRestored) continue
                val a = o.getJSONArray(k)
                when (a.getString(0)) {
                    "b" -> e.putBoolean(k, a.getBoolean(1)); "i" -> e.putInt(k, a.getInt(1)); "l" -> e.putLong(k, a.getLong(1))
                    "f" -> e.putFloat(k, a.getDouble(1).toFloat()); "s" -> e.putString(k, a.getString(1))
                    "set" -> e.putStringSet(k, a.getJSONArray(1).let { s -> (0 until s.length()).map { s.getString(it) }.toSet() })
                }
            }
            e.commit()
        }
        return true
    }
}
