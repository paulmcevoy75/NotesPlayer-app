package com.clickwheel.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * What you've listened to, kept small enough to keep for years:
 *  - history.log: one short line per song you listened to (more than half of it, or 4 minutes), and one per
 *    album you heard all the way through. About 100 bytes a line – a year of heavy listening is a megabyte or two.
 *    Lines older than three years are dropped.
 *  - progress.json: for each album, the songs you've heard to the end (the dots), so coming back to an album
 *    puts you on the first song you haven't heard yet. When every song has its dot, the album counts as heard
 *    ("★"); its dots stay until you hear one of its songs again, then they start over.
 *  - resume.json: where you stopped in long tracks (over 7 minutes), to carry on from there.
 */
class Listening(context: Context) {
    private val logFile = File(context.filesDir, "history.log")
    private val progressFile = File(context.filesDir, "progress.json")
    private val resumeFile = File(context.filesDir, "resume.json")

    /** One line of the history. [kind] 'T' = a song, 'A' = a whole album (then [since] is when it was started). */
    class Entry(
        val kind: Char, val at: Long, val trackId: Long, val title: String, val artist: String, val album: String,
        val albumKey: String, val since: Long = 0,
    )

    /** One month: when it began, each album heard in full in it, and each song heard on its own, most often first. [Heard.last]: the latest time. */
    class Month(val start: Long, val albums: List<Heard>, val songs: List<Heard> = emptyList()) { val listens get() = albums.sumOf { it.times } }
    class Heard(val last: Entry, val times: Int)

    companion object {
        fun monthStart(t: Long): Long = Calendar.getInstance().apply {
            timeInMillis = t
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** The songs heard on their own: not the ones that were part of hearing a whole album. */
        fun singles(entries: List<Entry>): List<Entry> {
            val albums = entries.filter { it.kind == 'A' }.groupBy { it.albumKey }
            return entries.filter { it.kind == 'T' }.groupBy { it.albumKey }.flatMap { (k, songs) ->
                // an album's start is noted near the end of its first song, a little after that song was logged
                val spans = albums[k].orEmpty().map { a ->
                    val first = songs.filter { it.at < a.since && a.since - it.at < 3 * 3_600_000L }.maxOfOrNull { it.at }
                    (first ?: a.since)..a.at
                }
                songs.filter { s -> spans.none { s.at in it } }
            }.sortedBy { it.at }
        }

        private fun <K> counted(es: List<Entry>, key: (Entry) -> K) = es.groupBy(key).values.map { l -> Heard(l.maxBy { it.at }, l.size) }
            .sortedWith(compareByDescending<Heard> { it.times }.thenByDescending { it.last.at })

        /** How often each album was heard all the way through (in the month it was finished) and each single song, month by month, newest first. */
        fun byMonth(entries: List<Entry>): List<Month> {
            val albums = entries.filter { it.kind == 'A' }.groupBy { monthStart(it.at) }
            val songs = singles(entries).groupBy { monthStart(it.at) }
            return (albums.keys + songs.keys).sortedDescending().map { m ->
                Month(m, counted(albums[m].orEmpty()) { it.albumKey }, counted(songs[m].orEmpty()) { it.trackId })
            }
        }

        /** A month as text to copy or share. */
        fun monthText(m: Month): String = buildString {
            append(monthName(m.start)).append('\n')
            if (m.albums.isNotEmpty()) append("  Full albums\n")
            for (h in m.albums) append("    ${h.times}×  ${h.last.album} – ${h.last.artist}\n")
            if (m.songs.isNotEmpty()) append("  Single tracks\n")
            for (h in m.songs) append("    ${h.times}×  ${h.last.title}").append(if (h.last.artist.isNotBlank()) " – ${h.last.artist}\n" else "\n")
        }

        fun monthName(start: Long): String = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(start))
    }

    /** [done]: every song had its dot and the album was logged; the dots stay up until the next song heard. */
    private class Progress(val dots: MutableSet<Long>, var since: Long, var updated: Long, var done: Boolean = false)

    private val entries = ArrayList<Entry>()
    private val progress = HashMap<String, Progress>()
    private val resume = LinkedHashMap<Long, Long>()
    private var loaded = false

    private val _version = MutableStateFlow(0)
    /** Bumped on every change, so lists showing dots and counts redraw. */
    val version: StateFlow<Int> = _version

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    @Synchronized
    private fun ensure() {
        if (loaded) return
        loaded = true
        val cutoff = System.currentTimeMillis() - 3L * 365 * 86_400_000
        var dropped = false
        runCatching {
            if (logFile.exists()) logFile.forEachLine { line ->
                val f = line.split('\t')
                if (f.size < 7) return@forEachLine
                val e = Entry(f[0].firstOrNull() ?: 'T', f[1].toLongOrNull() ?: 0, f[2].toLongOrNull() ?: 0, f[3], f[4], f[5], f[6],
                    f.getOrNull(7)?.toLongOrNull() ?: 0)
                if (e.at < cutoff) dropped = true else entries += e
            }
        }
        if (dropped) runCatching { rewriteLog() }
        runCatching {
            if (progressFile.exists()) {
                val o = JSONObject(progressFile.readText())
                for (k in o.keys()) {
                    val p = o.getJSONObject(k)
                    val a = p.optJSONArray("dots") ?: JSONArray()
                    progress[k] = Progress((0 until a.length()).map { a.getLong(it) }.toMutableSet(), p.optLong("since"), p.optLong("updated"), p.optBoolean("done"))
                }
            }
        }
        runCatching {
            if (resumeFile.exists()) {
                val o = JSONObject(resumeFile.readText())
                for (k in o.keys()) k.toLongOrNull()?.let { resume[it] = o.optLong(k) }
            }
        }
    }

