package com.clickwheel.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clickwheel.app.AppViewModel
import com.clickwheel.app.Screen
import com.clickwheel.app.model.Credit
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import com.clickwheel.app.addSectionMarker
import com.clickwheel.app.article
import com.clickwheel.app.currentUri
import com.clickwheel.app.discogsFor
import com.clickwheel.app.goToNowPlaying
import com.clickwheel.app.loopReset
import com.clickwheel.app.loopSection
import com.clickwheel.app.loopSetEnd
import com.clickwheel.app.loopSetStart
import com.clickwheel.app.loopSpeedBy
import com.clickwheel.app.memoFor
import com.clickwheel.app.hasNotes
import com.clickwheel.app.notes
import com.clickwheel.app.notesFor
import com.clickwheel.app.openAnnotate
import com.clickwheel.app.openNotesForCurrent
import com.clickwheel.app.sectionMarks
import com.clickwheel.app.sections
import com.clickwheel.app.touched
import com.clickwheel.app.videoFor
import com.clickwheel.app.videoWheel

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

// ------------------------------------------------------------------------------------ Now Playing

@Composable
fun NowPlayingView(vm: AppViewModel) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val vol by vm.volume.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val d = ps.mediaId?.toLongOrNull()?.let { lib.byId[it] }
    val album = vm.store.album(d?.info?.releaseId)

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(vol.shownAt) {
        now = System.currentTimeMillis()
        delay(1600)
        now = System.currentTimeMillis()
    }
    val showVolume = vol.shownAt > 0 && now - vol.shownAt < 1500

    if (ps.count == 0) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing playing", color = Lcd.sub, fontSize = 15.sp)
        }
        return
    }

    val memos by vm.memoList.collectAsStateWithLifecycle()
    val memo = remember(d, memos) { vm.memoFor(d) }
    if (memo != null) { MemoPlaying(vm, memo, ps); return }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text(
            "${ps.index + 1} of ${ps.count}" + if (ps.shuffle) "   · shuffle" else "",
            fontSize = 12.sp, color = Lcd.sub,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
            // tap the cover to see it big; any key or tap brings Now Playing back
            CoverArt(album?.coverUrl, d?.t, Modifier.fillMaxWidth(0.46f).aspectRatio(1f).clickable { vm.touched(); vm.artMode.value = true })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                // Full title, split evenly over as many lines as it needs
                val favs by vm.prefs.favorites.collectAsStateWithLifecycle()
                val star = if (d != null && d.t.id in favs) "  ★" else ""
                Text((d?.title ?: ps.title) + star, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Lcd.text, maxLines = 5,
                    overflow = TextOverflow.Ellipsis, style = Balanced, lineHeight = 19.sp)
                Spacer(Modifier.height(4.dp))
                Text(d?.artist ?: ps.artist, fontSize = 14.sp, color = Lcd.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = Balanced)
                Text(d?.album ?: ps.album, fontSize = 14.sp, color = Lcd.sub, maxLines = 3, overflow = TextOverflow.Ellipsis, style = Balanced)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.clickable(enabled = d != null && vm.hasNotes(d)) { vm.openNotesForCurrent() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InfoButton(enabled = d != null && vm.hasNotes(d), tint = Lcd.link) { vm.openNotesForCurrent() }
                    Text("Song info", fontSize = 12.sp, color = if (d != null && vm.hasNotes(d)) Lcd.link else Lcd.sub)
                }
                val nv by vm.annotationsVersion.collectAsStateWithLifecycle()
                val noteCount = remember(d?.t?.id, nv) { d?.t?.id?.let { vm.notesFor(it).size } ?: 0 }
                if (noteCount > 0) Text("✎ $noteCount note${if (noteCount == 1) "" else "s"} · hold the wheel", fontSize = 12.sp, color = Lcd.link,
                    modifier = Modifier.padding(top = 4.dp).clickable { vm.openAnnotate() })
                Spacer(Modifier.height(4.dp))
                Row(Modifier.clickable { vm.shareCurrent() }, verticalAlignment = Alignment.CenterVertically) {
                    ShareGlyph(Lcd.link, Modifier.size(22.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share", fontSize = 12.sp, color = Lcd.link)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val lp by vm.loop.collectAsStateWithLifecycle()
        var pos by remember { mutableLongStateOf(ps.positionMs) }
        LaunchedEffect(ps.mediaId, ps.isPlaying) { while (true) { pos = vm.player()?.currentPosition ?: ps.positionMs; delay(250) } }
        val practice = listOfNotNull(
            "↻ loop".takeIf { lp.enabled && lp.mediaId == ps.mediaId },
            "${Math.round(lp.speed * 100)}% speed".takeIf { lp.speed != 1f },
            "pitch ${if (lp.pitch > 0) "+" else ""}${lp.pitch}".takeIf { lp.pitch != 0 },
        )
        if (practice.isNotEmpty()) Text(practice.joinToString(" · "), fontSize = 11.sp, color = Lcd.link, modifier = Modifier.padding(bottom = 4.dp))
        ProgressBar(pos, ps.durationMs)
    }
}

/** Lines of a long title are split evenly instead of leaving one word on its own. */
val Balanced: TextStyle
    @Composable get() = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading)

/** A circled "i". */
@Composable
fun InfoButton(enabled: Boolean, tint: Color, boxSize: Dp = 32.dp, onClick: () -> Unit) {
    Box(Modifier.size(boxSize).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        val c = if (enabled) tint else tint.copy(alpha = 0.3f)
        Canvas(Modifier.size(boxSize * 0.6f)) {
            val w = size.width
            drawCircle(c, radius = w / 2 - 1.dp.toPx(), style = Stroke(1.6.dp.toPx()))
            drawCircle(c, radius = 1.4.dp.toPx(), center = Offset(w / 2, w * 0.3f))
            drawLine(c, Offset(w / 2, w * 0.45f), Offset(w / 2, w * 0.74f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

@Composable
private fun Bar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Lcd.barTrack)
            .border(0.5.dp, Lcd.headLine, RoundedCornerShape(2.dp))
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .background(Brush.verticalGradient(listOf(Lcd.barTop, Lcd.barBottom)))
        )
    }
}

@Composable
private fun ProgressBar(pos: Long, dur: Long) {
    Column {
        Bar(if (dur > 0) pos.toFloat() / dur else 0f)
        Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
            Text(fmt(pos), fontSize = 11.sp, color = Lcd.text)
            Spacer(Modifier.weight(1f))
            Text("-" + fmt((dur - pos).coerceAtLeast(0)), fontSize = 11.sp, color = Lcd.text)
        }
    }
}

@Composable
private fun VolumeBar(level: Float) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("−", fontSize = 16.sp, color = Lcd.text)
        Spacer(Modifier.width(6.dp))
        Bar(level, Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        Text("+", fontSize = 16.sp, color = Lcd.text)
    }
}

