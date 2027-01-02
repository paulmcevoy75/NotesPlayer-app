package com.clickwheel.app

import android.media.AudioManager
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.clickwheel.app.rec.RecMode
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * Playing, and the wheel and keys: what each press does, Now Playing, repeat and shuffle, favorites, volume, messages.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

/**
 * ▶❚❚: plays and pauses as always. Pressed twice quickly while music plays, it pauses the music and starts a
 * voice memo; pressed once during that memo, it saves the memo and the music carries on.
 */
internal fun AppViewModel.playPausePressed() {
    val now = System.currentTimeMillis()
    if (annotating != null) { annotateStop(); return }
    if (g.recorder.isActive) {
        if (quickMemo) recStop(save = true)
        else toast("Recording – tap ● to stop") // music would end up in the recording
        return
    }
    if (now - lastPlayPress < 450 && playingBeforePress && !g.recorder.isActive && recBusy.value == null) {
        lastPlayPress = 0
        quickMemo = true; resumeAfterMemo = true
        recStart(RecMode.VOICE, split = false)
        return
    }
    playingBeforePress = playerState.value.isPlaying
    lastPlayPress = now
    player.togglePlay()
}

/**
 * ★: stars the song that's selected in a song list, otherwise the one playing. Starred songs show a ★
 * and are collected under Music › ★ Favorites.
 */
internal fun AppViewModel.toggleFavorite() {
    val top = stack.last()
    val listSong = if (top is Screen.Album || top == Screen.Songs || top is Screen.Folder || top == Screen.Favorites || top is Screen.PlaylistView)
        visibleItems.getOrNull(selectionOf(top))?.label?.removeSuffix("  ★")?.let { label ->
            val lib = library.value
            val pool = when (top) {
                is Screen.Album -> lib.albumByKey[top.albumKey]?.tracks.orEmpty()
                is Screen.Folder -> lib.byFolder[top.folder]?.tracks.orEmpty()
                else -> lib.songs
            }
            pool.firstOrNull { it.title == label }
        } else null
    val memoSongNow = when (top) {
        is Screen.MemoView -> memoAt(top.at)?.let { memoSong(it) }
        Screen.Memos -> memoList.value.getOrNull(selectionOf(top))?.let { memoSong(it) }
        Screen.Recordings -> visibleItems.getOrNull(selectionOf(top))?.label?.removeSuffix("  ★")?.let { l -> recordings().firstOrNull { it.title == l } }
        else -> null
    }
    val d = memoSongNow ?: listSong ?: currentTrack() ?: run { toast("Pick or play a song to star it"); return }
    val on = prefs.toggleFavorite(d.t.id)
    toast(if (on) "★ ${d.title} added to Favorites" else "${d.title} removed from Favorites")
}

fun AppViewModel.openNotesForCurrent() {
    val d = currentTrack() ?: return
    if (hasNotes(d)) push(Screen.Notes(d.t.id, d.albumKey)) else toast("No liner notes for your own recordings")
}

internal fun AppViewModel.changeVolume(d: Int) {
    val dir = if (d > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
    repeat(abs(d)) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) }
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    volume.value = VolumeUi(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max, System.currentTimeMillis())
}

fun AppViewModel.toast(msg: String) {
    toast.value = msg
    viewModelScope.launch {
        delay(2800)
        if (toast.value == msg) toast.value = null
    }
}

