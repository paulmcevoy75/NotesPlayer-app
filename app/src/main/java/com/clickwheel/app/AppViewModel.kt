package com.clickwheel.app

import android.app.Application
import android.content.IntentSender
import android.media.AudioManager
import com.clickwheel.app.rec.RecMode
import com.clickwheel.app.rec.RecordService
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.clickwheel.app.data.LinerNotes
import com.clickwheel.app.data.VideoEntry
import com.clickwheel.app.data.VideoFile
import com.clickwheel.app.meta.AcoustIdKeyException
import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.Track
import com.clickwheel.app.model.TrackInfo
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.objects
import com.clickwheel.app.player.PlayerConnection
import com.clickwheel.app.ui.SKINS
import com.clickwheel.app.ui.skinById
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

// ---------------------------------------------------------------- view model

/** Tracks longer than this carry on where you stopped them (Settings › Playback › Resume Long Tracks). */
internal const val LONG_TRACK_MS = 7 * 60_000L

/** Matches below this are shown but never written into files. */
const val MIN_SAVE_CONFIDENCE = 0.7

/** What the library is built from. */
internal data class LibraryInputs(
    val tracks: List<Track>,
    val hidden: Set<String>,
    val edits: Triple<Map<String, String>, Map<Long, Pair<String?, String?>>, Map<Long, String>>,
    val order: Map<Long, Pair<Int, Int>>,
)

class AppViewModel(internal val app: Application) : AndroidViewModel(app) {
    internal val g = (app as App).graph
    val prefs = g.prefs
    val store = g.store
    internal val player = PlayerConnection(app)
    val playerState = player.state
    val work: StateFlow<WorkState> = g.work

    internal val tracks = MutableStateFlow<List<Track>>(emptyList())
    val hasPermission = MutableStateFlow(false)
    val scanned = MutableStateFlow(false)
    internal var lastScan = 0L

    /** Lock Mode is on: only the Lock Mode playlist's songs exist (see VmLock.kt). */
    val lockOn = MutableStateFlow(System.currentTimeMillis() < (prefs.lockUntil.value.toLongOrNull() ?: 0L))
    /** Every song; in Lock Mode, only its songs. */
    internal val shownTracks = combine(tracks, lockOn, g.playlists.state) { all, locked, _ ->
        if (locked) lockIds().let { ids -> all.filter { it.id in ids } } else all
    }

    internal fun isOpen(t: Track) = Text.norm(t.folder).replace(" ", "").contains("geniusofdjango")
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    val library: StateFlow<LibraryIndex> = combine(
        shownTracks, store.version, prefs.hidden,
        combine(prefs.albumNames, prefs.songEdits, prefs.albumArtistEdits, prefs.songPlaces) { a, b, c, d -> Triple(a, b, c) to d },
    ) { t, _, hidden, edits -> LibraryInputs(t, hidden, edits.first, edits.second) }
        // While NotesPlayer is busy saving what it finds, its info changes many times a second: build the library
        // once things settle instead of after every change (each new library also rebuilds the menu on screen).
        .debounce(300)
        .map { (t, hidden, e, order) ->
            val t0 = System.currentTimeMillis()
            val (names, edits, aa) = e
            // tags NotesPlayer's old engine wrote aren't the files' own: ignored until the originals are back
            Library.build(t, hidden, { tr -> hasOldEngineTags(tr) }, names, edits, aa, order)
                .also {
                    if (com.clickwheel.app.data.WheelCheck.running) {
                        com.clickwheel.app.data.WheelCheck.libraryBuilds.incrementAndGet()
                        com.clickwheel.app.data.WheelCheck.libraryBuildMs.addAndGet(System.currentTimeMillis() - t0)
                    }
                }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, LibraryIndex.EMPTY)

    val stack = mutableStateListOf<Screen>(Screen.Main)
    val selection = mutableStateMapOf<String, Int>()
    val toast = MutableStateFlow<String?>(null)
    val writeRequests = MutableSharedFlow<IntentSender>(extraBufferCapacity = 1)
    val permissionRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val notesScroll = MutableSharedFlow<Int>(extraBufferCapacity = 32)
    val volume = MutableStateFlow(VolumeUi())

    /** Shows the Discogs token entry dialog. */
    val discogsDialog = MutableStateFlow(false)

    fun saveDiscogsToken(t: String) {
        prefs.setDiscogsToken(t)
        discogsDialog.value = false
        toast(if (t.isBlank()) "Token cleared" else "Token saved – Discogs is now searched too")
    }

    /** Shows the AcoustID key entry dialog. */
    val keyDialog = MutableStateFlow(false)

    fun acoustIdKey(): String = prefs.acoustIdKey.value.ifBlank { ACOUSTID_KEY }

    fun saveAcoustIdKey(k: String) {
        prefs.setAcoustIdKey(k)
        keyDialog.value = false
        toast(if (k.isBlank()) "Key cleared" else "Key saved")
    }

    /** The menu rows currently on screen (published by the UI so the wheel acts on exactly what you see). */
    @Volatile var visibleItems: List<MenuItem> = emptyList()