// ------------------------------------------------------------------------------------ Liner notes

@Composable
private fun SectionHead(text: String) {
    Spacer(Modifier.height(12.dp))
    Text(
        text.uppercase(),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = Lcd.sub,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(3.dp))
            .background(Lcd.section)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun Para(text: String) {
    Text(text, fontSize = 14.sp, color = Lcd.text, lineHeight = 19.sp)
}

@Composable
private fun CreditLine(c: Credit) {
    Row(Modifier.padding(vertical = 1.dp)) {
        Text(c.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Lcd.text, modifier = Modifier.weight(0.48f))
        Text(c.role, fontSize = 13.sp, color = Lcd.sub, modifier = Modifier.weight(0.52f))
    }
}

/** The rest of the Wikipedia article, right here, loaded straight away (the screen scrolls). */
@Composable
private fun WikiMore(vm: AppViewModel, url: String?) {
    if (url == null) return
    var sections by remember(url) { mutableStateOf<List<Pair<String, String>>?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) { if (sections == null) { sections = vm.article(url); failed = sections == null } }
    val list = sections
    when {
        failed -> Text("Couldn't load the rest of the article (no connection?).", fontSize = 12.sp, color = Lcd.sub, modifier = Modifier.padding(top = 4.dp))
        list == null -> Text("Loading the article…", fontSize = 12.sp, color = Lcd.sub, modifier = Modifier.padding(top = 4.dp))
        else -> Column(Modifier.padding(top = 4.dp)) {
            list.forEach { (h, body) ->
                Text(h, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Lcd.text, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                body.split("\n\n").forEach { para -> if (para.isNotBlank()) Text(para.trim(), fontSize = 14.sp, color = Lcd.text, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 6.dp)) }
            }
        }
    }
    // Wikipedia's licence asks for the source to be named
    Row(Modifier.padding(top = 2.dp)) { WikiLink(url, "From Wikipedia ›") }
}

@Composable
private fun WikiLink(url: String?, label: String = "Read more on Wikipedia ›") {
    if (url == null) return
    val uri = LocalUriHandler.current
    Text(
        label,
        fontSize = 12.sp,
        color = Lcd.link,
        modifier = Modifier.clickable { runCatching { uri.openUri(url) } },
    )
}

@Composable
fun NotesView(vm: AppViewModel, screen: Screen.Notes) {
    val version by vm.store.version.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val pdfVersion by vm.pdfNotesVersion.collectAsStateWithLifecycle()
    val online by vm.g.onlineNotes.version.collectAsStateWithLifecycle()
    val statuses by vm.notesStatus.collectAsStateWithLifecycle()
    val data = remember(screen, version, lib, pdfVersion, online, statuses) { vm.notes(screen) }
    val scroll = rememberScrollState()
    LaunchedEffect(screen) {
        vm.notesScroll.collect { scroll.animateScrollBy(it * 90f) }
    }
    val a = data.album
    val t = data.track

    val ps by vm.playerState.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(12.dp)) {
        // back to the song that's playing (the centre button does the same)
        if (ps.count > 0) {
            Row(
                Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(50))
                    .background(Brush.verticalGradient(listOf(Lcd.selTop, Lcd.selBottom)))
                    .clickable { vm.goToNowPlaying() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("▶  Now Playing", color = Lcd.selText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (a == null && t == null) {
            if (data.pdf.isEmpty() && data.pdfOverview.isEmpty() && data.myNotes.isEmpty()) {
                data.file?.let {
                    Text(it.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Lcd.text)
                    Text(it.artist, fontSize = 14.sp, color = Lcd.text)
                    Spacer(Modifier.height(8.dp))
                }
                Text(data.status ?: "No liner notes yet.", color = Lcd.sub, fontSize = 14.sp)
                return@Column
            }
            // not identified, but a PDF talks about it
            Text(data.file?.title.orEmpty(), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Lcd.text)
            Text(data.file?.artist.orEmpty(), fontSize = 14.sp, color = Lcd.text)
            if (data.pdfCredits.isNotEmpty()) {
                SectionHead(if (data.french) "Sur cet enregistrement" else "On this recording")
                data.pdfCredits.forEach { CreditLine(it) }
            }
            PdfSections(data)
            MyNotes(vm, data)
            data.status?.let { Text(it, color = Lcd.sub, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)) }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverArt(a?.coverUrl, data.file?.t, Modifier.size(88.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(data.file?.title ?: a?.title.orEmpty(), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Lcd.text)
                Text(data.file?.artist ?: a?.artist.orEmpty(), fontSize = 14.sp, color = Lcd.text)
                if (data.file != null) Text(a?.title?.ifBlank { null } ?: data.file.album, fontSize = 13.sp, color = Lcd.sub, fontStyle = FontStyle.Italic)
                val meta = listOfNotNull(
                    a?.date?.takeIf { it.isNotBlank() },
                    a?.label?.takeIf { it.isNotBlank() },
                    a?.format?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, fontSize = 12.sp, color = Lcd.sub)
                if (!a?.genres.isNullOrEmpty()) Text(a!!.genres.joinToString(", "), fontSize = 12.sp, color = Lcd.sub)
            }
        }

        data.status?.let { Text(it, color = Lcd.sub, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }

        if (t == null && data.pdfCredits.isNotEmpty()) {
            SectionHead(if (data.french) "Sur cet enregistrement" else "On this recording")
            data.pdfCredits.forEach { CreditLine(it) }
        }
        PdfSections(data)

        MyNotes(vm, data)

        if (t != null) {
            if (t.performers.isNotEmpty()) {
                SectionHead("On this recording")
                t.performers.forEach { CreditLine(it) }
            } else if (data.pdfCredits.isNotEmpty()) {
                // the line-up from the box set's booklet
                SectionHead(if (data.french) "Sur cet enregistrement" else "On this recording")
                data.pdfCredits.forEach { CreditLine(it) }
            }
            if (t.writers.isNotEmpty()) {
                SectionHead("Written by")
                t.writers.forEach { CreditLine(it) }
            }
            if (t.recordingNotes.isNotEmpty()) {
                SectionHead("Recording")
                t.recordingNotes.forEach { Para(it) }
            }
            if (t.otherCredits.isNotEmpty()) {
                SectionHead("Production")
                t.otherCredits.forEach { CreditLine(it) }
            }
            t.workTitle?.let { Text("Composition: $it", fontSize = 12.sp, color = Lcd.sub, modifier = Modifier.padding(top = 6.dp)) }
            t.wikiSummary?.let {
                SectionHead("About the song")
                Para(it)
                WikiMore(vm, t.wikiUrl)
            }
        }

        if (a != null) {
            a.wikiSummary?.let {
                SectionHead("About the album")
                Para(it)
                WikiMore(vm, a.wikiUrl)
            }
            if (a.infobox.isNotEmpty()) {
                SectionHead("Album details")
                a.infobox.forEach { (k, v) -> CreditLine(Credit(k, v)) }
            }
            if (data.file == null && data.albumTracks.isNotEmpty()) {
                SectionHead("Tracks")
                data.albumTracks.forEach { tr ->
                    val num = if (tr.discTotal > 1) "${tr.discNumber}-${tr.trackNumber}" else "${tr.trackNumber}"
                    Text("$num. ${tr.title}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Lcd.text, modifier = Modifier.padding(top = 6.dp))
                    if (tr.performers.isNotEmpty()) {
                        Text(tr.performers.joinToString("; ") { "${it.name} – ${it.role}" }, fontSize = 12.sp, color = Lcd.sub)
                    }
                    tr.recordingNotes.forEach { Text(it, fontSize = 12.sp, color = Lcd.sub) }
                }
            }
            if (a.personnel.isNotEmpty()) {
                SectionHead("Personnel")
                a.personnel.forEach {
                    val head = it.startsWith("—")
                    Text(
                        it, fontSize = if (head) 12.sp else 13.sp, color = if (head) Lcd.sub else Lcd.text,
                        fontWeight = if (head) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(top = if (head) 6.dp else 1.dp),
                    )
                }
            }
            if (a.credits.isNotEmpty()) {
                SectionHead("Album credits")
                a.credits.forEach { CreditLine(it) }
            }
            a.artistWikiSummary?.let {
                SectionHead("About ${a.artist}")
                Para(it)
                WikiMore(vm, a.artistWikiUrl)
            }
            if (a.releaseId.isNotBlank()) DiscogsMore(vm, a)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Sources: MusicBrainz · Wikipedia (text CC BY-SA 4.0)",
            fontSize = 10.sp, color = Lcd.sub,
        )
        Spacer(Modifier.height(10.dp))
    }
}

// ------------------------------------------------------------------------------------ Video

/**
 * Video on the little screen, or filling the phone ([inLcd] = false). Centre button / tap toggles.
 * On the little screen the clock turns on the slow-downer, laid over the bottom of the picture; turning the
 * wheel shows where you are in the video for a moment.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoView(vm: AppViewModel, inLcd: Boolean) {
    val full by vm.videoFullscreen.collectAsStateWithLifecycle()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val vids by vm.videos.collectAsStateWithLifecycle()
    val slow by vm.videoSlowMode.collectAsStateWithLifecycle()
    if (inLcd && full) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text("Playing full screen", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
        }
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        androidx.compose.ui.viewinterop.AndroidView(
            factory = { ctx ->
                androidx.media3.ui.PlayerView(ctx).apply {
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = {
                it.player = vm.player()
                // Full screen gets the normal seek bar and play/pause (not in slow-downer mode, which has its own
                // controls); in the small window the wheel does that.
                it.useController = !inLcd && !slow
                if (!inLcd) it.controllerShowTimeoutMs = 2500
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (inLcd) {
            // follows the queue: with Play All, each video's own title as it comes up
            val v = remember(ps.mediaId, vids) { vm.videoFor(ps.mediaId) }
            val scrubAt by vm.scrubShownAt.collectAsStateWithLifecycle()
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(scrubAt) { now = System.currentTimeMillis(); delay(2600); now = System.currentTimeMillis() }
            val showTime = now - scrubAt < 2500
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                if (slow) SlowDownerPanel(vm, Modifier.fillMaxWidth().padding(4.dp))
                else if (showTime) VideoTimeline(vm, Modifier.fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 4.dp))
                Row(
                    Modifier.fillMaxWidth().background(Color(0x99000000)).padding(start = 8.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        (v?.title ?: ps.title) + "  ·  " + (v?.artist ?: ps.artist),
                        color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(if (slow) Color(0xCC1E6FD9) else Color.Transparent)
                        .clickable { vm.videoSlowMode.value = !slow },
                        contentAlignment = Alignment.Center) { ClockGlyph(Color.White, Modifier.size(20.dp)) }
                    FullScreenButton(entering = true) { vm.videoFullscreen.value = true }
                }
            }
        } else {
            FullScreenVideoControls(vm)
        }
    }
}

/** Where you are in the video: a thin bar with the time gone and the time left. */
@Composable
private fun VideoTimeline(vm: AppViewModel, modifier: Modifier) {
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { vm.player()?.let { pos = it.currentPosition; dur = it.duration.coerceAtLeast(0) }; delay(100) } }
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(5.dp)) {
            drawRect(Color.White.copy(alpha = 0.3f), Offset.Zero, size)
            if (dur > 0) drawRect(Color.White, Offset.Zero, androidx.compose.ui.geometry.Size(size.width * (pos.toFloat() / dur).coerceIn(0f, 1f), size.height))
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            Text(fmt(pos), color = Color.White, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text("-" + fmt((dur - pos).coerceAtLeast(0)), color = Color.White, fontSize = 11.sp)
        }
    }
}

/**
 * The slow-downer's controls for a video: the waveform (drag along it to move, or jog while picking a new start
 * or end), Start / End (Reset Start / Reset End while it loops), Clear, Mark (section markers), a box for each
 * section, and the speed.
 */
@Composable
private fun SlowDownerPanel(vm: AppViewModel, modifier: Modifier) {
    val l by vm.loop.collectAsStateWithLifecycle()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val secV by vm.sectionsVersion.collectAsStateWithLifecycle()
    val secs = remember(ps.mediaId, secV) { vm.sections(ps.mediaId) }
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xB3000000)).padding(6.dp)) {
        Box(Modifier.fillMaxWidth().pointerInput(Unit) {
            var acc = 0f
            val step = 14.dp.toPx()
            detectHorizontalDragGestures(onDragEnd = { acc = 0f }) { ch, dx ->
                ch.consume()
                acc += dx
                while (acc >= step) { acc -= step; vm.videoWheel(1) }
                while (acc <= -step) { acc += step; vm.videoWheel(-1) }
            }
        }) { LoopTimeline(vm) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun Btn(label: String, on: Boolean = false, onClick: () -> Unit) {
                Box(Modifier.padding(3.dp).clip(RoundedCornerShape(6.dp)).background(if (on) Color(0xCC1E6FD9) else Color(0x66FFFFFF))
                    .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Btn(if (l.enabled) "Reset Start" else "Start", on = l.jog == "start") { vm.loopSetStart() }
            Btn(if (l.enabled) "Reset End" else "End", on = l.enabled || l.jog == "end") { vm.loopSetEnd() }
            Btn("Clear") { vm.loopReset() }
            Btn("Mark") { vm.addSectionMarker() }
            secs.forEachIndexed { i, (letter, a, b) ->
                Btn(letter.toString(), on = l.enabled && l.startMs == a && l.endMs == b) { vm.loopSection(i) }
            }
            Btn("−") { vm.loopSpeedBy(-1) }
            Text("${Math.round(l.speed * 100)}%", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
            Btn("+") { vm.loopSpeedBy(1) }
        }
    }
}

/** Corner-bracket icon: outward to go full screen, inward to come back. */
@Composable
fun FullScreenButton(entering: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width; val l = w * 0.34f; val sw = 2.dp.toPx()
            val c = Color.White
            fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                // the elbow sits at the corner when entering, and points inward when leaving
                val ex = if (entering) x else x + dx * l
                val ey = if (entering) y else y + dy * l
                drawLine(c, Offset(ex, ey), Offset(ex + (if (entering) dx else -dx) * l, ey), sw, StrokeCap.Round)
                drawLine(c, Offset(ex, ey), Offset(ex, ey + (if (entering) dy else -dy) * l), sw, StrokeCap.Round)
            }
            corner(0f, 0f, 1f, 1f); corner(w, 0f, -1f, 1f); corner(0f, w, 1f, -1f); corner(w, w, -1f, -1f)
        }
    }
}


