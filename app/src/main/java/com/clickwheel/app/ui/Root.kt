package com.clickwheel.app.ui

import android.app.Activity
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.clickwheel.app.WheelEvent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.content.pm.ActivityInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.clickwheel.app.AppViewModel
import com.clickwheel.app.MenuItem
import com.clickwheel.app.Screen
import com.clickwheel.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.detectTapGestures
import com.clickwheel.app.confirmDeleteMemos
import com.clickwheel.app.createPlaylist
import com.clickwheel.app.currentTrack
import com.clickwheel.app.djangoEggAnswer
import com.clickwheel.app.infoAction
import com.clickwheel.app.items
import com.clickwheel.app.knownMusicians
import com.clickwheel.app.loopSection
import com.clickwheel.app.memoFor
import com.clickwheel.app.hasNotes
import com.clickwheel.app.notesFor
import com.clickwheel.app.onWheel
import com.clickwheel.app.openNotesForCurrent
import com.clickwheel.app.pdfById
import com.clickwheel.app.pdfFile
import com.clickwheel.app.renameAlbumTo
import com.clickwheel.app.renamePlaylistTo
import com.clickwheel.app.saveExternal
import com.clickwheel.app.saveSongEdit
import com.clickwheel.app.saveVideoEdit
import com.clickwheel.app.saveTagEdit
import com.clickwheel.app.sections
import com.clickwheel.app.tagStart
import com.clickwheel.app.tapItem
import com.clickwheel.app.title
import com.clickwheel.app.leaveTip
import com.clickwheel.app.tipLater
import com.clickwheel.app.saveYoutubeKey
import com.clickwheel.app.tipsOff
import com.clickwheel.app.toast
import com.clickwheel.app.touched
import com.clickwheel.app.tagThisStart
import com.clickwheel.app.saveTagThis
import com.clickwheel.app.TagThisText

private val RowH = 40.dp

