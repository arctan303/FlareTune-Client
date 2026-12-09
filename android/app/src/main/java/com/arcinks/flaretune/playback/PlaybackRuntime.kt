package com.arcinks.flaretune.playback

import android.content.Context
import android.content.Intent
import coil.ImageLoader
import coil.disk.DiskCache
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.BluetoothLyricsMode
import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.LyricsCoordinator
import com.arcinks.flaretune.data.PlaybackHistoryRepository
import com.arcinks.flaretune.data.PlaybackQueueRepository
import com.arcinks.flaretune.data.TranslationPreferences
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.offline.OfflineMediaRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PlaybackRuntime(
    private val context: Context,
    val history: PlaybackHistoryRepository? = null,
    val queueRepository: PlaybackQueueRepository? = null,
    val playEvents: com.arcinks.flaretune.data.PlayEventRepository? = null,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val offlineMedia: OfflineMediaRepository? = null,
) {
    val sleepTimer = PlaybackSleepTimer()
    val lyricsCoordinator = LyricsCoordinator(scope, ioDispatcher,
        savedLyrics = { connection, song -> offlineMedia?.savedLyrics(connection, song) },
        requests = offlineMedia?.lyricRequests,
    )
    private val mutableBluetoothLyricsMode = MutableStateFlow(BluetoothLyricsMode.OFF)
    val bluetoothLyricsMode: StateFlow<BluetoothLyricsMode> = mutableBluetoothLyricsMode.asStateFlow()
    @Volatile private var bluetoothLyricsModeSet = false
    private val mutableTrackFailures = MutableSharedFlow<Song>(extraBufferCapacity = 8)
    val trackFailureEvents = mutableTrackFailures.asSharedFlow()
    private val mutableUiBackgroundEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val uiBackgroundEvents = mutableUiBackgroundEvents.asSharedFlow()
    private val audioPreferences = AudioPlaybackPreferences(context)
    private val mutableAudioSettings = MutableStateFlow(AudioPlaybackSettings())
    val audioSettings = mutableAudioSettings.asStateFlow()
    private val audioSettingsLock = Any()
    private var audioSettingsRevision = 0L

    init {
        scope.launch(ioDispatcher) {
            val loaded = runCatching { audioPreferences.read() }.getOrDefault(AudioPlaybackSettings())
            synchronized(audioSettingsLock) {
                if (audioSettingsRevision == 0L) {
                    mutableAudioSettings.value = loaded
                }
            }
        }
    }
    private var authorityOwner: Any? = null
    private var revokeAuthority: (() -> Unit)? = null
    // Coil 2.x ImageLoader.shutdown does not close DiskCache. Keep one journal owner per directory.
    private val imageDiskCaches = mutableMapOf<String, DiskCache>()

    internal fun diskCacheFor(identity: HistoryIdentity): DiskCache {
        val key = imageCacheIdentity(identity)
        return synchronized(imageDiskCaches) {
            imageDiskCaches.getOrPut(key) {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("coil_image_cache_v2").resolve(key))
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
        }
    }
    @Volatile var connection: ActiveConnection? = null
        private set
    var imageLoader: ImageLoader? = null
        private set
    @Volatile private var speakerLocalTransport: Pair<Any, SpeakerLocalTransport>? = null
    private val speakerController = lazy {
        SpeakerPlaybackController(
            scope, ioDispatcher, { connection }, { speakerLocalTransport?.second },
            PrivateSpeakerOutputCheckpoint(context),
        )
    }
    val speakerPlayback: SpeakerPlaybackController get() = speakerController.value

    internal fun attachSpeakerTransport(owner: Any, transport: SpeakerLocalTransport) {
        speakerLocalTransport = owner to transport
        speakerPlayback.lockReplacement(transport)
    }

    internal fun detachSpeakerTransport(owner: Any) {
        if (speakerLocalTransport?.first === owner) speakerLocalTransport = null
    }

    fun install(next: ActiveConnection) {
        if (connection?.network === next.network) return
        clear()
        connection = next
        offlineMedia?.attach(next)
        val identity = HistoryIdentity(next.network.address.origin, next.auth.account.id)
        history?.bind(identity)
        queueRepository?.bind(identity)
        playEvents?.bind(identity, next) { connection?.network === next.network && next.network.isActive }
        imageLoader = ImageLoader.Builder(context)
            .okHttpClient(next.network.mediaClient)
            .diskCache { diskCacheFor(identity) }
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }

    fun detachLocalData() {
        history?.detach()
        queueRepository?.detach()
    }

    internal fun registerAuthorityRevocation(owner: Any, stop: () -> Unit) {
        authorityOwner = owner
        revokeAuthority = stop
    }

    internal fun unregisterAuthorityRevocation(owner: Any) {
        if (authorityOwner !== owner) return
        authorityOwner = null
        revokeAuthority = null
    }

    internal fun reportTrackFailure(captured: ActiveConnection, song: Song) {
        if (connection?.network === captured.network && captured.network.isActive) mutableTrackFailures.tryEmit(song)
    }

    internal fun notifyUiBackgrounded() {
        mutableUiBackgroundEvents.tryEmit(Unit)
    }

    fun setAudioSettings(settings: AudioPlaybackSettings) {
        val normalized = settings.valid()
        synchronized(audioSettingsLock) {
            audioSettingsRevision++
            if (mutableAudioSettings.value == normalized) return
            mutableAudioSettings.value = normalized
        }
        audioPreferences.save(normalized)
    }

    fun setBluetoothLyricsMode(mode: BluetoothLyricsMode) {
        bluetoothLyricsModeSet = true
        mutableBluetoothLyricsMode.value = mode
    }

    fun syncBluetoothLyricsModeFromPreferences(preferences: TranslationPreferences) {
        if (bluetoothLyricsModeSet) return
        val persisted = runCatching { preferences.readBluetoothLyricsMode() }.getOrDefault(BluetoothLyricsMode.OFF)
        if (!bluetoothLyricsModeSet) {
            mutableBluetoothLyricsMode.value = persisted
        }
    }

    fun clear() {
        sleepTimer.cancel()
        lyricsCoordinator.clear()
        // Remove authority before either repository changes or the old Service tears down.
        val retired = connection
        connection = null
        if (retired != null && speakerController.isInitialized()) speakerPlayback.authorityEnded(retired)
        val revoke = revokeAuthority
        authorityOwner = null
        revokeAuthority = null
        revoke?.invoke()
        offlineMedia?.detach()
        playEvents?.clear()
        detachLocalData()
        imageLoader?.memoryCache?.clear()
        imageLoader?.shutdown()
        imageLoader = null
        context.stopService(Intent(context, PlaybackService::class.java))
    }
}


/** The same private artwork URL may return different bytes for two accounts. */
internal fun imageCacheIdentity(identity: HistoryIdentity): String {
    val normalized = identity.normalized()
    return java.security.MessageDigest.getInstance("SHA-256")
        .digest((normalized.origin + "\u0000" + normalized.accountId).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
