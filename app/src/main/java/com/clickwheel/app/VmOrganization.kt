package com.clickwheel.app

import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.viewModelScope
import com.clickwheel.app.AppViewModel.SaveItem
import com.clickwheel.app.AppViewModel.WriteOp
import com.clickwheel.app.data.LinerNotes
import com.clickwheel.app.meta.AcoustIdKeyException
import com.clickwheel.app.meta.NameParser
import com.clickwheel.app.meta.Text
import com.clickwheel.app.model.AlbumInfo
import com.clickwheel.app.model.Track
import com.clickwheel.app.model.TrackInfo
import com.clickwheel.app.model.arr
import com.clickwheel.app.model.objects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Organization: the clean start, putting original tags back, Why Here?, liner notes, the Django booklet, Discogs.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

/** A folder chosen with the system picker: its files join the library. */
fun AppViewModel.onFolderPicked(uri: Uri?) {
    uri ?: return
    val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return
    val rel = docId.substringAfter(':', "").trim('/').let { if (it.isBlank()) "" else "$it/" }
    if (rel.isBlank()) { toast("Pick a folder inside the phone's storage (not the whole drive)"); return }
    prefs.addExtraFolder(rel)
    prefs.hidden.value.filter { it.startsWith(rel) || rel.startsWith(it) }.forEach { prefs.unhideFolder(it) }
    toast("Adding ${rel.trimEnd('/').substringAfterLast('/')}…")
    viewModelScope.launch {
        tracks.value = runCatching { g.library.scan() }.getOrDefault(tracks.value)
        delay(800) // let the library rebuild
        val fs = library.value.folders.map { it.folder }.filter { it.startsWith(rel) }
        if (fs.isEmpty()) { toast("No music found in that folder"); return@launch }
        toast("${fs.size} folder(s) added")
    }
}

fun AppViewModel.djangoEggAnswer(yes: Boolean) { djangoEgg.value = false; if (yes) pdfStart() }

internal fun AppViewModel.bookletFile() = java.io.File(app.filesDir, "django_booklet.json")

internal fun AppViewModel.isBoxSetSong(d: DTrack) = isOpen(d.t) || Text.norm(d.album).replace(" ", "").contains("geniusofdjango")

/** Reads the booklet's text, keeps it (so songs of the set added later get their notes), files it with the songs. */
internal suspend fun AppViewModel.readDjangoBooklet(bytes: ByteArray): Boolean {
    val pages = withContext(Dispatchers.IO) { com.clickwheel.app.data.PdfText.pages(app, bytes) } ?: return false
    val b = withContext(Dispatchers.Default) { com.clickwheel.app.meta.DjangoBooklet.parse(pages) }
    if (!b.ok) return false
    withContext(Dispatchers.IO) { bookletFile().writeText(org.json.JSONArray(pages).toString()) }
    booklet = b
    val n = attachBooklet(b)
    prefs.djangoAsked.set(true)
    toast(when {
        n > 0 && french -> "Le livret de The Genius of Django est rangé avec $n morceaux – voir Infos (ⓘ)"
        n > 0 -> "The Genius of Django booklet: notes filed with $n songs – see Song Info (ⓘ)"
        french -> "Livret gardé – ses notes apparaîtront dès que les dossiers du coffret seront sur le téléphone"
        else -> "Booklet kept – its notes will appear as soon as the box set's folders are on the phone"
    })
    return true
}

/** Matches the set's songs to the booklet's tracklists and files the notes; how many songs got notes. */
internal suspend fun AppViewModel.attachBooklet(b: com.clickwheel.app.meta.DjangoBooklet.Booklet): Int = withContext(Dispatchers.Default) {
    val lib = library.value
    val all = lib.folders.map { it.folder }
    val songs = lib.songs.filter { isBoxSetSong(it) }.map { d ->
        com.clickwheel.app.meta.DjangoBooklet.Song(d.t.id, d.t.folder, d.disc, d.trackNo, d.title, (d.t.durationMs / 1000).toInt())
    }
    if (songs.isEmpty()) return@withContext 0
    val discNo = Regex("(?i)(?:\\b(?:cd|disc|disk|vol(?:ume)?)\\s*|\\s[-–]\\s*)(\\d{1,2})(?:\\s*[-–:.]|\\s*$)")
    val matched = com.clickwheel.app.meta.DjangoBooklet.match(b, songs) { f ->
        Library.series(f, all)?.second ?: discNo.find(f.trimEnd('/').substringAfterLast('/'))?.groupValues?.get(1)?.toIntOrNull()
    }
    val fr = french
    val filed = com.clickwheel.app.meta.DjangoBooklet.file(b, matched, fr)
    g.pdfNotes.putBooklet(
        com.clickwheel.app.meta.DjangoBooklet.source(fr),
        listOf(com.clickwheel.app.meta.DjangoBooklet.SOURCE, com.clickwheel.app.meta.DjangoBooklet.SOURCE_FR),
        filed.perTrack, filed.overview,
        filed.credits.mapValues { (_, l) -> l.map { (n, r) -> com.clickwheel.app.model.Credit(n, r) } },
    )
    matched.size
}

