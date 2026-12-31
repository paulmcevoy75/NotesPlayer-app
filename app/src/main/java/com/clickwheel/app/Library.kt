package com.clickwheel.app

import com.clickwheel.app.meta.DjangoBooklet
import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import com.clickwheel.app.model.Track
import com.clickwheel.app.model.TrackInfo

/** A file plus what the library shows it as. */
class DTrack(
    val t: Track,
    /** Details from an online match you accepted. (None yet: lookups come back in a later step.) */
    val info: TrackInfo?,
    val album: String,
    val albumArtist: String,
    val artist: String,
    val albumKey: String,
    /** The song's name when the file has no usable title tag: its file name, tidied. */
    val shownTitle: String? = null,
    /** Track position read from the file name ("03 - Song.mp3"), when there's no track-number tag. */
    val order: Int? = null,
    /** A title the user typed in; beats everything else. */
    val titleOverride: String? = null,
    /** Disc number from a "CD 2" / "Disc 2" folder, when there's no disc tag. */
    val folderDisc: Int? = null,
    /** Why the song has this title and position, in plain words (for Why Here?). */
    val why: String = "",
    /** False for files whose tags the old engine wrote: their title and numbers aren't used until restored. */
    val tagsUsable: Boolean = true,
    /** Its place in the album when that had to be worked out from the whole album (see Library.places); beats disc and track number. */
    val place: Int? = null,
) {
    val title get() = titleOverride ?: info?.title ?: shownTitle ?: t.title.takeIf { tagsUsable && it.isNotBlank() } ?: NameParser.stripExtension(t.fileName)
    val trackNo get() = info?.trackNumber ?: if (tagsUsable) t.trackNo else 0
    val disc get() = info?.discNumber ?: t.discNo.takeIf { it > 0 && tagsUsable } ?: folderDisc ?: 0
}

class AlbumEntry(
    val key: String,
    val title: String,
    val artist: String,
    val year: String,
    val tracks: List<DTrack>,
    val releaseId: String?,
    val folder: String,
    /** Why the album has this name and is under this artist, in plain words (for Why Here?). */
    val why: String = "",
)

class FolderEntry(val folder: String, val label: String, val tracks: List<DTrack>)

class LibraryIndex(
    val songs: List<DTrack>,
    val albums: List<AlbumEntry>,
    val artists: List<String>,
    val folders: List<FolderEntry>,
    val byId: Map<Long, DTrack>,
    /** artist -> (collaborator -> songs they share) */
    val with: Map<String, Map<String, List<DTrack>>> = emptyMap(),
) {
    val byFolder: Map<String, FolderEntry> = folders.associateBy { it.folder }
    val albumByKey: Map<String, AlbumEntry> = albums.associateBy { it.key }

    /** An artist's albums, including their groups' ("Adam Rogers" also gets "Adam Rogers Quintet"). */
    fun albumsOf(artist: String): List<AlbumEntry> = albums.filter { Text.norm(Library.artistShelf(it.artist)) == Text.norm(artist) }

    /** The artist's own albums plus any song credited to them elsewhere. */
    fun songsOf(artist: String): List<DTrack> {
        val own = albumsOf(artist).flatMap { it.tracks }
        val ownIds = own.map { it.t.id }.toSet()
        val elsewhere = songs.filter {
            it.t.id !in ownIds && (Text.norm(Library.artistShelf(it.artist)) == Text.norm(artist) || Library.creditIncludes(it.artist, artist))
        }
        return own + elsewhere
    }

    /** Why a song is filed where it is: one line per decision. */
    fun why(id: Long): List<String> {
        val d = byId[id] ?: return emptyList()
        val al = albumByKey[d.albumKey]
        return listOfNotNull(al?.why?.takeIf { it.isNotBlank() }, d.why.takeIf { it.isNotBlank() })
            .flatMap { it.split('\n') }
    }

    companion object {
        val EMPTY = LibraryIndex(emptyList(), emptyList(), emptyList(), emptyList(), emptyMap())
    }
}

/**
 * Builds the library from the files' own tags and the folders they're in. Nothing is guessed from the internet
 * and nothing is listened to. The rules, in full:
 *
 *  1. **One folder is one album.** Songs never leave their folder. A folder that's only "CD 1" / "Disc 2" counts as
 *     part of the folder above it. If *every* file in a folder has its own album tag, the tags decide (a folder can
 *     then hold several albums).
 *  2. **The album's name**: what you typed › the files' album tag › the folder's name.
 *  3. **The album's artist**: what you typed › album-artist tag › artist tags (the one most songs share) ›
 *     "Artist - Song" file names › the folder above (Artist / Album / songs) › a folder named "Artist - Album" ›
 *     Unknown Artist.
 *  4. **Song order is never invented**: disc, then track-number tag, then a number at the start of the file name,
 *     then the file names in order.
 *     A song you typed an artist for leaves an Unknown Artist album and goes under that artist.
 *  5. **Catch-all folders** (Music, Download…): each loose song goes under its own artist, as Singles unless it has
 *     an album tag.
 *  6. **Your own recordings** are My Recordings / Voice Memos.
 *
 * Every decision is kept in plain words (AlbumEntry.why, DTrack.why) so the app can say why a song is where it is.
 */
