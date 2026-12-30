package com.clickwheel.app.meta

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Text normalisation and fuzzy comparison. Pure Kotlin so it can be unit tested on the JVM. */
object Text {
    private val diacritics = Regex("\\p{Mn}+")
    private val nonAlnum = Regex("[^a-z0-9]+")
    private val brackets = Regex("\\([^)]*\\)|\\[[^]]*]")

    fun norm(s: String?): String {
        if (s.isNullOrBlank()) return ""
        var t = Normalizer.normalize(s, Normalizer.Form.NFD).replace(diacritics, "")
        t = t.lowercase()
            .replace("&", " and ")
            .replace("’", "").replace("'", "").replace("`", "")
        return t.replace(nonAlnum, " ").trim()
    }

    /** The "core" of a title: no bracketed parts, nothing after " - " (e.g. "2004 Remaster"). */
    fun core(s: String?): String {
        if (s.isNullOrBlank()) return ""
        val noBr = s.replace(brackets, " ")
        val cut = noBr.split(Regex("\\s+[-–—]\\s+")).first()
        return norm(cut)
    }

    fun lev(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev; prev = cur; cur = tmp
        }
        return prev[b.length]
    }

    fun levRatio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        return 1.0 - lev(a, b).toDouble() / max(a.length, b.length)
    }

    /** Dice coefficient over word sets, with fuzzy word equality (handles small typos per word). */
    fun tokenSet(a: String, b: String): Double {
        val ta = a.split(' ').filter { it.isNotEmpty() }
        val tb = b.split(' ').filter { it.isNotEmpty() }.toMutableList()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        var hits = 0.0
        for (w in ta) {
            val best = tb.maxByOrNull { levRatio(w, it) } ?: continue
            val r = levRatio(w, best)
            if (r >= 0.8) {
                hits += r
                tb.remove(best)
            }
        }
        return 2.0 * hits / (ta.size + b.split(' ').count { it.isNotEmpty() })
    }

    /** 0..1 similarity of two titles or names. */
    fun similarity(a: String?, b: String?): Double {
        val x = norm(a)
        val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        val cx = core(a)
        val cy = core(b)
        var best = max(levRatio(x, y), tokenSet(x, y))
        if (cx.isNotEmpty() && cy.isNotEmpty()) {
            if (cx == cy) best = max(best, 0.95)
            best = max(best, levRatio(cx, cy))
        }
        // One string fully contains the other ("Continuum" vs "Continuum (Live)")
        if (best < 0.85 && min(x.length, y.length) >= 5 && (x.contains(y) || y.contains(x))) best = max(best, 0.85)
        return best
    }
}

/** Pulls track numbers, artists and titles out of messy file and folder names. */
object NameParser {
    data class FileGuess(val trackNo: Int?, val disc: Int?, val artist: String?, val title: String?, val rest: String? = null)

