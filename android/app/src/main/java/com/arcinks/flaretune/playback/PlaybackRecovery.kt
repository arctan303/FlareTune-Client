package com.arcinks.flaretune.playback

import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.Loader
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.DiagnosticEvents
import com.arcinks.flaretune.data.DiagnosticOperation
import com.arcinks.flaretune.data.DiagnosticResult
import com.arcinks.flaretune.data.PLAYBACK_VERIFICATION_HEADER
import com.arcinks.flaretune.model.AvailabilityStatus
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.stripOnlineAudioQuality
import com.arcinks.flaretune.model.withOnlineAudioQuality
import java.io.FileNotFoundException
import java.io.IOException
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Allows bounded silent Range reconnection when an already-flowing HTTP stream drops mid-track
 * (e.g. idle upstream / proxy timeout while the memory buffer drains), while still delegating
 * initial connection, HTTP status, and offline failures straight to [PlaybackRecovery].
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackLoadErrorPolicy(
    private val networkAvailable: () -> Boolean = { true },
) : DefaultLoadErrorHandlingPolicy(MAX_MID_STREAM_RETRIES) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (!networkAvailable()) return C.TIME_UNSET
        if (loadErrorInfo.errorCount > MAX_MID_STREAM_RETRIES) return C.TIME_UNSET
        if (loadErrorInfo.loadEventInfo.bytesLoaded <= 0L) return C.TIME_UNSET
        if (loadErrorInfo.exception.hasNonTransientCause()) return C.TIME_UNSET
        return MID_STREAM_RETRY_DELAY_MS
    }

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? = null

    private fun Throwable.hasNonTransientCause(): Boolean =
        generateSequence(this) { it.cause }.any { cause ->
            cause is HttpDataSource.InvalidResponseCodeException ||
                cause is PendingPlaybackSourceException ||
                cause is ParserException ||
                cause is Loader.UnexpectedLoaderException ||
                cause is FileNotFoundException ||
                (cause is DataSourceException && cause.reason == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }

    companion object {
        internal const val MAX_MID_STREAM_RETRIES = 2
        internal const val MID_STREAM_RETRY_DELAY_MS = 200L
    }
}

/**
 * Maps the URI the player actually requested (including any active tier parameter) to the
 * refreshed locator with the current tier applied. Without a tier provider the stored URL is
 * used unchanged.
 */
internal fun refreshedSourceUris(
    previous: Song,
    refreshed: Song,
    item: MediaItem,
    quality: OnlineAudioQuality?,
): Pair<String, String> {
    if (quality == null) return previous.audioUrl to refreshed.audioUrl
    val original = item.localConfiguration?.uri?.toString() ?: previous.audioUrl
    val updated = withOnlineAudioQuality(stripOnlineAudioQuality(refreshed.audioUrl), refreshed, quality)
    return original to updated
}