@Composable
fun ClickWheelApp(vm: AppViewModel) {
    val saved by vm.prefs.skin.collectAsStateWithLifecycle()
    val preview by vm.previewSkin.collectAsStateWithLifecycle()
    val clicks by vm.prefs.clicks.collectAsStateWithLifecycle()
    val skin = skinById(preview ?: saved)
    Lcd.palette = skin.lcd

    // Dark status-bar icons on light bodies, light icons on dark ones.
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !skin.darkBody
            isAppearanceLightNavigationBars = !skin.darkBody
        }
    }

    BackHandler(enabled = vm.stack.size > 1) { vm.back() }

    val showKey by vm.keyDialog.collectAsStateWithLifecycle()
    if (showKey) AcoustIdKeyDialog(vm)
    val newPl by vm.newPlaylist.collectAsStateWithLifecycle()
    newPl?.let { ids ->
        NameDialog(
            title = "New Playlist",
            hint = if (ids.isEmpty()) "Then long-press any song, album or artist to add it." else "${ids.size} song(s) will go in.",
            initial = "Playlist ${vm.playlists.value.size + 1}",
            onCancel = { vm.newPlaylist.value = null },
            onSave = { vm.createPlaylist(it) },
        )
    }
    val showDiscogs by vm.discogsDialog.collectAsStateWithLifecycle()
    if (showDiscogs) {
        val uri = LocalUriHandler.current
        NameDialog(
            title = "Discogs Token",
            hint = "Optional. Lets NotesPlayer search Discogs for box sets and albums MusicBrainz doesn't have. " +
                "Sign in at discogs.com → Settings → Developers → Generate new token, and paste it here.",
            initial = vm.prefs.discogsToken.value,
            onCancel = { vm.discogsDialog.value = false },
            onSave = { vm.saveDiscogsToken(it) },
            label = "Token",
            link = "Open discogs.com/settings/developers ›" to { runCatching { uri.openUri("https://www.discogs.com/settings/developers") } },
        )
    }
    val showYoutube by vm.youtubeDialog.collectAsStateWithLifecycle()
    if (showYoutube) {
        val uri = LocalUriHandler.current
        NameDialog(
            title = "YouTube Key",
            hint = "Optional and free. Lets NotesPlayer look through YouTube playlists for music that isn't on iTunes or MusicBrainz. " +
                "In Google Cloud: make a project, turn on “YouTube Data API v3”, then Credentials → Create credentials → API key, and paste it here. " +
                "By using it you agree to YouTube's Terms of Service (youtube.com/t/terms).",
            initial = vm.prefs.youtubeKey.value,
            onCancel = { vm.youtubeDialog.value = false },
            onSave = { vm.saveYoutubeKey(it) },
            label = "Key",
            link = "Open Google Cloud ›" to { runCatching { uri.openUri("https://console.cloud.google.com/apis/library/youtube.googleapis.com") } },
        )
    }
    val saving by vm.saveDialog.collectAsStateWithLifecycle()
    val opened by vm.external.collectAsStateWithLifecycle()
    if (saving) opened?.let { f ->
        val guess = remember(f) { com.clickwheel.app.meta.NameParser.parseFileName(f.name, emptyList()) }
        SaveFileDialog(
            fileName = com.clickwheel.app.meta.NameParser.stripExtension(f.name),
            title = guess.title ?: com.clickwheel.app.meta.NameParser.stripExtension(f.name),
            artist = guess.artist.orEmpty(),
            known = remember(f) { vm.knownMusicians() },
            isVideo = f.isVideo,
            onCancel = { vm.saveDialog.value = false },
        ) { n, t, a, al -> vm.saveExternal(n, t, a, al) }
    }
    val tagging by vm.tagEdit.collectAsStateWithLifecycle()
    tagging?.let { t -> TagEditDialog(vm, t) }
    val naming by vm.tagThis.collectAsStateWithLifecycle()
    naming?.let { t -> TagThisDialog(vm, t) }
    val editing by vm.editSong.collectAsStateWithLifecycle()
    editing?.let { d ->
        SongEditDialog(d.title, d.artist, remember(d) { vm.knownMusicians() }, onCancel = { vm.editSong.value = null }) { t, a -> vm.saveSongEdit(t, a) }
    }
    val editingVideo by vm.editVideo.collectAsStateWithLifecycle()
    editingVideo?.let { v ->
        SongEditDialog(v.title, v.artist.takeIf { it != "Unknown Artist" }.orEmpty(), remember(v) { vm.knownMusicians() },
            onCancel = { vm.editVideo.value = null }, heading = "Edit Video") { t, a -> vm.saveVideoEdit(t, a) }
    }
    // the box-set easter egg
    val egg by vm.djangoEgg.collectAsStateWithLifecycle()
    if (egg) {
        val fr = vm.french
        AlertDialog(
            onDismissRequest = { vm.djangoEggAnswer(false) },
            title = { Text(if (fr) "Félicitations !" else "Congratulations!", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (fr) "Vous avez un goût excellent ! Voulez-vous aussi ajouter le PDF de ce coffret pour accompagner les enregistrements ?"
                    else "You have excellent taste! Would you like to upload the PDF from this set as well to accompany the recordings?",
                    fontSize = 15.sp,
                )
            },
            confirmButton = { TextButton(onClick = { vm.djangoEggAnswer(true) }) { Text(if (fr) "Oui, choisir le PDF" else "Yes, Choose the PDF") } },
            dismissButton = { TextButton(onClick = { vm.djangoEggAnswer(false) }) { Text(if (fr) "Plus tard" else "Not Now") } },
        )
    }
    val renamingAlbum by vm.renameAlbum.collectAsStateWithLifecycle()
    renamingAlbum?.let { (_, current) ->
        NameDialog(
            title = "Rename Album",
            hint = "Leave blank to go back to the automatic name.",
            initial = current,
            onCancel = { vm.renameAlbum.value = null },
            onSave = { vm.renameAlbumTo(it) },
        )
    }
    val renaming by vm.renamePlaylist.collectAsStateWithLifecycle()
    renaming?.let { id ->
        NameDialog(
            title = "Rename Playlist",
            hint = null,
            initial = vm.playlists.value.firstOrNull { it.id == id }?.name.orEmpty(),
            onCancel = { vm.renamePlaylist.value = null },
            onSave = { vm.renamePlaylistTo(it) },
        )
    }

    val body = remember(skin.pattern, skin.patternColor) {
        Modifier.drawWithCache {
            val w = size.width.toInt(); val h = size.height.toInt()
            val img = if (w > 0 && h > 0 && skin.pattern != Pattern.NONE) {
                ImageBitmap(w, h).also { bmp ->
                    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
                        this, layoutDirection, androidx.compose.ui.graphics.Canvas(bmp), size,
                    ) { drawPattern(skin.pattern, skin.patternColor) }
                }
            } else null
            onDrawBehind { img?.let { drawImage(it) } }
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(skin.bodyTop, skin.bodyBottom)))
            // The body texture is drawn once into a picture and reused: drawn afresh, some patterns (carbon fibre
            // is ~50,000 little shaded squares) took most of every frame, so the wheel stuttered.
            .then(body)
    ) {
        // turning the knob redraws only the knob, not the whole screen
        val onWheel = remember(vm) { { e: WheelEvent -> vm.onWheel(e) } }
        val edgeToEdge by vm.prefs.fullWidth.flow.collectAsStateWithLifecycle()
        val screenBox: @Composable (Modifier) -> Unit = { m ->
            Box(
                m
                    .graphicsLayer()
                    .clip(RoundedCornerShape(if (edgeToEdge) 0.dp else 12.dp))
                    .background(skin.bezel)
                    .padding(if (edgeToEdge) 0.dp else 5.dp)
                    .clip(RoundedCornerShape(if (edgeToEdge) 0.dp else 6.dp))
                    .background(Lcd.bg)
                    .drawWithContent {
                        drawContent()
                        if (Lcd.scanlines) {
                            var y = 0f
                            while (y < size.height) {
                                drawLine(Color.Black.copy(alpha = 0.18f), Offset(0f, y), Offset(size.width, y), 1f)
                                y += 3f
                            }
                        }
                    }
            ) {
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Lcd.font)) {
                    LcdContent(vm)
                }
            }
        }
        val playing by vm.playerState.collectAsStateWithLifecycle()
        val recOn by vm.recActive.collectAsStateWithLifecycle()
        val favsNow by vm.prefs.favorites.collectAsStateWithLifecycle()
        val keyState = KeyState(
            favorite = playing.mediaId?.toLongOrNull()?.let { it in favsNow } == true,
            repeat = playing.repeat,
            shuffle = playing.shuffle,
            // blue only while music is actually playing (white when paused, or while recording)
            playing = playing.isPlaying && !recOn,
        )
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            if (maxWidth > maxHeight) {
                // Sideways: the screen on the left, the controls on the right
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    screenBox(Modifier.weight(1.1f).fillMaxHeight())
                    Spacer(Modifier.width(20.dp))
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        // the controls keep their shape, sized to fit the height
                        val w = minOf(maxWidth, maxHeight * CONTROLS_ASPECT)
                        Controls(
                            skin = skin,
                            clicks = clicks,
                            playing = playing.isPlaying,
                            onEvent = onWheel,
                            modifier = Modifier.graphicsLayer().width(w),
                            recording = recOn,
                            keys = keyState,
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Full-Width Screen: the screen runs right to the phone's edges (bigger videos)
                    screenBox(Modifier.fillMaxWidth().weight(1f).then(if (edgeToEdge) Modifier.layout { measurable, c ->
                        val extra = 40.dp.roundToPx()
                        val p = measurable.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
                        layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
                    } else Modifier))
                    Spacer(Modifier.height(24.dp))
                    Controls(
                        skin = skin,
                        clicks = clicks,
                        playing = playing.isPlaying,
                        onEvent = onWheel,
                        modifier = Modifier.graphicsLayer().widthIn(max = 430.dp),
                        recording = recOn,
                        keys = keyState,
                    )
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        val full by vm.videoFullscreen.collectAsStateWithLifecycle()
        val psFull by vm.playerState.collectAsStateWithLifecycle()
        val fullVideo = full && (vm.stack.last() == Screen.VideoPlayer || (vm.stack.last() == Screen.NowPlaying && psFull.hasVideo))
        // Real full screen: hide the status and navigation bars, and turn sideways for landscape videos.
        LaunchedEffect(fullVideo) {
            val activity = view.context as? Activity ?: return@LaunchedEffect
            val ctrl = WindowCompat.getInsetsController(activity.window, view)
            if (fullVideo) {
                ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctrl.hide(WindowInsetsCompat.Type.systemBars())
                val vs = vm.player()?.videoSize
                if (vs != null && vs.width > vs.height) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ctrl.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        // the visualizer full screen (a tap goes back)
        val vizFull by vm.vizFullscreen.collectAsStateWithLifecycle()
        if (vizFull && vm.stack.last() == Screen.Visualizer && vm.prefs.visualizerOn.value) {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { vm.vizFullscreen.value = false }) { MusicVisualizer(vm, Modifier.fillMaxSize()) }
        }
        if (fullVideo) {
            Box(Modifier.fillMaxSize().background(Color.Black)) { VideoView(vm, inLcd = false) }
        }
        val pdfFull by vm.pdfFullscreen.collectAsStateWithLifecycle()
        val pdfTop = vm.stack.last()
        if (pdfFull && pdfTop is Screen.PdfView) {
            Box(Modifier.fillMaxSize().background(Color(0xFF202124)).systemBarsPadding()) {
                PdfPages(vm, pdfTop.id, Modifier.fillMaxSize(), zoomable = true)
                Text("✕", color = Color.White, fontSize = 22.sp, modifier = Modifier.align(Alignment.TopEnd)
                    .padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000))
                    .clickable { vm.pdfFullscreen.value = false }.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun LcdContent(vm: AppViewModel) {
    val top = vm.stack.last()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val recNow by vm.recActive.collectAsStateWithLifecycle()
    val title = remember(top, lib, recNow) { vm.title(top) }

    val artMode by vm.artMode.collectAsStateWithLifecycle()
    val lastInput by vm.lastInput.collectAsStateWithLifecycle()
    // On the main menu, while music plays, the cover takes over the whole window after a few idle seconds.
    LaunchedEffect(top, lastInput, ps.count > 0) {
        // (not for a voice memo: its words stay on screen)
        if (top == Screen.Main && ps.count > 0 && vm.memoFor(vm.currentTrack()) == null) { delay(6000); vm.artMode.value = true }
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        val info = remember(top, lib) { vm.infoAction(top) }
        // A video gets the whole window, no title bar
        if (top != Screen.VideoPlayer && top != Screen.Visualizer && !(top == Screen.NowPlaying && ps.hasVideo)) Header(title, ps.isPlaying, ps.count > 0, info)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            key(top.key) {
                when (top) {
                    // a video that's filed with the music still shows its picture
                    Screen.NowPlaying -> if (ps.hasVideo) VideoView(vm, inLcd = true) else NowPlayingView(vm)
                    Screen.Visualizer -> MusicVisualizer(vm, Modifier.fillMaxSize().clickable { vm.vizFullscreen.value = true })
                    Screen.VideoPlayer -> VideoView(vm, inLcd = true)
                    is Screen.Notes -> NotesView(vm, top)
                    Screen.Loop -> Column(Modifier.fillMaxSize()) {
                        LoopTimeline(vm)
                        SectionBoxes(vm)
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                    }
                    Screen.Annotate -> Column(Modifier.fillMaxSize()) {
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(0.55f))
                        AnnotationText(vm, Modifier.fillMaxWidth().weight(0.45f))
                    }
                    is Screen.Album, is Screen.Folder, is Screen.PlaylistView -> Column(Modifier.fillMaxSize()) {
                        PlayingInList(vm, top)
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                    }
                    is Screen.MemoView -> Column(Modifier.fillMaxSize()) {
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(0.42f))
                        MemoWords(vm, top.at, Modifier.fillMaxWidth().weight(0.58f))
                    }
                    Screen.Search -> Column(Modifier.fillMaxSize()) {
                        SearchBox(vm)
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                    }
                    Screen.Recorder -> Column(Modifier.fillMaxSize()) {
                        RecorderPanel(vm)
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                    }
                    Screen.Main -> Column(Modifier.fillMaxSize()) {
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                        if (ps.count > 0) NowPlayingBox(vm)
                    }
                    Screen.Memos -> Column(Modifier.fillMaxSize()) {
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                        MemoDeleteBar(vm)
                    }
                    Screen.Videos, is Screen.VideoArtist -> Column(Modifier.fillMaxSize()) {
                        MenuList(vm, top, Modifier.fillMaxWidth().weight(1f))
                        VideoDeleteBar(vm)
                    }
                    is Screen.PdfView -> PdfPages(vm, top.id, Modifier.fillMaxSize().clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null) { vm.pdfFullscreen.value = true })
                    else -> MenuList(vm, top, Modifier.fillMaxSize())
                }
            }
            toast?.let { msg ->
                Text(
                    msg,
                    color = Color.White,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xE6222224))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        // below the list, never over it
        val tip by vm.tipCard.collectAsStateWithLifecycle()
        if (tip && !ps.isPlaying && !recNow && tipFits(top)) TipCard(vm)
    }
    // drawn over everything, so the menu underneath keeps its place
    val idleViz by vm.prefs.idleVisualizer.flow.collectAsStateWithLifecycle()
    val vizOn by vm.prefs.visualizerOn.flow.collectAsStateWithLifecycle()
    if ((top == Screen.Main || top == Screen.NowPlaying) && artMode && ps.count > 0 && !ps.hasVideo) {
        if (idleViz && vizOn) MusicVisualizer(vm, Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { vm.touched() })
        else ArtView(vm)
    }
    }
}

