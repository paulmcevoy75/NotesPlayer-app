package com.clickwheel.app.meta

import com.clickwheel.app.model.arr
import com.clickwheel.app.model.objects
import org.json.JSONObject

/**
 * Steps 2 and 4 of the tagging rebuild: finds an album that has no tags online, from its folder's name
 * ("🎧 Wynton Marsalis Black Codes (From the Underground)", "Kurt Rosenwinkel Trio Angels Around") and its songs'
 * file names and lengths, and lines the songs up with the release's tracks. Nothing is applied here: the app shows
 * the best match on one review screen per album, and only writes it if you say so.
 *
 * The scoring is plain arithmetic on plain data so it can be tested without a phone or the internet.
 */
object AlbumLookup {
    data class RelTrack(val disc: Int, val no: Int, val title: String, val ms: Long, val artist: String = "")
    data class Release(
        val id: String, val title: String, val artist: String, val year: String = "",
        val tracks: List<RelTrack> = emptyList(), val groupId: String? = null, val trackCount: Int = tracks.size,
    )
    /** One of the album's files: its current (tidied) name and its length. */
    data class FileIn(val id: Long, val name: String, val ms: Long)
    data class Pick(
        val release: Release, val score: Double, val nameScore: Double, val trackScore: Double, val map: Map<Long, RelTrack>,
        /** Share of the files that fit by name and whose length is the track's, to [SAME_MS]. */
        val exact: Double = 0.0,
    )

    /** Words that only describe the edition: they're left out of the search and of the name comparison. */
    private val editionWords = setOf(
        "mono", "stereo", "expanded", "edition", "deluxe", "remaster", "remastered", "reissue", "bonus", "version",
        "anniversary", "full", "album", "feat", "featuring", "ft", "official", "audio", "hq", "hd",
    )
    private val stopWords = setOf("the", "a", "an", "and", "of", "at", "in", "on", "le", "la", "les", "de")

    fun words(s: String): List<String> = Text.norm(s).split(' ').filter { it.isNotEmpty() && it !in editionWords }

    private val featuring = Regex("(?i)\\s*[(\\[]?\\b(?:feat|ft|featuring)\\b\\.?\\s.*$")
    private val bracket = Regex("\\s*[(\\[]([^()\\[\\]]*)[)\\]]")
    /** A song's bare name: "Wake ft. Fleet Foxes" → "Wake", "Two Bass Hit (Mono Version)" → "Two Bass Hit". */
    fun bare(name: String): String =
        name.replace(featuring, "").replace(bracket) { if (words(it.groupValues[1]).isEmpty()) "" else it.value }.trim().ifEmpty { name }

    /**
     * Who an album is probably by when its songs' artist tags disagree: the one named on at least two songs and a third
     * of them. Only used to search with – you still check the match.
     */
    fun likelyArtist(artists: List<String>): String? =
        artists.filter { val n = Text.norm(it); n.isNotEmpty() && n !in setOf("unknown", "unknown artist", "various artists") }
            .groupBy { Text.norm(it) }.values.maxByOrNull { it.size }
            ?.takeIf { it.size >= 2 && it.size * 3 >= artists.size }?.first()

    private fun core(ws: List<String>) = ws.filter { it !in stopWords }.ifEmpty { ws }

    private fun has(ws: Collection<String>, w: String) = ws.any { it == w || (w.length >= 5 && it.length >= 5 && Text.levRatio(it, w) >= 0.8) }

    /** The folder's name, ready to search for: no emoji, clutter or edition words. */
    fun searchText(folderName: String): String =
        words(NameParser.tidyName(NameParser.stripJunkBrackets(folderName))).filter { it.length > 1 || it.all(Char::isDigit) }.take(10).joinToString(" ")

