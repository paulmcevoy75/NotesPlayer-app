package com.clickwheel.app

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Lock Mode: for a time you choose (15 minutes to 4 weeks) the player only knows the songs in the Lock Mode playlist –
 * its albums, its songs and the playlists it includes. Artists, albums, songs, search, shuffle and playlists all show
 * just those; nothing else can be played (no videos, voice memos or files opened from other apps). It can't be
 * turned off before the time is up: only reinstalling the app (or clearing its storage) ends it early.
 *
 * While it's on, the app opens on that playlist's screen: its albums and playlists.
 *
 * Lock Mode is a playlist pinned at the top of Playlists. Hold an album › Add to Lock Mode; hold a playlist ›
 * Add to Lock Mode (the whole playlist, as it is when Lock Mode is on).
 */

const val LOCK_ID = "lock-mode"

/** When Lock Mode ends (ms), 0 if it's off. */
fun AppViewModel.lockEnds(): Long = (prefs.lockUntil.value.toLongOrNull() ?: 0L).takeIf { it > System.currentTimeMillis() } ?: 0L

fun AppViewModel.lockActive(): Boolean = lockEnds() > 0L

/** Every song in Lock Mode: its own, plus those of the playlists it includes. */
fun AppViewModel.lockIds(): Set<Long> {
    val lock = g.playlists.get(LOCK_ID) ?: return emptySet()
    return (lock.trackIds + lock.playlistIds.flatMap { g.playlists.get(it)?.trackIds.orEmpty() }).toSet()
}

/** Toasts and returns true when Lock Mode stops something. */
fun AppViewModel.lockBlocks(what: String = "That"): Boolean {
    if (!lockActive()) return false
    toast("$what isn't available in Lock Mode – ${timeLeft()} left")
    return true
}

/** Keeps [AppViewModel.lockOn] true until the time is up, then opens everything up again. */
internal fun AppViewModel.watchLock() = viewModelScope.launch {
    delay(500) // after the view model has finished setting up
    while (true) {
        val on = lockActive()
        if (on != lockOn.value) {
            lockOn.value = on
            if (!on) { refreshVideos(); toast("Lock Mode is over – all your music is back") }
        }
        delay(if (on) 5_000 else 30_000)
    }
}

