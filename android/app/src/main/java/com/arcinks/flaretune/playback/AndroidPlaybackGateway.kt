package com.arcinks.flaretune.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import coil.ImageLoader
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.BluetoothLyricsMode
import com.arcinks.flaretune.data.LyricsCoordinator
import com.arcinks.flaretune.model.AvailabilityStatus
import com.arcinks.flaretune.model.ListeningOrigin
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongRelations
import com.arcinks.flaretune.model.TrackAvailability
import com.arcinks.flaretune.model.TrackCapabilities
import com.arcinks.flaretune.model.relations
import com.arcinks.flaretune.model.stripOnlineAudioQuality
import com.arcinks.flaretune.model.withOnlineAudioQuality
import com.arcinks.flaretune.data.readSongRelations
import com.arcinks.flaretune.data.putSongRelations
import org.json.JSONObject
import com.arcinks.flaretune.ui.PlaybackSnapshot
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AndroidPlaybackGateway(private val context: Context, private val runtime: PlaybackRuntime) : PlaybackGateway {
    override val state = MutableStateFlow(PlaybackSnapshot())
    private val livePositionMs = MutableStateFlow(0L)
    override val positionMsFlow: StateFlow<Long> = livePositionMs
    override val sleepTimerFlow: StateFlow<SleepTimerState> get() = runtime.sleepTimer.state
    override val sharedLyricsCoordinator: LyricsCoordinator get() = runtime.lyricsCoordinator
    override val trackFailureEvents get() = runtime.trackFailureEvents
    override val audioSettings get() = runtime.audioSettings
    override fun setAudioSettings(settings: AudioPlaybackSettings) = runtime.setAudioSettings(settings)
    override fun setBluetoothLyricsMode(mode: BluetoothLyricsMode) {
        runtime.setBluetoothLyricsMode(mode)
    }
    override fun setSleepTimer(minutes: Int) {
        if (controller != null && runtime.connection?.network?.isActive == true) runtime.sleepTimer.setSleepTimer(minutes)
    }
    override fun setSleepTimerEndOfTrack() {
        if (controller?.currentMediaItem != null) runtime.sleepTimer.setSleepTimerEndOfTrack()
    }
    override fun setSleepTimerFinishCurrentTrack(enabled: Boolean) {
        val timer = runtime.sleepTimer
        val timedActive = timer.state.value.mode == SleepTimerMode.TIMED
        if (timedActive || !enabled || controller?.currentMediaItem != null) {
            timer.setSleepTimerFinishCurrentTrack(enabled)
        }
    }
    override fun cancelSleepTimer() { runtime.sleepTimer.cancel() }
    override val imageLoader: ImageLoader? get() = runtime.imageLoader
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val visible = MutableStateFlow(false)
    private val playing = MutableStateFlow(false)
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            update(player)
        }
    }
    init {
        scope.launch {
            combine(visible, playing) { shown, active -> shown to active }
                .distinctUntilChanged()
                .collectLatest { (shown, active) ->
                    if (!shown) return@collectLatest
                    syncProgressFromController()
                    if (!active) return@collectLatest
                    while (isActive) {
                        delay(200)
                        syncProgressFromController()
                    }
                }
        }
    }
    private fun syncProgressFromController() {
        val player = controller ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        if (livePositionMs.value != pos) livePositionMs.value = pos
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        if (dur > 0L && dur != state.value.durationMs) {
            state.value = state.value.copy(positionMs = pos, durationMs = dur)
        }
    }
    override fun prepareSession(connection: ActiveConnection) {
        if (runtime.connection?.network !== connection.network) {
            runtime.install(connection)
        }
    }
    override suspend fun connect(connection: ActiveConnection) {
        if (controller != null && runtime.connection?.network === connection.network) return
        disconnect()
        runtime.install(connection)
        val next = MediaController.Builder(context, SessionToken(context,
            ComponentName(context, PlaybackService::class.java))).buildAsync()
        future = next
        val connected = withTimeout(12_000) {
            suspendCancellableCoroutine { continuation ->
                next.addListener({
                    try {
                        val value = next.get()
                        if (continuation.isActive && future === next) continuation.resume(value)
                        else MediaController.releaseFuture(next)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }, ContextCompat.getMainExecutor(context))
                continuation.invokeOnCancellation { MediaController.releaseFuture(next) }
            }
        }
        if (!connection.network.isActive || runtime.connection?.network !== connection.network || future !== next) {
            MediaController.releaseFuture(next)
            return
        }
        controller = connected
        connected.addListener(listener)
        update(connected)
    }
    private fun update(player: Player) {
        val snapshot = player.playbackSnapshot()
        state.value = snapshot
        livePositionMs.value = snapshot.positionMs
        playing.value = snapshot.playing
    }
    override fun play(songs: List<Song>, index: Int) = startQueue(songs, index, null, null)
    override fun play(songs: List<Song>, index: Int, shuffle: Boolean) = startQueue(songs, index, shuffle, null)
    override fun playFromOrigin(songs: List<Song>, index: Int, shuffle: Boolean, origin: ListeningOrigin) =
        startQueue(songs, index, shuffle, origin)

    private val onlineQuality: OnlineAudioQuality get() = runtime.audioSettings.value.onlineQuality

    private fun startQueue(songs: List<Song>, index: Int, shuffle: Boolean?, origin: ListeningOrigin?) {
        if (index !in songs.indices) return
        val request = ListeningRequest(origin)
        val quality = onlineQuality
        controller?.run {
            if (shuffle != null) shuffleModeEnabled = shuffle
            setMediaItems(songs.map { it.item(quality).withListeningRequest(request) }, index, 0)
            prepare()
            play()
        }
    }
    override fun playSingleAsNext(song: Song): Boolean {
        if (!song.canPlay) return false
        val currentController = controller ?: return false
        val command = SessionCommand(PLAYBACK_PLAY_SINGLE_NEXT, Bundle.EMPTY)
        if (currentController.availableSessionCommands.contains(command)) {
            currentController.sendCustomCommand(command, song.toSingleNextBundle())
            return true
        }
        return playSingleAsNext(currentController, song.item(onlineQuality).withListeningRequest(ListeningRequest()))
    }
    override fun enqueue(songs: List<Song>, next: Boolean) {
        val quality = onlineQuality
        controller?.let { enqueuePlayerSongs(it, songs.filter { song -> song.canPlay }.map { song -> song.item(quality) }, next) }
    }
    override fun clearQueue() {
        runtime.sleepTimer.cancel()
        val preservedShuffle = controller?.shuffleModeEnabled ?: state.value.shuffle
        val preservedRepeatMode = controller?.repeatMode ?: state.value.repeatMode
        controller?.run { stop(); clearMediaItems() }
        runtime.queueRepository?.save(PlaybackSnapshot(shuffle = preservedShuffle, repeatMode = preservedRepeatMode))
        playing.value = false
        livePositionMs.value = 0L
        state.value = state.value.copy(current = null, queue = emptyList(), currentIndex = -1,
            previousQueueIndex = null, nextQueueIndex = null,
            shuffle = preservedShuffle, repeatMode = preservedRepeatMode,
            playing = false, buffering = false, positionMs = 0, durationMs = 0, failed = false)
    }
    override fun togglePlay() {
        controller?.run {
            if (isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING)) {
                pause()
            } else {
                if (playbackState == Player.STATE_ENDED) seekToDefaultPosition()
                play()
            }
        }
    }
    override fun restartCurrent(): Boolean {
        val currentController = controller ?: return false
        if (currentController.currentMediaItem == null) return false
        currentController.seekTo(0)
        currentController.play()
        livePositionMs.value = 0L
        return true
    }
    override fun next() { controller?.let(::nextTrack) }
    override fun previous() { controller?.let(::previousTrack) }
    override fun seekTo(positionMs: Long) {
        controller?.run {
            if (duration > 0) {
                val clamped = positionMs.coerceIn(0, duration)
                seekTo(clamped)
                livePositionMs.value = clamped
            }
        }
    }
    override fun toggleShuffle() { controller?.run { shuffleModeEnabled = !shuffleModeEnabled } }
    override fun cycleRepeat() { controller?.run { repeatMode = (repeatMode + 1) % 3 } }
    override fun setPlaybackMode(shuffle: Boolean, repeatMode: Int) {
        controller?.run {
            shuffleModeEnabled = shuffle
            this.repeatMode = repeatMode.coerceIn(0, 2)
        }
    }
    override fun select(index: Int) {
        controller?.run { if (index in 0 until mediaItemCount) { seekToDefaultPosition(index); play() } }
    }
    override fun removeQueueItem(index: Int) { controller?.let { removePlayerQueueItem(it, index) } }
    override fun moveQueueItem(fromIndex: Int, toIndex: Int) { controller?.let { movePlayerQueueItem(it, fromIndex, toIndex) } }
    override fun removeQueueItemIfUnchanged(index: Int, expectedQueue: List<Song>): Boolean {
        val active = controller ?: return false
        if (index !in expectedQueue.indices || !active.matchesQueue(expectedQueue)) return false
        removePlayerQueueItem(active, index)
        return true
    }

    override fun moveQueueItemIfUnchanged(fromIndex: Int, toIndex: Int, expectedQueue: List<Song>): Boolean {
        val active = controller ?: return false
        if (fromIndex !in expectedQueue.indices || toIndex !in expectedQueue.indices ||
            fromIndex == toIndex || !active.matchesQueue(expectedQueue)
        ) return false
        movePlayerQueueItem(active, fromIndex, toIndex)
        return true
    }

    private fun Player.matchesQueue(expectedQueue: List<Song>): Boolean =
        mediaItemCount == expectedQueue.size && expectedQueue.indices.all { getMediaItemAt(it).song() == expectedQueue[it] }

    override fun restoreQueue(songs: List<Song>, currentIndex: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) {
        controller?.let {
            val quality = onlineQuality
            restorePlayerQueue(it, songs.map { song -> song.item(quality) }, currentIndex, positionMs, shuffle, repeatMode)
            update(it)
        }
    }
    override fun retry() {
        controller?.run { prepare(); play() }
    }
    override fun stopAndClear() {
        runtime.sleepTimer.cancel()
        runtime.detachLocalData()
        controller?.run { stop(); clearMediaItems() }
        disconnect()
        runtime.clear()
        livePositionMs.value = 0L
        state.value = PlaybackSnapshot()
    }
    private fun disconnect() {
        playing.value = false
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }
    override fun setUiVisible(visible: Boolean) {
        val wasVisible = this.visible.value
        this.visible.value = visible
        if (wasVisible && !visible) runtime.notifyUiBackgrounded()
    }
    override fun release() { disconnect(); scope.cancel() }
}