    /**
     * MusicBrainz searches to try for an album, best first; the later ones are only needed when the earlier ones
     * don't settle it.
     *  1. Every word of the name must be in the release's title or its artist. (Asking for *any* of the words, as before
     *     6.7, drowned "Miles Davis Milestones" in thousands of albums called "Miles Davis".)
     *  2. Two of its songs, on a release with those words. First for a very short name ("Milestones"), which hundreds share.
     *  3. Any of the words, for names with something extra in them.
     * When the artist is known ([by], typed in with Tag This), the album and then its songs are first looked for among
     * that artist's own.
     */
    fun queries(folderName: String, files: List<FileIn>, by: String? = null): List<Pair<String, String>> {
        val w = searchText(folderName)
        if (w.isBlank()) return emptyList()
        // a year is only needed when there's little else ("1989")
        val ws = core(w.split(' ')).distinct().let { l -> l.filterNot { it.matches(Regex("(19|20)\\d\\d")) }.takeIf { it.size >= 3 } ?: l }
        fun every(field: (String) -> String) = ws.joinToString(" AND ") { field(it) }
        val strict = "release" to every { "(release:$it OR artist:$it)" }
        val names = tellingSongs(files, ws).filter { it != w }.map { "recording:(${it.split(' ').joinToString(" AND ")})" }
        val songs = names.map { "recording" to "$it AND " + every { "(release:$it OR artist:$it)" } }
        val loose = "release" to "release:($w) OR artist:($w)"
        val usual = (if (ws.size <= 2) songs + strict else listOf(strict) + songs) + loose
        val who = by?.let { core(words(it)).distinct() }.orEmpty()
        if (who.isEmpty()) return usual
        val artist = who.joinToString(" AND ") { "artist:$it" }
        val title = ws.filter { it !in who }.ifEmpty { ws }
        return listOf("release" to title.joinToString(" AND ") { "release:$it" } + " AND $artist") +
            names.map { "recording" to "$it AND $artist" } + usual
    }

    /** iTunes searches for an album, best first: its name, and its most telling songs with that name. */
    fun itunesQueries(folderName: String, files: List<FileIn>, by: String? = null): List<Pair<String, String>> {
        val w = searchText(folderName)
        if (w.isBlank()) return emptyList()
        val ws = w.split(' ').let { l -> l.filterNot { it.matches(Regex("(19|20)\\d\\d")) }.takeIf { core(it).size >= 3 } ?: l }
        val with = by?.let { words(it) }?.ifEmpty { null } ?: ws
        val songs = tellingSongs(files, core(ws)).map { "song" to (it.split(' ') + with).distinct().joinToString(" ") }
        val album = "album" to ws.joinToString(" ")
        return if (by == null && core(ws).size <= 2) songs.take(1) + album + songs.drop(1) else listOf(album) + songs
    }

    private val editionBracket =
        Regex("(?i)\\s*[(\\[][^()\\[\\]]*\\b(?:remaster(?:ed)?|edition|bonus tracks?|mono|stereo|mastered for|album version|single version)\\b[^()\\[\\]]*[)\\]]")
    private val editionDash = Regex("(?i)\\s+[-–]\\s+(?:single|ep|(?:\\d{4} )?(?:digital )?remaster(?:ed)?(?: \\d{4})?|(?:mono|stereo|single|album) version)$")

    /** Store names without what only describes the edition: "Let It Bleed (Remastered 2019)" → "Let It Bleed". */
    fun withoutEdition(title: String): String =
        title.replace(editionBracket, "").replace(guestBracket, "").replace(editionDash, "").trim().ifEmpty { title.trim() }

    private val guestBracket = Regex("(?i)\\s*[(\\[](?:feat\\.?|ft\\.?|featuring)\\s+([^()\\[\\]]+)[)\\]]")

    /**
     * A store's song name and its artist: a guest moves from the name to the artist ("Wake (feat. Fleet Foxes)" →
     * "Wake" by "Madison Cunningham feat. Fleet Foxes"); several of them (sidemen, mostly) are left out.
     */
    fun splitGuest(title: String, artist: String): Pair<String, String> {
        val guest = guestBracket.find(title)?.groupValues?.get(1)?.trim()
        val name = withoutEdition(title.replace(guestBracket, "")).ifBlank { title }
        val by = if (guest != null && ',' !in guest && '&' !in guest && artist.isNotBlank() && !Text.norm(artist).contains(Text.norm(guest))) "$artist feat. $guest" else artist
        return name to by
    }

