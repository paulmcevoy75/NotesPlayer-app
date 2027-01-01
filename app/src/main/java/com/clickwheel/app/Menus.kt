package com.clickwheel.app

import android.os.Build
import com.clickwheel.app.AppViewModel.TagEditTarget
import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import com.clickwheel.app.ui.SKINS
import com.clickwheel.app.ui.skinById
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/*
 * Every menu: the rows each screen shows, screen titles, the Settings groups, pop-up menus, search, credits and privacy.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

internal fun AppViewModel.settingsGroup(name: String): List<MenuItem> {
    val lib = library.value
    fun onOff(v: Boolean) = if (v) "On" else "Off"
    return when (name) {
        "Playback" -> listOf(
            MenuItem("When an Album Ends", albumEndNames[prefs.albumEnd.value] ?: "Stop", chevron = false) {
                val keys = albumEndNames.keys.toList()
                prefs.albumEnd.set(keys[(keys.indexOf(prefs.albumEnd.value) + 1) % keys.size])
            },
            MenuItem("Repeat", repeatNames[prefs.repeat.value] ?: "Off", chevron = false) { cycleRepeat() },
            MenuItem("Shuffle All Songs", if (prefs.shuffleAllOn.value) "Shown on the main menu" else "Hidden from the main menu", chevron = false) { prefs.shuffleAllOn.toggle() },
            MenuItem("Resume Long Tracks", if (prefs.resumeLong.value) "On – tracks over 7 minutes carry on where you stopped" else "Off – always from the start", chevron = false) { prefs.resumeLong.toggle() },
            MenuItem("Visualizer", if (prefs.visualizerOn.value) "On" else "Off – hidden everywhere", chevron = false) {
                prefs.visualizerOn.toggle()
                if (!prefs.visualizerOn.value) prefs.idleVisualizer.set(false)
            },
            MenuItem("Visualizer Style", vizNames[prefs.vizStyle.value] ?: "Kaleidoscope", chevron = false) {
                val keys = vizNames.keys.toList()
                prefs.vizStyle.set(keys[(keys.indexOf(prefs.vizStyle.value) + 1) % keys.size])
            },
            MenuItem("Clear Listening History", "the history, play counts and album dots", chevron = false) { confirmClearHistory() },
        )
        "Lock Mode" -> lockSettingsItems()
        "Tags & Library" -> listOf(
            MenuItem("Discogs Token", if (prefs.discogsToken.value.isBlank()) "Optional – more liner notes for box sets" else "Set ✓", chevron = false) { discogsDialog.value = true },
            MenuItem("YouTube Key", when {
                prefs.youtubeKey.value.isBlank() -> "Optional – finds your downloads in YouTube playlists"
                prefs.youtubePaused.value == KEY_REFUSED -> "YouTube didn't accept it yet – press to check it or try again"
                g.youtube.paused -> "Set ✓ · today's 100 searches are used up, goes on tomorrow"
                else -> "Set ✓"
            }, chevron = false) { youtubeDialog.value = true },
            MenuItem("Removed Folders", "${prefs.hidden.value.size}") { push(Screen.Hidden) },
            MenuItem("Rescan Library", "${lib.songs.size} songs", chevron = false) { rescan(); toast("Rescanning…") },
        )
        "Voice Memos & Recordings" -> listOf(
            MenuItem("Record Key ●", if (prefs.recOneTap.value) "One tap starts recording" else "Double tap starts recording", chevron = false) { prefs.toggleRecOneTap() },
            MenuItem("Record Key Makes", when (prefs.recKind.value) {
                "voice" -> "Voice memos"
                "music" -> "Music recordings"
                else -> "Automatic – voice memo if it's mostly talking"
            }, chevron = false) {
                prefs.recKind.set(when (prefs.recKind.value) { "auto" -> "voice"; "voice" -> "music"; else -> "auto" })
            },
            MenuItem("Split Recordings Into Songs", if (prefs.recSplit.value) "On – where the music stops" else "Off – one track", chevron = false) { prefs.toggleRecSplit() },
            MenuItem("Polish Recordings", if (prefs.recPolish.value) "On – automatic EQ and level" else "Off – exactly as recorded", chevron = false) { prefs.toggleRecPolish() },
            MenuItem("Recordings in Music Menu", if (prefs.recInMusic.value) "Shown" else "Hidden", chevron = false) { prefs.toggleRecInMusic() },
            MenuItem("Memo Language", languageName(prefs.language.value) + " · press to change") { languageMenu() },
        )
        "Videos" -> listOf(
            MenuItem("Video Folders", "${allVideoFiles.value.map { it.folder }.distinct().size - prefs.ignoredVideoFolders.value.size} shown · press to choose") { push(Screen.VideoFolders) },
            MenuItem("Show Videos in Folders", if (prefs.videosInFolders.value) "On – grouped by artist" else "Off – one list of every video", chevron = false) { prefs.videosInFolders.toggle(); refreshVideos() },
        )
        "Interface & About" -> buildList {
            add(MenuItem("Open On", startNames[prefs.startScreen.value] ?: "Artists", chevron = false) {
                val keys = startNames.keys.toList()
                prefs.startScreen.set(keys[(keys.indexOf(prefs.startScreen.value) + 1) % keys.size])
            })
            add(MenuItem("Skin", skinById(prefs.skin.value).name) {
                selection[Screen.Skins.key] = SKINS.indexOfFirst { it.id == prefs.skin.value }.coerceAtLeast(0)
                push(Screen.Skins)
            })
            if (prefs.visualizerOn.value) add(MenuItem("While Music Plays, Show", if (prefs.idleVisualizer.value) "the visualizer after a few idle seconds" else "the album cover after a few idle seconds", chevron = false) { prefs.idleVisualizer.toggle() })
            add(MenuItem("Full-Width Screen", if (prefs.fullWidth.value) "On – edge to edge, bigger videos" else "Off – framed", chevron = false) { prefs.fullWidth.toggle() })
            add(MenuItem("Clicker", onOff(prefs.clicks.value), chevron = false) { prefs.toggleClicks() })
            add(MenuItem("Language", languageName(prefs.language.value) + " · for voice memos (menus are in English for now)") { languageMenu() })
            add(MenuItem("Back Up to a File…", "everything NotesPlayer knows, in one file", chevron = false) { backupRequests.tryEmit(backupName()) })
            add(MenuItem("Restore from a File…", "on a new phone, or after reinstalling", chevron = false) { if (!lockBlocks("Restoring a backup")) restoreRequests.tryEmit(Unit) })
            addAll(updateSettings())
            add(MenuItem("Build", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_TIME}", chevron = false))
            add(MenuItem("Wheel Check", if (com.clickwheel.app.data.WheelCheck.running) "checking – keep turning the wheel" else "if the wheel stutters: turn it for 15 seconds, then send the report", chevron = false) { wheelCheck() })
            lastCrash()?.let { lines -> add(MenuItem("Last Crash", lines.getOrNull(1)?.take(60)) { showCrash(lines) }) }
            add(MenuItem("Credits & Data Sources", "iTunes · MusicBrainz · AcoustID · Wikipedia · Discogs · Cover Art Archive") { creditsMenu() })
            add(MenuItem("Open-Source Licenses", "the libraries NotesPlayer is built with") { licensesRequests.tryEmit(Unit) })
            add(MenuItem("Support NotesPlayer", "free, and made by one guitar maker") { supportMenu() })
            add(MenuItem("Privacy", "what leaves the phone, and when") { privacyMenu() })
        }
        else -> emptyList()
    }
}

internal fun AppViewModel.languageName(code: String) = languages[code] ?: code

internal fun AppViewModel.languageMenu() {
    showMenu("Language", languages.map { (code, n) ->
        MenuItem(n + if (code == prefs.language.value) "  ✓" else "", null, chevron = false) {
            prefs.language.set(code); closeMenus()
            toast(if (code.isEmpty()) "Using the phone's language" else "$n – voice memos need that language's offline speech pack")
        }
    })
}

internal fun AppViewModel.fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

fun AppViewModel.title(s: Screen): String = when (s) {
    Screen.Main -> "NotesPlayer"
    Screen.Music -> "Music"
    Screen.Artists -> "Artists"
    is Screen.ArtistAlbums -> s.artist
    Screen.Albums -> "Albums"
    is Screen.Album -> library.value.albumByKey[s.albumKey]?.title ?: "Album"
    Screen.Songs -> "Songs"
    Screen.Folders -> "Folders"
    is Screen.Folder -> library.value.byFolder[s.folder]?.label ?: "Folder"
    Screen.NowPlaying -> "Now Playing"
    is Screen.Notes -> if (s.trackId != null) "Song Info" else "Liner Notes"
    Screen.Identify -> "Organization"
    Screen.Settings -> "Settings"
    Screen.Skins -> "Skins"
    is Screen.ArtistWith -> "${s.artist} With"
    is Screen.ArtistPair -> s.other
    is Screen.Context -> s.title
    Screen.Hidden -> "Removed Folders"
    Screen.Videos -> "Videos"
    is Screen.VideoArtist -> s.artist
    Screen.VideoFolders -> "Video Folders"
    Screen.Duplicates -> "Duplicates"
    Screen.VideoPlayer -> "Video"
    Screen.Loop -> "Speed & Loop"
    Screen.Playlists -> "Playlists"
    Screen.Favorites -> "Favorites"
    Screen.Recorder -> if (recState.value.active) "Recording" else "Recorder"
    Screen.Memos -> "Voice Memos"
    Screen.Recordings -> "Recordings"
    is Screen.SettingsGroup -> s.name
    Screen.Search -> "Search"
    is Screen.MemoView -> memoAt(s.at)?.title ?: "Voice Memo"
    Screen.Visualizer -> "Visualizer"
    is Screen.Storage -> if (s.path.isEmpty()) "Storage" else s.path.trimEnd('/').substringAfterLast('/')
    is Screen.PlaylistView -> g.playlists.get(s.id)?.name ?: "Playlist"
    Screen.History -> "History"
    Screen.RecentlyAdded -> "Newly Added"
    Screen.Annotate -> if (annotateNow.value) "● Taking a Note" else "Annotate"
    Screen.AnnotatedSongs -> "Songs with Notes"
    Screen.RecentlyPlayed -> "Recently Played"
    Screen.Compilations -> "Compilations"
    is Screen.Pdfs -> "PDFs · " + (s.artist ?: library.value.albumByKey[s.album]?.title ?: "Album")
    is Screen.PdfView -> pdfById(s.id)?.name ?: "PDF"
}

fun AppViewModel.items(s: Screen): List<MenuItem> {
    val lib = library.value
    return when (s) {
        Screen.Recorder -> recorderItems()
        Screen.Memos -> memoItems()
        Screen.Recordings -> recordingItems()
        is Screen.Storage -> storageItems(s.path)
        is Screen.SettingsGroup -> settingsGroup(s.name)
        Screen.Search -> searchItems()
        is Screen.MemoView -> memoViewItems(s.at)
        Screen.Visualizer -> emptyList()
        Screen.History -> historyItems()
        Screen.RecentlyAdded -> recentItems()
        Screen.Annotate -> annotateItems()
        Screen.AnnotatedSongs -> annotatedItems()
        Screen.RecentlyPlayed -> recentlyPlayedItems()
        Screen.Compilations -> lib.albums.filter { isMusicAlbum(it) && Library.isVarious(it.artist) }.map { al ->
            MenuItem(al.title, listOfNotNull(al.year.ifBlank { null }, "${al.tracks.size} songs").joinToString(" · "), longAction = { albumMenu(al) }) {
                push(Screen.Album(al.key))
            }
        }.ifEmpty { listOf(MenuItem("No compilations", "albums by various artists show up here", chevron = false)) }
        is Screen.PdfView -> emptyList()
        is Screen.Pdfs -> {
            val al = s.album?.let { lib.albumByKey[it] }
            val list = if (s.artist != null) pdfsForArtist(s.artist) else al?.let { pdfsForAlbum(it) }.orEmpty()
            val owner = if (s.artist != null) com.clickwheel.app.data.AttachedPdfs.artistOwner(s.artist) else s.album?.let { com.clickwheel.app.data.AttachedPdfs.albumOwner(it) }
            pdfListItems(list) + listOfNotNull(owner?.let { o ->
                MenuItem("Load a PDF…", "a booklet, a book or an article to keep here", chevron = false) { loadPdfFor(o, s.artist ?: al?.title ?: "this album") }
            })
        }
        Screen.Main -> buildList {
            if (!hasPermission.value) add(MenuItem("Allow Music Access", "tap to grant") { permissionRequests.tryEmit(Unit) })
            if (recState.value.active) add(MenuItem("● Recording", "tap ● to stop · open for options") { push(Screen.Recorder) })
            updateRow()?.let { add(it) }
            if (playerState.value.count > 0) add(MenuItem("Now Playing") { push(Screen.NowPlaying) })
            if (playerState.value.count > 0 && prefs.visualizerOn.value) add(MenuItem("Visualizer", "pictures that move with the music") { push(Screen.Visualizer) })
            add(MenuItem("Music") { push(Screen.Music) })
            add(MenuItem("Search", "find a song, album, artist or memo") { searchQuery.value = ""; push(Screen.Search) })
            add(MenuItem("Favorites", "${lib.songs.count { it.t.id in prefs.favorites.value }}") { push(Screen.Favorites) })
            add(MenuItem("Recently Played") { push(Screen.RecentlyPlayed) })
            add(MenuItem("Newly Added") { push(Screen.RecentlyAdded) })
            // Lock Mode: only its songs – no videos or voice memos
            if (!lockOn.value) add(MenuItem("Videos", if (videos.value.isEmpty()) null else "${videos.value.size}") { push(Screen.Videos) })
            if (!lockOn.value) add(MenuItem("Voice Memos", "${memoList.value.size}") { memoList.value = g.saver.memos(); push(Screen.Memos) })
            if (prefs.shuffleAllOn.value) add(MenuItem("Shuffle All Songs", chevron = false) {
                val music = lib.songs.filter { !it.t.folder.contains("NotesPlayer Recordings") && !isRealVideo(it) }
                if (music.isEmpty()) toast("No songs found") else playList(music, music.indices.random(), shuffle = true)
            })
            external.value?.let { f -> add(MenuItem("Save Opened File…", NameParser.stripExtension(f.name), chevron = false) { saveDialog.value = true }) }
            add(MenuItem("Settings") { push(Screen.Settings) })
        }
        Screen.Music -> buildList {
            if (lockOn.value) add(MenuItem("Albums & Playlists", "what's in Lock Mode") { push(Screen.PlaylistView(LOCK_ID)) })
            add(MenuItem("Artists", "${shownArtists(lib).size}") { push(Screen.Artists) })
            add(MenuItem("Albums", "${lib.albums.count { isMusicAlbum(it) }}") { push(Screen.Albums) })
            add(MenuItem("Songs", "${lib.songs.size}") { push(Screen.Songs) })
            add(MenuItem("Playlists", "${playlists.value.size}") { push(Screen.Playlists) })
            add(MenuItem("Folders", "${lib.folders.size}") { push(Screen.Folders) })
            val comps = lib.albums.count { isMusicAlbum(it) && Library.isVarious(it.artist) }
            if (comps > 0) add(MenuItem("Compilations", "$comps · albums by various artists") { push(Screen.Compilations) })
            val noted = g.annotations.songs().size
            if (noted > 0) add(MenuItem("Songs with Notes", "$noted") { push(Screen.AnnotatedSongs) })
            if (prefs.recInMusic.value) add(MenuItem("Recordings", "${recordings().size}") { memoList.value = g.saver.memos(); push(Screen.Recordings) })
        }
        Screen.Artists -> shownArtists(lib).map { a ->
            MenuItem(a, longAction = {
                optionsMenu(a, lib.songsOf(a), lib.albumsOf(a).map { it.folder }, extra = listOf(
                    MenuItem("Load PDF…", "a booklet, a book or an article to keep with $a", chevron = false) {
                        loadPdfFor(com.clickwheel.app.data.AttachedPdfs.artistOwner(a), a)
                    },
                ))
            }) { push(Screen.ArtistAlbums(a)) }
        }.ifEmpty { empty() }
        // songs nobody is named for: the list itself, nothing that starts playing by being opened
        is Screen.ArtistAlbums -> if (s.artist == "Unknown Artist") {
            val albums = musicAlbumsOf(lib, s.artist).filter { !it.key.contains("|by:") }
            val inAlbums = albums.flatMap { al -> al.tracks.map { it.t.id } }.toHashSet()
            (albums.map { al -> MenuItem(al.title, "${al.tracks.size} song(s)", longAction = { albumMenu(al) }) { push(Screen.Album(al.key)) } } +
                lib.songsOf(s.artist).filter { it.t.id !in inAlbums }.sortedBy { it.title.lowercase() }
                    .map { d -> MenuItem(songLabel(d), fmt(d.t.durationMs), chevron = false, longAction = songLong(d), trackId = d.t.id) { playInAlbum(d) } })
                .ifEmpty { empty() }
        } else {
            // songs saved as real videos are under Videos, not listed as an album of "Singles"
            val albums = musicAlbumsOf(lib, s.artist)
            val songs = lib.songsOf(s.artist)
            // "With…" is only for songs with someone else that aren't on this artist's own albums (Django's
            // records with Grappelli) – guests on her own albums (Melissa Aldana's trio, singers) are already here
            val onOwnAlbums = albums.flatMap { al -> al.tracks.map { it.t.id } }.toHashSet()
            val partners = lib.with[s.artist].orEmpty().filterValues { ts -> ts.any { it.t.id !in onOwnAlbums } }
            buildList {
                add(MenuItem("All Songs", "${songs.size}", chevron = false) { playList(songs, 0) })
                albums.forEach { al ->
                    // Under "Adam Rogers", say which albums were by his quintet
                    val by = al.artist.takeIf { Text.norm(it) != Text.norm(s.artist) }
                    add(MenuItem(al.title, listOfNotNull(al.year.ifBlank { null }, by).joinToString(" · ").ifBlank { null }, longAction = { albumMenu(al) }) {
                        push(Screen.Album(al.key))
                    })
                }
                val vids = videos.value.count { Text.norm(it.artist) == Text.norm(s.artist) }
                if (vids > 0) add(MenuItem("Live & Videos", "$vids video(s)") {
                    push(Screen.VideoArtist(videos.value.first { Text.norm(it.artist) == Text.norm(s.artist) }.artist))
                })
                if (partners.isNotEmpty()) {
                    add(MenuItem("${s.artist} With…", partners.keys.take(3).joinToString(", ")) { push(Screen.ArtistWith(s.artist)) })
                }
                // compilations they're on (each opens the whole album)
                lib.albums.filter { al -> Library.isVarious(al.artist) && isMusicAlbum(al) && al.tracks.any { d ->
                    Text.norm(Library.artistShelf(d.artist)) == Text.norm(s.artist) || Library.creditIncludes(d.artist, s.artist)
                } }.forEach { al ->
                    val n = al.tracks.count { d -> Text.norm(Library.artistShelf(d.artist)) == Text.norm(s.artist) || Library.creditIncludes(d.artist, s.artist) }
                    add(MenuItem(al.title, "on a compilation · $n song${if (n == 1) "" else "s"}", longAction = { albumMenu(al) }) { push(Screen.Album(al.key)) })
                }
                // under all the albums
                if (songs.size > 1) add(MenuItem("Shuffle ${s.artist}", "every song by them, mixed", chevron = false) { playList(songs, songs.indices.random(), shuffle = true) })
                val pdfs = pdfsForArtist(s.artist)
                if (pdfs.isNotEmpty()) add(MenuItem("PDFs", pdfs.joinToString(", ") { it.name }) { push(Screen.Pdfs(s.artist, null)) })
            }
        }
        is Screen.ArtistWith -> run {
            val onOwnAlbums = musicAlbumsOf(lib, s.artist).flatMap { al -> al.tracks.map { it.t.id } }.toHashSet()
            lib.with[s.artist].orEmpty().filterValues { ts -> ts.any { it.t.id !in onOwnAlbums } }
        }.map { (other, ts) ->
            MenuItem(other, "${ts.size} song(s)") { push(Screen.ArtistPair(s.artist, other)) }
        }.ifEmpty { empty() }
        is Screen.ArtistPair -> {
            val ts = lib.with[s.artist]?.get(s.other).orEmpty().sortedWith(Library.trackOrder)
            ts.map { d -> MenuItem(songLabel(d), d.album, chevron = false, longAction = songLong(d)) { playInAlbum(d) } }.ifEmpty { empty() }
        }
        Screen.Albums -> lib.albums.filter { isMusicAlbum(it) }.map { al ->
            MenuItem(al.title, al.artist, longAction = { albumMenu(al) }) { push(Screen.Album(al.key)) }
        }.ifEmpty { empty() }
        is Screen.Album -> {
            val al = lib.albumByKey[s.albumKey] ?: return empty()
            val dots = g.listening.dots(al.key)
            buildList {
                addAll(tagThisRows(al))
                al.tracks.forEachIndexed { i, d ->
                    // every artist on the song, when that's more (or other) than the album's artist: "Django Reinhardt,
                    // Stephane Grappelli" on a Django Reinhardt album. A disc tagged with both as its album artist counts too.
                    val credit = listOf(d.artist, d.t.albumArtist.takeIf { d.tagsUsable }.orEmpty())
                        .filter { it.isNotBlank() && !Library.isVarious(it) }
                        .maxByOrNull { Library.splitCredit(it).size }.orEmpty()
                    val who = if (credit.isNotBlank() && Text.norm(credit) != Text.norm(al.artist)) "$credit · " else ""
                    add(MenuItem(songLabel(d), who + fmt(d.t.durationMs), chevron = false, longAction = songLong(d),
                        trackId = d.t.id, mark = if (dots.isNotEmpty()) d.t.id in dots else null) { playAlbum(al, i) })
                }
                val pdfs = pdfsForAlbum(al)
                if (pdfs.isNotEmpty()) add(MenuItem("PDFs", pdfs.joinToString(", ") { it.name }) { push(Screen.Pdfs(null, al.key)) })
            }
        }
        Screen.Songs -> lib.songs.map { d ->
            MenuItem(songLabel(d), d.artist, chevron = false, longAction = songLong(d)) { playInAlbum(d) }
        }.ifEmpty { empty() }
        Screen.Folders -> lib.folders.map { fe ->
            MenuItem(fe.label, "${fe.tracks.size}", longAction = {
                optionsMenu(fe.label, fe.tracks, listOf(fe.folder), deletable = true, extra = listOf(
                    MenuItem("Tag All Songs…", "album, artist, year, genre – or number them “Title - 1, 2…”", chevron = false) {
                        closeMenus(); tagEdit.value = TagEditTarget(fe.tracks, fe.folder)
                    },
                    *fe.tracks.filter { it.t.mime.startsWith("video") && it.t.id in stillVideos.value }.takeIf { it.isNotEmpty() }?.let { vs ->
                        arrayOf(MenuItem("Make ${vs.size} Video${if (vs.size == 1) "" else "s"} Audio Files", "songs saved as .mp4 → .m4a, no quality lost", chevron = false) { closeMenus(); confirmConvert(vs) })
                    }.orEmpty(),
                ))
            }) { push(Screen.Folder(fe.folder)) }
        }.ifEmpty { empty() }
        is Screen.Folder -> {
            val fe = lib.byFolder[s.folder] ?: return empty()
            fe.tracks.mapIndexed { i, d -> MenuItem(songLabel(d), d.artist, chevron = false, longAction = songLong(d), trackId = d.t.id) { playList(fe.tracks, i) } }
        }
        is Screen.Context -> contextMenus[s.token].orEmpty()
        Screen.Favorites -> {
            val favs = lib.songs.filter { it.t.id in prefs.favorites.value }
            if (favs.isEmpty()) listOf(MenuItem("No favorites yet", "press ★ while a song plays (or on a selected song)", chevron = false))
            else listOf(MenuItem("Shuffle Favorites", "${favs.size} songs", chevron = false) { playList(favs, favs.indices.random(), shuffle = true); queueIsFavorites = true }) +
                favs.mapIndexed { i, d -> MenuItem(songLabel(d), d.artist, chevron = false, longAction = songLong(d), trackId = d.t.id) { playList(favs, i); queueIsFavorites = true } }
        }
        Screen.Playlists -> buildList {
            add(MenuItem("New Playlist…", "then long-press any song to add it", chevron = false) { newPlaylist.value = emptyList() })
            playlists.value.forEach { p ->
                val detail = if (p.id == LOCK_ID) (if (lockActive()) "locked · ${timeLeft()} left" else "${playlistSongs(p.id).size} song(s) · Settings › Lock Mode")
                    else "${p.trackIds.size} song(s)"
                add(MenuItem(p.name, detail, longAction = { playlistMenu(p.id) }) { push(Screen.PlaylistView(p.id)) })
            }
        }
        is Screen.PlaylistView -> if (s.id == LOCK_ID) lockPlaylistItems() else {
            val songs = playlistSongs(s.id)
            buildList {
                if (songs.isEmpty()) {
                    add(MenuItem("Empty playlist", "long-press any song, album or artist → Add to Playlist", chevron = false))
                } else {
                    add(MenuItem("Play All", "${songs.size} song(s)", chevron = false, longAction = { playlistMenu(s.id) }) { playList(songs, 0) })
                    add(MenuItem("Shuffle", null, chevron = false) { playList(songs, songs.indices.random(), shuffle = true) })
                    songs.forEachIndexed { i, d ->
                        add(MenuItem(songLabel(d), d.artist, chevron = false, longAction = { playlistSongMenu(s.id, d) }, trackId = d.t.id) { playList(songs, i) })
                    }
                }
            }
        }
        Screen.Hidden -> prefs.hidden.value.sorted().map { f ->
            MenuItem(Library.folderLabel(f), "tap to put back in the library", chevron = false) { prefs.unhideFolder(f); toast("${Library.folderLabel(f)} is back in the library") }
        }.ifEmpty { listOf(MenuItem("No removed folders", "hold centre on an artist, album or folder to remove it", chevron = false)) }
        Screen.Videos -> videoItems()
        is Screen.VideoArtist -> videoArtistItems(s.artist)
        Screen.VideoFolders -> videoFolderItems()
        Screen.Duplicates -> duplicateItems()
        Screen.VideoPlayer -> emptyList()
        Screen.Loop -> loopItems()
        Screen.Identify -> buildList {
            val w = work.value
            if (w.running) {
                val overall = if (w.total > 0) ((w.done + w.sub.coerceAtLeast(0f)) / w.total).coerceIn(0f, 1f) else null
                val counter = if (w.total > 1) "${w.done + 1} of ${w.total} · " else ""
                add(MenuItem("Stop", "$counter${w.title}", chevron = false, progress = overall) { stopWork() })
                add(MenuItem(w.detail.ifBlank { "Working…" }, null, chevron = false) {})
            } else {
                pdfWork.value?.let { add(MenuItem("Reading a PDF…", it, chevron = false)) }
                if (lookupWrites.isNotEmpty()) add(MenuItem("Save Found Tags to Files", "${lookupAlbums.size} album(s) you approved – Android asks once", chevron = false) { saveFoundTags() })
                val nAlbums = albumsToFind().size
                val nSongs = songsToFind().size
                val nVideos = videosToFind().size
                add(MenuItem("Find Music Online", if (nAlbums + nSongs + nVideos == 0) "everything has an artist" else
                    listOfNotNull("$nAlbums album(s)".takeIf { nAlbums > 0 }, "$nSongs loose song(s)".takeIf { nSongs > 0 }, "$nVideos video(s)".takeIf { nVideos > 0 })
                        .joinToString(", ") + " with no artist – found by name, you check each one", chevron = false) { findAllOnline() })
                val noOrder = albumsWithoutOrder().size
                add(MenuItem("Recheck Track Order", if (noOrder == 0) "every album's order is known" else
                    "$noOrder album(s) with no track numbers – put in the order of their online track list", chevron = false) { checkOrder() })
                add(MenuItem("Find Duplicates", "songs that are on the phone more than once") { openDuplicates() })
                val changed = changedByOldEngine().size
                if (changed > 0) add(MenuItem("Put Back Original Tags", "$changed file(s) the old tagging changed – ignored until then", chevron = false) { restoreOriginalTags() })
                add(MenuItem("Add Folder…", "pick a folder of music on the phone", chevron = false) { folderRequests.tryEmit(Unit) })
                // always here, so it's easy to find; it says when there's nothing to do
                val vOnly = videoOnlySongs()
                val videoSongs = lib.songs.count { it.t.mime.startsWith("video") }
                add(MenuItem("Turn Video Songs into Audio", when {
                    vOnly.isNotEmpty() -> "${vOnly.size} song(s) saved as video – make .m4a files, no quality lost"
                    videoSongs > 0 && stillVideos.value.isEmpty() -> "checking your $videoSongs video file(s)…"
                    else -> "none found – songs saved as .mp4 with just a picture show up here"
                }, chevron = false) {
                    if (vOnly.isNotEmpty()) confirmConvert(vOnly) else { refreshVideos(); toast("Looking for songs saved as video…") }
                })
                val unknown = lib.albumsOf("Unknown Artist")
                if (unknown.isNotEmpty()) add(MenuItem("Unknown Artist", "${unknown.sumOf { it.tracks.size }} song(s) nothing names an artist for · hold one › Why Here?") {
                    push(Screen.ArtistAlbums("Unknown Artist"))
                })
                // further down, out of the way: the box set's booklet – only until it's been loaded
                if (lib.songs.any { isBoxSetSong(it) } && !bookletFile().exists()) add(MenuItem("The Genius of Django Booklet…",
                    "choose the box set's PDF – notes filed with each song") { pdfStart() })
            }
            // Find Music Online's running list: what it's looking up, what was found, applied, skipped or not found
            val log = lookupLog.value
            if (log.isNotEmpty()) {
                add(MenuItem("Find Music Online – what's happened", "newest first", chevron = false))
                log.take(60).forEach { add(MenuItem(it, null, chevron = false)) }
            }
        }
        Screen.Settings -> listOfNotNull(
            // what NotesPlayer is busy with right now: the folder, the step, how far through
            work.value.takeIf { it.running }?.let { w ->
                MenuItem("Working: ${w.title}" + (if (w.total > 0) " (${w.done + 1} of ${w.total})" else ""),
                    w.detail.ifBlank { "…" } + (if (w.sub >= 0f) " · ${(w.sub * 100).toInt()}% of this folder" else "") +
                        "") { push(Screen.Identify) }
            },
            MenuItem("Organization", "find music online, track order, duplicates, add folders") { push(Screen.Identify) },
            MenuItem("Lock Mode", if (lockActive()) "on · ${timeLeft()} left" else "play only the Lock Mode playlist, for minutes to weeks") { push(Screen.SettingsGroup("Lock Mode")) },
            MenuItem("History", "what you've listened to, and how often") { push(Screen.History) },
            MenuItem("Playback", "when an album ends, shuffle all, long tracks, visualizer") { push(Screen.SettingsGroup("Playback")) },
            MenuItem("Tags & Library", "YouTube, Discogs, removed folders, rescan") { push(Screen.SettingsGroup("Tags & Library")) },
            MenuItem("Voice Memos & Recordings", "● key, splitting, sound") { push(Screen.SettingsGroup("Voice Memos & Recordings")) },
            MenuItem("Videos", "folders, how they're listed") { push(Screen.SettingsGroup("Videos")) },
            MenuItem("Interface & About", "skin, start screen, language, backup") { push(Screen.SettingsGroup("Interface & About")) },
            MenuItem("Storage", "what's using the phone's space, by folder") { openStorage() },
        )
        Screen.Skins -> SKINS.map { sk ->
            MenuItem(sk.name + if (sk.id == prefs.skin.value) "  ✓" else "", sk.blurb, chevron = false) {
                prefs.setSkin(sk.id)
                previewSkin.value = null
                toast("${sk.name} on")
            }
        }
        Screen.NowPlaying, is Screen.Notes -> emptyList()
    }
}

internal fun AppViewModel.empty() = listOf(MenuItem(if (scanned.value) "No music found" else "Loading…", chevron = false))

internal fun AppViewModel.showMenu(title: String, items: List<MenuItem>) {
    val open = stack.mapNotNull { (it as? Screen.Context)?.token }.toSet()
    contextMenus.keys.retainAll(open)
    val token = ++contextToken
    contextMenus[token] = items
    push(Screen.Context(token, title))
}

/** Leave any open long-press menus. */
internal fun AppViewModel.closeMenus() {
    while (stack.size > 1 && stack.last() is Screen.Context) stack.removeAt(stack.lastIndex)
}