    internal val audio = app.getSystemService(AudioManager::class.java)

    init {
        player.connect()
        // the new tagging starts clean: the old engine's findings go, the files' original tags can come back
        g.playlists.ensure(LOCK_ID, "Lock Mode")
        watchLock()
        viewModelScope.launch { store.load(); cleanStartOnce(); offerRestoreOnce(); autoFindOnline() }
        rememberLastSong()
        // open on the chosen screen once the library is there
        viewModelScope.launch { library.first { it.songs.isNotEmpty() }; applyStartScreen() }
        watchForTheBoxSet()
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                if (playerState.value.isPlaying) player.refresh()
                runCatching { trackListening() }
            }
        }
        player.setRepeat(repeatModeOf(prefs.repeat.value))
    }

    override fun onCleared() {
        player.release()
    }

    // ------------------------------------------------------------ library

    fun onPermission(granted: Boolean) {
        hasPermission.value = granted
        // first time with permission: if songs were renumbered (new phone, restored backup), move their data over
        val a = app as App
        if (granted && a.remapPending) {
            a.remapPending = false
            viewModelScope.launch {
                val moved = withContext(Dispatchers.IO) { runCatching { com.clickwheel.app.data.IdRemap.run(app) }.getOrDefault(false) }
                if (moved) { toast("Found your saved song information – reopening…"); delay(1200); a.restart() }
            }
        }
        if (granted && System.currentTimeMillis() - lastScan > 1_500) rescan()
    }

    /** One more permission (photos, for Storage): ask for it, then carry on with what wanted it. */
    val singlePermissionRequests = MutableSharedFlow<String>(extraBufferCapacity = 1)
    internal var afterPermission: ((Boolean) -> Unit)? = null
    fun onExtraPermission(granted: Boolean) { afterPermission?.invoke(granted); afterPermission = null }
    internal fun askPermission(p: String, then: (Boolean) -> Unit) { afterPermission = then; singlePermissionRequests.tryEmit(p) }

    // ------------------------------------------------------------ videos

    val videos = MutableStateFlow<List<VideoEntry>>(emptyList())
    val videoFullscreen = MutableStateFlow(false)
    internal val allVideoFiles = MutableStateFlow<List<VideoFile>>(emptyList())

    fun player() = player.player()

    /** How many videos there are in all (free shows 3). */

    /** Videos that are really songs (one still picture all the way through). */
    internal val stillVideos = MutableStateFlow<Set<Long>>(emptySet())

    internal fun rescanVideos() {
        viewModelScope.launch {
            allVideoFiles.value = g.videos.scan()
            refreshVideos()
        }
    }

    /** Re-describe the videos (all but ignored folders): quickly from names first, then with YouTube titles. */
    internal fun refreshVideos() {
        viewModelScope.launch {
            if (lockOn.value) { videos.value = emptyList(); return@launch }
            val ignored = prefs.ignoredVideoFolders.value
            val all = allVideoFiles.value.filter { f -> ignored.none { f.folder.startsWith(it) } }
            // songs saved as .mp4 (cover picture only) go to the music, not the videos
            val st = g.videos.stillPictures(allVideoFiles.value)
            if (st != stillVideos.value) {
                stillVideos.value = st; g.stillVideos = st
                tracks.value = runCatching { g.library.scan() }.getOrDefault(tracks.value)
            }
            val files = all.filter { it.id !in st }
            videos.value = g.videos.describe(files, library.value.artists, online = false).map { withFoundNames(it) }
            videos.value = g.videos.describe(files, library.value.artists, online = true).map { withFoundNames(it) }
        }
    }

    /** A video's title and artist as approved on Find Music Online (videos can't hold tags, so they're kept in the app). */
    internal fun withFoundNames(v: VideoEntry): VideoEntry =
        prefs.songEdits.value[v.file.id]?.let { (t, a) -> v.copy(title = t ?: v.title, artist = a ?: v.artist) } ?: v

    internal fun videoItem(v: VideoEntry) = MediaItem.Builder()
        .setMediaId("v${v.file.id}")
        .setUri(v.file.uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(v.title).setArtist(v.artist).setAlbumTitle("Videos").build())
        .build()

    fun playVideos(list: List<VideoEntry>, start: Int) {
        if (list.isEmpty()) return
        player.play(list.map { videoItem(it) }, start)
        stack.remove(Screen.VideoPlayer)
        push(Screen.VideoPlayer)
    }

    fun currentVideo(): VideoEntry? = playerState.value.mediaId?.takeIf { it.startsWith("v") }
        ?.removePrefix("v")?.toLongOrNull()?.let { id -> videos.value.firstOrNull { it.file.id == id } }

    internal fun ignoreVideoFolder(f: String) {
        prefs.setVideoFolderIgnored(f, true); closeMenus(); refreshVideos()
        toast("${Library.folderLabel(f)} left out – bring it back in Settings › Videos › Video Folders")
    }

    internal fun videoLong(v: VideoEntry): () -> Unit = {
        showMenu(v.title, listOf(
            MenuItem("Edit Title & Artist…", "put wrong names right – kept in the app, since videos can't hold tags", chevron = false) { closeMenus(); editVideo.value = v },
            MenuItem("Find This Video Online", "who it's by, from its name – you check it first", chevron = false) { closeMenus(); findVideoOnline(v) },
            MenuItem("Ignore This Folder", Library.folderLabel(v.file.folder), chevron = false) { ignoreVideoFolder(v.file.folder) },
            MenuItem("Select Several…", "to delete a few at once – then press the others", chevron = false) { closeMenus(); toggleVideoPick(v.file.id) },
            MenuItem("Delete Video…", "deletes the file from your phone") { deleteVideoMenu(v) },
            MenuItem("Cancel", null, chevron = false) { closeMenus() },
        ))
    }

    /** One video in a list: plays it, or while videos are being picked, ticks it on or off (holding does the same). */
    private fun videoRow(v: VideoEntry, list: List<VideoEntry>, i: Int, sub: String): MenuItem {
        val picked = videoPicked.value
        if (picked.isEmpty()) return MenuItem(v.title, sub, chevron = false, longAction = videoLong(v)) { playVideos(list, i) }
        val box = if (v.file.id in picked) "☑ " else "☐ "
        return MenuItem(box + v.title, sub, chevron = false, longAction = { toggleVideoPick(v.file.id) }) { toggleVideoPick(v.file.id) }
    }

    /** The rows at the top while picking: they take the place of Play All. */
    private fun videoPickRows(here: List<VideoEntry>): List<MenuItem> {
        val picked = videoPicked.value
        val allHere = here.all { it.file.id in picked }
        return listOf(
            MenuItem("Delete ${picked.size} Selected…", "press more videos to add or take them out", chevron = false) { confirmDeleteVideos() },
            MenuItem(if (allHere) "Unselect All Here" else "Select All Here", "${here.size} video(s)", chevron = false) {
                val ids = here.map { it.file.id }.toSet()
                videoPicked.value = if (allHere) videoPicked.value - ids else videoPicked.value + ids
                if (videoPicked.value.isEmpty()) selection[stack.last().key] = 0
            },
            MenuItem("Cancel Selection", null, chevron = false) { videoPicked.value = emptySet(); selection[stack.last().key] = 0 },
        )
    }

    /** How many rows sit above the videos on this screen, picking or not (keeps the highlight on the same video). */
    private fun videoHeadRows(picking: Boolean) = if (picking) 3 else if (stack.last() == Screen.Videos) 1 else 0

    fun toggleVideoPick(id: Long) {
        val before = videoHeadRows(videoPicked.value.isNotEmpty())
        videoPicked.value = if (id in videoPicked.value) videoPicked.value - id else videoPicked.value + id
        val after = videoHeadRows(videoPicked.value.isNotEmpty())
        if (before != after) selection[stack.last().key] = (selectionOf(stack.last()) + after - before).coerceAtLeast(0)
    }

    /** Asks once, then Android asks too. */
    fun confirmDeleteVideos() {
        val picked = videos.value.filter { it.file.id in videoPicked.value }
        if (picked.isEmpty()) { videoPicked.value = emptySet(); return }
        val n = picked.size
        showMenu("Delete $n video${if (n == 1) "" else "s"}?", listOf(
            MenuItem("Cancel", "keep them", chevron = false) { closeMenus() },
            MenuItem("Yes, Delete ${if (n == 1) "It" else "All $n"}", "the files are deleted from the phone – this can't be undone", chevron = false) {
                closeMenus()
                videoPicked.value = emptySet()
                selection[stack.last().key] = 0
                startVideoDelete(picked.map { it.file })
            },
        ))
    }

    internal fun videoItems(): List<MenuItem> {
        val vs = videos.value
        if (vs.isEmpty()) return listOf(MenuItem("No videos found", if (allVideoFiles.value.isEmpty()) "allow video access when asked, then reopen" else "all video folders are ignored – Settings › Videos", chevron = false) { rescanVideos() })
        val all = vs.sortedBy { it.title.lowercase() }
        if (!prefs.videosInFolders.value) return (if (videoPicked.value.isEmpty()) listOf(MenuItem("Play All", "${vs.size}", chevron = false) { playVideos(all, 0) }) else videoPickRows(all)) +
            all.mapIndexed { i, v -> videoRow(v, all, i, listOf(v.artist, fmt(v.file.durationMs)).joinToString(" · ")) }
        return listOf(MenuItem("Play All", "${vs.size}", chevron = false) { playVideos(all, 0) }) +
            vs.groupBy { it.artist }.toSortedMap(String.CASE_INSENSITIVE_ORDER).map { (artist, list) ->
                MenuItem(artist, "Videos · ${list.size}", longAction = {
                    val fs = list.map { it.file.folder }.distinct()
                    showMenu(artist, fs.map { f -> MenuItem("Ignore “${Library.folderLabel(f)}”", "leave this folder's videos out", chevron = false) { ignoreVideoFolder(f) } } +
                        MenuItem("Cancel", null, chevron = false) { closeMenus() })
                }) { push(Screen.VideoArtist(artist)) }
            }
    }

    internal fun videoArtistItems(artist: String): List<MenuItem> {
        val list = videos.value.filter { it.artist == artist }.sortedBy { it.title.lowercase() }
        val head = if (videoPicked.value.isEmpty() || list.isEmpty()) emptyList() else videoPickRows(list)
        return head + list.mapIndexed { i, v ->
            videoRow(v, list, i, fmt(v.file.durationMs) + if (v.fromYouTube) " · YouTube" else "")
        }.ifEmpty { empty() }
    }

    /** Every folder with videos: ✓ shown, blank = ignored. Each toggles on its own. */
    internal fun videoFolderItems(): List<MenuItem> {
        val ignored = prefs.ignoredVideoFolders.value
        val folders = allVideoFiles.value.filter { it.id !in stillVideos.value }.groupBy { it.folder }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
        if (folders.isEmpty()) return listOf(MenuItem("No videos found on this phone", "allow video access, then press to look again", chevron = false) { permissionRequests.tryEmit(Unit); rescanVideos() })
        return folders.map { (f, list) ->
            val off = f in ignored
            MenuItem((if (off) "    " else "✓ ") + Library.folderLabel(f), "${list.size} video(s)", chevron = false) {
                prefs.setVideoFolderIgnored(f, !off)
                refreshVideos()
            }
        }
    }

    fun rescan() {
        rescanVideos()
        lastScan = System.currentTimeMillis()
        viewModelScope.launch {
            tracks.value = runCatching { g.library.scan() }.getOrDefault(tracks.value)
            scanned.value = true
        }
    }

    // ------------------------------------------------------------ navigation

    fun push(s: Screen) {
        if (s == Screen.NowPlaying) stack.remove(Screen.NowPlaying)
        stack.add(s)
        if (s is Screen.Notes) fillNotesLater(s.trackId, s.releaseId)
        if (s is Screen.Album || s is Screen.Folder || s is Screen.PlaylistView) placeCursor(s)
    }

    /** Lists where the highlight follows the song that's playing, until you turn the wheel. */
    internal val following = HashSet<String>()
    fun follows(s: Screen) = s.key in following

    /**
     * Opening an album (folder, playlist): the song that's playing is highlighted, and stays highlighted as the
     * album plays on, until you turn the wheel. An album you were part-way through opens on the first song you
     * haven't heard yet.
     */
    internal fun placeCursor(s: Screen) {
        following -= s.key
        val rows = runCatching { items(s) }.getOrDefault(emptyList())
        val playing = playerState.value.mediaId?.toLongOrNull()
        val at = rows.indexOfFirst { playing != null && it.trackId == playing }
        if (at >= 0) { selection[s.key] = at; following += s.key; return }
        if (s is Screen.Album) {
            val dots = g.listening.dots(s.albumKey)
            if (dots.isNotEmpty()) rows.indexOfFirst { it.trackId != null && it.trackId !in dots }.takeIf { it >= 0 }?.let { selection[s.key] = it }
        }
    }

    internal val notesTried = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Identification is kept quick; Wikipedia notes for a song or album are fetched the first time they're opened. */
    internal fun fillNotesLater(trackId: Long?, releaseId: String?) {
        g.scope.launch {
            runCatching {
                releaseId?.let { r ->
                    val a = store.album(r)
                    // Notes found by an earlier version that don't even name the artist were for something else.
                    val wrong = a?.wikiSummary != null && !g.wiki.mentions(a.wikiTitle.orEmpty() + " " + a.wikiSummary, a.artist)
                    if (a != null && wrong) store.putAlbum(a.copy(wikiTitle = null, wikiSummary = null, wikiUrl = null, infobox = emptyList(), personnel = emptyList()))
                    val cur = store.album(r)
                    if (cur != null && (!cur.wikiChecked || wrong) && notesTried.add("a$r")) store.putAlbum(g.enricher.deepen(cur.copy(wikiChecked = false)))
                }
                trackId?.let { id ->
                    val t = store.track(id)
                    if (t != null && t.wikiSummary == null && notesTried.add("t$id")) {
                        g.enricher.songWiki(t.title, t.artist)?.let { p ->
                            store.putTrack(t.copy(wikiTitle = p.title, wikiSummary = p.summary, wikiUrl = p.url))
                        }
                    }
                }
            }
        }
    }

    /** Full-screen video's slow-downer is on (clock pressed). */
    val videoSlowMode = MutableStateFlow(false)

    /** The visualizer filling the whole phone. */
    val vizFullscreen = MutableStateFlow(false)

    fun back() {
        // full-screen video stays until its close mark is tapped
        if (videoFullscreen.value) return
        if (vizFullscreen.value) { vizFullscreen.value = false; return }
        if (pdfFullscreen.value) { pdfFullscreen.value = false; return }
        if (stack.last() == Screen.Memos && memoPicked.value.isNotEmpty()) { memoPicked.value = emptySet(); return }
        if ((stack.last() == Screen.Videos || stack.last() is Screen.VideoArtist) && videoPicked.value.isNotEmpty()) {
            videoPicked.value = emptySet(); selection[stack.last().key] = 0; return
        }
        if (stack.last() == Screen.Loop && loop.value.editing != null) { loop.value = loop.value.copy(editing = null); return }
        if (stack.last() == Screen.Skins) previewSkin.value = null
        if (stack.last() == Screen.NowPlaying && backFromNowPlaying()) return
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Skin being previewed while scrolling the Skins list (null = the saved one). */
    val previewSkin = MutableStateFlow<String?>(null)

    fun selectionOf(s: Screen): Int = selection[s.key] ?: 0
    fun resetSelection(s: Screen) { selection[s.key] = 0 }

    internal fun moveSelection(d: Int) {
        val top = stack.last()
        following -= top.key
        val n = visibleItems.size
        if (n == 0) return
        selection[top.key] = (selectionOf(top) + d).coerceIn(0, n - 1)
        if (top == Screen.Skins) previewSkin.value = SKINS.getOrNull(selectionOf(top))?.id
    }

    fun longPressItem(index: Int) {
        touched()
        val top = stack.last()
        selection[top.key] = index
        visibleItems.getOrNull(index)?.longAction?.invoke()
    }

    // ------------------------------------------------------------ hiding folders

    internal val contextMenus = HashMap<Int, List<MenuItem>>()
    internal var contextToken = 0

    /** Long-press menu for an artist / album / folder / song: playlists, play next, hide its folder. */
    /** Non-null while renaming an album: its library key and current name. */
    val renameAlbum = MutableStateFlow<Pair<String, String>?>(null)

    // ------------------------------------------------------------ sharing files

    /** Android's share sheet, opened by the activity. */
    val shareRequests = MutableSharedFlow<android.content.Intent>(extraBufferCapacity = 1)

    // ------------------------------------------------------------ deleting files (asks twice, then Android asks too)

    val deleteRequests = MutableSharedFlow<IntentSender>(extraBufferCapacity = 1)
    internal var pendingDelete: List<Track>? = null
    internal var pendingVideoDelete: List<VideoFile>? = null

    /** Find Duplicates (see VmDuplicates.kt): what was found, null before the first search. */
    val duplicates = MutableStateFlow<List<Duplicates.Group>?>(null)
    /** Copies ticked for deleting (file ids). */
    val dupPicked = MutableStateFlow<Set<Long>>(emptySet())

    // ------------------------------------------------------------ playlists

    val playlists = g.playlists.state

    /** Non-null while the "new playlist" name box is open: the songs to put in it. */
    val newPlaylist = MutableStateFlow<List<Long>?>(null)

    /** Non-null while renaming that playlist. */
    val renamePlaylist = MutableStateFlow<String?>(null)

    // ------------------------------------------------------------ tag editor

    /** Songs whose tags are being edited: one song, or a whole folder ([folder] set). */
    data class TagEditTarget(val songs: List<DTrack>, val folder: String?)
    val tagEdit = MutableStateFlow<TagEditTarget?>(null)
    /** The fields the editor shows, in order. */
    val tagFields = listOf(
        org.jaudiotagger.tag.FieldKey.TITLE to "Title", org.jaudiotagger.tag.FieldKey.ARTIST to "Artist",
        org.jaudiotagger.tag.FieldKey.ALBUM to "Album", org.jaudiotagger.tag.FieldKey.ALBUM_ARTIST to "Album Artist",
        org.jaudiotagger.tag.FieldKey.TRACK to "Track #", org.jaudiotagger.tag.FieldKey.DISC_NO to "Disc #",
        org.jaudiotagger.tag.FieldKey.YEAR to "Year", org.jaudiotagger.tag.FieldKey.GENRE to "Genre",
        org.jaudiotagger.tag.FieldKey.COMPOSER to "Composer", org.jaudiotagger.tag.FieldKey.COMMENT to "Comment",
    )

    /** Tag This: an Unknown Artist album ([album] set) or song you're typing the names of. */
    data class TagThisTarget(val songs: List<DTrack>, val album: AlbumEntry?)
    val tagThis = MutableStateFlow<TagThisTarget?>(null)
    /** The search that's going on, and the track order check. */
    internal var lookupRun: LookupRun? = null
    internal var orderJob: kotlinx.coroutines.Job? = null

    /** The song whose title / artist is being edited (shows the dialog). */
    val editSong = MutableStateFlow<DTrack?>(null)
    /** The same for a video under Videos. */
    val editVideo = MutableStateFlow<VideoEntry?>(null)

    /** Main menu shows the cover full size while music plays; any key or tap brings the menu back. */
    val artMode = MutableStateFlow(false)
    val lastInput = MutableStateFlow(System.currentTimeMillis())

    /** Run once the queued tag writes are done (Rebuild from Zero restores the original tags first). */
    internal var afterWrites: (() -> Unit)? = null

    // ------------------------------------------------------------ playback

    internal fun toMediaItem(d: DTrack): MediaItem {
        val cover = store.album(d.info?.releaseId)?.coverUrl?.let { Uri.parse(it) }
        return MediaItem.Builder()
            .setMediaId(d.t.id.toString())
            .setUri(d.t.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(d.title)
                    .setArtist(d.artist)
                    .setAlbumTitle(d.album)
                    .setAlbumArtist(d.albumArtist)
                    .setArtworkUri(cover)
                    .build()
            )
            .build()
    }

    /**
     * Plays [list] from [start]. [album] is the album it's from (for Settings › When an Album Ends); [shuffle]
     * null keeps the Shuffle key's setting.
     */
    fun playList(list: List<DTrack>, start: Int, shuffle: Boolean? = null, album: String? = null, show: Boolean = true) {
        if (list.isEmpty()) return
        queueAlbum = album; queueIsFavorites = false
        // a "Shuffle …" row shuffles that list; anything else plays in order unless the Shuffle key is on
        player.play(list.map { toMediaItem(it) }, start, shuffle ?: shuffleKeyOn)
        if (show) push(Screen.NowPlaying)
    }

    internal fun playAlbum(al: AlbumEntry, start: Int, show: Boolean = true) = playList(al.tracks, start, album = al.key, show = show)

    // ------------------------------------------------------------ files opened from other apps

    /** A file opened with NotesPlayer (not from the library). It can be saved into the library. */
    data class ExternalFile(val uri: Uri, val mime: String, val name: String) {
        val isVideo get() = mime.startsWith("video/")
        val mediaId get() = "x:$uri"
    }
    val external = MutableStateFlow<ExternalFile?>(null)
    /** Shows the Save dialog for the opened file. */
    val saveDialog = MutableStateFlow(false)

    /** Seek: 3 s per click, faster when turning quickly. */
    internal var lastScrub = 0L
    internal var scrubRun = 0
    /** When the wheel last scrubbed (Now Playing shows the time big for a moment). */
    val scrubShownAt = MutableStateFlow(0L)

    // ------------------------------------------------------------ speed & loop ("slow downer")

    data class LoopState(
        val mediaId: String? = null,
        val enabled: Boolean = false,
        val startMs: Long = 0,
        val endMs: Long = 0,
        val speed: Float = 1f,
        /** semitones, −12..+12 */
        val pitch: Int = 0,
        /** which value the wheel is changing: "start", "end", "speed", "pitch" */
        val editing: String? = null,
        /** After Reset Start / Reset End: "start" or "end" is being picked again – the wheel jogs the sound at half speed. */
        val jog: String? = null,
    )
    val loop = MutableStateFlow(LoopState())
    internal var loopJob: kotlinx.coroutines.Job? = null

    internal var jogJob: kotlinx.coroutines.Job? = null

    internal var loopStartSet = false

    internal val discogsExtras = java.util.concurrent.ConcurrentHashMap<String, com.clickwheel.app.meta.Discogs.Extras>()

    internal val articles = java.util.concurrent.ConcurrentHashMap<String, List<Pair<String, String>>>()

    // ------------------------------------------------------------ settings, by group

    internal val startNames = linkedMapOf("artists" to "Artists", "main" to "Main Menu", "playing" to "Last Song Played")

    /** Languages for transcription and Wikipedia: BCP-47 code -> name ("" = the phone's own). */
    val languages = linkedMapOf(
        "" to "Phone's language", "en" to "English", "es" to "Español", "fr" to "Français", "de" to "Deutsch", "it" to "Italiano",
        "pt" to "Português", "nl" to "Nederlands", "sv" to "Svenska", "da" to "Dansk", "no" to "Norsk", "fi" to "Suomi",
        "pl" to "Polski", "cs" to "Čeština", "hu" to "Magyar", "ro" to "Română", "el" to "Ελληνικά", "tr" to "Türkçe",
        "ru" to "Русский", "uk" to "Українська", "ar" to "العربية", "he" to "עברית", "hi" to "हिन्दी", "bn" to "বাংলা",
        "id" to "Bahasa Indonesia", "ms" to "Bahasa Melayu", "th" to "ไทย", "vi" to "Tiếng Việt", "zh" to "中文",
        "ja" to "日本語", "ko" to "한국어",
    )
    // ------------------------------------------------------------ search

    val searchQuery = MutableStateFlow("")

    // ------------------------------------------------------------ playing a song in its album

    /** Plays a song as part of its album: the rest of the album follows, and Back goes to the album. */
    fun playInAlbum(d: DTrack) {
        val al = library.value.albumByKey[d.albumKey]
        if (al == null) { playList(listOf(d), 0); return }
        playAlbum(al, al.tracks.indexOfFirst { it.t.id == d.t.id }.coerceAtLeast(0))
    }

    /**
     * Back from Now Playing always leads through the song's own album (with the song picked) and then the
     * artist's albums (with the album picked) – however you got there.
     */
    internal fun backFromNowPlaying(): Boolean {
        val d = currentTrack() ?: return false
        val al = library.value.albumByKey[d.albumKey] ?: return false
        val shelf = Library.artistShelf(al.artist)
        val lib = library.value
        if (Library.isVarious(al.artist)) {
            // a compilation: back through Music › Compilations
            stack.clear()
            stack += Screen.Main; stack += Screen.Music; stack += Screen.Compilations
            selection[Screen.Compilations.key] = lib.albums.filter { isMusicAlbum(it) && Library.isVarious(it.artist) }.indexOfFirst { it.key == al.key }.coerceAtLeast(0)
            val albumScreen = Screen.Album(al.key)
            selection[albumScreen.key] = tagThisRows(al).size + al.tracks.indexOfFirst { it.t.id == d.t.id }.coerceAtLeast(0)
            following += albumScreen.key
            stack += albumScreen
            return true
        }
        stack.clear()
        stack += Screen.Main; stack += Screen.Music; stack += Screen.Artists
        selection[Screen.Artists.key] = shownArtists(lib).indexOfFirst { Text.norm(it) == Text.norm(shelf) }.coerceAtLeast(0)
        val artistScreen = Screen.ArtistAlbums(shelf)
        stack += artistScreen
        // the artist page starts with All Songs / Shuffle, then the albums
        val albums = musicAlbumsOf(lib, shelf)
        val head = if (shelf == "Unknown Artist") 0 else 1 // All Songs is first
        selection[artistScreen.key] = head + albums.indexOfFirst { it.key == al.key }.coerceAtLeast(0)
        val albumScreen = Screen.Album(al.key)
        selection[albumScreen.key] = tagThisRows(al).size + al.tracks.indexOfFirst { it.t.id == d.t.id }.coerceAtLeast(0)
        following += albumScreen.key
        stack += albumScreen
        return true
    }

    // ------------------------------------------------------------ opening where you left off

    internal var startApplied = false

    /** Called once the library is loaded: open on the screen chosen in Settings. */
    internal fun applyStartScreen() {
        if (startApplied) return
        startApplied = true
        if (stack.size > 1) return // something else (a notification, a shared file) already opened a screen
        when (prefs.startScreen.value) {
            "artists" -> { push(Screen.Music); push(Screen.Artists) }
            "playing" -> {
                val d = library.value.byId[prefs.lastTrack] ?: run { push(Screen.Music); push(Screen.Artists); return }
                if (playerState.value.count == 0) {
                    val al = library.value.albumByKey[d.albumKey]
                    val list = al?.tracks ?: listOf(d)
                    player.play(list.map { toMediaItem(it) }, list.indexOfFirst { it.t.id == d.t.id }.coerceAtLeast(0), positionMs = prefs.lastPos, autoPlay = false)
                }
                push(Screen.NowPlaying)
            }
        }
    }

    /** Remembers the song playing and where, every few seconds, for "Open On: Last Song Played". */
    internal fun rememberLastSong() {
        viewModelScope.launch {
            var lastSaved = 0L
            playerState.collect { ps ->
                val id = ps.mediaId?.toLongOrNull() ?: return@collect
                val now = System.currentTimeMillis()
                if (now - lastSaved > 4000 || !ps.isPlaying) { lastSaved = now; prefs.saveLast(id, player.player()?.currentPosition ?: ps.positionMs) }
            }
        }
    }

    /** Share what's playing (Now Playing's share arrow). */
    fun shareCurrent() {
        val d = currentTrack() ?: run { toast("Nothing to share"); return }
        share(d.title, listOf(d))
    }

    // ------------------------------------------------------------ the tip card (VmTips.kt)

    val tipCard = MutableStateFlow(false)

    // ------------------------------------------------------------ backup to a file

    /** Asks where to save the backup (the name to suggest). */
    val backupRequests = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val restoreRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    // ------------------------------------------------------------ storage

    val storageFiles = MutableStateFlow<List<com.clickwheel.app.data.StoredFile>?>(null)
    internal val storageScan by lazy { com.clickwheel.app.data.StorageScan(app) }

    // ------------------------------------------------------------ Organization: add a folder

    val folderRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // ------------------------------------------------------------ PDFs attached to artists and albums

    val pdfRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Whose PDF is being picked: (owner, what to call it); null = The Genius of Django booklet. */
    internal var pendingAttach: Pair<String, String>? = null
    val pdfWork = MutableStateFlow<String?>(null)
    val pdfsVersion get() = g.pdfs.version
    /** Bumped when the Genius of Django booklet's notes are filed with songs. */
    val pdfNotesVersion get() = g.pdfNotes.version
    /** A PDF filling the whole phone (centre button on a PDF). */
    val pdfFullscreen = MutableStateFlow(false)

    // ------------------------------------------------------------ The Genius of Django booklet

    /** Notes in French when the phone (or Settings › language) is French. */
    val french get() = prefs.language.value.ifBlank { java.util.Locale.getDefault().language }.lowercase().startsWith("fr")

    /** "Congratulations! You have excellent taste!" – shown once, when the box set turns up in the library. */
    val djangoEgg = MutableStateFlow(false)
    internal var booklet: com.clickwheel.app.meta.DjangoBooklet.Booklet? = null

    // ------------------------------------------------------------ saving tags

    /** One batch of file changes that needs the user's permission. */
    internal sealed class WriteOp {
        abstract val tracks: List<Track>
        class Save(val items: List<SaveItem>) : WriteOp() { override val tracks get() = items.map { it.track } }
        class Restore(val items: List<Pair<Track, Map<String, String>>>) : WriteOp() { override val tracks get() = items.map { it.first } }
        /** Fields typed into the tag editor, per file. */
        class Fields(val items: List<Pair<Track, Map<org.jaudiotagger.tag.FieldKey, String>>>) : WriteOp() { override val tracks get() = items.map { it.first } }
    }

    /** @param replace overwrite existing values (false = only fill blanks). */
    internal class SaveItem(val track: Track, val info: TrackInfo, val replace: Boolean)

    internal val writeQueue = ArrayDeque<WriteOp>()
    internal var awaiting: WriteOp? = null
    /** Tags you approved on the Find Albums Online review screens, waiting to go into the files (one Android question for all). */
    internal val lookupWrites = ArrayList<Pair<Track, Map<org.jaudiotagger.tag.FieldKey, String>>>()
    internal val lookupAlbums = mutableSetOf<String>()
    internal val lookupSongs = mutableSetOf<Long>()
    /** What Find Music Online has done, newest first (the running list in Settings › Organization). */
    val lookupLog = MutableStateFlow<List<String>>(emptyList())

    // ------------------------------------------------------------ recorder

    val recState get() = g.recorder.state
    /** Just "is it recording" – changes rarely, so the whole screen doesn't redraw with every meter update. */
    val recActive: StateFlow<Boolean> = g.recorder.state.map { it.active }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** What the recording menu shows (also changes rarely). */
    data class RecMenuKey(val active: Boolean, val mode: RecMode, val split: Boolean, val marks: Int, val error: String?)
    val recMenu: StateFlow<RecMenuKey> = g.recorder.state.map { RecMenuKey(it.active, it.mode, it.split, it.marks, it.error) }
        .distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, RecMenuKey(false, RecMode.AUTO, true, 0, null))
    /** What saving is doing right now ("Finding where the songs start…"), or null. */
    val recBusy = MutableStateFlow<String?>(null)
    /** Where the last recording went (shown in Recordings and Voice Memos). */
    val lastSaved = MutableStateFlow<String?>(null)
    val micRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal var pendingRec: Pair<RecMode, Boolean>? = null
    /** Music that was playing when a quick memo started, to carry on with afterwards. */
    internal var resumeAfterMemo = false
    internal var quickMemo = false
    /** Starting a recording from the menu takes two presses: what's armed, and since when. */
    internal var armed: Pair<String, Long>? = null
    internal var lastPlayPress = 0L
    internal var playingBeforePress = false
    val memoList = MutableStateFlow(runCatching { g.saver.memos() }.getOrDefault(emptyList()))

    internal var lastRecTap = 0L
    internal var recHintJob: kotlinx.coroutines.Job? = null

    /** Voice memos picked for deleting: hold one to start, then each press adds or takes one out. */
    val memoPicked = MutableStateFlow<Set<Long>>(emptySet())

    /** Videos picked for deleting (file ids): Select Several… on a video's menu starts it, then each press adds or takes one out. */
    val videoPicked = MutableStateFlow<Set<Long>>(emptySet())
    internal var memosBeingDeleted: Set<Long> = emptySet()

    /** The words of the memo on screen scroll on from the last action. */
    @Volatile var memoTextAtTop = true

    // ------------------------------------------------------------ repeat, shuffle, and when an album ends

    internal val albumEndNames = linkedMapOf(
        "stop" to "Stop", "repeat" to "Repeat the Album", "next" to "Play the Artist's Next Album", "favorites" to "Play Your Favorites",
    )
    internal val repeatNames = linkedMapOf("off" to "Off", "all" to "Repeat All", "one" to "Repeat One")
    internal val vizNames = linkedMapOf("kaleido" to "Kaleidoscope", "kandinsky" to "Kandinsky", "strings" to "Strings", "tree" to "Fractal Tree")

    /** The Shuffle key: stays on for whatever you play next, until you press it again. */
    internal var shuffleKeyOn = false

    /** The album the queue was started from (for When an Album Ends), or null for other lists. */
    internal var queueAlbum: String? = null
    internal var queueIsFavorites = false
    internal var endHandled = false

    // ------------------------------------------------------------ what you listen to (history, dots, long tracks)

    internal var heardId: String? = null
    internal var heardMs = 0L
    internal var heardLastPos = 0L
    internal var heardCounted = false
    internal var heardDotted = false
    internal var lastResumeSave = 0L

    val listeningVersion get() = g.listening.version
    val annotationsVersion get() = g.annotations.version
    val sectionsVersion get() = g.sections.version

    internal val historyDays = 61

    // ------------------------------------------------------------ annotate: spoken notes on a song

    /** While a note is being recorded: the song and where in it the note goes. */
    internal var annotating: Pair<Long, Long>? = null
    val annotateNow = MutableStateFlow(false)
    val annotateBusy = MutableStateFlow<String?>(null)
    internal var pendingAnnotate = false

    // ------------------------------------------------------------ credits, licences, privacy

    val licensesRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

}
