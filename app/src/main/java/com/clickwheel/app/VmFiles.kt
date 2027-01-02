package com.clickwheel.app

import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.clickwheel.app.AppViewModel.ExternalFile
import com.clickwheel.app.AppViewModel.TagEditTarget
import com.clickwheel.app.AppViewModel.WriteOp
import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import com.clickwheel.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Files: hold menus for songs and albums, file info, renaming, deleting, playlists, the tag editor, sharing, files opened from other apps, audio from videos, backup, storage, crash reports.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

fun AppViewModel.renameAlbumTo(name: String) {
    renameAlbum.value?.let { (key, _) -> prefs.renameAlbum(key, name) }
    renameAlbum.value = null
    closeMenus()
    toast("Renamed")
}

internal fun AppViewModel.albumMenu(al: AlbumEntry) = optionsMenu(al.title, al.tracks, listOf(al.folder), deletable = true,
    deleteLabel = "Delete Album…" to "deletes its ${al.tracks.size} song file(s) from your phone", extra = tagThisRows(al) + listOfNotNull(
    heardInFullRow(al),
    if (hasNotes(al)) MenuItem("Liner Notes", "who plays, and the story of the album", chevron = false) { closeMenus(); push(Screen.Notes(null, al.key)) } else null,
    if (lockActive()) null else MenuItem("Add to Lock Mode", "only Lock Mode's songs can be played while it's on", chevron = false) { closeMenus(); addAlbumToLock(al) },
    MenuItem("Why Here?", "where this album's name and artist came from", chevron = false) { whyAlbum(al) },
    MenuItem("Find This Album Online", "by its name – you check the match before anything changes", chevron = false) { closeMenus(); findOnline(listOf(al)) },
    MenuItem("Rename Album…", null, chevron = false) { renameAlbum.value = al.key to al.title },
    MenuItem("Load PDF…", "a booklet or liner notes to keep with this album", chevron = false) {
        loadPdfFor(com.clickwheel.app.data.AttachedPdfs.albumOwner(al.key), al.title)
    },
    MenuItem("Tag All Songs…", "album, artist, year, genre – or number them “Title - 1, 2…”", chevron = false) {
        closeMenus(); tagEdit.value = TagEditTarget(al.tracks, al.folder)
    },
))

/** What the ⓘ in the title bar opens on this screen (album liner notes), or null for no ⓘ. */
fun AppViewModel.infoAction(s: Screen): (() -> Unit)? {
    val al = (s as? Screen.Album)?.let { library.value.albumByKey[it.albumKey] }?.takeIf { hasNotes(it) } ?: return null
    return { push(Screen.Notes(null, al.key)) }
}

fun AppViewModel.optionsMenu(what: String, songs: List<DTrack>, folders: Collection<String>, extra: List<MenuItem> = emptyList(), deletable: Boolean = false,
                                 deleteLabel: Pair<String, String>? = null) {
    val fs = folders.distinct()
    fun hide(list: Collection<String>) {
        prefs.hideFolders(list)
        closeMenus()
        toast("Removed from the library – bring it back in Settings › Removed Folders")
    }
    val n = songs.size
    val items = buildList {
        if (n > 0) {
            add(MenuItem(if (n == 1) "Add to Playlist…" else "Add $n Songs to Playlist…") { addToPlaylistMenu(songs.map { it.t.id }) })
            add(MenuItem("Play Next", null, chevron = false) {
                player.playNext(songs.map { toMediaItem(it) }); closeMenus(); toast(if (n == 1) "Plays next" else "$n songs play next")
            })
        }
        addAll(extra)
        fs.forEach { f -> add(MenuItem("Remove “${Library.folderLabel(f)}” from Library", "your files stay on the phone", chevron = false) { hide(listOf(f)) }) }
        if (fs.size > 1) add(MenuItem("Remove all ${fs.size} folders from Library", null, chevron = false) { hide(fs) })
        if (n == 1) add(MenuItem("File Information", "where it is, type, size, quality") { fileInfo(songs.first()) })
        if (n > 0) add(MenuItem(if (n == 1) "Share Song…" else "Share $n Songs…", "send the file(s) with any app", chevron = false) { closeMenus(); share(what, songs) })
        if (deletable && n > 0 && !lockActive()) {
            val (label, sub) = deleteLabel ?: ((if (fs.isEmpty()) "Delete Song…" else "Delete Folder…") to "deletes the file(s) from your phone")
            add(MenuItem(label, sub) { deleteMenu(what, songs) })
        }
        add(MenuItem("Cancel", null, chevron = false) { closeMenus() })
    }
    showMenu(what, items)
}