internal fun AppViewModel.repeatModeOf(p: String) = when (p) {
    "all" -> Player.REPEAT_MODE_ALL
    "one" -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

/** The repeat key: off → all → one. */
fun AppViewModel.cycleRepeat() {
    val keys = repeatNames.keys.toList()
    val next = keys[(keys.indexOf(prefs.repeat.value) + 1) % keys.size]
    prefs.repeat.set(next)
    player.setRepeat(repeatModeOf(next))
    toast(when (next) {
        "all" -> "Repeat all"
        "one" -> "Repeat this song"
        else -> "Repeat off · when an album ends: " + (albumEndNames[prefs.albumEnd.value] ?: "Stop").lowercase()
    })
}

internal fun AppViewModel.shuffleKey() {
    val on = !playerState.value.shuffle
    shuffleKeyOn = on
    player.setShuffle(on)
    toast(if (on) "Shuffle on" else "Shuffle off")
}

/** The queue played to its end with Repeat off: Settings › Playback › When an Album Ends. */
internal fun AppViewModel.onQueueEnded() {
    when (prefs.albumEnd.value) {
        "repeat" -> player()?.let { it.seekTo(0, 0L); it.play() }
        "next" -> {
            val lib = library.value
            val al = queueAlbum?.let { lib.albumByKey[it] } ?: return
            val list = musicAlbumsOf(lib, Library.artistShelf(al.artist))
            val i = list.indexOfFirst { it.key == al.key }
            val next = (if (i >= 0) list.getOrNull(i + 1) else null) ?: list.firstOrNull { it.key != al.key } ?: return
            playAlbum(next, 0, show = false)
            toast("Next album: ${next.title}")
        }
        "favorites" -> {
            if (queueIsFavorites) return
            val favs = library.value.songs.filter { it.t.id in prefs.favorites.value }
            if (favs.isEmpty()) return
            playList(favs, 0, show = false)
            queueIsFavorites = true
            toast("Playing your favorites")
        }
    }
}

fun AppViewModel.goToNowPlaying() {
    if (playerState.value.count == 0) return
    // drop the info screens on top, so MENU from Now Playing goes back where you were before
    while (stack.size > 1 && stack.last() is Screen.Notes) stack.removeAt(stack.lastIndex)
    push(Screen.NowPlaying)
}

fun AppViewModel.tapItem(index: Int) {
    touched()
    val top = stack.last()
    selection[top.key] = index
    visibleItems.getOrNull(index)?.action?.invoke()
}

/** Records input; returns true if it only woke the menu from the cover view (so the key does nothing else). */
fun AppViewModel.touched(): Boolean {
    lastInput.value = System.currentTimeMillis()
    if (artMode.value) { artMode.value = false; return true }
    return false
}

fun AppViewModel.onWheel(e: WheelEvent) {
    val woke = touched() && (stack.last() == Screen.Main || stack.last() == Screen.NowPlaying)
    // Play/pause and skip still work from the cover view; anything else just brings the menu back.
    if (woke && e != WheelEvent.PlayPause && e != WheelEvent.Next && e != WheelEvent.Prev && e != WheelEvent.Record &&
        e != WheelEvent.Rewind && e != WheelEvent.FastForward && e != WheelEvent.Repeat && e != WheelEvent.Shuffle) return
    val top = stack.last()
    when (e) {
        WheelEvent.Menu -> back()
        WheelEvent.PlayPause -> playPausePressed()
        // In Speed & Loop the wheel moves through the song, so ◀◀ ▶▶ move up and down the list instead
        WheelEvent.Next -> when {
            top == Screen.Loop -> moveSelection(1)
            g.recorder.isActive && top == Screen.Recorder -> recMark()
            else -> player.next()
        }
        WheelEvent.Prev -> if (top == Screen.Loop) moveSelection(-1) else player.previous()
        WheelEvent.Favorite -> toggleFavorite()
        WheelEvent.Rewind -> if (playerState.value.count > 0) { player.seekBy(-3000); scrubShownAt.value = System.currentTimeMillis() }
        WheelEvent.FastForward -> if (playerState.value.count > 0) { player.seekBy(3000); scrubShownAt.value = System.currentTimeMillis() }
        WheelEvent.Repeat -> cycleRepeat()
        WheelEvent.Shuffle -> shuffleKey()
        WheelEvent.Record -> recordKey()
        WheelEvent.Loop -> if (playerState.value.count == 0) toast("Play something first") else { stack.remove(Screen.Loop); push(Screen.Loop) }
        WheelEvent.Select -> when (top) {
            Screen.NowPlaying -> if (playerState.value.hasVideo) videoFullscreen.value = !videoFullscreen.value else openNotesForCurrent()
            Screen.Loop -> if (loop.value.editing != null) loop.value = loop.value.copy(editing = null)
                else visibleItems.getOrNull(selectionOf(top))?.action?.invoke()
            Screen.VideoPlayer -> videoFullscreen.value = !videoFullscreen.value
            Screen.Visualizer -> vizFullscreen.value = !vizFullscreen.value
            is Screen.Notes -> goToNowPlaying()
            is Screen.PdfView -> pdfFullscreen.value = !pdfFullscreen.value
            else -> visibleItems.getOrNull(selectionOf(top))?.action?.invoke()
        }
        WheelEvent.SelectLong -> when (top) {
            // holding the wheel in Now Playing: annotate this moment of the song (song options are in there too)
            Screen.NowPlaying -> if (currentTrack() != null) openAnnotate() else nowPlayingMenu()
            Screen.VideoPlayer -> videoFullscreen.value = !videoFullscreen.value
            else -> {
                val la = visibleItems.getOrNull(selectionOf(top))?.longAction
                if (la != null) la() else if (playerState.value.count > 0) push(Screen.NowPlaying)
            }
        }
        is WheelEvent.Tick -> when (top) {
            // the wheel scrubs through the song (the phone's own buttons do the volume)
            // a voice memo's words scroll with the wheel; everything else scrubs through the song
            // a voice memo too: the wheel moves through the recording, and its words follow along
            Screen.NowPlaying -> scrub(e.delta, base = if (memoFor(currentTrack()) != null) 2000L else 3000L)
            Screen.VideoPlayer -> if (videoSlowMode.value) videoWheel(e.delta) else scrub(e.delta)
            Screen.Visualizer -> scrub(e.delta)
            Screen.Loop -> when {
                loop.value.editing != null -> adjustLoop(e.delta)
                loop.value.jog != null -> jogTick(e.delta)
                else -> scrub(e.delta, base = 1000L)
            }
            is Screen.Notes, is Screen.PdfView -> notesScroll.tryEmit(e.delta)
            is Screen.MemoView -> {
                val last = visibleItems.size - 1
                if ((e.delta > 0 && selectionOf(top) >= last) || (e.delta < 0 && !memoTextAtTop)) notesScroll.tryEmit(e.delta)
                else moveSelection(e.delta)
            }
            else -> moveSelection(e.delta)
        }
    }
}

/** Holding the centre in Now Playing: everything you can do with the song, plus shuffle. */
internal fun AppViewModel.nowPlayingMenu() {
    val d = currentTrack()
    val extra = buildList {
        external.value?.takeIf { it.mediaId == playerState.value.mediaId }?.let {
            add(MenuItem("Save to Library…", "rename it and tag it as you save", chevron = false) { closeMenus(); saveDialog.value = true })
        }
        add(MenuItem("Annotate…", "stop and say something about this moment of the song") { closeMenus(); openAnnotate() })
        if (prefs.visualizerOn.value) add(MenuItem("Visualizer", "pictures that move with the music") { closeMenus(); push(Screen.Visualizer) })
        if (d != null && hasNotes(d)) add(MenuItem("Song Info") { closeMenus(); openNotesForCurrent() })
    }
    if (d == null) { showMenu("Now Playing", extra + MenuItem("Cancel", null, chevron = false) { closeMenus() }); return }
    songOptions(d, extra)
}

internal fun AppViewModel.toggleShuffle() {
    if (playerState.value.count == 0) return
    player.toggleShuffle()
}

fun AppViewModel.currentTrack(): DTrack? = playerState.value.mediaId?.toLongOrNull()?.let { library.value.byId[it] }

internal fun AppViewModel.scrub(delta: Int, base: Long = 3000L) {
    val p = player() ?: return
    val now = System.currentTimeMillis()
    // a song only moves on the second click of a turn, so a thumb resting on the wheel doesn't shift it
    if (now - lastScrub > 3000 && base >= 2000L) { lastScrub = now; scrubRun = 0; return }
    scrubRun = if (now - lastScrub < 120) (scrubRun + 1).coerceAtMost(40) else 0
    lastScrub = now
    val step = base * (1 + scrubRun / 8)
    val dur = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
    p.seekTo((p.currentPosition + delta * step).coerceIn(0L, (dur - 500).coerceAtLeast(0)))
    scrubShownAt.value = now
}

/**
 * Wheel Check: for 15 seconds, notes everything that holds up the screen while you turn the wheel, then offers the
 * report to send (Settings › Interface & About).
 */
internal fun AppViewModel.wheelCheck() {
    val wc = com.clickwheel.app.data.WheelCheck
    if (wc.running) return
    wc.start()
    toast("Wheel Check: turn the wheel up and down for 15 seconds…")
    viewModelScope.launch {
        kotlinx.coroutines.delay(15_000)
        val report = wc.stop()
        toast("Wheel Check done – send the report")
        shareText("NotesPlayer Wheel Check", report)
    }
}