    /** "(Live in Cook County Jail/1970)" after every song of an album says nothing about the song: it's left out. */
    fun withoutSharedEnding(tracks: List<RelTrack>): List<RelTrack> {
        val end = Regex("\\s*[(\\[][^()\\[\\]]*[)\\]]$")
        val (shared, n) = tracks.mapNotNull { end.find(it.title)?.value }.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return tracks
        if (n < 3 || n * 10 < tracks.size * 8) return tracks
        return tracks.map { t -> if (t.title.endsWith(shared)) t.copy(title = t.title.removeSuffix(shared).trim().ifEmpty { t.title }) else t }
    }

    /**
     * Surely this album: the name fits and at least 80% of the songs are on it by name – or, whatever the folder is
     * called, nearly every song (four or more) fits by name and to the second.
     */
    fun sure(p: Pick, files: Int): Boolean =
        (p.nameScore >= 0.7 && p.trackScore >= 0.7 && p.map.size * 10 >= files * 8) || sameRecordings(p, files)

    private fun sameRecordings(p: Pick, files: Int) = files >= 4 && p.exact >= 0.9

    /** How far two lengths of the same recording may be apart: YouTube copies keep them nearly to the second. */
    private const val SAME_MS = 2_500L
    internal fun sameLength(a: Long, b: Long) = a > 0 && b > 0 && kotlin.math.abs(a - b) <= SAME_MS

    /** Is all of a track's title in the file's name ("1. Danza" in "Prokofiev 4 Pieces, Op. 32 1. Danza")? */
    private fun titleIn(fileName: String, title: String): Boolean {
        val f = words(fileName).toSet()
        val t = core(words(bare(title)))
        return t.any { w -> w.any(Char::isLetter) } && t.all { has(f, it) }
    }

    private val movement = Regex("(?i)^(?:\\d{1,2}\\s*[.:)]|[ivx]{1,5}\\s*[.:]|no\\.?\\s*\\d)")
    /** A movement's bare name ("1. Allegro moderato") says less than a file name with the work in it: then that's kept. */
    fun keepWork(fileTitle: String, title: String): String =
        if (movement.containsMatchIn(title.trim()) && titleIn(fileTitle, title) && words(fileTitle).size >= words(title).size + 2) fileTitle else title

    // ---- albums found by their songs alone

    /** A song a search found, and the album it's on. */
    data class Hit(val release: Release, val title: String, val ms: Long)

    /** Searches for up to five songs by their own names, the ones with the rarest words on the album first. */
    fun songQueries(files: List<FileIn>): List<Pair<FileIn, String>> {
        val named = files.filter { it.ms > 0 && informative(it.name) }.map { it to words(bare(it.name)) }.filter { it.second.isNotEmpty() }
        val seen = named.flatMap { it.second.toSet() }.groupingBy { it }.eachCount()
        return named.sortedWith(compareByDescending<Pair<FileIn, List<String>>> { (_, w) -> w.sumOf { 1.0 / seen.getValue(it) } / w.size }
            .thenByDescending { (_, w) -> minOf(w.joinToString(" ").length, 24) })
            .map { (f, w) -> f to w.joinToString(" ") }.distinctBy { it.second }.take(5)
    }

    /**
     * For folders whose name says nothing useful ("Prokofiev Scriabin Piano Works" is Richter – The Master, Vol. 3):
     * looks for the songs themselves and counts on which albums they turn up with exactly the files' lengths.
     */
    suspend fun findBySongs(
        folderName: String, files: List<FileIn>, search: suspend (String) -> List<Hit>, fetchAll: suspend (List<Release>) -> List<Release>,
    ): List<Pick> {
        if (files.size < 3) return emptyList()
        val votes = HashMap<String, Int>()
        val rels = LinkedHashMap<String, Release>()
        for ((f, q) in songQueries(files)) {
            search(q).filter { sameLength(f.ms, it.ms) && titleIn(f.name, it.title) }.map { it.release }.distinctBy { it.id }
                .forEach { votes[it.id] = (votes[it.id] ?: 0) + 1; rels.putIfAbsent(it.id, it) }
            if (votes.values.any { it >= 3 }) break
        }
        val best = rels.values.filter { votes.getValue(it.id) >= 2 }
            .sortedWith(compareByDescending<Release> { votes.getValue(it.id) }.thenByDescending { countScore(files.size, it.trackCount) }).take(5)
        return if (best.isEmpty()) emptyList() else rank(folderName, files, fetchAll(best))
    }

