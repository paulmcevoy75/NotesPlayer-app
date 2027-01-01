package com.clickwheel.app

import com.clickwheel.app.meta.NoteFile
import com.clickwheel.app.meta.Text
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.MessageDigest

/*
 * Liner notes (ⓘ): looked up on MusicBrainz, Wikipedia and Discogs the first time they're opened, then kept on the
 * phone. They're only for reading – the library never uses them. Part of AppViewModel (extension functions).
 */

private val ownRecordings = setOf("Voice Memos", "My Recordings")
private fun named(artist: String) = artist.isNotBlank() && artist != "Unknown Artist"

/** Your own recordings have no liner notes, unless you wrote some or added a PDF. */
internal fun AppViewModel.hasNotes(d: DTrack): Boolean =
    d.albumArtist !in ownRecordings || g.pdfNotes.has(d.t.id) || g.annotations.notes(d.t.id).isNotEmpty()

internal fun AppViewModel.hasNotes(al: AlbumEntry): Boolean = al.artist !in ownRecordings && named(al.artist) && !loose(al)

/** Songs that only share a folder: each one is looked up by itself. */
private fun loose(al: AlbumEntry) = al.title == "Singles"

private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
private fun noteFile(d: DTrack) = NoteFile("${d.t.fileName}|${d.t.durationMs / 1000}", d.title, d.t.durationMs)
private fun albumNotesKey(al: AlbumEntry) = sha("a|${Text.norm(al.artist)}|${Text.norm(al.title)}")
private fun songNotesKey(d: DTrack) = sha("s|${Text.norm(d.artist)}|${Text.norm(d.title)}|${d.t.durationMs / 1000}")

private fun AppViewModel.albumFor(s: Screen.Notes): AlbumEntry? =
    (s.trackId?.let { library.value.byId[it]?.albumKey } ?: s.albumKey)?.let { library.value.albumByKey[it] }

fun AppViewModel.notes(s: Screen.Notes): NotesData {
    val file = s.trackId?.let { library.value.byId[it] }
    val al = albumFor(s)
    val onAlbum = al?.takeIf { hasNotes(it) }?.let { g.onlineNotes.get(albumNotesKey(it)) }
    val alone = file?.let { g.onlineNotes.get(songNotesKey(it)) }
    val fkey = file?.let { noteFile(it).key }
    val track = fkey?.let { onAlbum?.tracks?.get(it) ?: alone?.tracks?.get(it) }
    val rows = if (file == null) al?.tracks.orEmpty().mapNotNull { d -> onAlbum?.tracks?.get(noteFile(d).key)?.copy(title = d.title) } else emptyList()
    val anyId = s.trackId ?: al?.tracks?.firstOrNull()?.t?.id
    val status = file?.let { notesStatus.value[songNotesKey(it)] } ?: al?.let { notesStatus.value[albumNotesKey(it)] }
    val about = (onAlbum?.album ?: alone?.album)?.let { if (it.title.isBlank() && al != null) it.copy(title = al.title) else it }
    return NotesData(track, about, file, rows,
        s.trackId?.let { g.pdfNotes.forTrack(it) }.orEmpty(), anyId?.let { g.pdfNotes.overviewFor(it) }.orEmpty(),
        s.trackId?.let { g.pdfNotes.creditsFor(it) }.orEmpty(), french,
        s.trackId?.let { g.annotations.notes(it) }.orEmpty(), status)
}

private const val DAY = 24 * 3600_000L
private const val NO_ANSWER = "Couldn't look it up: no connection, or the site is busy. Open this page again to retry."