/**
 * Speed & Loop: the waveform 15 seconds either side of where you are (the line in the middle), with the loop's
 * start and end marked, and the whole song as a thin bar underneath.
 */
@Composable
fun LoopTimeline(vm: AppViewModel) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val l by vm.loop.collectAsStateWithLifecycle()
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ps.mediaId) {
        while (true) { vm.player()?.let { pos = it.currentPosition; dur = it.duration.coerceAtLeast(0) }; delay(40) }
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var wave by remember(ps.mediaId) { mutableStateOf(ps.mediaId?.let { com.clickwheel.app.player.Waveform.cached(it) }) }
    LaunchedEffect(ps.mediaId) {
        val id = ps.mediaId ?: return@LaunchedEffect
        if (wave == null) vm.currentUri()?.let { uri -> wave = com.clickwheel.app.player.Waveform.load(ctx, id, uri, vm.player()?.currentPosition ?: 0L) { wave = it } }
    }
    fun t(ms: Long) = "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)
    val sameSong = l.mediaId == ps.mediaId
    val secV by vm.sectionsVersion.collectAsStateWithLifecycle()
    val marks = remember(ps.mediaId, secV) { vm.sectionMarks(ps.mediaId) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ps.title, color = Lcd.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(t(pos), color = Lcd.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(6.dp)).background(Lcd.barTrack.copy(alpha = 0.35f))) {
            val w = size.width; val h = size.height; val mid = h / 2
            val span = 30_000f // 15 s each side
            val from = pos - 15_000
            fun x(ms: Long) = (ms - from) / span * w
            // the loop, shaded
            if (sameSong && (l.enabled || l.startMs > 0)) {
                val a = x(l.startMs).coerceIn(0f, w); val b = if (l.enabled) x(l.endMs).coerceIn(0f, w) else a
                if (b > a) drawRect(Lcd.selBottom.copy(alpha = 0.25f), Offset(a, 0f), androidx.compose.ui.geometry.Size(b - a, h))
            }
            val wv = wave
            if (wv != null) {
                val bars = (w / 3f).toInt().coerceAtLeast(1)
                for (i in 0 until bars) {
                    val ms = from + (i * span / bars).toLong()
                    val bin = (ms / com.clickwheel.app.player.Waveform.BIN_MS).toInt()
                    if (bin < 0 || bin >= wv.size) continue
                    val amp = maxOf(wv[bin], wv.getOrElse(bin + 1) { 0f }) * (h * 0.46f)
                    val xx = i * w / bars
                    drawLine(if (ms < pos) Lcd.selBottom else Lcd.sub, Offset(xx, mid - amp - 1f), Offset(xx, mid + amp + 1f), 2f)
                }
            } else drawLine(Lcd.sub, Offset(0f, mid), Offset(w, mid), 1f)
            // start and end marks
            if (sameSong && (l.enabled || l.startMs > 0)) {
                val a = x(l.startMs); if (a in 0f..w) drawRect(Lcd.selTop, Offset(a - 1.5f, 0f), androidx.compose.ui.geometry.Size(3f, h))
                if (l.enabled) { val b = x(l.endMs); if (b in 0f..w) drawRect(Lcd.selTop, Offset(b - 1.5f, 0f), androidx.compose.ui.geometry.Size(3f, h)) }
            }
            // section markers
            for (m in marks) { val mx = x(m); if (mx in 0f..w) drawLine(Lcd.link, Offset(mx, 0f), Offset(mx, h), 1.5f) }
            // now
            drawLine(Lcd.text, Offset(w / 2, 0f), Offset(w / 2, h), 2.5f)
        }
        Spacer(Modifier.height(4.dp))
        // the whole song, thin
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val w = size.width
            val f = { ms: Long -> if (dur > 0) (ms.toFloat() / dur).coerceIn(0f, 1f) * w else 0f }
            drawRect(Lcd.barTrack, Offset.Zero, size)
            for (m in marks) drawRect(Lcd.link, Offset(f(m) - 1f, 0f), androidx.compose.ui.geometry.Size(2f, size.height))
            if (sameSong && l.enabled) drawRect(Lcd.selBottom, Offset(f(l.startMs), 0f), androidx.compose.ui.geometry.Size((f(l.endMs) - f(l.startMs)).coerceAtLeast(2f), size.height))
            drawRect(Lcd.text, Offset(f(pos) - 1.5f, 0f), androidx.compose.ui.geometry.Size(3f, size.height))
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            Text(when {
                wave == null -> "Drawing the waveform…"
                l.jog != null -> "turn the wheel to jog at half speed"
                else -> "turn the wheel to move"
            }, color = Lcd.sub, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            if (sameSong && l.enabled) Text("loop ${t(l.startMs)} – ${t(l.endMs)}", color = Lcd.sub, fontSize = 11.sp)
            else if (sameSong && l.startMs > 0) Text("start ${t(l.startMs)}", color = Lcd.sub, fontSize = 11.sp)
        }
    }
}

