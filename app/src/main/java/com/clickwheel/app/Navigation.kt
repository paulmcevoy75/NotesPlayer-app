package com.clickwheel.app

import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.TrackInfo

/*
 * What the app can show: the screens, the rows of a menu, the wheel and key presses, and what the liner-notes
 * screen needs.
 */

sealed class Screen(val key: String) {
    data object Main : Screen("main")
    data object Music : Screen("music")
    data object Artists : Screen("artists")
    data class ArtistAlbums(val artist: String) : Screen("artist:$artist")
    data object Albums : Screen("albums")
    data class Album(val albumKey: String) : Screen("album:$albumKey")
    data object Songs : Screen("songs")
    data object Folders : Screen("folders")
    data class Folder(val folder: String) : Screen("folder:$folder")
    data object NowPlaying : Screen("nowplaying")
    data class Notes(val trackId: Long?, val albumKey: String?) : Screen("notes:$trackId:$albumKey")
    data object Identify : Screen("identify")
    data object Settings : Screen("settings")
    data object Skins : Screen("skins")
    data class ArtistWith(val artist: String) : Screen("with:$artist")
    data class ArtistPair(val artist: String, val other: String) : Screen("pair:$artist|$other")
    data class Context(val token: Int, val title: String) : Screen("ctx:$token")
    data object Hidden : Screen("hidden")
    data object Videos : Screen("videos")
    data class VideoArtist(val artist: String) : Screen("vartist:$artist")
    data object VideoFolders : Screen("vfolders")
    data object VideoPlayer : Screen("vplayer")
    /** Songs that are on the phone more than once. */
    data object Duplicates : Screen("duplicates")
    /** Slow-downer: loop a stretch of the song and change its speed / pitch. */
    data object Loop : Screen("loop")
    /** Every starred song. */
    data object Favorites : Screen("favorites")
    data object Playlists : Screen("playlists")
    data class PlaylistView(val id: String) : Screen("playlist:$id")
    /** Record music (a gig, a practice) or a voice memo. */
    data object Recorder : Screen("recorder")
    data object Memos : Screen("memos")
    /** Everything recorded with ●: songs from gigs and voice memos, newest first. */
    data object Recordings : Screen("recordings")
    /** What's using the phone's space, folder by folder ("" = the top). */
    data class Storage(val path: String) : Screen("storage:$path")
    /** Settings, one group at a time. */
    data class SettingsGroup(val name: String) : Screen("settings:$name")
    /** Type to find songs, albums, artists and memos. */
    data object Search : Screen("search")
    /** One voice memo: actions, then its words. */
    data class MemoView(val at: Long) : Screen("memo:$at")
    /** The fractal visualizer for what's playing. */
    data object Visualizer : Screen("visualizer")
    /** What you've listened to, day by day, with play counts. */
    data object History : Screen("history")
    /** Albums whose files arrived most recently. */
    data object RecentlyAdded : Screen("recent")
    /** Spoken notes on the song that's playing (hold the wheel in Now Playing). */
    data object Annotate : Screen("annotate")
    /** Every song you've made notes on. */
    data object AnnotatedSongs : Screen("annotated")
    /** What you've played lately, newest first. */
    data object RecentlyPlayed : Screen("recentlyplayed")
    /** Albums by various artists. */
    data object Compilations : Screen("compilations")
    /** The PDFs kept with an artist ([album] null) or an album. */
    data class Pdfs(val artist: String?, val album: String?) : Screen("pdfs:$artist|$album")
    /** One PDF, page by page. */
    data class PdfView(val id: String) : Screen("pdf:$id")
}

class MenuItem(
    val label: String,
    val detail: String? = null,
    val chevron: Boolean = true,
    /** Long press (or holding the centre button) on this row. */
    val longAction: (() -> Unit)? = null,
    /** The song this row stands for (so the playing one can be highlighted). */
    val trackId: Long? = null,
    /** Album progress: true = a dot (heard to the end), false = room for one; null = no dot column. */
    val mark: Boolean? = null,
    /** Draws a progress bar under the row (0..1), e.g. while identifying. */
    val progress: Float? = null,
    /** A second, thinner bar (progress inside the current folder). */
    val subProgress: Float? = null,
    val action: () -> Unit = {},
)

sealed class WheelEvent {
    data object Menu : WheelEvent()
    data object Prev : WheelEvent()
    data object Next : WheelEvent()
    data object PlayPause : WheelEvent()
    data object Select : WheelEvent()
    data object SelectLong : WheelEvent()
    data class Tick(val delta: Int) : WheelEvent()
    /** The loop key: open the speed / loop practice screen. */
    data object Loop : WheelEvent()
    /** The ★ key: star (or unstar) the song. */
    data object Favorite : WheelEvent()
    /** The ● record key (double tap to start, unless Settings says one tap). */
    data object Record : WheelEvent()
    /** ◀◀ / ▶▶: back / forward through the song that's playing (held, it keeps going). */
    data object Rewind : WheelEvent()
    data object FastForward : WheelEvent()
    /** Repeat key: off → all → one. */
    data object Repeat : WheelEvent()
    /** Shuffle key. */
    data object Shuffle : WheelEvent()
}

data class NotesData(
    val track: TrackInfo?, val album: AlbumInfo?, val file: DTrack?, val albumTracks: List<TrackInfo>,
    /** Notes read out of a PDF for this song, and the PDF's overview of the set it's in. */
    val pdf: List<com.clickwheel.app.data.PdfNote> = emptyList(),
    val pdfOverview: List<com.clickwheel.app.data.PdfNote> = emptyList(),
    /** Who plays, from a booklet (used when the song's own info has no line-up). */
    val pdfCredits: List<com.clickwheel.app.model.Credit> = emptyList(),
    val french: Boolean = false,
    /** Your own spoken notes on this song (Annotate), in song order. */
    val myNotes: List<com.clickwheel.app.data.Note> = emptyList(),
    /** What to say while the online notes are on their way, or why there are none. */
    val status: String? = null,
)
data class VolumeUi(val level: Float = 0f, val shownAt: Long = 0L)