internal fun AppViewModel.crashFile() = java.io.File(app.filesDir, "last_crash.txt")

internal fun AppViewModel.lastCrash(): List<String>? = crashFile().takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }

/** Shows the saved crash so it can be screenshotted and sent along. */
internal fun AppViewModel.showCrash(lines: List<String>) {
    val rows = lines.take(40).map { MenuItem(it.trim().take(120), null, chevron = false) }
    showMenu("Last Crash", listOf(MenuItem("Clear This Report", null, chevron = false) { crashFile().delete(); closeMenus(); toast("Cleared") }) + rows)
}

internal fun AppViewModel.fileInfo(d: DTrack) {
    val t = d.t
    viewModelScope.launch {
        val rows = withContext(Dispatchers.IO) {
            val r = ArrayList<Pair<String, String>>()
            r += "File" to t.fileName
            r += "Location" to (t.path?.substringBeforeLast('/') ?: t.folder).trimEnd('/')
            val ext = t.fileName.substringAfterLast('.', "").uppercase()
            r += "Type" to listOf(ext.ifBlank { null }, t.mime.ifBlank { null }).filterNotNull().joinToString(" · ")
            val size = runCatching {
                app.contentResolver.query(t.uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getLong(0) else null
                }
            }.getOrNull()
            size?.let { b -> r += "Size" to if (b >= 1_000_000) "%.1f MB".format(b / 1_000_000.0) else "%d KB".format(b / 1000) }
            if (t.durationMs > 0) r += "Length" to "%d:%02d".format(t.durationMs / 60000, t.durationMs / 1000 % 60)
            runCatching {
                val m = android.media.MediaMetadataRetriever()
                try {
                    m.setDataSource(app, t.uri)
                    m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { r += "Bit rate" to "${it / 1000} kbps" }
                    if (Build.VERSION.SDK_INT >= 31) {
                        m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()?.let { r += "Sample rate" to "%.1f kHz".format(it / 1000.0) }
                        m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()?.let { r += "Bit depth" to "$it-bit" }
                    }
                    if (m.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") r += "Picture" to "has video"
                } finally { m.release() }
            }
            prefs.youtubeVideo(t.id)?.let { r += "YouTube" to "youtu.be/$it" }
            r += "Tags in file" to listOf(t.title, t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "none" }
            r += "Identified" to (d.info?.let { "${it.source.ifBlank { "yes" }} · ${Math.round(it.confidence * 100)}% sure" } ?: "not yet")
            r
        }
        showMenu("File Information", rows.map { (k, v) -> MenuItem(v, k, chevron = false) })
    }
}

internal fun AppViewModel.deleteMenu(what: String, songs: List<DTrack>) {
    val n = songs.size
    val which = if (n == 1) "this song" else "these $n songs"
    // "Cancel" comes first both times, so pressing centre twice by accident never deletes anything.
    showMenu("Delete $what?", listOf(
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
        MenuItem("Delete $which…", "the file(s) will be gone from your phone") {
            showMenu("Are you sure?", listOf(
                MenuItem("Cancel", "keep the files", chevron = false) { closeMenus() },
                MenuItem("Yes, Delete Permanently", "$n file(s) – this can't be undone", chevron = false) {
                    closeMenus(); startDelete(songs.map { it.t })
                },
            ))
        },
    ))
}

internal fun AppViewModel.startDelete(files: List<Track>) {
    if (files.isEmpty()) return
    if (Build.VERSION.SDK_INT >= 30) {
        pendingDelete = files; pendingVideoDelete = null
        val pi = MediaStore.createDeleteRequest(app.contentResolver, files.map { it.uri })
        deleteRequests.tryEmit(pi.intentSender)
    } else {
        viewModelScope.launch {
            val gone = withContext(Dispatchers.IO) {
                files.filter { t -> runCatching { app.contentResolver.delete(t.uri, null, null) > 0 }.getOrDefault(false) }
            }
            afterDelete(gone, files.size)
            forgetDeletedMemos()
        }
    }
}

internal fun AppViewModel.deleteVideoMenu(v: com.clickwheel.app.data.VideoEntry) {
    // Same as songs: Cancel first both times, then Android asks as well.
    showMenu("Delete ${v.title}?", listOf(
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
        MenuItem("Delete this video…", "the file will be gone from your phone") {
            showMenu("Are you sure?", listOf(
                MenuItem("Cancel", "keep the video", chevron = false) { closeMenus() },
                MenuItem("Yes, Delete Permanently", "${v.file.fileName} – this can't be undone", chevron = false) {
                    closeMenus(); startVideoDelete(listOf(v.file))
                },
            ))
        },
    ))
}

internal fun AppViewModel.startVideoDelete(files: List<com.clickwheel.app.data.VideoFile>) {
    if (files.isEmpty()) return
    if (Build.VERSION.SDK_INT >= 30) {
        pendingVideoDelete = files
        deleteRequests.tryEmit(MediaStore.createDeleteRequest(app.contentResolver, files.map { it.uri }).intentSender)
    } else viewModelScope.launch {
        val gone = withContext(Dispatchers.IO) { files.count { f -> runCatching { app.contentResolver.delete(f.uri, null, null) > 0 }.getOrDefault(false) } }
        afterVideoDelete(gone, files.size)
    }
}

private fun AppViewModel.afterVideoDelete(gone: Int, asked: Int) {
    rescanVideos()
    toast(if (gone == asked) "Deleted $gone video(s)" else "Deleted $gone of $asked video(s)")
}

fun AppViewModel.onDeleteResult(ok: Boolean) {
    pendingVideoDelete?.let { vs ->
        pendingVideoDelete = null
        if (ok) afterVideoDelete(vs.size, vs.size) else toast("Nothing deleted")
        return
    }
    val files = pendingDelete ?: return
    pendingDelete = null
    if (ok) { afterDelete(files, files.size); forgetDeletedMemos() } else { memosBeingDeleted = emptySet(); toast("Nothing deleted") }
}

internal fun AppViewModel.afterDelete(gone: List<Track>, asked: Int) {
    val ids = gone.map { it.id }.toSet()
    // Take them out of what's playing, the saved matches and every playlist, then re-read the library.
    player()?.let { p ->
        for (i in p.mediaItemCount - 1 downTo 0) if (p.getMediaItemAt(i).mediaId.toLongOrNull() in ids) p.removeMediaItem(i)
    }
    store.forgetTracks(ids)
    keepCopies(ids)
    g.playlists.forgetTracks(ids)
    tracks.value = tracks.value.filter { it.id !in ids }
    rescan()
    toast(if (gone.size == asked) "Deleted ${gone.size} file(s)" else "Deleted ${gone.size} of $asked file(s)")
}

fun AppViewModel.addToPlaylistMenu(ids: List<Long>) {
    val items = buildList {
        add(MenuItem("New Playlist…", "name it, then the song(s) go in", chevron = false) { newPlaylist.value = ids })
        playlists.value.forEach { p ->
            add(MenuItem(p.name, "${p.trackIds.size} song(s)", chevron = false) {
                val added = g.playlists.add(p.id, ids)
                closeMenus()
                toast(if (added == 0) "Already in ${p.name}" else "Added to ${p.name}")
            })
        }
    }
    showMenu("Add to Playlist", items)
}

fun AppViewModel.createPlaylist(name: String) {
    val ids = newPlaylist.value ?: emptyList()
    val p = g.playlists.create(name, ids)
    newPlaylist.value = null
    closeMenus()
    toast(if (ids.isEmpty()) "Made ${p.name} – long-press any song to add it" else "Made ${p.name} with ${ids.size} song(s)")
}

internal fun AppViewModel.playlistSongs(id: String): List<DTrack> {
    val lib = library.value
    val p = g.playlists.get(id) ?: return emptyList()
    // Lock Mode also holds whole playlists
    val ids = (p.trackIds + p.playlistIds.flatMap { g.playlists.get(it)?.trackIds.orEmpty() }).distinct()
    return ids.mapNotNull { lib.byId[it] }
}

internal fun AppViewModel.playlistMenu(id: String) {
    val p = g.playlists.get(id) ?: return
    if (id == LOCK_ID) {
        if (lockBlocks("Changing Lock Mode")) return
        showMenu(p.name, listOf(
            MenuItem("Start Lock Mode…", "Settings › Lock Mode") { closeMenus(); push(Screen.SettingsGroup("Lock Mode")) },
            MenuItem("Empty Lock Mode", "takes everything out (the songs and playlists themselves stay)", chevron = false) {
                g.playlists.clear(LOCK_ID); closeMenus(); toast("Lock Mode emptied")
            },
            MenuItem("Cancel", null, chevron = false) { closeMenus() },
        ))
        return
    }
    showMenu(p.name, listOfNotNull(
        if (lockActive()) null else MenuItem("Add to Lock Mode", "the whole playlist, as it is when Lock Mode starts", chevron = false) { closeMenus(); addPlaylistToLock(id) },
        MenuItem("Rename…", null, chevron = false) { renamePlaylist.value = id },
        MenuItem("Delete Playlist", "the songs themselves stay", chevron = false) {
            g.playlists.delete(id); closeMenus(); if (stack.last() == Screen.PlaylistView(id)) back(); toast("Deleted ${p.name}")
        },
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
    ))
}

fun AppViewModel.renamePlaylistTo(name: String) {
    renamePlaylist.value?.let { g.playlists.rename(it, name) }
    renamePlaylist.value = null
    closeMenus()
}

internal fun AppViewModel.playlistSongMenu(id: String, d: DTrack) {
    showMenu(d.title, listOf(
        MenuItem("Move Up", null, chevron = false) { g.playlists.move(id, d.t.id, -1); closeMenus() },
        MenuItem("Move Down", null, chevron = false) { g.playlists.move(id, d.t.id, 1); closeMenus() },
        MenuItem("Remove from Playlist", null, chevron = false) { g.playlists.remove(id, d.t.id); closeMenus() },
        MenuItem("Add to Another Playlist…") { addToPlaylistMenu(listOf(d.t.id)) },
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
    ))
}

internal fun AppViewModel.songLong(d: DTrack): () -> Unit = { songOptions(d) }

/** What's in the file(s) now, to start the editor from. For a folder: the values all its songs share. */
suspend fun AppViewModel.tagStart(t: TagEditTarget): Map<org.jaudiotagger.tag.FieldKey, String> {
    val keys = tagFields.map { it.first }
    val reads = t.songs.take(if (t.folder == null) 1 else 30).map { g.tagWriter.read(it.t, keys) }
    return keys.associateWith { k ->
        val vals = reads.map { it[k].orEmpty() }.distinct()
        if (t.folder == null) vals.firstOrNull().orEmpty().ifBlank {
            val d = t.songs.first()
            when (k) { org.jaudiotagger.tag.FieldKey.TITLE -> d.title; org.jaudiotagger.tag.FieldKey.ARTIST -> d.artist
                org.jaudiotagger.tag.FieldKey.ALBUM -> d.album; else -> "" }
        } else if (vals.size == 1) vals.first() else ""
    }
}

/**
 * Saves what was typed. Only changed fields are written. For a folder, a title makes every song
 * "<title> - 1", "<title> - 2"… in order (and numbers the tracks to match).
 */
fun AppViewModel.saveTagEdit(t: TagEditTarget, start: Map<org.jaudiotagger.tag.FieldKey, String>, typed: Map<org.jaudiotagger.tag.FieldKey, String>) {
    tagEdit.value = null
    val F = org.jaudiotagger.tag.FieldKey.TITLE
    val AA = org.jaudiotagger.tag.FieldKey.ALBUM_ARTIST
    val AR = org.jaudiotagger.tag.FieldKey.ARTIST
    val changed = HashMap(typed.filter { (k, v) -> v.trim() != start[k].orEmpty().trim() })
    // Tagging a folder or album with an artist: that's whose album it is, so the album artist follows
    // (unless you typed a different album artist). Otherwise an old album-artist tag – often the album's
    // own name – would keep the album on the wrong shelf.
    if (t.folder != null && !changed[AR].isNullOrBlank() && AA !in changed) changed[AA] = changed[AR]!!.trim()
    if (changed.isEmpty()) { toast("Nothing changed"); return }
    // videos can't hold tags: what you type for them is kept in the app
    val songs = t.songs
    val items = if (t.folder == null) listOf(songs.first().t to changed)
    else songs.sortedWith(Library.trackOrder).mapIndexed { i, d ->
        val m = HashMap(changed)
        changed[F]?.takeIf { it.isNotBlank() }?.let { base ->
            m[F] = "${base.trim()} - ${i + 1}"
            m[org.jaudiotagger.tag.FieldKey.TRACK] = "${i + 1}"
        }
        d.t to (m as Map<org.jaudiotagger.tag.FieldKey, String>)
    }
    // a track number you type beats the online track list
    prefs.forgetPlaces(items.filter { (_, m) -> org.jaudiotagger.tag.FieldKey.TRACK in m || org.jaudiotagger.tag.FieldKey.DISC_NO in m }.map { it.first.id })
    for ((tr, m) in items) {
        val no = m[org.jaudiotagger.tag.FieldKey.TRACK]?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: continue
        if (!g.tagWriter.canWrite(tr)) prefs.setPlaces(mapOf(tr.id to ((m[org.jaudiotagger.tag.FieldKey.DISC_NO]?.trim()?.toIntOrNull() ?: 1).coerceAtLeast(1) to no)))
    }
    // show the new names straight away (they also go into the files)
    for ((tr, m) in items) {
        val nt = m[F]; val na = m[org.jaudiotagger.tag.FieldKey.ARTIST]
        if (nt != null || na != null) {
            val prev = prefs.songEdits.value[tr.id]
            prefs.editSong(tr.id, nt?.ifBlank { null } ?: prev?.first, na?.ifBlank { null } ?: prev?.second)
        }
    }
    changed[org.jaudiotagger.tag.FieldKey.ALBUM]?.takeIf { it.isNotBlank() }?.let { name ->
        // only when it's the whole album: one song's album name mustn't rename the others'
        val ids = songs.map { it.t.id }.toSet()
        songs.map { it.albumKey }.distinct().filter { k -> library.value.albumByKey[k]?.tracks?.all { it.t.id in ids } == true }
            .forEach { prefs.renameAlbum(it, name) }
    }
    // the album artist you typed decides whose shelf the album is on, straight away
    changed[AA]?.let { aa -> prefs.editAlbumArtist(songs.map { it.t.id }, aa) }
    val writes = items.filter { g.tagWriter.canWrite(it.first) }
    val artist = changed[AR]?.trim().orEmpty()
    if (artist.isNotEmpty()) {
        lookupWrites += writes
        val al = songs.map { it.albumKey }.distinct().singleOrNull()?.takeIf { t.folder != null && !it.contains("|by:") }?.let { library.value.albumByKey[it] }
        askFollowUp(al, songs, artist, changed[org.jaudiotagger.tag.FieldKey.ALBUM]?.trim()?.ifBlank { null } ?: al?.title.orEmpty(),
            if (t.folder == null) changed[F]?.trim()?.ifBlank { null } ?: songs.first().title else "")
        return
    }
    if (writes.isEmpty()) { toast("Saved"); return }
    if (g.job?.isActive == true) { toast("Saved in the app – the files get it when the current job finishes"); writeQueue.addLast(WriteOp.Fields(writes)); return }
    writeQueue.clear()
    writes.chunked(400).forEach { writeQueue.addLast(WriteOp.Fields(it)) }
    nextWriteChunk()
}

/** Everything for one song: tags, playlists, share, file information, delete… */
internal fun AppViewModel.songOptions(d: DTrack, extra: List<MenuItem> = emptyList()) {
    val asVideo = if (d.t.mime.startsWith("video") && d.t.id in stillVideos.value)
        listOf(MenuItem("Make It an Audio File", "an .m4a with the same sound – no quality lost", chevron = false) { closeMenus(); confirmConvert(listOf(d)) })
    else emptyList()
    optionsMenu(d.title, listOf(d), emptyList(), deletable = true, extra = tagThisRows(d) + extra + asVideo + listOf(
        MenuItem("Why Here?", "where its title, album, artist and position came from", chevron = false) { whySong(d) },
        MenuItem("Find This Song Online", "who it's by, from its name – you check it first", chevron = false) { closeMenus(); findSongOnline(d) },
        MenuItem("Edit Tags…", "title, artist, album, track, year, genre… " + if (g.tagWriter.canWrite(d.t)) "written into the file" else "kept in the app", chevron = false) {
            closeMenus(); tagEdit.value = TagEditTarget(listOf(d), null)
        },
        MenuItem("Edit Title & Artist…", "how it's shown here, with name suggestions", chevron = false) { closeMenus(); editSong.value = d },
    ))
}

fun AppViewModel.saveSongEdit(title: String, artist: String) {
    val d = editSong.value ?: return
    editSong.value = null
    // Only keep what differs from what the app would show anyway
    val prev = prefs.songEdits.value[d.t.id]
    prefs.editSong(
        d.t.id,
        if (title.trim() == d.title) prev?.first else title,
        if (artist.trim() == d.artist) prev?.second else artist,
    )
    if (artist.isNotBlank() && artist.trim() != d.artist) askFollowUp(null, listOf(d), artist.trim(), "", title.trim()) else toast("Saved")
}

/** A video's names as you typed them: it goes under that artist at once, and the app offers to look for the real one. */
fun AppViewModel.saveVideoEdit(title: String, artist: String) {
    val v = editVideo.value ?: return
    editVideo.value = null
    val t = title.trim().ifBlank { v.title }; val a = artist.trim()
    prefs.editSong(v.file.id, t, a.ifBlank { prefs.songEdits.value[v.file.id]?.second })
    videos.value = videos.value.map { if (it.file.id == v.file.id) withFoundNames(it) else it }
    if (a.isNotBlank() && a != v.artist) askFollowUpVideo(v, a, t) else toast("Saved")
}

/** Everyone the library knows: artists, credited musicians, and names typed in before – most common first. */
fun AppViewModel.knownMusicians(): List<String> {
    val count = HashMap<String, Int>()
    val shown = HashMap<String, String>()
    fun add(n: String, w: Int) {
        val k = Text.norm(n); if (k.isBlank() || k == "unknown artist" || k == "various artists") return
        count[k] = (count[k] ?: 0) + w; shown.putIfAbsent(k, n.trim())
    }
    val lib = library.value
    lib.artists.forEach { add(it, 5) }
    lib.songs.forEach { d -> Library.splitCredit(d.artist).forEach { add(it, 2) }; d.info?.performers?.forEach { add(it.name, 1) } }
    prefs.songEdits.value.values.mapNotNull { it.second }.forEach { add(it, 3) }
    return count.entries.sortedByDescending { it.value }.map { shown[it.key]!! }
}

/** Songs that are .mp4 videos with only a still picture. */
fun AppViewModel.videoOnlySongs(): List<DTrack> = library.value.songs.filter { it.t.mime.startsWith("video") && it.t.id in stillVideos.value }

internal fun AppViewModel.confirmConvert(songs: List<DTrack>) {
    if (songs.isEmpty()) { toast("No songs saved as video found"); return }
    val n = songs.size
    showMenu("Make ${if (n == 1) "it" else "them"} audio files?", listOf(
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
        MenuItem("Yes, Make ${if (n == 1) "an .m4a" else "$n .m4a files"}", "the sound is copied exactly – no quality lost; the picture becomes the cover", chevron = false) {
            closeMenus(); convertToAudio(songs)
        },
    ))
}

/**
 * Copies each song's sound out of its .mp4 into an .m4a next to it (no re-encoding), moves over what the app
 * knows about it (match, notes, edits, favorite, playlists), then offers to delete the original videos.
 */
internal fun AppViewModel.convertToAudio(songs: List<DTrack>) {
    if (g.job?.isActive == true) { toast("Wait for the current job to finish"); return }
    g.job = g.scope.launch {
        val made = ArrayList<Pair<DTrack, String>>()
        var lastWhy = ""
        for ((i, d) in songs.withIndex()) {
            g.work.value = WorkState(true, "Making audio files", d.title, i, songs.size)
            when (val r = withContext(Dispatchers.IO) { com.clickwheel.app.data.AudioExtract.toM4a(app, d.t) }) {
                is com.clickwheel.app.data.AudioExtract.Outcome.Done -> made += d to r.newName
                is com.clickwheel.app.data.AudioExtract.Outcome.Failed -> lastWhy = r.why
            }
        }
        g.work.value = WorkState(false, "Done", "${made.size} of ${songs.size} made")
        if (made.isEmpty()) { toast("Couldn't convert: $lastWhy"); return@launch }
        withContext(Dispatchers.Main) {
            delay(800)
            tracks.value = runCatching { g.library.scan() }.getOrDefault(tracks.value)
            delay(800)
            val lib = library.value
            for ((old, name) in made) {
                val new = lib.songs.firstOrNull { (it.t.folder == old.t.folder || it.t.folder == "Music/" + old.t.folder) && it.t.fileName.equals(name, ignoreCase = true) } ?: continue
                val id = new.t.id
                store.track(old.t.id)?.let { store.putTrack(it.copy(trackId = id)) }
                prefs.songEdits.value[old.t.id]?.let { (t, a) -> prefs.editSong(id, t, a) }
                if (old.t.id in prefs.favorites.value && id !in prefs.favorites.value) prefs.toggleFavorite(id)
                playlists.value.filter { old.t.id in it.trackIds }.forEach { g.playlists.add(it.id, listOf(id)) }
            }
            val n = made.size
            val skipped = songs.size - n
            toast("$n audio file${if (n == 1) "" else "s"} made" + if (skipped > 0) " · $skipped couldn't be ($lastWhy)" else "")
            showMenu("Delete the original video${if (n == 1) "" else "s"}?", listOf(
                MenuItem("Keep Them", "you'll have both for now", chevron = false) { closeMenus() },
                MenuItem("Delete ${if (n == 1) "the .mp4" else "the $n .mp4s"}", "the new .m4a files have the same sound", chevron = false) {
                    closeMenus(); startDelete(made.map { it.first.t })
                },
            ))
        }
    }
}

internal fun AppViewModel.backupName() = "NotesPlayer backup " + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".zip"

fun AppViewModel.onBackupTarget(uri: Uri?) {
    uri ?: return
    viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching { app.contentResolver.openOutputStream(uri)!!.use { com.clickwheel.app.data.BackupFile.write(app, it) } }.isSuccess
        }
        toast(if (ok) "Backed up – keep the file somewhere safe (Drive, email, your computer)" else "Couldn't write the backup")
    }
}

