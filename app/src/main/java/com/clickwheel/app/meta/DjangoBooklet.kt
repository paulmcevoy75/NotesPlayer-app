package com.clickwheel.app.meta

import java.text.Normalizer

/**
 * Reads the booklet of "The Genius of Django" box set (21 CDs, Label Ouest) – the PDF the owner supplies, text
 * taken out of it page by page – and files what it says with the songs of the set: for each track its composers,
 * where and when it was recorded, who plays on it, what the booklet's essays say about the tune and where else
 * it turns up in the set; for each disc the volume's essays, and the box set's introduction.
 *
 * Nothing from the booklet is shipped in the app: it only knows how this booklet is laid out. No internet, no cost.
 */
object DjangoBooklet {
    const val SOURCE = "The Genius of Django (booklet)"
    const val SOURCE_FR = "Livret de The Genius of Django"
    fun source(fr: Boolean) = if (fr) SOURCE_FR else SOURCE

    /** One recording session, as printed (French/English mix); [personnel] etc. render it in a language. */
    class Session(val personnelRaw: String, val placeRaw: String?, val dateRaw: String?, val labelRaw: String?)

    class Item(val disc: Int, val n: Int, var raw: String, val tag: String?) {
        var title = ""; var composers: String? = null; var duration: String? = null; var extra: String? = null
        var stars = 0
        var session: Session? = null
    }

    class Disc(val n: Int, val years: String) {
        var name = ""
        val items = ArrayList<Item>()
    }

    /** The discs' titles as the booklet prints them (English where it gives both), by disc number. */
    val DISC_TITLES = listOf(
        "The Early Years (1934–1935)", "The Early Years (1935)", "The Golden Era (1936–1937)", "The Golden Era (1937)",
        "The Golden Era (1938–1939)", "The Golden Era (1939)", "The Post-War Period (1946–1947)", "The Post-War Period (1947–1948)",
        "Rythme Futur (1940–1943)", "Douce Ambiance (1940–1943)", "Babik (1947)", "Django’s Dream (1947)", "Manoir de mes rêves (1947)",
        "I Saw Stars (1949)", "Djangology (1949)", "All the Things You Are (1949)", "Nuits de Saint-Germain-des-Prés (1951–1953)",
        "Nuages (1951–1953)", "Yesterdays (1951–1953)", "Only Strings (1937–1939)", "Strings and Winds (1928–1947)",
    ).withIndex().associate { (i, t) -> i + 1 to t }

    class Volume(val n: Int, val discs: IntRange, val title: String, val titleFr: String)

    class Booklet(val discs: Map<Int, Disc>, val volumeText: Map<Int, String>, val intro: String,
                  val volumeTextFr: Map<Int, String> = emptyMap(), val introFr: String = "") {
        val items get() = discs.values.sortedBy { it.n }.flatMap { it.items }
        val ok get() = discs.size >= 15 && items.size >= 200
    }

    val VOLUMES = listOf(
        Volume(1, 1..8, "Volume I · The Complete String Quintet (1934–48)", "Volume I · Le Quintette à cordes (1934–48)"),
        Volume(2, 9..10, "Volume II · The New Quintet – The War Years (1940–43)", "Volume II · Le Nouveau Quintette – Les années de guerre (1940–43)"),
        Volume(3, 11..13, "Volume III · Electrified Django (1947)", "Volume III · Electrified Django (1947)"),
        Volume(4, 14..16, "Volume IV · Django Reinhardt & Stéphane Grappelli – Rome 1949", "Volume IV · Django Reinhardt & Stéphane Grappelli – Rome 1949"),
        Volume(5, 17..19, "Volume V · The Ultimate Django (1951–53)", "Volume V · Le Dernier Django (1951–53)"),
        Volume(6, 20..20, "Volume VI · Only Strings (1937–39)", "Volume VI · Only Strings (1937–39)"),
        Volume(7, 21..21, "Volume VII · Strings and Winds (1928–47)", "Volume VII · Strings and Winds (1928–47)"),
    )

    fun volumeOf(disc: Int) = VOLUMES.firstOrNull { disc in it.discs }

    /** Quick look at the first pages: is this probably that booklet? */
    fun looksLike(firstPages: String): Boolean {
        val n = squash(firstPages)
        return "geniusofdjango" in n || ("django" in n && "labelouest" in n)
    }

    // ------------------------------------------------------------------ reading

    private val trackRe = Regex("^(\\d{1,2})\\s*\\.\\s*(\\S.*)$")
    private val discRe = Regex("^(?:CD\\s*)?(\\d{1,2})\\s*•\\s*([(\\d].*)$")
    private val durRe = Regex("•\\s*(\\d{1,2})\\s*[’'′]\\s*(\\d{0,2})")
    private val markerRe = Regex("^(BONUS|ALTERNATE TAKES?|INÉDIT|INEDIT)$")
    private val romanRe = Regex("^(I|II|III|IV|V|VI|VII)$")
    private const val MONTHS = "janvier|février|fevrier|mars|avril|mai|juin|juillet|août|aout|septembre|octobre|novembre|décembre|decembre"
    private val numDateRe = Regex("((?:\\d{1,2}\\s*[,&]\\s*)*\\d{1,2})\\s*/\\s*(\\d{1,2})\\s*/\\s*(19\\d\\d)")
    private val wordDateRe = Regex("(?i)(?<!\\p{L})((?:$MONTHS)(?:\\s*(?:ou|/)\\s*(?:$MONTHS))*)\\s*(19\\d\\d)")

