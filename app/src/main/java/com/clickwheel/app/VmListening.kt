package com.clickwheel.app

import androidx.media3.common.Player
import com.clickwheel.app.data.VideoEntry
import com.clickwheel.app.meta.Text
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/*
 * What you listen to: history, play counts, album dots, long tracks, recently played and added, which artists and albums count as music.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

/**
 * Twice a second: how much of the song that's playing you've actually heard (seeking and looping don't
 * count). Half of it (or 4 minutes) logs a play; 85% gives it its dot on the album, and when the album has
 * all its dots, it's logged as heard all the way through.
 */
internal fun AppViewModel.trackListening() {
    val p = player() ?: return
    // the end of the queue, with nothing set to repeat
    if (p.playbackState == Player.STATE_ENDED && p.mediaItemCount > 0) {
        if (!endHandled) { endHandled = true; onQueueEnded(); if (heardCounted) tipMoment() }
    } else endHandled = false
    val id = p.currentMediaItem?.mediaId
    val pos = p.currentPosition
    val tid = id?.toLongOrNull()
    val d = tid?.let { library.value.byId[it] }
    val dur = p.duration.takeIf { it > 0 } ?: d?.t?.durationMs ?: 0L
    // a new song (or the same one again, on Repeat One)
    val again = id == heardId && heardDotted && dur > 0 && heardLastPos > dur - 4000 && pos < 3000
    if (id != heardId || again) {
        heardId = id; heardMs = 0; heardLastPos = pos; heardCounted = false; heardDotted = false
        if (tid != null && !again && !player.ranOn) onSongStarted(tid, dur, pos)
        return
    }
    if (tid == null || d == null) return
    if (p.isPlaying) {
        val step = pos - heardLastPos
        if (step in 1L..3000L && !loop.value.enabled && loop.value.jog == null) heardMs += step
        if (prefs.resumeLong.value && dur > LONG_TRACK_MS && System.currentTimeMillis() - lastResumeSave > 5000) {
            lastResumeSave = System.currentTimeMillis()
            if (pos in 30_000..(dur - 30_000)) g.listening.setResume(tid, pos) else g.listening.clearResume(tid)
        }
    }
    heardLastPos = pos
    if (dur <= 0) return
    if (!heardCounted && heardMs >= minOf(dur / 2, 240_000L)) {
        heardCounted = true
        g.tips.used()
        g.listening.played(tid, d.title, d.artist, d.album, d.albumKey)
    }
    if (!heardDotted && heardMs >= dur * 85 / 100) {
        heardDotted = true
        if (dur > LONG_TRACK_MS) g.listening.clearResume(tid)
        val al = library.value.albumByKey[d.albumKey] ?: return
        val whole = g.listening.heardToEnd(al.key, tid, al.tracks.map { it.t.id }, countsAsWholeAlbum(al), al.title, al.artist)
        if (whole) {
            val n = heardThisMonth(al.key)
            toast("★ You've heard all of ${al.title}" + if (n > 1) " · $n times this month" else "")
        }
    }
}

/**
 * Hearing every song of it counts as hearing an album: three songs or more, music (not videos or voice memos), and
 * not a folder of loose singles. (Before 6.5.2 this needed an online release id, which nothing sets any more.)
 */
internal fun AppViewModel.countsAsWholeAlbum(al: AlbumEntry) =
    al.tracks.size >= 3 && isMusicAlbum(al) && Text.norm(al.title) !in setOf("singles", "unknown album")

/** A long track you'd stopped part-way: carry on from there. Only when you went to it yourself; an album running on starts it at the beginning. */
internal fun AppViewModel.onSongStarted(id: Long, dur: Long, pos: Long) {
    if (pos > 5000) return
    val at = resumePoint(id, dur) ?: return
    player()?.seekTo(at)
    heardLastPos = at
    saysCarryingOn(at)
}

/** Where you stopped in this long track, or null to start at the beginning. */
internal fun AppViewModel.resumePoint(id: Long, dur: Long): Long? =
    if (!prefs.resumeLong.value || dur <= LONG_TRACK_MS) null else g.listening.resumeAt(id)?.takeIf { it in 30_000..(dur - 30_000) }

internal fun AppViewModel.saysCarryingOn(at: Long) = toast("Carrying on from ${fmt(at)} · ◀◀ goes back")

internal fun AppViewModel.dateFmt(t: Long): String = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date(t))

internal fun AppViewModel.dayStart(t: Long): Long = java.util.Calendar.getInstance().apply {
    timeInMillis = t
    set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
    set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
}.timeInMillis