    /** Like [find], for a source that gives several albums' songs in one request ([fetchAll]). */
    suspend fun findBatched(
        folderName: String, files: List<FileIn>, thorough: Boolean, queries: List<Pair<String, String>>,
        search: suspend (kind: String, query: String) -> List<Release>, fetchAll: suspend (List<Release>) -> List<Release>,
    ): List<Pick> {
        val full = ArrayList<Release>()
        val tried = HashSet<String>()
        val found = ArrayList<Release>()
        for ((kind, q) in queries) {
            found += search(kind, q)
            val next = shortlist(folderName, files.size, found.filter { it.id !in tried }, if (thorough) 6 else 4)
            if (next.isEmpty()) continue
            tried += next.map { it.id }
            full += fetchAll(next)
            if (!thorough && rank(folderName, files, full).firstOrNull()?.let { settled(it, files.size) } == true) break
        }
        return rank(folderName, files, full)
    }

    /**
     * [first] (iTunes) and, only when that isn't surely the album, [backup] (MusicBrainz) as well. If the backup doesn't
     * answer, what the first one found is still shown – unless [sureOnly]: then it's tried again another time.
     */
    suspend fun firstThenBackup(
        folderName: String, files: List<FileIn>, thorough: Boolean, sureOnly: Boolean,
        first: suspend () -> List<Pick>, backup: suspend () -> List<Pick>,
    ): List<Pick> {
        var missed: java.io.IOException? = null
        val a = try { first() } catch (e: java.io.IOException) { missed = e; emptyList() }
        if (!thorough && a.firstOrNull()?.let { sure(it, files.size) } == true) return a
        val b = try { backup() } catch (e: java.io.IOException) { if (a.isEmpty() || sureOnly) throw e; return a }
        // nothing found, but one of the two never answered: that's not "not found"
        if (b.isEmpty() && missed != null) throw missed
        return rank(folderName, files, (a + b).map { it.release })
    }

    /** The two songs that say most about which album it is, as search words. */
    private fun tellingSongs(files: List<FileIn>, album: List<String>): List<String> =
        files.filter { informative(it.name) }.map { f -> words(bare(f.name)).filter { it.length > 1 }.joinToString(" ") }
            .filter { it.length >= 3 && it != album.joinToString(" ") }.distinct()
            // a song that repeats the album's name says little about it
            .sortedWith(compareBy<String> { n -> n.split(' ').any { it in album } }.thenByDescending { minOf(it.length, 24) }).take(2)

    /** Good enough to stop searching: the name fits and nearly every song is on it. */
    private fun settled(p: Pick, files: Int) = p.trackScore >= 0.8 && p.map.size * 10 >= files * 9 &&
        (p.nameScore >= 0.7 || sameRecordings(p, files)) && countScore(files, p.release.tracks.size) >= 0.8

    /**
     * Searches step by step and stops as soon as a release clearly is this album, so most albums take two or three
     * requests instead of nine. [thorough] goes through everything, for more matches to choose from.
     */
    suspend fun find(
        folderName: String, files: List<FileIn>, thorough: Boolean = false, by: String? = null,
        search: suspend (kind: String, query: String) -> List<Release>, fetch: suspend (Release) -> Release?,
    ): List<Pick> {
        val full = ArrayList<Release>()
        val tried = HashSet<String>()
        val found = ArrayList<Release>()
        for ((kind, q) in queries(folderName, files, by)) {
            found += search(kind, q)
            for (r in shortlist(folderName, files.size, found.filter { it.id !in tried }, if (thorough) 6 else 3)) {
                tried += r.id
                full += fetch(r) ?: continue
                if (!thorough) rank(folderName, files, full).firstOrNull()?.takeIf { settled(it, files.size) }?.let { return rank(folderName, files, full) }
            }
            if (!thorough && tried.size >= 8) break
        }
        return rank(folderName, files, full)
    }

