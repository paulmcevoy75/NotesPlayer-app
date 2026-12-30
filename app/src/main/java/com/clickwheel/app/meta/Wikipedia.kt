package com.clickwheel.app.meta

import com.clickwheel.app.model.arr
import com.clickwheel.app.model.obj
import com.clickwheel.app.model.objects
import com.clickwheel.app.model.s
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLDecoder
import java.net.URLEncoder

data class WikiPage(val title: String, val summary: String, val url: String, val description: String)

/** English Wikipedia + Wikidata lookups. Text is CC BY-SA; the app credits Wikipedia wherever it is shown. */
class Wikipedia(private val http: Http) {
    private val api = "https://en.wikipedia.org/w/api.php"

    private val musicWords = listOf(
        "musician", "singer", "band", "composer", "rapper", "guitarist", "bassist", "pianist", "drummer",
        "saxophonist", "trumpeter", "group", "dj", "producer", "songwriter", "vocalist", "orchestra", "ensemble",
        "keyboardist", "percussionist", "violinist", "cellist", "conductor", "duo", "trio", "quartet", "quintet",
        "organist", "clarinetist", "trombonist", "flautist", "vibraphonist", "artist"
    )
    private val songWords = listOf("song", "single", "composition", "standard", "instrumental", "tune", "piece", "track")

    private fun apiUrl(params: Map<String, String>): String {
        val b = api.toHttpUrl().newBuilder()
        params.forEach { (k, v) -> b.addQueryParameter(k, v) }
        b.addQueryParameter("format", "json")
        b.addQueryParameter("formatversion", "2")
        return b.build().toString()
    }

    /** "https://en.wikipedia.org/wiki/Jaco_Pastorius" -> "Jaco Pastorius" */
    fun titleFromUrl(url: String): String? {
        val m = Regex("https?://en\\.(?:m\\.)?wikipedia\\.org/wiki/(.+)").find(url) ?: return null
        return runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8").replace('_', ' ') }.getOrNull()
    }

    suspend fun titleFromWikidata(qid: String): String? {
        val o = http.json(
            "https://www.wikidata.org/w/api.php".toHttpUrl().newBuilder()
                .addQueryParameter("action", "wbgetentities")
                .addQueryParameter("ids", qid)
                .addQueryParameter("props", "sitelinks")
                .addQueryParameter("sitefilter", "enwiki")
                .addQueryParameter("format", "json")
                .build().toString()
        ) ?: return null
        val entities = o.obj("entities") ?: return null
        val key = entities.keys().asSequence().firstOrNull() ?: return null
        return entities.obj(key)?.obj("sitelinks")?.obj("enwiki")?.s("title")?.ifBlank { null }
    }

    /** Resolve MusicBrainz url-relations (wikidata / wikipedia) to an English Wikipedia title. */
    suspend fun titleFromRelations(rels: List<org.json.JSONObject>): String? {
        val urls = rels.filter { it.s("target-type") == "url" }
        urls.firstOrNull { it.s("type") == "wikidata" }?.obj("url")?.s("resource")?.let { res ->
            val qid = res.substringAfterLast('/')
            if (qid.startsWith("Q")) titleFromWikidata(qid)?.let { return it }
        }
        urls.filter { it.s("type") == "wikipedia" }.forEach { r ->
            titleFromUrl(r.obj("url")?.s("resource").orEmpty())?.let { return it }
        }
        return null
    }

    private val skipSections = setOf(
        "references", "external links", "see also", "notes", "further reading", "sources", "bibliography",
        "citations", "footnotes", "works cited", "explanatory notes", "general and cited references",
    )

    /**
     * The whole article as plain text, split into (heading, text) sections, so it can be read inside the app.
     * The opening section (already shown as the summary) and reference lists are left out.
     */
    suspend fun article(title: String): List<Pair<String, String>>? {
        val o = http.json(apiUrl(mapOf(
            "action" to "query", "prop" to "extracts", "explaintext" to "1", "exsectionformat" to "wiki",
            "redirects" to "1", "titles" to title,
        ))) ?: return null
        val text = o.obj("query")?.arr("pages")?.objects()?.firstOrNull()?.s("extract")?.ifBlank { null } ?: return null
        val out = ArrayList<Pair<String, String>>()
        var heading: String? = null
        val body = StringBuilder()
        fun flush() {
            val h = heading
            val b = body.toString().trim().replace(Regex("\\n{3,}"), "\n\n")
            if (h != null && b.isNotBlank() && h.lowercase() !in skipSections) out += h to b
            body.clear()
        }
        for (line in text.lines()) {
            val m = Regex("^(=+)\\s*(.+?)\\s*=+$").find(line.trim())
            if (m != null) {
                flush()
                val level = m.groupValues[1].length
                heading = if (level <= 2) m.groupValues[2] else (heading?.substringBefore(" · ")?.let { "$it · " } ?: "") + m.groupValues[2]
            } else body.appendLine(line)
        }
        flush()
        return out
    }