internal fun AppViewModel.dayLabel(day: Long): String {
    val today = dayStart(System.currentTimeMillis())
    return when (day) {
        today -> "Today"
        dayStart(today - 1) -> "Yesterday"
        else -> java.text.SimpleDateFormat("EEEE, MMM d", java.util.Locale.getDefault()).format(java.util.Date(day))
    }
}

internal fun AppViewModel.copyText(label: String, text: String) {
    val t = if (text.length > 400_000) text.take(400_000) + "\n… (too long to copy in one go – use Share instead)" else text
    app.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText(label, t))
    toast("Copied – paste it anywhere")
}

/** Shares text: as a message when it's short, as a .txt file when it's long. */
internal fun AppViewModel.shareText(subject: String, text: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT, subject)
    if (text.length < 80_000) send.putExtra(android.content.Intent.EXTRA_TEXT, text)
    else {
        val f = java.io.File(java.io.File(app.cacheDir, "share").apply { mkdirs() }, subject.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".txt")
        runCatching { f.writeText(text) }
        val uri = androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".share", f)
        send.putExtra(android.content.Intent.EXTRA_STREAM, uri).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(subject, uri)
    }
    shareRequests.tryEmit(android.content.Intent.createChooser(send, subject))
}

internal fun AppViewModel.historyItems(): List<MenuItem> {
    val all = g.listening.all()
    val lib = library.value
    val from = System.currentTimeMillis() - historyDays * 86_400_000L
    val recent = all.filter { it.at >= from }
    val counts = all.filter { it.kind == 'T' }.groupBy { it.trackId }
    val full = all.filter { it.kind == 'A' }
    val single = com.clickwheel.app.data.Listening.singles(all).toHashSet()
    val timeFmt = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
    return buildList {
        add(MenuItem("Copy the Last 2 Months", "to paste anywhere", chevron = false) { copyText("NotesPlayer history", g.listening.report(historyDays)) })
        add(MenuItem("Share the Last 2 Months…", null, chevron = false) { shareText("My listening history", g.listening.report(historyDays)) })
        add(MenuItem("Copy Everything", all.minOfOrNull { it.at }?.let { "since ${dateFmt(it)} (kept for up to 3 years)" } ?: "kept for up to 3 years", chevron = false) {
            copyText("NotesPlayer history", g.listening.report(null))
        })
        add(MenuItem("Share Everything…", null, chevron = false) { shareText("My listening history (everything)", g.listening.report(null)) })
        if (all.isEmpty()) {
            add(MenuItem("Nothing yet", "a song shows up here once you've heard half of it", chevron = false))
            return@buildList
        }
        add(MenuItem("Most Played", "every song, with how many times") { mostPlayedMenu() })
        if (full.isNotEmpty()) add(MenuItem("★ Albums Heard All the Way Through", "${full.map { it.albumKey }.distinct().size}") { fullAlbumsMenu() })
        add(MenuItem("Month by Month", "every full album and single track, with how many times") { monthsMenu() })
        for ((day, es) in recent.groupBy { dayStart(it.at) }.toSortedMap(reverseOrder())) {
            add(MenuItem("— ${dayLabel(day)} —", null, chevron = false))
            val sorted = es.sortedByDescending { it.at }.filter { it.kind == 'A' || it in single }
            var i = 0
            while (i < sorted.size) {
                val e = sorted[i]
                // songs heard one after another from the same album: one row for the album, not a row per song
                var j = i + 1
                if (e.kind == 'T') while (j < sorted.size && sorted[j].kind == 'T' && sorted[j].albumKey == e.albumKey && e.albumKey.isNotBlank()) j++
                val al = lib.albumByKey[e.albumKey]
                if (j - i >= 2 && al != null && al.tracks.size > 1) {
                    val n = sorted.subList(i, j).map { it.trackId }.distinct().size
                    val startedAt = sorted[j - 1].at
                    add(MenuItem(al.title, listOf(al.artist, "$n of ${al.tracks.size} songs",
                        timeFmt.format(java.util.Date(startedAt))).joinToString(" · "), longAction = { albumMenu(al) }) { push(Screen.Album(al.key)) })
                    i = j
                    continue
                }
                i++
                if (e.kind == 'A') {
                    val times = full.filter { it.albumKey == e.albumKey }
                    val al = lib.albumByKey[e.albumKey]
                    add(MenuItem("★ ${e.album}", "${e.artist} · whole album" + if (times.size > 1) " · ${times.size}× since ${dateFmt(times.minOf { it.at })}" else "") {
                        if (al != null) push(Screen.Album(al.key)) else toast("That album isn't in the library now")
                    })
                } else {
                    val c = counts[e.trackId].orEmpty()
                    val d = lib.byId[e.trackId]
                    add(MenuItem(e.title, listOfNotNull(e.artist.ifBlank { null }, timeFmt.format(java.util.Date(e.at)),
                        if (c.size > 1) "${c.size} plays since ${dateFmt(c.minOf { it.at })}" else null).joinToString(" · "),
                        chevron = false, trackId = e.trackId) {
                        if (d != null) playInAlbum(d) else toast("That song isn't in the library now")
                    })
                }
            }
        }
        add(MenuItem("Older listening is in Copy / Share Everything", null, chevron = false))
    }
}

