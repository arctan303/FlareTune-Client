package com.arcinks.flaretune.offline

import android.content.Context
import android.content.ComponentName
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.DiagnosticEvents
import com.arcinks.flaretune.data.DiagnosticOperation
import com.arcinks.flaretune.data.DiagnosticResult
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.LyricRequestLane
import com.arcinks.flaretune.data.LyricsCache
import com.arcinks.flaretune.data.isCacheableTerminalLyrics
import com.arcinks.flaretune.model.AlbumDetail
import com.arcinks.flaretune.model.ArtistDetail
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistShelf
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.libraryRef
import com.arcinks.flaretune.model.mergeCoverRevision
import com.arcinks.flaretune.model.mergeRevisions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Owns one offline catalog binding. Caches and downloads stay partitioned on disk. */
@OptIn(UnstableApi::class)
class OfflineMediaRepository(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val storageDirectory = context.noBackupFilesDir
    private val files = storageDirectory.resolve("offline_media_v1")
    private val settings = context.getSharedPreferences("offline_media_v1", Context.MODE_PRIVATE)
    @Volatile private var cacheEnabled = settings.getBoolean("cache_enabled", true)
    @Volatile private var cacheLimit = settings.getLong("cache_limit", DEFAULT_AUDIO_CACHE_BYTES).coerceIn(MIN_CACHE_BYTES, MAX_CACHE_BYTES)
    private val audioCache by lazy {
        AudioCache(context, context.cacheDir.resolve("audio_stream_v1"),
            { if (cacheEnabled) cacheLimit else 0L }, ::invalidate)
    }
    internal val lyricsCache = LyricsCacheStore(context.cacheDir.resolve("lyrics_cache_v1"))
    private val guardedLyricsCache = object : LyricsCache {
        override fun epoch(identity: HistoryIdentity): Long = synchronized(lock) {
            lyricsCache.epoch(identity)
        }
        override fun get(identity: HistoryIdentity, songId: String, recordingVersion: String?): LyricDocument? = synchronized(lock) {
            if (identityKey(identity) in revoked) null
            else lyricsCache.get(identity, songId, recordingVersion)
        }
        override fun put(
            identity: HistoryIdentity,
            songId: String,
            recordingVersion: String?,
            document: LyricDocument,
            etag: String?,
        ) = synchronized(lock) {
            if (identityKey(identity) !in revoked) {
                lyricsCache.put(identity, songId, recordingVersion, document, etag)
            }
        }
        override fun putIfEpoch(
            identity: HistoryIdentity,
            expectedEpoch: Long,
            songId: String,
            recordingVersion: String?,
            document: LyricDocument,
            etag: String?,
            admit: () -> Boolean,
        ): Boolean = synchronized(lock) {
            if (identityKey(identity) in revoked) false
            else lyricsCache.putIfEpoch(identity, expectedEpoch, songId, recordingVersion, document, etag, admit)
        }
        override fun remove(identity: HistoryIdentity, songId: String) = synchronized(lock) {
            lyricsCache.remove(identity, songId)
        }
        override fun clearAccount(identity: HistoryIdentity) = synchronized(lock) {
            lyricsCache.clearAccount(identity)
        }
        override fun clearAll() = synchronized(lock) {
            lyricsCache.clearAll()
        }
    }
    private val scheduler by lazy { context.getSystemService(JobScheduler::class.java) }
    private val jobComponent = ComponentName(context, OfflineDownloadJobService::class.java)
    private val initialNetworkStatus = networkStatus(context.getSystemService(ConnectivityManager::class.java))
    private val connectivity = MutableStateFlow(initialNetworkStatus)
    private val networkReady = CompletableDeferred<Unit>()
    private val mutableNetworkAvailable = MutableStateFlow(initialNetworkStatus.connected)
    val networkAvailable = mutableNetworkAvailable.asStateFlow()
    private val mutableState = MutableStateFlow(emptyState())
    val state = mutableState.asStateFlow()
    private val mutableDownloadProgress = MutableStateFlow<OfflineDownloadProgress?>(null)
    internal val downloadProgress = mutableDownloadProgress.asStateFlow()
    private var binding: Binding? = null
    private val ownerEpochs = mutableMapOf<String, Long>()
    private var publishedBinding: Binding? = null
    @Volatile private var uiVisible = false
    private var worker: Job? = null
    private var backgroundWorker: Job? = null
    private var backgroundFinishingWithoutRetry = false
    private var onlineObserver: Job? = null
    private val revoked = settings.getStringSet("revoked_owners", emptySet()).orEmpty().toMutableSet()
    val lyricRequests = LyricRequestLane(
        restorePending = { connection ->
            val active = capture(connection)
            synchronized(lock) {
                if (active == null || !authorized(active)) null
                else index(active).let { saved -> saved.pendingLyrics ?: saved.downloads.values.firstOrNull {
                    it.lyricsStatus == OfflineLyricsStatus.PENDING ||
                        (it.lyricsStatus == OfflineLyricsStatus.PAUSED && it.lyricsReference != null)
                }?.let { it.song.id to it.lyricsReference } }
            }
        },
        rememberPending = { connection, pending ->
            capture(connection)?.let { active -> update(active) { it.copy(pendingLyrics = pending) } }
        },
        lyricsCache = guardedLyricsCache,
    )
    private val queue = OfflineDownloadQueue(lyricRequests)

    private class Binding(val connection: ActiveConnection, val owner: String, val store: OfflineStore, var index: OfflineIndex? = null) {
        val retries = mutableMapOf<String, Any>()
        var foregroundDownloads: ForegroundDownloads? = null
        val browsingStore = OfflineBrowsingStore(store.directory, connection.network.address)
        var browsing: OfflineBrowsingSnapshot? = null
        var playlistWriteRevision = 0L
        var audioObservationRevision = 0L
        val observedAudio = mutableMapOf<String, ObservedAudio>()
        var playlistSync: Deferred<LibrarySyncResult>? = null
        var playlistSyncOnlyChanged = false
        var playlistSyncObservedRevision: Long? = null
        var audioVersionSync: Deferred<LibrarySyncResult>? = null
    }

    private class ForegroundDownloads(val token: String = UUID.randomUUID().toString()) {
        val songs = mutableSetOf<String>()
        var running = false
    }

    private data class ObservedAudio(val revision: Long, val song: Song)

    init {
        scope.launch { observeNetwork(context) }
        scope.launch {
            for (change in changes) {
                delay(150)
                runCatching { audioCache.trim() }
                runCatching { publish() }
            }
        }
        invalidate()
    }

    @android.annotation.SuppressLint("UseKtx")
    fun attach(connection: ActiveConnection) {
        val owner = identityKey(HistoryIdentity(connection.network.address.origin, connection.auth.account.id))
        synchronized(lock) {
            if (connection.auth.mustChangePassword || !connection.network.isActive) return
            if (binding?.connection === connection) return
            clearBinding()
            if (connection.network.onlineVerified.value && !connection.auth.mustChangePassword && revoked.remove(owner)) {
                settings.edit().putStringSet("revoked_owners", revoked.toSet()).apply()
            }
            if (owner in revoked) return
            val next = Binding(connection, owner, OfflineStore(files.resolve(owner), connection.network.address))
            ownerEpochs[owner] = (ownerEpochs[owner] ?: 0L) + 1L
            binding = next
            onlineObserver = scope.launch {
                connection.network.onlineVerified.collect {
                    synchronized(lock) { updateDownloadProgress(next) }
                    invalidate()
                    if (it) kickWorker()
                }
            }
        }
        invalidate()
        kickWorker()
        scope.launch { scheduleBackgroundIfNeeded() }
    }

    fun detach() {
        synchronized(lock) { clearBinding() }
        invalidate()
    }

    @android.annotation.SuppressLint("UseKtx") // Persist account revocation before a subsequent process can restore it.
    fun revoke(identity: HistoryIdentity) {
        synchronized(lock) {
            val owner = identityKey(identity)
            if (revoked.add(owner) && !settings.edit().putStringSet("revoked_owners", revoked.toSet()).commit()) {
                DiagnosticEvents.record(DiagnosticOperation.LOCAL, DiagnosticResult.STORAGE)
            }
            if (binding?.owner == owner) clearBinding()
            lyricsCache.clearAccount(identity)
        }
        invalidate()
    }

    fun clearLyricsCache(identity: HistoryIdentity) = synchronized(lock) {
        lyricsCache.clearAccount(identity)
    }

    fun clearAllLyricsCache() = synchronized(lock) {
        lyricsCache.clearAll()
    }

    private fun clearBinding() {
        binding?.playlistSync?.cancel()
        binding?.audioVersionSync?.cancel()
        binding?.foregroundDownloads = null
        binding = null
        publishedBinding = null
        worker?.cancel()
        worker = null
        backgroundWorker?.cancel()
        backgroundWorker = null
        onlineObserver?.cancel()
        onlineObserver = null
        mutableDownloadProgress.value = null
        mutableState.value = emptyState()
    }

    private fun emptyState() = OfflineLibraryState(
        connected = connectivity.value.connected,
        wifi = connectivity.value.wifi,
        cacheEnabled = cacheEnabled,
        cacheLimitBytes = cacheLimit,
    )

    private fun authorized(active: Binding): Boolean = binding === active && active.owner !in revoked &&
        active.connection.network.isActive && !active.connection.auth.mustChangePassword

    private fun capture(connection: ActiveConnection? = null): Binding? = synchronized(lock) {
        binding?.takeIf { authorized(it) && (connection == null || it.connection === connection) }
    }

    fun snapshot(connection: ActiveConnection): OfflineLibraryState = synchronized(lock) {
        val active = capture(connection)
        if (active != null && publishedBinding === active) mutableState.value
        else emptyState().copy(retained = mutableState.value.retained)
    }

    internal suspend fun readBrowsing(connection: ActiveConnection): OfflineBrowsingSnapshot {
        val active = capture(connection) ?: return OfflineBrowsingSnapshot()
        return withContext(Dispatchers.IO) {
            synchronized(lock) {
                if (!authorized(active)) return@synchronized OfflineBrowsingSnapshot()
                val saved = browsing(active)
                val details = runCatching { index(active).playlists }.getOrDefault(emptyList())
                val detailSummaries = details.associate { it.playlist.id to it.playlist }
                val summaries = saved.playlists?.map { summary ->
                    detailSummaries[summary.id]?.mergeRevisions(summary) ?: summary
                }
                val ids = summaries?.mapTo(mutableSetOf()) { it.id }
                val retained = if (ids == null) details else details.filter { it.playlist.id in ids }
                saved.copy(playlists = summaries, playlistDetails = retained.withPlaylistCovers(summaries))
                    .withoutDeletedPlaylists(saved.deletedPlaylistIds)
            }
        }
    }

    internal suspend fun updateBrowsing(
        connection: ActiveConnection,
        transform: (OfflineBrowsingSnapshot) -> OfflineBrowsingSnapshot,
    ): Boolean {
        val active = capture(connection) ?: return false
        return withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()[Job]
            synchronized(lock) {
                job?.ensureActive()
                if (!authorized(active)) return@synchronized false
                val before = browsing(active)
                val candidate = transform(before)
                val media = if (candidate.playlists !== before.playlists) runCatching { index(active) }.getOrNull() else null
                val after = writeBrowsing(active, before, candidate, advancesPlaylistWrites = true,
                    playlistDetails = media?.playlists.orEmpty())
                if (media != null) update(active) { it.copy(playlists = it.playlists.withPlaylistCovers(after.playlists)) }
                true
            }
        }
    }

    private fun browsing(active: Binding): OfflineBrowsingSnapshot = active.browsing ?: runCatching { active.browsingStore.read() }
        .getOrElse { error ->
            if (error is Exception) DiagnosticEvents.record(DiagnosticOperation.LOCAL, DiagnosticEvents.failure(error))
            OfflineBrowsingSnapshot()
        }.also { active.browsing = it }

    private fun writeBrowsing(
        active: Binding,
        before: OfflineBrowsingSnapshot,
        candidate: OfflineBrowsingSnapshot,
        advancesPlaylistWrites: Boolean = false,
        playlistDetails: List<PlaylistDetail> = emptyList(),
    ): OfflineBrowsingSnapshot {
        val library = candidate.personalLibrary
        val shelf = candidate.playlistShelf
        val previousPlaylists = before.playlists.orEmpty().associateBy { it.id }
        val detailSummaries = playlistDetails.associate { it.playlist.id to it.playlist }
        val after = candidate.copy(
            personalLibrary = library?.takeIf { it.revision >= (before.personalLibrary?.revision ?: 0L) } ?: before.personalLibrary,
            playlistShelf = shelf?.takeIf { it.revision >= (before.playlistShelf?.revision ?: 0L) } ?: before.playlistShelf,
            playlists = if (candidate.playlists === before.playlists) before.playlists else candidate.playlists?.map { summary ->
                val previous = previousPlaylists[summary.id]
                val detail = detailSummaries[summary.id]
                val known = if (previous != null && detail != null) previous.mergeRevisions(detail) else previous ?: detail
                known?.mergeRevisions(summary) ?: summary
            } ?: before.playlists,
        ).withoutDeletedPlaylists(before.deletedPlaylistIds + candidate.deletedPlaylistIds)
            .forStorage(active.connection.network.address, before)
        if (before == after) return before
        active.browsingStore.write(after)
        active.browsing = after
        if (advancesPlaylistWrites && (before.playlists != after.playlists || before.playlistShelf != after.playlistShelf ||
                before.personalLibrary != after.personalLibrary)) active.playlistWriteRevision++
        return after
    }

    private fun List<PlaylistDetail>.withPlaylistCovers(summaries: List<PlaylistSummary>?): List<PlaylistDetail> {
        if (summaries.isNullOrEmpty()) return this
        val byId = summaries.associateBy { it.id }
        return map { detail ->
            val summary = byId[detail.playlist.id]
            if (summary == null) detail else detail.copy(playlist = detail.playlist.mergeCoverRevision(summary))
        }
    }

    internal fun playbackDataSource(connection: ActiveConnection, upstream: DataSource.Factory, isCurrent: () -> Boolean) =
        PlaybackSources(connection, upstream, isCurrent)

    internal inner class PlaybackSources(
        private val connection: ActiveConnection,
        private val upstream: DataSource.Factory,
        private val isCurrent: () -> Boolean,
    ) : DataSource.Factory, AutoCloseable {
        private var closed = false

        private fun permits(active: Binding) = !closed && isCurrent() && authorized(active)

        override fun createDataSource(): DataSource {
            val active = capture(connection)
            return RoutedAudioSource(
                authorized = { active != null && synchronized(lock) { permits(active) } },
            ) { spec ->
                val owner = requireNotNull(active)
                playbackSource(owner, spec, upstream)
            }
        }

        /** Save metadata from actual playback so complete stream spans survive cold start. */
        fun rememberSong(song: Song) {
            val active = capture(connection) ?: return
            if (!supportsCache(song) || !isManagedAudioUrl(connection, song.audioUrl)) return
            val key = synchronized(lock) {
                if (!permits(active)) return
                mediaKey(song)
            } ?: return
            scope.launch {
                runCatching {
                    update(active) { it.copy(songs = it.songs + (key to song)) }
                    saveCover(active, song.coverUrl)
                }
            }
        }

        override fun close() {
            synchronized(lock) {
                closed = true
            }
        }
    }

    private fun playbackSource(
        active: Binding,
        spec: DataSpec,
        upstream: DataSource.Factory,
    ): Pair<DataSource, DataSpec> {
        val connection = active.connection
        if (spec.uri.pendingPlaybackSongId() != null) throw PendingPlaybackSourceException()
        val local = spec.uri.scheme == LOCAL_SCHEME
        val managed = isManagedAudioUrl(connection, spec.uri.toString())
        val key = spec.key?.takeIf { parseKey(it) != null } ?: spec.uri.toString().takeIf { local && parseKey(it) != null }
        if (local && (key == null || key != spec.uri.toString())) throw IOException("Invalid local media URL")
        if (key != null && (local || managed)) {
            completedFile(active, key)?.let { saved ->
                return FileDataSource() to spec.buildUpon().setUri(Uri.fromFile(saved)).build()
            }
            if ((local || !connection.network.onlineVerified.value) && cacheEnabled && audioCache.completeLength(active.owner, key) != null) {
                return audioCache.source(active.owner) to spec.buildUpon().setKey(key).build()
            }
            if (local && !online(active)) throw PendingPlaybackSourceException()
            if (!connection.network.onlineVerified.value) throw IOException("Media requires a network connection")
            val (songId, version) = requireNotNull(parseKey(key))
            val resolved = if (local) resolveLocalPlayback(active, songId, key) else null
            val uri = resolved?.audioUrl?.let(Uri::parse) ?: spec.uri
            val checked = versionedUpstream(version, { isManagedAudioUrl(connection, it.toString()) }, upstream)
            val source = if (cacheEnabled && (resolved == null || supportsCache(resolved))) {
                audioCache.source(active.owner, checked)
            } else {
                checked.createDataSource()
            }
            return source to spec.buildUpon().setUri(uri).setKey(key).setFlags(spec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
        }
        if (local || !connection.network.onlineVerified.value) throw IOException("Media requires a verified session")
        return upstream.createDataSource() to spec
    }

    private fun resolveLocalPlayback(active: Binding, songId: String, key: String): Song {
        val connection = active.connection
        val resolved = runCatching {
            val song = connection.api.song(songId)
            if (song.id != songId || !song.availability.isAvailable || !song.capabilities.stream ||
                (!song.capabilities.cacheable && !song.capabilities.offline) ||
                !isManagedAudioUrl(connection, song.audioUrl)
            ) return@runCatching null
            song
        }.getOrNull()
        if (resolved == null || mediaKey(resolved) != key) throw IOException("Selected recording is unavailable")
        return resolved
    }

    fun localSong(song: Song): Song? = state.value.playableSongs.firstOrNull {
        it.id == song.id && (song.recordingVersion == null || song.recordingVersion == it.recordingVersion)
    }

    suspend fun savedLyrics(connection: ActiveConnection, song: Song): LyricDocument? = withContext(Dispatchers.IO) {
        val active = capture(connection) ?: return@withContext null
        synchronized(lock) {
            if (!authorized(active)) return@synchronized null
            val record = index(active).downloads[song.id]
            when {
                record == null -> null
                song.recordingVersion == null || song.recordingVersion == record.song.recordingVersion -> record.lyrics
                song.recordingVersion == record.previousSong?.recordingVersion -> record.previousLyrics
                else -> null
            }
        }
    }

    suspend fun saveCalibratedLyrics(connection: ActiveConnection, song: Song, document: LyricDocument) =
        withContext(Dispatchers.IO) {
            val active = capture(connection) ?: return@withContext
            val identity = HistoryIdentity(connection.network.address.origin, connection.auth.account.id).normalized()
            synchronized(lock) {
                if (authorized(active)) {
                    if (document.isCacheableTerminalLyrics()) {
                        val expectedEpoch = lyricsCache.epoch(identity)
                        if (identityKey(identity) !in revoked) {
                            lyricsCache.putIfEpoch(identity, expectedEpoch, song.id, song.recordingVersion, document)
                        }
                    } else {
                        lyricsCache.remove(identity, song.id)
                    }
                }
            }
            val pendingRef = document.resultRef?.takeIf { document.translationState == LyricTranslationStatus.PENDING }
            val changed = update(active) { index ->
                val current = index.downloads[song.id] ?: return@update index
                val cached = document.copy(resultRef = null)
                val revised = when {
                    current.song.recordingVersion == song.recordingVersion -> current.copy(
                        lyricsStatus = if (pendingRef != null) OfflineLyricsStatus.PENDING else OfflineLyricsStatus.COMPLETE,
                        lyricsReference = pendingRef,
                        lyrics = cached,
                    )
                    current.previousSong != null && current.previousSong.recordingVersion == song.recordingVersion ->
                        current.copy(previousLyrics = cached)
                    else -> return@update index
                }
                index.copy(downloads = index.downloads + (song.id to revised))
            }
            if (changed && pendingRef != null) {
                kickWorker()
                scheduleBackgroundIfNeeded()
            }
        }

    internal fun playlistAudioReadVersion(connection: ActiveConnection): Long? =
        synchronized(lock) { capture(connection)?.let { ++it.audioObservationRevision } }

    internal fun playbackRecordings(connection: ActiveConnection, songs: List<Song>, readVersion: Long): List<Song> =
        synchronized(lock) {
            val active = capture(connection) ?: return@synchronized emptyList()
            songs.map { song ->
                if ((!song.capabilities.offline && !song.capabilities.cacheable) ||
                    !isManagedAudioUrl(connection, song.audioUrl)) return@map song
                val observed = active.observedAudio[song.id]
                val recording = when {
                    observed != null && observed.revision > readVersion -> observed.song
                    mediaKey(song) != null -> {
                        active.observedAudio[song.id] = ObservedAudio(readVersion, song)
                        song
                    }
                    observed?.song?.audioUrl == song.audioUrl -> observed.song
                    else -> song
                }
                if (recording === song) song else song.copy(
                    audioUrl = recording.audioUrl, recordingVersion = recording.recordingVersion, audioSizeBytes = recording.audioSizeBytes,
                    audioSha256 = recording.audioSha256, durationSeconds = recording.durationSeconds,
                    trackGainDb = recording.trackGainDb, trackPeak = recording.trackPeak,
                )
            }
        }

    suspend fun savePlaylist(
        detail: PlaylistDetail, connection: ActiveConnection? = null, cacheCovers: Boolean = true, audioReadVersion: Long? = null,
    ) {
        val active = capture(connection) ?: return
        withContext(Dispatchers.IO) { savePlaylist(active, detail, cacheCovers = cacheCovers, audioReadVersion = audioReadVersion) }
    }

    suspend fun removePlaylist(connection: ActiveConnection, id: String, confirmedShelf: PlaylistShelf? = null) {
        val active = capture(connection) ?: return
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()[Job]
            synchronized(lock) {
                job?.ensureActive()
                if (!authorized(active)) return@synchronized
                active.playlistWriteRevision++
                val before = browsing(active)
                // Commit the confirmed deletion before pruning the separate media index. A restart
                // between writes still hides this ID. The host gives each newly created playlist a new ID.
                writeBrowsing(active, before, before.copy(
                    deletedPlaylistIds = before.deletedPlaylistIds + id,
                    playlistShelf = confirmedShelf ?: before.playlistShelf,
                ))
                try {
                    update(active) { index -> index.copy(playlists = index.playlists.filterNot { it.playlist.id == id }) }
                } finally { invalidate() }
            }
        }
    }

    private suspend fun savePlaylist(
        active: Binding,
        detail: PlaylistDetail,
        expectedWriteRevision: Long? = null,
        cacheCovers: Boolean = false,
        audioReadVersion: Long? = null,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val address = active.connection.network.address
        var accepted = false
        var coverUrl: String? = null
        synchronized(lock) {
            val observed = mutableListOf<Song>()
            update(active) { index ->
                if (expectedWriteRevision != null && active.playlistWriteRevision != expectedWriteRevision) return@update index
                val catalog = browsing(active)
                val incoming = detail.playlist.forOfflineBrowsing(address)
                if (incoming.id in catalog.deletedPlaylistIds) return@update index
                val at = index.playlists.indexOfFirst { it.playlist.id == incoming.id }
                val before = index.playlists.getOrNull(at)
                val summary = catalog.playlists?.firstOrNull { it.id == incoming.id }
                val detailCover = before?.playlist?.mergeCoverRevision(incoming) ?: incoming
                val newestCover = summary?.mergeCoverRevision(detailCover) ?: detailCover
                accepted = before == null || before.playlist.revision <= incoming.revision
                val members = if (accepted) {
                    val previous = before?.entries.orEmpty().associateBy { it.song.id }
                    val known = index.songs.values.associateBy { it.id } + index.downloads.mapValues { (_, record) -> record.song }
                    detail.copy(playlist = incoming, entries = detail.entries.map { entry ->
                        val track = entry.song
                        val newer = audioReadVersion?.let { startedAt ->
                            active.observedAudio[track.id]?.takeIf { it.revision > startedAt }?.song
                        }
                        val trusted = newer ?: previous[track.id]?.song?.takeIf { mediaKey(it) != null }
                            ?: known[track.id]?.takeIf { mediaKey(it) != null }
                        val version = mediaKey(track)
                        val managed = (track.capabilities.offline || track.capabilities.cacheable) &&
                            isManagedAudioUrl(active.connection, track.audioUrl)
                        if (audioReadVersion != null && newer == null && version != null && managed) observed.add(track)
                        val versioned = if (trusted != null && (newer != null || version == null) && managed) track.copy(
                                recordingVersion = trusted.recordingVersion, audioSizeBytes = trusted.audioSizeBytes, audioSha256 = trusted.audioSha256,
                            ) else track
                        entry.copy(song = versioned.forOfflineBrowsing(address))
                    })
                } else requireNotNull(before)
                val snapshot = members.copy(playlist = members.playlist.mergeCoverRevision(newestCover))
                coverUrl = snapshot.playlist.customCoverUrl
                val summaries = if (summary == null) catalog.playlists else catalog.playlists.map {
                    if (it.id == incoming.id) it.mergeRevisions(snapshot.playlist) else it
                }
                if (expectedWriteRevision == null && (before != snapshot || summaries != catalog.playlists)) active.playlistWriteRevision++
                writeBrowsing(active, catalog, catalog.copy(playlists = summaries))
                index.copy(playlists = if (at == -1) index.playlists + snapshot
                    else index.playlists.toMutableList().also { it[at] = snapshot })
            }
            if (audioReadVersion != null) for (song in observed) active.observedAudio[song.id] = ObservedAudio(audioReadVersion, song)
        }
        if (!accepted) return false
        if (cacheCovers) {
            saveCover(active, coverUrl)
            detail.entries.forEach { saveCover(active, offlineBrowseImage(it.song.coverUrl, address)) }
        }
        return true
    }

    internal data class LibrarySyncResult(
        val playlists: Boolean,
        val audioVersions: Boolean,
        val temporarilyUnavailable: Boolean = false,
        val needsSessionVerification: Boolean = false,
        val favoriteDetail: PlaylistDetail? = null,
        val summariesUpdated: Boolean = false,
        val observedLibraryRevision: Long? = null,
    )

    internal suspend fun refreshLibrary(
        connection: ActiveConnection? = null,
        verifyAudioVersions: Boolean = true,
        onlyChangedPlaylists: Boolean = false,
        observedLibraryRevision: Long? = null,
    ): LibrarySyncResult {
        val active = capture(connection) ?: return LibrarySyncResult(false, false)
        return withContext(Dispatchers.IO) {
            var failure: ApiFailure? = null
            val playlists = try {
                joinLibrarySync(active, audioVersions = false, onlyChangedPlaylists = onlyChangedPlaylists,
                    observedLibraryRevision = observedLibraryRevision)
            } catch (error: ApiFailure) {
                failure = error
                null
            }
            val unavailable = failure?.failure in setOf(Failure.NETWORK, Failure.NOT_READY) || failure?.httpStatus in setOf(502, 503, 504)
            val verifySession = failure?.failure in setOf(Failure.SESSION_EXPIRED, Failure.RETIRED)
            val versions = !verifyAudioVersions || !unavailable && !verifySession && joinLibrarySync(active, audioVersions = true)?.audioVersions == true
            if (verifyAudioVersions && online(active)) kickWorker()
            val favorite = playlists?.favoriteDetail?.let { detail ->
                synchronized(lock) {
                    if (!authorized(active)) return@synchronized null
                    index(active).playlists.firstOrNull { saved ->
                        saved.playlist.id == detail.playlist.id && saved.playlist.revision == detail.playlist.revision && saved.songIds == detail.songIds
                    }?.let { saved -> detail.copy(playlist = detail.playlist.mergeCoverRevision(saved.playlist)) }
                }
            }
            LibrarySyncResult(playlists?.playlists == true, versions, unavailable, verifySession, favorite,
                summariesUpdated = playlists?.summariesUpdated == true && capture(connection) === active,
                observedLibraryRevision = playlists?.observedLibraryRevision)
        }
    }

    private suspend fun joinLibrarySync(
        active: Binding,
        audioVersions: Boolean,
        onlyChangedPlaylists: Boolean = false,
        observedLibraryRevision: Long? = null,
        allowFollowup: Boolean = true,
    ): LibrarySyncResult? {
        val context = currentCoroutineContext().minusKey(Job)
        val (work, needsFollowup) = synchronized(lock) {
            if (!authorized(active)) return null
            val existing = if (audioVersions) active.audioVersionSync else active.playlistSync
            if (existing != null && !existing.isCompleted) {
                val older = observedLibraryRevision != null && active.playlistSyncObservedRevision != observedLibraryRevision
                val narrower = !onlyChangedPlaylists && active.playlistSyncOnlyChanged
                return@synchronized existing to (!audioVersions && allowFollowup && (older || narrower))
            }
            scope.async(context, start = CoroutineStart.LAZY) {
                if (audioVersions) LibrarySyncResult(false, syncAudioVersions(active))
                else syncPlaylists(active, onlyChangedPlaylists).copy(observedLibraryRevision = observedLibraryRevision)
            }.also { started ->
                if (audioVersions) active.audioVersionSync = started
                else {
                    active.playlistSync = started
                    active.playlistSyncOnlyChanged = onlyChangedPlaylists
                    active.playlistSyncObservedRevision = observedLibraryRevision
                }
                started.invokeOnCompletion {
                    synchronized(lock) {
                        if (active.audioVersionSync === started) active.audioVersionSync = null
                        if (active.playlistSync === started) active.playlistSync = null
                    }
                }
            } to false
        }
        return try {
            val result = work.await()
            if (needsFollowup) joinLibrarySync(active, audioVersions = false, onlyChangedPlaylists = onlyChangedPlaylists,
                observedLibraryRevision = observedLibraryRevision, allowFollowup = false)
            else result
        } catch (_: CancellationException) {
            // Cancellation of a detached binding is distinct from cancellation of the caller.
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private data class ReadSection<T>(val data: T?)

    private suspend fun syncPlaylists(active: Binding, onlyChangedPlaylists: Boolean): LibrarySyncResult {
        val failed = LibrarySyncResult(false, false)
        if (!online(active)) return failed
        val api = active.connection.api
        val (writeRevision, deletedIds, cachedDetails) = synchronized(lock) {
            if (!authorized(active)) return failed
            Triple(active.playlistWriteRevision, browsing(active).deletedPlaylistIds,
                if (onlyChangedPlaylists) index(active).playlists.associateBy { it.playlist.id } else emptyMap())
        }
        val summaries = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS, propagateApiFailure = true) { api.playlists() }
            ?.filterNot { it.id in deletedIds } ?: return failed
        if (summaries.any { it.id.isBlank() } || summaries.distinctBy { it.id }.size != summaries.size) return failed
        val shelf = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) {
            ReadSection(try { api.playlistShelf() } catch (error: ApiFailure) {
                if (error.httpStatus in setOf(404, 405) || error.httpStatus == 503 && error.code == "phase_not_ready") null else throw error
            })
        }
        val personal = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) { ReadSection(api.personalLibrary()) }
        var complete = shelf != null && personal != null
        var favorite: PlaylistDetail? = null
        val coversFromOlderDetails = mutableMapOf<String, PlaylistSummary>()
        for (summary in summaries) {
            if (!online(active)) return failed
            val cached = cachedDetails[summary.id]
            if (cached != null && cached.playlist.kind == summary.kind && cached.playlist.revision >= summary.revision) {
                if (summary.kind == "favorite") favorite = cached.copy(playlist = cached.playlist.mergeCoverRevision(summary))
                continue
            }
            val saved = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) {
                val audioReadVersion = playlistAudioReadVersion(active.connection)
                val detail = api.playlist(summary.id)
                currentCoroutineContext().ensureActive()
                if (detail.playlist.id != summary.id || detail.playlist.kind != summary.kind || !online(active)) return@syncStep false
                if (detail.playlist.revision < summary.revision) {
                    if (detail.playlist.coverRevision > summary.coverRevision) coversFromOlderDetails[summary.id] = detail.playlist
                    return@syncStep false
                }
                val accepted = savePlaylist(active, detail, writeRevision, audioReadVersion = audioReadVersion)
                if (accepted && summary.kind == "favorite") favorite = detail
                accepted
            }
            if (saved != true) complete = false
        }
        currentCoroutineContext().ensureActive()
        if (!online(active)) return failed
        val currentIds = summaries.mapTo(mutableSetOf()) { it.id }
        val confirmedSummaries = summaries.map { summary ->
            coversFromOlderDetails[summary.id]?.let(summary::mergeCoverRevision) ?: summary
        }
        val pruned = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) {
            var accepted = false
            update(active) { index ->
                if (active.playlistWriteRevision != writeRevision) return@update index
                val before = browsing(active)
                // Only the complete playlist list can retire known private IDs. Other sections
                // may fail or still carry an older order, so do not let them restore those rows.
                val previouslyKnown = buildSet {
                    before.playlists.orEmpty().forEach { add(it.id) }
                    index.playlists.forEach { add(it.playlist.id) }
                    before.playlistShelf?.items.orEmpty().forEach { if (it.kind == "member") add(it.id) }
                    before.personalLibrary?.items.orEmpty().forEach { item ->
                        if (item.ref.kind == LibraryItemKind.PLAYLIST) add(item.ref.id)
                    }
                }
                val catalog = writeBrowsing(active, before, before.copy(
                    playlists = confirmedSummaries,
                    playlistShelf = shelf?.data ?: before.playlistShelf,
                    personalLibrary = personal?.data ?: before.personalLibrary,
                    personalLibraryUnsupported = if (personal == null) before.personalLibraryUnsupported else personal.data == null,
                    deletedPlaylistIds = before.deletedPlaylistIds + (previouslyKnown - currentIds),
                ), playlistDetails = index.playlists)
                accepted = true
                index.copy(playlists = index.playlists.filter { detail -> detail.playlist.id in currentIds }.withPlaylistCovers(catalog.playlists))
            }
            accepted
        }
        if (pruned != true) return failed
        val detailsSynced = personal?.data == null ||
            syncSavedDetails(active, writeRevision, refreshExisting = !onlyChangedPlaylists)
        val currentFavorite = synchronized(lock) {
            favorite?.takeIf { authorized(active) && active.playlistWriteRevision == writeRevision }
        }
        return LibrarySyncResult(detailsSynced && complete && online(active), false, favoriteDetail = currentFavorite,
            summariesUpdated = true)
    }

    private suspend fun syncSavedDetails(active: Binding, expectedWriteRevision: Long, refreshExisting: Boolean): Boolean {
        val saved = synchronized(lock) {
            if (!authorized(active) || active.playlistWriteRevision != expectedWriteRevision) return false
            browsing(active)
        }
        val albums = mutableMapOf<String, AlbumDetail>()
        val artists = mutableMapOf<String, ArtistDetail>()
        val api = active.connection.api
        var complete = true
        for (item in saved.personalLibrary?.items.orEmpty()) {
            if (!online(active)) return false
            val ref = item.ref
            when {
                ref.kind == LibraryItemKind.ALBUM && (refreshExisting || ref.id !in saved.albumDetails) -> {
                    val detail = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) { api.album(ref.id) }
                    if (detail != null && detail.album.libraryRef().key == ref.key) albums[ref.id] = detail else complete = false
                }
                ref.kind == LibraryItemKind.ARTIST && (refreshExisting || ref.key !in saved.artistDetails) -> {
                    val detail = syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) { api.artist(ref.id) }
                    if (detail != null && detail.artist.libraryRef().key == ref.key) artists[ref.key] = detail else complete = false
                }
            }
        }
        return syncStep(DiagnosticOperation.OFFLINE_PLAYLISTS) {
            synchronized(lock) {
                if (!online(active) || active.playlistWriteRevision != expectedWriteRevision) return@synchronized false
                val before = browsing(active)
                writeBrowsing(active, before, before.copy(
                    albumDetails = before.albumDetails + albums.filterKeys { before.albumDetails[it] === saved.albumDetails[it] },
                    artistDetails = before.artistDetails + artists.filterKeys { before.artistDetails[it] === saved.artistDetails[it] },
                ))
                complete
            }
        } == true
    }

    private suspend fun syncAudioVersions(active: Binding): Boolean {
        if (!online(active)) return false
        val api = active.connection.api
        val songs = syncStep(DiagnosticOperation.OFFLINE_AUDIO) {
            synchronized(lock) {
                if (!authorized(active)) return@synchronized emptyList()
                val current = index(active)
                (current.songs.values.map { it.id } + current.downloads.keys).distinct()
            }
        } ?: return false
        var complete = true
        for (ids in songs.filter { it.length <= 80 }.chunked(50)) {
            if (!online(active)) return false
            val verified = syncStep(DiagnosticOperation.OFFLINE_AUDIO) {
                val readVersion = playlistAudioReadVersion(active.connection) ?: return@syncStep false
                val updates = api.resolveSongs(ids).filter { it.id in ids }
                syncTrackedVersions(active, updates, readVersion) && updates.map { it.id }.toSet().containsAll(ids)
            }
            if (verified != true) complete = false
        }
        for (id in songs.filter { it.length > 80 }) {
            if (!online(active)) return false
            val verified = syncStep(DiagnosticOperation.OFFLINE_AUDIO) {
                val readVersion = playlistAudioReadVersion(active.connection) ?: return@syncStep false
                val song = api.song(id)
                song.id == id && syncTrackedVersions(active, listOf(song), readVersion)
            }
            if (verified != true) complete = false
        }
        return complete && online(active)
    }

    private suspend inline fun <T> syncStep(operation: DiagnosticOperation, propagateApiFailure: Boolean = false, read: () -> T): T? = try {
        currentCoroutineContext().ensureActive()
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        DiagnosticEvents.record(operation, DiagnosticEvents.failure(error))
        if (propagateApiFailure && error is ApiFailure) throw error
        null
    }

    private suspend fun syncTrackedVersions(active: Binding, updates: List<Song>, readVersion: Long): Boolean {
        val valid = updates.mapNotNull { song ->
            currentCoroutineContext().ensureActive()
            if (!online(active) || (!song.capabilities.offline && !song.capabilities.cacheable) ||
                !isManagedAudioUrl(active.connection, song.audioUrl)
            ) return@mapNotNull null
            song.takeIf { mediaKey(it) != null }
        }
        currentCoroutineContext().ensureActive()
        if (valid.isNotEmpty()) synchronized(lock) {
            if (!authorized(active)) return false
            val current = valid.filter { (active.observedAudio[it.id]?.revision ?: 0L) <= readVersion }
            if (current.isNotEmpty()) {
                update(active) { index -> reconcileVersions(active, index, current) }
                for (song in current) active.observedAudio[song.id] = ObservedAudio(readVersion, song)
            }
        }
        return valid.size == updates.size && online(active)
    }

    private fun reconcileVersions(active: Binding, index: OfflineIndex, updates: List<Song>): OfflineIndex {
        val songs = index.songs.toMutableMap()
        val records = index.downloads.toMutableMap()
        val replacements = mutableMapOf<String, Song>()
        for (song in updates) {
            val key = mediaKey(song) ?: continue
            if (!isManagedAudioUrl(active.connection, song.audioUrl)) continue
            songs.keys.removeAll { parseKey(it)?.first == song.id }
            songs[key] = song
            replacements[song.id] = song
            val record = records[song.id] ?: continue
            if (record.song.recordingVersion != song.recordingVersion) {
                records[song.id] = newVersion(active, song, record,
                    paused = record.status == OfflineDownloadStatus.PAUSED, mobile = false)
            }
        }
        val playlists = index.playlists.map { playlist ->
            playlist.copy(entries = playlist.entries.map { entry ->
                replacements[entry.song.id]?.let { refreshed ->
                    entry.copy(song = refreshed.forOfflineBrowsing(active.connection.network.address))
                } ?: entry
            })
        }
        return index.copy(songs = songs, downloads = records, playlists = playlists)
    }

    private fun newVersion(active: Binding, song: Song, old: DownloadRecord?, paused: Boolean, mobile: Boolean): DownloadRecord {
        val previous = old?.takeIf {
            it.status == OfflineDownloadStatus.COMPLETE && mediaKey(it.song)?.let { key -> completedFile(active, key) } != null
        }
        return DownloadRecord(
            song, status = if (paused) OfflineDownloadStatus.PAUSED else OfflineDownloadStatus.QUEUED,
            lyricsStatus = if (paused) OfflineLyricsStatus.PAUSED else OfflineLyricsStatus.QUEUED,
            mobileOnce = mobile, previousSong = previous?.song ?: old?.previousSong,
            previousBytes = previous?.completedBytes ?: old?.previousBytes ?: 0,
            previousLyrics = previous?.lyrics ?: old?.previousLyrics,
        )
    }
    internal data class DownloadPreview(val estimate: OfflineDownloadEstimate, val songs: List<Song>)

    internal suspend fun previewDownload(songs: List<Song>, connection: ActiveConnection? = null): DownloadPreview {
        val active = capture(connection) ?: return DownloadPreview(OfflineDownloadEstimate(0, 0, 0, songs.size, 0), emptyList())
        return withContext(Dispatchers.IO) { estimate(active, songs) }
    }

    private fun estimate(active: Binding, songs: List<Song>): DownloadPreview {
        val unique = songs.distinctBy { it.id }
        val eligible = unique.filter { candidate(active, it) }
        val incomplete = eligible.filter { song -> mediaKey(song)?.let { completedFile(active, it) == null } ?: true }
        val sizes = incomplete.map { song -> song.audioSizeBytes?.let { size ->
            val record = synchronized(lock) { if (authorized(active)) index(active).downloads[song.id] else null }
            val partial = record?.takeIf { it.song.recordingVersion == song.recordingVersion }?.let { partialFile(active, it) }
            (size - (partial?.length() ?: 0L)).coerceAtLeast(0L)
        } }
        val total = sizes.filterNotNull().fold(0L) { sum, size -> sum + size.coerceAtMost(Long.MAX_VALUE - sum) }
        return DownloadPreview(
            OfflineDownloadEstimate(total, storageDirectory.immediatelyUsableBytes(), sizes.count { it == null }, unique.size - eligible.size, incomplete.size),
            eligible,
        )
    }

    suspend fun enqueueDownloads(songs: List<Song>, allowMobileOnce: Boolean = false, connection: ActiveConnection? = null) {
        val active = capture(connection) ?: return
        withContext(Dispatchers.IO) { enqueue(active, songs, allowMobileOnce) }
    }

    private fun enqueue(active: Binding, songs: List<Song>, allowMobileOnce: Boolean) {
        update(active) { index ->
            val records = index.downloads.toMutableMap()
            for (song in songs.distinctBy { it.id }.filter { candidate(active, it) }) {
                val old = records[song.id]
                if (old != null && (old.song.recordingVersion == song.recordingVersion || song.recordingVersion == null)) {
                    val working = asAvailable(active, old)
                    if (working.status != OfflineDownloadStatus.COMPLETE || working.lyricsStatus in LYRIC_RETRYABLE) {
                        records[song.id] = resume(working, allowMobileOnce || old.mobileOnce)
                    }
                } else {
                    records[song.id] = newVersion(active, song, old, paused = false, mobile = allowMobileOnce)
                }
            }
            index.copy(downloads = records)
        }
        startForegroundDownloads(active)
        kickWorker()
        scheduleBackgroundIfNeeded()
    }

    suspend fun pauseDownload(songId: String, connection: ActiveConnection? = null) {
        val active = capture(connection) ?: return
        synchronized(lock) { active.retries.remove(songId) }
        mutateDownload(songId, active) {
            it.copy(
                status = if (it.status == OfflineDownloadStatus.COMPLETE) it.status else OfflineDownloadStatus.PAUSED,
                lyricsStatus = if (it.lyricsStatus == OfflineLyricsStatus.COMPLETE) it.lyricsStatus else OfflineLyricsStatus.PAUSED,
                mobileOnce = false,
            )
        }
    }

    suspend fun retryDownload(songId: String, allowMobileOnce: Boolean = false, connection: ActiveConnection? = null) {
        val active = capture(connection) ?: return
        val request = Any()
        synchronized(lock) { active.retries[songId] = request }
        try {
            withContext(Dispatchers.IO) {
                val expected = synchronized(lock) {
                    if (authorized(active) && active.retries[songId] === request) index(active).downloads[songId] else null
                } ?: return@withContext
                val fresh = if (online(active)) {
                    runCatching { active.connection.api.song(songId) }.getOrNull()
                        ?.takeIf { it.id == songId && supportsOffline(it) && mediaKey(it) != null && isManagedAudioUrl(active.connection, it.audioUrl) }
                } else null
                currentCoroutineContext().ensureActive()
                if (update(active) { index ->
                    if (active.retries[songId] !== request) return@update index
                    val current = index.downloads[songId]?.takeIf { it.intentId == expected.intentId } ?: return@update index
                    val revised = if (fresh == null) index else reconcileVersions(active, index, listOf(fresh))
                    val next = revised.downloads[songId] ?: current
                    revised.copy(downloads = revised.downloads + (songId to resume(asAvailable(active, next), allowMobileOnce)))
                }) {
                    startForegroundDownloads(active)
                    kickWorker()
                    scheduleBackgroundIfNeeded()
                }
            }
        } finally {
            synchronized(lock) { if (active.retries[songId] === request) active.retries.remove(songId) }
        }
    }

    private fun asAvailable(active: Binding, record: DownloadRecord): DownloadRecord =
        if (record.status != OfflineDownloadStatus.COMPLETE || mediaKey(record.song)?.let { completedFile(active, it) } != null) record
        else record.copy(status = OfflineDownloadStatus.QUEUED, completedBytes = 0)

    private fun resume(record: DownloadRecord, mobile: Boolean) = record.copy(
        status = when {
            record.status == OfflineDownloadStatus.DOWNLOADING -> record.status
            record.status == OfflineDownloadStatus.COMPLETE && record.completedBytes > 0 -> record.status
            else -> OfflineDownloadStatus.QUEUED
        },
        lyricsStatus = if (record.lyricsStatus in LYRIC_RETRYABLE) OfflineLyricsStatus.QUEUED else record.lyricsStatus,
        mobileOnce = mobile,
    )

    suspend fun retryLyricsQueue(connection: ActiveConnection? = null) {
        val active = capture(connection) ?: return
        withContext(Dispatchers.IO) {
            update(active) { index ->
                val paused = index.downloads.values.firstOrNull { it.lyricsStatus == OfflineLyricsStatus.PAUSED } ?: return@update index
                index.copy(downloads = index.downloads + (paused.song.id to paused.copy(lyricsStatus = OfflineLyricsStatus.QUEUED)))
            }
            startForegroundDownloads(active)
            kickWorker()
            scheduleBackgroundIfNeeded()
        }
    }

    suspend fun cancelDownload(songId: String, connection: ActiveConnection? = null) = removeDownload(songId, keepComplete = true, connection)
    suspend fun deleteDownload(songId: String, connection: ActiveConnection? = null) = removeDownload(songId, keepComplete = false, connection)

    private suspend fun removeDownload(songId: String, keepComplete: Boolean, connection: ActiveConnection?) {
        val active = capture(connection) ?: return
        withContext(Dispatchers.IO) { removeDownload(active, songId, keepComplete) }
    }

    private fun removeDownload(active: Binding, songId: String, keepComplete: Boolean) {
        synchronized(lock) {
            if (!authorized(active)) return@synchronized
            val record = index(active).downloads[songId] ?: return@synchronized
            if (keepComplete && record.status == OfflineDownloadStatus.COMPLETE) return@synchronized
            val fallback = if (keepComplete) record.previousSong?.let { previous ->
                DownloadRecord(previous, OfflineDownloadStatus.COMPLETE, OfflineLyricsStatus.COMPLETE, lyrics = record.previousLyrics,
                    completedBytes = record.previousBytes)
            } else null
            update(active) { index ->
                index.copy(downloads = if (fallback == null) index.downloads - songId else index.downloads + (songId to fallback))
            }
            deleteUnretainedAudio(active, record, fallback?.song)
        }
        invalidate()
    }

    private fun deleteUnretainedAudio(active: Binding, record: DownloadRecord, retained: Song?) {
        val retainedKey = retained?.let(::mediaKey)
        listOfNotNull(mediaKey(record.song), record.previousSong?.let(::mediaKey)).distinct()
            .filterNot { it == retainedKey }.forEach { active.store.complete(it).delete() }
    }

    @android.annotation.SuppressLint("UseKtx") // The settings screen checks the synchronous commit result.
    suspend fun setCachePolicy(enabled: Boolean, limitBytes: Long) = withContext(Dispatchers.IO) {
        val limit = limitBytes.coerceIn(MIN_CACHE_BYTES, MAX_CACHE_BYTES)
        if (!settings.edit().putBoolean("cache_enabled", enabled).putLong("cache_limit", limit).commit()) {
            throw IOException("Unable to save cache settings")
        }
        cacheLimit = limit
        cacheEnabled = enabled
        audioCache.trim()
        invalidate()
    }

    suspend fun clearCache(connection: ActiveConnection? = null) {
        val active = capture(connection) ?: return
        withContext(Dispatchers.IO) {
            if (capture(active.connection) === active) {
                audioCache.clear(active.owner)
                synchronized(lock) {
                    if (binding === active && authorized(active)) {
                        lyricsCache.clearByOwnerKey(active.owner)
                    }
                }
            }
            invalidate()
        }
    }

    suspend fun clearRetainedDownloads(storageKey: String): Boolean = withContext(Dispatchers.IO) {
        if (!storageKey.matches(STORAGE_KEY)) return@withContext false
        val removed = synchronized(lock) {
            if (binding?.owner == storageKey) false else {
                lyricsCache.clearByOwnerKey(storageKey)
                removeAccountFiles(storageKey)
            }
        }
        invalidate()
        removed
    }

    class RemovalPermit internal constructor(internal val owner: String, internal val epoch: Long)

    fun removalPermit(identity: HistoryIdentity): RemovalPermit = synchronized(lock) {
        val owner = identityKey(identity)
        RemovalPermit(owner, ownerEpochs[owner] ?: 0L)
    }

    suspend fun deleteAccountDownloads(permit: RemovalPermit): Boolean = withContext(Dispatchers.IO) {
        val owner = permit.owner
        val removed = synchronized(lock) {
            if ((ownerEpochs[owner] ?: 0L) != permit.epoch) return@synchronized false
            if (binding?.owner == owner) clearBinding()
            lyricsCache.clearByOwnerKey(owner)
            removeAccountFiles(owner)
        }
        invalidate()
        removed
    }

    private fun removeAccountFiles(owner: String): Boolean {
        val directory = files.resolve(owner)
        return !directory.exists() || directory.deleteRecursively()
    }

    private suspend fun mutateDownload(songId: String, active: Binding? = capture(), transform: (DownloadRecord) -> DownloadRecord) {
        if (active == null) return
        withContext(Dispatchers.IO) {
            update(active) { index ->
                val record = index.downloads[songId] ?: return@update index
                index.copy(downloads = index.downloads + (songId to transform(record)))
            }
        }
    }

    private fun index(active: Binding): OfflineIndex = active.index ?: active.store.read().also { active.index = it }

    private fun update(active: Binding, transform: (OfflineIndex) -> OfflineIndex): Boolean {
        val changed = synchronized(lock) {
            if (!authorized(active)) return false
            val before = index(active)
            val after = transform(before)
            if (before == after) false else {
                active.store.write(after)
                active.index = after
                before.downloads.values.forEach { retired ->
                    val next = after.downloads[retired.song.id]
                    if (next == null || next.intentId != retired.intentId || next.song.recordingVersion != retired.song.recordingVersion) {
                        partialFile(active, retired)?.delete()
                    }
                }
                updateDownloadProgress(active)
                true
            }
        }
        if (changed) invalidate()
        return changed
    }

    private fun partialFile(active: Binding, record: DownloadRecord): File? =
        mediaKey(record.song)?.let { active.store.partial(it, record.intentId) }

    private fun completedFile(active: Binding, key: String): File? = synchronized(lock) {
        if (!authorized(active)) return@synchronized null
        val id = parseKey(key)?.first ?: return@synchronized null
        val record = runCatching { index(active).downloads[id] }.getOrNull() ?: return@synchronized null
        val size = when {
            record.status == OfflineDownloadStatus.COMPLETE && mediaKey(record.song) == key -> record.completedBytes
            record.previousSong?.let(::mediaKey) == key -> record.previousBytes
            else -> return@synchronized null
        }
        active.store.complete(key).takeIf { size > 0 && it.isFile && it.length() == size }
    }
    private fun publish() {
        val active = capture()
        val catalog = if (active == null) null else synchronized(lock) { if (authorized(active)) index(active) else null }
        val next = if (active != null && catalog != null) libraryState(active, catalog) else emptyState()
        val retained = files.listFiles().orEmpty().filter { it.isDirectory && it.name.matches(STORAGE_KEY) && it.name != active?.owner }
            .mapNotNull { directory -> bytesIn(directory.resolve("downloads")).takeIf { it > 0 }?.let { RetainedDownloads(directory.name, it) } }
            .sortedBy { it.storageKey }
        synchronized(lock) {
            if (binding !== active || (active != null && !authorized(active))) return
            publishedBinding = active
            mutableState.value = next.copy(retained = retained)
        }
    }

    private fun libraryState(active: Binding, catalog: OfflineIndex): OfflineLibraryState {
        val status = connectivity.value
        val saved = synchronized(lock) { if (authorized(active)) browsing(active) else null }
        val retainedPlaylists = catalog.playlists.filterNot { it.playlist.id in saved?.deletedPlaylistIds.orEmpty() }
            .withPlaylistCovers(saved?.playlists)
        val coverUrls = buildSet {
            val summaries = saved?.playlists.orEmpty() + retainedPlaylists.map { it.playlist }
            for (summary in summaries) {
                summary.customCoverUrl?.let(::add)
                addAll(summary.previewCovers)
            }
            for (detail in retainedPlaylists) {
                detail.entries.mapNotNullTo(this) { it.song.coverUrl }
            }
        }
        val playlistCoverFiles = coverUrls.mapNotNull { url -> localCover(active, url)?.let { url to it } }.toMap()
        val downloaded = catalog.downloads.values.mapNotNull { record ->
            val song = record.song.takeIf { record.status == OfflineDownloadStatus.COMPLETE } ?: record.previousSong
            val key = song?.let(::mediaKey) ?: return@mapNotNull null
            if (completedFile(active, key) == null) null else song.id to localDisplay(active, song, key)
        }.toMap()
        val readyByKey = downloaded.values.associateBy { it.audioUrl }.toMutableMap()
        val seen = catalog.songs.values + retainedPlaylists.flatMap { detail -> detail.entries.map { it.song } }
        if (cacheEnabled) for (song in seen) {
            val key = mediaKey(song) ?: continue
            if (key !in readyByKey && audioCache.completeLength(active.owner, key) != null) {
                readyByKey[key] = localDisplay(active, song, key)
            }
        }
        val ready = downloaded.toMutableMap()
        readyByKey.values.forEach { song -> ready.getOrPut(song.id) { song } }
        catalog.songs.forEach { (key, song) -> readyByKey[key]?.let { ready[song.id] = it } }
        val connected = status.connected && active.connection.network.onlineVerified.value
        val downloads = catalog.downloads.values.map { record ->
            val key = mediaKey(record.song)
            val bytes = if (record.status == OfflineDownloadStatus.COMPLETE) record.completedBytes
                else partialFile(active, record)?.length() ?: 0
            val downloadStatus = when {
                record.status == OfflineDownloadStatus.COMPLETE && record.song.id !in downloaded -> OfflineDownloadStatus.FAILED
                !record.status.runnable -> record.status
                !connected -> OfflineDownloadStatus.WAITING_NETWORK
                !status.wifi && !record.mobileOnce -> OfflineDownloadStatus.WAITING_WIFI
                else -> record.status
            }
            OfflineDownload(key?.let(readyByKey::get) ?: record.song.copy(audioUrl = "", coverUrl = localCover(active, record.song.coverUrl)),
                downloadStatus, bytes, record.song.audioSizeBytes, record.lyricsStatus)
        }
        val playlists = retainedPlaylists.map { detail ->
            detail.copy(
                playlist = detail.playlist.copy(customCoverUrl = playlistCoverFiles[detail.playlist.customCoverUrl],
                    previewCovers = detail.entries.mapNotNull { playlistCoverFiles[it.song.coverUrl] }.distinct().take(4)),
                entries = detail.entries.map { entry ->
                    val song = entry.song
                    val playable = if (song.recordingVersion == null) ready[song.id] else mediaKey(song)?.let(readyByKey::get)
                    entry.copy(song = playable ?: song.copy(audioUrl = "", coverUrl = playlistCoverFiles[song.coverUrl]))
                },
            )
        }
        return OfflineLibraryState(connected, status.wifi, cacheEnabled, cacheLimit, audioCache.bytes(active.owner),
            bytesIn(active.store.downloads), downloads, ready.values.toList(), downloaded.values.toList(), playlists,
            playlistCoverFiles = playlistCoverFiles)
    }

    private fun localDisplay(active: Binding, song: Song, key: String) =
        song.copy(audioUrl = key, coverUrl = localCover(active, song.coverUrl))

    suspend fun localSongs(connection: ActiveConnection, ids: Collection<String>): Map<String, Song> = withContext(Dispatchers.IO) {
        val active = capture(connection) ?: return@withContext emptyMap()
        val catalog = synchronized(lock) { if (authorized(active)) index(active) else null } ?: return@withContext emptyMap()
        val ready = libraryState(active, catalog).playableSongs.filter { it.id in ids }.associateBy { it.id }
        if (capture(connection) === active) ready else emptyMap()
    }

    internal suspend fun playlistRecordings(connection: ActiveConnection, playlistId: String): Map<String, Song> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val active = capture(connection) ?: return@synchronized emptyMap()
                playlistRecordings(active, index(active), playlistId)
            }
        }

    private fun playlistRecordings(active: Binding, catalog: OfflineIndex, playlistId: String): Map<String, Song> {
        if (playlistId in browsing(active).deletedPlaylistIds) return emptyMap()
        val known = catalog.songs.values.associateBy { it.id } + catalog.downloads.mapValues { it.value.song }
        val detail = catalog.playlists.firstOrNull { it.playlist.id == playlistId }
        return if (detail == null) known + active.observedAudio.mapValues { it.value.song }
        else detail.entries.associate { entry ->
            val member = entry.song
            member.id to (active.observedAudio[member.id]?.song
                ?: member.takeIf { it.recordingVersion != null } ?: known[member.id] ?: member)
        }
    }

    suspend fun localQueueEntries(connection: ActiveConnection, requested: List<Song>, playlistId: String? = null): List<Pair<Int, Song>> =
        withContext(Dispatchers.IO) {
            val active = capture(connection) ?: return@withContext emptyList()
            val (catalog, recordings) = synchronized(lock) {
                if (!authorized(active) || playlistId in browsing(active).deletedPlaylistIds) return@withContext emptyList()
                val catalog = index(active)
                catalog to playlistId?.let { playlistRecordings(active, catalog, it) }.orEmpty()
            }
            val ready = libraryState(active, catalog)
            val variants = ready.playableSongs + ready.downloadedSongs + ready.playlists.flatMap { it.songs }
            val versions = variants.associateBy { it.id to it.recordingVersion }
            val byId = ready.playableSongs.associateBy { it.id }
            val savedMembership = playlistId != null && catalog.playlists.any { it.playlist.id == playlistId }
            val matches = requested.mapIndexedNotNull { index, song ->
                // Page rows can precede the last recording check even when membership revisions match.
                val current = recordings[song.id] ?: if (savedMembership) return@mapIndexedNotNull null else song
                val found = if (current.recordingVersion == null) byId[current.id] else versions[current.id to current.recordingVersion]
                found?.let { index to it }
            }
            if (capture(connection) === active) matches else emptyList()
        }

    private fun localCover(active: Binding, url: String?): String? =
        url?.let { active.store.cover(it).takeIf(File::isFile) }?.let { Uri.fromFile(it).toString() }

    private suspend fun saveCover(active: Binding, url: String?) {
        val target = url?.toHttpUrlOrNull() ?: return
        val connection = active.connection
        if (!connection.network.address.sameOrigin(target) || !online(active)) return
        val file = active.store.cover(url)
        if (file.isFile) return
        val request = Request.Builder().url(target).header("X-FlareTune-Expected-Account", connection.auth.account.id).build()
        try {
            val coroutine = currentCoroutineContext()
            connection.network.apiClient.newCall(request).executeCancellable { response ->
                if (!response.isSuccessful || response.header("Content-Type")?.startsWith("image/") != true) return@executeCancellable
                val source = response.body?.source() ?: return@executeCancellable
                if (source.request(MAX_COVER_BYTES + 1)) return@executeCancellable
                val bytes = source.readByteArray()
                synchronized(lock) {
                    coroutine.ensureActive()
                    if (!authorized(active) || file.isFile || bytesIn(active.store.covers) >= MAX_COVER_STORE_BYTES) return@executeCancellable
                    active.store.covers.mkdirs()
                    val pending = File.createTempFile("cover-", ".tmp", active.store.covers)
                    try {
                        pending.writeBytes(bytes)
                        if (!pending.renameTo(file)) return@executeCancellable
                    } finally { pending.delete() }
                }
            }
            invalidate()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Cover images are optional for completed audio and saved playlists.
        }
    }

    private fun invalidate() { changes.trySend(Unit) }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun observeNetwork(context: Context) {
        val updates = Channel<Unit>(Channel.CONFLATED)
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun refresh() { updates.trySend(Unit) }
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                manager?.registerDefaultNetworkCallback(callback)
            } else {
                manager?.registerNetworkCallback(
                    NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback,
                )
            }
        }
        // A callback can arrive during registration. Sample on one IO coroutine so startup and callback reads stay ordered.
        updates.trySend(Unit)
        for (update in updates) {
            val status = networkStatus(manager)
            connectivity.value = status
            mutableNetworkAvailable.value = status.connected
            networkReady.complete(Unit)
            synchronized(lock) { binding?.let(::updateDownloadProgress) }
            invalidate()
            kickWorker()
            scheduleBackgroundIfNeeded()
        }
    }

    private data class NetworkStatus(val connected: Boolean, val wifi: Boolean)

    @android.annotation.SuppressLint("MissingPermission")
    private fun networkStatus(manager: ConnectivityManager?): NetworkStatus {
        val caps = runCatching { manager?.getNetworkCapabilities(manager.activeNetwork) }.getOrNull()
        return NetworkStatus(
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
        )
    }

    private fun online(active: Binding): Boolean =
        synchronized(lock) { authorized(active) } && active.connection.network.onlineVerified.value && connectivity.value.connected

    private fun candidate(active: Binding, song: Song): Boolean = supportsOffline(song) &&
        (song.audioUrl.isBlank() || song.audioUrl == localMediaUri(song) || isManagedAudioUrl(active.connection, song.audioUrl))

    private fun startForegroundDownloads(active: Binding) {
        val token = synchronized(lock) {
            if (!uiVisible || !online(active) || active.foregroundDownloads != null ||
                !queue.actionable(index(active).downloads.values) { it || connectivity.value.wifi }) return
            val batch = ForegroundDownloads()
            active.foregroundDownloads = batch
            updateDownloadProgress(active)
            batch.token
        }
        if (!OfflineDownloadService.start(context, token)) releaseForegroundDownloads(token)
    }

    /** Only the promoted service can keep the in-process worker alive when the Activity stops. */
    internal fun activateForegroundDownloads(token: String): Boolean = synchronized(lock) {
        val active = capture() ?: return false
        val batch = active.foregroundDownloads?.takeIf { it.token == token } ?: return false
        if (mutableDownloadProgress.value?.token != token) return false
        if (batch.running) return true
        batch.running = true
        backgroundWorker?.cancel()
        kickWorker()
        true
    }

    internal fun releaseForegroundDownloads(token: String) {
        synchronized(lock) {
            val active = binding ?: return
            if (active.foregroundDownloads?.token != token) return
            endForegroundDownloads(active)
            if (!uiVisible) worker?.cancel()
        }
        scope.launch { scheduleBackgroundIfNeeded() }
    }

    private fun endForegroundDownloads(active: Binding) {
        active.foregroundDownloads = null
        mutableDownloadProgress.value = null
    }

    private fun updateDownloadProgress(active: Binding) {
        val batch = active.foregroundDownloads ?: return
        val records = index(active).downloads
        val wifi = connectivity.value.wifi
        if (!online(active) || !queue.actionable(records.values) { it || wifi }) {
            endForegroundDownloads(active)
            scope.launch { scheduleBackgroundIfNeeded() }
            return
        }
        records.values.forEach { record ->
            if ((record.mobileOnce || wifi) && (record.status.runnable || record.lyricsStatus.runnable)) {
                batch.songs.add(record.song.id)
            }
        }
        val completed = batch.songs.count { id ->
            records[id]?.let { it.status == OfflineDownloadStatus.COMPLETE && !it.lyricsStatus.runnable } == true
        }
        mutableDownloadProgress.value = OfflineDownloadProgress(batch.token, completed, batch.songs.size)
    }

    /** Notification actions are one atomic change, admitted only for the live binding and batch. */
    internal suspend fun controlForegroundDownloads(token: String, cancel: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val active = capture() ?: return@synchronized
            val batch = active.foregroundDownloads?.takeIf { it.running && it.token == token } ?: return@synchronized
            val discarded = mutableListOf<Pair<DownloadRecord, Song?>>()
            update(active) { index ->
                val records = index.downloads.toMutableMap()
                for (id in batch.songs) {
                    val record = records[id] ?: continue
                    if (!record.status.runnable && !record.lyricsStatus.runnable) continue
                    active.retries.remove(id)
                    if (cancel && record.status.runnable) {
                        val previous = record.previousSong?.let { song ->
                            DownloadRecord(song, OfflineDownloadStatus.COMPLETE, OfflineLyricsStatus.COMPLETE,
                                lyrics = record.previousLyrics, completedBytes = record.previousBytes)
                        }
                        if (previous == null) records.remove(id) else records[id] = previous
                        discarded.add(record to previous?.song)
                    } else {
                        records[id] = record.copy(
                            status = if (!cancel && record.status.runnable) OfflineDownloadStatus.PAUSED else record.status,
                            lyricsStatus = if (!record.lyricsStatus.runnable) record.lyricsStatus
                                else if (cancel) OfflineLyricsStatus.FAILED else OfflineLyricsStatus.PAUSED,
                            lyricsReference = if (cancel) null else record.lyricsReference,
                            mobileOnce = false,
                        )
                    }
                }
                index.copy(downloads = records)
            }
            discarded.forEach { (record, retained) -> deleteUnretainedAudio(active, record, retained) }
            // Interrupt open sockets after saving the intent. Workers can only requeue records they still own.
            worker?.cancel()
            backgroundWorker?.cancel()
        }
    }

    internal fun setUiVisible(visible: Boolean) {
        synchronized(lock) {
            uiVisible = visible
            if (!visible && binding?.foregroundDownloads?.running != true) worker?.cancel()
        }
        if (visible) kickWorker() else scope.launch { scheduleBackgroundIfNeeded() }
    }

    private fun kickWorker() {
        synchronized(lock) {
            val active = capture() ?: return
            fun canRun() = synchronized(lock) { uiVisible || active.foregroundDownloads?.running == true }
            if (!canRun() || !online(active) || worker != null) return
            val started = scope.launch {
                runWorker(active) { mobile -> canRun() && (mobile || connectivity.value.wifi) }
            }
            worker = started
            started.invokeOnCompletion { error ->
                synchronized(lock) { if (worker === started) worker = null }
                if (canRun() && online(active)) {
                    val actionable = synchronized(lock) {
                        authorized(active) && queue.actionable(index(active).downloads.values,
                            canContinue = { mobile -> mobile || connectivity.value.wifi })
                    }
                    if (actionable && (error == null || error is CancellationException)) scope.launch {
                        if (error == null) delay(5_000)
                        kickWorker()
                    }
                }
            }
        }
    }

    private suspend fun runWorker(active: Binding, allowedNetwork: (Boolean) -> Boolean) {
        val coroutine = currentCoroutineContext()
        fun permitted(mobile: Boolean) = coroutine[Job]?.isActive == true && online(active) && allowedNetwork(mobile)
        queue.run(
            connection = active.connection,
            canContinue = ::permitted,
            read = { synchronized(lock) { if (authorized(active)) index(active).downloads.values.toList() else emptyList() } },
            replace = { before, after ->
                update(active) { current ->
                    if (current.downloads[before.song.id] != before) current
                    else current.copy(downloads = current.downloads + (before.song.id to after))
                }
            },
            replaceVersion = { before, song ->
                update(active) { index ->
                    val live = index.downloads[before.song.id]
                    if (live?.intentId != before.intentId || live.status != OfflineDownloadStatus.DOWNLOADING || !permitted(live.mobileOnce)) index
                    else {
                        val next = reconcileVersions(active, index, listOf(song))
                        val changed = next.downloads.getValue(song.id).copy(mobileOnce = live.mobileOnce)
                        next.copy(downloads = next.downloads + (song.id to changed))
                    }
                }
            },
            preparePartial = { record, key -> synchronized(lock) {
                if (!downloadCurrent(active, record) || !permitted(record.mobileOnce)) null
                else {
                    if (!active.store.downloads.isDirectory && !active.store.downloads.mkdirs()) throw IOException("Download directory unavailable")
                    active.store.partial(key, record.intentId)
                }
            } },
            openPartial = { record, pending, append -> synchronized(lock) {
                if (downloadCurrent(active, record) && partialFile(active, record) == pending && permitted(record.mobileOnce))
                    FileOutputStream(pending, append) else null
            } },
            promote = { key, open, mayTransfer ->
                val length = audioCache.completeLength(active.owner, key)
                if (length == null) false else queue.copyCache(audioCache.source(active.owner), key, length, open, mayTransfer)
            },
            finalize = { record, temporary, bytes -> synchronized(lock) {
                permitted(record.mobileOnce) && finalizeDownload(active, record, temporary, bytes)
            } },
            saveCover = { saveCover(active, it) }, changed = ::invalidate,
        )
    }

    private fun scheduleBackgroundIfNeeded() {
        synchronized(lock) {
            val active = capture() ?: return
            val records = index(active).downloads.values
            if (!queue.actionable(records) { true }) return
            val scheduler = scheduler ?: return
            val allowMobile = queue.actionable(records) { it }
            val existing = scheduler.allPendingJobs.firstOrNull { it.id == OFFLINE_JOB_ID }
            // An in-process flow may upgrade a Wi-Fi job when the user permits a cellular download.
            // Keep an existing ANY job until completion if its cellular work has already drained.
            if (!backgroundFinishingWithoutRetry && existing != null && existing.extras.containsKey(JOB_ALLOW_MOBILE) &&
                (!allowMobile || existing.extras.getBoolean(JOB_ALLOW_MOBILE))) return
            if (scheduler.schedule(offlineDownloadJob(jobComponent, allowMobile)) == JobScheduler.RESULT_SUCCESS) {
                backgroundFinishingWithoutRetry = false
            }
        }
    }

    internal suspend fun backgroundNetworkAvailable(): Boolean = withContext(Dispatchers.IO) {
        networkReady.await()
        val network = connectivity.value
        network.wifi || network.connected && synchronized(lock) {
            val active = capture() ?: return@synchronized false
            queue.actionable(index(active).downloads.values) { it }
        }
    }

    internal suspend fun revertExpiredMobileJob(): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val active = capture()
            if (active?.index?.downloads?.values?.let { queue.actionable(it) { mobile -> mobile } } == true) return@synchronized false
            // Replacing the scheduled job also stops the in-flight ANY attempt. A cold process
            // has no mobile grants, so wait for Wi-Fi without carrying that attempt's retry backoff.
            scheduler?.schedule(offlineDownloadJob(jobComponent, allowMobile = false)) == JobScheduler.RESULT_SUCCESS
        }
    }

    internal fun finishBackgroundAttempt(shouldRetry: Boolean, finish: (Boolean) -> Unit) {
        synchronized(lock) {
            val pending = capture()?.index?.downloads?.values?.let { queue.actionable(it) { true } } == true
            val retry = shouldRetry || pending
            // An enqueue can run before JobScheduler removes the completed job from its list.
            // It must be able to schedule over that old entry even when it looks identical.
            backgroundFinishingWithoutRetry = !retry
            finish(retry)
        }
    }

    /** The queue is a child of the JobService attempt so stopping the job cancels its open transfer. */
    internal suspend fun drainInBackground(connection: ActiveConnection): Boolean = withContext(Dispatchers.IO) {
        if (!backgroundNetworkAvailable()) return@withContext true
        val attempt = requireNotNull(currentCoroutineContext()[Job])
        val active = synchronized(lock) {
            attempt.ensureActive()
            attach(connection)
            val binding = capture(connection) ?: return@withContext false
            if (binding.foregroundDownloads?.running == true) return@withContext true
            backgroundWorker = attempt
            binding
        }
        try {
            runWorker(active) { mobile -> mobile || connectivity.value.wifi }
            synchronized(lock) {
                authorized(active) && queue.actionable(index(active).downloads.values) { true }
            }
        } finally {
            synchronized(lock) { if (backgroundWorker === attempt) backgroundWorker = null }
        }
    }

    private fun downloadCurrent(active: Binding, record: DownloadRecord): Boolean {
        if (!authorized(active)) return false
        val current = index(active).downloads[record.song.id] ?: return false
        return current.intentId == record.intentId && current.song.recordingVersion == record.song.recordingVersion &&
            current.status == OfflineDownloadStatus.DOWNLOADING
    }

    private fun finalizeDownload(active: Binding, record: DownloadRecord, temporary: File, bytes: Long): Boolean = synchronized(lock) {
        if (!authorized(active) || !online(active)) return@synchronized false
        if (!downloadCurrent(active, record) || partialFile(active, record) != temporary) return@synchronized false
        val current = index(active).downloads.getValue(record.song.id)
        val key = mediaKey(record.song) ?: return@synchronized false
        val complete = active.store.complete(key)
        if (!temporary.renameTo(complete)) throw IOException("Unable to finish download")
        val saved = current.copy(status = OfflineDownloadStatus.COMPLETE, completedBytes = bytes,
            previousSong = null, previousBytes = 0, previousLyrics = null)
        try {
            update(active) { index -> index.copy(downloads = index.downloads + (saved.song.id to saved)) }
        } catch (error: Exception) {
            complete.renameTo(temporary)
            throw error
        }
        current.previousSong?.let(::mediaKey)?.takeIf { it != key }?.let { active.store.complete(it).delete() }
        true
    }

    companion object {
        private const val LOCAL_SCHEME = "flaretune"
        private const val LOCAL_AUTHORITY = "audio"
        private const val MIN_CACHE_BYTES = 16L * 1024 * 1024
        private const val MAX_CACHE_BYTES = 20L * 1024 * 1024 * 1024
        private const val MAX_COVER_BYTES = 4L * 1024 * 1024
        private const val MAX_COVER_STORE_BYTES = 128L * 1024 * 1024
        private val STORAGE_KEY = Regex("[0-9a-f]{64}")
        private val LYRIC_RETRYABLE = setOf(OfflineLyricsStatus.PAUSED, OfflineLyricsStatus.FAILED)

        fun supportsOffline(song: Song): Boolean =
            song.capabilities.offline && song.availability.isAvailable && song.id.isNotBlank()

        fun supportsCache(song: Song): Boolean =
            song.capabilities.cacheable && song.availability.isAvailable && song.id.isNotBlank()

        fun playbackMediaKey(song: Song): String? = if (supportsCache(song)) mediaKey(song) else null

        fun mediaKey(song: Song): String? {
            if ((!song.capabilities.cacheable && !song.capabilities.offline) || song.id.isBlank()) return null
            val version = song.recordingVersion?.validRecordingVersion() ?: return null
            return mediaKey(song.id, version)
        }

        private fun mediaKey(id: String, version: String) = Uri.Builder().scheme(LOCAL_SCHEME).authority(LOCAL_AUTHORITY)
            .appendPath(id).appendPath(version).build().toString()

        fun localMediaUri(song: Song): String? = mediaKey(song)

        internal fun parseKey(key: String): Pair<String, String>? {
            val uri = Uri.parse(key)
            val segments = uri.pathSegments
            if (uri.scheme != LOCAL_SCHEME || uri.authority != LOCAL_AUTHORITY ||
                uri.query != null || uri.fragment != null || segments.size != 2) return null
            return segments.first() to (segments.last().validRecordingVersion() ?: return null)
        }

        internal fun isManagedAudioUrl(connection: ActiveConnection, url: String): Boolean =
            url.toHttpUrlOrNull()?.let {
                connection.network.address.sameOrigin(it) && it.encodedPath.startsWith("/media/") &&
                    it.username.isEmpty() && it.password.isEmpty()
            } == true

        internal fun identityKey(identity: HistoryIdentity): String = identity.normalized().let {
            offlineHash(it.origin + "\u0000" + it.accountId)
        }

        private fun bytesIn(directory: File): Long = directory.listFiles().orEmpty().sumOf { if (it.isFile) it.length() else 0L }
    }
}

private const val OFFLINE_JOB_ID = 201123
internal const val JOB_ALLOW_MOBILE = "allow_mobile_once"

internal fun offlineDownloadJob(component: ComponentName, allowMobile: Boolean): JobInfo = JobInfo.Builder(OFFLINE_JOB_ID, component).apply {
    setExtras(PersistableBundle().apply { putBoolean(JOB_ALLOW_MOBILE, allowMobile) })
    if (!allowMobile && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        setRequiredNetwork(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build())
    } else {
        setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
    }
}.build()
