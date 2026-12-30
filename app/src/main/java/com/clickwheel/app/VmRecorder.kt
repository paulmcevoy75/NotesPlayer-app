package com.clickwheel.app

import androidx.lifecycle.viewModelScope
import com.clickwheel.app.rec.RecMode
import com.clickwheel.app.rec.RecordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The ● record key: recordings, voice memos, the memo screens and selecting memos to delete.
 * Part of AppViewModel, split out by feature (AppViewModel extension functions).
 */

internal fun AppViewModel.hasMic() = androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO) ==
    android.content.pm.PackageManager.PERMISSION_GRANTED

/**
 * ● key. Double tap (or one tap, if Settings says so) starts recording and opens the recording menu.
 * While recording, one tap stops it and saves it.
 */
internal fun AppViewModel.recordKey() {
    // Annotate: ● stops the music and takes a note; ● again adds it
    if (annotating != null) { annotateStop(); return }
    if (stack.last() == Screen.Annotate && !g.recorder.isActive) { annotateStart(); return }
    if (g.recorder.isActive) { recStop(save = true); return }
    if (recBusy.value != null) { toast("Still saving the last recording…"); openRecorder(); return }
    val now = System.currentTimeMillis()
    if (prefs.recOneTap.value || now - lastRecTap < 500) {
        lastRecTap = 0; recHintJob?.cancel()
        quickMemo = false; resumeAfterMemo = false
        recStart(recKeyMode(), split = prefs.recSplit.value)
        return
    }
    lastRecTap = now
    recHintJob?.cancel()
    recHintJob = viewModelScope.launch { delay(520); toast("Double tap ● to start recording") }
}

/** From the menu: the first press arms it, the second (within 3 seconds) starts. */
internal fun AppViewModel.armOrStart(what: String, mode: RecMode) {
    val a = armed
    if (a != null && a.first == what && System.currentTimeMillis() - a.second < 3_000) {
        armed = null; quickMemo = false; resumeAfterMemo = false
        recStart(mode, split = prefs.recSplit.value)
    } else {
        armed = what to System.currentTimeMillis()
        toast("Press again to start recording")
    }
}

internal fun AppViewModel.recStart(mode: RecMode, split: Boolean) {
    if (g.recorder.isActive) return
    if (recBusy.value != null) { toast("Still saving the last recording…"); return }
    if (!hasMic()) { pendingRec = mode to split; micRequests.tryEmit(Unit); return }
    player.player()?.pause()
    g.recorder.start(mode, split)
    if (!g.recorder.isActive) {
        toast(recState.value.error ?: "Couldn't start recording")
        if (resumeAfterMemo) player.player()?.play()
        quickMemo = false; resumeAfterMemo = false
        return
    }
    RecordService.start(app, if (mode == RecMode.VOICE) "Voice memo" else "Recording")
    // the recording menu, starting at its first line
    stack.remove(Screen.Recorder)
    selection[Screen.Recorder.key] = 0
    push(Screen.Recorder)
    toast(if (quickMemo) "● Recording a memo – press ▶❚❚ when you're done" else "● Recording – tap ● to stop")
}

/** What ● records: Settings › Voice Memos & Recordings › Record Key Makes. */
internal fun AppViewModel.recKeyMode() = when (prefs.recKind.value) { "voice" -> RecMode.VOICE; "music" -> RecMode.MUSIC; else -> RecMode.AUTO }

fun AppViewModel.onMicPermission(granted: Boolean) {
    if (pendingAnnotate) { pendingAnnotate = false; if (granted) annotateStart() else toast("NotesPlayer needs the microphone to take notes"); return }
    val p = pendingRec; pendingRec = null
    if (granted && p != null) recStart(p.first, p.second)
    else if (!granted) {
        if (resumeAfterMemo) player.player()?.play()
        quickMemo = false; resumeAfterMemo = false
        toast("NotesPlayer needs the microphone to record")
    }
}

internal fun AppViewModel.recMark() {
    if (!g.recorder.isActive || recState.value.mode == RecMode.VOICE) return
    g.recorder.mark(); toast("New song starts here")
}

