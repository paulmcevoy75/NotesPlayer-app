package com.clickwheel.app.data

import com.clickwheel.app.meta.OnlineNotes
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Liner notes found online, one small file per album or loose song, so they open at once and without a connection. */
class NotesStore(private val dir: File) {
    private val memo = ConcurrentHashMap<String, OnlineNotes>()
    /** Bumped on every change, so the open page redraws. */
    val version = MutableStateFlow(0)

    fun get(key: String): OnlineNotes? = memo[key] ?: runCatching {
        File(dir, "$key.json").takeIf { it.exists() }?.let { OnlineNotes.fromJson(JSONObject(it.readText())) }
    }.getOrNull()?.also { memo[key] = it }

    /** [save] = false: a first part, shown while the rest is still being fetched. */
    fun put(key: String, n: OnlineNotes, save: Boolean = true) {
        memo[key] = n
        if (save) runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$key.tmp"); tmp.writeText(n.toJson().toString())
            val f = File(dir, "$key.json")
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
        bump()
    }
    /** Forgets a first part whose rest never came. */
    fun drop(key: String) { memo.remove(key); bump() }
    private fun bump() { synchronized(this) { version.value = version.value + 1 } }
}