fun AppViewModel.hideMenu(what: String, folders: Collection<String>) = optionsMenu(what, emptyList(), folders)

internal fun AppViewModel.searchItems(): List<MenuItem> {
    val q = Text.norm(searchQuery.value).trim()
    if (q.length < 2) return listOf(MenuItem("Type above to search", "songs, albums, artists, voice memos", chevron = false))
    val words = q.split(' ').filter { it.isNotBlank() }
    fun hit(vararg fields: String): Boolean { val hay = Text.norm(fields.joinToString(" ")); return words.all { hay.contains(it) } }
    val lib = library.value
    return buildList {
        lib.artists.filter { hit(it) }.take(8).forEach { a -> add(MenuItem(a, "artist") { push(Screen.ArtistAlbums(a)) }) }
        lib.albums.filter { hit(it.title, it.artist) }.take(15).forEach { al -> add(MenuItem(al.title, "album · ${al.artist}") { push(Screen.Album(al.key)) }) }
        lib.songs.filter { d -> hit(d.title, d.artist, d.album) }.take(60).forEach { d ->
            add(MenuItem(songLabel(d), "${d.artist} · ${d.album}", chevron = false, longAction = songLong(d)) { playInAlbum(d) })
        }
        memoList.value.filter { hit(it.title, it.text) }.take(15).forEach { m ->
            add(MenuItem(m.title, "voice memo", chevron = false) { memoMenu(m) })
        }
        videos.value.filter { hit(it.title, it.artist) }.take(15).forEach { v ->
            add(MenuItem(v.title, "video · ${v.artist}", chevron = false) { playVideos(listOf(v), 0) })
        }
    }.ifEmpty { listOf(MenuItem("Nothing found", "try fewer letters", chevron = false)) }
}

