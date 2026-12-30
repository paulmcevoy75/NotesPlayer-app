package com.clickwheel.app.meta

/** Turns Wikipedia wikitext (infoboxes, personnel lists) into plain readable text. Pure Kotlin. */
object WikiText {
    private val months = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )

    private val infoboxKeys = linkedMapOf(
        "released" to "Released",
        "recorded" to "Recorded",
        "venue" to "Venue",
        "studio" to "Studio",
        "genre" to "Genre",
        "length" to "Length",
        "label" to "Label",
        "producer" to "Producer",
        "writer" to "Written by",
        "composer" to "Composer",
    )

    /** Split on [sep] at the top level only (not inside [[ ]] or {{ }}). */
    fun splitTop(s: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        var depthSq = 0
        var depthCurly = 0
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val next = if (i + 1 < s.length) s[i + 1] else ' '
            when {
                c == '[' && next == '[' -> { depthSq++; cur.append("[["); i += 2; continue }
                c == ']' && next == ']' && depthSq > 0 -> { depthSq--; cur.append("]]"); i += 2; continue }
                c == '{' && next == '{' -> { depthCurly++; cur.append("{{"); i += 2; continue }
                c == '}' && next == '}' && depthCurly > 0 -> { depthCurly--; cur.append("}}"); i += 2; continue }
                c == sep && depthSq == 0 && depthCurly == 0 -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    private fun formatDate(nums: List<Int>): String {
        val y = nums.getOrNull(0) ?: return ""
        val m = nums.getOrNull(1)
        val d = nums.getOrNull(2)
        return when {
            m != null && m in 1..12 && d != null -> "${months[m - 1]} $d, $y"
            m != null && m in 1..12 -> "${months[m - 1]} $y"
            else -> "$y"
        }
    }

    private fun expandTemplate(body: String): String {
        val parts = splitTop(body, '|')
        val name = parts[0].trim().lowercase().replace('_', ' ')
        val args = parts.drop(1)
        val namedRe = Regex("^\\s*[\\w -]+\\s*=")
        val pos = args.filterNot { namedRe.containsMatchIn(it) }.map { it.trim() }
        val named = args.filter { namedRe.containsMatchIn(it) }.associate {
            it.substringBefore('=').trim().lowercase() to it.substringAfter('=').trim()
        }
        return when {
            name in setOf(
                "hlist", "flatlist", "plainlist", "ubl", "unbulleted list", "flat list", "plain list",
                "bulleted list", "nowrap", "nobr", "small", "big", "noitalic", "flagicon", "plain"
            ) -> pos.joinToString(", ")
            name.startsWith("start date") || name.startsWith("release date") || name.startsWith("film date") ||
                name == "dts" || name == "date" || name == "birth date" ->
                formatDate(pos.mapNotNull { it.toIntOrNull() })
            name == "duration" -> {
                val h = named["h"]?.toIntOrNull() ?: 0
                val m = named["m"]?.toIntOrNull()
                val sec = named["s"]?.toIntOrNull() ?: 0
                when {
                    m != null && h > 0 -> "%d:%02d:%02d".format(h, m, sec)
                    m != null -> "%d:%02d".format(m, sec)
                    else -> pos.firstOrNull().orEmpty()
                }
            }
            name == "lang" -> pos.getOrNull(1).orEmpty()
            name.startsWith("lang-") -> pos.getOrNull(0).orEmpty()
            name == "ill" || name == "abbr" || name == "lcfirst" || name == "ucfirst" || name == "nobold" -> pos.getOrNull(0).orEmpty()
            name == "sortname" -> listOfNotNull(pos.getOrNull(0), pos.getOrNull(1)).joinToString(" ")
            name == "snd" || name == "spaced ndash" || name == "ndash" -> " – "
            name == "nbsp" -> " "
            name == "'" -> "'"
            else -> "" // citations, footnotes, navboxes, unknown templates
        }
    }

    fun clean(src: String): String {
        var t = src
        t = t.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        t = t.replace(Regex("<ref[^>]*/>", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("<ref[^>]*>.*?</ref>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
        t = t.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), ", ")
        val innermost = Regex("\\{\\{([^{}]*)\\}\\}")
        var guard = 0
        while (guard++ < 15) {
            val n = innermost.replace(t) { expandTemplate(it.groupValues[1]) }
            if (n == t) break
            t = n
        }
        t = t.replace(Regex("\\[\\[(?:File|Image):[^\\]]*\\]\\]", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("\\[\\[[^\\]|]*\\|([^\\]]*)\\]\\]"), "\$1")
        t = t.replace(Regex("\\[\\[([^\\]]*)\\]\\]"), "\$1")
        t = t.replace(Regex("\\[https?://\\S+\\s+([^\\]]*)\\]"), "\$1")
        t = t.replace(Regex("\\[https?://\\S+\\]"), "")
        t = t.replace("'''", "").replace("''", "")
        t = t.replace(Regex("<[^>]+>"), "")
        t = t.replace("&nbsp;", " ").replace("&ndash;", "–").replace("&mdash;", "—")
            .replace("&amp;", "&").replace("&quot;", "\"")
        t = t.replace(Regex("\\n\\s*\\*+\\s*"), ", ")
        t = t.replace(Regex("\\s+"), " ")
        t = t.replace(Regex("\\s+,"), ",").replace(Regex("(,\\s*){2,}"), ", ")
        return t.trim().trim(',', ' ', ';')
    }

    /** Extracts the balanced {{Infobox ...}} template and returns friendly key/value rows. */
    fun infobox(wikitext: String): List<Pair<String, String>> {
        val start = Regex("\\{\\{\\s*Infobox", RegexOption.IGNORE_CASE).find(wikitext)?.range?.first ?: return emptyList()
        var depth = 0
        var i = start
        var end = -1
        while (i < wikitext.length - 1) {
            if (wikitext[i] == '{' && wikitext[i + 1] == '{') { depth++; i += 2; continue }
            if (wikitext[i] == '}' && wikitext[i + 1] == '}') {
                depth--; i += 2
                if (depth == 0) { end = i; break }
                continue
            }
            i++
        }
        if (end < 0) return emptyList()
        val body = wikitext.substring(start + 2, end - 2)
        val params = splitTop(body, '|').drop(1)
        val map = HashMap<String, String>()
        for (p in params) {
            val eq = p.indexOf('=')
            if (eq <= 0) continue
            map[p.substring(0, eq).trim().lowercase()] = p.substring(eq + 1)
        }
        return infoboxKeys.mapNotNull { (k, label) ->
            val v = map[k]?.let { clean(it) }?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            label to v
        }
    }

    /** Bullet lines from a "Personnel" section, keeping sub-headings like "Musicians". */
    fun personnel(wikitext: String, maxLines: Int = 80): List<String> {
        val out = ArrayList<String>()
        var first = true
        for (raw in wikitext.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("==") -> {
                    if (first) { first = false; continue }
                    val h = clean(line.trim('=', ' '))
                    if (h.isNotBlank()) out += "— $h —"
                }
                line.startsWith(";") -> {
                    val h = clean(line.removePrefix(";"))
                    if (h.isNotBlank()) out += "— $h —"
                }
                line.startsWith("*") -> {
                    val depth = line.takeWhile { it == '*' }.length
                    val c = clean(line.trimStart('*', ' '))
                    if (c.isNotBlank()) out += (if (depth > 1) "   · " else "• ") + c
                }
            }
            first = false
            if (out.size >= maxLines) break
        }
        return out
    }
}