    fun parse(pages: List<String>): Booklet {
        val discs = LinkedHashMap<Int, Disc>()
        var cur: Disc? = null
        var expectDisc = false
        var naming = false
        var nameLines = 0
        var tag: String? = null // a "BONUS" / "ALTERNATE TAKES" heading waiting for its first track
        val discTag = HashMap<Int, String?>()
        val lastAdded = HashMap<Int, Int>(); var added = 0
        val pending = ArrayList<Item>()
        var last: Item? = null
        var sess: StringBuilder? = null

        fun closeSession() {
            val s = sess ?: return
            sess = null
            val ses = parseSession(s.toString())
            pending.forEach { if (it.session == null) it.session = ses }
            pending.clear()
            last = null
        }

        for (page in pages) for (rawLine in page.lines()) {
            val l = clean(rawLine)
            if (l.isEmpty()) continue
            if (l == "CD") { expectDisc = true; continue }
            val dm = discRe.matchEntire(l)
            if (dm != null && dm.groupValues[1].toInt() in 1..21) {
                closeSession()
                val n = dm.groupValues[1].toInt()
                cur = discs.getOrPut(n) { Disc(n, dm.groupValues[2].trim()) }
                naming = true; nameLines = 0; tag = null; last = null; expectDisc = false; discTag[n] = null
                continue
            }
            expectDisc = false
            val d = cur ?: continue
            if (l.all { it.isDigit() || it == ' ' }) continue // page numbers
            val t = trackRe.matchEntire(l)
            if (t != null && t.groupValues[1].toInt() in 1..40 && t.groupValues[2].first().let { it.isUpperCase() || it == '(' || it == '“' || it == '"' || it == '«' }) {
                if (sess != null) closeSession()
                naming = false
                val n = t.groupValues[1].toInt()
                // the page's columns can come out of order: a number that carries on another disc's list goes there
                val top = d.items.maxOfOrNull { x -> x.n } ?: 0
                val into = if (d.items.isEmpty() || n == top + 1) d
                    else discs.values.filter { o -> o !== d && o.items.isNotEmpty() && o.items.maxOf { x -> x.n } == n - 1 }
                        .maxByOrNull { o -> lastAdded[o.n] ?: 0 } ?: d
                lastAdded[into.n] = ++added
                if (tag != null) { discTag[into.n] = tag; tag = null }
                val it = Item(into.n, n, t.groupValues[2], discTag[into.n])
                into.items.removeAll { x -> x.n == it.n }
                into.items += it
                pending += it
                fillTrack(it)?.let { tail -> sess = StringBuilder(tail); if (hasDate(tail)) closeSession() }
                last = it
                continue
            }
            if (naming) {
                if (nameLines++ < 3) d.name = (d.name + " " + l).trim()
                continue
            }
            if (markerRe.matches(l.uppercase())) { tag = l.uppercase().replace("TAKES", "TAKE"); last = null; continue }
            val s = sess
            if (s != null) {
                if (isCaps(l)) continue
                s.append(' ').append(l)
                if (hasDate(s)) closeSession()
                continue
            }
            val lt = last
            if (lt != null && lt.composers == null && (l.startsWith("(") || unclosed(lt.raw) || (lt.duration == null && isCaps(l.substringBefore('('))))) {
                lt.raw = lt.raw + " " + l
                fillTrack(lt)?.let { tail -> sess = StringBuilder(tail); if (hasDate(tail)) closeSession() }
                continue
            }
            if (isCaps(l)) continue
            if (isProse(l)) { cur = null; last = null; continue }
            if (pending.isNotEmpty()) {
                sess = StringBuilder(l)
                if (hasDate(l)) closeSession()
            }
        }
        closeSession()

        // a disc whose sessions were printed elsewhere (Rome 1949) takes them from the rest of its volume
        val all = discs.values.flatMap { it.items }
        for (it in all) if (it.session == null) {
            val v = volumeOf(it.disc) ?: continue
            it.session = all.firstOrNull { o -> o.disc == it.disc && o.session != null }?.session
                ?: all.firstOrNull { o -> o.disc in v.discs && o.session != null }?.session
        }
        discs.values.forEach { d -> d.name = tidyDiscName(d.name); d.items.sortBy { it.n } }

        // the essays: each page goes with the volume it's in (the box's own pages come before Volume I)
        val vText = HashMap<Int, StringBuilder>()
        val vTextFr = HashMap<Int, StringBuilder>()
        var vol = 0
        for (page in pages) {
            val ls = page.lines().map { clean(it) }
            ls.firstOrNull { romanRe.matches(it) }?.let { r -> roman(r).takeIf { it == vol + 1 }?.let { vol = it } }
            val cds = ls.mapNotNull { discRe.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.filter { it in discs.keys }
            cds.firstOrNull()?.let { c -> volumeOf(c)?.n?.let { if (it > vol) vol = it } }
            if (cds.isNotEmpty()) continue // a tracklist page
            val en = languageLines(ls, 1)
            if (en.isNotEmpty()) vText.getOrPut(vol) { StringBuilder() }.append(paragraphs(en)).append("\n\n")
            val fr = languageLines(ls, -1)
            if (fr.isNotEmpty()) vTextFr.getOrPut(vol) { StringBuilder() }.append(paragraphs(fr)).append("\n\n")
        }
        val intro = vText.remove(0)?.toString()?.trim().orEmpty()
        val introFr = vTextFr.remove(0)?.toString()?.trim().orEmpty()
        return Booklet(discs, vText.mapValues { it.value.toString().trim() }, intro,
            vTextFr.mapValues { it.value.toString().trim() }, introFr)
    }

    /** Fills in title, composers, length; returns the start of a session line if one follows on the same line. */
    private fun fillTrack(it: Item): String? {
        var s = it.raw
        it.duration = durRe.find(s)?.let { m -> val sec = m.groupValues[2].ifBlank { "0" }.padStart(2, '0'); "${m.groupValues[1]}:$sec" }
        s = durRe.replace(s, " ")
        // the paren groups; the composers are the last one with initials ("D. Reinhardt") or "trad."
        val groups = ArrayList<IntRange>()
        var depth = 0; var start = -1; var open = false
        for ((i, c) in s.withIndex()) {
            if (c == '(') { if (depth == 0) start = i; depth++ }
            else if (c == ')' && depth > 0) { depth--; if (depth == 0) groups += start..i }
        }
        if (depth > 0) open = true
        val comp = groups.lastOrNull { g -> s.substring(g.first + 1, g.last).let { Regex("\\p{Lu}\\.|(?i)\\btrad\\b|Original") .containsMatchIn(it) } }
        val tail: String
        if (comp != null) {
            it.title = s.substring(0, comp.first)
            it.composers = tidyComposers(s.substring(comp.first + 1, comp.last))
            tail = s.substring(comp.last + 1)
        } else {
            it.title = if (open) s.substring(0, start) else s
            it.composers = null
            tail = ""
        }
        it.stars = maxOf(Regex("\\*+").findAll(it.title + tail.substringBefore("avec")).maxOfOrNull { m -> m.value.length } ?: 0, 0)
        it.title = it.title.replace("*", "").replace(Regex("\\s+"), " ").replace(" ?", "?").trim().trimEnd('-', '–').trim()
        val withAt = Regex("(?i)-?\\s*avec\\b|/\\s*with\\b").find(tail)
        val extra = (if (withAt != null) tail.substring(0, withAt.range.first) else tail).replace("*", "").trim(' ', '-', '–', ',')
        it.extra = extra.takeIf { e -> e.any { c -> c.isLetter() } }?.let { e -> if (e.lowercase().replace(" ", "") == "alternatetake") "alternate take" else e }
        return withAt?.let { m -> tail.substring(m.range.first) }
    }

    private fun unclosed(s: String) = s.count { it == '(' } > s.count { it == ')' }

    private fun hasDate(s: CharSequence) = numDateRe.containsMatchIn(s) || wordDateRe.containsMatchIn(s)

    private val cities = listOf("Paris", "Londres", "Bruxelles", "Rome")

    private fun parseSession(text: String): Session {
        var s = text.replace(Regex("\\s+"), " ").trim()
        if (s.count { it == ' ' } * 14 < s.length) s = unsquash(s)
        val dm = (numDateRe.findAll(s) + wordDateRe.findAll(s)).maxByOrNull { it.range.first }
        val before = if (dm != null) s.substring(0, dm.range.first).trimEnd(' ', ',') else s
        val label = dm?.let { Regex("^\\s*\\(([^)]*)\\)").find(s.substring(it.range.last + 1))?.groupValues?.get(1) }
        var place: String? = null
        var personnel = before
        val idx = cities.mapNotNull { c -> Regex("(?<!\\p{L})$c(?!\\p{L})").findAll(before).lastOrNull()?.range?.first }.maxOrNull()
        if (idx != null) {
            val prefix = before.substring(0, idx)
            val sep = Regex("\\)\\s*-?\\s*|\\s-\\s*").findAll(prefix).lastOrNull()
            val cut = sep?.range?.last?.plus(1) ?: idx
            place = before.substring(cut).trim(' ', ',', '-', '–')
            personnel = before.substring(0, cut)
        }
        return Session(personnel.replace(Regex("\\s+"), " ").trim(' ', ',', '-', '–'), place, dm?.value, label)
    }

    // ------------------------------------------------------------------ tidying

    private fun clean(s0: String) = s0.replace("ﬁ", "fi").replace("ﬂ", "fl").replace(Regex("[\\p{Cc}\\p{Cf}]"), " ")
        .replace(Regex("[\\s\\u00a0\\u2000-\\u200b\\u202f\\u205f\\u3000]+"), " ").trim()

    private fun isCaps(s: String): Boolean {
        val letters = s.filter { it.isLetter() }
        return letters.length >= 4 && letters.count { it.isUpperCase() } >= letters.length * 0.8
    }

    private fun isProse(s: String): Boolean {
        val w = s.split(' ').filter { it.any { c -> c.isLetter() } }
        if (w.size < 8) return s.length > 70 && '(' !in s && s.count { it == ' ' } < 3 && s.count { it.isLowerCase() } > s.length * 0.7
        return w.count { it.first().isLowerCase() } >= w.size * 0.55
    }

    /** "JosephReinhardt(g),RogerChaput(g)" -> "Joseph Reinhardt (g), Roger Chaput (g)" */
    private fun unsquash(s: String) = s
        .replace("prob.", "prob. ")
        .replace(Regex("(?<=\\p{Ll})(?=\\p{Lu})"), " ")
        .replace(Regex("\\s*&\\s*"), " & ").replace(Regex(":(?=\\S)"), ": ").replace(Regex("»(?=\\S)"), "» ")
        .replace(Regex("(?<=[,)])(?=\\S)"), " ")
        .replace(Regex("(?<=\\S)\\("), " (")
        .replace(Regex("\\s+"), " ")

    private val instruments = mapOf(
        "g" to ("guitar" to "guitare"), "b" to ("bass" to "contrebasse"), "v" to ("violin" to "violon"),
        "cl" to ("clarinet" to "clarinette"), "ts" to ("tenor sax" to "sax ténor"), "as" to ("alto sax" to "sax alto"),
        "bs" to ("baritone sax" to "sax baryton"), "ss" to ("soprano sax" to "sax soprano"), "tp" to ("trumpet" to "trompette"),
        "tb" to ("trombone" to "trombone"), "dm" to ("drums" to "batterie"), "p" to ("piano" to "piano"),
        "voc" to ("vocals" to "chant"), "vo" to ("vocals" to "chant"), "vib" to ("vibraphone" to "vibraphone"),
        "acc" to ("accordion" to "accordéon"), "c" to ("cornet" to "cornet"), "fl" to ("flute" to "flûte"),
        "mc" to ("MC" to "présentateur"), "piano" to ("piano" to "piano"), "congas" to ("congas" to "congas"),
        "arr" to ("arranger" to "arrangeur"), "arr." to ("arranger" to "arrangeur"), "cloches/bells" to ("bells" to "cloches"),
    )
    private val roleWords = mapOf("guitare" to ("guitar" to "guitare"), "violon" to ("violin" to "violon"), "piano" to ("piano" to "piano"),
        "contrebasse" to ("bass" to "contrebasse"), "batterie" to ("drums" to "batterie"))

    private fun pick(p: Pair<String, String>, fr: Boolean) = if (fr) p.second else p.first

    /** The session's line-up as a sentence: "With Joseph Reinhardt (guitar), Louis Vola (bass)…" */
    fun personnel(se: Session, fr: Boolean): String {
        var s = se.personnelRaw
        if (s.count { it == ' ' } * 14 < s.length) s = unsquash(s)
        val w = if (fr) "avec" else "with"
        s = s.replace(Regex("(?i)-?\\s*avec\\s*/\\s*with\\s*"), " $w ").replace(Regex("^Avec\\s+"), "$w ").trim()
        if (!fr) s = s.replace(Regex("(?i)guitare\\s*solo"), "solo guitar")
            .replace(Regex("Orchestre\\s*symphonique"), "symphony orchestra").replace("dir.", "conducted by")
            .replace("Solistes", "soloists").replace("prob.", "probably")
            .replace(Regex("(?i)\\bou\\b"), "or").replace(" avec ", " with ")
        s = s.replace(Regex("\\bunknow\\b"), if (fr) "inconnu" else "unknown")
        s = Regex("\\(([^()]{1,30})\\)").replace(s) { m ->
            val parts = m.groupValues[1].split(Regex("(?<=[,&])|(?=[,&])"))
            val mapped = parts.map { part ->
                val t = part.trim()
                val k = t.trimEnd('*').lowercase()
                if (t == "," || t == "&") t
                else instruments[k]?.let { pick(it, fr) + "*".repeat(t.length - t.trimEnd('*').length) } ?: return@replace m.value
            }
            "(" + mapped.joinToString("") { if (it == ",") ", " else if (it == "&") " & " else it } + ")"
        }
        // Rome: "Django Reinhardt – guitare Stéphane Grappelli – violon …"
        s = Regex("\\s*[–-]\\s*(guitare|violon|piano|contrebasse|batterie)\\b").replace(s) { m -> " (${pick(roleWords[m.groupValues[1]]!!, fr)})," }
        s = s.replace(Regex("\\s+,"), ",").replace(Regex(",\\s*$"), "").replace(Regex("\\s+"), " ").trim()
        if (s.startsWith("$w ")) s = s.replaceFirstChar { it.uppercase() }
        return s
    }

    fun place(se: Session, fr: Boolean): String? {
        val p = se.placeRaw ?: return null
        var s = if (p.count { it == ' ' } * 14 < p.length) unsquash(p) else p
        if (!fr) s = s.replace("Londres", "London").replace("Bruxelles", "Brussels")
            .replace(Regex("^BO du film\\s*"), "soundtrack of the film ").replace("studios de la RAI", "RAI studios")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    fun label(se: Session, fr: Boolean): String? {
        val l = se.labelRaw ?: return null
        var s = if (l.count { it == ' ' } * 14 < l.length) unsquash(l) else l
        if (!fr) s = s.replace(Regex("(?i)extrait de la BO\\s*"), "from the soundtrack of ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Who plays on this track, from its session: Django first, then each musician with what they play.
     * Big bands are left to the line-up text (it's not clear there who plays on what); the * marks are worked out.
     */
    fun credits(it: Item, fr: Boolean): List<Pair<String, String>> {
        val se = it.session ?: return emptyList()
        val text = personnel(se, fr)
        val out = ArrayList<Pair<String, String>>()
        var headerStars = 0
        val known = instruments.values.flatMap { listOf(it.first, it.second) }.toSet() + roleWords.values.flatMap { listOf(it.first, it.second) }
        var carry = ""
        for (chunk in Regex("[^()]*\\([^)]*\\)").findAll(text).map { m -> m.value }) {
            // "René (Challain) Ferret (guitar)": a bracket that isn't an instrument is part of the name
            val inside = chunk.substringAfter('(').substringBefore(')')
            if (inside.split(Regex("\\s*[,&]\\s*")).none { r -> r.replace("*", "").trim().removeSuffix(" (probably)") in known }) { carry += chunk; continue }
            var c = carry + chunk
            carry = ""
            Regex("^(.*):").find(c.substringBeforeLast('('))?.let { h -> headerStars = h.groupValues[1].count { ch -> ch == '*' }; c = c.substring(h.range.last + 1) }
            val names = c.substringBeforeLast('(')
            val roles = c.substringAfterLast('(').substringBefore(')')
            val roleList = roles.split(Regex("\\s*[,&]\\s*")).filter { r -> r.isNotBlank() }.filter { r ->
                val st = r.count { ch -> ch == '*' }
                st == 0 || st == it.stars
            }.map { r -> r.replace("*", "").trim() }
            if (roleList.isEmpty()) continue
            val people = names.split(Regex("(?i)\\b(?:with|avec)\\b")).last().split(Regex("\\s*,\\s*|\\s+&\\s+")).map { n ->
                n.trim().removePrefix("-").trim().replace(Regex("(?i)^(with|avec|et|and)\\s+"), "").trim()
            }.filter { n -> n.isNotBlank() }
            for (n0 in people) {
                val st = n0.count { ch -> ch == '*' }.let { x -> if (x == 0) headerStars else x }
                if (st != 0 && st != it.stars) continue
                var n = n0.replace("*", "").trim()
                var probably = false
                if (n.startsWith("probably ") || n.startsWith("prob. ")) { probably = true; n = n.substringAfter(' ') }
                n = n.replace("«", "“").replace("»", "”").replace(Regex("\\s+"), " ").trim()
                val words = n.split(' ')
                if (words.size !in 1..4 || !n.first().isUpperCase() || words.any { w -> w.length > 22 }) continue
                if (Regex("(?i)orchestr|quintet|band|music|feetwarmers|trio|soloists|solistes").containsMatchIn(n)) continue
                val role = roleList.joinToString(", ") + if (probably) (if (fr) " (probablement)" else " (probably)") else ""
                if (out.none { o -> o.first == n }) out += n to role else out.replaceAll { o -> if (o.first == n) o.first to (o.second + ", " + role) else o }
            }
        }
        if (out.size > 12) return listOf("Django Reinhardt" to pick("guitar" to "guitare", fr))
        if (out.none { o -> o.first.startsWith("Django") }) out.add(0, "Django Reinhardt" to pick("guitar" to "guitare", fr))
        return out
    }

    private fun tidyComposers(c0: String) = (if (c0.count { it == ' ' } * 14 < c0.length && c0.length > 14)
            c0.replace(Regex("(?<=\\p{Ll})(?=\\p{Lu})"), " ") else c0).replace(Regex("\\s+"), " ")
        .replace(Regex("(?<=\\p{Lu}\\.)(?=\\p{Lu}\\p{Ll})"), " ")
        .replace(Regex("\\s*[–—]\\s*"), ", ").replace(" - ", ", ").replace(Regex("-(?=\\p{Lu}\\.)"), ", ")
        .replace("arrgt.", "arr.").replace(Regex("\\s+"), " ").trim()

    private val monthEn = mapOf(
        "janvier" to "January", "février" to "February", "fevrier" to "February", "mars" to "March", "avril" to "April",
        "mai" to "May", "juin" to "June", "juillet" to "July", "août" to "August", "aout" to "August", "septembre" to "September",
        "octobre" to "October", "novembre" to "November", "décembre" to "December", "decembre" to "December",
    )
    private val monthNo = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    private val moisNo = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")

    fun date(se: Session, fr: Boolean): String? {
        val d = se.dateRaw ?: return null
        numDateRe.matchEntire(d.replace(" ", "").trim())?.let { m ->
            val mo = m.groupValues[2].toInt()
            val days = Regex("\\d{1,2}").findAll(m.groupValues[1]).map { x -> x.value.toInt().toString() }.toList()
            val dayText = if (days.size == 1) days[0] else days.dropLast(1).joinToString(", ") + (if (fr) " et " else " & ") + days.last()
            return if (mo in 1..12) "$dayText ${(if (fr) moisNo else monthNo)[mo - 1]} ${m.groupValues[3]}" else d
        }
        val m = wordDateRe.find(d) ?: return d
        val words = Regex("(?i)$MONTHS").findAll(m.groupValues[1]).map { if (fr) it.value.lowercase() else monthEn[it.value.lowercase()] ?: it.value }.toList()
        val sep = if ('/' in m.groupValues[1]) "/" else if (fr) " ou " else " or "
        return words.joinToString(sep) + " " + m.groupValues[2]
    }

    private fun tidyDiscName(n: String): String {
        val s = n.replace(Regex("[“”\"]"), "").replace(Regex("\\s+"), " ").trim().trimEnd('/').trim()
        return s.split(Regex("\\s*/\\s*")).joinToString(" / ") { titleCase(it) }
    }

    /** "Les Débuts / The Early Years": the French half for French, the English half otherwise. */
    fun discName(d: Disc, fr: Boolean): String {
        val p = d.name.split(" / ")
        return if (p.size == 2) (if (fr) p[0] else p[1]) else d.name
    }

    private val small = setOf("de", "des", "du", "la", "le", "les", "à", "a", "au", "aux", "et", "en", "sur", "mes", "of", "the", "and", "in", "on", "to", "for", "with", "my", "is", "you", "it", "be", "an")

    fun titleCase(s: String): String {
        var first = true
        return s.split(' ').joinToString(" ") { w ->
            val letters = w.filter { it.isLetter() }
            val out = when {
                letters.isEmpty() || letters.count { it.isLowerCase() } * 2 > letters.length -> w // already cased ("(LaMarseillaise)", "Take 2")
                !first && w.lowercase().trim('(', ')', '“', '«', '»', '"') in small -> w.lowercase()
                else -> {
                    // capitalise each word, after an opening bracket/quote and in "clopin-clopant", not after a digit ("1er")
                    val sb = StringBuilder(); var cap = true
                    for (c in w.lowercase()) {
                        sb.append(if (cap && c.isLetter()) c.uppercaseChar() else c)
                        cap = c in "(-“«\"/"
                    }
                    sb.toString()
                }
            }
            first = false
            out
        }.replace(Regex("\\bIi\\b"), "II").replace(Regex("(?i)\\bn°\\s*"), "No. ")
    }

    private fun roman(r: String) = mapOf("I" to 1, "II" to 2, "III" to 3, "IV" to 4, "V" to 5, "VI" to 6, "VII" to 7)[r] ?: 0

    // ------------------------------------------------------------------ the essays

    private val enWords = setOf("the", "and", "of", "to", "was", "his", "in", "with", "that", "he", "had", "were", "which", "as", "by", "this", "for", "it", "on", "from", "is", "be", "at", "who", "their", "an", "but", "not", "would", "has", "been", "they", "into", "after", "when")
    private val frWords = setOf("le", "la", "les", "des", "et", "est", "une", "un", "du", "qui", "que", "dans", "pour", "il", "sur", "au", "avec", "se", "sa", "son", "ses", "ce", "aux", "par", "pas", "plus", "lui", "elle", "ne", "à", "l", "d", "c", "qu", "s", "j", "n", "était", "sont", "leur", "mais", "comme", "été", "fait", "cette")

    private fun junk(l: String) = l.isEmpty() || l.all { it.isDigit() || it == ' ' } || l.length < 3 ||
        listOf("©", "(DR)", "Photo", "De g. à dr", "Deg.àdr", "from left to right", "fromlefttoright", "►", "Translation:", "Médiathèque", "Dist. RMN", "Grand Palais").any { it in l } ||
        l == "REINHARDT" || l == "Django" || romanRe.matches(l) ||
        l.split(' ').let { w -> w.size >= 4 && w.count { it.length == 1 } >= w.size * 0.7 } // "R E I N H A R D T"

    private fun languageLines(ls: List<String>, want: Int): List<String> {
        val out = ArrayList<String>()
        var lang = 0 // +1 English, -1 French
        for (l in ls) {
            if (junk(l)) continue
            val words = l.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
            val en = words.count { it in enWords }
            val fr = words.count { it in frWords }
            val squashed = squash(l)
            val enS = if (words.size <= 2 && l.length > 30) listOf("the", "and", "was", "with", "which").count { it in squashed } else 0
            val frS = if (words.size <= 2 && l.length > 30) listOf("les", "dans", "était", "avec", "qui").count { it in squashed } else 0
            val score = (en + enS) - (fr + frS)
            if (score >= 2 || (lang == 0 && score >= 1)) lang = 1 else if (score <= -2 || (lang == 0 && score <= -1)) lang = -1
            if (lang == want) out += l
        }
        return out
    }

    /** Lines back into paragraphs; headings on their own. */
    private fun paragraphs(ls: List<String>): String {
        val typical = ls.map { it.length }.sorted().let { if (it.isEmpty()) 60 else it[it.size * 3 / 4] }
        val sb = StringBuilder()
        var line = StringBuilder()
        fun flush() { if (line.isNotBlank()) { sb.append(line.toString().replace(Regex("\\s+"), " ").trim()).append("\n\n") }; line = StringBuilder() }
        for (l in ls) {
            if (isCaps(l) && l.split(' ').size <= 7) { flush(); line.append(titleCase(l)); flush(); continue }
            if (line.isNotEmpty()) {
                if (line.endsWith("-") && l.firstOrNull()?.isLowerCase() == true) line.setLength(line.length - 1) else line.append(' ')
            }
            line.append(l)
            val words = l.split(' ')
            if ((l.last() in ".!?”»\"" && l.length < typical * 0.8) ||
                (words.size in 1..3 && words.all { w -> w.first().isUpperCase() } && l.last().isLetter())) flush() // a signature
        }
        flush()
        return sb.toString().trim()
    }

    // ------------------------------------------------------------------ filing it with the songs

    class Song(val id: Long, val folder: String, val disc: Int, val trackNo: Int, val title: String, val secs: Int)

    class Filed(val perTrack: Map<Long, String>, val overview: Map<Long, String>, val credits: Map<Long, List<Pair<String, String>>>)

    fun norm(s: String): String {
        val d = Normalizer.normalize(s.lowercase().replace(Regex("\\bn[°º]\\s*|\\bno\\.\\s*(?=\\d)"), "no "), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        return d.replace("’", "'").replace(Regex("[^a-z0-9]"), "")
    }

    private fun squash(s: String) = norm(s)

    /** "03 - Nuages (Version 1).mp3" -> "nuagesversion1"; the core title too ("nuages"). */
    private fun songKey(t: String) = norm(t.replace(Regex("(?i)\\.(mp3|m4a|flac|wav|ogg|aac|wma|mp4)$"), "")
        .replace(Regex("^\\s*(?:\\d{1,2}[-.]\\s*)?\\d{1,3}(?:\\s*[-._)]+\\s*|\\s+)"), ""))
    private fun core(t: String) = norm(t.replace(Regex("\\([^)]*\\)"), " ").replace(Regex("(?i)\\b(take|version|alternate|alt\\.?)\\s*\\d*\\b.*$"), ""))

    private fun similar(song: String, item: Item): Boolean {
        val a = songKey(song); val b = norm(item.title)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val ca = core(song.replace(Regex("^\\s*(?:\\d{1,2}[-.]\\s*)?\\d{1,3}(?:\\s*[-._)]+\\s*|\\s+)"), "")); val cb = core(item.title)
        if (ca.length >= 3 && ca == cb) return true
        return (a.length >= 5 && b.length >= 5) && (a.startsWith(b) || b.startsWith(a))
    }

    fun match(b: Booklet, songs: List<Song>, folderDisc: (String) -> Int?): Map<Long, Item> {
        val out = HashMap<Long, Item>()
        // a whole set in one folder: go by each song's disc number instead
        val groups = songs.groupBy { it.folder }.flatMap { (f, ss) ->
            if (ss.size > 30 && ss.map { it.disc }.distinct().size > 1) ss.groupBy { it.disc }.map { (d, g) -> Triple(f, d.takeIf { it > 0 }, g) }
            else listOf(Triple(f, folderDisc(f) ?: ss.map { it.disc }.filter { it > 0 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key, ss))
        }
        for ((_, hint, ss) in groups) {
            // which disc is this? the one whose tunes these are (the folder's number helps decide)
            val scored = b.discs.values.map { d ->
                val hits = ss.count { s -> d.items.any { similar(s.title, it) } }
                d to hits + (if (hint == d.n) 3 else 0) + (if (hint == d.n && ss.size == d.items.size) 2 else 0)
            }.sortedByDescending { it.second }
            val (disc, score) = scored.firstOrNull() ?: continue
            if (score < 2 && hint != disc.n) continue
            val used = HashSet<Item>()
            // by number when the title agrees (or the file has no real title), otherwise by title
            for (s in ss.sortedBy { it.trackNo }) {
                val byNo = disc.items.firstOrNull { it.n == s.trackNo && it !in used }
                val pick = when {
                    byNo != null && similar(s.title, byNo) -> byNo
                    else -> disc.items.firstOrNull { it !in used && similar(s.title, it) && (it.n == s.trackNo || disc.items.none { o -> o !in used && o.n == s.trackNo && similar(s.title, o) }) }
                        ?: byNo?.takeIf { !looksTitled(s.title, disc) && closeLength(s.secs, it) }
                } ?: continue
                used += pick
                out[s.id] = pick
            }
        }
        return out
    }

    /** Has the file a title of its own that isn't any tune on this disc? (then a number alone isn't enough) */
    private fun looksTitled(t: String, d: Disc): Boolean {
        val k = songKey(t)
        if (k.isEmpty() || Regex("^(track|piste|audiotrack|untitled)?\\d*$").matches(k)) return false
        return d.items.none { similar(t, it) }
    }

    private fun closeLength(secs: Int, it: Item): Boolean {
        val d = it.duration ?: return true
        val (m, s) = d.split(':').map { x -> x.toIntOrNull() ?: 0 }
        return secs <= 0 || kotlin.math.abs(m * 60 + s - secs) <= 10
    }

    /** The notes for each matched song, and what goes with each disc (its volume's essays and the box's intro). */
    fun file(b: Booklet, matched: Map<Long, Item>, fr: Boolean = false): Filed {
        val vt = if (fr && b.volumeTextFr.isNotEmpty()) b.volumeTextFr else b.volumeText
        val intro = if (fr && b.introFr.isNotBlank()) b.introFr else b.intro
        fun L(en: String, f: String) = if (fr) f else en
        val sentences = vt.mapValues { (_, t) -> sentencesOf(t) }
        val introSentences = sentencesOf(intro)
        val all = b.items
        val perTrack = HashMap<Long, String>()
        val credits = HashMap<Long, List<Pair<String, String>>>()
        val discOverview = HashMap<Int, String>()
        val introText = intro.takeIf { it.isNotBlank() }?.let { L("About the box set", "À propos du coffret") + "\n\n" + it }
        for ((id, it) in matched) {
            val disc = b.discs[it.disc]
            val vol = volumeOf(it.disc)
            val parts = ArrayList<String>()
            parts += buildString {
                append(titleCase(it.title))
                it.duration?.let { d -> append(" · $d") }
                append("\nCD ${it.disc}")
                disc?.let { d -> discName(d, fr) }?.takeIf { n -> n.isNotBlank() }?.let { n -> append(" “$n”") }
                append(L(", track ${it.n}", ", plage ${it.n}"))
                when (it.tag) {
                    "BONUS" -> append(L(" · bonus track", " · titre bonus"))
                    "ALTERNATE TAKE", "ALTERNATE TAKES" -> append(L(" · alternate take", " · prise alternative"))
                    "INÉDIT", "INEDIT" -> append(L(" · previously unreleased", " · inédit"))
                }
                it.extra?.let { e -> append(" · " + if (fr && e == "alternate take") "prise alternative" else e) }
            }
            it.composers?.let { c -> parts += L("Written by ", "Composé par ") + c }
            it.session?.let { se ->
                val where = listOfNotNull(place(se, fr), date(se, fr)).joinToString(", ")
                if (where.isNotBlank()) parts += L("Recorded ", "Enregistré : ") + where + (label(se, fr)?.let { l -> " ($l)" } ?: "")
                val p0 = personnel(se, fr)
                if (p0.isNotBlank()) {
                    var p = p0
                    if ('*' in p0) p += if (it.stars > 0) L("\n(the parts marked * are on this track)", "\n(les parties marquées * sont sur cette plage)")
                        else L("\n(the parts marked * are on other tracks from this session)", "\n(les parties marquées * sont sur d’autres plages de cette séance)")
                    parts += p
                }
                credits(it, fr).takeIf { c -> c.size >= 2 }?.let { c -> credits[id] = c }
            }
            val said = mentions(it.title, sentences[vol?.n ?: -1].orEmpty()).ifEmpty { mentions(it.title, introSentences) }
            if (said.isNotEmpty()) parts += L("From the booklet: ", "D’après le livret : ") + said.joinToString(" ")
            val c = core(it.title)
            val others = all.filter { o -> o !== it && c.length >= 3 && core(o.title) == c }
            if (others.isNotEmpty()) parts += L("Also in this set: ", "Aussi dans ce coffret : ") + others.take(10).joinToString("; ") { o ->
                "CD ${o.disc} #${o.n}" + (o.session?.let { se -> listOfNotNull(place(se, fr)?.substringAfterLast('/')?.substringBefore(" ("), se.dateRaw?.let { d -> Regex("19\\d\\d").find(d)?.value })
                    .joinToString(" ").takeIf { x -> x.isNotBlank() }?.let { x -> " ($x)" } } ?: "")
            } + if (others.size > 10) "…" else ""
            perTrack[id] = parts.joinToString("\n\n")
            discOverview.getOrPut(it.disc) {
                buildString {
                    append(vol?.let { v -> if (fr) v.titleFr else v.title } ?: "The Genius of Django")
                    append("\n\nCD ${it.disc}")
                    disc?.let { d -> discName(d, fr) }?.takeIf { n -> n.isNotBlank() }?.let { n -> append(" · “$n”") }
                    disc?.years?.takeIf { y -> y.isNotBlank() }?.let { y -> append(" · $y") }
                    disc?.let { d ->
                        val n = d.items.mapNotNull { x -> x.session }.distinct().size
                        if (n > 0) append(" · $n " + if (n == 1) L("session", "séance") else L("sessions", "séances"))
                    }
                    vt[vol?.n]?.takeIf { t -> t.isNotBlank() }?.let { t -> append("\n\n").append(t) }
                    introText?.let { t -> append("\n\n").append(t) }
                }
            }
        }
        val overview = matched.mapValues { (_, it) -> discOverview[it.disc].orEmpty() }
        return Filed(perTrack, overview, credits)
    }

    private fun sentencesOf(t: String) = t.split(Regex("\\n\\s*\\n")).flatMap { p ->
        p.split(Regex("(?<=[.!?…])\\s+(?=[\\p{Lu}“\"(])"))
    }.map { it.trim() }.filter { it.length in 30..500 && !it.first().isLowerCase() }

    private val tooCommon = setOf("blues", "swing", "stop", "tears", "marie", "louise", "mike", "liza", "dinah", "shine", "vette", "chicago",
        "solitude", "improvisation", "impromptu", "symphonie", "lover", "margie", "rosetta", "avalon", "mabel", "coquette", "evelyne", "brazil", "nagasaki", "charleston", "festival", "webster", "daphne")

    private fun mentions(title: String, ss: List<String>): List<String> {
        val t = titleCase(title.replace(Regex("\\s*\\([^)]*\\)\\s*"), " ").trim())
        val k = norm(t)
        if (k.length < 5 || k in tooCommon) return emptyList()
        val re = Regex("(?<!\\p{L})" + Regex.escape(t).replace("\\ ", "\\s+") + "(?!\\p{L})", RegexOption.IGNORE_CASE)
        return ss.filter { s -> re.findAll(s).any { m -> m.value.any { c -> c.isLowerCase() } } }.distinct().take(2)
    }
}