internal fun AppViewModel.recStop(save: Boolean) {
    if (!g.recorder.isActive || recBusy.value != null) return
    val resume = resumeAfterMemo
    quickMemo = false; resumeAfterMemo = false
    recBusy.value = if (save) "Finishing…" else "Throwing it away…"
    // leave the recording menu; saving carries on in the background
    if (stack.last() == Screen.Recorder && stack.size > 1) stack.removeAt(stack.lastIndex)
    g.scope.launch {
        if (!save) {
            withContext(Dispatchers.IO) { g.recorder.discard() }
            RecordService.stop(app); recBusy.value = null
            if (resume) withContext(Dispatchers.Main) { player.player()?.play() }
            toast("Recording thrown away")
            return@launch
        }
        val take = withContext(Dispatchers.IO) { g.recorder.stop() }
        if (resume) withContext(Dispatchers.Main) { player.player()?.play() }
        if (take == null) { recBusy.value = null; RecordService.stop(app); toast("Nothing was recorded"); return@launch }
        toast("Saving the recording…")
        // the service keeps running until it's saved, so closing the app can't lose it
        val r = runCatching { withContext(Dispatchers.IO) { g.saver.save(take) { recBusy.value = it } } }
        RecordService.stop(app)
        recBusy.value = null
        r.onSuccess { sv ->
            tipMoment()
            memoList.value = g.saver.memos()
            val where = when {
                sv.memo != null -> "Saved in Voice Memos: “${sv.memo.title}”"
                sv.titles.size > 1 -> "Saved as music: ${sv.titles.size} songs in “${sv.album}” (Music › Recordings)"
                else -> "Saved as music in Music › Recordings: “${sv.titles.firstOrNull().orEmpty()}”"
            } + (sv.note?.let { " · $it" } ?: "")
            lastSaved.value = where
            toast(where)
            withContext(Dispatchers.Main) { delay(1200); rescan() }
        }.onFailure {
            val why = "Couldn't finish saving (${it.message ?: "error"}) – the raw recording is in Music › NotesPlayer Recordings"
            lastSaved.value = why
            toast(why)
            withContext(Dispatchers.Main) { delay(1200); rescan() }
        }
    }
}

fun AppViewModel.openRecorder() { if (stack.last() != Screen.Recorder) push(Screen.Recorder) }

/** Closing the app mid-recording keeps what was recorded (saved straight away). */
fun AppViewModel.stopRecordingOnExit() { if (annotating != null) annotateStop() else if (g.recorder.isActive) recStop(save = true) }

internal fun AppViewModel.confirmThrowAway() {
    showMenu("Throw it away?", listOf(
        MenuItem("Cancel – Keep Recording", null, chevron = false) { closeMenus() },
        MenuItem("Yes, Throw It Away", "can't be undone", chevron = false) {
            closeMenus()
            showMenu("Are you sure?", listOf(
                MenuItem("Cancel", null, chevron = false) { closeMenus() },
                MenuItem("Throw Away the Recording", null, chevron = false) { closeMenus(); recStop(save = false) },
            ))
        },
    ))
}

/** Songs recorded with ●, newest first. */
fun AppViewModel.recordings(): List<DTrack> =
    library.value.songs.filter { it.t.folder.contains("NotesPlayer Recordings") }.sortedByDescending { it.t.id }

internal fun AppViewModel.recordingItems(): List<MenuItem> {
    val list = recordings()
    val df = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US)
    return buildList {
        recBusy.value?.let { add(MenuItem("Saving…", it, chevron = false)) }
        lastSaved.value?.takeIf { recBusy.value == null }?.let { add(MenuItem("Last recording", it, chevron = false)) }
        if (g.recorder.isActive) add(MenuItem("● Recording now", "tap ● to stop · open for options") { push(Screen.Recorder) })
        list.forEachIndexed { i, d ->
            val memo = memoFor(d)
            val detail = if (memo != null) "voice memo · ${df.format(java.util.Date(memo.at))} · ${fmt(d.t.durationMs)}"
                else "${d.album} · ${fmt(d.t.durationMs)}"
            add(MenuItem(songLabel(d), detail, chevron = false, longAction = songLong(d)) { playList(list, i) })
        }
        if (list.isEmpty() && recBusy.value == null && !g.recorder.isActive)
            add(MenuItem("Nothing recorded yet", "double tap ● to record", chevron = false))
        if (memoList.value.isNotEmpty()) add(MenuItem("Voice Memo Words", "copy or share what was said") { push(Screen.Memos) })
    }
}

