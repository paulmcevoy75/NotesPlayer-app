package com.clickwheel.app.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PlayerState(
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUri: Uri? = null,
    val isPlaying: Boolean = false,
    val index: Int = 0,
    val count: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    /** The file has a picture (a video, even one that's filed with the music). */
    val hasVideo: Boolean = false,
    val speed: Float = 1f,
    /** Player.REPEAT_MODE_OFF / _ALL / _ONE */
    val repeat: Int = Player.REPEAT_MODE_OFF,
    /** The queue played to its end (nothing more to play). */
    val ended: Boolean = false,
)

/** Connects the UI to PlaybackService. */
class PlayerConnection(private val context: Context) {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    /** Things asked for before the player was connected, done in order once it is. */
    private val pending = ArrayList<(MediaController) -> Unit>()

    /** The song now playing came up by itself when the one before ended (nobody picked it or pressed next). */
    var ranOn = false; private set

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { ranOn = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO }
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            controller = runCatching { f.get() }.getOrNull()
            controller?.addListener(listener)
            refresh()
            val c = controller
            val todo = pending.toList(); pending.clear()
            if (c != null) todo.forEach { runCatching { it(c) } }
        }, ContextCompat.getMainExecutor(context))
    }

    /** The live player, for attaching a video surface. */
    fun player(): Player? = controller

    fun release() {
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else { pending += block; connect() }
    }

    fun refresh() {
        val c = controller ?: return
        val md = c.mediaMetadata
        _state.value = PlayerState(
            mediaId = c.currentMediaItem?.mediaId,
            title = md.title?.toString().orEmpty(),
            artist = md.artist?.toString().orEmpty(),
            album = md.albumTitle?.toString().orEmpty(),
            artworkUri = md.artworkUri,
            isPlaying = c.isPlaying,
            index = c.currentMediaItemIndex,
            count = c.mediaItemCount,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.coerceAtLeast(0),
            shuffle = c.shuffleModeEnabled,
            hasVideo = runCatching { c.currentTracks.containsType(androidx.media3.common.C.TRACK_TYPE_VIDEO) }.getOrDefault(false),
            speed = c.playbackParameters.speed,
            repeat = c.repeatMode,
            ended = c.playbackState == Player.STATE_ENDED,
        )
    }

    /** [shuffle] null keeps the Shuffle key's setting. */
    fun play(items: List<MediaItem>, start: Int, shuffle: Boolean? = null, positionMs: Long = 0L, autoPlay: Boolean = true) = withController { c ->
        if (shuffle != null) c.shuffleModeEnabled = shuffle
        c.setMediaItems(items, start.coerceIn(0, (items.size - 1).coerceAtLeast(0)), positionMs.coerceAtLeast(0))
        c.prepare()
        if (autoPlay) c.play()
    }

    /** Queue songs to play right after the current one (or start them if nothing is playing). */
    fun playNext(items: List<MediaItem>) = withController { c ->
        if (c.mediaItemCount == 0) { c.setMediaItems(items); c.prepare(); c.play() }
        else c.addMediaItems(c.currentMediaItemIndex + 1, items)
    }

    fun togglePlay() = withController { c ->
        if (c.mediaItemCount == 0) return@withController
        if (c.isPlaying) c.pause() else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() }
    }

    fun next() = withController { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }

    fun previous() = withController { c ->
        if (c.currentPosition > 3000 || !c.hasPreviousMediaItem()) c.seekTo(0) else c.seekToPreviousMediaItem()
    }

    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun setShuffle(on: Boolean) = withController { it.shuffleModeEnabled = on }

    /** Player.REPEAT_MODE_OFF / _ALL / _ONE */
    fun setRepeat(mode: Int) = withController { it.repeatMode = mode }

    fun seekBy(ms: Long) = withController { c ->
        c.seekTo((c.currentPosition + ms).coerceIn(0, c.duration.coerceAtLeast(0)))
    }

    /** Replace metadata of queued items after tags are identified (keeps playback going). */
    fun updateMetadata(transform: (MediaItem) -> MediaItem?) = withController { c ->
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            val n = transform(item) ?: continue
            if (i != c.currentMediaItemIndex) c.replaceMediaItem(i, n)
        }
    }
}