internal const val EXTRA_ORIGINAL_TITLE = "original_title"
internal const val EXTRA_ORIGINAL_ARTIST = "original_artist"

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal fun Song.item(quality: OnlineAudioQuality = OnlineAudioQuality.DEFAULT): MediaItem {
    val cleanUrl = stripOnlineAudioQuality(audioUrl)
    val playbackUrl = withOnlineAudioQuality(cleanUrl, this, quality)
    return MediaItem.Builder().setMediaId(id).setUri(playbackUrl)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setArtworkUri(Uri.parse(coverUrl?.takeIf { it.isNotBlank() } ?: DEFAULT_ALBUM_ARTWORK_URI))
            .setExtras(Bundle().apply {
                putString(EXTRA_ORIGINAL_TITLE, title)
                putString(EXTRA_ORIGINAL_ARTIST, artist)
                // Queue persistence, checkpoints and history keep the clean base URL only.
                putString("audio_url", cleanUrl); putDouble("duration_seconds", durationSeconds); putString("language", language)
                putString("song_relations_v1", JSONObject().putSongRelations(id, relations).toString())
                cataloged?.let { putBoolean("cataloged", it) }
                putAudioFields(this@item)
            })
            .build()).build()
}

internal fun MediaItem.song(): Song {
    val links = try {
        mediaMetadata.extras?.getString("song_relations_v1")?.takeIf { it.length <= 64 * 1024 }
            ?.let { JSONObject(it).readSongRelations(mediaId) } ?: SongRelations()
    } catch (_: Exception) { SongRelations() }
    val extras = mediaMetadata.extras
    val rawTitle = if (extras?.containsKey(EXTRA_ORIGINAL_TITLE) == true) {
        extras.getString(EXTRA_ORIGINAL_TITLE)?.takeIf { it.isNotEmpty() } ?: mediaMetadata.title?.toString() ?: mediaId
    } else {
        mediaMetadata.title?.toString() ?: mediaId
    }
    val rawArtist = if (extras?.containsKey(EXTRA_ORIGINAL_ARTIST) == true) {
        extras.getString(EXTRA_ORIGINAL_ARTIST) ?: ""
    } else {
        mediaMetadata.artist?.toString() ?: ""
    }
    return Song(
        id = mediaId,
        title = rawTitle,
        artist = rawArtist,
        album = mediaMetadata.albumTitle?.toString() ?: "",
        durationSeconds = extras?.getDouble("duration_seconds") ?: 0.0,
        audioUrl = extras?.getString("audio_url") ?: "",
        coverUrl = mediaMetadata.artworkUri?.toString()?.takeUnless { it == DEFAULT_ALBUM_ARTWORK_URI },
        language = extras?.getString("language"),
        source = links.source,
        artists = links.artists,
        artistId = links.artistId,
        albumId = links.albumId,
        mediaType = extras?.getString("media_type") ?: "audio",
        recordingVersion = extras?.getString("recording_version"),
        capabilities = extras?.readCapabilities() ?: TrackCapabilities(),
        availability = extras?.readAvailability() ?: TrackAvailability(),
        audioSizeBytes = extras?.getLong("audio_size_bytes")?.takeIf { it > 0 },
        audioSha256 = extras?.getString("audio_sha256"),
        trackGainDb = extras?.finiteDouble("track_gain_db"),
        trackPeak = extras?.finiteDouble("track_peak"),
        trackNumber = extras?.getInt("track_number", -1)?.takeIf { it >= 0 },
        discNumber = extras?.getInt("disc_number", -1)?.takeIf { it >= 0 },
        cataloged = if (extras?.containsKey("cataloged") == true) extras.getBoolean("cataloged") else null,
    )
}

internal fun Bundle.putAudioFields(song: Song) {
    putString("media_type", song.mediaType)
    putString("recording_version", song.recordingVersion)
    putBoolean("cap_stream", song.capabilities.stream)
    putBoolean("cap_seek", song.capabilities.seek)
    putString("availability_status", song.availability.status.wire)
    putString("availability_reason", song.availability.reason)
    song.audioSizeBytes?.let { putLong("audio_size_bytes", it) }
    putString("audio_sha256", song.audioSha256)
    song.trackGainDb?.let { putDouble("track_gain_db", it) }
    song.trackPeak?.let { putDouble("track_peak", it) }
    song.trackNumber?.let { putInt("track_number", it) }
    song.discNumber?.let { putInt("disc_number", it) }
}

internal fun Bundle.readCapabilities(): TrackCapabilities = TrackCapabilities(
    stream = getBoolean("cap_stream", true),
    seek = getBoolean("cap_seek", true),
)

internal fun Bundle.readAvailability(): TrackAvailability = TrackAvailability(
    status = AvailabilityStatus.fromWire(getString("availability_status")),
    reason = getString("availability_reason"),
)

internal fun Bundle.finiteDouble(key: String): Double? = getDouble(key, Double.NaN).takeIf(Double::isFinite)