    private val junkBracket = Regex(
        "(?i)[\\[(][^\\])]*(?:kbps|flac|mp3|m4a|320|256|192|128|web|rip|www\\.|\\.com|\\.net|official|lyrics|audio|\\bhq\\b|\\bhd\\b|free download|" +
            "full album|complete album|album completo|remaster|visuali[sz]er|music video|1080p|720p|\\b4k\\b|explicit|clean version|high quality)[^\\])]*[\\])]"
    )
    /** Emoji and pictographs YouTube titles are full of ("🎧 Wynton Marsalis…", "🔥", "♪"). */
    private val emoji = Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE0F}\\x{200D}\\x{20E3}\\x{266A}-\\x{266B}]")
    /** Unbracketed YouTube clutter: "… - Full Album", "Full Album:", "| Remastered 2009". */
    private val looseJunk = Regex("(?i)(?:\\s*[-–—|:]\\s*|\\s+)(?:full album|complete album|official audio|official video|official music video|lyric video|remastered(?: \\d{4})?|\\d{4} remaster(?:ed)?|hq|hd|4k)\\s*(?=$|[-–—|:])")

    /** Takes bracketed clutter out: "(Official Audio)", "[320 kbps]", "(Full Album)". */
    fun stripJunkBrackets(s: String): String = s.replace(junkBracket, " ").replace(Regex("\\s+"), " ").trim()

    /** Takes emoji and YouTube clutter out of a file or folder name. */
    fun tidyName(s: String): String = s.replace(emoji, " ").replace(looseJunk, " ").replace(Regex("\\s+"), " ").trim().trim('-', '–', '|', ':', ' ')
    private val anyBracket = Regex("\\[[^]]*]")
    private val yearParen = Regex("[(\\[]\\s*(19[0-9]{2}|20[0-9]{2})\\s*[)\\]]")
    private val discTail = Regex("(?i)[\\s\\-_(\\[]*\\b(?:cd|disc|disk|part)\\s*([0-9]{1,2})\\b[)\\]]?\\s*$")
    private val leadingYear = Regex("^(19[0-9]{2}|20[0-9]{2})\\s*[-–.]\\s+")
    private val dash = Regex("\\s+[-–—]\\s+")

    private val genericRe = listOf(
        Regex("(track|pista|piste|titel|faixa|traccia|audio|untitled|unknown|new recording|recording|song|audio track|unknown title)( \\d+)*"),
        Regex("[\\d ]+"),
        Regex("(aud|ptt|vid|rec|voice|wa|audio) .*\\d.*"),
    )

    fun isGeneric(t: String?): Boolean {
        val n = Text.norm(t)
        if (n.isEmpty()) return true
        return genericRe.any { it.matches(n) }
    }

    fun stripExtension(fileName: String): String {
        val i = fileName.lastIndexOf('.')
        return if (i > 0 && fileName.length - i <= 6) fileName.substring(0, i) else fileName
    }

    fun parseFileName(fileName: String, artistHints: List<String>): FileGuess {
        var s = tidyName(stripExtension(fileName).replace('_', ' '))
        s = s.replace(junkBracket, " ").replace(Regex("\\s+"), " ").trim()
        var track: Int? = null
        var disc: Int? = null

        val discTrack = Regex("^(\\d)[-.](\\d{1,2})(?:\\s*[-.]\\s*|\\s+)(.+)$").find(s)
        val numbered = Regex("(?i)^(?:track|pista|piste|titel|faixa)?\\s*(\\d{1,3})(?:\\s*[-.):]\\s*|\\s+)(.+)$").find(s)
        val onlyNumber = Regex("(?i)^(?:track|pista|piste|titel|faixa)?\\s*(\\d{1,3})$").find(s)
        when {
            discTrack != null -> {
                disc = discTrack.groupValues[1].toInt()
                track = discTrack.groupValues[2].toInt()
                s = discTrack.groupValues[3]
            }
            numbered != null && numbered.groupValues[1].toInt() in 1..199 -> {
                track = numbered.groupValues[1].toInt()
                s = numbered.groupValues[2]
            }
            onlyNumber != null -> {
                track = onlyNumber.groupValues[1].toInt()
                s = ""
            }
        }

        val parts = s.split(dash).map { it.trim() }.filter { it.isNotEmpty() }
        var artist: String? = null
        val kept = mutableListOf<String>()
        for (p in parts) {
            if (p.matches(Regex("\\d{1,3}"))) {
                if (track == null) track = p.toInt()
                continue
            }
            if (artist == null && artistHints.any { Text.similarity(it, p) >= 0.85 }) {
                artist = p
                continue
            }
            kept += p
        }
        var title: String? = when {
            kept.isEmpty() -> null
            kept.size == 1 -> kept[0]
            else -> {
                if (artist == null) artist = kept.first()
                kept.last()
            }
        }
        title = title?.let { t ->
            val m = Regex("^(\\d{1,3})\\s*[-.)]?\\s+(.+)$").find(t)
            if (m != null && m.groupValues[1].toInt() in 1..199) {
                if (track == null) track = m.groupValues[1].toInt()
                m.groupValues[2]
            } else t
        }
        if (title != null && isGeneric(title)) title = null
        val rest = parts.filterNot { it.matches(Regex("\\d{1,3}")) }.joinToString(" - ").takeIf { title != null && it.isNotBlank() && !isGeneric(it) }
        return FileGuess(track, disc, artist, title?.trim(), rest)
    }

    /** Folder segment with years, bitrates, [tags] and "CD1" removed. */
    fun cleanSegment(seg: String): String {
        var s = tidyName(seg.replace('_', ' '))
        s = s.replace(junkBracket, " ").replace(yearParen, " ").replace(anyBracket, " ")
        s = s.replace(discTail, "")
        s = s.replace(leadingYear, "")
        return s.replace(Regex("\\s+"), " ").trim().trim('-', '–', '.', ' ')
    }

    fun discIn(seg: String): Int? = discTail.find(seg)?.groupValues?.get(1)?.toIntOrNull()

    fun yearIn(seg: String): Int? =
        Regex("\\b(19[0-9]{2}|20[0-9]{2})\\b").find(seg)?.groupValues?.get(1)?.toIntOrNull()

    private val rootNames = setOf(
        "music", "musica", "musique", "musik", "download", "downloads", "documents", "audio", "mp3", "mp3s",
        "media", "songs", "albums", "artists", "storage", "emulated", "0", "sdcard", "whatsapp", "telegram",
        "my music", "itunes", "itunes media", "itunes music", "ipod", "flac", "podcasts", "audiobooks", "files",
        "bluetooth", "recordings", "whatsapp audio", "whatsapp voice notes", "telegram audio", "call recordings", "voice recorder", "sounds", "various", "misc", "unsorted", "new folder",
    )

    /** Meaningful path segments from a relative folder, root first. "Music/Jaco/1976 Jaco [FLAC]/" -> [Jaco, Jaco]. */
    fun folderSegments(folder: String): List<String> =
        folder.split('/').map { it.trim() }.filter { it.isNotEmpty() }
            .filterNot { Text.norm(it) in rootNames || it.startsWith(".") }
            .map { cleanSegment(it) }
            .filter { it.isNotEmpty() && !Regex("(?i)(cd|disc|disk)\\s*\\d+").matches(it) }
}