/** Recorder: time, a level meter (with the loudest moment held), and what it's hearing. */
@Composable
fun RecorderPanel(vm: AppViewModel) {
    val st by vm.recState.collectAsStateWithLifecycle()
    val busy by vm.recBusy.collectAsStateWithLifecycle()
    fun t(ms: Long) = if (ms >= 3_600_000) "%d:%02d:%02d".format(ms / 3_600_000, ms / 60000 % 60, ms / 1000 % 60) else "%d:%02d".format(ms / 60000, ms / 1000 % 60)
    var blink by remember { mutableStateOf(true) }
    LaunchedEffect(st.active, st.paused) { while (st.active) { delay(600); blink = !blink } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val red = Color(0xFFE5484D)
            Box(Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (st.active && !st.paused && blink) red else if (st.active) red.copy(alpha = 0.35f) else Lcd.sub.copy(alpha = 0.4f)))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    busy != null -> "Saving"
                    !st.active -> "Ready"
                    st.paused -> "Paused"
                    st.mode == com.clickwheel.app.rec.RecMode.VOICE -> "Voice memo"
                    st.mode == com.clickwheel.app.rec.RecMode.MUSIC -> "Recording music"
                    else -> "Recording"
                },
                color = Lcd.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            Text(t(st.elapsedMs), color = Lcd.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val w = size.width; val h = size.height
            drawRect(Lcd.barTrack, Offset.Zero, size)
            val lv = if (st.active) st.level else 0f
            drawRect(if (st.peak > 0.97f) Color(0xFFE5484D) else Lcd.selBottom, Offset.Zero, androidx.compose.ui.geometry.Size(w * lv, h))
            val pk = (1f + kotlin.math.log10(st.peak.coerceAtLeast(0.001f)) / 3f).coerceIn(0f, 1f)
            if (st.active) drawRect(Lcd.text, Offset(w * pk - 1.5f, 0f), androidx.compose.ui.geometry.Size(3f, h))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            busy ?: st.error ?: if (st.active) (if (st.hearing.isNotBlank()) "Hearing: ${st.hearing}" else "Listening…") + " · tap ● to stop" +
                (if (st.marks > 0) " · ${st.marks} song mark${if (st.marks == 1) "" else "s"}" else "")
            else "Double tap ● to start recording",
            color = Lcd.sub, fontSize = 11.sp, maxLines = 2,
        )
    }
}