/** When the box set is (or later becomes) part of the library: the easter egg, and the booklet's notes for new songs. */
internal fun AppViewModel.watchForTheBoxSet() = viewModelScope.launch {
    library.collectLatest { lib ->
        delay(1500) // let the library settle
        val set = lib.songs.filter { isBoxSetSong(it) }
        if (set.isEmpty()) return@collectLatest
        val kept = bookletFile()
        if (!kept.exists()) {
            if (!prefs.djangoAsked.value) { prefs.djangoAsked.set(true); djangoEgg.value = true }
            return@collectLatest
        }
        val sig = set.map { it.t.id }.sorted().hashCode().toString() + (if (french) "fr" else "en")
        if (sig == prefs.bookletSig.value) return@collectLatest
        val b = booklet ?: withContext(Dispatchers.IO) {
            runCatching {
                val a = org.json.JSONArray(kept.readText())
                com.clickwheel.app.meta.DjangoBooklet.parse((0 until a.length()).map { a.getString(it) })
            }.getOrNull()
        }?.also { booklet = it } ?: return@collectLatest
        attachBooklet(b)
        prefs.bookletSig.set(sig)
    }
}

/**
 * The new tagging starts clean (6.3): everything the old engine found, guessed, renamed or was told is forgotten –
 * identifications, best guesses, "that's not it" answers, typed album names, song titles and artists, YouTube titles,
 * the saved MusicBrainz answers. Playlists, favorites, history, notes, PDFs and settings stay. The tag backups stay
 * too, so the files' original tags can be put back (see [restoreOriginalTags]).
 */
internal fun AppViewModel.cleanStartOnce() {
    if (prefs.cleanStart63.value) return
    store.clearAll()
    prefs.forgetNameChanges()
    prefs.setTrustTags(true)
    prefs.bgIdentify.set(false)
    runCatching { g.mb.clearCache() }
    prefs.cleanStart63.set(true)
}

/** The old engine only wrote tags in 2026 (this is 1 January 2026, in seconds). */
private const val OLD_ENGINE_SINCE = 1_767_225_600L

/**
 * Are this file's tags the old engine's? It's remembered by Android's file number, which stays the same when the
 * original file is copied back over the changed one – so a file last changed before 2026 has its own tags again
 * (Paul's Genius of Django: originals from 2022, some of them ignored until 6.6).
 */
internal fun AppViewModel.hasOldEngineTags(t: com.clickwheel.app.model.Track) =
    store.wasWritten(t.id) && (t.modifiedAt <= 0 || t.modifiedAt >= OLD_ENGINE_SINCE)

/** Songs whose tags the old engine changed and whose original tags are kept: they can be put back. */
fun AppViewModel.changedByOldEngine(): List<DTrack> = library.value.songs.filter { hasOldEngineTags(it.t) && store.hasBackup(it.t.id) }

/**
 * Puts back the tags files had before the old engine changed them. Android asks you first (one question for all of
 * them). Files it can't restore stay set aside: their tags aren't used until they're back.
 */
fun AppViewModel.restoreOriginalTags() {
    if (g.job?.isActive == true) { toast("Wait for the current job to finish"); return }
    val list = changedByOldEngine().mapNotNull { d -> store.backup(d.t.id)?.let { d.t to it } }
    if (list.isEmpty()) { toast("No files to put back – your tags are your own"); return }
    toast("Putting the original tags back into ${list.size} file(s)…")
    writeQueue.clear()
    list.chunked(400).forEach { writeQueue.addLast(WriteOp.Restore(it)) }
    nextWriteChunk()
}

/** Asks once, the first time the new library is ready, if there are files the old engine changed. */
internal fun AppViewModel.offerRestoreOnce() = viewModelScope.launch {
    library.first { it.songs.isNotEmpty() }
    delay(1500)
    if (prefs.restoreOffered63.value) return@launch
    val n = changedByOldEngine().size
    prefs.restoreOffered63.set(true)
    if (n == 0) return@launch
    showMenu("Put Back Your Original Tags?", listOf(
        MenuItem("Yes, Put Them Back", "$n file(s) the old tagging changed – Android will ask you to allow it", chevron = false) {
            closeMenus(); restoreOriginalTags()
        },
        MenuItem("Not Now", "their tags are ignored until then · Settings › Organization", chevron = false) { closeMenus() },
    ))
}