    private fun line(e: Entry) = listOf(e.kind.toString(), e.at.toString(), e.trackId.toString(), clean(e.title), clean(e.artist),
        clean(e.album), clean(e.albumKey), e.since.toString()).joinToString("\t")

    private fun rewriteLog() {
        val tmp = File(logFile.parentFile, logFile.name + ".tmp")
        tmp.bufferedWriter().use { w -> entries.forEach { w.write(line(it)); w.write("\n") } }
        if (!tmp.renameTo(logFile)) { logFile.delete(); tmp.renameTo(logFile) }
    }

    private fun append(e: Entry) {
        entries += e
        runCatching { logFile.appendText(line(e) + "\n") }
    }

    private fun saveProgress() {
        val o = JSONObject()
        // albums untouched for a year are forgotten, so this never grows without end
        val stale = System.currentTimeMillis() - 365L * 86_400_000
        progress.entries.removeAll { it.value.updated < stale }
        for ((k, p) in progress) o.put(k, JSONObject().put("dots", JSONArray(p.dots.toList())).put("since", p.since).put("updated", p.updated).put("done", p.done))
        val tmp = File(progressFile.parentFile, progressFile.name + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(progressFile)) { progressFile.delete(); tmp.renameTo(progressFile) }
    }

    private fun saveResume() {
        // the 300 most recent are plenty
        while (resume.size > 300) resume.remove(resume.keys.first())
        val o = JSONObject()
        resume.forEach { (k, v) -> o.put(k.toString(), v) }
        runCatching { resumeFile.writeText(o.toString()) }
    }

    private fun bump() { _version.value = _version.value + 1 }

    // ------------------------------------------------------------------ recording what you hear

    /** You listened to this song (more than half of it, or four minutes). */
    @Synchronized
    fun played(trackId: Long, title: String, artist: String, album: String, albumKey: String) {
        ensure()
        append(Entry('T', System.currentTimeMillis(), trackId, title, artist, album, albumKey))
        bump()
    }

    /**
     * You heard this song to the end: it gets its dot on [albumKey]. When all of [albumTracks] have dots, the
     * album is done: if it's a real album ([isAlbum]: not a folder of singles) it's logged as heard in full.
     * The dots stay up after that, so you can see you've heard it all; the next song you hear from it starts
     * them over. Returns true when the album was just logged.
     */
    @Synchronized
    fun heardToEnd(albumKey: String, trackId: Long, albumTracks: List<Long>, isAlbum: Boolean, albumTitle: String, albumArtist: String): Boolean {
        ensure()
        val now = System.currentTimeMillis()
        val p = progress.getOrPut(albumKey) { Progress(HashSet(), now, now) }
        if (p.done) { p.dots.clear(); p.done = false }
        if (p.dots.isEmpty()) p.since = now
        p.dots += trackId
        p.updated = now
        // songs no longer in the album (deleted, moved) don't count
        p.dots.retainAll(albumTracks.toSet())
        val done = albumTracks.isNotEmpty() && albumTracks.all { it in p.dots }
        if (done) {
            if (isAlbum) append(Entry('A', now, 0, albumTitle, albumArtist, albumTitle, albumKey, p.since))
            p.done = true
        }
        runCatching { saveProgress() }
        bump()
        return done && isAlbum
    }

    /** The songs of this album you've heard to the end since you last finished it. */
    @Synchronized
    fun dots(albumKey: String): Set<Long> { ensure(); return progress[albumKey]?.dots?.toSet().orEmpty() }

    @Synchronized
    fun clearDots(albumKey: String) { ensure(); progress.remove(albumKey); runCatching { saveProgress() }; bump() }

    // ------------------------------------------------------------------ long tracks: carry on where you were

    @Synchronized
    fun resumeAt(trackId: Long): Long? { ensure(); return resume[trackId] }

    @Synchronized
    fun setResume(trackId: Long, posMs: Long) {
        ensure()
        if (resume[trackId]?.let { kotlin.math.abs(it - posMs) < 2000 } == true) return
        resume.remove(trackId); resume[trackId] = posMs
        saveResume()
    }

    @Synchronized
    fun clearResume(trackId: Long) { ensure(); if (resume.remove(trackId) != null) saveResume() }