/** A voice memo playing: its title and the words, which move along with the playback (and can be scrolled). */
@Composable
private fun MemoPlaying(vm: AppViewModel, memo: com.clickwheel.app.rec.Memo, ps: com.clickwheel.app.player.PlayerState) {
    var pos by remember { mutableLongStateOf(ps.positionMs) }
    LaunchedEffect(ps.mediaId, ps.isPlaying) { while (true) { pos = vm.player()?.currentPosition ?: ps.positionMs; delay(250) } }
    val scroll = rememberScrollState()
    // the wheel scrolls the words; once you do, they stop following the recording
    var byHand by remember(memo.at) { mutableStateOf(false) }
    LaunchedEffect(memo.at) { vm.notesScroll.collect { byHand = true; scroll.animateScrollBy(it * 70f) } }
    // follow along: keep the words roughly where the recording is
    LaunchedEffect(pos / 1000, scroll.maxValue) {
        if (!byHand && ps.durationMs > 0 && scroll.maxValue > 0 && !scroll.isScrollInProgress)
            scroll.animateScrollTo((scroll.maxValue * (pos.toFloat() / ps.durationMs).coerceIn(0f, 1f)).toInt())
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Voice memo", fontSize = 12.sp, color = Lcd.sub, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(6.dp))
        Text(memo.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Lcd.text, maxLines = 3,
            overflow = TextOverflow.Ellipsis, style = Balanced, lineHeight = 19.sp)
        Spacer(Modifier.height(8.dp))
        Text(memo.text, fontSize = 15.sp, color = Lcd.text, lineHeight = 21.sp,
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll))
        Spacer(Modifier.height(8.dp))
        ProgressBar(pos, ps.durationMs)
    }
}