fun AppViewModel.onRestoreSource(uri: Uri?) {
    uri ?: return
    showMenu("Replace everything?", listOf(
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
        MenuItem("Yes, Restore This Backup", "what's in the app now is replaced; your music files aren't touched", chevron = false) {
            closeMenus()
            viewModelScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { app.contentResolver.openInputStream(uri)!!.use { com.clickwheel.app.data.BackupFile.read(app, it) } }.getOrDefault(false)
                }
                if (!ok) { toast("That isn't a NotesPlayer backup"); return@launch }
                toast("Restored – reopening…")
                delay(1200)
                (app as App).restart()
            }
        },
    ))
}

fun AppViewModel.openStorage() {
    storageFiles.value = null
    push(Screen.Storage(""))
    viewModelScope.launch { storageFiles.value = storageScan.scan() }
}

internal fun AppViewModel.storageItems(path: String): List<MenuItem> {
    val files = storageFiles.value ?: return listOf(MenuItem("Adding up…", "going through every file", chevron = false))
    val S = com.clickwheel.app.data.StorageScan
    val lib = library.value
    return buildList {
        if (path.isEmpty()) {
            val (used, total) = storageScan.phone()
            if (total > 0) add(MenuItem("Phone: ${S.size(used)} of ${S.size(total)} used", "${S.size(total - used)} free · apps and system aren't listed here", chevron = false))
            val byKind = files.groupBy { it.kind }.mapValues { (_, l) -> l.sumOf { it.bytes } }.entries.sortedByDescending { it.value }
            add(MenuItem(byKind.joinToString(" · ") { "${it.key} ${S.size(it.value)}" }.ifBlank { "No files found" }, "music and videos (photos aren't counted)", chevron = false))
        }
        S.children(files, path).forEach { f ->
            val songs = lib.songs.filter { it.t.folder.startsWith(f.path) }
            add(MenuItem(f.name, "${S.size(f.bytes)} · ${f.files} file${if (f.files == 1) "" else "s"}",
                longAction = if (songs.isEmpty()) null else ({
                    optionsMenu(f.name, songs, lib.folders.map { it.folder }.filter { it.startsWith(f.path) }, deletable = true)
                })) { push(Screen.Storage(f.path)) })
        }
        S.filesIn(files, path).take(60).forEach { sf ->
            val song = lib.songs.firstOrNull { it.t.folder == path && it.t.fileName == sf.name }
            add(MenuItem(sf.name, "${S.size(sf.bytes)} · ${sf.kind}", chevron = false,
                longAction = song?.let { d -> { optionsMenu(d.title, listOf(d), emptyList(), deletable = true) } }) {
                song?.let { playList(listOf(it), 0) }
            })
        }
    }
}

