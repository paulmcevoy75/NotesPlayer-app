package com.clickwheel.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A playlist: its songs, plus (Lock Mode only, for now) whole other playlists it includes. */
data class Playlist(val id: String, val name: String, val trackIds: List<Long>, val playlistIds: List<String> = emptyList())

/** Playlists, saved as JSON in the app's private storage. */
class Playlists(context: Context) {
    private val file = File(context.filesDir, "playlists.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<List<Playlist>> = _state

    private fun load(): List<Playlist> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val ids = o.getJSONArray("tracks")
            val pls = o.optJSONArray("playlists")
            Playlist(o.getString("id"), o.getString("name"), (0 until ids.length()).map { ids.getLong(it) },
                if (pls == null) emptyList() else (0 until pls.length()).map { pls.getString(it) })
        }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(list: List<Playlist>) {
        _state.value = list
        val a = JSONArray()
        list.forEach { p ->
            a.put(JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray().also { t -> p.trackIds.forEach { t.put(it) } })
                .put("playlists", JSONArray().also { t -> p.playlistIds.forEach { t.put(it) } }))
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    fun get(id: String) = _state.value.firstOrNull { it.id == id }

    /** Makes sure a fixed playlist exists, first in the list (Lock Mode). */
    fun ensure(id: String, name: String) {
        val l = _state.value
        val p = l.firstOrNull { it.id == id } ?: Playlist(id, name, emptyList())
        if (l.firstOrNull()?.id != id) save(listOf(p) + l.filter { it.id != id })
    }

    /** Includes a whole other playlist; false if it was already in. */
    fun addPlaylist(id: String, other: String): Boolean {
        var added = false
        save(_state.value.map { p -> if (p.id != id || other in p.playlistIds || other == id) p else { added = true; p.copy(playlistIds = p.playlistIds + other) } })
        return added
    }

    fun removePlaylist(id: String, other: String) = save(_state.value.map { p -> if (p.id == id) p.copy(playlistIds = p.playlistIds - other) else p })

    fun clear(id: String) = save(_state.value.map { p -> if (p.id == id) p.copy(trackIds = emptyList(), playlistIds = emptyList()) else p })

    fun create(name: String, trackIds: List<Long> = emptyList()): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { "Playlist ${_state.value.size + 1}" }, trackIds.distinct())
        save(_state.value + p)
        return p
    }

    /** Adds songs not already in the playlist; returns how many were new. */
    fun add(id: String, trackIds: List<Long>): Int {
        var added = 0
        save(_state.value.map { p ->
            if (p.id != id) p else {
                val fresh = trackIds.distinct().filter { it !in p.trackIds }
                added = fresh.size
                p.copy(trackIds = p.trackIds + fresh)
            }
        })
        return added
    }

    /** Files deleted from the phone leave every playlist. */
    fun forgetTracks(ids: Set<Long>) = save(_state.value.map { p -> p.copy(trackIds = p.trackIds.filter { it !in ids }) })

    /** A copy of a song was deleted: the copy that stays takes its place in every playlist. */
    fun replaceTracks(to: Map<Long, Long>) = save(_state.value.map { p -> p.copy(trackIds = p.trackIds.map { to[it] ?: it }.distinct()) })

    fun remove(id: String, trackId: Long) = save(_state.value.map { p -> if (p.id == id) p.copy(trackIds = p.trackIds - trackId) else p })

    fun removeAll(id: String, trackIds: Set<Long>) = save(_state.value.map { p -> if (p.id == id) p.copy(trackIds = p.trackIds.filter { it !in trackIds }) else p })

    fun move(id: String, trackId: Long, by: Int) = save(_state.value.map { p ->
        if (p.id != id) p else {
            val l = p.trackIds.toMutableList()
            val i = l.indexOf(trackId)
            val j = (i + by).coerceIn(0, l.size - 1)
            if (i >= 0 && i != j) { l.removeAt(i); l.add(j, trackId) }
            p.copy(trackIds = l)
        }
    })

    fun rename(id: String, name: String) = save(_state.value.map { p -> if (p.id == id && name.isNotBlank()) p.copy(name = name.trim()) else p })

    fun delete(id: String) = save(_state.value.filter { it.id != id }.map { p -> p.copy(playlistIds = p.playlistIds - id) })
}