@Composable
private fun Header(title: String, playing: Boolean, hasQueue: Boolean, onInfo: (() -> Unit)? = null) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(26.dp)
            .background(Brush.verticalGradient(listOf(Lcd.headTop, Lcd.headBottom)))
            .drawBehind {
                drawLine(Lcd.headLine, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1.5f)
            }
            .padding(horizontal = 8.dp)
    ) {
        Text(
            title,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = if (onInfo != null) 62.dp else 40.dp),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Lcd.headText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onInfo != null) {
            // Liner notes for this album
            Box(Modifier.align(Alignment.CenterEnd)) {
                InfoButton(enabled = true, tint = Lcd.headText, boxSize = 24.dp, onClick = onInfo)
            }
        }
    }
}

@Composable
private fun PlayGlyph(playing: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val c = Lcd.selBottom
        if (playing) {
            val p = Path().apply { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }
            drawPath(p, c)
        } else {
            drawRect(c, topLeft = Offset(size.width * 0.1f, 0f), size = androidx.compose.ui.geometry.Size(size.width * 0.28f, size.height))
            drawRect(c, topLeft = Offset(size.width * 0.62f, 0f), size = androidx.compose.ui.geometry.Size(size.width * 0.28f, size.height))
        }
    }
}

private fun batteryLevel(ctx: Context): Int =
    (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

@Composable
private fun Battery(modifier: Modifier) {
    val ctx = LocalContext.current
    var level by remember { mutableIntStateOf(batteryLevel(ctx)) }
    LaunchedEffect(Unit) {
        while (true) { delay(60_000); level = batteryLevel(ctx) }
    }
    Canvas(modifier) {
        val nub = size.width * 0.08f
        val w = size.width - nub
        drawRoundRect(Lcd.headText.copy(alpha = 0.7f), size = androidx.compose.ui.geometry.Size(w, size.height), cornerRadius = CornerRadius(2f), style = Stroke(1.5f))
        drawRect(Lcd.headText.copy(alpha = 0.7f), topLeft = Offset(w, size.height * 0.3f), size = androidx.compose.ui.geometry.Size(nub, size.height * 0.4f))
        val fill = (w - 4f) * (level.coerceIn(0, 100) / 100f)
        drawRect(
            brush = Brush.verticalGradient(listOf(Lcd.battery.copy(alpha = 0.7f), Lcd.battery)),
            topLeft = Offset(2f, 2f),
            size = androidx.compose.ui.geometry.Size(fill, size.height - 4f),
        )
    }
}

@Composable
private fun MenuList(vm: AppViewModel, screen: Screen, modifier: Modifier) {
    val lib by vm.library.collectAsStateWithLifecycle()
    val work by vm.work.collectAsStateWithLifecycle()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val perm by vm.hasPermission.collectAsStateWithLifecycle()
    val scanned by vm.scanned.collectAsStateWithLifecycle()
    val version by vm.store.version.collectAsStateWithLifecycle()
    val theme by vm.prefs.skin.collectAsStateWithLifecycle()
    val clicks by vm.prefs.clicks.collectAsStateWithLifecycle()
    val replace by vm.prefs.replaceTags.collectAsStateWithLifecycle()
    val cover by vm.prefs.embedCover.collectAsStateWithLifecycle()
    val key by vm.prefs.acoustIdKey.collectAsStateWithLifecycle()
    val trust by vm.prefs.trustTags.collectAsStateWithLifecycle()
    val hasQueue = ps.count > 0

    val vids by vm.videos.collectAsStateWithLifecycle()
    val hidden by vm.prefs.hidden.collectAsStateWithLifecycle()
    val vfolders by vm.prefs.videoFolders.collectAsStateWithLifecycle()
    val pls by vm.playlists.collectAsStateWithLifecycle()
    val dgt by vm.prefs.discogsToken.collectAsStateWithLifecycle()
    val loopState by vm.loop.collectAsStateWithLifecycle()
    val openedFile by vm.external.collectAsStateWithLifecycle()
    val favs by vm.prefs.favorites.collectAsStateWithLifecycle()
    val recKey by vm.recMenu.collectAsStateWithLifecycle()
    val recBusy by vm.recBusy.collectAsStateWithLifecycle()
    val pdfWork by vm.pdfWork.collectAsStateWithLifecycle()
    val storage by vm.storageFiles.collectAsStateWithLifecycle()
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val ignoredV by vm.prefs.ignoredVideoFolders.collectAsStateWithLifecycle()
    val inFolders by vm.prefs.videosInFolders.flow.collectAsStateWithLifecycle()
    val startOn by vm.prefs.startScreen.flow.collectAsStateWithLifecycle()
    val fullW by vm.prefs.fullWidth.flow.collectAsStateWithLifecycle()
    val lang by vm.prefs.language.flow.collectAsStateWithLifecycle()
    val pdfsV by vm.pdfsVersion.collectAsStateWithLifecycle()
    val pdfVersion by vm.pdfNotesVersion.collectAsStateWithLifecycle()
    val recSplit by vm.prefs.recSplit.collectAsStateWithLifecycle()
    val recPolish by vm.prefs.recPolish.collectAsStateWithLifecycle()
    val recOneTap by vm.prefs.recOneTap.collectAsStateWithLifecycle()
    val memos by vm.memoList.collectAsStateWithLifecycle()
    val heard by vm.listeningVersion.collectAsStateWithLifecycle()
    val notesV by vm.annotationsVersion.collectAsStateWithLifecycle()
    val secV by vm.sectionsVersion.collectAsStateWithLifecycle()
    val annBusy by vm.annotateBusy.collectAsStateWithLifecycle()
    val annNow by vm.annotateNow.collectAsStateWithLifecycle()
    val lastSaved by vm.lastSaved.collectAsStateWithLifecycle()
    val albumEnd by vm.prefs.albumEnd.flow.collectAsStateWithLifecycle()
    val repeatP by vm.prefs.repeat.flow.collectAsStateWithLifecycle()
    val resumeLong by vm.prefs.resumeLong.flow.collectAsStateWithLifecycle()
    val vizOn by vm.prefs.visualizerOn.flow.collectAsStateWithLifecycle()
    val vizStyle by vm.prefs.vizStyle.flow.collectAsStateWithLifecycle()
    val recKind by vm.prefs.recKind.flow.collectAsStateWithLifecycle()
    val shuffleAll by vm.prefs.shuffleAllOn.flow.collectAsStateWithLifecycle()
    val bgIdentify by vm.prefs.bgIdentify.flow.collectAsStateWithLifecycle()
    val memoPicked by vm.memoPicked.collectAsStateWithLifecycle()
    val videoPicked by vm.videoPicked.collectAsStateWithLifecycle()
    val dups by vm.duplicates.collectAsStateWithLifecycle()
    val dupPicked by vm.dupPicked.collectAsStateWithLifecycle()
    val lockOn by vm.lockOn.collectAsStateWithLifecycle()
    val lookupLog by vm.lookupLog.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val ytKey by vm.prefs.youtubeKey.collectAsStateWithLifecycle()
    val ytPaused by vm.prefs.youtubePaused.flow.collectAsStateWithLifecycle()
    val updateCheck by vm.prefs.updateCheck.flow.collectAsStateWithLifecycle()
    // the Speed & Loop and Annotate rows show the current time, so refresh them a few times a second there
    var clock by remember { mutableIntStateOf(0) }
    LaunchedEffect(screen) { if (screen == Screen.Loop || screen == Screen.Annotate) while (true) { delay(250); clock++ } }
    val more = listOf(heard, notesV, secV, annBusy, annNow, lastSaved, albumEnd, repeatP, resumeLong, vizOn, vizStyle, recKind, ps.mediaId, memoPicked, videoPicked, dups, dupPicked, shuffleAll, bgIdentify, lockOn, lookupLog, update, updateCheck, ytKey, ytPaused)
    val items = remember(screen, lib, work, hasQueue, perm, scanned, version, theme, clicks, replace, cover, key, trust, vids, hidden, vfolders, pls, dgt, loopState, clock, openedFile, favs, recKey, recBusy, recSplit, memos, recPolish, recOneTap, pdfWork, pdfsV, pdfVersion, storage, query, ignoredV, inFolders, startOn, fullW, lang, more) {
        if (com.clickwheel.app.data.WheelCheck.running) com.clickwheel.app.data.WheelCheck.menuBuilds.incrementAndGet()
        vm.items(screen)
    }
    SideEffect { vm.visibleItems = items }
    // the song that's playing stays highlighted (as the album plays on) until you turn the wheel
    LaunchedEffect(ps.mediaId, items) {
        if (vm.follows(screen)) {
            val playing = ps.mediaId?.toLongOrNull()
            val at = items.indexOfFirst { playing != null && it.trackId == playing }
            if (at >= 0) vm.selection[screen.key] = at
        }
    }

    val sel = vm.selectionOf(screen).coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = sel)

    // Keep the selected row fully on screen. Rows can be one or two lines tall, so measure rather than count,
    // and re-check after each frame because the list only re-measures after a scroll.
    LaunchedEffect(sel, items.size) {
        repeat(5) {
            val info = listState.layoutInfo
            val start = info.viewportStartOffset
            val end = info.viewportEndOffset
            val vis = info.visibleItemsInfo.firstOrNull { it.index == sel }
            when {
                vis == null && sel < listState.firstVisibleItemIndex -> listState.scrollToItem(sel)
                // below the last visible row: bring it in near the bottom, then the next pass fine-tunes
                vis == null -> listState.scrollToItem((sel - (info.visibleItemsInfo.size - 2).coerceAtLeast(0)).coerceAtLeast(0))
                vis.offset < start -> listState.scrollBy((vis.offset - start).toFloat())
                vis.offset + vis.size > end -> listState.scrollBy((vis.offset + vis.size - end).toFloat())
                else -> return@LaunchedEffect
            }
            withFrameNanos { }
        }
    }

    LazyColumn(modifier, state = listState) {
        itemsIndexed(items) { i, item ->
            MenuRow(item, i == sel, onLong = { vm.longPressItem(i) }) { vm.tapItem(i) }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun MenuRow(item: MenuItem, selected: Boolean, onLong: () -> Unit, onTap: () -> Unit) {
    val bg = if (selected) Modifier.background(Brush.verticalGradient(listOf(Lcd.selTop, Lcd.selBottom))) else Modifier
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (item.progress != null) RowH + (if (item.subProgress != null) 18.dp else 13.dp) else RowH)
            .then(bg)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onLongClick = if (item.longAction != null) onLong else null,
                onClick = onTap,
            )
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // album progress: a dot for each song heard to the end
        item.mark?.let { on ->
            Box(Modifier.width(14.dp), contentAlignment = Alignment.CenterStart) {
                if (on) Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (selected) Lcd.selText else Lcd.selBottom))
            }
        }
        Column(Modifier.weight(1f)) {
            // Long names wrap onto a second line, split evenly ("Cette chanson / est pour vous").
            Text(
                item.label,
                color = if (selected) Lcd.selText else Lcd.text,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = Balanced,
                lineHeight = 19.sp,
            )
            item.detail?.let {
                Text(
                    it,
                    color = if (selected) Lcd.selText.copy(alpha = 0.85f) else Lcd.sub,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            item.progress?.let { p ->
                ProgressBar(p, selected, Modifier.padding(top = 3.dp).fillMaxWidth().height(7.dp))
                item.subProgress?.let { sp ->
                    ProgressBar(sp, selected, Modifier.padding(top = 2.dp).fillMaxWidth(0.5f).height(3.dp))
                }
            }
        }
        if (item.chevron) {
            Text("›", color = if (selected) Lcd.selText else Lcd.sub, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun MainArt(vm: AppViewModel, modifier: Modifier) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val current = vm.currentTrack()
    Box(
        modifier.drawBehind { drawLine(Lcd.headLine, Offset(0f, 0f), Offset(0f, size.height), 1f) },
        contentAlignment = Alignment.Center,
    ) {
        CoverArt(ps.artworkUri?.toString(), current?.t, Modifier.fillMaxSize(), rounded = false)
    }
}

/** Album art from the Cover Art Archive, else the art embedded in the file, else a placeholder. */
@Composable
fun CoverArt(url: String?, track: Track?, modifier: Modifier, rounded: Boolean = true, fit: Boolean = false) {
    val ctx = LocalContext.current
    var thumb by remember(track?.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(track?.id) {
        if (track != null && Build.VERSION.SDK_INT >= 29) {
            thumb = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.loadThumbnail(track.uri, Size(500, 500), null).asImageBitmap() }.getOrNull()
            }
        }
    }
    Box(
        modifier
            .then(if (rounded) Modifier.clip(RoundedCornerShape(3.dp)) else Modifier)
            .background(if (fit) Brush.linearGradient(listOf(Color.Black, Color.Black)) else Brush.linearGradient(listOf(Lcd.selTop, Lcd.selBottom))),
        contentAlignment = Alignment.Center,
    ) {
        // fit = show the whole cover, never cropped
        val scale = if (fit) ContentScale.Fit else ContentScale.Crop
        if (thumb == null && url == null) Text("♪", fontSize = if (fit) 72.sp else 40.sp, color = Lcd.selText.copy(alpha = 0.85f))
        thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = scale) }
        if (url != null) AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = scale)
    }
}