internal fun AppViewModel.openStorageAgain() {
    storageFiles.value = null
    viewModelScope.launch { storageFiles.value = storageScan.scan() }
}

/**
 * Sends the songs as files ("Artist - Title.mp3") through any app. Each is a copy with everything NotesPlayer
 * knows written into its tags (title, artist, album, track, year, cover…), so it arrives fully tagged.
 */
fun AppViewModel.share(what: String, songs: List<DTrack>) {
    if (songs.isEmpty()) return
    toast(if (songs.size == 1) "Getting the file ready…" else "Getting ${songs.size} files ready…")
    viewModelScope.launch {
        val files = withContext(Dispatchers.IO) {
            val dir = java.io.File(app.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
            val covers = HashMap<String, ByteArray?>()
            songs.take(200).mapNotNull { d ->
                runCatching {
                    val ext = d.t.fileName.substringAfterLast('.', "").ifBlank { "mp3" }
                    val who = d.artist.takeIf { it.isNotBlank() && it != "Unknown Artist" }
                    val base = (if (who != null) "$who - ${d.title}" else d.title).replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100)
                    var f = java.io.File(dir, "$base.$ext"); var k = 2
                    while (f.exists()) { f = java.io.File(dir, "$base ($k).$ext"); k++ }
                    val album = store.album(d.info?.releaseId)
                    val cover = album?.coverUrl?.let { u -> if (covers.containsKey(u)) covers[u] else g.http.bytes(u).also { covers[u] = it } }
                    g.tagWriter.taggedCopy(d.t, f, d.info, album, cover, d.title, d.artist, d.album, d.albumArtist)
                }.getOrNull()
            }
        }
        if (files.isEmpty()) { toast("Couldn't get the file ready"); return@launch }
        val auth = app.packageName + ".share"
        val uris = ArrayList(files.map { androidx.core.content.FileProvider.getUriForFile(app, auth, it) })
        val single = uris.size == 1
        val text = if (single) files.first().nameWithoutExtension else "$what (${uris.size} songs)"
        val send = android.content.Intent(if (single) android.content.Intent.ACTION_SEND else android.content.Intent.ACTION_SEND_MULTIPLE).apply {
            // sent as files, not as "audio": apps keep the file, its name and its tags
            type = "application/octet-stream"
            if (single) putExtra(android.content.Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
            putExtra(android.content.Intent.EXTRA_SUBJECT, text)
            clipData = android.content.ClipData.newRawUri(text, uris.first()).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } }
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        shareRequests.tryEmit(android.content.Intent.createChooser(send, if (single) "Share song" else "Share ${uris.size} songs"))
    }
}

