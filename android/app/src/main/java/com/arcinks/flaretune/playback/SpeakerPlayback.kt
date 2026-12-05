package com.arcinks.flaretune.playback

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SpeakerCommandOutcome
import com.arcinks.flaretune.model.SpeakerSettingsDevice
import com.arcinks.flaretune.model.SpeakerStatusReceipt
import com.arcinks.flaretune.model.SpeakerTransportStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SpeakerPlaybackState(val locked: Boolean = false, val busy: Boolean = false) {
    CHECKING_CHECKPOINT(true, true), LOCAL, UNAVAILABLE, UNSUPPORTED, REJECTED, CHECKPOINT_ARM_FAILED,
    STARTING(true, true), PLAYING(true), NOT_VERIFIED(true),
    STOPPING(true, true), STOP_NOT_VERIFIED(true), PREVIOUS_SESSION(true),
    CLEARING_CHECKPOINT(true, true), CHECKPOINT_CLEAR_FAILED(true),
    LOCAL_PAUSED, LOCAL_PAUSED_TICKET_UNKNOWN,
}

internal interface SpeakerLocalTransport {
    fun currentSong(): Song?
    fun lockLocalOutput(locked: Boolean)
}

internal fun Song.canOfferSpeakerOutput() = source == "local" && mediaType == "audio" && canPlay