internal fun AppViewModel.mostPlayedMenu() {
    val lib = library.value
    val all = g.listening.all().filter { it.kind == 'T' }.groupBy { it.trackId }.entries.sortedByDescending { it.value.size }.take(150)
    showMenu("Most Played", all.map { (id, es) ->
        val e = es.last()
        val d = lib.byId[id]
        MenuItem("${es.size}×  ${e.title}", listOfNotNull(e.artist.ifBlank { null }, "since ${dateFmt(es.minOf { it.at })}").joinToString(" · "), chevron = false, trackId = id) {
            if (d != null) playInAlbum(d) else toast("That song isn't in the library now")
        }
    }.ifEmpty { listOf(MenuItem("Nothing yet", null, chevron = false)) })
}

internal fun AppViewModel.fullAlbumsMenu() {
    val lib = library.value
    val all = g.listening.all().filter { it.kind == 'A' }.groupBy { it.albumKey }.entries.sortedByDescending { it.value.size }
    showMenu("Albums Heard in Full", all.map { (k, es) ->
        val e = es.last()
        MenuItem("★ ${es.size}×  ${e.album}", "${e.artist} · since ${dateFmt(es.minOf { it.at })}") {
            lib.albumByKey[k]?.let { push(Screen.Album(it.key)) } ?: toast("That album isn't in the library now")
        }
    })
}

