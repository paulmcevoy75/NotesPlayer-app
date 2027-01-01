package com.clickwheel.app

import androidx.lifecycle.viewModelScope
import com.clickwheel.app.AppViewModel.WriteOp
import com.clickwheel.app.data.VideoEntry
import com.clickwheel.app.meta.AlbumLookup
import com.clickwheel.app.meta.MbParse
import com.clickwheel.app.meta.Text
import com.clickwheel.app.meta.YouTubeNames
import com.clickwheel.app.model.Track
import com.clickwheel.app.model.s
import org.jaudiotagger.tag.FieldKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Find Music Online (tagging rebuild, steps 2, 4 and 5): what nothing names an artist for is looked up by name on
 * iTunes, and on MusicBrainz when iTunes doesn't surely have it –
 *  · albums by their folder's name and their songs' names and lengths: one "Is This It?" screen per album, opened
 *    as soon as that album is found;
 *  · loose songs and videos (and the songs of albums that weren't found) one by one, shown a dozen to a screen
 *    with a tick each, as soon as a dozen are found.
 * What neither of them surely has is looked for on YouTube straight away (VmYouTube.kt).
 * Nothing changes until you approve it. What you approve shows in the library straight away; the tags go into the
 * files together at the end, so Android asks only once. Videos can't hold tags: their names are kept in the app,
 * and they go under the artist's Live & Videos. Everything that happens is listed in Settings › Organization.
 */

/** A loose song or video to look up. */
internal class SongItem(val id: Long, val fileName: String, val ms: Long, val track: Track?, val video: Boolean, val typed: String? = null, val uri: android.net.Uri? = track?.uri) {
    /** What to search for: what you typed (Tag This), or else the file's name. */
    val name = typed ?: AlbumLookup.songName(fileName)
}

/** What you typed in Tag This: it leads the search. */
internal class TagHint(val artist: String, val album: String)

internal class SongPick(val item: SongItem, val title: String, val artist: String)

internal class LookupRun(val albums: List<AlbumEntry>, songs: List<SongItem>, val auto: Boolean = false, val hint: TagHint? = null) {
    var i = 0
    var applied = 0
    var songsApplied = 0
    val noMatch = ArrayList<String>()
    val ahead = HashMap<Int, Deferred<List<AlbumLookup.Pick>?>>()
    val songs = ArrayList(songs)
    val found = ArrayList<SongPick>()
    var songsMissed = 0
    /** Albums and songs there was no answer for: tried again next time. */
    var unanswered = 0
    var inARow = 0
    var songJob: Job? = null
    /** This search's own job: g.job can also be tags being saved, which must never be cut off. */
    var job: Job? = null
    var done = false
}

/** Albums that nothing names an artist for. */
fun AppViewModel.albumsToFind(): List<AlbumEntry> =
    library.value.albumsOf("Unknown Artist").filter { !it.key.contains("|by:") && it.key !in lookupAlbums }

/** Loose songs (Singles in catch-all folders) that nothing names an artist for. */
internal fun AppViewModel.songsToFind(): List<SongItem> =
    library.value.songs.filter { it.albumKey.contains("|by:") && it.albumArtist == "Unknown Artist" && it.t.id !in lookupSongs }
        .map { SongItem(it.t.id, it.t.fileName, it.t.durationMs, it.t, it.t.mime.startsWith("video")) }

/** Videos that nothing names an artist for. */
internal fun AppViewModel.videosToFind(): List<SongItem> =
    videos.value.filter { it.artist == "Unknown Artist" && it.file.id !in lookupSongs }
        .map { SongItem(it.file.id, it.file.fileName, it.file.durationMs, null, true, uri = it.file.uri) }

/** Everything: albums, then loose songs and videos. */
fun AppViewModel.findAllOnline() = findOnline(albumsToFind(), songsToFind() + videosToFind())

fun AppViewModel.findSongOnline(d: DTrack) =
    findOnline(emptyList(), listOf(SongItem(d.t.id, d.t.fileName, d.t.durationMs, d.t, d.t.mime.startsWith("video"))))

fun AppViewModel.findVideoOnline(v: VideoEntry) =
    findOnline(emptyList(), listOf(SongItem(v.file.id, v.file.fileName, v.file.durationMs, null, true, uri = v.file.uri)))

/** What to search for: the album's name, with its artist in front when that's known. */
private fun searchName(al: AlbumEntry): String =
    if (al.artist == "Unknown Artist" || Library.isVarious(al.artist) || Text.norm(al.title).contains(Text.norm(al.artist))) al.title
    else "${al.artist} ${al.title}"

/** A title that's only "(Mono Version)" says nothing: then the file's name is used. */
private fun lookupTitle(d: DTrack) = d.title.takeIf { AlbumLookup.words(it).isNotEmpty() } ?: AlbumLookup.songName(d.t.fileName)

private fun filesOf(al: AlbumEntry) = al.tracks.map { AlbumLookup.FileIn(it.t.id, lookupTitle(it), it.t.durationMs) }

/** The best matches for one album, best first (empty if nothing fits). Null when there was no answer. [sureOnly]: only a sure match will do. */
internal suspend fun AppViewModel.lookupAlbum(al: AlbumEntry, thorough: Boolean = false, hint: TagHint? = null, sureOnly: Boolean = false): List<AlbumLookup.Pick>? = withContext(Dispatchers.IO) {
    try {
        // what the videos they came from are really called, when the files still say which ones
        val sources = if (sureOnly || al.artist != "Unknown Artist") emptyMap() else al.tracks.mapNotNull { d ->
            sourceVideo(d.t.id, d.t.uri, d.t.fileName)?.let { d.t.id to YouTubeNames.credit(it) }
        }.toMap()
        val by = hint?.artist?.ifBlank { null } ?: if (al.artist == "Unknown Artist")
            AlbumLookup.likelyArtist(al.tracks.map { it.artist }) ?: AlbumLookup.likelyArtist(al.tracks.map { sources[it.t.id]?.first.orEmpty() }) else null
        val name = if (by != null) "$by ${hint?.album?.ifBlank { null } ?: al.title}" else hint?.album?.ifBlank { null } ?: searchName(al)
        val files = filesOf(al).map { f -> sources[f.id]?.let { f.copy(name = it.second) } ?: f }
        var missed: java.io.IOException? = null
        val usual = try { AlbumLookup.firstThenBackup(name, files, thorough, sureOnly,
            first = {
                val byName = AlbumLookup.findBatched(name, files, thorough, AlbumLookup.itunesQueries(name, files, by), g.itunes::releases, g.itunes::withTracks)
                if (byName.firstOrNull()?.let { AlbumLookup.sure(it, files.size) } == true) byName
                else AlbumLookup.rank(name, files, (byName + AlbumLookup.findBySongs(name, files, g.itunes::hits, g.itunes::withTracks)).map { it.release })
            },
            backup = { AlbumLookup.find(name, files, thorough, by,
            search = { kind, q ->
                if (kind == "release") g.mb.searchReleases(q, 15).map { MbParse.release(it) }
                else MbParse.releasesOfRecordings(g.mb.searchRecordings(q, 10))
            },
            fetch = { r -> MbParse.release(g.mb.releaseBasic(r.id) ?: throw java.io.IOException("MusicBrainz didn't answer"), r.artist) },
            ) },
        ) } catch (e: java.io.IOException) { if (sureOnly) throw e; missed = e; emptyList() }
        // no sure match: YouTube is asked straight away
        val tube = if (sureOnly || (!thorough && usual.firstOrNull()?.let { AlbumLookup.sure(it, files.size) } == true)) emptyList() else youtubeAlbums(name, files)
        if (usual.isEmpty() && tube.isEmpty()) missed?.let { throw it }
        (if (tube.isEmpty()) usual else (usual + tube).sortedByDescending { it.score }).take(if (thorough) 8 else 4).map { p ->
            val now = files.associate { it.id to it.name }
            p.copy(map = p.map.mapValues { (id, t) -> t.copy(title = AlbumLookup.keepWork(now[id].orEmpty(), t.title)) })
        }
    } catch (e: CancellationException) { throw e } catch (_: java.io.IOException) { null } catch (_: Exception) { emptyList() }
}

/**
 * Who a loose song or video is by, from its file name: a recording whose artist and title are both in the name, or
 * else an artist whose whole name starts it ("Kurt Rosenwinkel Trio live at …"). Null when the name doesn't say;
 * an IOException when there was no answer.
 */
internal suspend fun AppViewModel.lookupSong(item: SongItem): SongPick? = withContext(Dispatchers.IO) {
    try {
        // a file that says which video it came from: that video's title and channel
        val source = if (item.typed != null) null else item.uri?.let { sourceVideo(item.id, it, item.fileName) }?.let { YouTubeNames.credit(it) }?.takeIf { it.first != null }
        if (source != null) {
            val (a, t) = source
            val store = try { AlbumLookup.bestSong("$a $t", item.ms, item.video, g.itunes.songs(AlbumLookup.searchText("$a $t"))) } catch (_: java.io.IOException) { null }
            return@withContext SongPick(item, if (item.video) t else store?.title ?: t, store?.artist ?: a!!)
        }
        try { songByName(item) } catch (e: java.io.IOException) { songOnYouTube(item) ?: throw e } ?: songOnYouTube(item)
    } catch (e: CancellationException) { throw e } catch (e: java.io.IOException) { throw e } catch (_: Exception) { null }
}

private suspend fun AppViewModel.songOnYouTube(item: SongItem): SongPick? =
    if (!g.youtube.enabled || !AlbumLookup.informative(item.name)) null
    else YouTubeNames.songOf(item.name, item.ms, g.youtube.songs(item.name))?.let { (a, t) -> SongPick(item, if (item.video) AlbumLookup.withoutArtist(item.name, a) else t, a) }

private suspend fun AppViewModel.songByName(item: SongItem): SongPick? {
        val w = AlbumLookup.searchText(item.name)
        if (w.isBlank()) return null
        val quick = try { g.itunes.songs(w) } catch (_: java.io.IOException) { emptyList() }
        fun pick(c: AlbumLookup.SongCand) = SongPick(item, if (item.video) AlbumLookup.withoutArtist(item.name, c.artist) else c.title, c.artist)
        AlbumLookup.bestSong(item.name, item.ms, item.video, quick)?.let { return pick(it) }
        // a YouTube download named only after its song: its exact length says which recording it is
        AlbumLookup.songByLength(item.name, item.ms, quick)?.let { return pick(it) }
        val recs = g.mb.searchRecordings("recording:($w) AND artist:($w)", 15).map { o -> MbParse.song(o) }
        AlbumLookup.bestSong(item.name, item.ms, item.video, recs)?.let { c ->
            // a video keeps its own name ("… Live at Montreux 1986"); a song takes the recording's
            return pick(c)
        }
        val artists = g.mb.searchArtists("artist:($w)", 8).map { a -> a.s("name") }
        return AlbumLookup.artistAtStart(item.name, artists)?.let { a -> SongPick(item, AlbumLookup.withoutArtist(item.name, a), a) }
}

/** Adds a line to the running list in Settings › Organization (newest first). */
internal fun AppViewModel.logLookup(line: String) { lookupLog.value = (listOf(line) + lookupLog.value).take(150) }

/** Looks the albums up one after another – each one's review screen opens as soon as it's found – then the songs and videos. */
internal fun AppViewModel.findOnline(albums: List<AlbumEntry>, songs: List<SongItem> = emptyList(), auto: Boolean = false) {
    if (auto && lookupRun?.done == false) return // you're busy with another search
    if (albums.isEmpty() && songs.isEmpty()) { if (!auto) toast("Nothing to look up – everything has an artist"); return }
    if (g.job?.isActive == true) { if (!auto) toast("Wait for the current job to finish"); return }
    val msg = when {
        albums.size == 1 && songs.isEmpty() -> "Looking up ${albums[0].title}…"
        albums.isEmpty() && songs.size == 1 -> "Looking up ${songs[0].name}…"
        else -> "Looking up ${albums.size} album(s) and ${songs.size} song(s) online – each one is shown to you as it's found"
    }
    toast(msg)
    logLookup(msg)
    startLookup(LookupRun(albums, songs, auto))
}

private fun AppViewModel.startLookup(run: LookupRun) { lookupRun = run; reviewNext(run) }

/**
 * Look for This: searches for the album or song with what you typed. A search that was running by itself makes way
 * (it goes on the next time the app opens; what you approved in it is kept). False when something else is busy.
 */
internal fun AppViewModel.lookFor(al: AlbumEntry?, songs: List<DTrack>, artist: String, album: String, title: String): Boolean {
    pauseSearching()
    if (g.job?.isActive == true) return false
    val hint = TagHint(artist.trim(), album.trim())
    val what = listOf(artist, if (al != null) album else title).filter { it.isNotBlank() }.joinToString(" – ")
    toast("Looking for $what…"); logLookup("Looking for $what…")
    startLookup(if (al != null) LookupRun(listOf(al), emptyList(), hint = hint)
        else LookupRun(emptyList(), songs.map { typedItem(it, hint, title) }, hint = hint))
    return true
}

/** [lookFor] for one video. */
internal fun AppViewModel.lookForItem(item: SongItem, artist: String, title: String): Boolean {
    pauseSearching()
    if (g.job?.isActive == true) return false
    toast("Looking for $artist – $title…"); logLookup("Looking for $artist – $title…")
    startLookup(LookupRun(emptyList(), listOf(item), hint = TagHint(artist, "")))
    return true
}

private fun typedItem(d: DTrack, hint: TagHint, title: String = "") =
    SongItem(d.t.id, d.t.fileName, d.t.durationMs, d.t, d.t.mime.startsWith("video"),
        listOf(hint.artist, title.ifBlank { lookupTitle(d) }).filter { it.isNotBlank() }.joinToString(" "))

private fun AppViewModel.pauseSearching() {
    lookupRun?.takeIf { !it.done }?.let { run ->
        run.done = true
        run.ahead.values.forEach { it.cancel() }; run.ahead.clear()
        run.songJob?.cancel(); run.job?.cancel()
    }
    lookupRun = null
    orderJob?.takeIf { it.isActive }?.let { it.cancel(); if (g.job === it) g.job = null }
    if (g.job?.isActive != true) { g.job = null; g.work.value = WorkState() }
}

private fun AppViewModel.reviewNext(run: LookupRun) {
    val job = viewModelScope.launch {
        while (run.i < run.albums.size) {
            val al = run.albums[run.i]
            g.work.value = WorkState(true, "Finding albums online", al.title, run.i, run.albums.size)
            if (run.auto) markTried(al.key)
            val picks = run.ahead.remove(run.i)?.await() ?: lookupAlbum(al, hint = run.hint)
            // look the next one up while you check this one
            val nx = run.i + 1
            if (nx < run.albums.size && nx !in run.ahead) run.ahead[nx] = viewModelScope.async { lookupAlbum(run.albums[nx]) }
            if (picks == null) {
                logLookup("… ${al.title} – no answer online; it's tried again next time")
                run.unanswered++; run.i++
                if (++run.inARow >= 3) { run.unanswered += run.albums.size - run.i; finishLookup(run); return@launch }
                continue
            }
            run.inARow = 0
            if (picks.isEmpty()) {
                // not found as an album: its songs are tried one by one ("Movies", "Random Music")
                run.noMatch += al.title
                logLookup("✗ ${al.title} – not found as an album; its songs are tried one by one")
                if (run.auto) { markSeen(listOf(al.key)); youtubeLater(al.key) }
                run.songs += if (run.hint != null) al.tracks.map { typedItem(it, run.hint) }
                    else al.tracks.map { SongItem(it.t.id, it.t.fileName, it.t.durationMs, it.t, it.t.mime.startsWith("video")) }
                run.i++; continue
            }
            g.work.value = WorkState()
            showReview(run, al, picks, 0)
            return@launch
        }
        findSongs(run)
    }
    run.job = job
    if (job.isActive) g.job = job
}

/** One album: the match, its songs as they'd be, and Apply / Not This One / Skip / Stop. */
private fun AppViewModel.showReview(run: LookupRun, al: AlbumEntry, picks: List<AlbumLookup.Pick>, k: Int) {
    val p = picks[k]
    val r = p.release
    val year = if (r.year.isNotBlank()) " (${r.year})" else ""
    val multiDisc = r.tracks.map { it.disc }.distinct().size > 1
    val items = buildList {
        add(MenuItem("Apply: ${r.artist} – ${r.title}$year", "${p.map.size} of ${al.tracks.size} song(s) matched${if (r.id.startsWith("yt:")) " · from a YouTube playlist" else ""} · was “${al.title}”", chevron = false) {
            applyPick(al, p); run.applied++; run.i++; closeMenus(); reviewNext(run)
        })
        if (k + 1 < picks.size) picks[k + 1].release.let { n ->
            add(MenuItem("Not This One", "next match: ${n.artist} – ${n.title}${if (n.year.isNotBlank()) " (${n.year})" else ""}", chevron = false) {
                closeMenus(); showReview(run, al, picks, k + 1)
            })
        }
        else add(MenuItem("Not This One – Look Further", "searches more widely for this album", chevron = false) {
            closeMenus()
            toast("Looking further for ${al.title}…")
            val job = viewModelScope.launch {
                g.work.value = WorkState(true, "Finding albums online", al.title, run.i, run.albums.size)
                val seen = picks.map { it.release.id }.toSet()
                val more = lookupAlbum(al, thorough = true, hint = run.hint)
                g.work.value = WorkState()
                val fresh = more.orEmpty().filter { it.release.id !in seen }
                if (fresh.isEmpty()) toast(if (more == null) "No answer online – try again in a minute" else "No other matches for ${al.title}")
                showReview(run, al, picks + fresh, if (fresh.isEmpty()) k else k + 1)
            }
            run.job = job
            if (job.isActive) g.job = job
        })
        add(MenuItem("Skip This Album", "leave it as it is", chevron = false) {
            markSeen(listOf(al.key)); logLookup("– ${al.title} – skipped"); run.i++; closeMenus(); reviewNext(run)
        })
        add(MenuItem("Stop", "save what you approved so far", chevron = false) { closeMenus(); finishLookup(run) })
        for (d in al.tracks.sortedBy { d -> p.map[d.t.id]?.let { it.disc * 1000 + it.no } ?: Int.MAX_VALUE }) {
            val t = p.map[d.t.id]
            if (t != null) add(MenuItem("${if (multiDisc) "${t.disc}-" else ""}${t.no}. ${t.title}", "was ${d.t.fileName}", chevron = false))
            else add(MenuItem("? ${d.title}", "no match on this album – only its album and artist change", chevron = false))
        }
    }
    val counter = if (run.albums.size > 1) " (${run.i + 1} of ${run.albums.size})" else ""
    showMenu("Is This It?$counter", items)
}

/**
 * The album moves to its artist with its new names straight away (kept in the app); its tags go into the files at
 * the end, all together. Videos can't hold tags: for them the app's names are all there is.
 */
private fun AppViewModel.applyPick(al: AlbumEntry, p: AlbumLookup.Pick) {
    val r = p.release
    val multiDisc = r.tracks.map { it.disc }.distinct().size > 1
    var n = 0
    for (d in al.tracks) {
        val t = p.map[d.t.id]
        val m = LinkedHashMap<FieldKey, String>()
        m[FieldKey.ALBUM] = r.title
        m[FieldKey.ALBUM_ARTIST] = r.artist
        m[FieldKey.ARTIST] = t?.artist?.ifBlank { null } ?: r.artist
        if (t != null) {
            m[FieldKey.TITLE] = t.title
            m[FieldKey.TRACK] = t.no.toString()
            if (multiDisc) m[FieldKey.DISC_NO] = t.disc.toString()
        }
        if (r.year.isNotBlank()) m[FieldKey.YEAR] = r.year
        if (g.tagWriter.canWrite(d.t)) { lookupWrites += d.t to m; n++ }
        prefs.editSong(d.t.id, t?.title, m[FieldKey.ARTIST])
    }
    // the order is kept in the app too: it can't wait for tags that may never go into the files
    prefs.setPlaces(p.map.mapValues { (_, t) -> t.disc to t.no })
    prefs.renameAlbum(al.key, r.title)
    prefs.editAlbumArtist(al.tracks.map { it.t.id }, r.artist)
    lookupAlbums += al.key
    logLookup("✓ ${al.title} → ${r.artist} – ${r.title}" + if (n > 0) " ($n file(s) to save at the end)" else "")
}

/** Looks up the loose songs and videos in the background and shows them a dozen at a time, as soon as they're found. */
private fun AppViewModel.findSongs(run: LookupRun) {
    val todo = run.songs.distinctBy { it.id }
    if (todo.isEmpty()) { finishLookup(run); return }
    logLookup("Looking up ${todo.size} song(s) and video(s) one by one…")
    val job = viewModelScope.launch {
        for ((k, it) in todo.withIndex()) {
            if (!isActive) return@launch
            g.work.value = WorkState(true, "Finding songs and videos online", it.name, k, todo.size)
            val p = try { lookupSong(it) } catch (_: java.io.IOException) {
                run.unanswered++
                logLookup("… ${it.name} – no answer online; it's tried again next time")
                if (++run.inARow >= 3) { run.unanswered += todo.size - k - 1; break }
                continue
            }
            run.inARow = 0
            if (p != null) run.found += p
            else {
                run.songsMissed++
                if (run.auto) { markSeen(listOf("s${it.id}")); youtubeLater("s${it.id}") }
                logLookup("✗ ${it.name} – the name doesn't say who it's by")
            }
        }
        g.work.value = WorkState()
    }
    run.songJob = job
    g.job = job
    songsWhenReady(run, 0)
}

/** Waits until a dozen songs are found (or the search is over), then shows them. */
private fun AppViewModel.songsWhenReady(run: LookupRun, start: Int) {
    viewModelScope.launch {
        while (run.songJob?.isActive == true && run.found.size < start + BATCH) delay(500)
        if (run.done) return@launch
        if (start >= run.found.size) { finishLookup(run); return@launch }
        showSongs(run, start, run.found.drop(start).take(BATCH).map { it.item.id }.toMutableSet())
    }
}

private const val BATCH = 12

/** A dozen found songs and videos, each ticked: tap one to untick it, then Apply. */
private fun AppViewModel.showSongs(run: LookupRun, start: Int, ticked: MutableSet<Long>) {
    val batch = run.found.drop(start).take(BATCH)
    fun goOn() { markSeen(batch.map { "s${it.item.id}" }); closeMenus(); songsWhenReady(run, start + batch.size) }
    val items = buildList {
        add(MenuItem("Apply ${ticked.size} Ticked", "untick any that are wrong first", chevron = false) {
            batch.filter { it.item.id in ticked }.forEach { applySong(it) }
            run.songsApplied += ticked.size
            goOn()
        })
        add(MenuItem("Skip These", "leave them as they are", chevron = false) {
            logLookup("– ${batch.size} song(s) skipped"); goOn()
        })
        add(MenuItem("Stop", "save what you approved so far", chevron = false) { closeMenus(); finishLookup(run) })
        for (p in batch) {
            val on = p.item.id in ticked
            add(MenuItem("${if (on) "✓" else "○"} ${p.artist} – ${p.title}", (if (p.item.video) "video · " else "") + "was ${p.item.fileName}", chevron = false) {
                if (on) ticked -= p.item.id else ticked += p.item.id
                closeMenus(); showSongs(run, start, ticked)
            })
        }
    }
    val more = if (run.songJob?.isActive == true) " – still looking" else ""
    showMenu("Are These Right?$more", items)
}

private fun AppViewModel.applySong(p: SongPick) {
    val t = p.item.track
    if (t != null && g.tagWriter.canWrite(t)) lookupWrites += t to linkedMapOf(FieldKey.ARTIST to p.artist, FieldKey.TITLE to p.title)
    // shown straight away, whether or not the file can hold tags
    prefs.editSong(p.item.id, p.title, p.artist)
    if (t == null) videos.value = videos.value.map { if (it.file.id == p.item.id) withFoundNames(it) else it }
    lookupSongs += p.item.id
    logLookup("✓ ${p.item.name} → ${p.artist} – ${p.title}${if (p.item.video) " (video)" else ""}")
}

private fun AppViewModel.finishLookup(run: LookupRun) {
    if (run.done) return
    run.done = true
    run.ahead.values.forEach { it.cancel() }
    run.ahead.clear()
    run.songJob?.cancel()
    g.work.value = WorkState()
    val parts = ArrayList<String>()
    if (run.applied > 0) parts += "${run.applied} album(s)"
    if (run.songsApplied > 0) parts += "${run.songsApplied} song(s)/video(s)"
    val msg = buildString {
        append(if (parts.isEmpty()) "Done – nothing changed" else "Done – " + parts.joinToString(" and ") + " approved")
        if (run.unanswered > 0) append(" · no answer online" +
            (if (run.hint != null) " – hold it › Find Online to try again" else " for ${run.unanswered} – tried again next time"))
        if (run.songsMissed > 0) append(" · ${run.songsMissed} song(s) whose names don't say who they're by")
    }
    toast(msg)
    logLookup(msg)
    saveFoundTags()
}

/** Writes every approved album's and song's tags into the files: Android asks once. */
fun AppViewModel.saveFoundTags() {
    if (lookupWrites.isEmpty()) { lookupAlbums.clear(); lookupSongs.clear(); return }
    // a song tagged twice (typed, then found) is written once, with the later values on top
    val items = lookupWrites.groupBy { it.first.id }.values.map { l -> l[0].first to l.fold(emptyMap<FieldKey, String>()) { a, b -> a + b.second } }
    lookupWrites.clear(); lookupAlbums.clear(); lookupSongs.clear()
    logLookup("Saving the tags into ${items.size} file(s) – Android asks you once")
    writeQueue.clear()
    items.chunked(400).forEach { writeQueue.addLast(WriteOp.Fields(it)) }
    nextWriteChunk()
}

// ---------------------------------------------------------------- the automatic run

private fun AppViewModel.seenFile() = java.io.File(app.filesDir, "lookup_seen.txt")

/** Albums (by key) and songs ("s" + id) already shown to you, or not found: the automatic run doesn't ask again. */
private fun AppViewModel.loadSeen(): Set<String> = runCatching {
    val f = seenFile()
    val lines = f.readLines().filter { it.isNotBlank() }
    // before 7.2 YouTube wasn't asked: what wasn't found gets one more try
    if (SEEN_MARK in lines) lines.toSet()
    else listOf(SEEN_MARK).also { f.writeText(it.joinToString("") { l -> l + "\n" }) }.toSet()
}.getOrDefault(emptySet())

private const val SEEN_MARK = "#7.2"

/** Everything that wasn't found is looked up once more (there's somewhere new to look). */
internal fun AppViewModel.forgetSeen() { runCatching { seenFile().writeText(SEEN_MARK + "\n") } }

internal fun AppViewModel.markSeen(keys: Collection<String>) {
    if (keys.isNotEmpty()) runCatching { seenFile().appendText(keys.joinToString("") { it + "\n" }) }
}

private fun AppViewModel.triedFile() = java.io.File(app.filesDir, "lookup_tried.txt")
private fun AppViewModel.markTried(key: String) { runCatching { triedFile().appendText(key + "\n") } }
/** Albums tried least come first, so one that never gets an answer can't hold up the others each time the app opens. */
private fun AppViewModel.leastTried(albums: List<AlbumEntry>): List<AlbumEntry> {
    val n = runCatching { triedFile().readLines().groupingBy { it }.eachCount() }.getOrDefault(emptyMap())
    return albums.sortedBy { n[it.key] ?: 0 }
}

/**
 * Each time the app opens: everything new that nothing names an artist for is looked up, and each album's review
 * screen opens as soon as it's found. What wasn't found, or what you skipped, isn't looked up again automatically
 * (Settings › Organization › Find Music Online still tries everything).
 */
internal fun AppViewModel.autoFindOnline() = viewModelScope.launch {
    library.first { it.songs.isNotEmpty() }
    delay(8000) // let the library, the videos and the "put back original tags" question settle
    g.job?.join()
    if (lockActive()) return@launch
    checkOrder(auto = true)
    g.job?.join()
    if (lockActive()) return@launch
    val seen = loadSeen() - takeYoutubeLater()
    val albums = leastTried(albumsToFind().filter { it.key !in seen })
    val songs = (songsToFind() + videosToFind()).filter { "s${it.id}" !in seen }
    findOnline(albums, songs, auto = true)
}

// ---------------------------------------------------------------- track order

private fun AppViewModel.orderFile() = java.io.File(app.filesDir, "order_checked_70.txt")

/** Albums sorted by file name because nothing says their order. */
internal fun AppViewModel.albumsWithoutOrder(): List<AlbumEntry> =
    library.value.albums.filter { it.artist != "Unknown Artist" && Library.orderUnknown(it) }

/**
 * Goes through every album whose songs don't all have a track number (in their tags or file names) and puts them in
 * the order of the album's online track list – only when the album's name and at least 80% of its songs match, else
 * it stays as it is. Songs never leave their album and the files aren't changed; Why Here? says where a position came
 * from. Runs by itself once for each such album; Settings › Organization › Recheck Track Order does them all again.
 */
internal fun AppViewModel.checkOrder(auto: Boolean = false) {
    if (g.job?.isActive == true) { if (!auto) toast("Wait for the current job to finish"); return }
    fun mark(al: AlbumEntry) = al.key + "|" + al.tracks.size
    val done = if (auto) runCatching { orderFile().readLines().toSet() }.getOrDefault(emptySet()) else emptySet()
    val todo = albumsWithoutOrder().filter { mark(it) !in done }
    if (todo.isEmpty()) { if (!auto) toast("Every album's order is known"); return }
    logLookup("Checking the track order of ${todo.size} album(s)…")
    if (!auto) toast("Checking the track order of ${todo.size} album(s) – each one is put right as it's found")
    val job = viewModelScope.launch {
        var fixed = 0; var unsure = 0; var unanswered = 0; var inARow = 0
        try {
            for ((i, al) in todo.withIndex()) {
                g.work.value = WorkState(true, "Checking track order", al.title, i, todo.size)
                val picks = lookupAlbum(al, sureOnly = true)
                if (picks == null) {
                    unanswered++
                    if (++inARow >= 3) { unanswered += todo.size - i - 1; break }
                    continue
                }
                inARow = 0
                val order = AlbumLookup.orderFrom(filesOf(al), picks)
                if (order != null) {
                    prefs.setPlaces(order); fixed++
                    logLookup("✓ ${al.title} – in the order of ${picks[0].release.artist} – ${picks[0].release.title}")
                } else { unsure++; logLookup("– ${al.title} – no sure match, order left as it is") }
                runCatching { orderFile().appendText(mark(al) + "\n") }
            }
        } finally { g.work.value = WorkState() }
        val msg = "Track order: $fixed album(s) put right" + (if (unsure > 0) ", $unsure without a sure match" else "") +
            (if (unanswered > 0) ", $unanswered to try again (no answer online)" else "")
        logLookup(msg)
        if (!auto || fixed > 0) toast(msg)
    }
    orderJob = job
    g.job = job
}