/** Service-owned playback intent. All state and player calls are confined to the application looper. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackRecovery(
    private val connection: ActiveConnection,
    private val scope: CoroutineScope,
    private val networkAvailable: () -> Boolean,
    private val isCurrent: () -> Boolean,
    private val onWaitingChanged: () -> Unit,
    private val onTrackFailed: (Song) -> Unit,
    private val refreshSource: (original: String, refreshed: String) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val quality: (() -> OnlineAudioQuality)? = null,
) : Player.Listener, AutoCloseable {
    private data class Failure(val windowUid: Any, val item: MediaItem, val error: PlaybackException, val needsVerification: Boolean)

    private var engine: ExoPlayer? = null
    private var work: Job? = null
    private var pending: Failure? = null
    private var waiting = false
    val isWaitingForNetwork get() = waiting
    private var attemptUid: Any? = null
    private var retryCount = 0
    private var retriedAfterVerification = false
    private val exhausted = mutableSetOf<Any>()
    private var activeSample: Pair<Any, Long>? = null

    fun attach(next: ExoPlayer) {
        engine?.removeListener(this)
        cancel()
        engine = next
        next.addListener(this)
    }

    private fun setWaiting(value: Boolean) {
        if (waiting == value) return
        waiting = value
        if (value) DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.WAITING)
        onWaitingChanged()
    }

    override fun onPlayerError(error: PlaybackException) {
        val player = engine ?: return
        if (!isCurrent()) return
        DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.FAILED,
            status = error.httpFailure()?.responseCode, playerCode = error.errorCode)
        if (!player.playWhenReady) return
        val uid = player.windowUid() ?: return
        val item = player.currentMediaItem ?: return
        if (attemptUid != uid) {
            attemptUid = uid
            retryCount = 0
            retriedAfterVerification = false
        }
        activeSample = null
        val needsVerification = awaitsAccountVerification(error)
        if (needsVerification && retriedAfterVerification) {
            // A verified account can still lack access to this recording. Do not keep probing it.
            player.pause()
            return
        }
        val failure = Failure(uid, item, error, needsVerification)
        pending = failure
        if (needsVerification || !networkAvailable() && isConnectionError(error)) {
            setWaiting(true)
            // The connectivity callback may already have run while the loader was failing.
            onConnectivityChanged()
        } else {
            schedule(failure, reconnect = false)
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) cancel()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (!isCurrent() || engine?.playWhenReady != true) return
        when (playbackState) {
            Player.STATE_BUFFERING -> DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.BUFFERING)
            Player.STATE_READY -> DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.READY)
            Player.STATE_IDLE, Player.STATE_ENDED -> Unit
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        cancelWhenOccurrenceChanges()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        cancelWhenOccurrenceChanges()
    }

    private fun cancelWhenOccurrenceChanges() {
        val expected = pending ?: return
        if (engine?.windowUid() != expected.windowUid) cancel()
    }

    fun onConnectivityChanged() {
        val failure = pending ?: return
        if (waiting && networkAvailable()) schedule(failure, reconnect = true)
    }

    private fun schedule(failure: Failure, reconnect: Boolean) {
        work?.cancel()
        work = scope.launch {
            delay(if (reconnect) 1L else RETRY_DELAY_MS)
            val player = engine ?: return@launch
            if (!eligible(player, failure)) return@launch
            if (!networkAvailable() && (failure.needsVerification || isConnectionError(failure.error))) {
                setWaiting(true)
                return@launch
            }
            setWaiting(false)
            if (!reconnect && retryCount >= MAX_TRACK_RETRIES) {
                pending = null
                skip(player, failure)
                return@launch
            }
            if (!reconnect) retryCount++
            if (failure.needsVerification) retriedAfterVerification = true
            val resolution = if (failure.needsVerification) ResolveOutcome.None else resolveAgain(failure)
            if (!eligible(player, failure)) return@launch
            pending = null
            when (resolution) {
                is ResolveOutcome.Terminal -> {
                    skip(player, failure, resolution.song)
                    return@launch
                }
                is ResolveOutcome.Refreshed -> {
                    val refreshed = resolution.song
                    val previous = failure.item.song()
                    if (previous.isPendingMedia()) {
                        val index = player.currentMediaItemIndex
                        val position = player.currentPosition.coerceAtLeast(0L)
                        // An unresolved queue entry has never played. Adopt the resolved item's immutable version.
                        player.replaceMediaItem(index, refreshed.item(quality?.invoke() ?: OnlineAudioQuality.DEFAULT).withListeningRequest(failure.item.listeningRequest()))
                        player.seekTo(index, position)
                        attemptUid = player.windowUid()
                    } else {
                        val (originalUri, refreshedUri) = refreshedSourceUris(
                            previous, refreshed, failure.item, quality?.invoke(),
                        )
                        refreshSource(originalUri, refreshedUri)
                    }
                }
                ResolveOutcome.None -> Unit
            }
            // Retain the original queue occurrence and position. Replacing a MediaItem also resets
            // statistics and history, even when only a short-lived locator has changed.
            DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.RETRYING)
            player.prepare()
        }
    }

    private fun eligible(player: ExoPlayer, failure: Failure) =
        isCurrent() && player.playWhenReady && pending === failure && player.windowUid() == failure.windowUid

    private sealed interface ResolveOutcome {
        data object None : ResolveOutcome
        data class Refreshed(val song: Song) : ResolveOutcome
        data class Terminal(val song: Song?) : ResolveOutcome
    }

    private suspend fun resolveAgain(failure: Failure): ResolveOutcome {
        val song = failure.item.song()
        val pending = song.isPendingMedia()
        val http = failure.error.httpFailure()
        val status = http?.responseCode
        val errorCode = http?.errorCode()
        if (errorCode in TERMINAL_SOURCE_CODES) return ResolveOutcome.Terminal(null)
        if (!pending && status !in RECOVERABLE_HTTP_STATUSES && errorCode != "SOURCE_UNAVAILABLE") {
            return ResolveOutcome.None
        }
        return try {
            val resolved = withContext(ioDispatcher) {
                if (!isCurrent()) null else connection.api.song(song.id)
            } ?: return ResolveOutcome.None
            if (resolved.id != song.id) return ResolveOutcome.None
            when {
                resolved.canPlay && !resolved.isPendingMedia() -> ResolveOutcome.Refreshed(resolved)
                resolved.availability.status in TERMINAL_AVAILABILITY -> ResolveOutcome.Terminal(resolved)
                else -> ResolveOutcome.None
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiFailure) {
            if (error.code in TERMINAL_SOURCE_CODES) ResolveOutcome.Terminal(null) else ResolveOutcome.None
        } catch (_: Exception) {
            ResolveOutcome.None
        }
    }

    private fun skip(player: ExoPlayer, failure: Failure, resolvedSong: Song? = null) {
        DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.SKIPPED)
        exhausted += failure.windowUid
        onTrackFailed(resolvedSong ?: failure.item.song())
        val timeline = player.currentTimeline
        val repeat = player.repeatMode.takeUnless { it == Player.REPEAT_MODE_ONE } ?: Player.REPEAT_MODE_OFF
        var next = player.currentMediaItemIndex
        repeat(timeline.windowCount) {
            next = timeline.getNextWindowIndex(next, repeat, player.shuffleModeEnabled)
            if (next == C.INDEX_UNSET) {
                player.pause()
                return
            }
            if (timeline.getWindow(next, Timeline.Window()).uid !in exhausted) {
                player.seekToDefaultPosition(next)
                player.prepare()
                return
            }
        }
        player.pause()
    }

    /** A sustained period of actual playback starts a fresh failure budget. */
    fun sample() {
        val player = engine ?: return
        val uid = player.windowUid()
        if (!player.isPlaying || uid == null) {
            activeSample = null
            return
        }
        val position = player.currentPosition
        val previous = activeSample
        if (previous == null || previous.first != uid || position < previous.second) {
            activeSample = uid to position
        } else if (position - previous.second >= HEALTHY_MS) {
            retryCount = 0
            exhausted.clear()
        }
    }

    fun cancel() {
        pending = null
        work?.cancel()
        work = null
        attemptUid = null
        retryCount = 0
        retriedAfterVerification = false
        exhausted.clear()
        activeSample = null
        setWaiting(false)
    }

    override fun close() {
        engine?.removeListener(this)
        engine = null
        cancel()
    }

    private fun awaitsAccountVerification(error: PlaybackException): Boolean {
        val response = error.httpFailure() ?: return false
        return response.responseCode == 401 && response.headerFields.entries.any { (name, values) ->
            name.equals(PLAYBACK_VERIFICATION_HEADER, ignoreCase = true) && "1" in values
        }
    }

    companion object {
        private const val MAX_TRACK_RETRIES = 2
        private const val RETRY_DELAY_MS = 350L
        private const val HEALTHY_MS = 2_000L
        private val RECOVERABLE_HTTP_STATUSES = setOf(401, 403, 404, 410, 502, 503)
        private val TERMINAL_SOURCE_CODES = setOf("SOURCE_DISABLED", "SOURCE_AUTH_EXPIRED")
        private val TERMINAL_AVAILABILITY = setOf(
            AvailabilityStatus.SOURCE_DISABLED,
            AvailabilityStatus.AUTH_EXPIRED,
            AvailabilityStatus.DELETED,
        )

        private fun isConnectionError(error: PlaybackException) = error.isPendingPlaybackSource() || error.errorCode in setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
    }
}

