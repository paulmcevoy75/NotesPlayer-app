package com.clickwheel.app

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.clickwheel.app.meta.Text
import com.clickwheel.app.rec.RecMode
import com.clickwheel.app.rec.RecordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * PDFs kept with artists and albums, and Annotate (spoken notes on a song).
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

/** Your spoken notes on a song, in song order. */
fun AppViewModel.notesFor(trackId: Long) = g.annotations.notes(trackId)

/** Hold an artist or album › Load PDF…: pick a PDF (from the phone, Drive, Downloads…) to keep with it. */
fun AppViewModel.loadPdfFor(owner: String, label: String) {
    closeMenus()
    pendingAttach = owner to label
    pdfRequests.tryEmit(Unit)
}

/** The Genius of Django booklet (offered when the box set turns up). */
fun AppViewModel.pdfStart() {
    closeMenus()
    pendingAttach = null
    pdfRequests.tryEmit(Unit)
}

fun AppViewModel.onPdfPicked(uri: Uri?) {
    val target = pendingAttach
    pendingAttach = null
    uri ?: return
    if (pdfWork.value != null) { toast("Still reading a PDF…"); return }
    val name = runCatching {
        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.replace(Regex("(?i)\\.pdf$"), "") ?: "PDF"
    pdfWork.value = "Opening $name…"
    viewModelScope.launch {
        try {
            val owner = target?.first ?: com.clickwheel.app.data.AttachedPdfs.DJANGO_SET
            val p = withContext(Dispatchers.IO) { g.pdfs.attach(owner, uri, name) }
            if (p == null) { toast("Couldn't open that PDF"); return@launch }
            // The Genius of Django booklet: read on the phone, its notes filed with every song of the set,
            // and the PDF itself kept with every album of the set
            val maybeDjango = target == null || Text.norm(target.second + " " + name).contains("django")
            if (maybeDjango) {
                val bytes = withContext(Dispatchers.IO) { runCatching { g.pdfs.file(p).readBytes() }.getOrNull() }
                val first = bytes?.let { withContext(Dispatchers.IO) { com.clickwheel.app.data.PdfText.pages(app, it, firstPages = 6) } }
                if (bytes != null && first != null && com.clickwheel.app.meta.DjangoBooklet.looksLike(first.joinToString("\n"))) {
                    if (owner != com.clickwheel.app.data.AttachedPdfs.DJANGO_SET) {
                        g.pdfs.remove(p.id)
                        withContext(Dispatchers.IO) { g.pdfs.attach(com.clickwheel.app.data.AttachedPdfs.DJANGO_SET, uri, name) }
                    }
                    pdfWork.value = if (french) "Lecture du livret…" else "Reading the booklet…"
                    runCatching { readDjangoBooklet(bytes) }
                    return@launch
                }
            }
            if (target == null) {
                g.pdfs.remove(p.id)
                toast("That isn't The Genius of Django booklet – to keep a PDF with an artist or album, hold it › Load PDF…")
                return@launch
            }
            toast("“$name” is kept with ${target.second} – open it under PDFs")
        } finally { pdfWork.value = null }
    }
}

/** The PDFs kept with an artist (and, for a box set's artist or album, the set's booklet). */
fun AppViewModel.pdfsForArtist(artist: String): List<com.clickwheel.app.data.AttachedPdf> {
    val lib = library.value
    val own = g.pdfs.of(com.clickwheel.app.data.AttachedPdfs.artistOwner(artist))
    val set = if (lib.albumsOf(artist).any { al -> al.tracks.any { isBoxSetSong(it) } }) g.pdfs.of(com.clickwheel.app.data.AttachedPdfs.DJANGO_SET) else emptyList()
    return own + set
}

fun AppViewModel.pdfsForAlbum(al: AlbumEntry): List<com.clickwheel.app.data.AttachedPdf> {
    val own = g.pdfs.of(com.clickwheel.app.data.AttachedPdfs.albumOwner(al.key))
    val set = if (al.tracks.any { isBoxSetSong(it) }) g.pdfs.of(com.clickwheel.app.data.AttachedPdfs.DJANGO_SET) else emptyList()
    return own + set
}

internal fun AppViewModel.pdfListItems(list: List<com.clickwheel.app.data.AttachedPdf>): List<MenuItem> = list.map { p ->
    MenuItem(p.name, "${com.clickwheel.app.data.AttachedPdfs.pageCount(g.pdfs.file(p))} pages · hold to remove", longAction = {
        showMenu("Remove “${p.name}”?", listOf(
            MenuItem("Cancel", null, chevron = false) { closeMenus() },
            MenuItem("Remove the PDF", "only NotesPlayer's copy – your original isn't touched", chevron = false) {
                g.pdfs.remove(p.id); closeMenus(); toast("Removed")
            },
        ))
    }) { push(Screen.PdfView(p.id)) }
}

fun AppViewModel.pdfById(id: String) = g.pdfs.byId(id)

fun AppViewModel.pdfFile(p: com.clickwheel.app.data.AttachedPdf) = g.pdfs.file(p)

fun AppViewModel.openAnnotate() {
    if (currentTrack() == null) { toast("Play a song first"); return }
    stack.remove(Screen.Annotate)
    push(Screen.Annotate)
}

/** ● in Annotate: the music stops and it listens; ● again (or ▶❚❚) and the words are added to the song's notes. */
internal fun AppViewModel.annotateStart() {
    val d = currentTrack() ?: run { toast("Play a song first"); return }
    if (g.recorder.isActive || recBusy.value != null || annotateBusy.value != null) { toast("Still busy with the last recording…"); return }
    if (!hasMic()) { pendingAnnotate = true; micRequests.tryEmit(Unit); return }
    val p = player() ?: return
    p.pause()
    annotating = d.t.id to p.currentPosition
    g.recorder.start(RecMode.VOICE, split = false)
    if (!g.recorder.isActive) {
        annotating = null
        toast(recState.value.error ?: "Couldn't start recording")
        return
    }
    annotateNow.value = true
    RecordService.start(app, "Note on ${d.title}")
    toast("● Say your note – press ● again when you're done")
}

internal fun AppViewModel.annotateStop() {
    val (id, at) = annotating ?: return
    annotating = null
    annotateNow.value = false
    annotateBusy.value = "Writing down your note…"
    g.scope.launch {
        try {
            val take = withContext(Dispatchers.IO) { g.recorder.stop() }
            withContext(Dispatchers.Main) { player()?.play() }
            if (take == null) { toast("Nothing was recorded"); return@launch }
            val heard = runCatching { g.transcriber.transcribe(take.pcm16, 0, take.durationMs) }.getOrNull()
            val text = (heard as? com.clickwheel.app.rec.Transcriber.Outcome.Text)?.text?.trim().orEmpty()
            val note = if (text.isNotBlank()) text else {
                // keep the sound so nothing is lost: it's saved as a voice memo
                val why = (heard as? com.clickwheel.app.rec.Transcriber.Outcome.Failed)?.why ?: "no words recognised"
                val saved = runCatching { withContext(Dispatchers.IO) { g.saver.save(take) { annotateBusy.value = it } } }.getOrNull()
                memoList.value = g.saver.memos()
                "(couldn't write the words down – $why" + (saved?.memo?.let { "; the recording is in Voice Memos as “${it.title}”" } ?: "") + ")"
            }
            g.annotations.add(id, com.clickwheel.app.data.Note(at, note, System.currentTimeMillis()))
            val d = library.value.byId[id]
            if (d != null) withContext(Dispatchers.IO) { g.annotations.export(id, d.title, d.artist, d.album) }
            toast("Note added at ${com.clickwheel.app.data.Annotations.clock(at)}")
        } finally {
            RecordService.stop(app)
            annotateBusy.value = null
        }
    }
}

internal fun AppViewModel.annotateItems(): List<MenuItem> {
    val d = currentTrack() ?: return listOf(MenuItem("Nothing playing", "play a song, then hold the wheel in Now Playing", chevron = false))
    val pos = player()?.currentPosition ?: 0L
    val notes = g.annotations.notes(d.t.id)
    fun clock(ms: Long) = com.clickwheel.app.data.Annotations.clock(ms)
    return buildList {
        annotateBusy.value?.let { add(MenuItem("Working…", it, chevron = false)) }
        if (annotating != null) add(MenuItem("● Listening… press ● when you're done", "your note goes at ${clock(annotating!!.second)}", chevron = false) { annotateStop() })
        else add(MenuItem("● Add a Note at ${clock(pos)}", "stops the music and listens · or just press ●", chevron = false) { annotateStart() })
        notes.forEach { n ->
            add(MenuItem("${clock(n.atMs)}  ${n.text}", "press to play from here · hold to delete", chevron = false, longAction = {
                showMenu("Delete this note?", listOf(
                    MenuItem("Cancel", null, chevron = false) { closeMenus() },
                    MenuItem("Delete the Note at ${clock(n.atMs)}", n.text.take(60), chevron = false) {
                        g.annotations.remove(d.t.id, n.madeAt); closeMenus()
                        viewModelScope.launch(Dispatchers.IO) { g.annotations.export(d.t.id, d.title, d.artist, d.album) }
                    },
                ))
            }) { player()?.let { it.seekTo(n.atMs); it.play() } })
        }
        if (notes.isNotEmpty()) {
            val text = g.annotations.text(d.t.id, d.title, d.artist, d.album)
            add(MenuItem("Copy the Notes", "${notes.size} note${if (notes.size == 1) "" else "s"}, in song order", chevron = false) { copyText(d.title, text) })
            add(MenuItem("Share the Notes…", "also in Documents › NotesPlayer › Annotations", chevron = false) { shareText("Notes on ${d.title}", text) })
        }
        add(MenuItem("Song Options…", "playlists, tags, share, file info, delete") { nowPlayingMenu() })
    }
}

internal fun AppViewModel.annotatedItems(): List<MenuItem> {
    val lib = library.value
    return g.annotations.songs().mapNotNull { id -> lib.byId[id]?.let { it to g.annotations.notes(id).size } }
        .sortedBy { it.first.title.lowercase() }
        .map { (d, n) ->
            MenuItem(d.title, "${d.artist} · $n note${if (n == 1) "" else "s"}", trackId = d.t.id) { playInAlbum(d); openAnnotate() }
        }.ifEmpty { listOf(MenuItem("No notes yet", "hold the wheel in Now Playing, then press ●", chevron = false)) }
}