/** From Discogs: the release's own notes, its details (label, catalogue number, studios…), and the artist's biography. */
@Composable
private fun DiscogsMore(vm: AppViewModel, a: com.clickwheel.app.model.AlbumInfo) {
    var x by remember(a.releaseId) { mutableStateOf<com.clickwheel.app.meta.Discogs.Extras?>(null) }
    var looked by remember(a.releaseId) { mutableStateOf(false) }
    LaunchedEffect(a.releaseId) { x = vm.discogsFor(a); looked = true }
    val d = x
    if (d == null) {
        if (!looked) Text("Looking on Discogs…", fontSize = 12.sp, color = Lcd.sub, modifier = Modifier.padding(top = 10.dp))
        return
    }
    if (d.notes == null && d.facts.isEmpty() && d.artistProfile == null) return
    SectionHead("From Discogs")
    d.notes?.split(Regex("\\n\\s*\\n"))?.filter { it.isNotBlank() }?.forEach { Para(it.trim()) }
    if (d.facts.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        d.facts.forEach { (k, v) -> CreditLine(Credit(k, v)) }
    }
    d.artistProfile?.let { prof ->
        SectionHead("About ${d.artistName ?: a.artist} (Discogs)")
        prof.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }.forEach { Para(it.trim()) }
        if (d.members.isNotEmpty()) Text("Members: " + d.members.joinToString(", "), fontSize = 13.sp, color = Lcd.text, modifier = Modifier.padding(top = 4.dp))
        if (d.groups.isNotEmpty()) Text("Plays in: " + d.groups.joinToString(", "), fontSize = 13.sp, color = Lcd.text, modifier = Modifier.padding(top = 2.dp))
    }
    // Discogs' terms ask for this credit, with a link
    val uri = LocalUriHandler.current
    Text("Data provided by Discogs ›", fontSize = 12.sp, color = Lcd.link,
        modifier = Modifier.padding(top = 6.dp).clickable { runCatching { uri.openUri(d.url) } })
}