internal fun AppViewModel.recorderItems(): List<MenuItem> {
    val st = recState.value
    val busy = recBusy.value
    fun kindName(m: RecMode) = when (m) { RecMode.AUTO -> "Automatic"; RecMode.MUSIC -> "Music"; RecMode.VOICE -> "Voice Memo" }
    if (!st.active) return buildList {
        if (busy != null) add(MenuItem("Saving…", busy, chevron = false))
        add(MenuItem("Start Recording", "press twice · or double tap ●", chevron = false) { armOrStart("rec", recKeyMode()) })
        add(MenuItem("Recordings", "${recordings().size}") { push(Screen.Recordings) })
    }
    return buildList {
        add(MenuItem("Kind: ${kindName(st.mode)}", when (st.mode) {
            RecMode.AUTO -> "works out voice memo or music by itself"
            RecMode.MUSIC -> "a gig, a rehearsal, a practice"
            RecMode.VOICE -> "words, transcribed"
        } + " · press to change", chevron = false) {
            g.recorder.setMode(when (recState.value.mode) { RecMode.AUTO -> RecMode.MUSIC; RecMode.MUSIC -> RecMode.VOICE; RecMode.VOICE -> RecMode.AUTO })
        })
        if (st.mode != RecMode.VOICE) {
            add(MenuItem("New Song Starts Here", "or press ▶▶ · ${st.marks} marked", chevron = false) { recMark() })
            add(MenuItem("Split Into Songs: ${if (st.split) "On" else "Off"}", "where the music stops – applause, talking, silence", chevron = false) {
                g.recorder.setSplit(!recState.value.split)
            })
        }
        add(MenuItem("Polish the Sound: ${if (prefs.recPolish.value) "On" else "Off"}", "automatic EQ and level when it's saved", chevron = false) { prefs.toggleRecPolish() })
        add(MenuItem("Stop & Save", "or tap ●", chevron = false) { recStop(save = true) })
        add(MenuItem("Throw Away…", null, chevron = false) { confirmThrowAway() })
    }
}

internal fun AppViewModel.memoItems(): List<MenuItem> {
    val df = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US)
    val head = buildList {
        recBusy.value?.let { add(MenuItem("Saving…", it, chevron = false)) }
        lastSaved.value?.takeIf { recBusy.value == null }?.let { add(MenuItem("Last recording", it, chevron = false)) }
    }
    val picked = memoPicked.value
    val picking = picked.isNotEmpty()
    val pickRows = if (!picking) emptyList() else listOf(
        MenuItem("Delete ${picked.size} Selected…", "press more memos to add or take them out", chevron = false) { confirmDeleteMemos() },
        MenuItem("Cancel Selection", null, chevron = false) { memoPicked.value = emptySet(); selection[Screen.Memos.key] = 0 },
    )
    return head + pickRows + memoList.value.map { m ->
        val fav = memoSong(m)?.t?.id?.let { it in prefs.favorites.value } == true
        val box = if (!picking) "" else if (m.at in picked) "☑ " else "☐ "
        // hold one to start picking; after that, each press adds it or takes it out
        MenuItem(box + m.title + if (fav) "  ★" else "", "${df.format(java.util.Date(m.at))} · ${fmt(m.durationMs)}",
            chevron = !picking, longAction = { toggleMemoPick(m.at) }) {
            if (memoPicked.value.isNotEmpty()) toggleMemoPick(m.at) else memoMenu(m)
        }
    }.ifEmpty { listOf(MenuItem("No memos yet", "double tap ● and talk · music recordings are in Music › Recordings", chevron = false)) } +
        MenuItem("Music Recordings", "gigs and practice: Music › Recordings") { push(Screen.Recordings) }
}