internal fun Uri.pendingPlaybackSongId(): String? {
    if (scheme != "flaretune" || encodedAuthority != "pending" || encodedQuery != null || encodedFragment != null) return null
    return pathSegments.singleOrNull()?.takeIf { encodedPath == "/${Uri.encode(it)}" }
}

internal class PendingPlaybackSourceException : IOException("Playback source has not been resolved")

internal fun Song.isPendingMedia(): Boolean = audioUrl.toUri().pendingPlaybackSongId() == id

internal fun PlaybackException?.isPendingPlaybackSource(): Boolean =
    generateSequence(this?.cause) { it.cause }.any { it is PendingPlaybackSourceException }

/** The network locator may change during recovery without changing the logical item UID. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackSourceOverrides(upstream: DataSource.Factory) {
    private val urls = object : LinkedHashMap<String, Uri>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Uri>?) = size > 64
    }
    val factory = ResolvingDataSource.Factory(upstream) { spec ->
        val resolved = synchronized(urls) { urls[spec.uri.toString()] }
        if (resolved == null) spec else spec.withUri(resolved)
    }

    fun refresh(original: String, replacement: String) {
        synchronized(urls) {
            if (original == replacement) urls.remove(original) else urls[original] = replacement.toUri()
        }
    }
}

internal fun Player.windowUid(): Any? {
    val timeline = currentTimeline
    val index = currentMediaItemIndex
    return if (index in 0 until timeline.windowCount) timeline.getWindow(index, Timeline.Window()).uid else null
}

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private fun PlaybackException.httpFailure(): HttpDataSource.InvalidResponseCodeException? =
    generateSequence(cause) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private fun HttpDataSource.InvalidResponseCodeException.errorCode(): String? = try {
    if (responseBody.isEmpty() || responseBody.size > 8192) null
    else JSONObject(responseBody.toString(Charsets.UTF_8)).opt("error") as? String
} catch (_: Exception) {
    null
}