    /**
     * The songs' places (disc, track) from the best match, when it's surely this album: at least three songs, the
     * name fits, and at least 80% of the songs are on it by name. Null when it isn't sure – order is never guessed.
     */
    fun orderFrom(files: List<FileIn>, picks: List<Pick>): Map<Long, Pair<Int, Int>>? {
        val p = picks.firstOrNull() ?: return null
        if (files.size < 3 || !sure(p, files.size)) return null
        return p.map.mapValues { (_, t) -> t.disc to t.no }
    }

    /** A file name that says what the song is (not "Track 01", "AUD-2021…"). */
    fun informative(name: String): Boolean = !NameParser.isGeneric(name) && Text.norm(name).any { it.isLetter() }

    /**
     * How well a release's artist and title explain the folder's name, 0..1: the title's words must be in the folder
     * name, and the folder name's words should be the artist's or the title's.
     */
    fun nameScore(folderName: String, title: String, artist: String): Double {
        val whole = plainNameScore(folderName, title, artist)
        // "So Near, So Far (Musings for Miles)" is often known by only one of its two names
        val inside = bracket.find(title)?.groupValues?.get(1) ?: return whole
        val parts = listOf(title.replace(bracket, "").trim(), inside).filter { core(words(it)).size >= 2 }
        return maxOf(whole, 0.9 * (parts.maxOfOrNull { plainNameScore(folderName, it, artist) } ?: 0.0))
    }

    private fun plainNameScore(folderName: String, title: String, artist: String): Double {
        val f = core(words(NameParser.tidyName(NameParser.stripJunkBrackets(folderName))))
        val t = core(words(title))
        val a = core(words(artist))
        if (f.isEmpty() || t.isEmpty()) return 0.0
        val tCov = t.count { has(f, it) }.toDouble() / t.size
        val fCov = f.count { has(t, it) || has(a, it) }.toDouble() / f.size
        return 0.55 * tCov + 0.45 * fCov
    }

    private fun countScore(n: Int, m: Int) = if (n == 0 || m == 0) 0.0 else minOf(n, m).toDouble() / maxOf(n, m)

    private fun durScore(a: Long, b: Long) = if (a <= 0 || b <= 0) 0.5 else (1.0 - kotlin.math.abs(a - b) / 15_000.0).coerceIn(0.0, 1.0)

    /**
     * Lines the files up with the release's tracks. Files with real names are matched by name (and length); files
     * named "Track 01" are matched in order, but only when the counts are equal and the lengths agree.
     * Returns the share of files matched well (0..1) and the matches.
     */
    fun match(files: List<FileIn>, rel: Release): Pair<Double, Map<Long, RelTrack>> {
        if (files.isEmpty() || rel.tracks.isEmpty()) return 0.0 to emptyMap()
        val named = files.count { informative(it.name) } * 2 > files.size
        val out = HashMap<Long, RelTrack>()
        var sum = 0.0
        if (named) {
            data class P(val f: FileIn, val t: RelTrack, val s: Double, val c: Double)
            val pairs = ArrayList<P>()
            for (f in files) for (t in rel.tracks) {
                val s = maxOf(Text.similarity(f.name, t.title), 0.97 * Text.similarity(bare(f.name), bare(t.title)),
                    if (sameLength(f.ms, t.ms) && titleIn(f.name, t.title)) 0.95 else 0.0)
                if (s >= 0.6) pairs += P(f, t, s, 0.8 * s + 0.2 * durScore(f.ms, t.ms))
            }
            val usedT = HashSet<RelTrack>()
            for (p in pairs.sortedByDescending { it.c }) {
                if (p.f.id in out || p.t in usedT) continue
                out[p.f.id] = p.t; usedT += p.t; sum += p.c
            }
        } else if (files.size == rel.tracks.size) {
            val ts = rel.tracks.sortedWith(compareBy({ it.disc }, { it.no }))
            val ds = files.zip(ts).map { (f, t) -> durScore(f.ms, t.ms) }
            if (ds.average() >= 0.6) {
                files.zip(ts).forEach { (f, t) -> out[f.id] = t }
                sum = ds.sum()
            }
        }
        return (sum / files.size) to out
    }