private fun count(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"

private fun listens(n: Int) = if (n == 1) "1 full listen" else "$n full listens"

/** How many times this album was heard all the way through since the first of this month. */
internal fun AppViewModel.heardThisMonth(albumKey: String): Int {
    val from = com.clickwheel.app.data.Listening.monthStart(System.currentTimeMillis())
    return g.listening.all().count { it.kind == 'A' && it.albumKey == albumKey && it.at >= from }
}

/** Every month you listened to something; a month opens as its full albums and then its single tracks, with how many times each. */
internal fun AppViewModel.monthsMenu() {
    val months = com.clickwheel.app.data.Listening.byMonth(g.listening.all())
    showMenu("Month by Month", months.map { m ->
        MenuItem(com.clickwheel.app.data.Listening.monthName(m.start), "${count(m.albums.size, "full album")} · ${count(m.songs.size, "single track")}") { monthMenu(m) }
    })
}

private fun AppViewModel.monthMenu(m: com.clickwheel.app.data.Listening.Month) {
    val lib = library.value
    val name = com.clickwheel.app.data.Listening.monthName(m.start)
    showMenu(name, buildList {
        add(MenuItem("— Full Albums —", if (m.albums.isEmpty()) "none all the way through" else null, chevron = false))
        for (h in m.albums) add(MenuItem("★ ${h.times}×  ${h.last.album}", h.last.artist) {
            lib.albumByKey[h.last.albumKey]?.let { push(Screen.Album(it.key)) } ?: toast("That album isn't in the library now")
        })
        add(MenuItem("— Single Tracks —", if (m.songs.isEmpty()) "none" else "not counting the ones in the full albums", chevron = false))
        for (h in m.songs) add(MenuItem("${h.times}×  ${h.last.title}", h.last.artist.ifBlank { null }, chevron = false, trackId = h.last.trackId) {
            lib.byId[h.last.trackId]?.let { playInAlbum(it) } ?: toast("That song isn't in the library now")
        })
        add(MenuItem("Copy This Month", "to paste anywhere", chevron = false) { copyText(name, com.clickwheel.app.data.Listening.monthText(m)) })
        add(MenuItem("Share This Month…", null, chevron = false) { shareText("My listening, $name", com.clickwheel.app.data.Listening.monthText(m)) })
    })
}

/** In an album's options: how often it was heard in full, and month by month when pressed. Null if never. */
internal fun AppViewModel.heardInFullRow(al: AlbumEntry): MenuItem? {
    val (n, since) = g.listening.albumCount(al.key) ?: return null
    return MenuItem("★ Heard in Full", "${heardThisMonth(al.key)}× this month · $n× since ${dateFmt(since)}") {
        showMenu(al.title, com.clickwheel.app.data.Listening.byMonth(g.listening.all().filter { it.kind == 'A' && it.albumKey == al.key }).map { m ->
            MenuItem(com.clickwheel.app.data.Listening.monthName(m.start), listens(m.listens), chevron = false)
        })
    }
}

internal fun AppViewModel.confirmClearHistory() {
    showMenu("Clear the listening history?", listOf(
        MenuItem("Cancel", null, chevron = false) { closeMenus() },
        MenuItem("Yes, Clear It", "every play, count and album dot – can't be undone", chevron = false) {
            g.listening.clearAll(); closeMenus(); toast("History cleared")
        },
    ))
}

/** Albums (and songs that aren't on one) you've played, most recent first. */
internal fun AppViewModel.recentlyPlayedItems(): List<MenuItem> {
    val lib = library.value
    val seen = HashSet<String>()
    val out = ArrayList<MenuItem>()
    val timeFmt = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
    for (e in g.listening.all().filter { it.kind == 'T' }.sortedByDescending { it.at }) {
        if (out.size >= 60) break
        val al = lib.albumByKey[e.albumKey]?.takeIf { it.tracks.size > 1 && isMusicAlbum(it) }
        if (al != null) {
            if (!seen.add("a:" + al.key)) continue
            out += MenuItem(al.title, "${al.artist} · ${timeFmt.format(java.util.Date(e.at))}", longAction = { albumMenu(al) }) { push(Screen.Album(al.key)) }
        } else {
            val d = lib.byId[e.trackId] ?: continue
            if (!seen.add("t:" + d.t.id)) continue
            out += MenuItem(songLabel(d), "${d.artist} · ${timeFmt.format(java.util.Date(e.at))}", chevron = false, longAction = songLong(d), trackId = d.t.id) { playInAlbum(d) }
        }
    }
    return out.ifEmpty { listOf(MenuItem("Nothing yet", "what you play shows up here once you've heard half a song", chevron = false)) }
}

internal fun AppViewModel.recentItems(): List<MenuItem> {
    val lib = library.value
    val albums = lib.albums.filter { isMusicAlbum(it) && it.tracks.isNotEmpty() }
        .sortedByDescending { al -> al.tracks.maxOf { it.t.addedAt } }.take(80)
    return albums.map { al ->
        val added = al.tracks.maxOf { it.t.addedAt }
        MenuItem(al.title, listOfNotNull(al.artist, if (added > 0) "added ${dateFmt(added * 1000)}" else null).joinToString(" · "), longAction = { albumMenu(al) }) {
            push(Screen.Album(al.key))
        }
    }.ifEmpty { empty() }
}

/** A real video (not a song saved as .mp4 with just a still picture). */
internal fun AppViewModel.isRealVideo(d: DTrack) = d.t.mime.startsWith("video") && d.t.id !in stillVideos.value

/** An album that's music: not one made only of real videos (those are under Videos, not "Singles"). */
internal fun AppViewModel.isMusicAlbum(al: AlbumEntry) = (al.tracks.isEmpty() || !al.tracks.all { isRealVideo(it) }) &&

    // voice memos live in Voice Memos, not among the artists
    !al.folder.contains("NotesPlayer Recordings/Voice Memos", ignoreCase = true)

internal fun AppViewModel.musicAlbumsOf(lib: LibraryIndex, artist: String) = lib.albumsOf(artist).filter { isMusicAlbum(it) }

/**
 * Artists with music (someone with only videos is found under Videos). As in iTunes / Apple Music, "Various
 * Artists" isn't an artist – compilations are under Music › Compilations – but everyone on a compilation is
 * listed, with their songs from it.
 */
internal fun AppViewModel.shownArtists(lib: LibraryIndex): List<String> {
    val own = lib.artists.filter { a -> !Library.isVarious(a) && lib.albumsOf(a).any { isMusicAlbum(it) } }
    val known = own.map { Text.norm(it) }.toHashSet()
    val onComps = lib.albums.filter { Library.isVarious(it.artist) && isMusicAlbum(it) }
        .flatMap { al -> al.tracks.map { Library.artistShelf(it.artist) } }
        .filter { it.isNotBlank() && !Library.isVarious(it) && Text.norm(it) != "unknown artist" && known.add(Text.norm(it)) }
    return (own + onComps).sortedBy { it.lowercase() }
}

/** The video entry for what's playing (its title follows along as Play All moves on). */
fun AppViewModel.videoFor(mediaId: String?): VideoEntry? = mediaId?.takeIf { it.startsWith("v") }?.removePrefix("v")?.toLongOrNull()
    ?.let { id -> videos.value.firstOrNull { it.file.id == id } }
