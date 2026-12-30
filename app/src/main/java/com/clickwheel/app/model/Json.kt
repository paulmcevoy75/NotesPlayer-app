package com.clickwheel.app.model

import org.json.JSONArray
import org.json.JSONObject

// ---- small org.json helpers used everywhere ----

fun JSONObject.s(k: String): String = if (has(k) && !isNull(k)) optString(k, "") else ""
fun JSONObject.sOrNull(k: String): String? = s(k).ifBlank { null }
fun JSONObject.obj(k: String): JSONObject? = if (has(k) && !isNull(k)) optJSONObject(k) else null
fun JSONObject.arr(k: String): JSONArray = (if (has(k) && !isNull(k)) optJSONArray(k) else null) ?: JSONArray()
fun JSONObject.longOrNull(k: String): Long? = if (has(k) && !isNull(k)) optLong(k) else null
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { optString(it, null) }

private fun List<Credit>.toJson() = JSONArray().also { a ->
    forEach { a.put(JSONObject().put("name", it.name).put("role", it.role)) }
}

private fun JSONArray.credits() = objects().map { Credit(it.s("name"), it.s("role")) }
private fun List<String>.toJsonArray() = JSONArray().also { a -> forEach { a.put(it) } }

fun TrackInfo.toJson(): JSONObject = JSONObject()
    .put("trackId", trackId).put("releaseId", releaseId).put("recordingId", recordingId)
    .put("title", title).put("artist", artist).put("album", album).put("albumArtist", albumArtist)
    .put("trackNumber", trackNumber).put("trackTotal", trackTotal)
    .put("discNumber", discNumber).put("discTotal", discTotal)
    .put("year", year).put("genre", genre).put("confidence", confidence)
    .put("performers", performers.toJson()).put("writers", writers.toJson())
    .put("otherCredits", otherCredits.toJson()).put("recordingNotes", recordingNotes.toJsonArray())
    .put("workTitle", workTitle).put("wikiTitle", wikiTitle).put("wikiSummary", wikiSummary)
    .put("wikiUrl", wikiUrl).put("tagsWritten", tagsWritten).put("source", source)

fun trackInfoFromJson(o: JSONObject) = TrackInfo(
    trackId = o.optLong("trackId"),
    releaseId = o.s("releaseId"),
    recordingId = o.s("recordingId"),
    title = o.s("title"),
    artist = o.s("artist"),
    album = o.s("album"),
    albumArtist = o.s("albumArtist"),
    trackNumber = o.optInt("trackNumber"),
    trackTotal = o.optInt("trackTotal"),
    discNumber = o.optInt("discNumber", 1),
    discTotal = o.optInt("discTotal", 1),
    year = o.s("year"),
    genre = o.s("genre"),
    confidence = o.optDouble("confidence", 0.0),
    performers = o.arr("performers").credits(),
    writers = o.arr("writers").credits(),
    otherCredits = o.arr("otherCredits").credits(),
    recordingNotes = o.arr("recordingNotes").strings(),
    workTitle = o.sOrNull("workTitle"),
    wikiTitle = o.sOrNull("wikiTitle"),
    wikiSummary = o.sOrNull("wikiSummary"),
    wikiUrl = o.sOrNull("wikiUrl"),
    tagsWritten = o.optBoolean("tagsWritten"),
    source = o.s("source"),
)

fun AlbumInfo.toJson(): JSONObject = JSONObject()
    .put("releaseId", releaseId).put("releaseGroupId", releaseGroupId)
    .put("title", title).put("artist", artist).put("artistId", artistId)
    .put("date", date).put("label", label).put("country", country).put("format", format)
    .put("genres", genres.toJsonArray()).put("coverUrl", coverUrl).put("credits", credits.toJson())
    .put("wikiTitle", wikiTitle).put("wikiSummary", wikiSummary).put("wikiUrl", wikiUrl)
    .put("infobox", JSONArray().also { a -> infobox.forEach { a.put(JSONArray().put(it.first).put(it.second)) } })
    .put("personnel", personnel.toJsonArray())
    .put("artistWikiTitle", artistWikiTitle).put("artistWikiSummary", artistWikiSummary)
    .put("artistWikiUrl", artistWikiUrl)
    .put("discTitles", JSONObject().also { o -> discTitles.forEach { (k, v) -> o.put(k.toString(), v) } })
    .put("wikiChecked", wikiChecked)

fun albumInfoFromJson(o: JSONObject) = AlbumInfo(
    releaseId = o.s("releaseId"),
    releaseGroupId = o.sOrNull("releaseGroupId"),
    title = o.s("title"),
    artist = o.s("artist"),
    artistId = o.sOrNull("artistId"),
    date = o.s("date"),
    label = o.s("label"),
    country = o.s("country"),
    format = o.s("format"),
    genres = o.arr("genres").strings(),
    coverUrl = o.sOrNull("coverUrl"),
    credits = o.arr("credits").credits(),
    wikiTitle = o.sOrNull("wikiTitle"),
    wikiSummary = o.sOrNull("wikiSummary"),
    wikiUrl = o.sOrNull("wikiUrl"),
    infobox = (0 until o.arr("infobox").length()).mapNotNull {
        val p = o.arr("infobox").optJSONArray(it) ?: return@mapNotNull null
        p.optString(0) to p.optString(1)
    },
    personnel = o.arr("personnel").strings(),
    artistWikiTitle = o.sOrNull("artistWikiTitle"),
    artistWikiSummary = o.sOrNull("artistWikiSummary"),
    artistWikiUrl = o.sOrNull("artistWikiUrl"),
    wikiChecked = if (o.has("wikiChecked")) o.optBoolean("wikiChecked") else true,
    discTitles = o.obj("discTitles")?.let { d -> d.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to d.s(k) } }.filter { it.second.isNotBlank() }.toMap() }.orEmpty(),
)