    /** Scores the releases against the album; the good ones, best first. */
    fun rank(folderName: String, files: List<FileIn>, rels: List<Release>): List<Pick> {
        val named = files.count { informative(it.name) } * 2 > files.size
        return rels.filter { it.tracks.isNotEmpty() }.map { r ->
            val name = nameScore(folderName, r.title, r.artist)
            val (track, map) = match(files, r)
            val count = countScore(files.size, r.tracks.size)
            val score = if (named) 0.3 * name + 0.5 * track + 0.2 * count else 0.5 * name + 0.3 * track + 0.2 * count
            val exact = if (named) files.count { f -> map[f.id]?.let { sameLength(f.ms, it.ms) } == true }.toDouble() / files.size else 0.0
            Pick(r, score, name, track, map, exact)
        }.filter { p -> p.score >= 0.55 && p.map.isNotEmpty() && (p.nameScore >= 0.5 || (named && p.trackScore >= 0.8)) }
            .sortedByDescending { it.score }
            .distinctBy { Text.norm(it.release.artist) + "|" + Text.norm(it.release.title) + "|" + it.release.tracks.size }
    }

    // ---------------------------------------------------------------- single songs and videos

    data class SongCand(val title: String, val artist: String, val ms: Long)

    private val ytIdBracket = Regex("\\[[A-Za-z0-9_-]{11}]")

    /** A loose song's or video's file name, ready to read: no extension, YouTube id, emoji or clutter. */
    fun songName(fileName: String): String =
        NameParser.tidyName(NameParser.stripJunkBrackets(NameParser.stripExtension(fileName).replace(ytIdBracket, " ").replace('_', ' ')))

    /**
     * How well a recording explains a file name, 0..1. Both its artist and its title must be in the name in full –
     * a song name alone ("Autumn Leaves") never decides who it's by. For songs the length must agree too; live videos
     * run longer, so for videos it doesn't count.
     */
    fun songScore(name: String, ms: Long, video: Boolean, c: SongCand): Double {
        val f = core(words(name))
        val t = core(words(c.title))
        val a = core(words(c.artist))
        if (f.isEmpty() || t.isEmpty() || a.isEmpty()) return 0.0
        if (a.any { !has(f, it) } || t.any { !has(f, it) }) return 0.0
        val fCov = f.count { has(t, it) || has(a, it) }.toDouble() / f.size
        val dur = if (video) 0.5 else durScore(ms, c.ms)
        if (!video && ms > 0 && c.ms > 0 && dur == 0.0) return 0.0
        return 0.5 + 0.3 * fCov + 0.2 * dur
    }

    fun bestSong(name: String, ms: Long, video: Boolean, cands: List<SongCand>): SongCand? =
        cands.map { it to songScore(name, ms, video, it) }.filter { it.second >= 0.65 }
            .maxWithOrNull(compareBy({ it.second }, { -kotlin.math.abs(Text.norm(it.first.title).length - Text.norm(name).length) }))?.first

    /**
     * A song whose name doesn't say who it's by: only when the whole name is a song's title, the length is the same to
     * the second, and nobody else has a recording like that.
     */
    fun songByLength(name: String, ms: Long, cands: List<SongCand>): SongCand? {
        val f = core(words(name))
        val fit = cands.filter { c -> kotlin.math.abs(c.ms - ms) <= 1_500 && ms > 0 && titleIn(name, c.title) &&
            f.all { it in words(c.title) || it in words(c.artist) } }
        return fit.firstOrNull()?.takeIf { fit.map { c -> Text.norm(c.artist) }.distinct().size == 1 }
    }