fun AppViewModel.toggleMemoPick(at: Long) {
    val was = memoPicked.value.isNotEmpty()
    memoPicked.value = if (at in memoPicked.value) memoPicked.value - at else memoPicked.value + at
    // two rows (Delete / Cancel) come and go at the top: keep the highlight on the same memo
    val now = memoPicked.value.isNotEmpty()
    if (was != now) selection[Screen.Memos.key] = (selectionOf(Screen.Memos) + if (now) 2 else -2).coerceAtLeast(0)
}

/** Asks once, then Android asks too; the memos' recordings are deleted and they leave the list. */
fun AppViewModel.confirmDeleteMemos() {
    val picked = memoList.value.filter { it.at in memoPicked.value }
    if (picked.isEmpty()) return
    val n = picked.size
    showMenu("Delete $n voice memo${if (n == 1) "" else "s"}?", listOf(
        MenuItem("Cancel", "keep them", chevron = false) { closeMenus() },
        MenuItem("Yes, Delete ${if (n == 1) "It" else "Them"}", "the recordings are deleted from the phone – this can't be undone", chevron = false) {
            closeMenus()
            val files = picked.mapNotNull { memoSong(it)?.t }
            memosBeingDeleted = picked.map { it.at }.toSet()
            memoPicked.value = emptySet()
            if (files.isEmpty()) forgetDeletedMemos() else startDelete(files)
        },
    ))
}

internal fun AppViewModel.forgetDeletedMemos() {
    val gone = memosBeingDeleted
    memosBeingDeleted = emptySet()
    if (gone.isEmpty()) return
    gone.forEach { g.saver.forgetMemo(it) }
    memoList.value = g.saver.memos()
    toast("${gone.size} voice memo${if (gone.size == 1) "" else "s"} deleted")
}

internal fun AppViewModel.memoMenu(m: com.clickwheel.app.rec.Memo) = push(Screen.MemoView(m.at))

fun AppViewModel.memoAt(at: Long) = memoList.value.firstOrNull { it.at == at }

internal fun AppViewModel.memoSong(m: com.clickwheel.app.rec.Memo) = library.value.songs.firstOrNull { it.t.fileName == m.fileName }

/** A memo's actions; its words are shown under them (the wheel scrolls on into the words). */
internal fun AppViewModel.memoViewItems(at: Long): List<MenuItem> {
    val m = memoAt(at) ?: return empty()
    val song = memoSong(m)
    return buildList {
        add(MenuItem("Play" + if (song != null && song.t.id in prefs.favorites.value) "  ★" else "",
            if (song == null) "still being added to the library" else fmt(m.durationMs), chevron = false) {
            if (song != null) playList(listOf(song), 0) else rescan()
        })
        add(MenuItem("Copy the Words", "to paste anywhere", chevron = false) {
            val cm = app.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText(m.title, m.text))
            toast("Copied")
        })
        add(MenuItem("Share…", "the words, or the recording", chevron = false) {
            showMenu("Share", listOfNotNull(
                MenuItem("The Words", null, chevron = false) {
                    closeMenus()
                    shareRequests.tryEmit(android.content.Intent.createChooser(
                        android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_SUBJECT, m.title).putExtra(android.content.Intent.EXTRA_TEXT, m.text), m.title,
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                },
                song?.let { d -> MenuItem("The Recording", null, chevron = false) { closeMenus(); share(m.title, listOf(d)) } },
            ))
        })
        add(MenuItem("Remove from This List", "the recording stays in your music", chevron = false) {
            g.saver.forgetMemo(m.at); memoList.value = g.saver.memos(); back()
        })
    }
}

/** The voice memo this song is, if it is one (its words are shown instead of artist and album). */
fun AppViewModel.memoFor(d: DTrack?): com.clickwheel.app.rec.Memo? {
    d ?: return null
    return memoList.value.firstOrNull { it.fileName == d.t.fileName }
}
