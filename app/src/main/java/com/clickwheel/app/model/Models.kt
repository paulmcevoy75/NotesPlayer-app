package com.clickwheel.app.model

import android.net.Uri

/** An audio file as Android's media library sees it. */
data class Track(
    val id: Long,
    val uri: Uri,
    val fileName: String,
    val folder: String,
    val path: String?,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNo: Int,
    val discNo: Int,
    val year: Int,
    val durationMs: Long,
    val mime: String,
    /** When the file arrived on the phone (seconds since 1970), for Recently Added. */
    val addedAt: Long = 0,
    /** The file is marked as part of a compilation (an album by various artists). */
    val compilation: Boolean = false,
    /** When the file itself was last changed (seconds since 1970). */
    val modifiedAt: Long = 0,
)

data class Credit(val name: String, val role: String)

/** Everything we learned about one file. Stored as JSON in the app's private storage. */
data class TrackInfo(
    val trackId: Long,
    val releaseId: String,
    val recordingId: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val trackNumber: Int,
    val trackTotal: Int,
    val discNumber: Int,
    val discTotal: Int,
    val year: String,
    val genre: String,
    val confidence: Double,
    val performers: List<Credit> = emptyList(),
    val writers: List<Credit> = emptyList(),
    val otherCredits: List<Credit> = emptyList(),
    val recordingNotes: List<String> = emptyList(),
    val workTitle: String? = null,
    val wikiTitle: String? = null,
    val wikiSummary: String? = null,
    val wikiUrl: String? = null,
    val tagsWritten: Boolean = false,
    /** How it was identified: "fingerprint", "album", "album (by length)" or "name". */
    val source: String = "",
)

data class AlbumInfo(
    val releaseId: String,
    val releaseGroupId: String?,
    val title: String,
    val artist: String,
    val artistId: String?,
    val date: String,
    val label: String,
    val country: String,
    val format: String,
    val genres: List<String>,
    val coverUrl: String?,
    val credits: List<Credit>,
    val wikiTitle: String?,
    val wikiSummary: String?,
    val wikiUrl: String?,
    val infobox: List<Pair<String, String>>,
    val personnel: List<String>,
    val artistWikiTitle: String?,
    val artistWikiSummary: String?,
    val artistWikiUrl: String?,
    /** Titles of the individual discs of a box set, by disc number ("Les Débuts – 1934-1935"). */
    val discTitles: Map<Int, String> = emptyMap(),
    /** false when identified quickly; Wikipedia notes are fetched when the liner notes are first opened. */
    val wikiChecked: Boolean = true,
)