fun AppViewModel.openExternal(uri: Uri, type: String?) {
    val name = runCatching {
        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Opened file"
    val mime = type?.takeIf { it.contains('/') && !it.endsWith("/*") }
        ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "audio/*"
    val f = ExternalFile(uri, mime, name)
    external.value = f
    val guess = NameParser.parseFileName(name, emptyList())
    val item = MediaItem.Builder().setMediaId(f.mediaId).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder()
            .setTitle(guess.title ?: NameParser.stripExtension(name))
            .setArtist(guess.artist ?: "Opened file")
            .build())
        .build()
    player.play(listOf(item), 0)
    while (stack.size > 1) stack.removeAt(stack.lastIndex)
    push(Screen.NowPlaying)
    toast("Playing ${NameParser.stripExtension(name)} – hold centre to save it")
}

/**
 * Copies the opened file into the library (Music/NotesPlayer, or Movies/NotesPlayer for videos) under the
 * name and tags you chose. The tags are written into the copy for MP3, M4A, FLAC and OGG files.
 */
fun AppViewModel.saveExternal(fileName: String, title: String, artist: String, album: String) {
    val f = external.value ?: return
    saveDialog.value = false
    viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching { copyIntoLibrary(f, fileName, title, artist, album) } }
        ok.onSuccess { id ->
            if (id != null) prefs.editSong(id, title.ifBlank { null }, artist.ifBlank { null })
            toast("Saved to ${if (f.isVideo) "Movies" else "Music"}/NotesPlayer")
            rescan()
        }.onFailure { toast("Couldn't save: ${it.message ?: "error"}") }
    }
}