object Library {
    private val splitter = Regex(
        "(?i)\\s*(?:,|;|&|\\+|/|\\s+and\\s+|\\s+with\\s+|\\s+avec\\s+|\\s+con\\s+|\\s+feat\\.?\\s+|\\s+featuring\\s+|\\s+ft\\.?\\s+|\\s+x\\s+|\\s+et\\s+|\\s+und\\s+)\\s*"
    )

    /** "Django Reinhardt & Stéphane Grappelli feat. X" -> [Django Reinhardt, Stéphane Grappelli, X] */
    fun splitCredit(s: String): List<String> = s.split(splitter).map { it.trim() }.filter { it.isNotBlank() }

    /**
     * The person most credits share: "Django Reinhardt", "Django Reinhardt & Stéphane Grappelli",
     * "Django Reinhardt avec Stéphane Grappelli"… → Django Reinhardt. Needs at least two songs and 60% of them.
     */
    fun leader(credits: List<String>): String? {
        val cs = credits.filter { it.isNotBlank() }
        if (cs.size < 2) return null
        val count = HashMap<String, Int>()
        val spelled = HashMap<String, String>()
        for (c in cs) {
            for (p in splitCredit(c).map { artistShelf(it) }.distinctBy { Text.norm(it) }) {
                val k = Text.norm(p)
                if (k.isBlank() || isVarious(p) || k == "unknown artist") continue
                count[k] = (count[k] ?: 0) + 1
                spelled.putIfAbsent(k, p)
            }
        }
        val (k, n) = count.maxByOrNull { it.value } ?: return null
        return spelled[k]?.takeIf { n >= 2 && n * 10 >= cs.size * 6 }
    }

    private val variousNames = setOf(
        "various artists", "various", "va", "v a", "various artist", "various performers", "varios artistas", "varios",
        "artistes divers", "artistes variés", "artistes varies", "divers", "verschiedene interpreten", "verschiedene", "artisti vari", "vari",
    )

    /** "Various Artists" however it's written ("VA", "Various", "Varios Artistas"…): the album is a compilation. */
    fun isVarious(name: String?): Boolean = Text.norm(name) in variousNames

    fun creditIncludes(credit: String, artist: String): Boolean =
        Text.norm(credit) != Text.norm(artist) && splitCredit(credit).any { Text.similarity(it, artist) >= 0.9 }