/** Why a song is filed where it is: every decision, in plain words. */
fun AppViewModel.whySong(d: DTrack) {
    val lines = library.value.why(d.t.id)
    showMenu("Why Here?", listOf(MenuItem("${d.album} – ${d.albumArtist}", d.t.folder + d.t.fileName, chevron = false)) +
        lines.map { l -> MenuItem(l.substringBefore(": "), l.substringAfter(": ", ""), chevron = false) })
}

fun AppViewModel.whyAlbum(al: AlbumEntry) {
    showMenu("Why Here?", listOf(MenuItem(al.title, "${al.tracks.size} song(s) in ${al.folder}", chevron = false)) +
        al.why.split('\n').filter { it.isNotBlank() }.map { l -> MenuItem(l.substringBefore(": "), l.substringAfter(": ", ""), chevron = false) })
}

/** A song's name in lists, with a ★ when it's a favorite. */
fun AppViewModel.songLabel(d: DTrack) = if (d.t.id in prefs.favorites.value) "${d.title}  ★" else d.title

fun AppViewModel.notes(s: Screen.Notes): NotesData {
    val track = s.trackId?.let { store.track(it) }
    val album = store.album(s.releaseId ?: track?.releaseId)
    val file = s.trackId?.let { library.value.byId[it] }
    val albumTracks = if (track == null && album != null)
        library.value.songs.mapNotNull { it.info }.filter { it.releaseId == album.releaseId }
            .sortedWith(compareBy({ it.discNumber }, { it.trackNumber }))
    else emptyList()
    val anyId = s.trackId ?: albumTracks.firstOrNull()?.trackId
        ?: library.value.songs.firstOrNull { it.info?.releaseId != null && it.info.releaseId == album?.releaseId }?.t?.id
    return NotesData(track, album, file, albumTracks,
        s.trackId?.let { g.pdfNotes.forTrack(it) }.orEmpty(), anyId?.let { g.pdfNotes.overviewFor(it) }.orEmpty(),
        s.trackId?.let { g.pdfNotes.creditsFor(it) }.orEmpty(), french,
        s.trackId?.let { g.annotations.notes(it) }.orEmpty())
}

fun AppViewModel.stopWork() {
    g.job?.cancel()
}

internal fun AppViewModel.runAfterWrites() {
    val next = afterWrites ?: return
    afterWrites = null
    // after the write job has finished
    viewModelScope.launch { g.job?.join(); next() }
}

/** Put back the tags files had before ClickWheel first changed them. */
fun AppViewModel.undoTags(folders: List<String>) {
    if (g.job?.isActive == true) { toast("Wait for the current job to finish"); return }
    val lib = library.value
    val list = folders.flatMap { lib.byFolder[it]?.tracks.orEmpty() }
        .mapNotNull { d -> store.backup(d.t.id)?.let { d.t to it } }
    if (list.isEmpty()) { toast("No saved originals for these files"); return }
    writeQueue.clear()
    list.chunked(400).forEach { writeQueue.addLast(WriteOp.Restore(it)) }
    nextWriteChunk()
}

fun AppViewModel.canUndo(folder: String): Boolean =
    library.value.byFolder[folder]?.tracks.orEmpty().any { store.hasBackup(it.t.id) }

internal fun AppViewModel.nextWriteChunk() {
    val op = writeQueue.removeFirstOrNull() ?: return
    if (Build.VERSION.SDK_INT >= 30) {
        awaiting = op
        val pi = MediaStore.createWriteRequest(app.contentResolver, op.tracks.map { it.uri })
        writeRequests.tryEmit(pi.intentSender)
    } else performWrite(op)
}

fun AppViewModel.onWritePermission(granted: Boolean) {
    val c = awaiting
    awaiting = null
    if (granted && c != null) performWrite(c)
    else { writeQueue.clear(); toast("Files not changed – permission declined"); runAfterWrites() }
}