internal fun AppViewModel.copyIntoLibrary(f: ExternalFile, fileName: String, title: String, artist: String, album: String): Long? {
    val cr = app.contentResolver
    val ext = f.name.substringAfterLast('.', "").ifBlank {
        android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(f.mime) ?: if (f.isVideo) "mp4" else "mp3"
    }
    val base = fileName.trim().ifBlank { NameParser.stripExtension(f.name) }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    val display = if (base.endsWith(".$ext", ignoreCase = true)) base else "$base.$ext"
    // 1. a private copy we can tag
    val tmp = java.io.File(app.cacheDir, "save-${System.currentTimeMillis()}.$ext")
    cr.openInputStream(f.uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
    if (!f.isVideo && ext.lowercase() in setOf("mp3", "m4a", "mp4", "flac", "ogg", "wav", "aif", "aiff", "wma")) runCatching {
        val af = org.jaudiotagger.audio.AudioFileIO.read(tmp)
        val tag = af.tagOrCreateAndSetDefault
        if (title.isNotBlank()) tag.setField(org.jaudiotagger.tag.FieldKey.TITLE, title.trim())
        if (artist.isNotBlank()) tag.setField(org.jaudiotagger.tag.FieldKey.ARTIST, artist.trim())
        if (album.isNotBlank()) tag.setField(org.jaudiotagger.tag.FieldKey.ALBUM, album.trim())
        af.commit()
    }
    try {
        // 2. into the shared Music / Movies folder
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = if (f.isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, display)
                put(MediaStore.MediaColumns.MIME_TYPE, f.mime.takeIf { !it.endsWith("/*") } ?: if (f.isVideo) "video/mp4" else "audio/mpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (f.isVideo) "Movies/NotesPlayer" else "Music/NotesPlayer")
                if (title.isNotBlank()) put(MediaStore.MediaColumns.TITLE, title.trim())
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val out = cr.insert(collection, values) ?: error("no space in the media library")
            cr.openOutputStream(out)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            cr.update(out, android.content.ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return android.content.ContentUris.parseId(out)
        } else {
            @Suppress("DEPRECATION")
            val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                if (f.isVideo) android.os.Environment.DIRECTORY_MOVIES else android.os.Environment.DIRECTORY_MUSIC), "NotesPlayer")
            dir.mkdirs()
            val dest = java.io.File(dir, display)
            tmp.copyTo(dest, overwrite = false)
            android.media.MediaScannerConnection.scanFile(app, arrayOf(dest.absolutePath), null, null)
            return null
        }
    } finally { tmp.delete() }
}
