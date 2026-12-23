package com.arcinks.flaretune.playback

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionError
import com.arcinks.flaretune.ClientApplication
import com.arcinks.flaretune.MainActivity
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.BluetoothLyricsMode
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.isLocalSource
import com.arcinks.flaretune.ui.PlaybackSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class PlaybackService : MediaSessionService() {
    // Notification and system media text follow the saved interface language as well.
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.arcinks.flaretune.data.AppLocale.wrap(newBase))
    }

    private var mediaSession: MediaSession? = null
    private var activeConnection: ActiveConnection? = null
    private var network: com.arcinks.flaretune.data.SessionNetwork? = null
    private var playerListener: Player.Listener? = null
    private var qualifiedListening: QualifiedListeningTracker? = null
    private var systemControls: SystemMediaControls? = null
    private var sleepTimer: PlaybackSleepTimer? = null
    private var audioManager: AudioManager? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var hasBluetoothAudioOutput: Boolean = false
    private var bluetoothLyricsController: BluetoothLyricsController? = null
    private var coverPrewarmer: CoverArtworkPrewarmer? = null
    private var recovery: PlaybackRecovery? = null
    private var connectivity: PlaybackConnectivity? = null
    private var crossfade: PlaybackCrossfade? = null
    private var focus: PlaybackAudioFocus? = null
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val bitmapScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // A newly created empty Player must not erase the queue being loaded from disk.
    private val queuePersistence = QueuePersistenceTracker(SystemClock::elapsedRealtime)

    @Suppress("DEPRECATION")
    override fun onCreate() {
        super.onCreate()
        val app = application as ClientApplication
        val runtime = app.playbackRuntime
        val connection = runtime.connection
        if (connection == null || !connection.network.isActive || connection.auth.mustChangePassword) {
            stopSelf()
            return
        }
        activeConnection = connection
        network = connection.network
        runtime.syncBluetoothLyricsModeFromPreferences(app.translationPreferences)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(R.drawable.ic_notification)
            },
        )
        val dataSource = OkHttpDataSource.Factory(connection.network.mediaClient)
        val capturedId = connection.auth.account.id
        val isCurrent = {
            runtime.connection?.network === connection.network && connection.network.isActive &&
                connection.auth.account.id == capturedId && !connection.auth.mustChangePassword
        }
        val playbackSources = PlaybackSourceOverrides(dataSource)
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        val loadErrorPolicy = PlaybackLoadErrorPolicy(networkAvailable = { connectivity?.isAvailable ?: true })
        fun createLane(): PlaybackLane {
            val audio = PlaybackAudioProcessor()
            val renders = PlaybackRenderers(this, audio)
            val player = ExoPlayer.Builder(this, renders)
                .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(playbackSources.factory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy))
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .setAudioAttributes(attributes, false)
                .setHandleAudioBecomingNoisy(true)
                .build()
            val lane = PlaybackLane(player, audio)
            player.addAnalyticsListener(object : AnalyticsListener {
                override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                    val age = System.currentTimeMillis() - playoutStartSystemTimeMs
                    if (age in 0L..1_000L) this@PlaybackService.crossfade?.observeOutputStart(lane, SystemClock.elapsedRealtime() - age)
                }
            })
            return lane
        }
        val firstLane = createLane()
        val engine = firstLane.player.apply {
            preloadConfiguration = ExoPlayer.PreloadConfiguration(3_000_000L)
            repeatMode = Player.REPEAT_MODE_ALL
        }
        val player = PersistentTransportPlayer(engine)
        val recovery = PlaybackRecovery(connection, persistenceScope,
            networkAvailable = { connectivity?.isAvailable ?: true },
            isCurrent = isCurrent,
            onWaitingChanged = player::invalidateSystemMetadata,
            onTrackFailed = {
                runtime.reportTrackFailure(connection, it)
                mediaSession?.sendError(SessionError(SessionError.ERROR_IO, getString(R.string.ft_playback_track_skipped)))
            },
            refreshSource = playbackSources::refresh,
            quality = { runtime.audioSettings.value.onlineQuality },
        ).also {
            this.recovery = it
            it.attach(engine)
            player.recovery = it
        }
        connectivity = PlaybackConnectivity(this, recovery::onConnectivityChanged)
        var audibleHandoff: AudibleHandoff? = null
        val transitionWakeups = Channel<Unit>(Channel.CONFLATED)
        val crossfade = PlaybackCrossfade(firstLane, ::createLane, SystemClock::elapsedRealtime, isCurrent,
            onTickRequested = { transitionWakeups.trySend(Unit) },
            resumeAfterBoundary = { this@PlaybackService.focus?.request(true) },
            onAudibleFallback = { heard ->
                observeListening(player)
                audibleHandoff = heard
            }) { incoming, heard ->
            observeListening(player)
            audibleHandoff = heard
            recovery.attach(incoming.player)
            player.adoptPlayer(incoming.player)
        }.also {
            this.crossfade = it
            player.crossfade = it
            it.adopt(runtime.audioSettings.value)
        }
        val focus = PlaybackAudioFocus(this, attributes, player, { crossfade.focusGain = it }, crossfade::invalidate).also {
            this.focus = it
            player.focus = it
        }
        runtime.registerAuthorityRevocation(this) {
            recovery.close()
            crossfade.close()
            focus.stopped()
            crossfade.active.player.run { pause(); stop(); clearMediaItems() }
        }
        val btController = BluetoothLyricsController(persistenceScope) {
            player.invalidateSystemMetadata()
        }.also { bluetoothLyricsController = it }
        player.setSystemMetadataTransform { item, baseMetadata, isPlaying ->
            applySystemLyricsMetadata(item, baseMetadata, btController.applied, isPlaying)
        }
        audioManager = getSystemService(AudioManager::class.java)
        hasBluetoothAudioOutput = queryHasBluetoothAudioOutput(audioManager)
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                refreshBluetoothAudioRoute(player)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                refreshBluetoothAudioRoute(player)
            }
        }
        audioDeviceCallback = deviceCallback
        audioManager?.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        val timerWakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FlareTune:SleepTimer").apply { setReferenceCounted(false) }
        sleepTimer = runtime.sleepTimer.also { timer ->
            timer.attach(this, persistenceScope, object : PlaybackSleepTimer.Target {
                override var gain: Float
                    get() = crossfade.sleepGain
                    set(value) { crossfade.sleepGain = value }
                override var pauseAtEndOfTrack: Boolean
                    get() = crossfade.active.player.pauseAtEndOfMediaItems
                    set(value) { crossfade.setSleepBoundary(value) }
                override fun pause() { player.pause() }
            }, SystemClock::elapsedRealtime,
                acquireWakeLock = { timeoutMs -> timerWakeLock.acquire(timeoutMs) },
                releaseWakeLock = { if (timerWakeLock.isHeld) timerWakeLock.release() })
        }
        systemControls = SystemMediaControls(this, connection, persistenceScope, app.systemMediaFavorites, isCurrent = {
            runtime.connection?.network === connection.network
        }, quality = { runtime.audioSettings.value.onlineQuality })
        val attribution = ListeningAttribution()
        val admittedTracks = mutableSetOf<String>()
        qualifiedListening = QualifiedListeningTracker(
            onQualified = { song ->
                if (isCurrent() && player.currentMediaItem?.mediaId == song.id) {
                    val request = player.currentMediaItem?.listeningRequest()
                    runtime.history?.record(song)
                    runtime.playEvents?.record(song, attribution.qualified(request), request?.origin)
                }
            },
            onAdmitted = { song ->
                // Ten audible seconds admit an external track into the shared catalog. This is
                // independent from the 30-second history rule and never blocks playback.
                if (!song.isLocalSource() && isCurrent() && player.currentMediaItem?.mediaId == song.id &&
                    admittedTracks.add(song.id)) {
                    persistenceScope.launch {
                        runCatching { withContext(Dispatchers.IO) { connection.api.admitTrack(song.id) } }
                            .onFailure { admittedTracks.remove(song.id) }
                    }
                }
            },
        )
        val prewarmer = CoverArtworkPrewarmer(this, { runtime.imageLoader }, bitmapScope).also {
            coverPrewarmer = it
        }
        val playbackActive = MutableStateFlow(player.isPlaying)
        playerListener = object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                    queuePersistence.markStructureChanged()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playbackActive.value = isPlaying
                if (!isPlaying) recovery.sample()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (sleepTimer?.state?.value?.mode == SleepTimerMode.END_OF_TRACK &&
                    reason in setOf(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)) {
                    sleepTimer?.cancel()
                }
                qualifiedListening?.onMediaItemTransition()
                attribution.transition(reason) {
                    (0 until player.mediaItemCount).mapNotNullTo(mutableSetOf()) {
                        player.getMediaItemAt(it).listeningRequest()?.token
                    }
                }
                audibleHandoff?.takeIf { it.song.id == mediaItem?.mediaId }?.let { qualifiedListening?.seedAudibleHandoff(it) }
                audibleHandoff = null
                syncBluetoothLyricsActivation(player)
                refreshBluetoothLyricsMetadata(player)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                qualifiedListening?.onPositionDiscontinuity()
                syncBluetoothLyricsActivation(player)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && !focus.suspended) focus.stopped()
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
                    sleepTimer?.onTrackEnded(this@PlaybackService)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    focus.stopped()
                    sleepTimer?.onTrackEnded(this@PlaybackService)
                }
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.size() == 1 && events.contains(Player.EVENT_MEDIA_METADATA_CHANGED)) return
                playbackActive.value = player.isPlaying
                val shouldSaveQueue = events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                ) || (!player.isPlaying && events.containsAny(
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                ))
                if (shouldSaveQueue) saveQueue(player, immediate = true)
                observeListening(player)
                systemControls?.observePlayer(player)
                refreshBluetoothLyricsMetadata(player)
                if (events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED,
                    )
                ) {
                    prewarmer.prewarm(player)
                }
            }
        }.also(player::addListener)
        val activity = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val fallbackArtwork by lazy {
            DataSourceBitmapLoader(
                DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(),
                dataSource,
                null,
                PLAYER_PREWARM_ARTWORK_PX,
            )
        }
        val artwork = CoilBitmapLoader(
            context = this,
            imageLoaderProvider = { runtime.imageLoader },
            fallbackLoaderProvider = { fallbackArtwork },
            scope = bitmapScope,
        )
        mediaSession = MediaSession.Builder(this, player).setSessionActivity(activity)
            .setBitmapLoader(artwork).setCallback(systemControls!!)
            .setSessionExtras(systemControls!!.sessionExtras).build()
        systemControls!!.attach(mediaSession!!)
        persistenceScope.launch {
            runtime.bluetoothLyricsMode.collect { mode ->
                syncBluetoothLyricsActivation(player, mode, hasBluetoothAudioOutput)
                refreshBluetoothLyricsMetadata(player)
            }
        }
        persistenceScope.launch {
            runtime.lyricsCoordinator.state.collect {
                refreshBluetoothLyricsMetadata(player)
            }
        }
        persistenceScope.launch {
            var appliedQuality: OnlineAudioQuality? = null
            runtime.audioSettings.collect { settings ->
                crossfade.adopt(settings)
                val quality = settings.onlineQuality
                if (appliedQuality != quality) {
                    appliedQuality = quality
                    // Only unplayed entries change; the current track and its seek stay untouched.
                    player.delegateExoPlayer?.let { engine -> rewriteQueuedMediaItems(engine, quality) }
                }
            }
        }
        persistenceScope.launch {
            runtime.uiBackgroundEvents.collect {
                mediaSession?.player?.let { current -> saveQueue(current, immediate = true) }
            }
        }
        persistenceScope.launch {
            while (isActive) {
                crossfade.tick()
                val delayMs = crossfade.nextTickMs
                if (delayMs == null) {
                    transitionWakeups.receive()
                } else {
                    withTimeoutOrNull(delayMs) { transitionWakeups.receive() }
                }
            }
        }
        persistenceScope.launch {
            playbackActive.collectLatest { playing ->
                if (!playing) return@collectLatest
                while (isActive) {
                    delay(500)
                    val current = mediaSession?.player ?: return@collectLatest
                    if (!current.isPlaying) return@collectLatest
                    recovery.sample()
                    observeListening(current)
                    advanceBluetoothLyricsPosition(current)
                    saveQueue(current, immediate = false)
                }
            }
        }
    }

    private fun refreshBluetoothAudioRoute(player: Player) {
        crossfade?.resetOutputTiming()
        hasBluetoothAudioOutput = queryHasBluetoothAudioOutput(audioManager)
        syncBluetoothLyricsActivation(player)
        refreshBluetoothLyricsMetadata(player)
    }

    private fun syncBluetoothLyricsActivation(
        player: Player,
        mode: BluetoothLyricsMode = (application as ClientApplication).playbackRuntime.bluetoothLyricsMode.value,
        hasBt: Boolean = hasBluetoothAudioOutput,
    ) {
        val captured = network ?: return
        val conn = activeConnection ?: return
        val runtime = (application as ClientApplication).playbackRuntime
        if (runtime.connection?.network !== captured || !captured.isActive) return
        if (!isBluetoothLyricsActiveForRoute(mode, hasBt)) return
        runtime.lyricsCoordinator.activate(conn, player.currentMediaItem?.song())
        runtime.lyricsCoordinator.updatePosition(player.currentPosition.coerceAtLeast(0L))
    }

    private fun advanceBluetoothLyricsPosition(player: Player) {
        val captured = network ?: return
        val conn = activeConnection ?: return
        val runtime = (application as ClientApplication).playbackRuntime
        if (runtime.connection?.network !== captured || !captured.isActive) return
        if (!player.isPlaying) return
        if (!isBluetoothLyricsActiveForRoute(runtime.bluetoothLyricsMode.value, hasBluetoothAudioOutput)) return
        runtime.lyricsCoordinator.activate(conn, player.currentMediaItem?.song())
        runtime.lyricsCoordinator.updatePosition(player.currentPosition.coerceAtLeast(0L))
    }

    private fun refreshBluetoothLyricsMetadata(player: Player) {
        val captured = network
        val runtime = (application as ClientApplication).playbackRuntime
        if (captured == null || runtime.connection?.network !== captured || !captured.isActive) {
            bluetoothLyricsController?.update(
                song = null,
                isPlaying = false,
                lyricState = runtime.lyricsCoordinator.state.value,
                mode = BluetoothLyricsMode.OFF,
                hasBluetoothAudioOutput = false,
            )
            return
        }
        bluetoothLyricsController?.update(
            song = player.currentMediaItem?.song(),
            isPlaying = player.isPlaying,
            lyricState = runtime.lyricsCoordinator.state.value,
            mode = runtime.bluetoothLyricsMode.value,
            hasBluetoothAudioOutput = hasBluetoothAudioOutput,
        )
    }

    private fun observeListening(player: Player) {
        val captured = network ?: return
        val runtime = (application as ClientApplication).playbackRuntime
        if (runtime.connection?.network !== captured || !captured.isActive) return
        sleepTimer?.observeTrack(this, player.currentPosition.coerceAtLeast(0),
            player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0, player.isPlaying)
        // Progress sampling does not rebuild the full queue every half-second.
        qualifiedListening?.observe(com.arcinks.flaretune.ui.PlaybackSnapshot(
            current = player.currentMediaItem?.song(), playing = player.isPlaying,
            buffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition.coerceAtLeast(0),
            durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0,
            failed = player.playerError != null,
        ))
    }
    private fun saveQueue(player: Player, immediate: Boolean = true) {
        val captured = network ?: return
        val runtime = (application as ClientApplication).playbackRuntime
        if (runtime.connection?.network !== captured || !captured.isActive) return
        val snapshot = queuePersistence.buildSnapshotIfDirty(player, immediate) ?: return
        // Check immediately before save as well; repository generation guards async disk work.
        if (runtime.connection?.network === captured && captured.isActive) runtime.queueRepository?.save(snapshot)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        val captured = network ?: return null
        val runtime = (application as ClientApplication).playbackRuntime
        return mediaSession.takeIf { captured.isActive && runtime.connection?.network === captured }
    }

    override fun onDestroy() {
        (application as ClientApplication).playbackRuntime.unregisterAuthorityRevocation(this)
        connectivity?.close()
        connectivity = null
        recovery?.close()
        recovery = null
        sleepTimer?.detach(this)
        sleepTimer = null
        crossfade?.close()
        crossfade = null
        focus?.close()
        focus = null
        audioDeviceCallback?.let { callback -> audioManager?.unregisterAudioDeviceCallback(callback) }
        audioDeviceCallback = null
        audioManager = null
        bluetoothLyricsController?.clear()
        bluetoothLyricsController = null
        coverPrewarmer?.clear()
        coverPrewarmer = null
        mediaSession?.player?.let { player ->
            observeListening(player)
            saveQueue(player)
            (player as? PersistentTransportPlayer)?.setSystemMetadataTransform(null)
        }
        systemControls?.close()
        systemControls = null
        persistenceScope.cancel()
        bitmapScope.cancel()
        mediaSession?.run {
            playerListener?.let(player::removeListener)
            player.release()
            release()
        }
        playerListener = null
        qualifiedListening = null
        activeConnection = null
        mediaSession = null
        network = null
        super.onDestroy()
    }
}