/** Opening the notes: shows what's kept, and looks up what's missing. */
internal fun AppViewModel.findNotes(s: Screen.Notes) {
    val file = s.trackId?.let { library.value.byId[it] }
    if (file != null && file.albumArtist in ownRecordings) return
    val al = albumFor(s)?.takeIf { hasNotes(it) }
    g.scope.launch {
        val album = al?.let { albumNotes(it) }
        val d = file ?: return@launch
        val key = noteFile(d).key
        val t = album?.tracks?.get(key)
        when {
            // on a known album: only the song's own story is still missing
            t != null -> if (t.wikiSummary == null) runCatching { g.enricher.songWiki(com.clickwheel.app.meta.AlbumLookup.bare(d.title), d.artist) }.getOrNull()?.let { p ->
                val k = albumNotesKey(al)
                g.onlineNotes.get(k)?.let { n -> g.onlineNotes.put(k, n.copy(tracks = n.tracks + (key to t.copy(wikiTitle = p.title, wikiSummary = p.summary, wikiUrl = p.url)))) }
            }
            !named(d.artist) -> say(songNotesKey(d), "The app doesn't know who this is by. Hold the song and choose Tag This or Edit Tags, then come back.")
            else -> songNotes(d)
        }
    }
}

private fun AppViewModel.say(key: String, what: String?) = notesStatus.update { if (what == null) it - key else it + (key to what) }

/** One lookup at a time for the same page, however often it's opened. */
private suspend fun AppViewModel.once(key: String, look: suspend () -> com.clickwheel.app.meta.OnlineNotes?): com.clickwheel.app.meta.OnlineNotes? {
    val lock = notesLocks.getOrPut(key) { kotlinx.coroutines.sync.Mutex() }
    lock.lock()
    try {
        return look()
    } finally { lock.unlock() }
}

private suspend fun AppViewModel.albumNotes(al: AlbumEntry): com.clickwheel.app.meta.OnlineNotes? {
    val key = albumNotesKey(al)
    val files = al.tracks.map { noteFile(it) }
    return once(key) {
        val kept = g.onlineNotes.get(key)
        // looked up again when songs were added, or (once a day) when the album's story is still missing
        val good = kept != null && kept.files.containsAll(files.map { it.key }) && (kept.album?.wikiSummary != null || System.currentTimeMillis() - kept.at < DAY)
        if (good) return@once kept
        fetch(key, files.map { it.key }.toSet(), kept) { g.notesFinder.album(al.title, if (Library.isVarious(al.artist)) "" else al.artist, files) { if (kept?.album == null) g.onlineNotes.put(key, it, save = false) } }
    }
}

private suspend fun AppViewModel.songNotes(d: DTrack) {
    val key = songNotesKey(d)
    once(key) {
        val kept = g.onlineNotes.get(key)
        if (kept != null && System.currentTimeMillis() - kept.at < (if (kept.tracks.isEmpty()) DAY else 30 * DAY)) return@once kept
        fetch(key, setOf(noteFile(d).key), kept) { g.notesFinder.song(d.title, d.artist, noteFile(d)) }
    }
}

private suspend fun AppViewModel.fetch(key: String, files: Set<String>, kept: com.clickwheel.app.meta.OnlineNotes?, find: suspend () -> com.clickwheel.app.meta.OnlineNotes?): com.clickwheel.app.meta.OnlineNotes? {
    say(key, "Looking online…")
    return try {
        // nothing found is kept too, so it isn't searched for again every time
        val n = find() ?: kept?.takeIf { it.album != null || it.tracks.isNotEmpty() }?.copy(at = System.currentTimeMillis()) ?: com.clickwheel.app.meta.OnlineNotes(null, files = files)
        g.onlineNotes.put(key, n)
        say(key, if (n.album == null && n.tracks.isEmpty()) "Nothing found online for this one." else null)
        n
    } catch (e: kotlinx.coroutines.CancellationException) {
        say(key, null); throw e
    } catch (e: Exception) {
        if (kept == null) g.onlineNotes.drop(key)
        say(key, if (kept == null) NO_ANSWER else null)
        if (e !is IOException) android.util.Log.w("NotesPlayer", "notes", e)
        kept
    }
}
