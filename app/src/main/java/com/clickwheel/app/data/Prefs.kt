package com.clickwheel.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("clickwheel", Context.MODE_PRIVATE)

    // Older versions stored "SILVER"/"BLACK" under "theme".
    private val _skin = MutableStateFlow(sp.getString("skin", null) ?: sp.getString("theme", "carbon")!!.lowercase())
    /** Id of the chosen skin (see ui/Theme.kt). */
    val skin: StateFlow<String> = _skin
    private val _clicks = MutableStateFlow(sp.getBoolean("clicks", true))
    val clicks: StateFlow<Boolean> = _clicks
    private val _replace = MutableStateFlow(sp.getBoolean("replace", true))
    /** true: overwrite existing tag values; false: only fill empty fields. */
    val replaceTags: StateFlow<Boolean> = _replace
    private val _cover = MutableStateFlow(sp.getBoolean("cover", true))
    val embedCover: StateFlow<Boolean> = _cover

    private val _acoustIdKey = MutableStateFlow(sp.getString("acoustid", "").orEmpty())
    /** Free application key from https://acoustid.org/new-application */
    val acoustIdKey: StateFlow<String> = _acoustIdKey
    private val _trustTags = MutableStateFlow(sp.getBoolean("trustTags", true))
    /** When off, existing tags are ignored and files are identified from names and sound only. */
    val trustTags: StateFlow<Boolean> = _trustTags

    fun setAcoustIdKey(k: String) { _acoustIdKey.value = k.trim(); sp.edit().putString("acoustid", k.trim()).apply() }
    private val _discogsToken = MutableStateFlow(sp.getString("discogs", "").orEmpty())
    /** Optional personal token from discogs.com/settings/developers – lets ClickWheel search Discogs. */
    val discogsToken: StateFlow<String> = _discogsToken
    fun setDiscogsToken(t: String) { _discogsToken.value = t.trim(); sp.edit().putString("discogs", t.trim()).apply() }

    fun setTrustTags(v: Boolean) { _trustTags.value = v; sp.edit().putBoolean("trustTags", v).apply() }
    fun toggleTrustTags() { _trustTags.value = !_trustTags.value; sp.edit().putBoolean("trustTags", _trustTags.value).apply() }

    private val _hidden = MutableStateFlow(sp.getStringSet("hidden", emptySet())!!.toSet())
    /** Folders (and everything under them) left out of the library. */
    val hidden: StateFlow<Set<String>> = _hidden
    fun hideFolders(fs: Collection<String>) { _hidden.value = _hidden.value + fs; sp.edit().putStringSet("hidden", _hidden.value).apply() }
    fun unhideFolder(f: String) { _hidden.value = _hidden.value - f; sp.edit().putStringSet("hidden", _hidden.value).apply() }

    private val _videoFolders = MutableStateFlow(sp.getStringSet("videoFolders", emptySet())!!.toSet())
    /** Only videos in these folders are shown. */
    val videoFolders: StateFlow<Set<String>> = _videoFolders
    fun toggleVideoFolder(f: String) {
        _videoFolders.value = if (f in _videoFolders.value) _videoFolders.value - f else _videoFolders.value + f
        sp.edit().putStringSet("videoFolders", _videoFolders.value).apply()
    }

    private val _albumNames = MutableStateFlow(
        runCatching { org.json.JSONObject(sp.getString("albumNames", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getString(it) } } }
            .getOrDefault(emptyMap())
    )
    /** Album names typed in by the user, by library album key. */
    val albumNames: StateFlow<Map<String, String>> = _albumNames
    fun renameAlbum(key: String, name: String?) {
        _albumNames.value = if (name.isNullOrBlank()) _albumNames.value - key else _albumNames.value + (key to name.trim())
        sp.edit().putString("albumNames", org.json.JSONObject(_albumNames.value).toString()).apply()
    }

    private val _songEdits = MutableStateFlow(
        runCatching {
            val o = org.json.JSONObject(sp.getString("songEdits", "{}")!!)
            o.keys().asSequence().mapNotNull { k ->
                val e = o.optJSONObject(k) ?: return@mapNotNull null
                k.toLongOrNull()?.let { it to (e.optString("t").ifBlank { null } to e.optString("a").ifBlank { null }) }
            }.toMap()
        }.getOrDefault(emptyMap())
    )
    /** Song titles and artists typed in by the user, by track id: (title, artist), either may be null. */
    val songEdits: StateFlow<Map<Long, Pair<String?, String?>>> = _songEdits
    fun editSong(id: Long, title: String?, artist: String?) {
        val t = title?.trim()?.ifBlank { null }; val a = artist?.trim()?.ifBlank { null }
        _songEdits.value = if (t == null && a == null) _songEdits.value - id else _songEdits.value + (id to (t to a))
        val o = org.json.JSONObject()
        _songEdits.value.forEach { (k, v) -> o.put(k.toString(), org.json.JSONObject().put("t", v.first ?: "").put("a", v.second ?: "")) }
        sp.edit().putString("songEdits", o.toString()).apply()
    }

    private val _songPlaces = MutableStateFlow(
        runCatching {
            val o = org.json.JSONObject(sp.getString("songPlaces", "{}")!!)
            o.keys().asSequence().mapNotNull { k ->
                val (d, n) = o.optString(k).split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
                k.toLongOrNull()?.let { it to (d to n) }
            }.toMap()
        }.getOrDefault(emptyMap())
    )
    /** Where songs go on their album (disc, track) according to its online track list, by track id. */
    val songPlaces: StateFlow<Map<Long, Pair<Int, Int>>> = _songPlaces
    fun setPlaces(places: Map<Long, Pair<Int, Int>>) = savePlaces(_songPlaces.value + places)
    fun forgetPlaces(ids: Collection<Long>) { if (ids.any { it in _songPlaces.value }) savePlaces(_songPlaces.value - ids.toSet()) }
    private fun savePlaces(m: Map<Long, Pair<Int, Int>>) {
        _songPlaces.value = m
        val o = org.json.JSONObject()
        m.forEach { (k, v) -> o.put(k.toString(), "${v.first}-${v.second}") }
        sp.edit().putString("songPlaces", o.toString()).apply()
    }

    private val _aaEdits = MutableStateFlow(
        runCatching {
            val o = org.json.JSONObject(sp.getString("aaEdits", "{}")!!)
            o.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { it to o.optString(k) } }.filter { it.second.isNotBlank() }.toMap()
        }.getOrDefault(emptyMap())
    )
    /** Album artists typed into the tag editor, by track id: they decide whose shelf the album goes on. */
    val albumArtistEdits: StateFlow<Map<Long, String>> = _aaEdits
    fun editAlbumArtist(ids: Collection<Long>, name: String?) {
        val n = name?.trim()?.ifBlank { null }
        _aaEdits.value = if (n == null) _aaEdits.value - ids.toSet() else _aaEdits.value + ids.associateWith { n }
        val o = org.json.JSONObject()
        _aaEdits.value.forEach { (k, v) -> o.put(k.toString(), v) }
        sp.edit().putString("aaEdits", o.toString()).apply()
    }

    private val _favorites = MutableStateFlow(sp.getStringSet("favorites", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet())
    /** Songs starred with the ★ key. */
    val favorites: StateFlow<Set<Long>> = _favorites
    /** A copy of a starred song was deleted: the copy that stays gets the star. */
    fun moveFavorites(to: Map<Long, Long>) {
        if (_favorites.value.none { it in to }) return
        _favorites.value = _favorites.value.map { to[it] ?: it }.toSet()
        sp.edit().putStringSet("favorites", _favorites.value.map { it.toString() }.toSet()).apply()
    }
    fun toggleFavorite(id: Long): Boolean {
        val on = id !in _favorites.value
        _favorites.value = if (on) _favorites.value + id else _favorites.value - id
        sp.edit().putStringSet("favorites", _favorites.value.map { it.toString() }.toSet()).apply()
        return on
    }

    private val _youtubeKey = MutableStateFlow(sp.getString("youtubeKey", "").orEmpty())
    /** Optional YouTube Data API key: playlists and videos are searched for what iTunes and MusicBrainz don't have. */
    val youtubeKey: StateFlow<String> = _youtubeKey
    fun setYoutubeKey(k: String) { _youtubeKey.value = k.trim(); sp.edit().putString("youtubeKey", k.trim()).apply() }

    /** track id -> the YouTube video it was found to be */
    fun youtubeVideo(id: Long): String? = sp.getString("yt_$id", null)
    fun setYoutubeVideo(id: Long, videoId: String) = sp.edit().putString("yt_$id", videoId).apply()
    /** Already searched for this song under this artist? (A new artist from the user means search again.) */
    fun youtubeChecked(id: Long, artist: String): Boolean =
        sp.contains("yt_$id") || runCatching { sp.getString("ytq_$id", null) }.getOrNull() == artist.trim().lowercase()
    fun setYoutubeChecked(id: Long, artist: String) = sp.edit().putString("ytq_$id", artist.trim().lowercase()).apply()

    /**
     * Rebuild from Zero: forget every album name, song title / artist and album artist that was saved (typed in,
     * or found on YouTube), and every YouTube search.
     */
    fun forgetNameChanges() {
        _albumNames.value = emptyMap(); _songEdits.value = emptyMap(); _aaEdits.value = emptyMap(); _songPlaces.value = emptyMap()
        val e = sp.edit().remove("albumNames").remove("songEdits").remove("aaEdits").remove("songPlaces")
        sp.all.keys.filter { it.startsWith("yt_") || it.startsWith("ytq_") }.forEach { e.remove(it) }
        e.apply()
    }

    private val _recSplit = MutableStateFlow(sp.getBoolean("recSplit", true))
    /** Recorder: cut a long music recording into songs where the music stops. */
    val recSplit: StateFlow<Boolean> = _recSplit
    private val _recPolish = MutableStateFlow(sp.getBoolean("recPolish", true))
    /** Recorder: automatic EQ and level when a recording is saved. */
    val recPolish: StateFlow<Boolean> = _recPolish
    fun toggleRecPolish() { _recPolish.value = !_recPolish.value; sp.edit().putBoolean("recPolish", _recPolish.value).apply() }

    private val _recOneTap = MutableStateFlow(sp.getBoolean("recOneTap", false))
    /** Record key: one tap starts recording (instead of a double tap). */
    val recOneTap: StateFlow<Boolean> = _recOneTap
    fun toggleRecOneTap() { _recOneTap.value = !_recOneTap.value; sp.edit().putBoolean("recOneTap", _recOneTap.value).apply() }

    private val _recInMusic = MutableStateFlow(sp.getBoolean("recInMusic", true))
    /** Show Recordings (your recordings and voice memos) in the Music menu. */
    val recInMusic: StateFlow<Boolean> = _recInMusic
    fun toggleRecInMusic() { _recInMusic.value = !_recInMusic.value; sp.edit().putBoolean("recInMusic", _recInMusic.value).apply() }


    private val _extraFolders = MutableStateFlow(sp.getStringSet("extraFolders", emptySet())!!.toSet())
    /** Folders added with Organization › Add Folder: everything playable in them is in the library. */
    val extraFolders: StateFlow<Set<String>> = _extraFolders
    fun addExtraFolder(f: String) { _extraFolders.value = _extraFolders.value + f; sp.edit().putStringSet("extraFolders", _extraFolders.value).apply() }

    fun toggleRecSplit() { _recSplit.value = !_recSplit.value; sp.edit().putBoolean("recSplit", _recSplit.value).apply() }

    // ---- small settings, each a StateFlow kept in step with storage
    inner class BoolPref(private val key: String, def: Boolean) {
        private val f = MutableStateFlow(sp.getBoolean(key, def))
        val flow: StateFlow<Boolean> = f
        val value get() = f.value
        fun set(v: Boolean) { f.value = v; sp.edit().putBoolean(key, v).apply() }
        fun toggle() = set(!f.value)
    }
    inner class StrPref(private val key: String, def: String) {
        private val f = MutableStateFlow(sp.getString(key, def) ?: def)
        val flow: StateFlow<String> = f
        val value get() = f.value
        fun set(v: String) { f.value = v; sp.edit().putString(key, v).apply() }
    }


    /** What the app opens on: "main", "artists" or "playing" (the last song, ready to go on). */
    val startScreen = StrPref("startScreen", "artists")
    /** While music plays and nothing's pressed, the main screen shows the visualizer instead of the cover. */
    val idleVisualizer = BoolPref("idleVisualizer", false)
    /** Screen goes from edge to edge (bigger videos in portrait). */
    val fullWidth = BoolPref("fullWidth", true)
    /** Videos listed folder by folder (off: one list of every video). */
    val videosInFolders = BoolPref("videosInFolders", true)
    /** Language for voice memo transcription and Wikipedia notes ("" = the phone's). */
    val language = StrPref("language", "")
    /** The box-set easter egg has been shown. */
    val djangoAsked = BoolPref("djangoAsked", false)
    /** Which songs (and language) the box-set booklet was last filed with. */
    val bookletSig = StrPref("bookletSig", "")

    /** What the ● key records: "auto", "voice" or "music". */
    val recKind = StrPref("recKind", "auto")

    // ---- playback
    /** When an album (or any list) finishes: "stop", "repeat", "next" (the artist's next album) or "favorites". */
    val albumEnd = StrPref("albumEnd", "stop")
    /** The repeat key: "off", "all" or "one". */
    val repeat = StrPref("repeat", "off")
    /** Tracks over 7 minutes carry on where you stopped them. */
    val resumeLong = BoolPref("resumeLong", true)
    /** The visualizer is offered at all (main menu, Now Playing, the idle screen). */
    val visualizerOn = BoolPref("visualizerOn", true)
    /** "Shuffle All Songs" on the main menu (hidden unless turned on in Settings › Playback). */
    val shuffleAllOn = BoolPref("shuffleAllOn", false)
    /** Keep identifying with the screen off while the phone is plugged in (asks first). */
    val bgIdentify = BoolPref("bgIdentify", false)
    /** 6.3: the old tagging engine's data has been wiped (done once). */
    val cleanStart63 = BoolPref("cleanStart63", false)
    /** 6.3: you've been asked once whether to put back the original tags the old engine changed. */
    val restoreOffered63 = BoolPref("restoreOffered63", false)
    /** Lock Mode: until when (ms since 1970, "0" = off) only the Lock Mode playlist's songs exist. */
    val lockUntil = StrPref("lockUntil", "0")
    /** YouTube's searches for today are used up: until when (ms since 1970). */
    val youtubePaused = StrPref("youtubePaused", "0")
    /** Look on GitHub once a day for a newer version; when that was last done, and the version you've been told about. */
    val updateCheck = BoolPref("updateCheck", true)
    val updateChecked = StrPref("updateChecked", "0")
    val updateTold = StrPref("updateTold", "")
    /** Which visualizer: "kaleido", "kandinsky", "strings" or "tree". */
    val vizStyle = StrPref("vizStyle", "kaleido")

    private val _ignoredVideo = MutableStateFlow(sp.getStringSet("ignoredVideo", emptySet())!!.toSet())
    /** Video folders left out (everything else is shown). */
    val ignoredVideoFolders: StateFlow<Set<String>> = _ignoredVideo
    fun setVideoFolderIgnored(f: String, ignored: Boolean) {
        _ignoredVideo.value = if (ignored) _ignoredVideo.value + f else _ignoredVideo.value - f
        sp.edit().putStringSet("ignoredVideo", _ignoredVideo.value).apply()
    }

    /** The last song played and where in it, to pick up from on the next start. */
    fun saveLast(id: Long, posMs: Long) = sp.edit().putLong("lastTrack", id).putLong("lastPos", posMs).apply()
    val lastTrack get() = sp.getLong("lastTrack", -1L)
    val lastPos get() = sp.getLong("lastPos", 0L)

    fun setSkin(id: String) { _skin.value = id; sp.edit().putString("skin", id).apply() }
    fun toggleClicks() { _clicks.value = !_clicks.value; sp.edit().putBoolean("clicks", _clicks.value).apply() }
    fun toggleReplace() { _replace.value = !_replace.value; sp.edit().putBoolean("replace", _replace.value).apply() }
    fun toggleCover() { _cover.value = !_cover.value; sp.edit().putBoolean("cover", _cover.value).apply() }
}
