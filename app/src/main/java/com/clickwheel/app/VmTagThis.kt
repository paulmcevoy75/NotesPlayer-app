package com.clickwheel.app

import org.jaudiotagger.tag.FieldKey
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/*
 * Tag This: on albums and songs that nothing names an artist for, you type what you know. It shows in the library
 * straight away (videos too – their names are kept in the app, since they can't hold tags). Then Look for This searches
 * iTunes and MusicBrainz with what you typed; you check the match as always. The tags go into the files once, at the end.
 */

/** What's typed in Tag This. */
data class TagThisText(val title: String, val artist: String, val album: String, val track: String, val year: String)

private const val UNKNOWN = "Unknown Artist"

/** Loose songs live in a made-up album per artist: that one can't be tagged as an album. */
private fun loose(key: String) = key.contains("|by:")

internal fun AppViewModel.tagThisRows(al: AlbumEntry): List<MenuItem> =
    if (al.artist != UNKNOWN || loose(al.key) || lockActive()) emptyList()
    else listOf(MenuItem("Tag This…", "type who it's by – then the app looks for the rest", chevron = false) {
        closeMenus(); tagThis.value = AppViewModel.TagThisTarget(al.tracks, al)
    })

internal fun AppViewModel.tagThisRows(d: DTrack): List<MenuItem> =
    if ((d.albumArtist != UNKNOWN && d.artist.isNotBlank() && d.artist != UNKNOWN) || lockActive()) emptyList()
    else listOf(MenuItem("Tag This…", "type who it's by – then the app looks for the rest", chevron = false) {
        closeMenus(); tagThis.value = AppViewModel.TagThisTarget(listOf(d), null)
    })

fun AppViewModel.tagThisStart(t: AppViewModel.TagThisTarget): TagThisText {
    val d = t.songs.first()
    fun known(a: String?) = a?.takeIf { it != UNKNOWN }.orEmpty()
    return if (t.album != null) TagThisText("", known(com.clickwheel.app.meta.AlbumLookup.likelyArtist(t.songs.map { it.artist })), t.album.title, "", t.album.year)
    else TagThisText(d.title, known(d.artist), if (loose(d.albumKey)) "" else d.album, d.trackNo.takeIf { it > 0 }?.toString().orEmpty(), d.t.year.takeIf { it > 0 }?.toString().orEmpty())
}

/** Shows what was typed straight away, gets it ready for the files, and offers Look for This. */
fun AppViewModel.saveTagThis(t: AppViewModel.TagThisTarget, x: TagThisText) {
    tagThis.value = null
    val artist = x.artist.trim(); val album = x.album.trim(); val title = x.title.trim(); val no = x.track.toIntOrNull() ?: 0
    val ids = t.songs.map { it.t.id }
    val whole = t.album ?: library.value.albumByKey[t.songs.first().albumKey]?.takeIf { !loose(it.key) && it.tracks.size == 1 }
    for (d in t.songs) {
        val m = LinkedHashMap<FieldKey, String>()
        m[FieldKey.ARTIST] = artist
        if (album.isNotBlank()) m[FieldKey.ALBUM] = album
        if (whole != null) m[FieldKey.ALBUM_ARTIST] = artist
        if (x.year.isNotBlank()) m[FieldKey.YEAR] = x.year
        if (t.album == null) {
            if (title.isNotBlank()) m[FieldKey.TITLE] = title
            if (no > 0) m[FieldKey.TRACK] = no.toString()
        }
        if (g.tagWriter.canWrite(d.t)) lookupWrites += d.t to m
        prefs.editSong(d.t.id, title.ifBlank { null } ?: prefs.songEdits.value[d.t.id]?.first, artist)
    }
    // a track number you typed counts at once, also for a video
    if (t.album == null && no > 0) prefs.setPlaces(mapOf(ids[0] to (t.songs[0].disc.coerceAtLeast(1) to no)))
    if (whole != null) {
        prefs.editAlbumArtist(ids, artist)
        if (album.isNotBlank() && album != whole.title) prefs.renameAlbum(whole.key, album)
    }
    logLookup("✓ typed: $artist – ${if (t.album != null) album else title}")
    askFollowUp(t.album, t.songs, artist, album, title)
}

/** The same question for a video under Videos. */
internal fun AppViewModel.askFollowUpVideo(v: com.clickwheel.app.data.VideoEntry, artist: String, title: String) {
    if (lockActive()) { toast("Saved"); return }
    showMenu("Follow Up on the Hint?", listOf(
        MenuItem("Yes, Find the Real Track", "searches for $artist – $title", chevron = false) {
            closeMenus()
            val item = SongItem(v.file.id, v.file.fileName, v.file.durationMs, null, true, "$artist $title")
            if (!lookForItem(item, artist, title)) toast("Saved – the app is busy with something else, so look for it later: hold it › Find This Video Online")
        },
        MenuItem("Not Now", "keep just what you typed", chevron = false) { closeMenus() },
    ))
}

/**
 * After you name an artist (Tag This, Edit Tags, Edit Title & Artist): what you typed already shows, and this offers to
 * find the real track or album with it. The files are written once, after that.
 */
internal fun AppViewModel.askFollowUp(al: AlbumEntry?, songs: List<DTrack>, artist: String, album: String, title: String) {
    if (lockActive()) { saveTypedTags(); return }
    showMenu("Follow Up on the Hint?", listOf(
        MenuItem(if (al != null) "Yes, Find the Real Album" else if (songs.size == 1) "Yes, Find the Real Track" else "Yes, Find the Real Tracks",
            "searches for $artist – ${if (al != null) "$album and its songs" else title.ifBlank { songs.first().title }}", chevron = false) {
            closeMenus()
            if (!lookFor(al, songs, artist, album, title)) {
                toast("Saved – the app is busy with something else, so look for it later: hold it › Find Online")
                saveTypedTags()
            }
        },
        MenuItem("Not Now", "keep just what you typed", chevron = false) { closeMenus(); saveTypedTags() },
    ))
}

/** The typed tags go into the files now, or together with what the running search finds. */
private fun AppViewModel.saveTypedTags() {
    if (lookupRun?.done == false) return
    viewModelScope.launch { g.job?.join(); if (lookupRun?.done != false) saveFoundTags() }
}