    // ------------------------------------------------------------------ reading it back

    @Synchronized
    fun all(): List<Entry> { ensure(); return entries.toList() }

    /** How many times you've listened to this song, and since when (null if never). */
    @Synchronized
    fun songCount(trackId: Long): Pair<Int, Long>? {
        ensure()
        val mine = entries.filter { it.kind == 'T' && it.trackId == trackId }
        return if (mine.isEmpty()) null else mine.size to mine.minOf { it.at }
    }

    /** Play counts for every song at once (for lists): trackId -> count. */
    @Synchronized
    fun songCounts(): Map<Long, Int> { ensure(); return entries.filter { it.kind == 'T' }.groupingBy { it.trackId }.eachCount() }

    /** How many times you've heard this album all the way through, and since when. */
    @Synchronized
    fun albumCount(albumKey: String): Pair<Int, Long>? {
        ensure()
        val mine = entries.filter { it.kind == 'A' && it.albumKey == albumKey }
        return if (mine.isEmpty()) null else mine.size to mine.minOf { it.at }
    }

    @Synchronized
    fun clearAll() { ensure(); entries.clear(); progress.clear(); runCatching { rewriteLog(); saveProgress() }; bump() }

    /**
     * The history as text you can copy or share. [days] = how far back (null = everything kept).
     * Albums you heard all the way through are listed once, with a ★, instead of song by song.
     */
    @Synchronized
    fun report(days: Int?): String {
        ensure()
        val now = System.currentTimeMillis()
        val from = days?.let { now - it * 86_400_000L } ?: 0L
        val list = entries.filter { it.at >= from }
        val dayFmt = SimpleDateFormat("EEE MMM d, yyyy", Locale.getDefault())
        val short = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        val sb = StringBuilder()
        val first = entries.minOfOrNull { it.at }
        sb.append("NotesPlayer listening history")
        sb.append(if (days != null) " – the last $days days" else " – everything since ${first?.let { short.format(Date(it)) } ?: "today"}")
        sb.append("\n\n")
        if (list.isEmpty()) { sb.append("Nothing yet.\n"); return sb.toString() }
        val albums = list.filter { it.kind == 'A' }
        // songs that were part of an album heard in full are shown as that album
        val single = singles(entries).toHashSet()
        val counts = entries.filter { it.kind == 'T' }.groupBy { it.trackId }
        val albumCounts = entries.filter { it.kind == 'A' }.groupBy { it.albumKey }
        val cal = Calendar.getInstance()
        fun dayOf(t: Long): Long { cal.timeInMillis = t; cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0); return cal.timeInMillis }
        for ((day, es) in list.groupBy { dayOf(it.at) }.toSortedMap(reverseOrder())) {
            sb.append(dayFmt.format(Date(day))).append('\n')
            for (e in es.sortedBy { it.at }) {
                if (e.kind == 'A') {
                    val c = albumCounts[e.albumKey].orEmpty()
                    sb.append("  ★ ").append(e.album).append(" – ").append(e.artist).append(" (whole album")
                    if (c.size > 1) sb.append(", ${c.size} times since ${short.format(Date(c.minOf { it.at }))}")
                    sb.append(")\n")
                } else if (e in single) {
                    val c = counts[e.trackId].orEmpty()
                    sb.append("  ").append(e.title)
                    if (e.artist.isNotBlank()) sb.append(" – ").append(e.artist)
                    if (e.album.isNotBlank()) sb.append(" (").append(e.album).append(")")
                    if (c.size > 1) sb.append(" · ${c.size} plays since ${short.format(Date(c.minOf { it.at }))}")
                    sb.append('\n')
                }
            }
            sb.append('\n')
        }
        // totals
        sb.append("MOST PLAYED SONGS\n")
        list.filter { it.kind == 'T' }.groupBy { it.trackId }.entries.sortedByDescending { it.value.size }.take(40).forEach { (id, es) ->
            val all = counts[id].orEmpty()
            val e = es.last()
            sb.append("  ${all.size}×  ${e.title}").append(if (e.artist.isNotBlank()) " – ${e.artist}" else "")
                .append("  (since ${short.format(Date(all.minOf { it.at }))})\n")
        }
        if (albums.isNotEmpty()) {
            sb.append("\nALBUMS HEARD ALL THE WAY THROUGH ★\n")
            albums.groupBy { it.albumKey }.entries.sortedByDescending { it.value.size }.forEach { (k, es) ->
                val all = albumCounts[k].orEmpty()
                val e = es.last()
                sb.append("  ${all.size}×  ${e.album} – ${e.artist}  (since ${short.format(Date(all.minOf { it.at }))})\n")
            }
        }
        // from everything kept, so a month the period cuts through isn't shown short
        val months = byMonth(entries).filter { it.start >= monthStart(from) }
        if (months.isNotEmpty()) {
            sb.append("\nMONTH BY MONTH\n")
            for (m in months) sb.append(monthText(m))
        }
        return sb.toString()
    }
}