internal fun AppViewModel.performWrite(op: WriteOp) {
    g.job = g.scope.launch {
        val ok = ArrayList<Long>()
        var failed = 0
        var lastError = ""
        when (op) {
            is WriteOp.Save -> {
                val covers = HashMap<String, ByteArray?>()
                for ((i, item) in op.items.withIndex()) {
                    val t = item.track
                    val info = item.info
                    g.work.value = WorkState(true, "Saving tags", t.fileName, i, op.items.size)
                    val album = store.album(info.releaseId)
                    val cover = if (prefs.embedCover.value) album?.coverUrl?.let { url ->
                        if (covers.containsKey(url)) covers[url] else g.http.bytes(url).also { covers[url] = it }
                    } else null
                    // Only back up tags that are genuinely the file's own (not an earlier ClickWheel save).
                    val saveOriginal: (Map<String, String>) -> Unit = { m -> store.saveBackupIfMissing(t.id, m) }
                    val backup = if (store.wasWritten(t.id)) null else saveOriginal
                    g.tagWriter.write(t, info, album, cover, item.replace, backup)
                        .onSuccess { ok += t.id }
                        .onFailure { failed++; lastError = it.message.orEmpty() }
                }
                store.markWritten(ok)
            }
            is WriteOp.Fields -> {
                for ((i, item) in op.items.withIndex()) {
                    val (t, fields) = item
                    g.work.value = WorkState(true, "Saving tags", t.fileName, i, op.items.size)
                    g.tagWriter.edit(t, fields)
                        .onSuccess { ok += t.id }
                        .onFailure { failed++; lastError = it.message.orEmpty() }
                }
                // what you typed is yours: these files' tags count again (even if NotesPlayer saved tags to them before)
                store.markUserTagged(ok)
            }
            is WriteOp.Restore -> {
                op.items.forEachIndexed { i, (t, original) ->
                    g.work.value = WorkState(true, "Restoring tags", t.fileName, i, op.items.size)
                    g.tagWriter.restore(t, original)
                        .onSuccess { ok += t.id }
                        .onFailure { failed++; lastError = it.message.orEmpty() }
                }
                store.markRestored(ok)
            }
        }
        val verb = if (op is WriteOp.Restore) "restored" else "updated"
        val msg = "${ok.size} file(s) $verb" + if (failed > 0) ", $failed failed ($lastError)" else ""
        g.work.value = WorkState(false, "Done", msg)
        withContext(Dispatchers.Main) {
            toast(msg)
            if (writeQueue.isNotEmpty()) nextWriteChunk()
            else { delay(1500); rescan(); runAfterWrites(); if (ok.isNotEmpty() && failed == 0) tipMoment() }
        }
    }
}

fun AppViewModel.exportFolder(folder: String) {
    val infos = library.value.byFolder[folder]?.tracks?.mapNotNull { it.info }.orEmpty()
    if (infos.isEmpty()) { toast("Identify this folder first"); return }
    viewModelScope.launch {
        var savedAt = ""
        for ((rel, ts) in infos.groupBy { it.releaseId }) {
            runCatching { LinerNotes.export(app, store.album(rel), ts) }
                .onSuccess { savedAt = it }.onFailure { toast("Couldn't save: ${it.message}"); return@launch }
        }
        toast("Saved to $savedAt")
    }
}

fun AppViewModel.exportAll() {
    val infos = library.value.songs.mapNotNull { it.info }
    if (infos.isEmpty()) { toast("Identify some music first"); return }
    viewModelScope.launch {
        var n = 0
        for ((rel, ts) in infos.groupBy { it.releaseId }) {
            if (runCatching { LinerNotes.export(app, store.album(rel), ts) }.isSuccess) n++
        }
        toast("$n liner notes saved to Documents")
    }
}

/**
 * What Discogs has on this album (its own notes, label and catalogue number, studios, styles, the artist's
 * biography): found through the album's MusicBrainz links to Discogs. Null if Discogs doesn't know it.
 */
suspend fun AppViewModel.discogsFor(a: AlbumInfo): com.clickwheel.app.meta.Discogs.Extras? {
    discogsExtras[a.releaseId]?.let { return it }
    val x = withContext(Dispatchers.IO) {
        runCatching {
            val id = if (a.releaseId.startsWith("discogs:")) a.releaseId.removePrefix("discogs:").toLongOrNull()
            else {
                val rel = g.mb.releaseFull(a.releaseId)
                g.discogs.idFromRelations(rel?.arr("relations")?.objects().orEmpty())
                    ?: a.releaseGroupId?.let { rg ->
                        g.mb.releaseGroup(rg)?.arr("relations")?.objects()?.let { g.discogs.masterFromRelations(it) }?.let { g.discogs.mainRelease(it) }
                    }
            }
            id?.let { g.discogs.extras(it) }
        }.getOrNull()
    } ?: return null
    discogsExtras[a.releaseId] = x
    return x
}

/** The full Wikipedia article behind a "Read more" link, to read inside the app. Cached while the app runs. */
suspend fun AppViewModel.article(url: String): List<Pair<String, String>>? {
    articles[url]?.let { return it }
    val title = g.wiki.titleFromUrl(url) ?: return null
    return runCatching { g.wiki.article(title) }.getOrNull()?.also { articles[url] = it }
}