/** Your own spoken notes on the song (Annotate), each with the moment of the song it's about. */
@Composable
private fun MyNotes(vm: AppViewModel, data: com.clickwheel.app.NotesData) {
    if (data.myNotes.isEmpty()) return
    SectionHead("Your notes")
    data.myNotes.forEach { n ->
        Row(Modifier.padding(vertical = 2.dp)) {
            Text(com.clickwheel.app.data.Annotations.clock(n.atMs), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Lcd.link,
                modifier = Modifier.width(52.dp).clickable { vm.player()?.let { it.seekTo(n.atMs); it.play() } })
            Text(n.text, fontSize = 14.sp, color = Lcd.text, lineHeight = 19.sp)
        }
    }
}

/** Notes read out of PDFs: this song's, then the PDF's overview of the set. */
@Composable
private fun PdfSections(data: com.clickwheel.app.NotesData) {
    data.pdf.forEach { n ->
        SectionHead("From “${n.source}”")
        n.text.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }.forEach { Para(it.trim()) }
    }
    if (data.track != null || data.pdf.isNotEmpty() || data.album == null) data.pdfOverview.forEach { n ->
        SectionHead("About the set – from “${n.source}”")
        n.text.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }.forEach { Para(it.trim()) }
    } else data.pdfOverview.forEach { n ->
        SectionHead("From “${n.source}”")
        n.text.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }.forEach { Para(it.trim()) }
    }
}