/** "2 h 14 min", "3 days 4 h", "45 s". */
internal fun AppViewModel.timeLeft(): String {
    val s = ((lockEnds() - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
    val d = s / 86_400; val h = (s % 86_400) / 3600; val m = (s % 3600) / 60
    return when {
        d > 0 -> "$d day${if (d == 1L) "" else "s"}" + if (h > 0) " $h h" else ""
        h > 0 -> "$h h" + if (m > 0) " $m min" else ""
        m > 0 -> "$m min"
        else -> "$s s"
    }
}

private fun whenText(ms: Long): String =
    java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

private val lockTimes = listOf(
    "15 Minutes" to 15 * 60_000L, "30 Minutes" to 30 * 60_000L, "1 Hour" to 3_600_000L, "2 Hours" to 2 * 3_600_000L,
    "4 Hours" to 4 * 3_600_000L, "8 Hours" to 8 * 3_600_000L, "1 Day" to 86_400_000L, "2 Days" to 2 * 86_400_000L,
    "3 Days" to 3 * 86_400_000L, "1 Week" to 7 * 86_400_000L, "2 Weeks" to 14 * 86_400_000L, "4 Weeks" to 28 * 86_400_000L,
)

/** Settings › Lock Mode. */
internal fun AppViewModel.lockSettingsItems(): List<MenuItem> = buildList {
    val n = library.value.songs.count { it.t.id in lockIds() }
    if (lockActive()) {
        add(MenuItem("Locked until ${whenText(lockEnds())}", "${timeLeft()} left", chevron = false))
        add(MenuItem("What's in Lock Mode", "$n song(s)") { push(Screen.PlaylistView(LOCK_ID)) })
        add(MenuItem("Only the Lock Mode songs exist until then", "it can't be turned off early – only reinstalling the app ends it", chevron = false))
        return@buildList
    }
    add(MenuItem("What's in Lock Mode", if (n == 0) "nothing yet – hold an album or a playlist › Add to Lock Mode" else "$n song(s)") {
        push(Screen.PlaylistView(LOCK_ID))
    })
    for ((label, ms) in lockTimes) add(MenuItem("Lock for $label", null, chevron = false) { confirmLock(label, ms) })
}

private fun AppViewModel.confirmLock(label: String, ms: Long) {
    val n = library.value.songs.count { it.t.id in lockIds() }
    if (n == 0) { toast("Lock Mode is empty – hold an album or a playlist › Add to Lock Mode first"); return }
    val until = System.currentTimeMillis() + ms
    showMenu("Lock for $label?", listOf(
        MenuItem("Lock Now", "only these $n song(s) until ${whenText(until)}", chevron = false) { startLock(ms) },
        MenuItem("Cancel", "it can't be undone – only reinstalling the app ends it early", chevron = false) { closeMenus() },
    ))
}

private fun AppViewModel.startLock(ms: Long) {
    prefs.lockUntil.set((System.currentTimeMillis() + ms).toString())
    lockOn.value = true
    // nothing from outside Lock Mode keeps playing
    player()?.run { stop(); clearMediaItems() }
    videos.value = emptyList()
    stack.clear(); stack.add(Screen.Main); push(Screen.Music); push(Screen.PlaylistView(LOCK_ID))
    toast("Lock Mode on until ${whenText(lockEnds())}")
}

// ---------------------------------------------------------------- the Lock Mode playlist

internal fun AppViewModel.addAlbumToLock(al: AlbumEntry) {
    val added = g.playlists.add(LOCK_ID, al.tracks.map { it.t.id })
    toast(if (added == 0) "${al.title} is already in Lock Mode" else "${al.title} added to Lock Mode")
}

internal fun AppViewModel.addPlaylistToLock(id: String) {
    val p = g.playlists.get(id) ?: return
    toast(if (g.playlists.addPlaylist(LOCK_ID, id)) "${p.name} added to Lock Mode" else "${p.name} is already in Lock Mode")
}

/** The Lock Mode playlist's screen: the playlists and albums in it (press one to open it), then any songs added on their own. */
internal fun AppViewModel.lockPlaylistItems(): List<MenuItem> = buildList {
    val lock = g.playlists.get(LOCK_ID)
    val songs = playlistSongs(LOCK_ID)
    val locked = lockActive()
    if (locked) add(MenuItem("Locked – ${timeLeft()} left", "until ${whenText(lockEnds())}", chevron = false))
    if (songs.isEmpty()) {
        add(MenuItem("Lock Mode is empty", "hold an album or a playlist › Add to Lock Mode", chevron = false))
        return@buildList
    }
    add(MenuItem("Play All", "${songs.size} song(s)", chevron = false) { playList(songs, 0) })
    add(MenuItem("Shuffle", null, chevron = false) { playList(songs, songs.indices.random(), shuffle = true) })
    if (!locked) add(MenuItem("Start Lock Mode…", "Settings › Lock Mode") { push(Screen.SettingsGroup("Lock Mode")) })
    lock?.playlistIds?.mapNotNull { g.playlists.get(it) }?.forEach { p ->
        add(MenuItem("▸ ${p.name}", "playlist · ${p.trackIds.size} song(s)", longAction = {
            if (!lockBlocks("Changing Lock Mode")) showMenu(p.name, listOf(
                MenuItem("Take Out of Lock Mode", "the playlist itself stays", chevron = false) { g.playlists.removePlaylist(LOCK_ID, p.id); closeMenus() },
            ))
        }) { push(Screen.PlaylistView(p.id)) })
    }
    val lib = library.value
    val own = lock?.trackIds.orEmpty().mapNotNull { lib.byId[it] }
    val albums = own.groupBy { it.albumKey }.mapNotNull { (key, ts) ->
        // an album when most of it is in here; a song or two picked from one stay songs
        lib.albumByKey[key]?.takeIf { ts.size >= 2 && ts.size * 2 > it.tracks.size }?.let { it to ts }
    }
    for ((al, ts) in albums) {
        val count = if (ts.size == al.tracks.size) "${ts.size} songs" else "${ts.size} of ${al.tracks.size} songs"
        add(MenuItem(al.title, "${al.artist} · $count", longAction = {
            if (!lockBlocks("Changing Lock Mode")) showMenu(al.title, listOf(
                MenuItem("Take Out of Lock Mode", "the album itself stays", chevron = false) {
                    g.playlists.removeAll(LOCK_ID, ts.map { it.t.id }.toSet()); closeMenus()
                },
                MenuItem("Cancel", null, chevron = false) { closeMenus() },
            ))
        }) { push(Screen.Album(al.key)) })
    }
    val inAlbums = albums.flatMap { (_, ts) -> ts.map { it.t.id } }.toSet()
    val loose = own.filter { it.t.id !in inAlbums }
    loose.forEachIndexed { i, d ->
        add(MenuItem(songLabel(d), d.artist, chevron = false, longAction = {
            if (!lockBlocks("Changing Lock Mode")) playlistSongMenu(LOCK_ID, d)
        }, trackId = d.t.id) { playList(loose, i) })
    }
}