data class LocalT(val key: Long, val durationMs: Long, val title: String?, val trackNo: Int?, val disc: Int?)
data class RemoteT(val idx: Int, val durationMs: Long?, val title: String, val position: Int, val disc: Int)
data class Pairing(val local: Int, val remote: Int, val score: Double)
data class Alignment(val pairs: List<Pairing>, val confidence: Double)

/** Lines up the files in a folder with a candidate release's tracklist using durations, titles and numbers. */
object Aligner {
    fun pairScore(l: LocalT, r: RemoteT): Double {
        val dur = if (l.durationMs > 0 && r.durationMs != null && r.durationMs > 0) {
            val d = abs(l.durationMs - r.durationMs) / 1000.0
            if (d <= 2.0) 1.0 else max(0.0, 1.0 - (d - 2.0) / 10.0)
        } else null
        val tit = l.title?.let { Text.similarity(it, r.title) }
        var s = when {
            tit != null && dur != null -> 0.45 * dur + 0.55 * tit
            tit != null -> tit * 0.9
            dur != null -> dur * 0.85
            else -> 0.0
        }
        // A badly guessed title shouldn't sink a near-perfect duration match entirely.
        if (dur != null) s = max(s, dur * 0.7)
        if (l.trackNo != null && l.trackNo == r.position && (l.disc == null || l.disc == r.disc)) s += 0.1
        return min(1.0, s)
    }

    /** Order-preserving alignment (files usually sit in tracklist order). Locals must be pre-sorted. */
    fun ordered(locals: List<LocalT>, remotes: List<RemoteT>, minScore: Double = 0.4): List<Pairing> {
        val n = locals.size
        val m = remotes.size
        if (n == 0 || m == 0) return emptyList()
        val sc = Array(n) { i -> DoubleArray(m) { j -> pairScore(locals[i], remotes[j]) } }
        val dp = Array(n + 1) { DoubleArray(m + 1) }
        val bt = Array(n + 1) { IntArray(m + 1) }
        for (i in 1..n) bt[i][0] = 0
        for (j in 1..m) bt[0][j] = 1
        for (i in 1..n) for (j in 1..m) {
            var best = dp[i - 1][j]
            var b = 0
            if (dp[i][j - 1] > best) { best = dp[i][j - 1]; b = 1 }
            val s = sc[i - 1][j - 1]
            if (s >= minScore && dp[i - 1][j - 1] + s > best) { best = dp[i - 1][j - 1] + s; b = 2 }
            dp[i][j] = best
            bt[i][j] = b
        }
        val out = ArrayList<Pairing>()
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            when (bt[i][j]) {
                2 -> { out += Pairing(i - 1, j - 1, sc[i - 1][j - 1]); i--; j-- }
                1 -> j--
                else -> i--
            }
        }
        return out.reversed()
    }

    /** Order-free alignment: best pairs first (for folders whose files aren't numbered). */
    fun greedy(locals: List<LocalT>, remotes: List<RemoteT>, minScore: Double = 0.5): List<Pairing> {
        val all = ArrayList<Pairing>()
        for (i in locals.indices) for (j in remotes.indices) {
            val s = pairScore(locals[i], remotes[j])
            if (s >= minScore) all += Pairing(i, j, s)
        }
        all.sortByDescending { it.score }
        val usedL = HashSet<Int>()
        val usedR = HashSet<Int>()
        val out = ArrayList<Pairing>()
        for (p in all) {
            if (p.local in usedL || p.remote in usedR) continue
            usedL += p.local; usedR += p.remote; out += p
        }
        return out.sortedBy { it.local }
    }

    fun align(locals: List<LocalT>, remotes: List<RemoteT>): Alignment {
        if (locals.isEmpty()) return Alignment(emptyList(), 0.0)
        val a = ordered(locals, remotes)
        val b = greedy(locals, remotes)
        val sa = a.sumOf { it.score }
        val sb = b.sumOf { it.score }
        val pick = if (sa >= sb) a else b
        return Alignment(pick, pick.sumOf { it.score } / locals.size)
    }
}