/** The usual share mark: three dots joined by two lines. */
@Composable
fun ShareGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height; val r = w * 0.13f
        val a = Offset(w * 0.75f, h * 0.2f); val b = Offset(w * 0.25f, h * 0.5f); val c = Offset(w * 0.75f, h * 0.8f)
        drawLine(color, a, b, w * 0.08f); drawLine(color, b, c, w * 0.08f)
        listOf(a, b, c).forEach { drawCircle(color, r, it) }
    }
}

/**
 * Full-screen video. Only the close mark (bottom right) leaves full screen. The clock (top right) turns the
 * slow-downer on and off. While it's on, its controls stay along the bottom until a short tap on the picture
 * hides them; another tap brings them back. Upright (portrait) a wheel over the picture moves through the song;
 * sideways there's more picture and no wheel – drag along the waveform instead.
 */
@Composable
private fun FullScreenVideoControls(vm: AppViewModel) {
    val slow by vm.videoSlowMode.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(true) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        if (slow) {
            // a short tap on the picture hides or brings back the controls
            Box(Modifier.fillMaxSize().clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { shown = !shown })
        }
        // the slow-downer: top right
        Box(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(8.dp))
            .background(if (slow) Color(0xCC1E6FD9) else Color(0x66000000))
            .size(44.dp).clickable {
                if (slow) vm.videoSlowMode.value = false
                else { vm.videoSlowMode.value = true; shown = true }
            },
            contentAlignment = Alignment.Center) {
            ClockGlyph(Color.White, Modifier.size(24.dp))
        }
        if (slow && shown) {
            if (!landscape) {
                // upright: a wheel over the picture – turn to move (or jog), centre to play/pause
                val skin = skinById(vm.prefs.skin.collectAsStateWithLifecycle().value)
                Box(Modifier.align(Alignment.Center).fillMaxWidth(0.55f).aspectRatio(1f).graphicsLayer { alpha = 0.85f }) {
                    ClickWheel(skin, vm.prefs.clicks.value, { e ->
                        when (e) {
                            is com.clickwheel.app.WheelEvent.Tick -> vm.videoWheel(e.delta)
                            com.clickwheel.app.WheelEvent.Select, com.clickwheel.app.WheelEvent.PlayPause -> vm.player()?.let { if (it.isPlaying) it.pause() else it.play() }
                            com.clickwheel.app.WheelEvent.Next -> vm.player()?.let { it.seekTo(it.currentPosition + 5000) }
                            com.clickwheel.app.WheelEvent.Prev -> vm.player()?.let { it.seekTo((it.currentPosition - 5000).coerceAtLeast(0)) }
                            else -> {}
                        }
                    }, Modifier.fillMaxSize())
                }
            }
            SlowDownerPanel(vm, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 8.dp, end = 64.dp, bottom = 8.dp))
        }
        // the only way out of full screen: bottom right
        Box(Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x66000000))) {
            FullScreenButton(entering = false) { vm.videoSlowMode.value = false; vm.videoFullscreen.value = false }
        }
    }
}

/** A small clock face: the slow-downer. */
@Composable
fun ClockGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2 - 1.5f
        drawCircle(color, r, center, style = Stroke(size.minDimension * 0.1f))
        val sw = size.minDimension * 0.1f
        drawLine(color, center, Offset(center.x, center.y - r * 0.6f), sw, StrokeCap.Round)
        drawLine(color, center, Offset(center.x + r * 0.45f, center.y + r * 0.2f), sw, StrokeCap.Round)
    }
}