    suspend fun summary(title: String): WikiPage? {
        val enc = URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("+", "%20")
        val o = http.json("https://en.wikipedia.org/api/rest_v1/page/summary/$enc?redirect=true") ?: return null
        if (o.s("type") == "disambiguation") return null
        val extract = o.s("extract").ifBlank { return null }
        val url = o.obj("content_urls")?.obj("mobile")?.s("page")?.ifBlank { null }
            ?: "https://en.m.wikipedia.org/wiki/$enc"
        return WikiPage(o.s("title").ifBlank { title }, extract, url, o.s("description"))
    }

    suspend fun search(query: String, limit: Int = 5): List<String> {
        val o = http.json(
            apiUrl(mapOf("action" to "query", "list" to "search", "srsearch" to query, "srlimit" to "$limit"))
        ) ?: return emptyList()
        return o.obj("query")?.arr("search")?.objects()?.map { it.s("title") }.orEmpty()
    }

    private fun baseTitle(t: String) = t.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")

    /**
     * An album's article, found by search. Precision first: the article must be *about an album* (not a song or
     * single that merely mentions one) and must name this artist – otherwise "Apparitions" by the Adam Rogers
     * Quintet would get the notes for Matthew Good Band's song "Apparitions".
     */
    suspend fun findAlbum(album: String, artist: String): String? {
        if (artist.isBlank() || Text.norm(artist) in setOf("various artists", "various", "unknown artist")) return null
        for (q in listOf("$album $artist album", "\"$album\" $artist")) {
            for (title in search(q)) {
                if (Text.similarity(baseTitle(title), album) < 0.85) continue
                val p = summary(title) ?: continue
                val desc = p.description.lowercase()
                if (listOf("song", "single", "film", "novel", "television", "episode").any { it in desc }) continue
                val text = (p.description + " " + p.summary.take(400)).lowercase()
                if (!("album" in text || "soundtrack" in text || " ep " in text)) continue
                if (!mentions(p.description + " " + p.summary.take(600), artist)) continue
                return title
            }
        }
        return null
    }

    /** Does [text] name this artist? "Adam Rogers Quintet" counts if "Adam Rogers" is named. */
    fun mentions(text: String, artist: String): Boolean {
        val t = Text.norm(text)
        val names = artist.split(Regex("\\s*(?:&|,| and | with | feat\\.? | featuring )\\s*", RegexOption.IGNORE_CASE))
            .map { Text.norm(it).replace(Regex("^the |\\b(quintet|quartet|trio|sextet|septet|octet|band|orchestra|group|ensemble|and his orchestra|his orchestra)\\b"), "").trim() }
            .filter { it.length >= 3 }
        return names.any { it in t }
    }

    suspend fun findArtist(artist: String): String? {
        for (title in search("$artist musician")) {
            if (Text.similarity(baseTitle(title), artist) < 0.85) continue
            val p = summary(title) ?: continue
            val text = (p.description + " " + p.summary.take(200)).lowercase()
            if (musicWords.any { it in text }) return title
        }
        return null
    }

    suspend fun findSong(title: String, artist: String): String? {
        val surname = Text.norm(artist).split(' ').lastOrNull().orEmpty()
        for (t in search("\"$title\" $artist song", 4)) {
            if (Text.similarity(baseTitle(t), title) < 0.85) continue
            val p = summary(t) ?: continue
            val desc = p.description.lowercase()
            val text = (desc + " " + p.summary.take(400)).lowercase()
            if (songWords.none { it in text }) continue
            if (surname.length > 2 && surname !in Text.norm(text) && "standard" !in desc) continue
            return t
        }
        return null
    }

    private suspend fun wikitext(title: String, section: Int): String? {
        val o = http.json(
            apiUrl(mapOf("action" to "parse", "page" to title, "prop" to "wikitext", "section" to "$section", "redirects" to "1"))
        ) ?: return null
        return o.obj("parse")?.s("wikitext")
    }

    /** Infobox facts (recorded, studio, producer...) and the Personnel section of an album article. */
    suspend fun albumDetails(title: String): Pair<List<Pair<String, String>>, List<String>> {
        val infobox = wikitext(title, 0)?.let { WikiText.infobox(it) }.orEmpty()
        val sections = http.json(
            apiUrl(mapOf("action" to "parse", "page" to title, "prop" to "sections", "redirects" to "1"))
        )?.obj("parse")?.arr("sections")?.objects().orEmpty()
        val wanted = listOf("personnel", "musicians", "credits and personnel", "personnel and credits", "credits", "line up", "lineup")
        val sec = wanted.firstNotNullOfOrNull { w -> sections.firstOrNull { Text.norm(it.s("line")) == w } }
        val personnel = sec?.s("index")?.toIntOrNull()?.let { idx -> wikitext(title, idx)?.let { WikiText.personnel(it) } }.orEmpty()
        return infobox to personnel
    }
}