internal fun AppViewModel.creditsMenu() {
    showMenu("Credits & Data Sources", listOf(
        MenuItem("NotesPlayer", "free software, GPL v3 · github.com/paulmcevoy75/NotesPlayer-app", chevron = false),
        MenuItem("iTunes Search", "album and song names and order · Apple", chevron = false),
        MenuItem("MusicBrainz", "album and song data · musicbrainz.org (core data CC0)", chevron = false),
        MenuItem("Cover Art Archive", "album covers · coverartarchive.org", chevron = false),
        MenuItem("AcoustID", "identifying songs by sound · acoustid.org (data CC BY-SA 3.0)", chevron = false),
        MenuItem("Chromaprint", "the audio fingerprint, ported to Kotlin · © Lukáš Lalinský, MIT licence", chevron = false),
        MenuItem("Wikipedia", "liner notes · text CC BY-SA 4.0, credited where it's shown", chevron = false),
        MenuItem("Discogs", "Data provided by Discogs · discogs.com", chevron = false),
        MenuItem("YouTube", "titles of the videos your files came from · playlists, with your own key · opens YouTube's terms", chevron = false) {
            shareRequests.tryEmit(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/t/terms")))
        },
        MenuItem("Open-Source Licenses", "every library NotesPlayer uses") { licensesRequests.tryEmit(Unit) },
    ))
}

internal fun AppViewModel.privacyMenu() {
    showMenu("Privacy", listOf(
        MenuItem("Your music stays on your phone", "nothing is uploaded; there are no accounts, ads or tracking", chevron = false),
        MenuItem("Looking songs up", "song names go to Apple (iTunes) and MusicBrainz, audio fingerprints to AcoustID", chevron = false),
        MenuItem("YouTube", "if a file says which video it came from, YouTube is asked for its title; names are searched there only with your own key", chevron = false),
        MenuItem("Liner notes", "album, song and artist names go to MusicBrainz and Wikipedia when you open them (and Discogs, if you add a token)", chevron = false),
    ) + (if (!BuildConfig.SELF_UPDATE) emptyList() else listOf(
        MenuItem("Updates", "once a day the app asks GitHub for the newest version number; you can turn that off", chevron = false),
    )) + listOf(
        MenuItem("PDFs you attach", "copied into the app and shown on the phone; never sent anywhere", chevron = false),
        MenuItem("Voice memos and notes", "recorded and written down on the phone; the words never leave it", chevron = false),
        MenuItem("Listening history", "kept only on the phone (and in your own backups)", chevron = false),
    ))
}