    /** "Kurt Rosenwinkel Trio live at Jazzbaltica": an artist (two words or more) whose whole name starts the file name. */
    fun artistAtStart(name: String, artists: List<String>): String? {
        val n = Text.norm(name)
        return artists.filter { a -> val k = Text.norm(a); k.split(' ').size >= 2 && n.startsWith("$k ") }.maxByOrNull { Text.norm(it).length }
    }

    /** The file name without the artist in front: "Kurt Rosenwinkel Trio - Live at Jazzbaltica" → "Live at Jazzbaltica". */
    fun withoutArtist(name: String, artist: String): String {
        val aw = Text.norm(artist).split(' ').filter { it.isNotEmpty() }.toMutableList()
        val parts = name.trim().split(Regex("\\s+")).toMutableList()
        while (parts.isNotEmpty() && aw.isNotEmpty()) {
            val pw = Text.norm(parts[0]).split(' ').filter { it.isNotEmpty() }
            if (pw.isEmpty()) { parts.removeAt(0); continue }
            if (aw.size >= pw.size && aw.subList(0, pw.size) == pw) { repeat(pw.size) { aw.removeAt(0) }; parts.removeAt(0) } else break
        }
        if (aw.isNotEmpty()) return name.trim()
        return parts.joinToString(" ").trim().trimStart('-', '–', '—', ':', '|', ' ').trim().ifBlank { name.trim() }
    }

    /** Which search results are worth fetching the tracklist of: the names that fit best, with a sensible track count. */
    fun shortlist(folderName: String, fileCount: Int, found: List<Release>, max: Int = 6): List<Release> =
        found.distinctBy { it.id }
            .map { it to (0.7 * nameScore(folderName, it.title, it.artist) + 0.3 * countScore(fileCount, it.trackCount)) }
            .sortedByDescending { it.second }
            .distinctBy { (r, _) -> (r.groupId ?: r.id) + "|" + r.trackCount }
            .take(max).map { it.first }
}

/** Reads MusicBrainz's answers into [AlbumLookup]'s plain data (Android only: org.json). */
object MbParse {
    private fun credit(o: JSONObject?): String = o?.optJSONArray("artist-credit")?.let { MusicBrainz.credit(it) }.orEmpty()

    fun release(o: JSONObject, fallbackArtist: String = ""): AlbumLookup.Release {
        val tracks = ArrayList<AlbumLookup.RelTrack>()
        o.arr("media")?.objects()?.forEachIndexed { i, m ->
            val disc = m.optInt("position", i + 1)
            m.arr("tracks")?.objects()?.forEachIndexed { j, t ->
                val rec = t.optJSONObject("recording")
                val no = t.optString("number").toIntOrNull() ?: t.optInt("position", j + 1)
                val title = t.optString("title").ifBlank { rec?.optString("title").orEmpty() }
                val ms = t.optLong("length", 0L).takeIf { it > 0 } ?: rec?.optLong("length", 0L) ?: 0L
                tracks += AlbumLookup.RelTrack(disc, no, title, ms, credit(t).ifBlank { credit(rec) })
            }
        }
        val count = o.optInt("track-count", 0).takeIf { it > 0 }
            ?: o.arr("media")?.objects()?.sumOf { it.optInt("track-count", 0) }?.takeIf { it > 0 } ?: tracks.size
        return AlbumLookup.Release(
            o.optString("id"), o.optString("title"), credit(o).ifBlank { fallbackArtist }, o.optString("date").take(4),
            tracks, o.optJSONObject("release-group")?.optString("id")?.ifBlank { null }, count,
        )
    }

    fun song(o: JSONObject) = AlbumLookup.SongCand(o.optString("title"), credit(o), o.optLong("length", 0L))

    /** The releases a recording search found, each with the recording's artist when the release has none. */
    fun releasesOfRecordings(recs: List<JSONObject>): List<AlbumLookup.Release> =
        recs.flatMap { r -> val a = credit(r); r.arr("releases")?.objects().orEmpty().map { release(it, a) } }
}