    /** "…Django - 2 - …" before "…Django - 10 - …": numbers inside names compare as numbers. */
    val natural: Comparator<String> = Comparator { a, b ->
        val re = Regex("\\d+|\\D+")
        val xa = re.findAll(a.lowercase()).map { it.value }.toList()
        val xb = re.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(xa.size, xb.size)) {
            val p = xa[i]; val q = xb[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 } ?: p.trimStart('0').compareTo(q.trimStart('0'))
            } else p.compareTo(q)
            if (c != 0) return@Comparator c
        }
        xa.size.compareTo(xb.size)
    }

    /** Disc, then track number (tag, else from the file name), then file name. Never invented. */
    val trackOrder = compareBy<DTrack>(
        { if (it.place != null) 1 else it.disc.takeIf { d -> d > 0 } ?: 1 },
        { it.place ?: it.trackNo.takeIf { n -> n > 0 } ?: it.order ?: 9999 },
    ).thenComparing({ it.t.fileName }, natural)

    // ---------------------------------------------------------------- artist shelves (unchanged from before)

    private val groupSuffix = Regex(
        "(?i)\\s*(?:,\\s*)?(?:(?:and|&|with|et|y|und)\\s+(?:his|her|their|the|son|sa|seu)\\s+.+|" +
            "(?:new\\s+)?(?:quintet|quartet|trio|sextet|septet|octet|nonet|tentet|duo|orchestra|ensemble|big band|band|group|combo|" +
            "all[- ]?stars|project|collective|quintette|quartette|orchestre|orquesta|orchester))$"
    )
    private val notAPerson = setOf(
        "modern", "jazz", "string", "strings", "chamber", "symphony", "symphonic", "philharmonic", "brass", "hot", "swing",
        "big", "new", "art", "piano", "guitar", "blues", "club", "radio", "city", "london", "paris", "new york", "dance",
        "dixieland", "gypsy", "latin", "free", "electric", "acoustic", "classic", "experience", "royal", "national", "festival",
    )

    /**
     * Which artist's shelf an album goes on: a leader's groups go under the leader
     * ("Adam Rogers Quintet", "Duke Ellington and His Orchestra" -> "Adam Rogers", "Duke Ellington"),
     * but only when what's left looks like a person's name ("Modern Jazz Quartet" stays as it is).
     */
    fun artistShelf(artist: String): String {
        Regex("(?i)^(.+?)\\s+(?:with|feat\\.?|featuring|ft\\.?)\\s+\\S.*$").find(artist.trim())?.let { m ->
            val lead = m.groupValues[1].trim()
            val ws = lead.split(Regex("\\s+"))
            if (ws.size in 1..4 && ws.none { w -> w.any { it.isDigit() } } && lead.length >= 3) return artistShelf(lead)
        }
        Regex("(?i)^(.+?)\\s+(?:&|and|with|y|et|und)\\s+(?:the\\s+)?\\S.*\\b(quintet|quartet|trio|sextet|septet|octet|nonet|tentet|orchestra|ensemble|big band|band|group|combo|all[- ]?stars|collective|quintette|quartette|orchestre|orquesta)$")
            .find(artist.trim())?.let { m ->
                val lead = m.groupValues[1].trim()
                val ws = lead.split(Regex("\\s+"))
                if (ws.size in 2..3 && ws.all { it.firstOrNull()?.isUpperCase() == true && it.none { c -> c.isDigit() } } &&
                    ws.none { Text.norm(it) in notAPerson } && Text.norm(ws.first()) != "the") return lead
            }
        val base = artist.replace(groupSuffix, "").trim().trimEnd(',', '&', '-').trim()
        if (base == artist.trim() || base.isBlank()) return artist
        val words = base.split(Regex("\\s+"))
        if (words.size !in 2..3) return artist
        if (words.any { Text.norm(it) in notAPerson || it.firstOrNull()?.isUpperCase() != true }) return artist
        if (Text.norm(words.first()) == "the") return artist
        return base
    }

    /**
     * The same group however it's written: articles and little words dropped, French/English spellings joined.
     * "le Quintette du Hot Club de France" == "The Quintet of the Hot Club of France".
     */
    fun groupKey(name: String): String = Text.norm(name)
        .replace(Regex("\\bquintette\\b"), "quintet").replace(Regex("\\bquartette\\b"), "quartet")
        .replace(Regex("\\borchestre\\b"), "orchestra")
        .split(' ').filter { it.isNotBlank() && it !in setOf("le", "la", "les", "l", "the", "du", "de", "des", "of", "d", "his", "her", "son", "sa", "and", "et") }
        .joinToString(" ")

    fun folderLabel(f: String): String {
        val parts = f.trimEnd('/').split('/').filter { it.isNotBlank() }
        return parts.takeLast(2).joinToString(" › ").ifBlank { "Music" }
    }

    // ---------------------------------------------------------------- numbered sets (used by the Django booklet)

    private fun lastSeg(folder: String) = folder.trimEnd('/').substringAfterLast('/')
    private fun parentOf(folder: String) = folder.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

    private val seriesNumber = Regex("(?i)[\\s\\-_.,#]*(?:cd|disc|disk|vol(?:ume)?\\.?|part|no\\.?)?\\s*(?<!\\d)(\\d{1,3})\\s*$")
    private val seriesNumberMid = Regex("(?i)^(.*?\\S)\\s*[-–—_]\\s*(?:cd|disc|disk|vol(?:ume)?\\.?|part|no\\.?)?\\s*(\\d{1,3})\\s*[-–—_:.]\\s*(\\S.*)$")

    private fun splitNumber(seg: String): Pair<String, Int>? {
        seriesNumberMid.find(seg)?.let { m -> return Text.norm(m.groupValues[1]) to m.groupValues[2].toInt() }
        seriesNumber.find(seg)?.let { m -> return Text.norm(seg.substring(0, m.range.first)) to m.groupValues[1].toInt() }
        return null
    }

    /**
     * Is this folder one of a numbered series ("01", "02"… or "The Genius of Django 01", "… 02")? Only when at least
     * two sibling folders share the name apart from the number. Returns (series name, number).
     */
    fun series(folder: String, allFolders: Collection<String>): Pair<String, Int>? {
        val seg = lastSeg(folder)
        val (base, n) = splitNumber(seg) ?: return null
        val parent = folder.trimEnd('/').substringBeforeLast('/', "")
        val siblings = allFolders.filter { it.trimEnd('/').substringBeforeLast('/', "") == parent }
            .mapNotNull { splitNumber(lastSeg(it)) }.filter { it.first == base }
        if (siblings.size < 2) return null
        val name = if (base.isBlank()) NameParser.cleanSegment(parent.substringAfterLast('/')) else base
        return name.takeIf { it.isNotBlank() }?.let { it to n }
    }

    /** One folder of a numbered set: "The Genius of Django - 18 - Nuages 1946" is [name], number 18, [rest] "Nuages 1946". */
    private class SetPart(val base: String, val name: String, val n: Int, val rest: String)

    /** The folders that belong to a numbered set (at least two next to each other with the same name but the number). */
    private fun setParts(dirs: Collection<String>): Map<String, SetPart> {
        val found = dirs.mapNotNull { dir ->
            val seg = lastSeg(dir)
            val mid = seriesNumberMid.find(seg)
            val part = if (mid != null) SetPart(Text.norm(mid.groupValues[1]), mid.groupValues[1].trim(), mid.groupValues[2].toInt(), mid.groupValues[3].replace('_', ' ').trim())
            else seriesNumber.find(seg)?.let { m -> seg.substring(0, m.range.first).let { b -> SetPart(Text.norm(b), b.trim(), m.groupValues[1].toInt(), "") } }
            part?.takeIf { it.base.isNotBlank() }?.let { dir to it }
        }
        return found.groupBy { (dir, p) -> parentOf(dir) + "|" + p.base }.values
            .filter { g -> g.map { it.second.n }.distinct().size >= 2 }.flatten().toMap()
    }

    /**
     * The set's artist: someone on at least a quarter of the discs who's in the set's own name ("The Genius of Django":
     * Django Reinhardt, though eight discs say "D Reinhardt/S.Grappelli"), else whoever most discs or songs name.
     */
    private fun setLeader(credits: List<String>, songCredits: List<String>, setName: String): String? {
        val words = Text.norm(setName).split(' ').filter { it.length >= 4 }.toSet()
        val inName = credits.flatMap { c -> splitCredit(c).map { artistShelf(it) }.distinctBy { Text.norm(it) } }
            .filter { a -> !isVarious(a) && a.contains(' ') && Text.norm(a).split(' ').any { it in words } }
            .groupBy { Text.norm(it) }.values.maxByOrNull { it.size }?.takeIf { it.size >= 2 && it.size * 4 >= credits.size }
        return inName?.first() ?: leader(credits) ?: leader(songCredits)
    }

    /**
     * Numbers in the file names once the part every file starts with is gone:
     * "The Genius of Django - 18 - 03 Nuages" -> 3. Null unless every file has one and they're all different.
     */
    internal fun namePlaces(fileNames: List<String>): List<Int>? {
        if (fileNames.size < 2) return null
        val names = fileNames.map { NameParser.stripExtension(it).trim() }
        val same = names.reduce { a, b -> a.commonPrefixWith(b, ignoreCase = true) }.trimEnd { it.isDigit() }.length
        val nums = names.map { Regex("^(\\d{1,3})(?=[\\s.)\\-_]|$)").find(it.drop(same))?.groupValues?.get(1)?.toInt() ?: return null }
        return nums.takeIf { it.distinct().size == it.size }
    }

    /**
     * Where each song goes when disc and track numbers alone would shuffle the album. Null when they're fine.
     *  - some songs have a disc number and others don't: the track numbers alone decide, if no two are the same;
     *  - track numbers are missing or repeat, but the file names are all numbered: those decide.
     */
    private fun places(group: List<Track>, no: (Track) -> Int, disc: (Track) -> Int): Pair<Map<Long, Int>, String>? {
        val numbered = group.all { no(it) > 0 }
        val someDiscs = group.any { disc(it) > 0 } && group.any { disc(it) <= 0 }
        if (numbered && !someDiscs && group.distinctBy { disc(it) to no(it) }.size == group.size) return null
        if (numbered && group.distinctBy { no(it) }.size == group.size) return group.associate { it.id to no(it) } to "track number; the disc number is left out because only some songs have one"
        val byName = namePlaces(group.map { it.fileName }) ?: return null
        return group.mapIndexed { i, t -> t.id to byName[i] }.toMap() to "number in the file name; the track numbers are missing or repeat"
    }

    private const val LISTED = "the album's online track list"

    /** The online track list's order, once it's known for most of the album; songs it doesn't have go at the end. */
    private fun listedPlaces(group: List<Track>, order: Map<Long, Pair<Int, Int>>): Pair<Map<Long, Int>, String>? {
        val known = group.filter { it.id in order }
        if (known.size * 2 <= group.size || known.map { order[it.id] }.distinct().size < known.size) return null
        val rest = group.filter { it.id !in order }.sortedWith(compareBy(natural) { it.fileName })
        return (known.associate { t -> t.id to order[t.id]!!.let { (d, n) -> d * 1000 + n } } +
            rest.mapIndexed { i, t -> t.id to 1_000_000 + i }) to LISTED
    }

    /** Does nothing say this album's order – not every song has a number of its own? (Then it's sorted by file name.) */
    fun orderUnknown(al: AlbumEntry): Boolean {
        if (al.key.contains("|by:") || al.tracks.size < 3 || al.artist in setOf("Voice Memos", "My Recordings")) return false
        if (al.tracks.all { it.place != null }) return false
        fun no(d: DTrack) = d.trackNo.takeIf { it > 0 } ?: d.order ?: 0
        return al.tracks.any { no(it) == 0 } || al.tracks.distinctBy { it.disc to no(it) }.size < al.tracks.size
    }

    // ---------------------------------------------------------------- reading tags and names

    private val junkNames = setOf("", "unknown", "<unknown>", "unknown artist", "unknown album", "untitled", "none", "null", "artist", "album")
    /**
     * YouTube downloads carry the uploader's name as their artist: "Sonny Rollins Quartet with John Coltrane - Tenor
     * Madness.mp4" by "60otaku4". When the file is named "Artist - Song" and the tag is nowhere in that name, the name counts.
     */
    private fun uploader(t: Track): Boolean {
        if (!t.mime.startsWith("video")) return false
        val (who, song) = dashedName(NameParser.stripExtension(t.fileName)) ?: return false
        val tag = Text.norm(t.artist).replace(" ", "")
        return tag.isNotEmpty() && !Text.norm("$who $song").replace(" ", "").contains(tag) && Text.similarity(t.artist, who) < 0.8
    }

    private fun usable(s: String?) = s != null && Text.norm(s) !in junkNames && !s.trim().startsWith("<")

    /** A folder that's only "CD 2", "Disc 1", "Disk 03": part of the album in the folder above. */
    private val discFolder = Regex("(?i)^\\s*(?:cd|disc|disk)\\s*[-_.#]?\\s*(\\d{1,2})\\s*$")

    /** Folders that hold music but aren't an album or an artist. */
    private val catchAllExtra = Regex("(?i)^(?:youtube|downloads?|new folder|unsorted|misc|singles|mp3s?|my music|music|songs|audio|media|tracks|sdcard|emulated|0)$")
    private fun catchAll(seg: String) = seg.isBlank() || catchAllExtra.matches(seg.trim()) || NameParser.folderSegments(seg).isEmpty()

    /** "Tame Impala - Borderline (Official Audio)" -> ("Tame Impala", "Borderline (Official Audio)"). */
    fun dashedName(name: String): Pair<String, String>? {
        val s = NameParser.tidyName(name.replace('_', ' ')).replace(Regex("^\\d{1,3}\\s*[.)\\-–_]?\\s+(?=\\S)"), "")
        val m = Regex("^(.+?)\\s+[-–—]\\s+(.+)$").find(s) ?: return null
        val left = m.groupValues[1].trim(); val right = m.groupValues[2].trim()
        if (left.split(Regex("\\s+")).size !in 1..6 || left.none { it.isLetter() } || right.isBlank()) return null
        return left to right
    }

    /** Leading track number in a file name: "03 Song", "3. Song", "03 - Song", "1-03 Song" (disc 1, track 3). */
    private fun nameNumber(fileName: String): Pair<Int?, Int>? {
        val s = NameParser.stripExtension(fileName).trim()
        Regex("^(\\d)[-.](\\d{2})(?=\\D|$)").find(s)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        Regex("^(\\d{1,3})(?=[\\s.)\\-_]|$)").find(s)?.let { m -> m.groupValues[1].toInt().takeIf { it in 1..199 }?.let { return null to it } }
        return null
    }

    /** A file name made presentable: no extension, no track number, no "Artist - " in front, no YouTube clutter. */
    fun tidyTitle(fileName: String, artist: String?, numbered: Boolean = true): String {
        var s = NameParser.stripJunkBrackets(NameParser.tidyName(NameParser.stripExtension(fileName).replace('_', ' ')))
        // a leading number is a track number only when the album's file names are numbered ("7 Steps to Heaven" keeps its 7)
        if (numbered) {
            s = s.replace(Regex("^\\d[-.]\\d{2}\\s*[.)\\-–]?\\s*(?=\\S)"), "")
            s = s.replace(Regex("^\\d{1,3}\\s*[.)\\-–]?\\s+(?=\\S)"), "").replace(Regex("^\\d{1,3}\\s*[.)\\-–]\\s*(?=\\S)"), "")
        }
        if (artist != null) dashedName(s)?.let { (l, r) -> if (Text.similarity(l, artist) >= 0.85) s = r }
        return s.trim().ifBlank { NameParser.stripExtension(fileName) }
    }

    private fun <T> majority(xs: List<T>, of: Int): T? =
        xs.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value * 2 > of || (of <= 2 && it.value * 2 >= of) }?.key

    /** The value most of [xs] share (case and accents ignored), spelled the way it's spelled most. */
    private fun mostShare(xs: List<String>, of: Int): String? {
        val k = majority(xs.map { Text.norm(it) }.filter { it.isNotBlank() }, of) ?: return null
        return xs.filter { Text.norm(it) == k }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
    }

    // ---------------------------------------------------------------- building the library

    /**
     * @param untrusted files whose tags NotesPlayer itself wrote in the past: they're ignored until the originals
     *   are put back.
     * @param renames album names you typed, by album key.
     * @param edits song titles / artists you typed, by track id.
     * @param albumArtists album artists you typed in the tag editor, by track id.
     * @param order where songs go on their album (disc, track) by its online track list, by track id.
     */
    fun build(
        all: List<Track>,
        hidden: Set<String>,
        untrusted: (Track) -> Boolean = { false },
        renames: Map<String, String> = emptyMap(),
        edits: Map<Long, Pair<String?, String?>> = emptyMap(),
        albumArtists: Map<Long, String> = emptyMap(),
        order: Map<Long, Pair<Int, Int>> = emptyMap(),
    ): LibraryIndex {
        val visible = all.filter { t -> hidden.none { h -> t.folder.startsWith(h) } }

        // A "CD 2" folder belongs to the album folder above it.
        fun albumDir(f: String): Pair<String, Int?> {
            val seg = lastSeg(f)
            val disc = discFolder.find(seg)?.groupValues?.get(1)?.toInt()
            return if (disc != null && parentOf(f).isNotEmpty()) parentOf(f) to disc else f to null
        }

        val albums = ArrayList<AlbumEntry>()
        val dtracks = ArrayList<DTrack>()

        val byDir = visible.groupBy { albumDir(it.folder).first }
        val parts = setParts(byDir.keys)

        for ((dir, ts) in byDir) {
            val part = parts[dir]
            val seg = lastSeg(dir)
            val folderName = NameParser.cleanSegment(seg).ifBlank { seg }
            val parentSeg = lastSeg(parentOf(dir))
            val folderDisc = ts.associate { it.id to albumDir(it.folder).second }
            fun ok(t: Track) = !untrusted(t)
            fun tagArtist(t: Track) = t.artist.takeIf { ok(t) && usable(it) && !uploader(t) }?.trim()
            fun tagAlbumArtist(t: Track) = t.albumArtist.takeIf { ok(t) && usable(it) }?.trim()
            // Android calls an untagged file's album after its folder: that's not a tag
            fun tagAlbum(t: Track) = t.album.takeIf { ok(t) && usable(it) && Text.norm(it) != Text.norm(lastSeg(t.folder)) }?.trim()
            fun tagTitle(t: Track) = t.title.takeIf { ok(t) && usable(it) && Text.norm(it) != Text.norm(NameParser.stripExtension(t.fileName)) }?.trim()
            fun typedArtist(t: Track) = edits[t.id]?.second?.takeIf { it.isNotBlank() }

            val recordings = when {
                dir.contains("NotesPlayer Recordings/Voice Memos", ignoreCase = true) -> "Voice Memos"
                dir.contains("NotesPlayer Recordings", ignoreCase = true) -> "My Recordings"
                else -> null
            }

            // ---- which songs make one album
            val groups: Map<String, List<Track>> = when {
                recordings != null -> mapOf("$dir|album" to ts)
                catchAll(seg) -> ts.groupBy { t ->
                    val who = typedArtist(t) ?: tagArtist(t) ?: dashedName(NameParser.stripExtension(t.fileName))?.first ?: "Unknown Artist"
                    "$dir|by:${Text.norm(artistShelf(who))}|${Text.norm(tagAlbum(t) ?: "singles")}"
                }
                // a disc of a numbered set is one album, even when a few of its songs carry another album tag
                part != null && ts.all { tagAlbum(it) != null } ->
                    mapOf("$dir|album:" + ts.groupingBy { Text.norm(tagAlbum(it)) }.eachCount().maxByOrNull { it.value }!!.key to ts)
                ts.all { tagAlbum(it) != null } -> ts.groupBy { "$dir|album:" + Text.norm(tagAlbum(it)) }
                else -> mapOf("$dir|album" to ts)
            }

            val queue = ArrayDeque(groups.entries.map { it.key to it.value })
            while (queue.isNotEmpty()) {
                val (key, group) = queue.removeFirst()
                val n = group.size
                val why = ArrayList<String>()
                // ---- the album's name
                var title: String
                when {
                    renames[key] != null -> { title = renames[key]!!; why += "Album name: you typed it" }
                    recordings != null -> { title = folderName; why += "Album name: the folder's name (your recordings)" }
                    key.contains("|by:") -> {
                        val tagged = mostShare(group.mapNotNull { tagAlbum(it) }, n)
                        title = tagged ?: "Singles"
                        why += if (tagged != null) "Album name: the file's album tag" else "Album: Singles (a loose song in “$seg”, no album tag)"
                    }
                    else -> {
                        val tagged = mostShare(group.mapNotNull { tagAlbum(it) }, n)
                        title = tagged ?: folderName
                        why += if (tagged != null) "Album name: the files' album tag" else "Album name: the folder's name"
                    }
                }

                // a set's disc called only "The Genius of Django 18": the folder knows what the disc is called
                if (part != null && part.rest.isNotBlank() && renames[key] == null && recordings == null) {
                    val plain = Text.norm(title.replace(seriesNumber, ""))
                    val onlySet = title == folderName || (Text.similarity(plain, part.base) >= 0.9 || Text.similarity(Text.norm(title), part.base) >= 0.9)
                    if (onlySet && (title == folderName || !Text.norm(title).contains(Text.norm(part.rest)))) {
                        val printed = if (part.base.endsWith("genius of django")) DjangoBooklet.DISC_TITLES[part.n] else null
                        title = "${part.name} ${part.n} – ${printed ?: part.rest}"
                        why[why.lastIndex] = why.last() + ", with the disc's title from ${if (printed != null) "the box set's booklet" else "the folder's name"}"
                    }
                }

                // ---- the album's artist
                val typed = mostShare(group.mapNotNull { t -> albumArtists[t.id]?.takeIf { it.isNotBlank() } ?: typedArtist(t) }, n)
                val aaTag = mostShare(group.mapNotNull { tagAlbumArtist(it) }, n)
                val artistTags = group.mapNotNull { tagArtist(it) }
                val named = mostShare(group.mapNotNull { dashedName(NameParser.stripExtension(it.fileName))?.first }, n)
                // an artist tag that's only the album's (or folder's) name, when the file names say who it really is
                // (downloaders copy the playlist's name into it: "THE SLOW RUSH" by "THE SLOW RUSH")
                fun albumNameAsArtist(a: String) = named != null && Text.norm(a) != Text.norm(named) &&
                    (Text.similarity(a, title) >= 0.85 || Text.similarity(a, folderName) >= 0.85)
                val goodArtistTags = artistTags.filterNot { albumNameAsArtist(it) }
                val sharedArtist = mostShare(goodArtistTags, n)
                val led = if (sharedArtist == null) leader(goodArtistTags) else null
                val compilation = group.count { ok(it) && (it.compilation || isVarious(it.albumArtist)) } * 2 >= n && n >= 2
                val mixed = goodArtistTags.size >= 3 && goodArtistTags.map { Text.norm(artistShelf(it)) }.distinct().size >= 3 &&
                    goodArtistTags.size * 2 >= n
                val parentArtist = parentSeg.takeIf { !catchAll(it) && parentOf(dir).isNotEmpty() }?.let { NameParser.cleanSegment(it) }?.takeIf { it.isNotBlank() }
                val dashedFolder = seg.takeIf { it.contains(" - ") }?.substringBefore(" - ")?.trim()?.takeIf { it.isNotBlank() }

                var artist: String
                when {
                    recordings != null -> { artist = recordings; why += "Artist: $recordings (made with NotesPlayer)" }
                    typed != null -> { artist = typed; why += "Artist: you typed it" }
                    key.contains("|by:") -> {
                        val t = group.first()
                        val tag = tagArtist(t)
                        val fromName = dashedName(NameParser.stripExtension(t.fileName))?.first
                        artist = tag ?: fromName ?: "Unknown Artist"
                        why += when {
                            tag != null -> "Artist: the file's artist tag"
                            fromName != null -> "Artist: the file name (“Artist - Song”)"
                            else -> "Artist: unknown – no tag, and the file name doesn't say"
                        }
                    }
                    // a compilation flag (or "Various Artists" album artist) only counts when the songs really are by
                    // different people: CD rippers and stores often set it on one artist's album (Miles in the Sky)
                    (compilation || (aaTag != null && isVarious(aaTag))) && (sharedArtist ?: led) != null -> {
                        artist = sharedArtist ?: led!!
                        why += "Artist: $artist is on ${if (sharedArtist != null) "the songs" else "most of the songs"} (artist tags), so it isn't a compilation even though the files say so"
                    }
                    compilation || (aaTag != null && isVarious(aaTag)) -> { artist = "Various Artists"; why += "Artist: Various Artists (the files are marked as a compilation)" }
                    aaTag != null -> { artist = aaTag; why += "Artist: the files' album-artist tag" }
                    sharedArtist != null -> { artist = sharedArtist; why += "Artist: the files' artist tag" }
                    led != null -> { artist = led; why += "Artist: $led is on most of the songs (artist tags)" }
                    named != null -> { artist = named; why += "Artist: the file names (“$named - …”)" }
                    parentArtist != null -> { artist = parentArtist; why += "Artist: the folder above (“$parentSeg”)" }
                    dashedFolder != null -> { artist = dashedFolder; why += "Artist: the folder's name (“$seg”)" }
                    // songs that each name someone else don't make a compilation unless the files say so (Miles Smiles
                    // with its composers in the artist tags): the album waits for Find Music Online instead
                    mixed -> { artist = "Unknown Artist"; why += "Artist: unknown – the songs' artist tags all differ, and the files don't say it's a compilation" }
                    else -> { artist = "Unknown Artist"; why += "Artist: unknown – no tags, and neither the file nor folder names say" }
                }
                if (isVarious(artist)) artist = "Various Artists"
                // a folder named "Dijon - Absolutely" by Dijon: the album is "Absolutely"
                if (why.first() == "Album name: the folder's name" && seg.contains(" - ")) {
                    val left = seg.substringBefore(" - ").trim(); val right = NameParser.cleanSegment(seg.substringAfter(" - ")).trim()
                    if (right.isNotBlank() && Text.similarity(left, artist) >= 0.85) { title = right; why[0] = "Album name: the folder's name, after “$left - ”" }
                }
                if (!key.contains("|by:")) mostShare(group.mapNotNull { t -> albumArtists[t.id]?.takeIf { it.isNotBlank() } }, n)?.let {
                    if (it != artist) { artist = it; why[why.lastIndex] = "Artist: you typed it" }
                }

                // songs you named an artist for leave a folder nobody is named for ("Random Music"): each goes under its artist
                if (artist == "Unknown Artist" && !key.contains("|by:") && recordings == null) {
                    val (own, rest) = group.partition { typedArtist(it) != null }
                    if (own.isNotEmpty()) {
                        own.groupBy { t -> "$dir|by:${Text.norm(artistShelf(typedArtist(t)!!))}|${Text.norm(tagAlbum(t) ?: "singles")}" }
                            .forEach { (k, ts) -> queue.addLast(k to ts) }
                        if (rest.isNotEmpty()) queue.addFirst(key to rest)
                        continue
                    }
                }

                // ---- song names and order
                val numbers = group.associate { it.id to nameNumber(it.fileName) }
                // numbers in file names only count when most of the album's files have them ("7 Steps to Heaven" alone isn't track 7)
                val useNumbers = numbers.values.count { it != null } * 2 > n
                val anyTrackTag = group.any { ok(it) && it.trackNo > 0 }
                val inDiscFolders = group.any { folderDisc[it.id] != null } || numbers.values.any { it?.first != null }
                val placed = if (key.contains("|by:") || recordings != null) null else listedPlaces(group, order) ?: if (inDiscFolders) null else places(group,
                    no = { t -> t.trackNo.takeIf { n -> ok(t) && n > 0 } ?: numbers[t.id]?.second?.takeIf { useNumbers } ?: 0 },
                    disc = { if (ok(it)) it.discNo else 0 })
                val d = group.map { t ->
                    val tTitle = tagTitle(t)
                    val own = typedArtist(t) ?: tagArtist(t)
                    val shown = if (tTitle != null) null else tidyTitle(t.fileName, own ?: artist, numbered = useNumbers)
                    val num = numbers[t.id]?.takeIf { useNumbers }
                    val lines = ArrayList<String>()
                    lines += when {
                        edits[t.id]?.first != null -> "Title: you typed it"
                        tTitle != null -> "Title: the file's title tag"
                        else -> "Title: the file name, tidied (“${t.fileName}”)"
                    }
                    lines += when {
                        placed != null && order[t.id] != null && placed.second == LISTED -> "Position: track ${order[t.id]!!.second}${if (order[t.id]!!.first > 1) " of disc ${order[t.id]!!.first}" else ""} ($LISTED)"
                        placed != null && placed.second == LISTED -> "Position: at the end (not on the album's online track list)"
                        placed != null -> "Position: track ${placed.first[t.id]} (${placed.second})"
                        ok(t) && t.trackNo > 0 -> "Position: track ${t.trackNo} (track-number tag)"
                        num != null -> "Position: track ${num.second} (number at the start of the file name)"
                        anyTrackTag -> "Position: after the numbered tracks, by file name (no track number)"
                        else -> "Position: by file name (no track numbers)"
                    }
                    val trackArtist = typedArtist(t) ?: own ?: artist
                    DTrack(t, null, title, artist, trackArtist, key, shown, num?.second, edits[t.id]?.first?.takeIf { it.isNotBlank() },
                        folderDisc = folderDisc[t.id] ?: num?.first, why = lines.joinToString("\n"), tagsUsable = ok(t), place = placed?.first?.get(t.id))
                }.sortedWith(trackOrder)

                val year = group.filter { ok(it) && it.year > 0 }.map { it.year }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.toString().orEmpty()
                dtracks += d
                albums += AlbumEntry(key, title, artist, year, d, null, dir, why.joinToString("\n"))
            }
        }

        // ---- a numbered series of album folders (a box set's discs: "The Genius of Django - 1 - …", "- 2 - …") stays
        // under one artist: the one most discs name. A disc tagged "Django Reinhardt, Stephane Grappelli" or with the
        // box set's own name as its artist doesn't leave the set.
        val dirs = byDir.keys
        val numberedDirs = dirs.filter { splitNumber(lastSeg(it)) != null }
        val seriesOf = numberedDirs.associateWith { series(it, numberedDirs) }
        val sets = albums.filter { seriesOf[it.folder] != null && it.why.lines().none { l -> l == "Artist: you typed it" } }
            .groupBy { parentOf(it.folder) + "|" + seriesOf[it.folder]!!.first }
        for ((_, set) in sets) {
            if (set.map { it.folder }.distinct().size < 2) continue
            val setName = seriesOf[set[0].folder]!!.first
            val parentName = NameParser.cleanSegment(lastSeg(parentOf(set[0].folder)))
            fun person(a: String) =
                !isVarious(a) && a != "Unknown Artist" && Text.similarity(a, setName) < 0.85 && Text.similarity(a, parentName) < 0.85
            val credits = set.map { it.artist }.filter { person(it) }
            // folders that are only numbers ("01", "02") aren't surely one set: there, most of them have to agree
            val lead = (if (parts[set[0].folder] == null) leader(credits)
                else setLeader(credits, set.flatMap { al -> al.tracks.map { it.artist } }.filter { person(it) }, setName)) ?: continue
            for (al in set) {
                if (al.artist == lead) continue
                val i = albums.indexOf(al)
                val note = "Artist: $lead, like the rest of “$parentName” (this one's tags say ${al.artist})"
                val why = al.why.lines().map { if (it.startsWith("Artist:")) note else it }.joinToString("\n")
                val ts = al.tracks.map { d ->
                    DTrack(d.t, d.info, d.album, lead, d.artist, d.albumKey, d.shownTitle, d.order, d.titleOverride, d.folderDisc, d.why, d.tagsUsable, d.place)
                }
                albums[i] = AlbumEntry(al.key, al.title, lead, al.year, ts, al.releaseId, al.folder, why)
                val byId = ts.associateBy { it.t.id }
                for (j in dtracks.indices) byId[dtracks[j].t.id]?.let { dtracks[j] = it }
            }
        }

        val folders = dtracks.groupBy { it.t.folder }.map { (f, ts) -> FolderEntry(f, folderLabel(f), ts.sortedWith(trackOrder)) }
            .sortedWith(compareBy(natural) { it.label })

        // Artists: one entry per album artist's shelf
        val artists = albums.map { artistShelf(it.artist) }.filter { it.isNotBlank() }
            .groupBy { Text.norm(it) }.map { (_, names) -> names.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key }
            .sortedBy { it.lowercase() }

        // "Django Reinhardt With: …" – other people credited on an artist's songs
        val with = HashMap<String, Map<String, List<DTrack>>>()
        for (a in artists) {
            val pairs = HashMap<String, MutableList<DTrack>>()
            val names = HashMap<String, MutableList<String>>()
            for (d in dtracks) {
                val parts = splitCredit(d.artist)
                if (parts.size < 2) continue
                if (parts.none { Text.similarity(it, a) >= 0.9 }) continue
                for (p in parts) if (Text.similarity(p, a) < 0.9) {
                    val k = groupKey(p)
                    if (pairs.getOrPut(k) { ArrayList() }.none { it.t.id == d.t.id }) pairs[k]!! += d
                    names.getOrPut(k) { ArrayList() } += p
                }
            }
            if (pairs.isNotEmpty()) with[a] = pairs.entries.associate { (k, ds) ->
                (names[k]!!.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key.replaceFirstChar { it.uppercase() }) to (ds as List<DTrack>)
            }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
        }

        return LibraryIndex(
            dtracks.sortedBy { it.title.lowercase() },
            albums.sortedWith(compareBy(natural) { it.title }),
            artists,
            folders,
            dtracks.associateBy { it.t.id },
            with,
        )
    }
}
