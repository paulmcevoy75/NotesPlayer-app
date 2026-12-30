package com.clickwheel.app.data

import android.content.Context
import com.clickwheel.app.model.Credit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Liner notes read out of a PDF (a booklet, a book): per song, plus an overview of the whole set. */
data class PdfNote(val source: String, val text: String)

class PdfNotes(context: Context) {
    private val file = File(context.filesDir, "pdf_notes.json")
    private val tracks = HashMap<Long, MutableList<PdfNote>>()
    private val overviews = HashMap<Long, MutableList<PdfNote>>()
    /** Who plays on a song, from a booklet (shown when the song's own info has no line-up). */
    private val credits = HashMap<Long, Pair<String, List<Credit>>>()
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    init {
        runCatching {
            val o = JSONObject(file.readText())
            // long texts shared by many songs are stored once ("blobs") and referred to by number
            val blobs = o.optJSONArray("blobs")
            fun read(key: String, into: HashMap<Long, MutableList<PdfNote>>) {
                val m = o.optJSONObject(key) ?: return
                for (k in m.keys()) {
                    val a = m.optJSONArray(k) ?: continue
                    into[k.toLong()] = (0 until a.length()).map { a.getJSONObject(it) }.map { n ->
                        val text = if (n.has("b") && blobs != null) blobs.optString(n.optInt("b")) else n.optString("text")
                        PdfNote(n.optString("source"), text)
                    }.toMutableList()
                }
            }
            read("tracks", tracks); read("overviews", overviews)
            o.optJSONObject("credits")?.let { m ->
                for (k in m.keys()) {
                    val c = m.getJSONObject(k)
                    val a = c.optJSONArray("people") ?: continue
                    credits[k.toLong()] = c.optString("source") to (0 until a.length()).map { i -> a.getJSONArray(i).let { Credit(it.getString(0), it.getString(1)) } }
                }
            }
        }
    }

    @Synchronized fun forTrack(id: Long): List<PdfNote> = tracks[id].orEmpty().toList()
    @Synchronized fun overviewFor(id: Long): List<PdfNote> = overviews[id].orEmpty().toList()
    @Synchronized fun creditsFor(id: Long): List<Credit> = credits[id]?.second.orEmpty()
    @Synchronized fun has(id: Long) = tracks.containsKey(id) || overviews.containsKey(id)
    @Synchronized fun hasFrom(id: Long, source: String) = tracks[id]?.any { it.source == source } == true

    /** Saves what one PDF said (replacing anything earlier from the same PDF). */
    @Synchronized fun put(source: String, perTrack: Map<Long, String>, overview: String?, scope: Collection<Long>) {
        for ((id, text) in perTrack) {
            val l = tracks.getOrPut(id) { ArrayList() }
            l.removeAll { it.source == source }
            if (text.isNotBlank()) l += PdfNote(source, text.trim())
        }
        if (!overview.isNullOrBlank()) for (id in scope) {
            val l = overviews.getOrPut(id) { ArrayList() }
            l.removeAll { it.source == source }
            l += PdfNote(source, overview.trim())
        }
        save()
    }

    /**
     * A booklet read song by song: notes per song, an overview per song (its disc's – shared texts are stored
     * once), and who plays. Replaces everything earlier from [replaces].
     */
    @Synchronized fun putBooklet(source: String, replaces: Collection<String>, perTrack: Map<Long, String>,
                                 overview: Map<Long, String>, people: Map<Long, List<Credit>>) {
        val gone = replaces.toSet() + source
        tracks.values.forEach { l -> l.removeAll { it.source in gone } }
        overviews.values.forEach { l -> l.removeAll { it.source in gone } }
        credits.entries.removeAll { it.value.first in gone }
        val shared = HashMap<String, String>()
        for ((id, text) in perTrack) if (text.isNotBlank()) tracks.getOrPut(id) { ArrayList() } += PdfNote(source, text.trim())
        for ((id, text) in overview) if (text.isNotBlank()) {
            val t = shared.getOrPut(text) { text.trim() } // one String per distinct text, so it's saved once
            overviews.getOrPut(id) { ArrayList() } += PdfNote(source, t)
        }
        for ((id, c) in people) if (c.isNotEmpty()) credits[id] = source to c
        save()
    }

    @Synchronized fun forgetSource(source: String) {
        tracks.values.forEach { l -> l.removeAll { it.source == source } }
        overviews.values.forEach { l -> l.removeAll { it.source == source } }
        credits.entries.removeAll { it.value.first == source }
        save()
    }

    @Synchronized fun sources(): List<String> =
        (tracks.values.flatten() + overviews.values.flatten()).map { it.source }.distinct().sorted()

    private fun save() {
        val o = JSONObject()
        val blobs = JSONArray()
        val blobIndex = HashMap<String, Int>()
        fun write(m: HashMap<Long, MutableList<PdfNote>>) = JSONObject().also { j ->
            for ((k, l) in m) if (l.isNotEmpty()) j.put(k.toString(), JSONArray().also { a ->
                l.forEach { n ->
                    val e = JSONObject().put("source", n.source)
                    if (n.text.length > 400) e.put("b", blobIndex.getOrPut(n.text) { blobs.put(n.text); blobs.length() - 1 })
                    else e.put("text", n.text)
                    a.put(e)
                }
            })
        }
        o.put("tracks", write(tracks)); o.put("overviews", write(overviews))
        o.put("blobs", blobs)
        o.put("credits", JSONObject().also { j ->
            for ((k, v) in credits) j.put(k.toString(), JSONObject().put("source", v.first)
                .put("people", JSONArray().also { a -> v.second.forEach { c -> a.put(JSONArray().put(c.name).put(c.role)) } }))
        })
        file.writeText(o.toString())
        _version.value++
    }
}