/**
 * Tracks queue structure and playback cursor dirtiness on the player looper so
 * unchanged states skip disk writes and progress updates avoid re-parsing up to
 * 500 [MediaItem] entries on every tick.
 */
internal class QueuePersistenceTracker(
    private val elapsedRealtime: () -> Long,
    private val progressIntervalMs: Long = PROGRESS_PERSIST_INTERVAL_MS,
    private val minProgressDeltaMs: Long = MIN_PROGRESS_DELTA_MS,
) {
    private data class SavedCursor(
        val structureRevision: Long,
        val empty: Boolean,
        val currentIndex: Int,
        val positionMs: Long,
        val shuffle: Boolean,
        val repeatMode: Int,
    )

    private var seenNonEmptyQueue = false
    private var structureDirty = true
    private var structureRevision = 0L
    private var cachedQueue: List<Song> = emptyList()
    private var lastSaved: SavedCursor? = null
    private var lastSavedAtMs: Long = Long.MIN_VALUE

    fun markStructureChanged() {
        structureDirty = true
    }

    fun buildSnapshotIfDirty(player: Player, immediate: Boolean): PlaybackSnapshot? {
        val count = player.mediaItemCount
        if (count > 0) seenNonEmptyQueue = true
        if (!seenNonEmptyQueue) return null

        val needsRebuild = structureDirty || cachedQueue.size != count
        val empty = count == 0
        val currentIndex = if (empty) -1 else player.currentMediaItemIndex
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val shuffle = player.shuffleModeEnabled
        val repeatMode = player.repeatMode

        val previous = lastSaved
        val metadataChanged = previous == null ||
            previous.empty != empty ||
            previous.currentIndex != currentIndex ||
            previous.shuffle != shuffle ||
            previous.repeatMode != repeatMode
        val positionChanged = previous == null || previous.positionMs != positionMs

        if (!needsRebuild && !metadataChanged && !positionChanged) {
            return null
        }

        val now = elapsedRealtime()
        if (!immediate && !needsRebuild && !metadataChanged) {
            val elapsed = if (lastSavedAtMs == Long.MIN_VALUE) Long.MAX_VALUE else now - lastSavedAtMs
            val delta = abs(positionMs - previous.positionMs)
            if (elapsed < progressIntervalMs || delta < minProgressDeltaMs) {
                return null
            }
        }

        if (needsRebuild) {
            val rebuilt = if (empty) emptyList() else List(count) { player.getMediaItemAt(it).song() }
            if (rebuilt != cachedQueue) {
                cachedQueue = rebuilt
                structureRevision++
            }
            structureDirty = false
            if (previous != null && previous.structureRevision == structureRevision && !metadataChanged && !positionChanged) {
                return null
            }
        }

        val queue = cachedQueue
        val cursor = SavedCursor(
            structureRevision = structureRevision,
            empty = queue.isEmpty(),
            currentIndex = if (queue.isEmpty()) -1 else currentIndex,
            positionMs = positionMs,
            shuffle = shuffle,
            repeatMode = repeatMode,
        )
        lastSaved = cursor
        lastSavedAtMs = now

        return PlaybackSnapshot(
            current = queue.getOrNull(cursor.currentIndex),
            queue = queue,
            currentIndex = cursor.currentIndex,
            playing = false,
            buffering = false,
            positionMs = cursor.positionMs,
            durationMs = 0L,
            shuffle = cursor.shuffle,
            repeatMode = cursor.repeatMode,
            failed = false,
        )
    }

    companion object {
        const val PROGRESS_PERSIST_INTERVAL_MS = 8_000L
        const val MIN_PROGRESS_DELTA_MS = 1_000L
    }
}