@Composable
private fun AcoustIdKeyDialog(vm: AppViewModel) {
    var text by remember { mutableStateOf(vm.acoustIdKey()) }
    val uri = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = { vm.keyDialog.value = false },
        title = { Text("Identify by sound") },
        text = {
            Column {
                Text(
                    "NotesPlayer listens to each song and looks it up on AcoustID, the free database MusicBrainz uses. " +
                        "It needs a free key: sign in with a MusicBrainz account, register an application (any name, " +
                        "e.g. \"NotesPlayer\"), and paste the API key here.",
                    fontSize = 14.sp,
                )
                Text(
                    "Get a key at acoustid.org ›",
                    color = Lcd.link,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .padding(vertical = 10.dp)
                        .clickable { runCatching { uri.openUri("https://acoustid.org/new-application") } },
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("API key") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { vm.saveAcoustIdKey(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { vm.keyDialog.value = false }) { Text("Cancel") } },
    )
}

@Composable
private fun NameDialog(
    title: String,
    hint: String?,
    initial: String,
    onCancel: () -> Unit,
    onSave: (String) -> Unit,
    label: String = "Name",
    link: Pair<String, () -> Unit>? = null,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column {
                hint?.let { Text(it, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp)) }
                link?.let { (text, open) ->
                    Text(text, color = Lcd.link, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp).clickable { open() })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(label) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}


/** Save an opened file into the library: choose its file name and tags (artist suggestions as you type). */
@Composable
private fun SaveFileDialog(
    fileName: String, title: String, artist: String, known: List<String>, isVideo: Boolean,
    onCancel: () -> Unit, onSave: (String, String, String, String) -> Unit,
) {
    var n by remember { mutableStateOf(fileName) }
    var t by remember { mutableStateOf(title) }
    var a by remember { mutableStateOf(artist) }
    var al by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(true) }
    val q = com.clickwheel.app.meta.Text.norm(a)
    val suggestions = if (picked || q.length < 2) emptyList() else known.filter { k ->
        val x = com.clickwheel.app.meta.Text.norm(k); x != q && (x.startsWith(q) || x.split(' ').any { it.startsWith(q) })
    }.take(4)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (isVideo) "Save Video" else "Save to Library") },
        text = {
            Column {
                Text(if (isVideo) "Saved to Movies/NotesPlayer." else "Saved to Music/NotesPlayer, with these tags written into the file.", fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 8.dp))
                OutlinedTextField(value = n, onValueChange = { n = it }, singleLine = true, label = { Text("File name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = a, onValueChange = { a = it; picked = false }, singleLine = true, label = { Text("Artist") }, modifier = Modifier.fillMaxWidth())
                suggestions.forEach { s ->
                    Text(s, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { a = s; picked = true }.padding(horizontal = 6.dp, vertical = 8.dp))
                }
                if (!isVideo) OutlinedTextField(value = al, onValueChange = { al = it }, singleLine = true, label = { Text("Album (optional)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSave(n, t, a, al) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Edit a song's title and artist. The artist field suggests musicians the library knows as you type. */
@Composable
private fun SongEditDialog(title: String, artist: String, known: List<String>, onCancel: () -> Unit, heading: String = "Edit Song", onSave: (String, String) -> Unit) {
    var t by remember { mutableStateOf(title) }
    var a by remember { mutableStateOf(artist) }
    var picked by remember { mutableStateOf(true) }
    val q = com.clickwheel.app.meta.Text.norm(a)
    val suggestions = if (picked || q.length < 2) emptyList() else known.asSequence()
        .filter { n -> val k = com.clickwheel.app.meta.Text.norm(n); k != q && (k.startsWith(q) || k.split(' ').any { it.startsWith(q) } || k.contains(q)) }
        .sortedBy { n -> val k = com.clickwheel.app.meta.Text.norm(n); if (k.startsWith(q)) 0 else if (k.split(' ').any { it.startsWith(q) }) 1 else 2 }
        .take(5).toList()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(heading) },
        text = {
            Column {
                OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = a,
                    onValueChange = { a = it; picked = false },
                    singleLine = true,
                    label = { Text("Artist") },
                    modifier = Modifier.fillMaxWidth(),
                )
                suggestions.forEach { s ->
                    Text(
                        s,
                        fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().clickable { a = s; picked = true }.padding(horizontal = 6.dp, vertical = 9.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(t, a) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** A memo's words, in a box under its actions; the wheel scrolls on into them. */
@Composable
private fun MemoWords(vm: AppViewModel, at: Long, modifier: Modifier) {
    val memos by vm.memoList.collectAsStateWithLifecycle()
    val m = memos.firstOrNull { it.at == at } ?: return
    val scroll = androidx.compose.foundation.rememberScrollState()
    LaunchedEffect(at) { vm.notesScroll.collect { scroll.animateScrollBy(it * 70f) } }
    LaunchedEffect(scroll.value) { vm.memoTextAtTop = scroll.value == 0 }
    Box(modifier.padding(8.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Lcd.sub.copy(alpha = 0.5f), RoundedCornerShape(8.dp))) {
        Text(m.text, color = Lcd.text, fontSize = 15.sp, lineHeight = 21.sp,
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(10.dp))
    }
}

/** Search: type, and matches appear below as you go. The wheel then moves through them. */
@Composable
private fun SearchBox(vm: AppViewModel) {
    val q by vm.searchQuery.collectAsStateWithLifecycle()
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.compose.foundation.text.BasicTextField(
        value = q,
        onValueChange = { vm.searchQuery.value = it; vm.resetSelection(Screen.Search) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(color = Lcd.text, fontSize = 18.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Lcd.text),
        modifier = Modifier.fillMaxWidth().padding(8.dp).focusRequester(focus)
            .border(1.dp, Lcd.sub.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        decorationBox = { inner -> Box { if (q.isEmpty()) Text("Song, album, artist…", color = Lcd.sub, fontSize = 18.sp); inner() } },
    )
}

/** The tag editor: every common field for one song, or the shared ones for a whole folder. */
@Composable
private fun TagEditDialog(vm: AppViewModel, target: AppViewModel.TagEditTarget) {
    val start by androidx.compose.runtime.produceState<Map<org.jaudiotagger.tag.FieldKey, String>?>(null, target) { value = vm.tagStart(target) }
    val typed = remember(target) { androidx.compose.runtime.mutableStateMapOf<org.jaudiotagger.tag.FieldKey, String>() }
    LaunchedEffect(start) { start?.let { if (typed.isEmpty()) typed.putAll(it) } }
    val folder = target.folder != null
    // a folder edits what its songs share; the title becomes "<title> - 1", "- 2"… in order
    val fields = vm.tagFields.filter { (k, _) -> !folder || k !in setOf(org.jaudiotagger.tag.FieldKey.TRACK, org.jaudiotagger.tag.FieldKey.COMMENT) }
    AlertDialog(
        onDismissRequest = { vm.tagEdit.value = null },
        title = { Text(if (folder) "Tag ${target.songs.size} Songs" else "Edit Tags") },
        text = {
            if (start == null) Text("Reading the file…")
            else Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                if (folder) Text("Leave a field as it is to keep each song's own value. A title here names the songs " +
                    "“Title - 1”, “Title - 2”… in order.", fontSize = 12.sp)
                fields.forEach { (k, label) ->
                    OutlinedTextField(
                        value = typed[k].orEmpty(), onValueChange = { typed[k] = it }, singleLine = k != org.jaudiotagger.tag.FieldKey.COMMENT,
                        label = { Text(if (folder && k == org.jaudiotagger.tag.FieldKey.TITLE) "Title for every song (optional)" else label) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = start != null, onClick = { vm.saveTagEdit(target, start.orEmpty(), typed.toMap()) }) { Text("Save to File${if (folder) "s" else ""}") } },
        dismissButton = { TextButton(onClick = { vm.tagEdit.value = null }) { Text("Cancel") } },
    )
}

/** Tag This: type who an Unknown Artist album or song is by. What's already known is filled in. */
@Composable
private fun TagThisDialog(vm: AppViewModel, target: AppViewModel.TagThisTarget) {
    val start = remember(target) { vm.tagThisStart(target) }
    var title by remember(target) { mutableStateOf(start.title) }
    var artist by remember(target) { mutableStateOf(start.artist) }
    var album by remember(target) { mutableStateOf(start.album) }
    var track by remember(target) { mutableStateOf(start.track) }
    var year by remember(target) { mutableStateOf(start.year) }
    val whole = target.album != null
    @Composable fun field(label: String, value: String, set: (String) -> Unit) = OutlinedTextField(
        value = value, onValueChange = set, singleLine = true, label = { Text(label) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    AlertDialog(
        onDismissRequest = { vm.tagThis.value = null },
        title = { Text(if (whole) "Tag This Album" else "Tag This Song") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text("Type what you know. After saving, Look for This finds the rest.", fontSize = 12.sp)
                if (!whole) field("Title", title) { title = it }
                field("Artist", artist) { artist = it }
                field("Album", album) { album = it }
                if (!whole) field("Track #", track) { track = it.filter(Char::isDigit).take(3) }
                field("Year", year) { year = it.filter(Char::isDigit).take(4) }
            }
        },
        confirmButton = { TextButton(enabled = artist.isNotBlank(), onClick = { vm.saveTagThis(target, TagThisText(title, artist, album, track, year)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { vm.tagThis.value = null }) { Text("Cancel") } },
    )
}

/** Progress bar: a rounded trough with a glossy fill. */
@Composable
private fun ProgressBar(fraction: Float, onSelection: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val r = CornerRadius(size.height / 2)
        val edge = if (onSelection) Lcd.selText else Lcd.sub
        drawRoundRect(edge.copy(alpha = 0.18f), cornerRadius = r)
        val w = size.width * fraction.coerceIn(0f, 1f)
        if (w > 0f) {
            drawRoundRect(
                brush = if (onSelection) Brush.verticalGradient(listOf(Lcd.selText.copy(alpha = 0.95f), Lcd.selText.copy(alpha = 0.7f)))
                else Brush.verticalGradient(listOf(Lcd.selTop, Lcd.selBottom)),
                size = androidx.compose.ui.geometry.Size(w.coerceAtLeast(size.height), size.height),
                cornerRadius = r,
            )
        }
        drawRoundRect(edge.copy(alpha = 0.45f), cornerRadius = r, style = Stroke(1f))
    }
}


/** The song that's playing, along the bottom of the main screen. Tap it for Now Playing, ⓘ for its notes. */
@Composable
private fun NowPlayingBox(vm: AppViewModel) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val d = ps.mediaId?.toLongOrNull()?.let { lib.byId[it] }
    val title = d?.title ?: ps.title
    val memos by vm.memoList.collectAsStateWithLifecycle()
    val memo = remember(d, memos) { vm.memoFor(d) }
    // a voice memo shows what was said instead of artist and album
    val sub = memo?.text ?: listOf(d?.artist ?: ps.artist, d?.album ?: ps.album).filter { it.isNotBlank() }.joinToString(" — ")
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Lcd.headTop, Lcd.headBottom)))
            .drawBehind { drawLine(Lcd.headLine, Offset(0f, 0f), Offset(size.width, 0f), 1.5f) }
            .clickable { vm.push(Screen.NowPlaying) }
            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayGlyph(ps.isPlaying, Modifier.size(8.dp))
                Spacer(Modifier.width(5.dp))
                Text("Now Playing", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Lcd.headText.copy(alpha = 0.6f))
            }
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Lcd.headText, maxLines = 3,
                overflow = TextOverflow.Ellipsis, style = Balanced, lineHeight = 17.sp)
            if (sub.isNotBlank()) {
                Text(sub, fontSize = 11.5.sp, color = Lcd.headText.copy(alpha = 0.7f), maxLines = if (memo != null) 4 else 2,
                    overflow = TextOverflow.Ellipsis, style = Balanced, lineHeight = 14.sp)
            }
        }
        InfoButton(enabled = d != null && vm.hasNotes(d), tint = Lcd.headText) { vm.openNotesForCurrent() }
    }
}


/** The playing song's cover, whole and uncropped, filling the window. Any key or tap brings the menu back. */
@Composable
private fun ArtView(vm: AppViewModel) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val d = ps.mediaId?.toLongOrNull()?.let { lib.byId[it] }
    val album = vm.store.album(d?.info?.releaseId)
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { vm.touched() },
    ) {
        CoverArt(album?.coverUrl ?: ps.artworkUri?.toString(), d?.t, Modifier.fillMaxSize(), rounded = false, fit = true)
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .padding(start = 12.dp, end = 12.dp, top = 22.dp, bottom = 10.dp),
        ) {
            Text(d?.title ?: ps.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = Balanced)
            val sub = listOf(d?.artist ?: ps.artist, d?.album ?: ps.album).filter { it.isNotBlank() }.joinToString(" — ")
            if (sub.isNotBlank()) Text(sub, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Under an album's (folder's, playlist's) title: the song that's playing, when it's one of these – the full
 * name, over two or more lines if it's long.
 */
@Composable
private fun PlayingInList(vm: AppViewModel, screen: Screen) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val lib by vm.library.collectAsStateWithLifecycle()
    val id = ps.mediaId?.toLongOrNull() ?: return
    val inHere = when (screen) {
        is Screen.Album -> lib.albumByKey[screen.albumKey]?.tracks?.any { it.t.id == id } == true
        is Screen.Folder -> lib.byFolder[screen.folder]?.tracks?.any { it.t.id == id } == true
        is Screen.PlaylistView -> vm.playlists.value.firstOrNull { it.id == screen.id }?.trackIds?.contains(id) == true
        else -> false
    }
    if (!inHere) return
    val d = lib.byId[id]
    Row(
        Modifier.fillMaxWidth().background(Lcd.section).clickable { vm.push(Screen.NowPlaying) }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayGlyph(ps.isPlaying, Modifier.size(8.dp))
        Spacer(Modifier.width(7.dp))
        Text(d?.title ?: ps.title, color = Lcd.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 4, overflow = TextOverflow.Ellipsis, style = Balanced, lineHeight = 16.sp, modifier = Modifier.weight(1f))
    }
}

/** Speed & Loop: a box for each section (A, B, C…); press one to loop it. */
@Composable
private fun SectionBoxes(vm: AppViewModel) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val v by vm.sectionsVersion.collectAsStateWithLifecycle()
    val l by vm.loop.collectAsStateWithLifecycle()
    val secs = remember(ps.mediaId, v) { vm.sections(ps.mediaId) }
    if (secs.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        secs.forEachIndexed { i, (letter, a, b) ->
            val on = l.enabled && l.mediaId == ps.mediaId && l.startMs == a && l.endMs == b
            Box(
                Modifier.size(width = 40.dp, height = 32.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (on) Brush.verticalGradient(listOf(Lcd.selTop, Lcd.selBottom)) else Brush.verticalGradient(listOf(Lcd.section, Lcd.section)))
                    .border(1.dp, Lcd.sub.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .clickable { vm.loopSection(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(letter.toString(), color = if (on) Lcd.selText else Lcd.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Annotate: all of this song's notes, in song order, to read (the wheel moves through the list above). */
@Composable
private fun AnnotationText(vm: AppViewModel, modifier: Modifier) {
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val v by vm.annotationsVersion.collectAsStateWithLifecycle()
    val notes = remember(ps.mediaId, v) { ps.mediaId?.toLongOrNull()?.let { vm.notesFor(it) }.orEmpty() }
    Box(modifier.padding(8.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Lcd.sub.copy(alpha = 0.5f), RoundedCornerShape(8.dp))) {
        if (notes.isEmpty()) {
            Text("No notes on this song yet.\nPress ● to stop the music and say something about this moment.",
                color = Lcd.sub, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(10.dp))
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(10.dp)) {
                notes.forEach { n ->
                    Text(com.clickwheel.app.data.Annotations.clock(n.atMs), color = Lcd.link, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { vm.player()?.let { it.seekTo(n.atMs); it.play() } })
                    Text(n.text, color = Lcd.text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
        }
    }
}


/** Voice memos picked for deleting: the bar along the bottom (hold a memo to start; press others to add them). */
@Composable
private fun MemoDeleteBar(vm: AppViewModel) {
    val picked by vm.memoPicked.collectAsStateWithLifecycle()
    if (picked.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().background(Color(0xE6222224)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${picked.size} selected", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text("Cancel", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { vm.memoPicked.value = emptySet() }.padding(horizontal = 12.dp, vertical = 8.dp))
        Spacer(Modifier.width(6.dp))
        Text("Delete", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFD93A3A)).clickable { vm.confirmDeleteMemos() }
                .padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

/** Videos picked for deleting: the same bar along the bottom as for voice memos. */
@Composable
private fun VideoDeleteBar(vm: AppViewModel) {
    val picked by vm.videoPicked.collectAsStateWithLifecycle()
    if (picked.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().background(Color(0xE6222224)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${picked.size} selected", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text("Cancel", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { vm.videoPicked.value = emptySet() }.padding(horizontal = 12.dp, vertical = 8.dp))
        Spacer(Modifier.width(6.dp))
        Text("Delete", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFD93A3A)).clickable { vm.confirmDeleteVideos() }
                .padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

/**
 * A PDF, page by page (pages are drawn as they come into view). The wheel scrolls; the centre button (or a tap)
 * fills the phone with it. Full screen, a double tap zooms in (1×, 2×, 3×) and the page can be moved sideways.
 */
@Composable
fun PdfPages(vm: AppViewModel, id: String, modifier: Modifier, zoomable: Boolean = false) {
    val p = remember(id) { vm.pdfById(id) }
    if (p == null) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("That PDF isn't here any more", color = Lcd.sub, fontSize = 14.sp) }
        return
    }
    val file = remember(p) { vm.pdfFile(p) }
    var count by remember(p) { mutableIntStateOf(-1) }
    LaunchedEffect(p) { count = withContext(Dispatchers.IO) { com.clickwheel.app.data.AttachedPdfs.pageCount(file) } }
    var zoom by remember { mutableStateOf(1f) }
    val state = rememberLazyListState()
    LaunchedEffect(id) { vm.notesScroll.collect { state.animateScrollBy(it * 160f) } }
    BoxWithConstraints(modifier.background(Color(0xFF3A3B3E))) {
        val baseW = maxWidth
        val px = with(LocalDensity.current) { (baseW * zoom).roundToPx() }
        if (count < 0) { Text("Opening…", color = Color.White, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center)); return@BoxWithConstraints }
        if (count == 0) { Text("This PDF can't be shown", color = Color.White, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center)); return@BoxWithConstraints }
        val h = androidx.compose.foundation.rememberScrollState()
        LazyColumn(
            Modifier.fillMaxSize().then(if (zoom > 1f) Modifier.horizontalScroll(h) else Modifier)
                .then(if (zoomable) Modifier.pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { zoom = if (zoom >= 3f) 1f else zoom + 1f })
                } else Modifier),
            state = state,
        ) {
            items(count) { page ->
                val bm by androidx.compose.runtime.produceState<ImageBitmap?>(null, file, page, px) {
                    value = withContext(Dispatchers.IO) { com.clickwheel.app.data.AttachedPdfs.renderPage(file, page, px)?.asImageBitmap() }
                }
                val b = bm
                Box(Modifier.width(baseW * zoom).padding(vertical = 3.dp)) {
                    if (b != null) Image(b, "page ${page + 1}", Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height), contentScale = ContentScale.FillWidth)
                    else Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(Color.White))
                }
            }
        }
    }
}

/** Not next to a picture, a recording or something being typed. */
private fun tipFits(s: Screen) = s != Screen.VideoPlayer && s != Screen.Visualizer && s != Screen.NowPlaying && s != Screen.Recorder &&
    s != Screen.Loop && s != Screen.Annotate && s != Screen.Search && s !is Screen.PdfView && s !is Screen.Notes

/** The small tip card, bottom right under the list. The wheel never lands on it. */
@Composable
private fun TipCard(vm: AppViewModel) {
    var amounts by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.End) {
        Column(Modifier.width(250.dp).clip(RoundedCornerShape(8.dp)).background(Lcd.headBottom)
            .border(1.dp, Lcd.sub.copy(alpha = 0.4f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text("NotesPlayer is free, and made by one guitar maker. If it's helping your playing, you can leave a tip.",
                fontSize = 11.5.sp, lineHeight = 14.sp, color = Lcd.headText)
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
                @Composable fun key(label: String, strong: Boolean = false, act: () -> Unit) =
                    Text(label, fontSize = 11.5.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal, color = Lcd.headText,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = act).padding(horizontal = 4.dp, vertical = 8.dp))
                if (amounts) {
                    com.clickwheel.app.data.Tips.AMOUNTS.forEach { n -> key("$$n", true) { vm.leaveTip(n) } }
                    key("Other") { vm.leaveTip(null) }
                    key("Close") { vm.tipCard.value = false }
                } else {
                    key("Leave a tip", true) { vm.tipsOff(); amounts = true }
                    key("Maybe later") { vm.tipLater() }
                    key("Don't ask again") { vm.tipsOff(); vm.tipCard.value = false }
                }
            }
        }
    }
}