/** Single-track output. This controller is confined to the runtime's main dispatcher. */
class SpeakerPlaybackController internal constructor(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val activeConnection: () -> ActiveConnection?,
    private val localTransport: () -> SpeakerLocalTransport?,
    private val checkpoint: SpeakerOutputCheckpoint,
) {
    private class Route(val owner: ActiveConnection, val deviceId: String) {
        val csrfToken = owner.auth.csrfToken
        var audioId: String? = null
    }

    private val mutable = MutableStateFlow(SpeakerPlaybackState.CHECKING_CHECKPOINT)
    val state: StateFlow<SpeakerPlaybackState> = mutable.asStateFlow()
    val requiresStopBeforeLocalPlayback: Boolean
        get() = mutable.value.let { it.locked && it != SpeakerPlaybackState.CHECKING_CHECKPOINT }
    private var route: Route? = null

    init {
        scope.launch {
            val pending = withContext(io) {
                // An unreadable checkpoint cannot establish that the previous output ended.
                runCatching { checkpoint.readPending() }.getOrDefault(true)
            }
            if (pending) mutable.value = SpeakerPlaybackState.PREVIOUS_SESSION
            else unlock(SpeakerPlaybackState.LOCAL)
        }
    }

    fun play(song: Song, device: SpeakerSettingsDevice) {
        if (state.value.locked) return
        val connection = activeConnection()?.takeIf {
            it.network.isActive && it.network.onlineVerified.value && !it.auth.mustChangePassword
        }
        val local = localTransport()
        val current = local?.currentSong()
        if (connection == null || local == null || current == null || current.id != song.id ||
            current.recordingVersion != song.recordingVersion || !device.supported) {
            mutable.value = SpeakerPlaybackState.UNAVAILABLE
            return
        }
        if (!current.canOfferSpeakerOutput()) {
            mutable.value = SpeakerPlaybackState.UNSUPPORTED
            return
        }
        val next = Route(connection, device.id)
        route = next
        mutable.value = SpeakerPlaybackState.STARTING
        local.lockLocalOutput(true)
        scope.launch {
            var checkingDevice = false
            try {
                val saved = savePending(true)
                if (!isCurrent(next)) {
                    loseRoute(next)
                    return@launch
                }
                if (!saved) {
                    unlock(SpeakerPlaybackState.CHECKPOINT_ARM_FAILED)
                    return@launch
                }
                val receipt = request(next) { it.api.playOnSpeaker(next.deviceId, song.id, 0.0) }
                next.audioId = receipt.audioId
                if (receipt.outcome == SpeakerCommandOutcome.FAILED) {
                    clearAndUnlock(SpeakerPlaybackState.REJECTED)
                } else {
                    checkingDevice = true
                    val playing = awaitStatus(next) { it == SpeakerTransportStatus.PLAYING }
                    mutable.value = if (playing) SpeakerPlaybackState.PLAYING else SpeakerPlaybackState.NOT_VERIFIED
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isCurrent(next)) {
                    loseRoute(next)
                    return@launch
                }
                val rejectionCode = (error as? ApiFailure)?.code.takeUnless { checkingDevice }
                when (rejectionCode) {
                    "SPEAKER_MP3_REQUIRED", "SPEAKER_DURATION_UNSUPPORTED" -> clearAndUnlock(SpeakerPlaybackState.UNSUPPORTED)
                    "SPEAKER_SONG_NOT_FOUND", "SPEAKER_NOT_FOUND", "SPEAKER_HTTPS_REQUIRED",
                    "SPEAKER_SESSION_EXPIRING" -> clearAndUnlock(SpeakerPlaybackState.REJECTED)
                    else -> mutable.value = SpeakerPlaybackState.NOT_VERIFIED
                }
            }
        }
    }

    fun stop() {
        val active = route ?: return
        if (state.value.busy) return
        if (!isCurrent(active)) {
            authorityEnded(active.owner)
            return
        }
        mutable.value = SpeakerPlaybackState.STOPPING
        scope.launch {
            try {
                val initial = request(active) { it.api.readSpeakerPlayback(active.deviceId) }
                if (!initial.belongsTo(active.audioId)) {
                    mutable.value = SpeakerPlaybackState.STOP_NOT_VERIFIED
                    return@launch
                }
                if (!initial.status.isQuiet()) {
                    // Stop revokes the ticket before contacting the speaker. Verify a pause
                    // while the ticket can still correlate playback to this device and session.
                    request(active) { it.api.pauseSpeaker(active.deviceId) }
                    if (!awaitStatus(active) { it.isQuiet() }) {
                        mutable.value = SpeakerPlaybackState.STOP_NOT_VERIFIED
                        return@launch
                    }
                }
                val stopped = try {
                    request(active) { it.api.stopSpeaker(active.deviceId) }.outcome == SpeakerCommandOutcome.SENT
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (isCurrent(active)) {
                    clearAndUnlock(if (stopped) SpeakerPlaybackState.LOCAL_PAUSED else SpeakerPlaybackState.LOCAL_PAUSED_TICKET_UNKNOWN)
                } else {
                    loseRoute(active)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrent(active)) mutable.value = SpeakerPlaybackState.STOP_NOT_VERIFIED
                else loseRoute(active)
            }
        }
    }

    fun confirmSpeakerStopped() {
        val current = state.value
        if (current.locked && !current.busy) {
            mutable.value = SpeakerPlaybackState.CLEARING_CHECKPOINT
            scope.launch { clearAndUnlock(SpeakerPlaybackState.LOCAL_PAUSED) }
        }
    }

    internal fun authorityEnded(owner: ActiveConnection) {
        scope.launch {
            // A command in flight checks the old identity again before it can advance.
            if (!state.value.busy) route?.takeIf { it.owner === owner }?.let(::loseRoute)
        }
    }

    internal fun lockReplacement(transport: SpeakerLocalTransport) {
        transport.lockLocalOutput(state.value.locked)
    }

    private fun loseRoute(target: Route) {
        if (route !== target) return
        route = null
        // No further commands may use the old connection. Keep the current device quiet
        // until the user confirms the speaker, without displaying the previous device.
        mutable.value = SpeakerPlaybackState.PREVIOUS_SESSION
    }

    private suspend fun clearAndUnlock(next: SpeakerPlaybackState) {
        route = null
        mutable.value = SpeakerPlaybackState.CLEARING_CHECKPOINT
        if (savePending(false)) unlock(next)
        else mutable.value = SpeakerPlaybackState.CHECKPOINT_CLEAR_FAILED
    }

    private suspend fun savePending(pending: Boolean) = withContext(io) {
        runCatching { checkpoint.savePending(pending) }.getOrDefault(false)
    }

    private fun unlock(next: SpeakerPlaybackState) {
        route = null
        localTransport()?.lockLocalOutput(false)
        mutable.value = next
    }

    private fun isCurrent(target: Route) = route === target &&
        activeConnection() === target.owner && target.owner.network.isActive &&
        target.owner.auth.csrfToken == target.csrfToken

    private suspend fun <T> request(target: Route, call: (ActiveConnection) -> T): T {
        requireCurrent(target)
        val response = withContext(io) {
            if (!target.owner.network.isActive || target.owner.auth.csrfToken != target.csrfToken) {
                throw ApiFailure(Failure.RETIRED)
            }
            call(target.owner)
        }
        requireCurrent(target)
        return response
    }

    private fun requireCurrent(target: Route) {
        if (!isCurrent(target)) throw ApiFailure(Failure.RETIRED)
    }

    private suspend fun awaitStatus(target: Route, accept: (SpeakerTransportStatus?) -> Boolean): Boolean {
        if (target.audioId == null) return false
        repeat(3) { attempt ->
            if (attempt > 0) delay(650)
            val result = request(target) { it.api.readSpeakerPlayback(target.deviceId) }
            if (result.matched == false) return false
            if (result.belongsTo(target.audioId) && accept(result.status)) return true
        }
        return false
    }
}

internal fun SpeakerStatusReceipt.belongsTo(expectedAudioId: String?) =
    matched == true && expectedAudioId != null && audioId == expectedAudioId

internal fun SpeakerTransportStatus?.isQuiet() =
    this == SpeakerTransportStatus.PAUSED || this == SpeakerTransportStatus.IDLE
