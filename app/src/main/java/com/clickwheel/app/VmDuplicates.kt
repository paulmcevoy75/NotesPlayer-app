package com.clickwheel.app

import android.provider.MediaStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Find Duplicates (Settings › Organization): identical files, already ticked except for the copy that stays, and the
 * same song in different files, not ticked. One copy of every song always stays. Deleting asks once, then Android asks.
 */

fun AppViewModel.openDuplicates() {
    if (lockBlocks("Find Duplicates")) return
    push(Screen.Duplicates)
    findDuplicates()
}

internal fun AppViewModel.findDuplicates() {
    if (g.job?.isActive == true) { toast("Wait for the current job to finish"); return }
    duplicates.value = null
    dupPicked.value = emptySet()
    g.job = viewModelScope.launch {
        try {
            val lib = library.value
            val sizes = withContext(Dispatchers.IO) { fileSizes() }
            val items = lib.songs.filter { !it.t.folder.contains("NotesPlayer Recordings", ignoreCase = true) }.map { d ->
                Duplicates.Item(d.t.id, d.t.fileName, d.t.folder, d.title, d.artist, d.album, d.albumKey, d.t.durationMs,
                    sizes[d.t.id] ?: 0L, lib.albumByKey[d.albumKey]?.tracks?.size ?: 1, d.t.addedAt)
            }
            val check = Duplicates.sameSize(items).flatten()
            val hash = HashMap<Long, String>()
            withContext(Dispatchers.IO) {
                for ((i, it) in check.withIndex()) {
                    ensureActive()
                    g.work.value = WorkState(true, "Comparing files", it.title, i, check.size)
                    lib.byId[it.id]?.let { d -> fingerprint(d.t.uri) }?.let { h -> hash[it.id] = h }
                }
            }
            val found = withContext(Dispatchers.Default) { Duplicates.find(items, hash) }
            dupPicked.value = found.filter { it.exact }.flatMap { g -> g.items.drop(1).map { it.id } }.toSet()
            duplicates.value = found
        } finally { g.work.value = WorkState() }
    }
}

private fun AppViewModel.fileSizes(): Map<Long, Long> {
    val out = HashMap<Long, Long>()
    for (base in listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) runCatching {
        app.contentResolver.query(base, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getLong(1)
        }
    }
    return out
}

private fun AppViewModel.fingerprint(uri: android.net.Uri): String? = runCatching {
    val md = java.security.MessageDigest.getInstance("SHA-256")
    app.contentResolver.openInputStream(uri)!!.use { s ->
        val buf = ByteArray(1 shl 16)
        while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    md.digest().joinToString("") { "%02x".format(it) }
}.getOrNull()

private fun mb(bytes: Long) = if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.1f MB".format(bytes / 1e6)

internal fun AppViewModel.duplicateItems(): List<MenuItem> {
    val groups = duplicates.value
    if (groups == null) {
        val w = work.value
        return if (w.running) listOf(MenuItem("Stop", if (w.total > 0) "${w.title} · ${w.done + 1} of ${w.total}" else w.title, chevron = false) { stopWork() },
            MenuItem(w.detail.ifBlank { "Looking…" }, null, chevron = false))
        else listOf(MenuItem("Look for Duplicates", "nothing is deleted until you say so", chevron = false) { findDuplicates() })
    }
    if (groups.isEmpty()) return listOf(MenuItem("No duplicates", "every song is on the phone once", chevron = false),
        MenuItem("Look Again", null, chevron = false) { findDuplicates() })
    val picked = dupPicked.value
    val bytes = groups.flatMap { it.items }.distinctBy { it.id }.filter { it.id in picked }.sumOf { it.size }
    return buildList {
        add(MenuItem(if (picked.isEmpty()) "Nothing Ticked" else "Delete ${picked.size} Ticked…",
            if (picked.isEmpty()) "press a copy to tick it for deleting" else "frees ${mb(bytes)} · one copy of every song stays", chevron = false) { confirmDeleteDuplicates() })
        add(MenuItem(if (picked.isEmpty()) "Look Again" else "Untick All", null, chevron = false) { if (dupPicked.value.isEmpty()) findDuplicates() else dupPicked.value = emptySet() })
        for (exact in listOf(true, false)) {
            val gs = groups.filter { it.exact == exact }
            if (gs.isEmpty()) continue
            add(if (exact) MenuItem("Exact Copies: ${gs.size}", "identical files – the extra ones are ticked", chevron = false)
                else MenuItem("Same Song, Different File: ${gs.size}", "same name, artist and length – not ticked, so have a look", chevron = false))
            for (gr in gs) for (it in gr.items) {
                val on = it.id in picked
                add(MenuItem("${if (on) "☑" else "☐"} ${it.title} – ${it.artist}",
                    (if (on) "delete" else "keep") + " · ${it.album} · ${mb(it.size)} · ${it.folder}${it.fileName}", chevron = false,
                    longAction = { library.value.byId[it.id]?.let { d ->
                        showMenu(it.title, listOf(
                            MenuItem("Play", null, chevron = false) { closeMenus(); playList(listOf(d), 0) },
                            MenuItem("File Information", "where it is, type, size, quality") { fileInfo(d) },
                            MenuItem("Cancel", null, chevron = false) { closeMenus() }))
                    } }) { toggleDuplicate(gr, it.id) })
            }
        }
    }
}

private fun AppViewModel.toggleDuplicate(gr: Duplicates.Group, id: Long) {
    val p = dupPicked.value
    if (id in p) { dupPicked.value = p - id; return }
    val next = p + id
    if (Duplicates.safe(duplicates.value.orEmpty(), next) != next) { toast("One copy has to stay – untick another one first"); return }
    dupPicked.value = next
}

private fun AppViewModel.confirmDeleteDuplicates() {
    if (lockBlocks("Deleting songs")) return
    val ids = Duplicates.safe(duplicates.value.orEmpty(), dupPicked.value)
    val songs = ids.mapNotNull { library.value.byId[it]?.t }
    if (songs.isEmpty()) { toast("Tick the copies to delete first"); return }
    val n = songs.size
    showMenu("Delete $n ${if (n == 1) "copy" else "copies"}?", listOf(
        MenuItem("Cancel", "keep them", chevron = false) { closeMenus() },
        MenuItem("Yes, Delete ${if (n == 1) "It" else "All $n"}", "the files are deleted from the phone – this can't be undone", chevron = false) {
            closeMenus(); startDelete(songs)
        },
    ))
}

/** After deleting: the copies that stay take over in playlists and favorites, and the list on screen shrinks. */
internal fun AppViewModel.keepCopies(gone: Set<Long>) {
    val groups = duplicates.value ?: return
    val to = Duplicates.heirs(groups, gone)
    if (to.isNotEmpty()) { g.playlists.replaceTracks(to); prefs.moveFavorites(to) }
    duplicates.value = Duplicates.without(groups, gone)
    dupPicked.value = dupPicked.value - gone
}
